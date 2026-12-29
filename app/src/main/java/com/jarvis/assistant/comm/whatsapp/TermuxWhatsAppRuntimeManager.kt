package com.jarvis.assistant.comm.whatsapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import com.google.gson.JsonObject
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.tools.mcp.McpConfigStore
import com.jarvis.assistant.tools.mcp.McpHttpClient
import com.jarvis.assistant.tools.mcp.McpRuntime
import com.jarvis.assistant.tools.mcp.McpServerConfig
import com.jarvis.assistant.tools.terminal.RunningCommand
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
 * Manages the real local `edouard-claude/whatsapp-mcp` v0.2.0 runtime inside JARVIS's existing
 * Termux environment ([TermuxBackend]). Zero fake PIDs, zero simulated QR codes, zero tokens in logs.
 *
 * Flow:
 * 1. Verifies Termux + `RUN_COMMAND` permission + native Bionic `wa-mcp` & `wa-bridge` binaries.
 * 2. Installs/builds pinned upstream commit `27b6aa5` (with minimal opt-in `WA_EMIT_RAW_QR=1` patch) inside Termux.
 * 3. Pairs via real WhatsApp QR code (rendered with ZXing inside JARVIS) or 8-char phone pairing code.
 * 4. Runs `wa-mcp service --port 47311` under a `flock`-locked `supervisor.sh` with exponential backoff + wake-lock + `Termux:Boot`.
 * 5. Reads the `0600` loopback bearer token once into [McpConfigStore], refreshes [McpRuntime], and verifies real `session_status`.
 */
object TermuxWhatsAppRuntimeManager {
    private const val PREFS = "jarvis_wa_mcp_runtime"
    private const val KEY_ENABLED = "enabled_by_user"
    private const val KEY_ALIAS = "account_alias"
    private const val KEY_PORT = "service_port"
    private const val KEY_LAST_CONNECTED = "last_connected_ms"
    private const val KEY_LAST_JID_MASKED = "last_jid_masked"
    private const val UPSTREAM_COMMIT = "27b6aa5"
    private const val MAX_DIAG_CHARS = 3_500

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opMutex = Mutex()
    private val _state = MutableStateFlow(WhatsAppRuntimeSnapshot())
    val state: StateFlow<WhatsAppRuntimeSnapshot> = _state.asStateFlow()

    @Volatile private var activePairCmd: RunningCommand? = null
    @Volatile private var startupTriggered = false

    fun isEnabledByUser(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    private fun setEnabledByUser(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    private fun savedPort(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_PORT, WhatsAppRuntimeSnapshot.DEFAULT_PORT)
            .takeIf { it in 1024..65535 } ?: WhatsAppRuntimeSnapshot.DEFAULT_PORT

    private fun savedAlias(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ALIAS, WhatsAppRuntimeSnapshot.DEFAULT_ALIAS)
            ?.takeIf { it.matches(Regex("^[a-z0-9_-]{1,24}$")) }
            ?: WhatsAppRuntimeSnapshot.DEFAULT_ALIAS

    private fun saveConnected(context: Context, maskedJid: String?) {
        val now = System.currentTimeMillis()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_CONNECTED, now)
            .apply { if (!maskedJid.isNullOrBlank()) putString(KEY_LAST_JID_MASKED, maskedJid) }
            .apply()
    }

    private fun lastConnectedMs(context: Context): Long? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_CONNECTED, 0L)
            .takeIf { it > 0L }

