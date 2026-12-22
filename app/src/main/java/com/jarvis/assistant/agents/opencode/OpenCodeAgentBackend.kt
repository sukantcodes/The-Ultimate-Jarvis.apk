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
import com.jarvis.assistant.tools.SecretRedactor
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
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
    private val initialized = java.util.concurrent.atomic.AtomicBoolean(false)

    init {
        restoreLocalState()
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
            scope.launch {
                val hasManualEndpoint = prefs.bridgeUrl.value != OpenCodePreferences.DEFAULT_BRIDGE_URL ||
                    prefs.directServerUrl.value.isNotBlank()
                if (!prefs.hasExplicitRuntimeMode() && !prefs.hasBridgeToken() && !hasManualEndpoint) {
                    importWorkspaceBridge().onFailure { e ->
                        addLog("Workspace bridge discovery skipped: ${redactor.redact(e.message.orEmpty())}")
                    }
                }
                connect()
            }
        }
    }

    suspend fun importWorkspaceBridge(): Result<Unit> = runCatching {
        val config = WorkspaceOpenCodeShareClient(appContext).discover().getOrThrow()
        check(prefs.saveWorkspaceBridgeHeaders(config.framedHeaderName, config.edgeHeaderName.orEmpty(), config.edgeHeaderValue.orEmpty())) {
            "Secure storage is unavailable; refusing to import Workspace bridge credentials."
        }
        prefs.setBridgeUrl(config.bridgeUrl)
        prefs.setRuntimeMode(AgentRuntimeMode.BRIDGE_HTTP)
    }

    override fun connect() {
        _connectionState.value = AgentConnectionState.CHECKING
        _error.value = null
        emitDiagnostics()
        scope.launch {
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
                            startEventStream()
                            refreshAllInternal()
                        }
                        status.archTarget == null -> {
                            _connectionState.value = AgentConnectionState.UNSUPPORTED
                            _error.value = status.error
                        }
                        else -> {
                            _connectionState.value = AgentConnectionState.OFFLINE
                            _error.value = status.error
                        }
                    }
                }
                AgentRuntimeMode.BRIDGE_HTTP, AgentRuntimeMode.DIRECT_OPENCODE -> {
                    val ep = resolveEndpoint()
                    if (ep.baseUrl.isBlank()) {
                        _connectionState.value = AgentConnectionState.DISCONNECTED
                        _error.value = "Set a ${mode.label} URL in Runtime & Setup."
                        emitDiagnostics()
                        return@launch
                    }
                    val res = client.status()
                    res.onSuccess { st ->
                        _runtimeStatus.value = st
                        st.logs.forEach { addLog(it) }
                        if (st.running) {
                            _connectionState.value = AgentConnectionState.CONNECTED
                            _error.value = null
                            startEventStream()
                            refreshAllInternal()
                        } else if (!st.installed) {
                            _connectionState.value = AgentConnectionState.OFFLINE
                            _error.value = st.error ?: "OpenCode is not installed on the bridge."
                        } else if (st.starting) {
                            _connectionState.value = AgentConnectionState.STARTING
                            _notice.value = "OpenCode server is starting…"
                        } else {
                            _connectionState.value = AgentConnectionState.OFFLINE
                            _error.value = st.error ?: "OpenCode server is stopped."
                        }
                    }.onFailure { e ->
                        val msg = redactor.redact(e.message ?: "Connection failed")
                        _connectionState.value = if (e is OpenCodeUnavailableException && e.outdated) {
                            AgentConnectionState.UNSUPPORTED
                        } else AgentConnectionState.OFFLINE
                        _error.value = msg
                        addLog("Connect failed: $msg")
                    }
                }
            }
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

    private suspend fun refreshModelsInternal() {
        val seq = modelRefreshSeq.incrementAndGet()
        _isRefreshingModels.value = true
        try {
            for (attempt in 0 until 3) {
                if (modelRefreshSeq.get() != seq) return
                val provs = client.listProviders().getOrElse { e ->
                    if (attempt == 2) addLog("Providers refresh failed: ${e.message}")
                    emptyList()
                }
                val defId = client.defaultModelId().getOrNull()
                val nameMap = provs.associate { it.id to it.name }
                val discoveredRes = client.listModels(nameMap, defId)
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
                    // Honestly surface if the previously selected model is no longer in the catalog
                    val chosen = _selectedModelId.value
                    if (chosen.isNotBlank() && discovered.isNotEmpty() && discovered.none { it.id == chosen }) {
                        _notice.value = "Selected model '$chosen' is currently unavailable from OpenCode."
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
            "session.execution.interrupted", "session.idle" -> ev.sessionId?.let { activeServerSessions.remove(it) }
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

        _error.value = null
        scope.launch(worker) {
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
            val promptRes = client.sendPrompt(activeConv.id, msgId, clean)
            if (promptRes.isFailure) {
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

    override fun installOrUpdateConfirmed(release: OpenCodeReleaseInfo, isUpdate: Boolean) {
        if (_cliJob.value?.running == true) return
        _connectionState.value = AgentConnectionState.INSTALLING
        val kindLabel = if (isUpdate) "update" else "install"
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
                    emitDiagnostics()
                }
            } else {
                val logBuf = StringBuffer()
                _cliJob.value = AgentCliJobSnapshot(kind = kindLabel, running = true, log = "Starting $kindLabel…\n")
                val res = localRuntime.installOrUpdate(release) { chunk ->
                    logBuf.append(redactor.redact(chunk))
                    _cliJob.value = AgentCliJobSnapshot(kind = kindLabel, running = true, log = logBuf.toString())
                }
                val code = if (res.isSuccess) 0 else 1
                if (res.isFailure) {
                    val err = redactor.redact(res.exceptionOrNull()?.message ?: "Install failed")
                    logBuf.append("\nERROR: ").append(err)
                    _error.value = err
                } else {
                    _notice.value = "OpenCode ${release.version} installed."
                }
                _cliJob.value = AgentCliJobSnapshot(kind = kindLabel, running = false, exitCode = code, log = logBuf.toString())
                connect()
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
            while (isActive) {
                delay(1_200L)
                val job = client.cliJob().getOrNull() ?: break
                _cliJob.value = job
                if (!job.running) {
                    connect()
                    break
                }
            }
        }
    }

    override fun startRuntime() {
        _connectionState.value = AgentConnectionState.STARTING
        _error.value = null
        emitDiagnostics()
        scope.launch {
            if (prefs.runtimeMode.value == AgentRuntimeMode.TERMUX_LOCAL) {
                localRuntime.startOwnedServer(prefs.workingDirectory.value) { line -> addLog(line) }
                    .onSuccess { connect() }
                    .onFailure { e ->
                        _connectionState.value = AgentConnectionState.ERROR
                        _error.value = redactor.redact(e.message ?: "Failed to start Termux OpenCode server")
                        emitDiagnostics()
                    }
            } else if (prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                client.startServer()
                    .onSuccess { connect() }
                    .onFailure { e ->
                        _connectionState.value = AgentConnectionState.ERROR
                        _error.value = redactor.redact(e.message ?: "Failed to start OpenCode on bridge")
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
