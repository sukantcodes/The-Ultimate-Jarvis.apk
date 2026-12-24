package com.jarvis.assistant.agents.opencode

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.agents.core.AgentIntegration
import com.jarvis.assistant.agents.model.AgentCliJobSnapshot
import com.jarvis.assistant.agents.model.AgentConnectionState
import com.jarvis.assistant.agents.model.AgentConversation
import com.jarvis.assistant.agents.model.AgentCustomModel
import com.jarvis.assistant.agents.model.AgentCustomProvider
import com.jarvis.assistant.agents.model.AgentDiagnostics
import com.jarvis.assistant.agents.model.AgentKind
import com.jarvis.assistant.agents.model.AgentMcpServer
import com.jarvis.assistant.agents.model.AgentMessage
import com.jarvis.assistant.agents.model.AgentModelInfo
import com.jarvis.assistant.agents.model.AgentPermissionRequest
import com.jarvis.assistant.agents.model.AgentProviderInfo
import com.jarvis.assistant.agents.model.AgentRoleInfo
import com.jarvis.assistant.agents.model.AgentRuntimeMode
import com.jarvis.assistant.agents.model.AgentRuntimeStatus
import com.jarvis.assistant.agents.model.AgentUninstallInfo
import com.jarvis.assistant.agents.model.OpenCodeReleaseInfo
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.tools.SecretRedactor
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Simplified single-source-of-truth setup state for the redesigned Agents Mode UI. */
enum class AgentsSetupPhase {
    CHECKING,
    WORKSPACE_MISSING,
    BRIDGE_STOPPED,
    OPENCODE_DISABLED,
    NOT_INSTALLED,
    INSTALLING,
    INSTALL_VERIFIED,
    STARTING,
    READY,
    ERROR
}

data class AgentsSetupState(
    val phase: AgentsSetupPhase = AgentsSetupPhase.CHECKING,
    val title: String = "Connecting to OpenCode",
    val message: String = "Checking JARVIS WorkSpace runtime…",
    val progressLabel: String = "",
    val canRetry: Boolean = false
)

