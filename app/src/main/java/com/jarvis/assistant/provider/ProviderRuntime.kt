package com.jarvis.assistant.provider

import android.content.Context

/**
 * One shared provider configuration manager for the whole app, so voice and ChatBox always read the same
 * active provider, model, endpoint, authentication and capabilities.
 */
object ProviderRuntime {

    @Volatile private var instance: ProviderConfigManager? = null
    @Volatile private var transportInstance: HttpTransport? = null

    fun transport(): HttpTransport = transportInstance ?: synchronized(this) {
        transportInstance ?: OkHttpTransport().also { transportInstance = it }
    }

    @Volatile private var poolInstance: ApiKeyPool? = null
    @Volatile private var rotationInstance: PoolKeyRotation? = null

    /** The saved multi-key pool (metadata only). Key text lives in [AndroidKeyVault] under each key's id. */
    fun keyPool(context: Context): ApiKeyPool = poolInstance ?: synchronized(this) {
        poolInstance ?: ApiKeyPool(SharedPrefsKeyValueStore(context.applicationContext)).also { poolInstance = it }
    }

    @Volatile private var keyManagerInstance: KeyManager? = null
    @Volatile private var routingInstance: RoutingStore? = null

    fun keyManager(context: Context): KeyManager = keyManagerInstance ?: synchronized(this) {
        keyManagerInstance ?: KeyManager(keyPool(context), AndroidKeyVault(context.applicationContext), manager(context)).also { keyManagerInstance = it }
    }

    /** Saved provider/model choice per kind of work (chat, coding, voice, ...). */
    fun routing(context: Context): RoutingStore = routingInstance ?: synchronized(this) {
        routingInstance ?: RoutingStore(SharedPrefsKeyValueStore(context.applicationContext)).also { routingInstance = it }
    }

    fun keyRotation(context: Context): PoolKeyRotation = rotationInstance ?: synchronized(this) {
        rotationInstance ?: PoolKeyRotation(keyPool(context), AndroidKeyVault(context.applicationContext)).also { rotationInstance = it }
    }

    fun manager(context: Context): ProviderConfigManager = instance ?: synchronized(this) {
        instance ?: run {
            val app = context.applicationContext
            val repo = ProviderRepository(SharedPrefsKeyValueStore(app), AndroidKeyVault(app))
            ProviderConfigManager(repo, transport(), keyRotation = keyRotation(app), routes = routing(app)).also { instance = it }
        }
    }

    @Volatile private var engine: ProviderChatEngine? = null
    @Volatile private var dshExecutorInstance: com.jarvis.assistant.dsh.DshChatExecutor? = null

    fun dshExecutor(context: Context): com.jarvis.assistant.dsh.DshChatExecutor =
        dshExecutorInstance ?: synchronized(this) {
            dshExecutorInstance ?: run {
                val app = context.applicationContext
                com.jarvis.assistant.dsh.DshChatExecutor(
                    runner = com.jarvis.assistant.dsh.DshTermuxRunner(app),
                    workdirProvider = {
                        val rt = try { com.jarvis.assistant.tools.ToolRuntime.get(app) } catch (_: Exception) { null }
                        rt?.terminal?.get(com.jarvis.assistant.tools.terminal.TerminalManager.DEFAULT_ID)?.currentRemoteCwd()
                    },
                    redactorProvider = {
                        try { com.jarvis.assistant.tools.ToolRuntime.get(app).redactor } catch (_: Exception) { null }
                    }
                ).also { dshExecutorInstance = it }
            }
        }

