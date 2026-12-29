package com.jarvis.assistant.comm.whatsapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.google.gson.JsonObject
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.tools.mcp.McpConfigStore
import com.jarvis.assistant.tools.mcp.McpHttpClient
import com.jarvis.assistant.tools.mcp.McpRuntime
import com.jarvis.assistant.tools.mcp.McpServerConfig
import com.jarvis.assistant.tools.terminal.RunningCommand
import com.jarvis.assistant.tools.terminal.SwitchingBackend
import com.jarvis.assistant.tools.terminal.TerminalManager
import com.jarvis.assistant.tools.terminal.TermuxBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages the real local `edouard-claude/whatsapp-mcp` v0.2.0 runtime strictly through JARVIS's
 * existing terminal architecture ([ToolRuntime.terminal] / [TerminalManager] / [SwitchingBackend]).
 *
 * Guarantees:
 * - Zero direct `TermuxBackend` bypass: honors the user's active JARVIS terminal backend honestly.
 * - Single canonical installer (`assets/whatsapp_mcp/install-termux.sh`) with persistent build
 *   caching and strict `wa-mcp doctor` exit-code checking (no `|| true`).
 * - Persistent managed installation surviving sheet dismissal and rotation, cancelled only by user action.
 * - QR-only onboarding (zero manual token, JSON, command, or pairing-code entry).
 * - `Connected` is reported only after `/health == 200`, authenticated `session_status`, and tool discovery.
 */
object TermuxWhatsAppRuntimeManager {
    private const val PREFS = "jarvis_wa_mcp_runtime"
    private const val KEY_ENABLED = "enabled_by_user"
    private const val KEY_ALIAS = "account_alias"
    private const val KEY_PORT = "service_port"
    private const val KEY_LAST_CONNECTED = "last_connected_ms"
    private const val KEY_LAST_JID_MASKED = "last_jid_masked"
    private const val KEY_INSTALL_STAGE = "install_stage"
    private const val KEY_BRIDGE_CACHE = "bridge_cache_status"
    private const val KEY_MCP_CACHE = "mcp_cache_status"
    private const val KEY_BRIDGE_BUILD_MS = "last_bridge_build_ms"
    private const val KEY_MCP_BUILD_MS = "last_mcp_build_ms"
    private const val KEY_DOCTOR_VERIFIED = "doctor_verified"
    private const val UPSTREAM_COMMIT = "27b6aa5"
    private const val MAX_DIAG_CHARS = 4_000
    // Generous ceiling solely to avoid infinite zombie hang if Termux process disappears without callback.
    private const val INSTALL_WAIT_SLICE_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opMutex = Mutex()
    private var installJob: kotlinx.coroutines.Job? = null

    /** True while an install, pairing or connect is running. */
    val isBusy: Boolean get() = opMutex.isLocked || installJob?.isActive == true
    private val _state = MutableStateFlow(WhatsAppRuntimeSnapshot())
    val state: StateFlow<WhatsAppRuntimeSnapshot> = _state.asStateFlow()

    @Volatile private var activePairCmd: RunningCommand? = null
    @Volatile private var activeInstallCmd: RunningCommand? = null
    @Volatile private var installCancelledByUser = false
    @Volatile private var startupTriggered = false

    fun isEnabledByUser(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun setEnabledByUser(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    private fun savedPort(context: Context): Int =
        prefs(context).getInt(KEY_PORT, WhatsAppRuntimeSnapshot.DEFAULT_PORT)
            .takeIf { it in 1024..65535 } ?: WhatsAppRuntimeSnapshot.DEFAULT_PORT

    private fun savedAlias(context: Context): String =
        prefs(context).getString(KEY_ALIAS, WhatsAppRuntimeSnapshot.DEFAULT_ALIAS)
            ?.takeIf { it.matches(Regex("^[a-z0-9_-]{1,24}$")) }
            ?: WhatsAppRuntimeSnapshot.DEFAULT_ALIAS

    private fun saveConnected(context: Context, maskedJid: String?) {
        prefs(context).edit()
            .putLong(KEY_LAST_CONNECTED, System.currentTimeMillis())
            .apply { if (!maskedJid.isNullOrBlank()) putString(KEY_LAST_JID_MASKED, maskedJid) }
            .apply()
    }

    private fun persistInstallMeta(
        context: Context,
        stage: String,
        meta: WhatsAppRuntimeParser.InstallMeta? = null
    ) {
        prefs(context).edit().apply {
            putString(KEY_INSTALL_STAGE, stage)
            if (meta != null) {
                putString(KEY_BRIDGE_CACHE, meta.bridgeCache)
                putString(KEY_MCP_CACHE, meta.mcpCache)
                putLong(KEY_BRIDGE_BUILD_MS, meta.bridgeMs)
                putLong(KEY_MCP_BUILD_MS, meta.mcpMs)
                putBoolean(KEY_DOCTOR_VERIFIED, meta.doctorOk)
            }
        }.apply()
    }

    private fun lastConnectedMs(context: Context): Long? =
        prefs(context).getLong(KEY_LAST_CONNECTED, 0L).takeIf { it > 0L }

    private fun lastJidMasked(context: Context): String? =
        prefs(context).getString(KEY_LAST_JID_MASKED, null)

    fun isTermuxBootInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo("com.termux.boot", 0); true
    } catch (_: Exception) { false }

    fun isBatteryOptimized(context: Context): Boolean = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoring = pm.isIgnoringBatteryOptimizations(context.packageName)
        !ignoring
    } catch (_: Exception) { false }