/**
 * Full production OpenCode [AgentIntegration] backend for JARVIS Agents Mode.
 *
 * Completely independent from Main Chat (`ChatRepository`, `ProviderChatEngine`, `AppPreferences`):
 * holds its own conversations, messages, streaming SSE loop, model/provider/variant state,
 * tool events, permission approvals, MCP controls, and local persistence.
 *
 * Process-scoped via [getInstance] so navigating between Main Chat, Agents Mode, and other
 * screens never drops an active OpenCode stream or resets conversation state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenCodeAgentBackend private constructor(context: Context) : AgentIntegration {

    override val kind: AgentKind = AgentKind.OPENCODE

    private val appContext = context.applicationContext
    val prefs = OpenCodePreferences(appContext)
    val store = OpenCodeSessionStore(appContext)
    val usageTracker = OpenCodeUsageTracker(appContext)
    private val localRuntime = OpenCodeLocalRuntime(appContext, prefs)
    private val redactor = SecretRedactor()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val worker = Dispatchers.Default.limitedParallelism(1)

    val client = OpenCodeProtocolClient(
        configProvider = ::resolveEndpoint,
        redactor = redactor
    )

    private val _connectionState = MutableStateFlow(AgentConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<AgentConnectionState> = _connectionState.asStateFlow()

    private val _runtimeStatus = MutableStateFlow(AgentRuntimeStatus())
    override val runtimeStatus: StateFlow<AgentRuntimeStatus> = _runtimeStatus.asStateFlow()

    private val _conversations = MutableStateFlow<List<AgentConversation>>(emptyList())
    override val conversations: StateFlow<List<AgentConversation>> = _conversations.asStateFlow()

    private val _currentConversation = MutableStateFlow<AgentConversation?>(null)
    override val currentConversation: StateFlow<AgentConversation?> = _currentConversation.asStateFlow()

    private val _messages = MutableStateFlow<List<AgentMessage>>(emptyList())
    override val messages: StateFlow<List<AgentMessage>> = _messages.asStateFlow()

    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error: StateFlow<String?> = _error.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    override val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _providers = MutableStateFlow<List<AgentProviderInfo>>(emptyList())
    override val providers: StateFlow<List<AgentProviderInfo>> = _providers.asStateFlow()

    private val _models = MutableStateFlow<List<AgentModelInfo>>(emptyList())
    override val models: StateFlow<List<AgentModelInfo>> = _models.asStateFlow()

    private val _isRefreshingModels = MutableStateFlow(false)
    override val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()

    private val _selectedModelId = MutableStateFlow(prefs.defaultModelId.value)
    override val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()

    private val _selectedVariant = MutableStateFlow(prefs.variantFor(prefs.defaultModelId.value))
    override val selectedVariant: StateFlow<String?> = _selectedVariant.asStateFlow()

    private val _agentRoles = MutableStateFlow(
        listOf(
            AgentRoleInfo("build", "Build", "Full editing and command execution"),
            AgentRoleInfo("plan", "Plan", "Read-only planning and analysis")
        )
    )
    override val agentRoles: StateFlow<List<AgentRoleInfo>> = _agentRoles.asStateFlow()

    private val _activeRole = MutableStateFlow(prefs.activeRole.value)
    override val activeRole: StateFlow<String> = _activeRole.asStateFlow()

    private val _pendingPermissions = MutableStateFlow<List<AgentPermissionRequest>>(emptyList())
    override val pendingPermissions: StateFlow<List<AgentPermissionRequest>> = _pendingPermissions.asStateFlow()

    private val _customProviders = MutableStateFlow<List<AgentCustomProvider>>(emptyList())
    override val customProviders: StateFlow<List<AgentCustomProvider>> = _customProviders.asStateFlow()

    private val _mcpServers = MutableStateFlow<List<AgentMcpServer>>(emptyList())
    override val mcpServers: StateFlow<List<AgentMcpServer>> = _mcpServers.asStateFlow()

    private val _cliJob = MutableStateFlow<AgentCliJobSnapshot?>(null)
    override val cliJob: StateFlow<AgentCliJobSnapshot?> = _cliJob.asStateFlow()

    private val _setupState = MutableStateFlow(AgentsSetupState())
    val setupState: StateFlow<AgentsSetupState> = _setupState.asStateFlow()

    val usageSnapshot: StateFlow<OpenCodeUsageSnapshot?> = usageTracker.snapshot

    private val _diagnostics = MutableStateFlow(
        AgentDiagnostics(
            agent = AgentKind.OPENCODE,
            mode = prefs.runtimeMode.value,
            connectionState = AgentConnectionState.DISCONNECTED,
            status = AgentRuntimeStatus(),
            endpointLabel = "",
            modelCount = 0,
            providerCount = 0,
            sessionCount = 0
        )
    )
    override val diagnostics: StateFlow<AgentDiagnostics> = _diagnostics.asStateFlow()

    // Single-worker transcript state
    private val fold = OpenCodeTranscriptFold()
    private val localSessions = LinkedHashMap<String, AgentConversation>()
    private val activeServerSessions = ConcurrentHashMap.newKeySet<String>()
    private val recentLogs = ArrayDeque<String>()
    private var defaultServerModelId: String? = null
    private var eventStreamConnected = false
    private var eventJob: Job? = null
    private var pollJob: Job? = null
    private var cliPollJob: Job? = null
    private val modelRefreshSeq = AtomicLong(0L)
    private val sessionLoadSeq = AtomicLong(0L)
    private val activePromptBySession = ConcurrentHashMap<String, Pair<String, String>>()
    private val completedUsageIds = ConcurrentHashMap.newKeySet<String>()
    private val initialized = AtomicBoolean(false)
    private val installVerificationPending = AtomicBoolean(false)

    init {
        restoreLocalState()
        scope.launch {
            runCatching { AuthManager.init(appContext) }
            AuthManager.session.collect { session ->
                usageTracker.syncActiveUser(session?.userId)
                if (session != null) {
                    usageTracker.refreshStatus()
                }
            }
        }
    }

    private fun restoreLocalState() {
        val saved = store.loadSessions()
        synchronized(localSessions) {
            for (c in saved) localSessions[c.id] = c
        }
        publishConversations()
        val lastId = prefs.lastSessionId.value
        val active = saved.firstOrNull { it.id == lastId } ?: saved.firstOrNull()
        if (active != null) {
            _currentConversation.value = active
            _selectedModelId.value = prefs.sessionModel(active.id) ?: active.modelId.ifBlank { prefs.defaultModelId.value }
            _selectedVariant.value = prefs.sessionVariant(active.id) ?: active.variant ?: prefs.variantFor(_selectedModelId.value)
            _activeRole.value = active.agentRole.ifBlank { prefs.activeRole.value }
            _messages.value = store.loadMessages(active.id)
        }
        if (prefs.runtimeMode.value != AgentRuntimeMode.BRIDGE_HTTP) {
            _customProviders.value = store.loadLocalCustomProviders()
        }
        emitDiagnostics()
    }

    fun resolveEndpoint(): OpenCodeEndpointConfig = when (prefs.runtimeMode.value) {
        AgentRuntimeMode.BRIDGE_HTTP -> {
            val headers = prefs.workspaceBridgeHeaders()
            OpenCodeEndpointConfig(
                mode = AgentRuntimeMode.BRIDGE_HTTP,
                baseUrl = prefs.bridgeUrl.value,
                bearerOrAgToken = prefs.loadBridgeToken(),
                framedHeaderName = headers.first,
                edgeHeaderName = headers.second,
                edgeHeaderValue = headers.third
            )
        }
        AgentRuntimeMode.DIRECT_OPENCODE -> OpenCodeEndpointConfig(
            mode = AgentRuntimeMode.DIRECT_OPENCODE,
            baseUrl = prefs.directServerUrl.value,
            basicPassword = prefs.loadDirectPassword()
        )
        AgentRuntimeMode.TERMUX_LOCAL -> {
            val port = prefs.termuxServerPort()
            OpenCodeEndpointConfig(
                mode = AgentRuntimeMode.TERMUX_LOCAL,
                baseUrl = if (port in 1..65535) "http://127.0.0.1:$port" else "",
                basicPassword = prefs.loadTermuxServerPassword()
            )
        }
    }

    private fun addLog(line: String) {
        val safe = redactor.redact(line).trim()
        if (safe.isEmpty()) return
        synchronized(recentLogs) {
            recentLogs.addLast(safe)
            while (recentLogs.size > 60) recentLogs.removeFirst()
        }
        emitDiagnostics()
    }

    private fun emitDiagnostics() {
        val cfg = resolveEndpoint()
        val logsCopy = synchronized(recentLogs) { recentLogs.toList() }
        _diagnostics.value = AgentDiagnostics(
            agent = AgentKind.OPENCODE,
            mode = cfg.mode,
            connectionState = _connectionState.value,
            status = _runtimeStatus.value,
            endpointLabel = cfg.baseUrl.ifBlank { "Not configured" },
            modelCount = _models.value.size,
            providerCount = _providers.value.size,
            sessionCount = _conversations.value.size,
            lastError = _error.value,
            eventStreamConnected = eventStreamConnected,
            recentLogs = logsCopy
        )
    }

    fun ensureConnectedOnce() {
        if (initialized.compareAndSet(false, true)) {
            connect()
        } else if (_setupState.value.phase != AgentsSetupPhase.READY &&
            _setupState.value.phase != AgentsSetupPhase.INSTALLING &&
            _setupState.value.phase != AgentsSetupPhase.STARTING
        ) {
            connect()
        }
    }

    internal fun shouldAutoDiscoverWorkspace(): Boolean {
        val mode = prefs.runtimeMode.value
        val hasManualDirect = prefs.isRuntimeModePinned &&
            mode == AgentRuntimeMode.DIRECT_OPENCODE &&
            prefs.directServerUrl.value.isNotBlank()
        val hasManualTermux = prefs.isRuntimeModePinned &&
            mode == AgentRuntimeMode.TERMUX_LOCAL
        val hasManualBridge = prefs.isRuntimeModePinned &&
            mode == AgentRuntimeMode.BRIDGE_HTTP &&
            prefs.hasBridgeToken() &&
            !WorkspaceOpenCodeShareClient.isStaleBridgeUrl(prefs.bridgeUrl.value)
        return !hasManualDirect && !hasManualTermux && !hasManualBridge
    }

    private fun applyWorkspaceConfig(config: WorkspaceOpenCodeShareClient.Config): Boolean {
        val saved = prefs.saveWorkspaceBridgeHeaders(
            config.framedHeaderName,
            config.edgeHeaderName.orEmpty(),
            config.edgeHeaderValue.orEmpty()
        )
        if (!saved) return false
        prefs.setBridgeUrl(config.bridgeUrl)
        prefs.setRuntimeMode(AgentRuntimeMode.BRIDGE_HTTP, userPinned = false)
        return true
    }

    suspend fun importWorkspaceBridge(): Result<Unit> = runCatching {
        when (val disc = WorkspaceOpenCodeShareClient(appContext).discoverState()) {
            is WorkspaceOpenCodeShareClient.Discovery.Ready -> {
                check(applyWorkspaceConfig(disc.config)) {
                    "Secure storage is unavailable; refusing to import Workspace bridge credentials."
                }
            }
            is WorkspaceOpenCodeShareClient.Discovery.NeedsInstall -> {
                check(applyWorkspaceConfig(disc.config)) {
                    "Secure storage is unavailable; refusing to import Workspace bridge credentials."
                }
            }
            is WorkspaceOpenCodeShareClient.Discovery.BridgeStopped -> {
                error("Open JARVIS WorkSpace once so its OpenCode bridge is running.")
            }
            WorkspaceOpenCodeShareClient.Discovery.OpenCodeDisabled -> {
                error("OpenCode is turned off in JARVIS WorkSpace settings.")
            }
            WorkspaceOpenCodeShareClient.Discovery.WorkspaceNotInstalled -> {
                error("JARVIS WorkSpace is not installed on this device.")
            }
            is WorkspaceOpenCodeShareClient.Discovery.Unavailable -> {
                error(disc.reason)
            }
        }
    }

    private fun updateSetup(
        phase: AgentsSetupPhase,
        title: String,
        message: String,
        progressLabel: String = "",
        canRetry: Boolean = false
    ) {
        _setupState.value = AgentsSetupState(
            phase = phase,
            title = title,
            message = message,
            progressLabel = progressLabel,
            canRetry = canRetry
        )
    }

    override fun connect() {
        if (_cliJob.value?.running == true) {
            return
        }
        _connectionState.value = AgentConnectionState.CHECKING
        _error.value = null
        updateSetup(
            phase = AgentsSetupPhase.CHECKING,
            title = "Checking OpenCode",
            message = "Connecting to JARVIS WorkSpace runtime…"
        )
        emitDiagnostics()
        scope.launch {
            if (shouldAutoDiscoverWorkspace()) {
                when (val disc = WorkspaceOpenCodeShareClient(appContext).discoverState()) {
                    is WorkspaceOpenCodeShareClient.Discovery.Ready -> {
                        if (!applyWorkspaceConfig(disc.config)) {
                            _connectionState.value = AgentConnectionState.ERROR
                            _error.value = "Secure storage is unavailable."
                            updateSetup(
                                AgentsSetupPhase.ERROR,
                                "Secure Storage Unavailable",
                                "Restart JARVIS and try again.",
                                canRetry = true
                            )
                            emitDiagnostics()
                            return@launch
                        }
                    }
                    is WorkspaceOpenCodeShareClient.Discovery.NeedsInstall -> {
                        if (!applyWorkspaceConfig(disc.config)) {
                            _connectionState.value = AgentConnectionState.ERROR
                            _error.value = "Secure storage is unavailable."
                            updateSetup(
                                AgentsSetupPhase.ERROR,
                                "Secure Storage Unavailable",
                                "Restart JARVIS and try again.",
                                canRetry = true
                            )
                            emitDiagnostics()
                            return@launch
                        }
                        _runtimeStatus.value = AgentRuntimeStatus(
                            installed = false,
                            running = false,
                            serverUrl = disc.config.bridgeUrl
                        )
                        _connectionState.value = AgentConnectionState.OFFLINE
                        updateSetup(
                            AgentsSetupPhase.NOT_INSTALLED,
                            "Install OpenCode",
                            "Uses JARVIS WorkSpace's runtime — zero duplicate downloads."
                        )
                        emitDiagnostics()
                        return@launch
                    }
                    is WorkspaceOpenCodeShareClient.Discovery.BridgeStopped -> {
                        _runtimeStatus.value = AgentRuntimeStatus(
                            installed = disc.opencodeInstalled,
                            running = false
                        )
                        _connectionState.value = AgentConnectionState.OFFLINE
                        val msg = if (disc.opencodeInstalled) {
                            "Open JARVIS WorkSpace to wake up its OpenCode bridge, then tap Start."
                        } else {
                            "Open JARVIS WorkSpace once to initialize its runtime."
                        }
                        _error.value = msg
                        updateSetup(
                            AgentsSetupPhase.BRIDGE_STOPPED,
                            "Open WorkSpace",
                            msg,
                            canRetry = true
                        )
                        emitDiagnostics()
                        return@launch
                    }
                    WorkspaceOpenCodeShareClient.Discovery.OpenCodeDisabled -> {
                        _connectionState.value = AgentConnectionState.OFFLINE
                        val msg = "OpenCode is turned off in JARVIS WorkSpace. Enable it in WorkSpace and return."
                        _error.value = msg
                        updateSetup(
                            AgentsSetupPhase.OPENCODE_DISABLED,
                            "OpenCode Disabled",
                            msg,
                            canRetry = true
                        )
                        emitDiagnostics()
                        return@launch
                    }
                    WorkspaceOpenCodeShareClient.Discovery.WorkspaceNotInstalled -> {
                        _connectionState.value = AgentConnectionState.OFFLINE
                        val msg = "Install JARVIS WorkSpace to use OpenCode with shared providers and zero duplicate setup."
                        _error.value = msg
                        updateSetup(
                            AgentsSetupPhase.WORKSPACE_MISSING,
                            "WorkSpace Required",
                            msg,
                            canRetry = true
                        )
                        emitDiagnostics()
                        return@launch
                    }
                    is WorkspaceOpenCodeShareClient.Discovery.Unavailable -> {
                        addLog("Workspace bridge discovery unavailable: ${disc.reason}")
                        if (!prefs.isRuntimeModePinned && !prefs.hasBridgeToken()) {
                            _connectionState.value = AgentConnectionState.OFFLINE
                            _error.value = disc.reason
                            updateSetup(
                                AgentsSetupPhase.ERROR,
                                "Cannot Reach WorkSpace",
                                disc.reason,
                                canRetry = true
                            )
                            emitDiagnostics()
                            return@launch
                        }
                    }
                }
            }

            val mode = prefs.runtimeMode.value
            when (mode) {
                AgentRuntimeMode.TERMUX_LOCAL -> {
                    val status = localRuntime.probeEnvironment()
                    _runtimeStatus.value = status
                    status.error?.let { addLog(it) }
                    when {
                        status.running -> {
                            _connectionState.value = AgentConnectionState.CONNECTED
                            _error.value = null
                            updateSetup(AgentsSetupPhase.READY, "OpenCode Ready", "Connected")
                            startEventStream()
                            refreshAllInternal()
                            usageTracker.refreshStatus()
                        }
                        status.archTarget == null -> {
                            _connectionState.value = AgentConnectionState.UNSUPPORTED
                            _error.value = status.error
                            updateSetup(
                                AgentsSetupPhase.ERROR,
                                "Unsupported Device",
                                status.error ?: "This CPU architecture is not supported.",
                                canRetry = false
                            )
                        }
                        status.installed -> {
                            _connectionState.value = AgentConnectionState.OFFLINE
                            _error.value = null
                            updateSetup(
                                AgentsSetupPhase.INSTALL_VERIFIED,
                                "OpenCode Installed",
                                "Ready to start. Tap Start to begin coding."
                            )
                        }
                        else -> {
                            _connectionState.value = AgentConnectionState.OFFLINE
                            _error.value = status.error
                            updateSetup(
                                AgentsSetupPhase.NOT_INSTALLED,
                                "Install OpenCode",
                                status.error ?: "Install OpenCode to get started."
                            )
                        }
                    }
                }
                AgentRuntimeMode.BRIDGE_HTTP, AgentRuntimeMode.DIRECT_OPENCODE -> {
                    connectHttpWithAutoRefresh(mode, allowHeaderRefresh = mode == AgentRuntimeMode.BRIDGE_HTTP)
                }
            }
            emitDiagnostics()
        }
    }

    private suspend fun connectHttpWithAutoRefresh(mode: AgentRuntimeMode, allowHeaderRefresh: Boolean) {
        val ep = resolveEndpoint()
        if (ep.baseUrl.isBlank()) {
            _connectionState.value = AgentConnectionState.DISCONNECTED
            _error.value = "Set a ${mode.label} URL in Advanced Options."
            updateSetup(
                AgentsSetupPhase.ERROR,
                "Server Not Configured",
                "Open WorkSpace or configure a server in Advanced Options.",
                canRetry = true
            )
            return
        }
        val res = client.status()
        res.onSuccess { st ->
            _runtimeStatus.value = st
            st.logs.forEach { addLog(it) }
            val verifyingInstall = installVerificationPending.getAndSet(false)
            when {
                st.running -> {
                    _connectionState.value = AgentConnectionState.CONNECTED
                    _error.value = null
                    updateSetup(AgentsSetupPhase.READY, "OpenCode Ready", "Connected")
                    startEventStream()
                    refreshAllInternal()
                    usageTracker.refreshStatus()
                }
                !st.installed -> {
                    _connectionState.value = AgentConnectionState.OFFLINE
                    if (verifyingInstall) {
                        val msg = st.error ?: "Installation finished, but OpenCode could not be verified. Please retry."
                        _error.value = msg
                        updateSetup(AgentsSetupPhase.ERROR, "Verification Failed", msg, canRetry = true)
                    } else {
                        _error.value = null
                        updateSetup(
                            AgentsSetupPhase.NOT_INSTALLED,
                            "Install OpenCode",
                            "Uses JARVIS WorkSpace's runtime — zero duplicate downloads."
                        )
                    }
                }
                st.starting -> {
                    _connectionState.value = AgentConnectionState.STARTING
                    _notice.value = "OpenCode server is starting…"
                    updateSetup(
                        AgentsSetupPhase.STARTING,
                        "Starting OpenCode",
                        "Preparing your coding environment…"
                    )
                    pollUntilStarted()
                }
                else -> {
                    _connectionState.value = AgentConnectionState.OFFLINE
                    _error.value = null
                    updateSetup(
                        AgentsSetupPhase.INSTALL_VERIFIED,
                        if (verifyingInstall) "Installation Verified" else "OpenCode Ready",
                        if (verifyingInstall) "OpenCode is installed and verified. Tap Start to begin."
                        else "Installed${st.version?.let { " (v$it)" } ?: ""}. Tap Start to begin."
                    )
                }
            }
        }.onFailure { e ->
            // If WorkSpace restarted and rotated its bridge headers, silently refresh once and retry.
            if (allowHeaderRefresh && e is OpenCodeAuthException) {
                val disc = WorkspaceOpenCodeShareClient(appContext).discoverState()
                if (disc is WorkspaceOpenCodeShareClient.Discovery.Ready ||
                    disc is WorkspaceOpenCodeShareClient.Discovery.NeedsInstall
                ) {
                    val cfg = if (disc is WorkspaceOpenCodeShareClient.Discovery.Ready) disc.config else (disc as WorkspaceOpenCodeShareClient.Discovery.NeedsInstall).config
                    if (applyWorkspaceConfig(cfg)) {
                        addLog("Refreshed rotated WorkSpace bridge credentials; retrying.")
                        connectHttpWithAutoRefresh(mode, allowHeaderRefresh = false)
                        return
                    }
                }
            }
            val msg = redactor.redact(e.message ?: "Connection failed")
            _connectionState.value = if (e is OpenCodeUnavailableException && e.outdated) {
                AgentConnectionState.UNSUPPORTED
            } else AgentConnectionState.OFFLINE
            _error.value = msg
            updateSetup(
                AgentsSetupPhase.ERROR,
                "Connection Failed",
                msg,
                canRetry = true
            )
            addLog("Connect failed: $msg")
        }
    }

    private fun pollUntilStarted() {
        pollJob?.cancel()
        pollJob = scope.launch {
            repeat(20) {
                delay(1_200L)
                val st = client.status().getOrNull() ?: return@repeat
                _runtimeStatus.value = st
                if (st.running) {
                    _connectionState.value = AgentConnectionState.CONNECTED
                    _error.value = null
                    _notice.value = null
                    updateSetup(AgentsSetupPhase.READY, "OpenCode Ready", "Connected")
                    startEventStream()
                    refreshAllInternal()
                    usageTracker.refreshStatus()
                    emitDiagnostics()
                    return@launch
                }
                if (!st.starting) {
                    _connectionState.value = AgentConnectionState.OFFLINE
                    val err = st.error ?: "OpenCode stopped before becoming ready."
                    _error.value = err
                    updateSetup(AgentsSetupPhase.ERROR, "Start Failed", err, canRetry = true)
                    emitDiagnostics()
                    return@launch
                }
            }
            _connectionState.value = AgentConnectionState.ERROR
            _error.value = "OpenCode took too long to start. Please try again."
            updateSetup(
                AgentsSetupPhase.ERROR,
                "Startup Timed Out",
                "OpenCode took too long to start. Tap Retry.",
                canRetry = true
            )
            emitDiagnostics()
        }
    }

    override fun disconnect() {
        eventJob?.cancel(); eventJob = null
        pollJob?.cancel(); pollJob = null
        eventStreamConnected = false
        _connectionState.value = AgentConnectionState.DISCONNECTED
        emitDiagnostics()
    }

    override fun refreshAll() {
        scope.launch { refreshAllInternal() }
    }

    private suspend fun refreshAllInternal() {
        refreshModelsInternal()
        refreshRolesInternal()
        refreshSessionsInternal()
        refreshCustomProvidersInternal()
        refreshMcpInternal()
        _currentConversation.value?.takeIf { it.existsOnServer }?.let { loadConversationFromServer(it.id) }
        emitDiagnostics()
    }

    override fun refreshModels() {
        scope.launch { refreshModelsInternal() }
    }

    private suspend fun refreshModelsInternal(allowHeaderRefresh: Boolean = true) {
        val seq = modelRefreshSeq.incrementAndGet()
        _isRefreshingModels.value = true
        try {
            for (attempt in 0 until 3) {
                if (modelRefreshSeq.get() != seq) return
                var authError: OpenCodeAuthException? = null
                val provs = client.listProviders().getOrElse { e ->
                    if (e is OpenCodeAuthException) authError = e
                    if (attempt == 2) addLog("Providers refresh failed: ${e.message}")
                    emptyList()
                }
                val defId = client.defaultModelId().getOrNull()
                val nameMap = provs.associate { it.id to it.name }
                val discoveredRes = client.listModels(nameMap, defId)
                if (discoveredRes.exceptionOrNull() is OpenCodeAuthException) {
                    authError = discoveredRes.exceptionOrNull() as OpenCodeAuthException
                }
                if (authError != null && allowHeaderRefresh && prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                    val disc = WorkspaceOpenCodeShareClient(appContext).discoverState()
                    val cfg = when (disc) {
                        is WorkspaceOpenCodeShareClient.Discovery.Ready -> disc.config
                        is WorkspaceOpenCodeShareClient.Discovery.NeedsInstall -> disc.config
                        else -> null
                    }
                    if (cfg != null && applyWorkspaceConfig(cfg)) {
                        addLog("Refreshed rotated WorkSpace bridge credentials during model discovery.")
                        refreshModelsInternal(allowHeaderRefresh = false)
                        return
                    }
                }
                if (modelRefreshSeq.get() != seq) return
                val discovered = discoveredRes.getOrNull().orEmpty()
                if (discovered.isEmpty() && attempt < 2) {
                    delay(1_200L)
                    continue
                }
                if (provs.isNotEmpty() || attempt == 2) _providers.value = provs
                if (discoveredRes.isSuccess) {
                    defaultServerModelId = defId
                    _models.value = discovered
                    if (_selectedModelId.value.isBlank() && !defId.isNullOrBlank()) {
                        _selectedModelId.value = defId
                        _selectedVariant.value = prefs.variantFor(defId)
                    }
                    val chosen = _selectedModelId.value
                    if (chosen.isNotBlank() && discovered.isNotEmpty() && discovered.none { it.id == chosen }) {
                        _notice.value = "Selected model '$chosen' is currently unavailable from OpenCode."
                    } else if (discovered.isEmpty()) {
                        _notice.value = "Connected, but no models are configured yet in WorkSpace OpenCode."
                    }
                } else {
                    _error.value = redactor.redact(discoveredRes.exceptionOrNull()?.message ?: "Could not load models")
                }
                break
            }
        } finally {
            if (modelRefreshSeq.get() == seq) _isRefreshingModels.value = false
            emitDiagnostics()
        }
    }

    private suspend fun refreshRolesInternal() {
        client.listAgents().onSuccess { roles ->
            if (roles.isNotEmpty()) _agentRoles.value = roles
        }
    }

    override fun refreshSessions() {
        scope.launch { refreshSessionsInternal() }
    }

    private suspend fun refreshSessionsInternal() {
        val activeIds = client.activeSessionIds().getOrDefault(emptySet())
        activeServerSessions.clear()
        activeServerSessions.addAll(activeIds)
        val list = client.listSessions(200).getOrElse { e ->
            addLog("Session list failed: ${e.message}")
            return
        }
        synchronized(localSessions) {
            for (o in list) {
                val sid = o.str("id") ?: continue
                val title = o.str("title")?.ifBlank { "Untitled session" } ?: "Untitled session"
                val locDir = o.obj("location")?.str("directory").orEmpty()
                val timeObj = o.obj("time")
                val created = timeObj?.long("created") ?: System.currentTimeMillis()
                val updated = timeObj?.long("updated") ?: created
                val modelObj = o.obj("model")
                val modelRef = OpenCodeTranscriptFold.modelRef(modelObj)
                val existing = localSessions[sid]
                localSessions[sid] = AgentConversation(
                    id = sid,
                    agent = AgentKind.OPENCODE,
                    title = title,
                    workingDirectory = locDir.ifBlank { existing?.workingDirectory.orEmpty() },
                    modelId = prefs.sessionModel(sid) ?: modelRef ?: existing?.modelId.orEmpty(),
                    providerId = (prefs.sessionModel(sid) ?: modelRef ?: existing?.modelId.orEmpty()).substringBefore('/', ""),
                    variant = prefs.sessionVariant(sid) ?: modelObj?.str("variant") ?: existing?.variant,
                    agentRole = o.str("agent") ?: existing?.agentRole ?: prefs.activeRole.value,
                    createdAt = created,
                    updatedAt = updated,
                    isActiveOnServer = sid in activeServerSessions,
                    existsOnServer = true
                )
            }
        }
        publishConversations()
        emitDiagnostics()
    }

    private fun startEventStream() {
        eventJob?.cancel()
        eventJob = scope.launch {
            client.events(
                onConnected = {
                    eventStreamConnected = true
                    _connectionState.value = AgentConnectionState.CONNECTED
                    addLog("Live SSE event stream connected.")
                    _currentConversation.value?.takeIf { it.existsOnServer }?.let { loadConversationFromServer(it.id) }
                    emitDiagnostics()
                },
                onDisconnected = { err ->
                    eventStreamConnected = false
                    if (err != null) addLog("SSE disconnected: ${err.message}")
                    emitDiagnostics()
                }
            ).collect { ev ->
                handleSseEvent(ev)
            }
        }
    }

    private fun handleSseEvent(ev: OpenCodeSseEvent) {
        val currentId = _currentConversation.value?.id
        when (ev.type) {
            "session.execution.started" -> ev.sessionId?.let { activeServerSessions.add(it) }
            "session.execution.succeeded", "session.execution.failed",
            "session.execution.interrupted", "session.idle" -> {
                ev.sessionId?.let { sid ->
                    activeServerSessions.remove(sid)
                    if (ev.type == "session.execution.succeeded" || ev.type == "session.idle") {
                        flushUsageCompletion(sid)
                    }
                }
            }
        }
        if (ev.sessionId == null || ev.sessionId == currentId) {
            scope.launch(worker) {
                val changed = fold.applyEvent(ev.type, ev.data)
                if (changed) {
                    emitFoldState(persist = !fold.isTurnActive)
                }
                if (ev.type == "session.renamed" && !fold.lastTitle.isNullOrBlank() && currentId != null) {
                    updateConversationLocal(currentId) { it.copy(title = fold.lastTitle!!, updatedAt = System.currentTimeMillis()) }
                }
                if (ev.type == "session.model.selected" && !fold.lastModelId.isNullOrBlank() && currentId != null) {
                    val mid = fold.lastModelId!!
                    _selectedModelId.value = mid
                    prefs.setSessionModel(currentId, mid)
                    updateConversationLocal(currentId) { it.copy(modelId = mid, providerId = mid.substringBefore('/')) }
                }
            }
        } else if (ev.type == "session.execution.started" || ev.type == "session.idle") {
            publishConversations()
        }
    }

    private fun emitFoldState(persist: Boolean) {
        val snap = fold.snapshot()
        _messages.value = snap
        _isStreaming.value = fold.isTurnActive
        _notice.value = when {
            fold.compacting -> "Compacting conversation context…"
            !fold.retryNotice.isNullOrBlank() -> fold.retryNotice
            else -> null
        }
        _pendingPermissions.value = fold.pendingPermissions.values.toList()
        val cid = _currentConversation.value?.id
        if (persist && cid != null) {
            scope.launch(Dispatchers.IO) { store.saveMessages(cid, snap) }
        }
    }

    override fun startNewChat() {
        val newId = "ses_${randomId()}"
        val modelId = _selectedModelId.value.ifBlank { defaultServerModelId ?: prefs.defaultModelId.value }
        val conv = AgentConversation(
            id = newId,
            agent = AgentKind.OPENCODE,
            title = "New OpenCode session",
            workingDirectory = prefs.workingDirectory.value,
            modelId = modelId,
            providerId = modelId.substringBefore('/', ""),
            variant = prefs.variantFor(modelId),
            agentRole = _activeRole.value,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            existsOnServer = false
        )
        synchronized(localSessions) { localSessions[newId] = conv }
        _currentConversation.value = conv
        prefs.setLastSessionId(newId)
        publishConversations()
        scope.launch(worker) {
            fold.reset(newId)
            _messages.value = emptyList()
            _pendingPermissions.value = emptyList()
            _isStreaming.value = false
            _notice.value = null
            _error.value = null
        }
    }

    override fun selectConversation(id: String) {
        val conv = synchronized(localSessions) { localSessions[id] } ?: return
        _currentConversation.value = conv
        prefs.setLastSessionId(id)
        val savedModel = prefs.sessionModel(id) ?: conv.modelId.ifBlank { prefs.defaultModelId.value }
        val savedVar = prefs.sessionVariant(id) ?: conv.variant ?: prefs.variantFor(savedModel)
        _selectedModelId.value = savedModel
        _selectedVariant.value = savedVar
        _activeRole.value = conv.agentRole.ifBlank { prefs.activeRole.value }
        _error.value = null
        // Show cached snapshot immediately while refreshing authoritative history from server
        val cached = store.loadMessages(id)
        _messages.value = cached
        scope.launch(worker) {
            if (fold.sessionId != id) {
                fold.reset(id)
                _pendingPermissions.value = emptyList()
                _isStreaming.value = false
            }
        }
        if (conv.existsOnServer && _connectionState.value == AgentConnectionState.CONNECTED) {
            scope.launch { loadConversationFromServer(id) }
        }
    }

    private suspend fun loadConversationFromServer(sessionId: String) {
        val seq = sessionLoadSeq.incrementAndGet()
        _isLoading.value = true
        try {
            val msgs = client.listMessages(sessionId, limit = 120).getOrElse { e ->
                addLog("Load history failed: ${e.message}")
                return
            }
            val perms = client.listPermissions(sessionId).getOrDefault(emptyList())
            val active = client.activeSessionIds().getOrDefault(emptySet()).contains(sessionId)
            if (sessionLoadSeq.get() != seq || _currentConversation.value?.id != sessionId) return
            scope.launch(worker) {
                fold.reset(sessionId)
                fold.loadHistory(msgs, active)
                fold.replacePermissions(perms)
                emitFoldState(persist = true)
            }
        } finally {
            if (sessionLoadSeq.get() == seq) _isLoading.value = false
        }
    }

    override fun sendMessage(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (_connectionState.value != AgentConnectionState.CONNECTED) {
            _error.value = "Connect to an OpenCode runtime before sending messages."
            return
        }
        val activeConv = _currentConversation.value ?: run {
            startNewChat()
            _currentConversation.value ?: return
        }
        val msgId = "msg_${randomId()}"
        val chosenModel = _selectedModelId.value.ifBlank { activeConv.modelId }
        val chosenVariant = _selectedVariant.value

        if (chosenModel.isBlank()) {
            _error.value = "Select a model before sending a message."
            return
        }

        _error.value = null
        scope.launch(worker) {
            // Check per-user quota when signed in and backend enforces limits.
            // Never blocks guest / unconfigured / offline BYOK OpenCode usage.
            when (val reservation = usageTracker.reserveRequest(msgId, chosenModel, source = "agents")) {
                is UsageReservation.LimitExceeded -> {
                    val err = "Usage limit reached (${reservation.snapshot.compactLabel()}). Please wait for reset."
                    fold.addError("Usage limit reached", err)
                    _error.value = err
                    emitFoldState(persist = true)
                    return@launch
                }
                is UsageReservation.Allowed, UsageReservation.Unavailable -> Unit
            }

            if (fold.sessionId != activeConv.id) fold.reset(activeConv.id)
            fold.addLocalPrompt(msgId, clean)
            emitFoldState(persist = true)

            // Re-read authoritative session state inside the serialized worker so rapid double-taps
            // cannot issue duplicate POST /session calls for the same session ID.
            val liveConv = synchronized(localSessions) { localSessions[activeConv.id] } ?: activeConv
            if (!liveConv.existsOnServer) {
                val createdRes = client.createSession(
                    sessionId = liveConv.id,
                    directory = liveConv.workingDirectory.ifBlank { prefs.workingDirectory.value },
                    modelId = chosenModel.ifBlank { null },
                    variant = chosenVariant,
                    agentRole = _activeRole.value,
                    permissionMode = prefs.permissionMode.value
                )
                if (createdRes.isFailure) {
                    val err = redactor.redact(createdRes.exceptionOrNull()?.message ?: "Failed to create session")
                    fold.removeLocalPrompt(msgId)
                    fold.addError("Could not create OpenCode session", err)
                    _error.value = err
                    emitFoldState(persist = true)
                    return@launch
                }
                val titlePreview = clean.lineSequence().firstOrNull()?.take(48).orEmpty().ifBlank { "OpenCode session" }
                updateConversationLocal(activeConv.id) {
                    it.copy(
                        existsOnServer = true,
                        title = if (it.title == "New OpenCode session") titlePreview else it.title,
                        modelId = chosenModel,
                        providerId = chosenModel.substringBefore('/', ""),
                        variant = chosenVariant,
                        updatedAt = System.currentTimeMillis()
                    )
                }
            } else if (chosenModel.isNotBlank() && chosenModel.contains('/')) {
                val modelRes = client.setSessionModel(activeConv.id, chosenModel, chosenVariant)
                if (modelRes.isFailure) {
                    val err = redactor.redact(modelRes.exceptionOrNull()?.message ?: "Model unavailable")
                    fold.removeLocalPrompt(msgId)
                    fold.addError("Model switch failed (not silently replaced)", err)
                    _error.value = err
                    emitFoldState(persist = true)
                    return@launch
                }
            }

            _isStreaming.value = true
            activePromptBySession[activeConv.id] = msgId to chosenModel
            val promptRes = client.sendPrompt(activeConv.id, msgId, clean)
            if (promptRes.isFailure) {
                activePromptBySession.remove(activeConv.id)
                val err = redactor.redact(promptRes.exceptionOrNull()?.message ?: "Prompt rejected")
                fold.removeLocalPrompt(msgId)
                fold.addError("OpenCode rejected the message", err)
                _isStreaming.value = false
                _error.value = err
                emitFoldState(persist = true)
            } else {
                updateConversationLocal(activeConv.id) { it.copy(updatedAt = System.currentTimeMillis()) }
            }
        }
    }

    override fun stopStreaming() {
        val conv = _currentConversation.value ?: return
        scope.launch {
            client.interrupt(conv.id).onFailure { e ->
                _error.value = redactor.redact(e.message ?: "Could not interrupt generation")
            }
        }
    }

    override fun replyPermission(requestId: String, reply: String) {
        val conv = _currentConversation.value ?: return
        scope.launch {
            client.replyPermission(conv.id, requestId, reply).onSuccess {
                scope.launch(worker) {
                    fold.removePermission(requestId, rejected = reply == "reject")
                    emitFoldState(persist = false)
                }
            }.onFailure { e ->
                _error.value = redactor.redact(e.message ?: "Permission reply failed")
            }
        }
    }

    override fun renameConversation(id: String, title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val conv = synchronized(localSessions) { localSessions[id] } ?: return
        scope.launch {
            if (conv.existsOnServer) {
                val r = client.renameSession(id, clean)
                if (r.isFailure) {
                    _error.value = redactor.redact(r.exceptionOrNull()?.message ?: "Rename failed")
                    return@launch
                }
            }
            updateConversationLocal(id) { it.copy(title = clean, updatedAt = System.currentTimeMillis()) }
        }
    }

    override fun deleteConversation(id: String) {
        val conv = synchronized(localSessions) { localSessions[id] } ?: return
        scope.launch {
            if (conv.existsOnServer) {
                val r = client.deleteSession(id)
                if (r.isFailure) {
                    _error.value = redactor.redact(r.exceptionOrNull()?.message ?: "Delete failed")
                    return@launch
                }
            }
            synchronized(localSessions) { localSessions.remove(id) }
            prefs.clearSessionPrefs(id)
            store.deleteSessionData(id)
            publishConversations()
            if (_currentConversation.value?.id == id) {
                val next = _conversations.value.firstOrNull()
                if (next != null) selectConversation(next.id) else startNewChat()
            }
        }
    }

    override fun forkConversation(id: String) {
        val conv = synchronized(localSessions) { localSessions[id] } ?: return
        if (!conv.existsOnServer) {
            _notice.value = "Send at least one message before forking a session."
            return
        }
        scope.launch {
            client.forkSession(id).onSuccess { obj ->
                val newId = obj?.str("id") ?: obj?.obj("data")?.str("id")
                refreshSessionsInternal()
                if (!newId.isNullOrBlank()) selectConversation(newId)
            }.onFailure { e ->
                _error.value = redactor.redact(e.message ?: "Fork failed")
            }
        }
    }

    override fun selectModel(modelId: String) {
        val clean = modelId.trim()
        if (clean.isEmpty()) return
        val variant = prefs.variantFor(clean)
        _selectedModelId.value = clean
        _selectedVariant.value = variant
        prefs.setDefaultModelId(clean)
        val conv = _currentConversation.value ?: return
        prefs.setSessionModel(conv.id, clean)
        prefs.setSessionVariant(conv.id, variant)
        updateConversationLocal(conv.id) {
            it.copy(modelId = clean, providerId = clean.substringBefore('/', ""), variant = variant)
        }
        if (conv.existsOnServer && _connectionState.value == AgentConnectionState.CONNECTED) {
            scope.launch {
                client.setSessionModel(conv.id, clean, variant).onFailure { e ->
                    _error.value = redactor.redact(e.message ?: "Could not switch model on server")
                }
            }
        }
    }

    override fun selectVariant(variant: String?) {
        val clean = variant?.trim()?.takeIf { it.isNotEmpty() }
        val mid = _selectedModelId.value
        _selectedVariant.value = clean
        if (mid.isNotBlank()) prefs.setVariant(mid, clean)
        val conv = _currentConversation.value ?: return
        prefs.setSessionVariant(conv.id, clean)
        updateConversationLocal(conv.id) { it.copy(variant = clean) }
        if (conv.existsOnServer && mid.isNotBlank() && _connectionState.value == AgentConnectionState.CONNECTED) {
            scope.launch {
                client.setSessionModel(conv.id, mid, clean).onFailure { e ->
                    _error.value = redactor.redact(e.message ?: "Could not update reasoning effort")
                }
            }
        }
    }

    override fun selectRole(roleId: String) {
        val clean = roleId.trim().ifBlank { "build" }
        _activeRole.value = clean
        prefs.setActiveRole(clean)
        val conv = _currentConversation.value ?: return
        updateConversationLocal(conv.id) { it.copy(agentRole = clean) }
        if (conv.existsOnServer && _connectionState.value == AgentConnectionState.CONNECTED) {
            scope.launch {
                client.setSessionAgent(conv.id, clean).onFailure { e ->
                    _error.value = redactor.redact(e.message ?: "Could not switch agent role")
                }
                client.setSessionPermissionMode(conv.id, prefs.permissionMode.value, clean)
            }
        }
    }

    fun updatePermissionMode(mode: String) {
        prefs.setPermissionMode(mode)
        val conv = _currentConversation.value ?: return
        if (conv.existsOnServer && _connectionState.value == AgentConnectionState.CONNECTED) {
            scope.launch {
                client.setSessionPermissionMode(conv.id, mode, _activeRole.value).onFailure { e ->
                    _error.value = redactor.redact(e.message ?: "Could not update permission policy")
                }
            }
        }
    }

    // ---- Install, Update, Uninstall, Server Lifecycle ----

    override suspend fun checkForUpdates(): Result<OpenCodeReleaseInfo> = localRuntime.inspectLatestRelease()

    override suspend fun inspectUninstall(): Result<AgentUninstallInfo> {
        return if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
            client.uninstallInfo()
        } else {
            val st = localRuntime.probeEnvironment()
            Result.success(
                AgentUninstallInfo(
                    success = true,
                    installed = st.installed,
                    canUninstall = st.installed && st.binaryPath?.contains(".opencode/bin") == true,
                    method = "termux_files",
                    binaryPaths = listOfNotNull(st.binaryPath),
                    reason = if (!st.installed) "OpenCode is not installed."
                    else if (st.binaryPath?.contains(".opencode/bin") != true) "Binary appears externally managed; remove it manually."
                    else ""
                )
            )
        }
    }

    /**
     * One-tap install reusing JARVIS WorkSpace's own bridge installer when in BRIDGE_HTTP mode.
     * Prevents duplicate downloads and verifies installation via `/api/opencode/status`.
     */
    fun startBridgeInstall() {
        if (_cliJob.value?.running == true) return
        _connectionState.value = AgentConnectionState.INSTALLING
        _error.value = null
        updateSetup(
            AgentsSetupPhase.INSTALLING,
            "Installing OpenCode",
            "Downloading and setting up inside JARVIS WorkSpace…",
            progressLabel = "Starting installer…"
        )
        scope.launch {
            client.startCliJob("install").onSuccess { job ->
                _cliJob.value = job
                pollBridgeCliJob()
            }.onFailure { e ->
                val msg = redactor.redact(e.message ?: "Failed to start OpenCode installation")
                _error.value = msg
                _cliJob.value = AgentCliJobSnapshot(kind = "install", running = false, exitCode = 1, log = msg)
                _connectionState.value = AgentConnectionState.ERROR
                updateSetup(AgentsSetupPhase.ERROR, "Install Failed", msg, canRetry = true)
                emitDiagnostics()
            }
        }
    }

    override fun installOrUpdateConfirmed(release: OpenCodeReleaseInfo, isUpdate: Boolean) {
        if (_cliJob.value?.running == true) return
        _connectionState.value = AgentConnectionState.INSTALLING
        val kindLabel = if (isUpdate) "update" else "install"
        updateSetup(
            AgentsSetupPhase.INSTALLING,
            if (isUpdate) "Updating OpenCode" else "Installing OpenCode",
            "Setting up OpenCode ${release.version}…",
            progressLabel = "Starting $kindLabel…"
        )
        scope.launch {
            if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                client.startCliJob(kindLabel).onSuccess { job ->
                    _cliJob.value = job
                    pollBridgeCliJob()
                }.onFailure { e ->
                    val msg = redactor.redact(e.message ?: "Failed to start $kindLabel")
                    _error.value = msg
                    _cliJob.value = AgentCliJobSnapshot(kind = kindLabel, running = false, exitCode = 1, log = msg)
                    _connectionState.value = AgentConnectionState.ERROR
                    updateSetup(AgentsSetupPhase.ERROR, "Install Failed", msg, canRetry = true)
                    emitDiagnostics()
                }
            } else {
                val logBuf = StringBuffer()
                _cliJob.value = AgentCliJobSnapshot(kind = kindLabel, running = true, log = "Starting $kindLabel…\n")
                val res = localRuntime.installOrUpdate(release) { chunk ->
                    val safe = redactor.redact(chunk)
                    logBuf.append(safe)
                    _cliJob.value = AgentCliJobSnapshot(kind = kindLabel, running = true, log = logBuf.toString())
                    val lastLine = safe.lineSequence().lastOrNull { it.isNotBlank() }?.take(80).orEmpty()
                    if (lastLine.isNotEmpty()) {
                        updateSetup(
                            AgentsSetupPhase.INSTALLING,
                            if (isUpdate) "Updating OpenCode" else "Installing OpenCode",
                            "Setting up OpenCode ${release.version}…",
                            progressLabel = lastLine
                        )
                    }
                }
                val code = if (res.isSuccess) 0 else 1
                if (res.isFailure) {
                    val err = redactor.redact(res.exceptionOrNull()?.message ?: "Install failed")
                    logBuf.append("\nERROR: ").append(err)
                    _error.value = err
                    updateSetup(AgentsSetupPhase.ERROR, "Install Failed", err, canRetry = true)
                } else {
                    _notice.value = "OpenCode ${release.version} installed."
                    installVerificationPending.set(true)
                }
                _cliJob.value = AgentCliJobSnapshot(kind = kindLabel, running = false, exitCode = code, log = logBuf.toString())
                if (res.isSuccess) connect()
            }
        }
    }

    override fun uninstallConfirmed(deleteData: Boolean) {
        if (_cliJob.value?.running == true) return
        scope.launch {
            if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                client.startCliJob("uninstall", deleteData).onSuccess { job ->
                    _cliJob.value = job
                    pollBridgeCliJob()
                }.onFailure { e ->
                    _error.value = redactor.redact(e.message ?: "Uninstall failed")
                }
            } else {
                val logBuf = StringBuffer()
                _cliJob.value = AgentCliJobSnapshot(kind = "uninstall", running = true, log = "Uninstalling…\n")
                val res = localRuntime.uninstall(deleteData) { chunk ->
                    logBuf.append(chunk)
                    _cliJob.value = AgentCliJobSnapshot(kind = "uninstall", running = true, log = logBuf.toString())
                }
                _cliJob.value = AgentCliJobSnapshot(
                    kind = "uninstall",
                    running = false,
                    exitCode = if (res.isSuccess) 0 else 1,
                    log = logBuf.toString()
                )
                if (res.isFailure) _error.value = redactor.redact(res.exceptionOrNull()?.message ?: "Uninstall failed")
                else {
                    _models.value = emptyList()
                    _providers.value = emptyList()
                    disconnect()
                }
                connect()
            }
        }
    }

    private fun pollBridgeCliJob() {
        cliPollJob?.cancel()
        cliPollJob = scope.launch {
            var transientFailures = 0
            while (isActive) {
                delay(1_200L)
                val jobRes = client.cliJob()
                if (jobRes.isFailure) {
                    transientFailures++
                    if (transientFailures >= 5) {
                        val msg = redactor.redact(jobRes.exceptionOrNull()?.message ?: "Lost connection to installer")
                        _error.value = msg
                        _connectionState.value = AgentConnectionState.ERROR
                        updateSetup(AgentsSetupPhase.ERROR, "Install Interrupted", msg, canRetry = true)
                        emitDiagnostics()
                        break
                    }
                    continue
                }
                transientFailures = 0
                val job = jobRes.getOrNull() ?: break
                _cliJob.value = job
                val latestLine = job.log.lineSequence().lastOrNull { it.isNotBlank() }?.take(80).orEmpty()
                if (job.running) {
                    updateSetup(
                        AgentsSetupPhase.INSTALLING,
                        if (job.kind == "update") "Updating OpenCode" else "Installing OpenCode",
                        "Setting up inside JARVIS WorkSpace…",
                        progressLabel = latestLine.ifBlank { "Installing…" }
                    )
                } else {
                    if (job.exitCode == 0 && (job.kind == "install" || job.kind == "update")) {
                        installVerificationPending.set(true)
                        updateSetup(
                            AgentsSetupPhase.CHECKING,
                            "Verifying Installation",
                            "Checking OpenCode runtime…"
                        )
                        connect()
                    } else if (job.exitCode != null && job.exitCode != 0) {
                        val err = latestLine.ifBlank { "Installation failed (exit ${job.exitCode})." }
                        _error.value = err
                        _connectionState.value = AgentConnectionState.ERROR
                        updateSetup(AgentsSetupPhase.ERROR, "Install Failed", err, canRetry = true)
                        emitDiagnostics()
                    } else {
                        connect()
                    }
                    break
                }
            }
        }
    }

    override fun startRuntime() {
        _connectionState.value = AgentConnectionState.STARTING
        _error.value = null
        updateSetup(
            AgentsSetupPhase.STARTING,
            "Starting OpenCode",
            "Preparing your coding environment…"
        )
        emitDiagnostics()
        scope.launch {
            if (prefs.runtimeMode.value == AgentRuntimeMode.TERMUX_LOCAL) {
                localRuntime.startOwnedServer(prefs.workingDirectory.value) { line -> addLog(line) }
                    .onSuccess { connect() }
                    .onFailure { e ->
                        val msg = redactor.redact(e.message ?: "Failed to start Termux OpenCode server")
                        _connectionState.value = AgentConnectionState.ERROR
                        _error.value = msg
                        updateSetup(AgentsSetupPhase.ERROR, "Start Failed", msg, canRetry = true)
                        emitDiagnostics()
                    }
            } else if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                client.startServer()
                    .onSuccess { connect() }
                    .onFailure { e ->
                        val msg = redactor.redact(e.message ?: "Failed to start OpenCode on bridge")
                        _connectionState.value = AgentConnectionState.ERROR
                        _error.value = msg
                        updateSetup(AgentsSetupPhase.ERROR, "Start Failed", msg, canRetry = true)
                        emitDiagnostics()
                    }
            } else {
                connect()
            }
        }
    }

    override fun restartRuntime() {
        _connectionState.value = AgentConnectionState.STARTING
        emitDiagnostics()
        scope.launch {
            if (prefs.runtimeMode.value == AgentRuntimeMode.TERMUX_LOCAL) {
                localRuntime.stopOwnedServer { addLog(it) }
                delay(500L)
                startRuntime()
            } else if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                client.restartServer()
                    .onSuccess { connect() }
                    .onFailure { e ->
                        _connectionState.value = AgentConnectionState.ERROR
                        _error.value = redactor.redact(e.message ?: "Restart failed")
                        emitDiagnostics()
                    }
            } else {
                connect()
            }
        }
    }

    override fun stopRuntime() {
        disconnect()
        scope.launch {
            if (prefs.runtimeMode.value == AgentRuntimeMode.TERMUX_LOCAL) {
                localRuntime.stopOwnedServer { addLog(it) }
                _runtimeStatus.value = localRuntime.probeEnvironment()
                emitDiagnostics()
            }
        }
    }

    // ---- Custom Providers ----

    private suspend fun refreshCustomProvidersInternal() {
        if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
            client.customProviders().onSuccess { _customProviders.value = it }
        } else {
            _customProviders.value = store.loadLocalCustomProviders()
        }
    }

    override suspend fun saveCustomProvider(provider: AgentCustomProvider): Result<AgentCustomProvider> {
        return if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
            client.saveCustomProvider(provider).onSuccess {
                refreshCustomProvidersInternal()
                refreshModels()
            }
        } else {
            runCatching {
                val id = provider.id.ifBlank {
                    provider.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(28).ifBlank { "custom-${randomId().take(6)}" }
                }
                val incomingKey = provider.apiKey
                if (incomingKey != null) {
                    if (incomingKey == "-") prefs.deleteCustomProviderKey(id)
                    else if (incomingKey.isNotBlank()) prefs.saveCustomProviderKey(id, incomingKey)
                }
                val storedKey = prefs.loadCustomProviderKey(id)
                val saved = provider.copy(
                    id = id,
                    apiKey = null,
                    hasApiKey = !storedKey.isNullOrBlank(),
                    apiKeyHint = storedKey?.takeLast(4)?.let { "…$it" }
                )
                val next = _customProviders.value.filterNot { it.id == id } + saved
                store.saveLocalCustomProviders(next)
                _customProviders.value = next.sortedBy { it.name.lowercase() }
                saved
            }
        }
    }

    override suspend fun deleteCustomProvider(id: String): Result<Unit> {
        return if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
            client.deleteCustomProvider(id).onSuccess {
                refreshCustomProvidersInternal()
                refreshModels()
            }
        } else {
            runCatching {
                prefs.deleteCustomProviderKey(id)
                val next = _customProviders.value.filterNot { it.id == id }
                store.saveLocalCustomProviders(next)
                _customProviders.value = next
            }
        }
    }

    override suspend fun fetchCustomProviderModels(
        kind: String,
        baseUrl: String,
        apiKey: String,
        savedId: String
    ): Result<List<AgentCustomModel>> {
        val resolvedKey = if (apiKey.isBlank() && savedId.isNotBlank() && prefs.runtimeMode.value != AgentRuntimeMode.BRIDGE_HTTP) {
            prefs.loadCustomProviderKey(savedId).orEmpty()
        } else apiKey
        return client.fetchCustomProviderModels(kind, baseUrl, resolvedKey, savedId)
    }

    // ---- MCP ----

    override fun refreshMcp() {
        scope.launch { refreshMcpInternal() }
    }

    private suspend fun refreshMcpInternal() {
        if (prefs.runtimeMode.value != AgentRuntimeMode.BRIDGE_HTTP) {
            _mcpServers.value = emptyList()
            return
        }
        client.mcpList().onSuccess { _mcpServers.value = it }
    }

    override suspend fun setMcpEnabled(name: String, enabled: Boolean): Result<Unit> =
        client.setMcpEnabled(name, enabled).onSuccess { refreshMcpInternal() }

    override suspend fun addRemoteMcp(name: String, url: String, headers: Map<String, String>): Result<Unit> =
        client.addRemoteMcp(name, url, headers).onSuccess { refreshMcpInternal() }

    override suspend fun removeMcp(name: String): Result<Unit> =
        client.removeMcp(name).onSuccess { refreshMcpInternal() }

    // ---- Lifecycle & helpers ----

    override fun onAppForegrounded() {
        scope.launch { usageTracker.refreshStatus() }
        if (_cliJob.value?.running == true) {
            return
        }
        if (_connectionState.value == AgentConnectionState.CONNECTED) {
            refreshSessions()
        } else if (initialized.get()) {
            connect()
        }
    }

    override fun release() {
        eventJob?.cancel()
        pollJob?.cancel()
        cliPollJob?.cancel()
        scope.cancel()
    }

    private fun updateConversationLocal(id: String, transform: (AgentConversation) -> AgentConversation) {
        val updated = synchronized(localSessions) {
            val prev = localSessions[id] ?: return
            transform(prev).also { localSessions[id] = it }
        }
        if (_currentConversation.value?.id == id) {
            _currentConversation.value = updated
        }
        publishConversations()
    }

    private fun publishConversations() {
        val list = synchronized(localSessions) {
            localSessions.values
                .map { it.copy(isActiveOnServer = it.id in activeServerSessions) }
                .sortedByDescending { it.updatedAt }
        }
        _conversations.value = list
        scope.launch(Dispatchers.IO) { store.saveSessions(list) }
    }

    private fun flushUsageCompletion(sessionId: String) {
        val pending = activePromptBySession.remove(sessionId) ?: return
        val (msgId, modelId) = pending
        if (!completedUsageIds.add(msgId)) return
        scope.launch(worker) {
            val latestAssistant = fold.snapshot().lastOrNull { it.role == AgentMessage.Role.ASSISTANT }
            val inTok = latestAssistant?.tokens?.input ?: 0L
            val outTok = latestAssistant?.tokens?.output ?: 0L
            if (inTok > 0L || outTok > 0L) {
                usageTracker.recordCompletion(
                    requestId = msgId,
                    modelId = modelId,
                    tokensInput = inTok,
                    tokensOutput = outTok,
                    source = "agents"
                )
            }
        }
    }

    private fun randomId(): String {
        val b = ByteArray(10)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    companion object {
        @Volatile private var instance: OpenCodeAgentBackend? = null

        fun getInstance(context: Context): OpenCodeAgentBackend =
            instance ?: synchronized(this) {
                instance ?: OpenCodeAgentBackend(context.applicationContext).also { instance = it }
            }
    }
}