    private fun lastJidMasked(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_JID_MASKED, null)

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
                    startServiceAndConnect(app)
                }
            }
        }
    }

    private fun updateLocalSnapshot(context: Context) {
        val current = _state.value
        _state.value = current.copy(
            termuxInstalled = TermuxBackend.isInstalled(context),
            runCommandGranted = TermuxBackend.hasRunCommandPermission(context),
            termuxBootInstalled = isTermuxBootInstalled(context),
            architecture = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            servicePort = savedPort(context),
            accountAlias = savedAlias(context),
            accountJid = current.accountJid ?: lastJidMasked(context),
            lastConnectedAtMs = lastConnectedMs(context),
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
        pairCode: String? = _state.value.pairCode,
        mcpHealthy: Boolean = _state.value.mcpHealthy,
        bridgeAlive: Boolean = _state.value.bridgeAlive,
        supervisorRunning: Boolean = _state.value.supervisorRunning,
        binariesInstalled: Boolean = _state.value.binariesInstalled,
        sessionDbExists: Boolean = _state.value.sessionDbExists,
        accountJid: String? = _state.value.accountJid,
        toolCount: Int = _state.value.discoveredToolCount,
        arch: String = _state.value.architecture,
        port: Int = _state.value.servicePort
    ) {
        val next = _state.value.copy(
            state = state,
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
            pairCode = pairCode,
            statusDetail = detail,
            lastError = error,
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

    /** Runs a real Termux probe + loopback `/health` + real MCP `session_status` verification. */
    suspend fun checkRuntime(context: Context): WhatsAppRuntimeSnapshot = opMutex.withLock {
        val app = context.applicationContext
        val installed = TermuxBackend.isInstalled(app)
        val granted = TermuxBackend.hasRunCommandPermission(app)
        val archFallback = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        if (!installed) {
            publishState(
                app,
                WhatsAppRuntimeState.NOT_INSTALLED,
                detail = "Termux is not installed. Install Termux (F-Droid/GitHub) to run WhatsApp MCP locally.",
                error = "termux_not_installed",
                qrPayload = null,
                pairCode = null,
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false,
                binariesInstalled = false,
                arch = archFallback
            )
            return@withLock _state.value
        }
        if (!granted) {
            publishState(
                app,
                WhatsAppRuntimeState.RUNTIME_ERROR,
                detail = "Grant JARVIS 'Run commands in Termux environment' permission and enable allow-external-apps=true in ~/.termux/termux.properties.",
                error = "run_command_permission_missing",
                qrPayload = null,
                pairCode = null,
                mcpHealthy = false,
                bridgeAlive = false,
                supervisorRunning = false,
                arch = archFallback
            )
            return@withLock _state.value
        }

        publishState(app, WhatsAppRuntimeState.CHECKING_RUNTIME, detail = "Checking Termux binaries, session, and MCP health…")
        val alias = savedAlias(app)
        val probeScript = buildString {
            appendLine("BASE=\"\$HOME/.local/share/jarvis-wa-mcp\"")
            appendLine("WM=0; [ -x \"\$BASE/bin/wa-mcp\" ] && WM=1")
            appendLine("WB=0; [ -x \"\$BASE/bin/wa-bridge\" ] && WB=1")
            appendLine("SUP=0; [ -f \"\$BASE/supervisor.pid\" ] && kill -0 \"\$(cat \"\$BASE/supervisor.pid\" 2>/dev/null)\" 2>/dev/null && SUP=1")
            appendLine("SES=0; [ -s \"\$BASE/data/accounts/${alias}/session.db\" ] && SES=1")
            appendLine("PORT=${WhatsAppRuntimeSnapshot.DEFAULT_PORT}; [ -s \"\$BASE/data/service/port\" ] && PORT=\$(tr -cd '0-9' < \"\$BASE/data/service/port\")")
            appendLine("ARCH=\$(uname -m 2>/dev/null || echo unknown)")
            appendLine("echo \"JARVIS_PROBE:wa_mcp=\$WM wa_bridge=\$WB sup=\$SUP session=\$SES port=\$PORT arch=\$ARCH\"")
        }

        val (ok, output) = runTermux(app, probeScript, timeoutMs = 20_000L)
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
                detail = "Could not parse Termux runtime probe output.",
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
                detail = "edouard-claude/whatsapp-mcp v${WhatsAppRuntimeSnapshot.UPSTREAM_VERSION} is not built in Termux yet. Tap Connect to install.",
                error = null,
                qrPayload = null,
                pairCode = null,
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

        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_PORT, probe.port).apply()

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
                        pairCode = null,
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
                expired -> {
                    publishState(
                        app,
                        WhatsAppRuntimeState.SESSION_EXPIRED,
                        detail = "WhatsApp session expired or was unlinked. Re-pair via QR or pairing code.",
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
                }
                probe.sessionDbExists -> {
                    publishState(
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
                }
                else -> {
                    publishState(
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
            }
        } else {
            publishState(
                app,
                WhatsAppRuntimeState.DISCONNECTED,
                detail = if (probe.sessionDbExists) {
                    "Binaries and saved session ready. Tap Connect/Reconnect to start the MCP service."
                } else {
                    "Binaries installed. Tap Connect to pair your WhatsApp account."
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

    /** Builds `edouard-claude/whatsapp-mcp` natively inside Termux (`aarch64-linux-android`). */
    suspend fun installOrRepair(context: Context): Result<Unit> = opMutex.withLock {
        val app = context.applicationContext
        if (!TermuxBackend.isInstalled(app)) {
            return@withLock Result.failure(IllegalStateException("Termux is not installed."))
        }
        if (!TermuxBackend.hasRunCommandPermission(app)) {
            return@withLock Result.failure(IllegalStateException("RUN_COMMAND permission is not granted."))
        }

        publishState(
            app,
            WhatsAppRuntimeState.INSTALLING_DEPENDENCIES,
            detail = "Installing Go/Rust/protobuf in Termux and compiling edouard-claude/whatsapp-mcp v0.2.0… (first build takes several minutes)",
            error = null
        )

        val patchB64 = Base64.encodeToString(QR_PATCH.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val script = buildString {
            appendLine("set -euo pipefail")
            appendLine("BASE=\"\$HOME/.local/share/jarvis-wa-mcp\"")
            appendLine("SRC=\"\$BASE/src\"")
            appendLine("BIN=\"\$BASE/bin\"")
            appendLine("DATA=\"\$BASE/data\"")
            appendLine("LOG=\"\$BASE/logs\"")
            appendLine("mkdir -p \"\$BIN\" \"\$DATA\" \"\$LOG\" \"\$HOME/.termux/boot\"")
            appendLine("cat <<'EOF_PATCH' | base64 -d > \"\$BASE/0001-jarvis-qr-output.patch\"")
            appendLine(patchB64)
            appendLine("EOF_PATCH")
            appendLine("MISSING=()")
            appendLine("command -v git >/dev/null 2>&1 || MISSING+=(git)")
            appendLine("command -v go >/dev/null 2>&1 || MISSING+=(golang)")
            appendLine("command -v cargo >/dev/null 2>&1 || MISSING+=(rust)")
            appendLine("command -v protoc >/dev/null 2>&1 || MISSING+=(protobuf)")
            appendLine("command -v curl >/dev/null 2>&1 || MISSING+=(curl)")
            appendLine("command -v flock >/dev/null 2>&1 || MISSING+=(util-linux)")
            appendLine("if (( \${#MISSING[@]} > 0 )); then echo \"JARVIS_STAGE:deps:\${MISSING[*]}\"; pkg update -y && pkg install -y \"\${MISSING[@]}\"; fi")
            appendLine("echo \"JARVIS_STAGE:toolchain:go=\$(go version | awk '{print \$3}') rustc=\$(rustc --version | awk '{print \$2}') arch=\$(uname -m)\"")
            appendLine("if [ ! -d \"\$SRC/.git\" ]; then git clone --depth=20 ${WhatsAppRuntimeSnapshot.UPSTREAM_REPO}.git \"\$SRC\"; fi")
            appendLine("git -C \"\$SRC\" fetch --depth=20 origin $UPSTREAM_COMMIT || true")
            appendLine("git -C \"\$SRC\" checkout -f $UPSTREAM_COMMIT")
            appendLine("if git -C \"\$SRC\" apply --check \"\$BASE/0001-jarvis-qr-output.patch\" 2>/dev/null; then git -C \"\$SRC\" apply \"\$BASE/0001-jarvis-qr-output.patch\"; echo \"JARVIS_PATCH:applied\"; fi")
            appendLine("echo \"JARVIS_STAGE:building_bridge\"")
            appendLine("(cd \"\$SRC/bridge\" && CGO_ENABLED=0 go build -trimpath -ldflags \"-s -w\" -o \"\$BIN/wa-bridge.new\" . && mv \"\$BIN/wa-bridge.new\" \"\$BIN/wa-bridge\" && chmod +x \"\$BIN/wa-bridge\")")
            appendLine("echo \"JARVIS_STAGE:building_mcp\"")
            appendLine("(cd \"\$SRC\" && cargo build --release --locked --bin wa-mcp && cp target/release/wa-mcp \"\$BIN/wa-mcp.new\" && mv \"\$BIN/wa-mcp.new\" \"\$BIN/wa-mcp\" && chmod +x \"\$BIN/wa-mcp\")")
            appendLine(writeSupervisorShellBlock())
            appendLine("\"\$BIN/wa-mcp\" --data-dir \"\$DATA\" --bridge \"\$BIN/wa-bridge\" doctor || true")
            appendLine("echo \"JARVIS_INSTALL:ok\"")
        }

        val (ok, output) = runTermux(app, script, timeoutMs = 20 * 60_000L) { chunk ->
            chunk.lineSequence().forEach { line ->
                appendLog(line)
                when {
                    line.contains("JARVIS_STAGE:building_bridge") ->
                        publishState(app, WhatsAppRuntimeState.STARTING_BRIDGE, detail = "Compiling Go wa-bridge (whatsmeow, pure Go)…")
                    line.contains("JARVIS_STAGE:building_mcp") ->
                        publishState(app, WhatsAppRuntimeState.STARTING_MCP_SERVER, detail = "Compiling Rust wa-mcp server…")
                }
            }
        }
        return@withLock if (ok && output.contains("JARVIS_INSTALL:ok")) {
            publishState(
                app,
                WhatsAppRuntimeState.DISCONNECTED,
                detail = "Installed edouard-claude/whatsapp-mcp v0.2.0. Ready to pair WhatsApp.",
                error = null,
                binariesInstalled = true
            )
            Result.success(Unit)
        } else {
            val msg = "Install/build failed. Check Termux storage/network and review diagnostics log."
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = msg, error = "install_failed")
            Result.failure(IllegalStateException(msg))
        }
    }

    /**
     * Starts real upstream QR pairing inside Termux (`WA_EMIT_RAW_QR=1 wa-mcp pair <alias>`),
     * streaming live QR codes into `state.qrPayload`. On real pairing confirmation, switches cleanly
     * into supervised `wa-mcp service` mode, syncs the loopback token, and verifies `session_status`.
     */
    suspend fun startPairingQr(context: Context, alias: String = savedAlias(context)): Result<Unit> = opMutex.withLock {
        val app = context.applicationContext
        val safeAlias = alias.lowercase(Locale.ROOT).takeIf { it.matches(Regex("^[a-z0-9_-]{1,24}$")) }
            ?: WhatsAppRuntimeSnapshot.DEFAULT_ALIAS
        if (!_state.value.binariesInstalled) {
            return@withLock Result.failure(IllegalStateException("Install WhatsApp MCP binaries first."))
        }
        cancelPairingLocked()
        stopSupervisorInsideTermux(app)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ALIAS, safeAlias).apply()
        publishState(
            app,
            WhatsAppRuntimeState.STARTING_BRIDGE,
            detail = "Starting WhatsApp bridge for QR pairing…",
            error = null,
            qrPayload = null,
            pairCode = null
        )

        val pairScript = buildString {
            appendLine("BASE=\"\$HOME/.local/share/jarvis-wa-mcp\"")
            appendLine("mkdir -p \"\$BASE/data\"")
            appendLine("export WA_EMIT_RAW_QR=1")
            appendLine("exec \"\$BASE/bin/wa-mcp\" --data-dir \"\$BASE/data\" --bridge \"\$BASE/bin/wa-bridge\" pair $safeAlias")
        }

        val backend = TermuxBackend(app)
        val paired = AtomicBoolean(false)
        val pairedJid = AtomicReference<String?>(null)
        val failedReason = AtomicReference<String?>(null)

        val cmd = try {
            backend.launch(pairScript, File(app.filesDir, "termux"), emptyMap()) { chunk ->
                chunk.lineSequence().forEach { line ->
                    val qr = WhatsAppRuntimeParser.parseQrPayload(line)
                    if (qr != null) {
                        publishState(
                            app,
                            WhatsAppRuntimeState.AWAITING_PAIRING,
                            detail = "Scan this QR code in WhatsApp → Linked Devices → Link a Device.",
                            error = null,
                            qrPayload = qr,
                            pairCode = null,
                            bridgeAlive = true
                        )
                        return@forEach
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
                                activePairCmd?.kill(2000L)
                            }
                            "logged_out", "stream_replaced", "client_outdated" -> {
                                failedReason.set(evt.state)
                                activePairCmd?.kill(1000L)
                            }
                        }
                        return@forEach
                    }
                    appendLog(line)
                }
            }
        } catch (e: Exception) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = e.message ?: "Failed to launch Termux pairing.", error = "pair_launch_failed")
            return@withLock Result.failure(e)
        }
        activePairCmd = cmd

        withContext(Dispatchers.IO) {
            cmd.waitFor(180_000L)
        }
        activePairCmd = null

        if (paired.get()) {
            val masked = WhatsAppRuntimeParser.maskJid(pairedJid.get())
            saveConnected(app, masked)
            setEnabledByUser(app, true)
            WhatsAppMcpKeepAliveService.start(app)
            return@withLock startServiceAndConnectLocked(app)
        }
        val reason = failedReason.get()
        if (reason != null) {
            publishState(app, WhatsAppRuntimeState.SESSION_EXPIRED, detail = "Pairing stopped ($reason). Try again.", error = reason, qrPayload = null)
            return@withLock Result.failure(IllegalStateException("Pairing stopped: $reason"))
        }
        publishState(app, WhatsAppRuntimeState.DISCONNECTED, detail = "QR pairing ended before completion.", qrPayload = null)
        return@withLock Result.failure(IllegalStateException("Pairing timed out or was cancelled."))
    }

    /** Phone-number 8-character pairing code option (works directly on a single phone!). */
    suspend fun startPairingCode(context: Context, rawPhone: String, alias: String = savedAlias(context)): Result<String> = opMutex.withLock {
        val app = context.applicationContext
        val safeAlias = alias.lowercase(Locale.ROOT).takeIf { it.matches(Regex("^[a-z0-9_-]{1,24}$")) }
            ?: WhatsAppRuntimeSnapshot.DEFAULT_ALIAS
        val phone = WhatsAppRuntimeParser.sanitizePhoneDigits(rawPhone)
            ?: return@withLock Result.failure(IllegalArgumentException("Enter full international digits without + or leading 0 (e.g. 919876543210)."))
        if (!_state.value.binariesInstalled) {
            return@withLock Result.failure(IllegalStateException("Install WhatsApp MCP binaries first."))
        }
        cancelPairingLocked()
        stopSupervisorInsideTermux(app)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ALIAS, safeAlias).apply()
        publishState(app, WhatsAppRuntimeState.PAIRING, detail = "Requesting 8-character WhatsApp pairing code…", error = null, qrPayload = null, pairCode = null)

        val script = buildString {
            appendLine("BASE=\"\$HOME/.local/share/jarvis-wa-mcp\"")
            appendLine("mkdir -p \"\$BASE/data\"")
            appendLine("export WA_EMIT_RAW_QR=1")
            appendLine("exec \"\$BASE/bin/wa-mcp\" --data-dir \"\$BASE/data\" --bridge \"\$BASE/bin/wa-bridge\" pair $safeAlias --phone $phone")
        }

        val backend = TermuxBackend(app)
        val code = AtomicReference<String?>(null)
        val paired = AtomicBoolean(false)
        val pairedJid = AtomicReference<String?>(null)
        val cmd = try {
            backend.launch(script, File(app.filesDir, "termux"), emptyMap()) { chunk ->
                chunk.lineSequence().forEach { line ->
                    WhatsAppRuntimeParser.parsePairCode(line)?.let { parsed ->
                        code.set(parsed)
                        publishState(
                            app,
                            WhatsAppRuntimeState.AWAITING_PAIRING,
                            detail = "Enter code $parsed in WhatsApp → Linked Devices → Link with phone number instead.",
                            pairCode = parsed,
                            bridgeAlive = true
                        )
                    }
                    WhatsAppRuntimeParser.parsePairStateEvent(line)?.let { evt ->
                        when (evt.state) {
                            "pair_success", "connected" -> {
                                paired.set(true)
                                if (evt.detail.isNotBlank()) pairedJid.set(evt.detail)
                                activePairCmd?.kill(2000L)
                            }
                        }
                    }
                    appendLog(line)
                }
            }
        } catch (e: Exception) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = e.message ?: "Failed to start phone pairing.", error = "pair_code_launch_failed")
            return@withLock Result.failure(e)
        }
        activePairCmd = cmd

        withContext(Dispatchers.IO) { cmd.waitFor(180_000L) }
        activePairCmd = null

        val gotCode = code.get()
        if (paired.get()) {
            saveConnected(app, WhatsAppRuntimeParser.maskJid(pairedJid.get()))
            setEnabledByUser(app, true)
            WhatsAppMcpKeepAliveService.start(app)
            startServiceAndConnectLocked(app)
            return@withLock Result.success(gotCode.orEmpty())
        }
        return@withLock if (gotCode != null) Result.success(gotCode)
        else Result.failure(IllegalStateException("Could not obtain pairing code from WhatsApp."))
    }

    fun cancelActivePairing() {
        activePairCmd?.kill(1000L)
        activePairCmd = null
    }

    private fun cancelPairingLocked() {
        activePairCmd?.kill(1000L)
        activePairCmd = null
    }

    /** Starts `supervisor.sh` in Termux, verifies `/health`, syncs token, refreshes Chatbox MCP, and verifies `session_status`. */
    suspend fun startServiceAndConnect(context: Context): Result<Unit> = opMutex.withLock {
        startServiceAndConnectLocked(context.applicationContext)
    }

    private suspend fun startServiceAndConnectLocked(app: Context): Result<Unit> {
        setEnabledByUser(app, true)
        WhatsAppMcpKeepAliveService.start(app)
        publishState(app, WhatsAppRuntimeState.STARTING_MCP_SERVER, detail = "Starting persistent wa-mcp service inside Termux…", error = null, qrPayload = null)

        val port = savedPort(app)
        val startScript = buildString {
            appendLine("set -euo pipefail")
            appendLine("BASE=\"\$HOME/.local/share/jarvis-wa-mcp\"")
            appendLine("mkdir -p \"\$BASE/data\" \"\$BASE/logs\"")
            appendLine("touch \"\$BASE/enabled\"")
            appendLine("rm -f \"\$BASE/stop.requested\"")
            appendLine(writeSupervisorShellBlock())
            appendLine("nohup \"\$BASE/supervisor.sh\" >/dev/null 2>&1 </dev/null &")
            appendLine("sleep 2")
            appendLine("TOK_FILE=\"\$BASE/data/service/token\"")
            appendLine("for i in \$(seq 1 15); do [ -s \"\$TOK_FILE\" ] && break; sleep 1; done")
            appendLine("if [ -s \"\$TOK_FILE\" ]; then echo \"JARVIS_TOKEN_BEGIN\"; cat \"\$TOK_FILE\"; echo \"JARVIS_TOKEN_END\"; fi")
        }

        val (ok, output) = runTermux(app, startScript, timeoutMs = 40_000L)
        if (!ok) {
            publishState(app, WhatsAppRuntimeState.RUNTIME_ERROR, detail = "Could not start wa-mcp supervisor in Termux.", error = "supervisor_start_failed")
            return Result.failure(IllegalStateException("Could not start wa-mcp supervisor."))
        }

        val token = WhatsAppRuntimeParser.extractToken(output)
        if (!token.isNullOrBlank()) {
            saveMcpConfig(app, port, token)
        }

        // Wait up to 20s for real /health 200.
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
        return when {
            connected -> {
                val masked = WhatsAppRuntimeParser.maskJid(jid) ?: lastJidMasked(app)
                saveConnected(app, masked)
                publishState(
                    app,
                    WhatsAppRuntimeState.CONNECTED,
                    detail = "Connected · ${status.toolCount.coerceAtLeast(toolCount)} real MCP tools loaded in Chatbox",
                    error = null,
                    qrPayload = null,
                    pairCode = null,
                    binariesInstalled = true,
                    sessionDbExists = true,
                    supervisorRunning = true,
                    mcpHealthy = true,
                    bridgeAlive = true,
                    accountJid = masked,
                    toolCount = status.toolCount.coerceAtLeast(toolCount)
                )
                Result.success(Unit)
            }
            expired -> {
                publishState(app, WhatsAppRuntimeState.SESSION_EXPIRED, detail = "WhatsApp session expired or unlinked. Re-pair required.", error = "session_expired", mcpHealthy = true, bridgeAlive = false, toolCount = status.toolCount)
                Result.failure(IllegalStateException("WhatsApp session expired."))
            }
            else -> {
                publishState(app, WhatsAppRuntimeState.RECONNECTING, detail = "MCP server live (${status.toolCount} tools); waiting for WhatsApp connection…", error = null, mcpHealthy = true, bridgeAlive = false, supervisorRunning = true, toolCount = status.toolCount)
                Result.success(Unit)
            }
        }
    }

    suspend fun reconnect(context: Context): Result<Unit> = opMutex.withLock {
        val app = context.applicationContext
        publishState(app, WhatsAppRuntimeState.RECONNECTING, detail = "Restarting wa-mcp service and verifying WhatsApp session…", error = null)
        stopSupervisorInsideTermux(app)
        delay(800L)
        startServiceAndConnectLocked(app)
    }

    /** Stops the runtime cleanly; optionally invokes upstream `session_logout` to unlink WhatsApp. */
    suspend fun disconnect(context: Context, logoutAccount: Boolean = false): Result<Unit> = opMutex.withLock {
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
        stopSupervisorInsideTermux(app)
        runTermux(app, "rm -f \"\$HOME/.local/share/jarvis-wa-mcp/enabled\"", timeoutMs = 10_000L)

        McpConfigStore.get(app).remove(WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)
        McpRuntime.refreshServer(app, WhatsAppRuntimeSnapshot.MCP_SERVER_KEY)

        publishState(
            app,
            WhatsAppRuntimeState.DISCONNECTED,
            detail = if (logoutAccount) "Disconnected and unlinked WhatsApp device." else "Runtime stopped. Saved session preserved for quick reconnect.",
            error = null,
            qrPayload = null,
            pairCode = null,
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
        if (TermuxBackend.isInstalled(app) && TermuxBackend.hasRunCommandPermission(app) && _state.value.binariesInstalled) {
            appendLog("Watchdog: wa-mcp health check failed; attempting automatic recovery.")
            startServiceAndConnect(app)
        }
    }

    private suspend fun stopSupervisorInsideTermux(app: Context) {
        val stopScript = buildString {
            appendLine("BASE=\"\$HOME/.local/share/jarvis-wa-mcp\"")
            appendLine("mkdir -p \"\$BASE\"")
            appendLine("touch \"\$BASE/stop.requested\"")
            appendLine("if [ -f \"\$BASE/wa-mcp.pid\" ]; then kill \"\$(cat \"\$BASE/wa-mcp.pid\" 2>/dev/null)\" 2>/dev/null || true; fi")
            appendLine("if [ -f \"\$BASE/supervisor.pid\" ]; then kill \"\$(cat \"\$BASE/supervisor.pid\" 2>/dev/null)\" 2>/dev/null || true; fi")
            appendLine("sleep 1")
            appendLine("rm -f \"\$BASE/wa-mcp.pid\" \"\$BASE/supervisor.pid\"")
        }
        runTermux(app, stopScript, timeoutMs = 15_000L)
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

    private suspend fun runTermux(
        app: Context,
        script: String,
        timeoutMs: Long,
        onChunk: ((String) -> Unit)? = null
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        try {
            val cmd = TermuxBackend(app).launch(script, File(app.filesDir, "termux"), emptyMap()) { chunk ->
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

    private fun writeSupervisorShellBlock(): String = """
cat > "${'$'}BASE/supervisor.sh" <<'SUPEOF'
#!/data/data/com.termux/files/usr/bin/bash
set -u
BASE_DIR="${'$'}HOME/.local/share/jarvis-wa-mcp"
BIN="${'$'}BASE_DIR/bin/wa-mcp"
BRIDGE="${'$'}BASE_DIR/bin/wa-bridge"
DATA="${'$'}BASE_DIR/data"
LOG="${'$'}BASE_DIR/logs/wa-mcp.log"
LOCK="${'$'}BASE_DIR/supervisor.lock"
PIDFILE="${'$'}BASE_DIR/supervisor.pid"
CHILD_PIDFILE="${'$'}BASE_DIR/wa-mcp.pid"
STOPFILE="${'$'}BASE_DIR/stop.requested"
PORT="${'$'}{WA_SERVICE_PORT:-47311}"
mkdir -p "${'$'}DATA" "${'$'}BASE_DIR/logs"
rm -f "${'$'}STOPFILE"
exec 9>"${'$'}LOCK"
if ! flock -n 9; then exit 0; fi
echo "${'$'}${'$'}" > "${'$'}PIDFILE"
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock >/dev/null 2>&1 || true
cleanup() {
  [ -f "${'$'}CHILD_PIDFILE" ] && kill "${'$'}(cat "${'$'}CHILD_PIDFILE" 2>/dev/null)" 2>/dev/null || true
  rm -f "${'$'}CHILD_PIDFILE" "${'$'}PIDFILE"
  command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock >/dev/null 2>&1 || true
}
trap cleanup EXIT INT TERM
backoff=2
while [ ! -f "${'$'}STOPFILE" ]; do
  "${'$'}BIN" --data-dir "${'$'}DATA" --bridge "${'$'}BRIDGE" service --port "${'$'}PORT" >> "${'$'}LOG" 2>&1 &
  child=${'$'}!
  echo "${'$'}child" > "${'$'}CHILD_PIDFILE"
  wait "${'$'}child"
  rc=${'$'}?
  rm -f "${'$'}CHILD_PIDFILE"
  [ -f "${'$'}STOPFILE" ] && break
  echo "${'$'}(date -Iseconds) wa-mcp exited (${'$'}rc); retry in ${'$'}backoff s" >> "${'$'}LOG"
  sleep "${'$'}backoff"
  backoff=${'$'}(( backoff * 2 ))
  [ "${'$'}backoff" -gt 120 ] && backoff=120
done
SUPEOF
chmod +x "${'$'}BASE/supervisor.sh"
cat > "${'$'}HOME/.termux/boot/jarvis-wa-mcp.sh" <<'BOOTEOF'
#!/data/data/com.termux/files/usr/bin/bash
BASE_DIR="${'$'}HOME/.local/share/jarvis-wa-mcp"
if [ -f "${'$'}BASE_DIR/enabled" ] && [ -x "${'$'}BASE_DIR/supervisor.sh" ]; then
  nohup "${'$'}BASE_DIR/supervisor.sh" >/dev/null 2>&1 </dev/null &
fi
BOOTEOF
chmod +x "${'$'}HOME/.termux/boot/jarvis-wa-mcp.sh"
""".trimIndent()

    private const val QR_PATCH = """diff --git a/crates/wa-mcp/src/main.rs b/crates/wa-mcp/src/main.rs
index 557c801..848e9ce 100644
--- a/crates/wa-mcp/src/main.rs
+++ b/crates/wa-mcp/src/main.rs
@@ -558,13 +558,21 @@ async fn event_loop(
                         eprintln!("[{}] code d'appairage : {}", p.account, p.code);
                         eprintln!("  WhatsApp > Appareils connectés > Connecter un appareil > Connecter avec le numéro de téléphone");
                     }
-                    BridgeEvent::PairSuccess(p) => eprintln!("[{}] appairé : {}", p.account, p.jid),
+                    BridgeEvent::PairSuccess(p) => {
+                        if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+                            eprintln!("JARVIS_PAIR_STATE:{}:pair_success:{}", p.account, p.jid);
+                        }
+                        eprintln!("[{}] appairé : {}", p.account, p.jid);
+                    }
                     BridgeEvent::Connection(c) => {
                         let (account, state, detail) = (c.account.clone(), c.state(), c.detail.clone());
                         let jid = c.jid.clone();
                         ingest.connection(c).await?;
                         match state {
                             State::Connected => {
+                                if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+                                    eprintln!("JARVIS_PAIR_STATE:{account}:connected:{jid}");
+                                }
                                 eprintln!("[{account}] connecté ({jid})");
                                 if is_target(&account) {
                                     match std::mem::replace(&mut mode, Mode::Run) {
@@ -580,6 +588,9 @@ async fn event_loop(
                                 }
                             }
                             State::LoggedOut | State::StreamReplaced | State::ClientOutdated => {
+                                if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+                                    eprintln!("JARVIS_PAIR_STATE:{account}:{}:{detail}", state.as_str_name().to_lowercase());
+                                }
                                 eprintln!("[{account}] {} : {detail}", state.as_str_name());
                                 if is_target(&account) {
                                     bail!("compte {account} arrêté : {} {detail}", state.as_str_name());
@@ -603,6 +614,9 @@ async fn event_loop(
 }
 
 fn print_qr(account: &str, code: &str) {
+    if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+        eprintln!("JARVIS_QR_DATA:{account}:{code}");
+    }
     use qrcode::render::unicode::Dense1x2;
     match qrcode::QrCode::new(code) {
         Ok(qr) => {
"""
}