    fun batteryOptimizationIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }

    fun oemBackgroundGuidance(): String {
        val mfg = Build.MANUFACTURER.orEmpty().lowercase(Locale.ROOT)
        return when {
            mfg.contains("xiaomi") || mfg.contains("redmi") || mfg.contains("poco") ->
                "Xiaomi/Redmi/POCO: Enable Autostart and set Battery saver to 'No restrictions' for both JARVIS and Termux."
            mfg.contains("oppo") || mfg.contains("realme") || mfg.contains("oneplus") ->
                "OPPO/Realme/OnePlus: Allow Background activity and disable 'Sleep standby optimization' for JARVIS and Termux."
            mfg.contains("vivo") || mfg.contains("iqoo") ->
                "Vivo/iQOO: Allow High background power consumption and Autostart for JARVIS and Termux."
            mfg.contains("samsung") ->
                "Samsung: Set JARVIS and Termux battery usage to 'Unrestricted' and exclude from Sleeping apps."
            else ->
                "Set Battery optimization to 'Unrestricted' for both JARVIS and Termux so Android does not stop the WhatsApp MCP runtime."
        }
    }

    /** Resolves JARVIS's shared [TerminalManager] (never instantiates a parallel backend). */
    private fun terminalManager(context: Context): TerminalManager? =
        runCatching { ToolRuntime.get(context.applicationContext).terminal }.getOrNull()

    private fun activeBackendLabel(context: Context): String {
        val mgr = terminalManager(context)
        if (mgr != null) return mgr.backend.name
        return when {
            !SwitchingBackend.wantsTermux(context) -> "App shell"
            TermuxBackend.isInstalled(context) -> "Termux"
            else -> "App shell"
        }
    }

    /** Called asynchronously from `JarvisApp.onCreate()`. Never blocks the UI thread. */
    fun startupRestoreAsync(context: Context) {
        if (startupTriggered) return
        startupTriggered = true
        val app = context.applicationContext
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        scope.launch {
            if (!isEnabledByUser(app)) {
                updateLocalSnapshot(app)
                return@launch
            }
            WhatsAppMcpKeepAliveService.start(app)
            val snap = checkRuntime(app)
            if (snap.termuxInstalled && snap.runCommandGranted && snap.binariesInstalled && snap.sessionDbExists) {
                if (!snap.mcpHealthy) {
                    resumeIfStillEnabled(app)
                }
            }
        }
    }

    private fun updateLocalSnapshot(context: Context) {
        val current = _state.value
        val p = prefs(context)
        _state.value = current.copy(
            terminalBackendName = activeBackendLabel(context),
            termuxInstalled = TermuxBackend.isInstalled(context),
            runCommandGranted = TermuxBackend.hasRunCommandPermission(context),
            termuxBootInstalled = isTermuxBootInstalled(context),
            architecture = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            servicePort = savedPort(context),
            accountAlias = savedAlias(context),
            accountJid = current.accountJid ?: lastJidMasked(context),
            lastConnectedAtMs = lastConnectedMs(context),
            installStage = p.getString(KEY_INSTALL_STAGE, "").orEmpty(),
            bridgeCacheStatus = p.getString(KEY_BRIDGE_CACHE, "unknown").orEmpty(),
            mcpCacheStatus = p.getString(KEY_MCP_CACHE, "unknown").orEmpty(),
            lastBridgeBuildMs = p.getLong(KEY_BRIDGE_BUILD_MS, 0L),
            lastMcpBuildMs = p.getLong(KEY_MCP_BUILD_MS, 0L),
            doctorVerified = p.getBoolean(KEY_DOCTOR_VERIFIED, false),
            installActive = activeInstallCmd?.isAlive == true,
            batteryOptimized = isBatteryOptimized(context),
            enabledByUser = isEnabledByUser(context)
        )
    }

    private fun appendLog(line: String) {
        val clean = WhatsAppRuntimeParser.scrubSensitive(line).trim()
        if (clean.isEmpty()) return
        val cur = _state.value
        val next = if (cur.diagnosticsLog.isEmpty()) clean else "${cur.diagnosticsLog}\n$clean"
        _state.value = cur.copy(diagnosticsLog = next.takeLast(MAX_DIAG_CHARS))
    }

    private fun publishState(
        context: Context,
        state: WhatsAppRuntimeState,
        detail: String,
        error: String? = null,
        qrPayload: String? = _state.value.qrPayload,
        mcpHealthy: Boolean = _state.value.mcpHealthy,
        bridgeAlive: Boolean = _state.value.bridgeAlive,
        supervisorRunning: Boolean = _state.value.supervisorRunning,
        binariesInstalled: Boolean = _state.value.binariesInstalled,
        sessionDbExists: Boolean = _state.value.sessionDbExists,
        accountJid: String? = _state.value.accountJid,
        toolCount: Int = _state.value.discoveredToolCount,
        arch: String = _state.value.architecture,
        port: Int = _state.value.servicePort,
        installStage: String = _state.value.installStage,
        installActive: Boolean = activeInstallCmd?.isAlive == true
    ) {
        val p = prefs(context)
        val next = _state.value.copy(
            state = state,
            terminalBackendName = activeBackendLabel(context),
            termuxInstalled = TermuxBackend.isInstalled(context),
            runCommandGranted = TermuxBackend.hasRunCommandPermission(context),
            termuxBootInstalled = isTermuxBootInstalled(context),
            binariesInstalled = binariesInstalled,
            sessionDbExists = sessionDbExists,
            architecture = arch,
            servicePort = port,
            supervisorRunning = supervisorRunning,
            bridgeAlive = bridgeAlive,
            mcpHealthy = mcpHealthy,
            accountAlias = savedAlias(context),
            accountJid = accountJid,
            discoveredToolCount = toolCount,
            lastConnectedAtMs = lastConnectedMs(context),
            qrPayload = qrPayload,
            pairCode = null,
            statusDetail = detail,
            lastError = error,
            installStage = installStage,
            bridgeCacheStatus = p.getString(KEY_BRIDGE_CACHE, "unknown").orEmpty(),
            mcpCacheStatus = p.getString(KEY_MCP_CACHE, "unknown").orEmpty(),
            lastBridgeBuildMs = p.getLong(KEY_BRIDGE_BUILD_MS, 0L),
            lastMcpBuildMs = p.getLong(KEY_MCP_BUILD_MS, 0L),
            doctorVerified = p.getBoolean(KEY_DOCTOR_VERIFIED, false),
            installActive = installActive,
            batteryOptimized = isBatteryOptimized(context),
            enabledByUser = isEnabledByUser(context)
        )
        _state.value = next
        WhatsAppMcpKeepAliveService.updateNotificationIfRunning(context, next)
        reportToBackendAsync(next)
    }

    private fun reportToBackendAsync(snap: WhatsAppRuntimeSnapshot) {
        if (!AuthManager.isSignedIn) return
        scope.launch {
            runCatching {
                JcieApiClient.reportTermuxRuntime(
                    status = snap.state.toBackendStatus(),
                    healthStatus = snap.state.toBackendHealth(),
                    accountIdentifier = snap.accountJid,
                    toolCount = snap.discoveredToolCount,
                    termuxInstalled = snap.termuxInstalled,
                    bridgeAlive = snap.bridgeAlive,
                    mcpAlive = snap.mcpHealthy,
                    upstreamVersion = snap.upstreamVersion,
                    architecture = snap.architecture,
                    lastErrorCode = if (snap.state == WhatsAppRuntimeState.RUNTIME_ERROR) "runtime_error" else null,
                    lastErrorSummary = snap.lastError
                )
            }
        }
    }

    /** Validates that JARVIS's active terminal backend is Termux without silently switching it. */
    private fun requireActiveTermuxManager(app: Context): Pair<TerminalManager?, String?> {
        val archFallback = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        if (!TermuxBackend.isInstalled(app)) {
            publishState(
                app,
                WhatsAppRuntimeState.NOT_INSTALLED,
                detail = "Termux is not installed. Install Termux (F-Droid/GitHub) to run WhatsApp MCP locally.",
                error = "termux_not_installed",
                qrPayload = null,
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false,
                binariesInstalled = false,
                arch = archFallback
            )
            return null to "termux_not_installed"
        }
        val mgr = terminalManager(app)
        if (mgr == null) {
            publishState(
                app,
                WhatsAppRuntimeState.RUNTIME_ERROR,
                detail = "JARVIS TerminalManager is unavailable on this device.",
                error = "terminal_manager_unavailable",
                qrPayload = null,
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false,
                arch = archFallback
            )
            return null to "terminal_manager_unavailable"
        }
        if (!mgr.backend.isRemote) {
            publishState(
                app,
                WhatsAppRuntimeState.RUNTIME_ERROR,
                detail = "Active JARVIS terminal backend is '${mgr.backend.name}' (no Go/Rust/pkg). Switch JARVIS Terminal to Termux (run: jpkg engine termux) — JARVIS will not silently switch backends.",
                error = "active_backend_not_termux",
                qrPayload = null,
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false,
                arch = archFallback
            )
            return null to "active_backend_not_termux"
        }
        if (!TermuxBackend.hasRunCommandPermission(app)) {
            publishState(
                app,
                WhatsAppRuntimeState.RUNTIME_ERROR,
                detail = "Grant JARVIS 'Run commands in Termux environment' permission and enable allow-external-apps=true in ~/.termux/termux.properties.",
                error = "run_command_permission_missing",
                qrPayload = null,
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false,
                arch = archFallback
            )
            return null to "run_command_permission_missing"
        }
        return mgr to null
    }

    /** Runs a real probe through JARVIS's [TerminalManager], checks `/health`, and verifies MCP `session_status`. */
    suspend fun checkRuntime(context: Context): WhatsAppRuntimeSnapshot = opMutex.withLock {
        val app = context.applicationContext
        val (mgr, err) = requireActiveTermuxManager(app)
        if (mgr == null || err != null) return@withLock _state.value

        publishState(app, WhatsAppRuntimeState.CHECKING_RUNTIME, detail = "Checking ${mgr.backend.name} binaries, cache, session, and MCP health…")
        val alias = savedAlias(app)
        val (ok, output) = runInTerminal(mgr, WhatsAppTermuxScripts.probeScript(alias, WhatsAppRuntimeSnapshot.DEFAULT_PORT), timeoutMs = 20_000L)
        if (!ok) {
            publishState(
                app,
                WhatsAppRuntimeState.RUNTIME_ERROR,
                detail = output.ifBlank { "Termux did not respond. Open Termux once and verify allow-external-apps=true." },
                error = "termux_unreachable",
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false
            )
            return@withLock _state.value
        }

        val probe = WhatsAppRuntimeParser.parseProbe(output, savedPort(app))
        if (probe == null) {
            publishState(
                app,
                WhatsAppRuntimeState.RUNTIME_ERROR,
                detail = "Could not parse terminal runtime probe output.",
                error = "probe_parse_failed",
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false
            )
            return@withLock _state.value
        }

        val binsReady = probe.waMcpExists && probe.waBridgeExists
        if (!binsReady) {
            publishState(
                app,
                WhatsAppRuntimeState.NOT_INSTALLED,
                detail = "edouard-claude/whatsapp-mcp v${WhatsAppRuntimeSnapshot.UPSTREAM_VERSION} is not built in ${mgr.backend.name} yet. Tap Connect to install.",
                error = null,
                qrPayload = null,
                binariesInstalled = false,
                sessionDbExists = probe.sessionDbExists,
                supervisorRunning = probe.supervisorAlive,
                mcpHealthy = false,
                bridgeAlive = false,
                arch = probe.arch,
                port = probe.port
            )
            return@withLock _state.value
        }

        prefs(app).edit().putInt(KEY_PORT, probe.port).apply()

        val healthOk = probeHealthEndpoint(app, probe.port)
        if (healthOk) {
            val (connected, jid, toolCount, expired) = verifySessionViaMcp(app, probe.port, alias)
            when {
                connected -> {
                    val masked = WhatsAppRuntimeParser.maskJid(jid) ?: lastJidMasked(app)
                    saveConnected(app, masked)
                    publishState(
                        app,
                        WhatsAppRuntimeState.CONNECTED,
                        detail = "WhatsApp MCP live · $toolCount tools active in Chatbox",
                        error = null,
                        qrPayload = null,
                        binariesInstalled = true,
                        sessionDbExists = true,
                        supervisorRunning = probe.supervisorAlive,
                        mcpHealthy = true,
                        bridgeAlive = true,
                        accountJid = masked,
                        toolCount = toolCount,
                        arch = probe.arch,
                        port = probe.port
                    )
                }
                expired -> publishState(
                    app,
                    WhatsAppRuntimeState.SESSION_EXPIRED,
                    detail = "WhatsApp session expired or was unlinked. Re-pair via QR code.",
                    error = "session_expired",
                    binariesInstalled = true,
                    sessionDbExists = probe.sessionDbExists,
                    supervisorRunning = probe.supervisorAlive,
                    mcpHealthy = true,
                    bridgeAlive = false,
                    toolCount = toolCount,
                    arch = probe.arch,
                    port = probe.port
                )
                probe.sessionDbExists -> publishState(
                    app,
                    WhatsAppRuntimeState.RECONNECTING,
                    detail = "MCP server healthy ($toolCount tools); waiting for WhatsApp session reconnect…",
                    error = null,
                    binariesInstalled = true,
                    sessionDbExists = true,
                    supervisorRunning = probe.supervisorAlive,
                    mcpHealthy = true,
                    bridgeAlive = false,
                    toolCount = toolCount,
                    arch = probe.arch,
                    port = probe.port
                )
                else -> publishState(
                    app,
                    WhatsAppRuntimeState.DISCONNECTED,
                    detail = "MCP server ready ($toolCount tools), no WhatsApp account paired yet.",
                    error = null,
                    binariesInstalled = true,
                    sessionDbExists = false,
                    supervisorRunning = probe.supervisorAlive,
                    mcpHealthy = true,
                    bridgeAlive = false,
                    toolCount = toolCount,
                    arch = probe.arch,
                    port = probe.port
                )
            }
        } else {
            publishState(
                app,
                WhatsAppRuntimeState.DISCONNECTED,
                detail = if (probe.sessionDbExists) {
                    "Cached binaries and saved session ready. Tap Connect to start the MCP service."
                } else {
                    "Binaries verified. Tap Connect to pair your WhatsApp account via QR code."
                },
                error = null,
                binariesInstalled = true,
                sessionDbExists = probe.sessionDbExists,
                supervisorRunning = probe.supervisorAlive,
                mcpHealthy = false,
                bridgeAlive = false,
                arch = probe.arch,
                port = probe.port
            )
        }
        return@withLock _state.value
    }

    /**
     * Launches the canonical cached installer persistently on [scope] so closing the Connectors
     * sheet or rotating the screen never interrupts a valid first compilation.
     * Cancelled only via [cancelInstall].
     */
    fun launchInstallPersistent(context: Context, autoPairQr: Boolean = false) {
        val app = context.applicationContext
        if (activeInstallCmd?.isAlive == true || installJob?.isActive == true) return
        runCatching { WhatsAppMcpKeepAliveService.start(app) }
        installJob = scope.launch { installOrRepair(app, autoPairQr = autoPairQr) }
    }

    fun cancelInstall() {
        installCancelledByUser = true
        activeInstallCmd?.kill(2_000L)
        activeInstallCmd = null
    }

    /**
     * Runs the single canonical `assets/whatsapp_mcp/install-termux.sh` through JARVIS's active
     * [TerminalManager]. Downloads SHA-256 verified pre-built Android binaries first (~15-45s),
     * falling back to a capped on-device build if needed, enforces strict `doctor` exit 0, and
     * verifies `/health` + real MCP `initialize`/`tools/list` discovery.
     * When [autoPairQr] is true and no WhatsApp session exists yet, automatically launches QR
     * pairing immediately after verification completes.
     */
    suspend fun installOrRepair(context: Context, autoPairQr: Boolean = false): Result<Unit> {
        val app = context.applicationContext
        val verifyRes = opMutex.withLock {
            val (mgr, err) = requireActiveTermuxManager(app)
            if (mgr == null || err != null) {
                return@withLock Result.failure(IllegalStateException(err ?: "Terminal backend unavailable."))
            }
            runCatching { WhatsAppMcpKeepAliveService.start(app) }
            installCancelledByUser = false
            persistInstallMeta(app, "env_detect")
            publishState(
                app,
                WhatsAppRuntimeState.INSTALLING_DEPENDENCIES,
                detail = "Preparing WhatsApp MCP installer in ${mgr.backend.name}…",
                error = null,
                installStage = "env_detect",
                installActive = true
            )

        val script = try {
            WhatsAppTermuxScripts.canonicalInstallCommand(app, UPSTREAM_COMMIT)
        } catch (e: Exception) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = "Could not read installer asset: ${e.message}", error = "installer_asset_missing", installActive = false)
            return@withLock Result.failure(e)
        }

        val sb = StringBuilder()
        val lines = LineAccumulator { line ->
            appendLog(line)
            if (line.startsWith("JARVIS_STAGE:")) {
                val stage = line.removePrefix("JARVIS_STAGE:").trim()
                persistInstallMeta(app, stage)
                val (uiState, label) = stagePresentation(stage)
                publishState(app, uiState, detail = label, installStage = stage, installActive = true)
            } else if (line.startsWith("JARVIS_CACHE:")) {
                val info = line.removePrefix("JARVIS_CACHE:").trim()
                appendLog("Cache: $info")
            }
        }

        val cmd = try {
            mgr.backend.launch(script, mgr.workspace.root, mgr.backend.environment(mgr.workspace.root)) { chunk ->
                synchronized(sb) {
                    if (sb.length < 48_000) sb.append(chunk)
                }
                lines.accept(chunk)
            }
        } catch (e: Exception) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = e.message ?: "Failed to launch installer.", error = "install_launch_failed", installActive = false)
            return@withLock Result.failure(e)
        }
        activeInstallCmd = cmd

        // Wait until process exits naturally or user explicitly taps Cancel (no arbitrary 20-min cutoff).
        while (cmd.isAlive && !installCancelledByUser) {
            withContext(Dispatchers.IO) { cmd.waitFor(INSTALL_WAIT_SLICE_MS) }
        }
        lines.flush()
        val exitCode = cmd.exitCode ?: if (installCancelledByUser) -1 else 1
        activeInstallCmd = null

        if (installCancelledByUser) {
            persistInstallMeta(app, "cancelled")
            publishState(app, WhatsAppRuntimeState.DISCONNECTED, detail = "Installation cancelled. Cached build artifacts were preserved.", error = null, installStage = "cancelled", installActive = false)
            return@withLock Result.failure(CancellationException("Installation cancelled by user."))
        }

        val fullOutput = synchronized(sb) { sb.toString() }
        val meta = WhatsAppRuntimeParser.parseInstallMeta(fullOutput)
        if (exitCode != 0 || !fullOutput.contains("JARVIS_INSTALL:ok") || meta?.doctorOk != true) {
            persistInstallMeta(app, "failed", meta)
            val errDetail = if (fullOutput.contains("active_backend_not_termux") || fullOutput.contains("termux_prefix_missing")) {
                "Installer must run inside Termux."
            } else {
                "Install/doctor check failed (exit=$exitCode). Cached artifacts preserved — inspect diagnostics log."
            }
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = errDetail, error = "install_or_doctor_failed", installStage = "failed", installActive = false)
            return@withLock Result.failure(IllegalStateException(errDetail))
        }

        persistInstallMeta(app, "verifying_mcp", meta)
        // Strict end-to-end verification: start service, check /health, and run real MCP tool discovery.
        return@withLock verifyInstalledServiceAndTools(app, mgr, meta)
        }
        if (verifyRes.isSuccess && autoPairQr && !_state.value.sessionDbExists) {
            return startPairingQr(app)
        }
        return verifyRes
    }

    private suspend fun verifyInstalledServiceAndTools(
        app: Context,
        mgr: TerminalManager,
        meta: WhatsAppRuntimeParser.InstallMeta
    ): Result<Unit> {
        val port = savedPort(app)
        publishState(app, WhatsAppRuntimeState.STARTING_MCP_SERVER, detail = "Doctor passed · starting wa-mcp service for live tool discovery check…", binariesInstalled = true, installStage = "verifying_mcp", installActive = false)
        val (started, startOut) = runInTerminal(mgr, WhatsAppTermuxScripts.startScript(port), timeoutMs = 40_000L)
        if (!started) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = "Binaries installed and doctor passed, but supervisor failed to start.", error = "supervisor_start_failed", binariesInstalled = true, installStage = "failed")
            return Result.failure(IllegalStateException("Supervisor failed to start after install."))
        }
        WhatsAppRuntimeParser.extractToken(startOut)?.let { saveMcpConfig(app, port, it) }

        var healthy = false
        for (i in 0 until 10) {
            if (probeHealthEndpoint(app, port)) { healthy = true; break }
            delay(2_000L)
        }
        if (!healthy) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = "wa-mcp /health did not respond on 127.0.0.1:$port.", error = "mcp_health_timeout", binariesInstalled = true, installStage = "failed")
            return Result.failure(IllegalStateException("wa-mcp /health check timed out."))
        }

        val status = McpRuntime.refreshServer(app, WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)
        if (!status.connected || status.toolCount <= 0) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = "wa-mcp health responded, but MCP tool discovery failed (${status.error ?: "0 tools"}).", error = "mcp_discovery_failed", binariesInstalled = true, mcpHealthy = true, installStage = "failed")
            return Result.failure(IllegalStateException("MCP tool discovery failed."))
        }

        persistInstallMeta(app, "verified", meta)
        publishState(
            app,
            WhatsAppRuntimeState.DISCONNECTED,
            detail = "Installed & verified (${status.toolCount} tools discovered · bridge=${meta.bridgeCache}, mcp=${meta.mcpCache}). Scan QR to link WhatsApp.",
            error = null,
            binariesInstalled = true,
            supervisorRunning = true,
            mcpHealthy = true,
            toolCount = status.toolCount,
            arch = meta.arch,
            installStage = "verified"
        )
        return Result.success(Unit)
    }

    private fun stagePresentation(stage: String): Pair<WhatsAppRuntimeState, String> = when {
        stage.startsWith("env_detect") -> WhatsAppRuntimeState.CHECKING_RUNTIME to "Detecting terminal architecture and environment…"
        stage.startsWith("deps") -> WhatsAppRuntimeState.INSTALLING_DEPENDENCIES to "Installing missing Termux packages (${stage.removePrefix("deps:")})…"
        stage.startsWith("downloading_prebuilt") -> WhatsAppRuntimeState.INSTALLING_DEPENDENCIES to "Downloading verified pre-built Android binaries (no compilation needed)…"
        stage.startsWith("source_verify") -> WhatsAppRuntimeState.INSTALLING_DEPENDENCIES to "Verifying pinned edouard-claude/whatsapp-mcp source & patch…"
        stage.startsWith("building_bridge") -> WhatsAppRuntimeState.INSTALLING_DEPENDENCIES to "Compiling Go wa-bridge (fallback source build, capped at 2 cores)…"
        stage.startsWith("building_mcp") -> WhatsAppRuntimeState.INSTALLING_DEPENDENCIES to "Compiling Rust wa-mcp server (fallback source build, capped at 2 cores)…"
        stage.startsWith("validating_binaries") -> WhatsAppRuntimeState.STARTING_MCP_SERVER to "Validating binary architecture and executability…"
        stage.startsWith("doctor") -> WhatsAppRuntimeState.STARTING_MCP_SERVER to "Running strict wa-mcp doctor check…"
        stage.startsWith("supervisor") -> WhatsAppRuntimeState.STARTING_MCP_SERVER to "Installing supervisor and Termux:Boot scripts…"
        else -> WhatsAppRuntimeState.INSTALLING_DEPENDENCIES to "Installing WhatsApp MCP ($stage)…"
    }

    /**
     * One-tap QR-only onboarding: checks terminal, runs cached installer only if binaries are missing,
     * then launches live QR pairing directly inside JARVIS.
     */
    suspend fun connectQrFlow(context: Context): Result<Unit> {
        val app = context.applicationContext
        val snap = checkRuntime(app)
        if (!snap.termuxInstalled || !snap.runCommandGranted) {
            return Result.failure(IllegalStateException(snap.statusDetail))
        }
        if (snap.state == WhatsAppRuntimeState.RUNTIME_ERROR && snap.lastError == "active_backend_not_termux") {
            return Result.failure(IllegalStateException(snap.statusDetail))
        }
        if (!snap.binariesInstalled) {
            val install = installOrRepair(app)
            if (install.isFailure) return install
        }
        return if (_state.value.sessionDbExists && _state.value.state != WhatsAppRuntimeState.SESSION_EXPIRED) {
            startServiceAndConnect(app)
        } else {
            startPairingQr(app)
        }
    }

    /**
     * Starts real upstream QR pairing via JARVIS's [TerminalManager] (`WA_EMIT_RAW_QR=1 wa-mcp pair <alias>`),
     * streaming live QR codes into `state.qrPayload`. On real pairing confirmation, starts persistent
     * `wa-mcp service`, syncs the loopback token internally, and verifies `session_status`.
     */
    suspend fun startPairingQr(context: Context, alias: String = savedAlias(context)): Result<Unit> = opMutex.withLock {
        val app = context.applicationContext
        val (mgr, err) = requireActiveTermuxManager(app)
        if (mgr == null || err != null) {
            return@withLock Result.failure(IllegalStateException(err ?: "Terminal backend unavailable."))
        }
        val safeAlias = alias.lowercase(Locale.ROOT).takeIf { it.matches(Regex("^[a-z0-9_-]{1,24}$")) }
            ?: WhatsAppRuntimeSnapshot.DEFAULT_ALIAS
        if (!_state.value.binariesInstalled) {
            return@withLock Result.failure(IllegalStateException("Install WhatsApp MCP binaries first."))
        }
        cancelPairingLocked()
        stopSupervisor(mgr)
        prefs(app).edit().putString(KEY_ALIAS, safeAlias).apply()
        publishState(
            app,
            WhatsAppRuntimeState.STARTING_BRIDGE,
            detail = "Starting WhatsApp bridge for QR pairing…",
            error = null,
            qrPayload = null
        )

        val pairScript = WhatsAppTermuxScripts.pairQrScript(safeAlias)
        val paired = AtomicBoolean(false)
        val pairedJid = AtomicReference<String?>(null)
        val failedReason = AtomicReference<String?>(null)

        val lines = LineAccumulator { line ->
            val qr = WhatsAppRuntimeParser.parseQrPayload(line)
            if (qr != null) {
                publishState(
                    app,
                    WhatsAppRuntimeState.AWAITING_PAIRING,
                    detail = "Scan this QR code in WhatsApp → Linked Devices → Link a Device.",
                    error = null,
                    qrPayload = qr,
                    bridgeAlive = true
                )
                return@LineAccumulator
            }
            val evt = WhatsAppRuntimeParser.parsePairStateEvent(line)
            if (evt != null) {
                when (evt.state) {
                    "pair_success" -> {
                        paired.set(true)
                        pairedJid.set(evt.detail)
                        publishState(
                            app,
                            WhatsAppRuntimeState.PAIRING,
                            detail = "Linked! Finishing handshake and starting persistent MCP service…",
                            qrPayload = null,
                            bridgeAlive = true
                        )
                    }
                    "connected" -> {
                        paired.set(true)
                        if (evt.detail.isNotBlank()) pairedJid.set(evt.detail)
                        activePairCmd?.kill(2_000L)
                    }
                    "logged_out", "stream_replaced", "client_outdated" -> {
                        failedReason.set(evt.state)
                        activePairCmd?.kill(1_000L)
                    }
                }
                return@LineAccumulator
            }
            appendLog(line)
        }

        val cmd = try {
            mgr.backend.launch(pairScript, mgr.workspace.root, mgr.backend.environment(mgr.workspace.root)) { chunk ->
                lines.accept(chunk)
            }
        } catch (e: Exception) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = e.message ?: "Failed to launch pairing.", error = "pair_launch_failed")
            return@withLock Result.failure(e)
        }
        activePairCmd = cmd

        withContext(Dispatchers.IO) { cmd.waitFor(180_000L) }
        lines.flush()
        activePairCmd = null

        if (paired.get()) {
            val masked = WhatsAppRuntimeParser.maskJid(pairedJid.get())
            saveConnected(app, masked)
            setEnabledByUser(app, true)
            WhatsAppMcpKeepAliveService.start(app)
            return@withLock startServiceAndConnectLocked(app, mgr)
        }
        val reason = failedReason.get()
        if (reason != null) {
            publishState(app, WhatsAppRuntimeState.SESSION_EXPIRED, detail = "Pairing stopped ($reason). Tap Connect to retry.", error = reason, qrPayload = null)
            return@withLock Result.failure(IllegalStateException("Pairing stopped: $reason"))
        }
        publishState(app, WhatsAppRuntimeState.DISCONNECTED, detail = "QR pairing ended before completion.", qrPayload = null)
        return@withLock Result.failure(IllegalStateException("Pairing timed out or was cancelled."))
    }

    fun cancelActivePairing() {
        activePairCmd?.kill(1_000L)
        activePairCmd = null
    }

    private fun cancelPairingLocked() {
        activePairCmd?.kill(1_000L)
        activePairCmd = null
    }

    /** Starts `supervisor.sh` via JARVIS's [TerminalManager], verifies `/health`, syncs token, refreshes Chatbox MCP, and verifies `session_status`. */
    suspend fun startServiceAndConnect(context: Context): Result<Unit> = opMutex.withLock {
        val app = context.applicationContext
        val (mgr, err) = requireActiveTermuxManager(app)
        if (mgr == null || err != null) return@withLock Result.failure(IllegalStateException(err ?: "Terminal unavailable."))
        startServiceAndConnectLocked(app, mgr)
    }

    private suspend fun startServiceAndConnectLocked(app: Context, mgr: TerminalManager): Result<Unit> {
        setEnabledByUser(app, true)
        WhatsAppMcpKeepAliveService.start(app)
        publishState(app, WhatsAppRuntimeState.STARTING_MCP_SERVER, detail = "Starting persistent wa-mcp service in ${mgr.backend.name}…", error = null, qrPayload = null)

        val port = savedPort(app)
        val (ok, output) = runInTerminal(mgr, WhatsAppTermuxScripts.startScript(port), timeoutMs = 40_000L)
        if (!ok) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = "Could not start wa-mcp supervisor. Re-run Install/Repair if supervisor.sh is missing.", error = "supervisor_start_failed")
            return Result.failure(IllegalStateException("Could not start wa-mcp supervisor."))
        }

        WhatsAppRuntimeParser.extractToken(output)?.let { saveMcpConfig(app, port, it) }

        var healthy = false
        for (attempt in 0 until 10) {
            if (probeHealthEndpoint(app, port)) { healthy = true; break }
            delay(2_000L)
        }
        if (!healthy) {
            publishState(
                app,
                WhatsAppRuntimeState.RUNTIME_ERROR,
                detail = "wa-mcp service did not become healthy on 127.0.0.1:$port. Check diagnostics log.",
                error = "mcp_health_timeout",
                supervisorRunning = true,
                mcpHealthy = false
            )
            return Result.failure(IllegalStateException("wa-mcp health check timed out."))
        }

        val status = McpRuntime.refreshServer(app, WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)
        val (connected, jid, toolCount, expired) = verifySessionViaMcp(app, port, savedAlias(app))
        val effectiveTools = status.toolCount.coerceAtLeast(toolCount)
        return when {
            connected -> {
                val masked = WhatsAppRuntimeParser.maskJid(jid) ?: lastJidMasked(app)
                saveConnected(app, masked)
                publishState(
                    app,
                    WhatsAppRuntimeState.CONNECTED,
                    detail = "Connected · $effectiveTools real MCP tools loaded in Chatbox",
                    error = null,
                    qrPayload = null,
                    binariesInstalled = true,
                    sessionDbExists = true,
                    supervisorRunning = true,
                    mcpHealthy = true,
                    bridgeAlive = true,
                    accountJid = masked,
                    toolCount = effectiveTools
                )
                Result.success(Unit)
            }
            expired -> {
                publishState(app, WhatsAppRuntimeState.SESSION_EXPIRED, detail = "WhatsApp session expired or unlinked. Re-pair with QR code.", error = "session_expired", mcpHealthy = true, bridgeAlive = false, toolCount = effectiveTools)
                Result.failure(IllegalStateException("WhatsApp session expired."))
            }
            else -> {
                publishState(app, WhatsAppRuntimeState.RECONNECTING, detail = "MCP server live ($effectiveTools tools); waiting for WhatsApp connection…", error = null, mcpHealthy = true, bridgeAlive = false, supervisorRunning = true, toolCount = effectiveTools)
                Result.success(Unit)
            }
        }
    }

    suspend fun reconnect(context: Context): Result<Unit> = opMutex.withLock {
        val app = context.applicationContext
        val (mgr, err) = requireActiveTermuxManager(app)
        if (mgr == null || err != null) return@withLock Result.failure(IllegalStateException(err ?: "Terminal unavailable."))
        publishState(app, WhatsAppRuntimeState.RECONNECTING, detail = "Restarting wa-mcp service and verifying WhatsApp session…", error = null)
        stopSupervisor(mgr)
        delay(800L)
        startServiceAndConnectLocked(app, mgr)
    }

    /** Stops the runtime cleanly; optionally invokes upstream `session_logout` to unlink WhatsApp. */
    suspend fun disconnect(context: Context, logoutAccount: Boolean = false): Result<Unit> {
        // Stop a running install or QR pairing first; both hold the lock for minutes.
        cancelInstall()
        cancelActivePairing()
        return disconnectLocked(context, logoutAccount)
    }

    private suspend fun disconnectLocked(context: Context, logoutAccount: Boolean): Result<Unit> = opMutex.withLock {
        val app = context.applicationContext
        cancelPairingLocked()
        setEnabledByUser(app, false)
        WhatsAppMcpKeepAliveService.stop(app)

        if (logoutAccount) {
            runCatching {
                val cfg = McpConfigStore.get(app).find(WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)
                if (cfg != null) {
                    val client = McpHttpClient(ProviderRuntime.transport(), cfg.url, cfg.headers, timeoutMs = 10_000L)
                    client.initialize()
                    client.callTool("session_logout", JsonObject().apply { addProperty("account", savedAlias(app)) })
                }
            }
        }
        terminalManager(app)?.takeIf { it.backend.isRemote }?.let { mgr ->
            stopSupervisor(mgr)
            runInTerminal(mgr, "rm -f \"\$HOME/.local/share/jarvis-wa-mcp/enabled\"", timeoutMs = 10_000L)
        }

        McpConfigStore.get(app).remove(WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)
        McpRuntime.refreshServer(app, WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)

        publishState(
            app,
            WhatsAppRuntimeState.DISCONNECTED,
            detail = if (logoutAccount) "Disconnected and unlinked WhatsApp device." else "Runtime stopped. Saved session and build cache preserved.",
            error = null,
            qrPayload = null,
            supervisorRunning = false,
            mcpHealthy = false,
            bridgeAlive = false,
            accountJid = if (logoutAccount) null else lastJidMasked(app),
            sessionDbExists = if (logoutAccount) false else _state.value.sessionDbExists,
            toolCount = 0
        )
        return@withLock Result.success(Unit)
    }

    /** Used by `WhatsAppMcpKeepAliveService` watchdog loop every 60s. */
    suspend fun watchdogTick(context: Context) {
        val app = context.applicationContext
        if (!isEnabledByUser(app) || opMutex.isLocked) return
        val port = savedPort(app)
        if (probeHealthEndpoint(app, port)) {
            if (_state.value.state == WhatsAppRuntimeState.RECONNECTING || _state.value.state == WhatsAppRuntimeState.DISCONNECTED) {
                checkRuntime(app)
            }
            return
        }
        val mgr = terminalManager(app)
        if (mgr != null && mgr.backend.isRemote && TermuxBackend.hasRunCommandPermission(app) && _state.value.binariesInstalled) {
            appendLog("Watchdog: wa-mcp health check failed; attempting automatic recovery.")
            resumeIfStillEnabled(app)
        }
    }

    /** Automatic restarts must never switch WhatsApp back on after the user disconnected it. */
    private suspend fun resumeIfStillEnabled(app: Context) = opMutex.withLock {
        if (!isEnabledByUser(app)) return@withLock
        val (mgr, err) = requireActiveTermuxManager(app)
        if (mgr != null && err == null) startServiceAndConnectLocked(app, mgr)
    }

    private suspend fun stopSupervisor(mgr: TerminalManager) {
        runInTerminal(mgr, WhatsAppTermuxScripts.stopScript(), timeoutMs = 15_000L)
    }

    private suspend fun probeHealthEndpoint(app: Context, port: Int): Boolean = withContext(Dispatchers.IO) {
        val cfg = McpConfigStore.get(app).find(WhatsAppRuntimeSnapshot.MCP_SERVER_KEY) ?: return@withContext false
        val headers = LinkedHashMap<String, String>(cfg.headers)
        runCatching {
            val resp = ProviderRuntime.transport().execute(
                HttpRequestSpec("GET", "http://127.0.0.1:$port/health", headers, timeoutMs = 3_000L)
            )
            resp.code == 200
        }.getOrDefault(false)
    }

    private data class SessionCheck(val connected: Boolean, val jid: String?, val toolCount: Int, val expired: Boolean)

    private suspend fun verifySessionViaMcp(app: Context, port: Int, alias: String): SessionCheck {
        val cfg = McpConfigStore.get(app).find(WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)
            ?: return SessionCheck(false, null, 0, false)
        return try {
            val client = McpHttpClient(ProviderRuntime.transport(), "http://127.0.0.1:$port/mcp", cfg.headers, timeoutMs = 8_000L)
            val tools = client.initialize()
            val statusText = client.callTool("session_status", JsonObject().apply { addProperty("account", alias) })
            val (connected, jid) = WhatsAppRuntimeParser.parseSessionConnected(statusText, alias)
            val lower = statusText.lowercase()
            val expired = lower.contains("logged_out") || lower.contains("loggedout") || lower.contains("stream_replaced")
            SessionCheck(connected, jid, tools.size, expired)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SessionCheck(false, null, 0, false)
        }
    }

    private fun saveMcpConfig(app: Context, port: Int, token: String) {
        val store = McpConfigStore.get(app)
        val existing = store.find(WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)
        store.save(
            McpServerConfig(
                key = WhatsAppRuntimeSnapshot.MCP_SERVER_KEY,
                label = "WhatsApp MCP",
                url = "http://127.0.0.1:$port/mcp",
                headers = mapOf("Authorization" to "Bearer $token"),
                enabled = true,
                disabledTools = existing?.disabledTools ?: emptySet()
            )
        )
    }

    private suspend fun runInTerminal(
        mgr: TerminalManager,
        script: String,
        timeoutMs: Long,
        onChunk: ((String) -> Unit)? = null
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        try {
            val cmd = mgr.backend.launch(script, mgr.workspace.root, mgr.backend.environment(mgr.workspace.root)) { chunk ->
                synchronized(sb) {
                    if (sb.length < 32_000) sb.append(chunk)
                }
                onChunk?.invoke(chunk)
            }
            val done = cmd.waitFor(timeoutMs)
            if (!done) {
                cmd.kill(1_000L)
                return@withContext false to "Command timed out after ${timeoutMs / 1000L}s."
            }
            val exit = cmd.exitCode ?: 1
            (exit == 0) to sb.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false to (e.message ?: e.javaClass.simpleName)
        }
    }

    /** Buffers arbitrary TCP chunks from streaming terminal backends so marker lines are never split. */
    private class LineAccumulator(private val onLine: (String) -> Unit) {
        private val buffer = StringBuilder()

        fun accept(chunk: String) {
            val complete = ArrayList<String>()
            synchronized(buffer) {
                if (buffer.length + chunk.length <= 16_384) {
                    buffer.append(chunk)
                } else {
                    buffer.clear()
                    buffer.append(chunk.takeLast(8_192))
                }
                var nl = buffer.indexOf("\n")
                while (nl >= 0) {
                    complete.add(buffer.substring(0, nl).trimEnd('\r'))
                    buffer.delete(0, nl + 1)
                    nl = buffer.indexOf("\n")
                }
            }
            complete.forEach(onLine)
        }

        fun flush() {
            val tail = synchronized(buffer) {
                val s = buffer.toString().trimEnd('\r')
                buffer.setLength(0)
                s
            }
            if (tail.isNotEmpty()) onLine(tail)
        }
    }
}