    /** ChatBox's engine. It lives for the whole process so an answer keeps streaming while the user switches screens. */
    fun chatEngine(context: Context): ProviderChatEngine = engine ?: synchronized(this) {
        engine ?: run {
            val app = com.jarvis.assistant.JarvisApp.instance
            val appCtx = app.applicationContext
            ProviderChatEngine(
                config = manager(context),
                transport = transport(),
                store = ProviderChatBridge(app.chatRepository),
                scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate),
                systemPrompt = { buildChatSystemPrompt(app.preferences, TokenModeStore.get(appCtx)) },
                keyRotation = keyRotation(context),
                toolBackend = { com.jarvis.assistant.tools.ToolRuntime.backend(app) },
                extraContext = { q ->
                    val mem = com.jarvis.assistant.tools.ToolRuntime.get(app).memory.contextFor(q)
                    val study = com.jarvis.assistant.study.StudyBoardController.promptContextSection()
                    listOf(mem, study).filter { it.isNotBlank() }.joinToString("\n\n")
                },
                tokenModeProvider = { TokenModeStore.get(appCtx) },
                journal = WorkJournalStore(java.io.File(app.filesDir, "chatbox_work_journal.json")),
                modeProvider = { ChatWorkModeStore.get(appCtx) },
                dshExecutor = dshExecutor(appCtx),
                builtinProviderFallback = { resolveBuiltinGemini(appCtx, app.preferences) },
                preferNativeToolsForRequest = { text, mode, attachments, _ ->
                    shouldUseNativeToolsForRequest(text, mode, attachments)
                },
                onTurnCompleted = { turnId, userText, answerText, toolArtifacts, beforeSnapshot ->
                    attachArtifactsAndEmailActionsOnCompletion(
                        appCtx = appCtx,
                        repo = app.chatRepository,
                        turnId = turnId,
                        userText = userText,
                        answerText = answerText,
                        toolArtifacts = toolArtifacts,
                        beforeSnapshot = beforeSnapshot
                    )
                }
            ).also { engine = it }
        }
    }

    private fun shouldUseNativeToolsForRequest(
        text: String,
        mode: ChatWorkMode,
        attachments: List<ChatAttachment>
    ): Boolean {
        if (attachments.isNotEmpty() || mode == ChatWorkMode.ASK) return true
        val lower = text.trim().lowercase(java.util.Locale.ROOT)
        val nativeToolHints = listOf(
            "gmail", "email", "inbox", "mail", "draft", "subscription", "mandate",
            "pdf report", "weekly report", "audit report", "reply to #", "reply to",
            "yes, send it", "yes send it", "save as draft", "study board", "navigate to",
            "open settings", "web_search", "search the web"
        )
        return nativeToolHints.any { lower.contains(it) }
    }

    private suspend fun attachArtifactsAndEmailActionsOnCompletion(
        appCtx: Context,
        repo: com.jarvis.assistant.data.repository.ChatRepository,
        turnId: String,
        userText: String,
        answerText: String,
        toolArtifacts: List<com.jarvis.assistant.tools.ToolArtifact>,
        beforeSnapshot: Map<String, Long>?
    ) {
        com.jarvis.assistant.gmail.EmailActionCoordinator.activeUserInstructionText = null
        val registry = com.jarvis.assistant.artifacts.UniversalArtifactRegistry.get(appCtx)
        val coordinator = com.jarvis.assistant.gmail.EmailActionCoordinator(appCtx)
        coordinator.flushStagedToChatTurn(turnId, userText, answerText)

        val extras = ArrayList<com.jarvis.assistant.artifacts.ChatFileArtifact>()
        for (tArt in toolArtifacts) {
            if (tArt.mime.startsWith("image/", ignoreCase = true)) continue
            val f = java.io.File(tArt.path)
            val prepared = registry.prepareArtifactForTurn(
                sourceFile = f,
                turnId = turnId,
                mimeType = tArt.mime,
                sourceTag = "jarvis_tool",
                displayName = tArt.name
            )
            if (prepared != null) extras.add(prepared)
        }

        val rt = runCatching { com.jarvis.assistant.tools.ToolRuntime.get(appCtx) }.getOrNull()
        val roots = buildList {
            rt?.workspace?.root?.let { add(it) }
            runCatching { rt?.terminal?.get(com.jarvis.assistant.tools.terminal.TerminalManager.DEFAULT_ID)?.currentRemoteCwd() }
                .getOrNull()?.let { add(java.io.File(it)) }
        }.distinctBy { it.absolutePath }

        if (roots.isNotEmpty()) {
            val detected = com.jarvis.assistant.artifacts.TerminalArtifactDetector.detectCreatedOrUpdatedFiles(
                beforeSnapshot = beforeSnapshot,
                roots = roots,
                commandOutputTexts = listOf(answerText),
                additionalAllowedDirs = listOf(registry.artifactsDir())
            )
            for (file in detected) {
                if (extras.any { it.internalPath == file.absolutePath }) continue
                val prepared = registry.prepareArtifactForTurn(
                    sourceFile = file,
                    turnId = turnId,
                    sourceTag = "terminal_or_workspace"
                )
                if (prepared != null) extras.add(prepared)
            }
        }
        if (extras.isNotEmpty()) {
            repo.attachArtifactsAndActions(turnId, newArtifacts = extras)
        }
    }

    /** Resolves built-in Gemini settings as a [ResolvedProvider] when no custom provider profile is active. */
    fun resolveBuiltinGemini(context: Context, prefs: com.jarvis.assistant.data.preferences.AppPreferences): ChatResolution {
        val key = prefs.apiKey.trim()
        if (key.isEmpty()) {
            return ChatResolution.Blocked(
                "Gemini (Built-in)",
                "No API key is saved. Add your Gemini API key in Settings or activate a custom provider to execute tasks with DeepSeek Harness."
            )
        }
        val routedModel = routing(context).get(WorkCategory.CHAT)?.modelId.orEmpty().trim()
        val hubModel = com.jarvis.assistant.gmail.SkillHubStorage(context).selectedIntelligenceModel.trim()
        val candidate = when {
            com.jarvis.assistant.study.ai.GeminiModels.isTextModel(routedModel.removePrefix("models/")) -> routedModel.removePrefix("models/")
            com.jarvis.assistant.study.ai.GeminiModels.isTextModel(hubModel.removePrefix("models/")) -> hubModel.removePrefix("models/")
            else -> prefs.aiModel.trim().removePrefix("models/")
        }
        val modelId = candidate.takeIf { com.jarvis.assistant.study.ai.GeminiModels.isTextModel(it) }
            ?: "gemini-2.5-flash"
        val endpoint = prefs.customEndpoint.trim()
            .ifEmpty { com.jarvis.assistant.study.ai.GeminiModels.BASE }
        val caps = mapOf(
            Capability.TEXT to CapabilityResult(Support.YES, Evidence.METADATA),
            Capability.STREAMING to CapabilityResult(Support.YES, Evidence.METADATA),
            Capability.TOOLS to CapabilityResult(Support.YES, Evidence.METADATA),
            Capability.IMAGE_INPUT to CapabilityResult(Support.YES, Evidence.METADATA),
            Capability.FILE_INPUT to CapabilityResult(Support.YES, Evidence.METADATA)
        )
        return ChatResolution.Ready(
            ResolvedProvider(
                profileId = "builtin-gemini",
                name = "Gemini (Built-in)",
                baseUrl = endpoint,
                protocol = ProviderProtocol.GEMINI,
                auth = AuthSpec(AuthMethod.X_GOOG_API_KEY, "", ApiKeySecret.of(key)),
                modelId = modelId,
                model = ModelInfo(id = modelId, displayName = modelId, capabilities = caps, manual = false),
                realtimeUrl = "",
                sttModelId = "",
                settings = emptyMap()
            )
        )
    }

    private fun buildChatSystemPrompt(prefs: com.jarvis.assistant.data.preferences.AppPreferences, mode: TokenMode): String = buildString {
        append(ChatContext.systemPrompt(prefs.userName, mode))
        val persona = prefs.personality.trim()
        if (persona.isNotEmpty()) append("\n\n[ACTIVE PERSONA STYLE]: ").append(persona)
        val lang = prefs.language.trim()
        if (lang.isNotEmpty() && !lang.equals("Auto", ignoreCase = true)) {
            append("\n[PREFERRED RESPONSE LANGUAGE]: ").append(lang)
        }
    }
}
