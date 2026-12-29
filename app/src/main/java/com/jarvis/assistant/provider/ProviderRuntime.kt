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
        routingInstance ?: run {
            val app = context.applicationContext
            RoutingStore(SharedPrefsKeyValueStore(app)).also { store ->
                repairSkillHubChatOverrideOnce(app, store)
                routingInstance = store
            }
        }
    }

    /**
     * Older builds of API & Email Skill Hub inadvertently wrote a built-in Gemini route into [WorkCategory.CHAT]
     * when picking a Gmail intelligence model, locking ChatBox away from active custom providers. Clear only
     * that SkillHub-seeded entry once so ChatBox follows the active custom provider as intended.
     */
    internal fun repairSkillHubChatOverrideOnce(app: Context, store: RoutingStore) {
        val prefs = app.getSharedPreferences("jarvis_provider_routing_fixes", Context.MODE_PRIVATE)
        if (prefs.getBoolean("cleared_skillhub_chat_override_v1", false)) return
        val existing = store.get(WorkCategory.CHAT)
        val hubModelIds = com.jarvis.assistant.gmail.SkillHubCatalog.INTELLIGENCE_MODELS.map { it.id }.toSet()
        if (existing != null && existing.isGemini && existing.modelId in hubModelIds) {
            store.clear(WorkCategory.CHAT)
        }
        prefs.edit().putBoolean("cleared_skillhub_chat_override_v1", true).apply()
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

    /** ChatBox's engine. It lives for the whole process so an answer keeps streaming while the user switches screens. */
    fun chatEngine(context: Context): ProviderChatEngine = engine ?: synchronized(this) {
        engine ?: run {
            val app = com.jarvis.assistant.JarvisApp.instance
            val appCtx = app.applicationContext
            ProviderChatEngine(
                config = manager(context),
                transport = transport(),
                store = ProviderChatBridge(app.chatRepository),
                // D7: Run engine work off Main thread so long answers never cause typing/scroll jank.
                scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
                systemPrompt = { buildChatSystemPrompt(app.preferences, TokenModeStore.get(appCtx), ChatWorkModeStore.get(appCtx)) },
                keyRotation = keyRotation(context),
                toolBackend = { com.jarvis.assistant.tools.ToolRuntime.backend(app) },
                extraContext = { q ->
                    val domains = PromptContextManager.detectScopedDomains(q)
                    val mem = com.jarvis.assistant.tools.ToolRuntime.get(app).memory.contextFor(q)
                    val skillLib = com.jarvis.assistant.skills.library.SkillLibraryStore.get(appCtx)
                        .buildPromptContextForTask(q).promptBlock
                    val study = if (ScopedDomain.STUDY_BOARD in domains || q.length < 220) {
                        com.jarvis.assistant.study.StudyBoardController.promptContextSection()
                    } else ""
                    val browserCtx = com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider.promptContextIfRelevant(q)
                    listOf(skillLib, mem, study, browserCtx).filter { it.isNotBlank() }.joinToString("\n\n")
                },
                tokenModeProvider = { TokenModeStore.get(appCtx) },
                journal = WorkJournalStore(java.io.File(app.filesDir, "chatbox_work_journal.json")),
                modeProvider = { ChatWorkModeStore.get(appCtx) },
                builtinProviderFallback = { resolveBuiltinGemini(appCtx, app.preferences) },
                workdirProvider = {
                    runCatching { com.jarvis.assistant.tools.ToolRuntime.get(app).workspace.root.absolutePath }.getOrNull()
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
                },
                onWorkProgress = { prog ->
                    com.jarvis.assistant.notifications.JarvisNotificationHub.onEngineProgress(appCtx, prog)
                }
            ).also { engine = it }
        }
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
        runCatching {
            val activeId = com.jarvis.assistant.identity.AIIdentityManager.currentId(appCtx)
            com.jarvis.assistant.identity.AIIdentityManager.recordTurn(activeId, userText, answerText)
        }
        // Single memory system: automatically extract durable facts/preferences/rules from every chat turn (incl. Ask mode).
        runCatching {
            val memStore = com.jarvis.assistant.tools.ToolRuntime.get(appCtx).memory
            com.jarvis.assistant.tools.memory.MemoryAutoExtractor.extractAndSave(userText, memStore)
        }
        val registry = com.jarvis.assistant.artifacts.UniversalArtifactRegistry.get(appCtx)
        val coordinator = com.jarvis.assistant.gmail.EmailActionCoordinator(appCtx)
        coordinator.flushStagedToChatTurn(turnId, userText, answerText)

        val extras = ArrayList<com.jarvis.assistant.artifacts.ChatFileArtifact>()
        // Only the files made in this job are delivered: no bundled zip of the whole project, no old or generated folders.
        val wantsArchive = Regex("(?i)\\b(zip|archive|compress|export)\\b").containsMatchIn(userText)
        fun notDeliverable(path: String): Boolean {
            val p = path.replace('\\', '/')
            if (!wantsArchive && p.endsWith(".zip", ignoreCase = true)) return true
            return p.contains("/node_modules/") || p.contains("/.git/") || p.contains("/exports/") || p.contains("/snapshots/") || p.contains("/build/")
        }
        val made = toolArtifacts.filterNot { it.mime.startsWith("image/", ignoreCase = true) || notDeliverable(it.path) }.map { java.io.File(it.path) }

        val rt = runCatching { com.jarvis.assistant.tools.ToolRuntime.get(appCtx) }.getOrNull()
        val roots = buildList {
            rt?.workspace?.root?.let { add(it) }
            runCatching { rt?.terminal?.get(com.jarvis.assistant.tools.terminal.TerminalManager.DEFAULT_ID)?.currentRemoteCwd() }
                .getOrNull()?.let { add(java.io.File(it)) }
        }.distinctBy { it.absolutePath }

        val detected = if (roots.isEmpty()) emptyList() else com.jarvis.assistant.artifacts.TerminalArtifactDetector.detectCreatedOrUpdatedFiles(
            beforeSnapshot = beforeSnapshot,
            roots = roots,
            // File names mentioned in the answer only count when no tool reported a file itself.
            commandOutputTexts = if (made.isEmpty()) listOf(answerText) else emptyList(),
            additionalAllowedDirs = listOf(registry.artifactsDir())
        ).filterNot { notDeliverable(it.absolutePath) }

        // Only what was asked for is handed over: a website gives each of its files, or one zip when an archive was asked for.
        val deliveries = com.jarvis.assistant.artifacts.ArtifactSelection.select(userText, made, detected, rt?.workspace?.root, zipProjects = wantsArchive)
        for (delivery in deliveries) {
            val file = when (delivery) {
                is com.jarvis.assistant.artifacts.ArtifactSelection.Delivery.Single -> delivery.file
                is com.jarvis.assistant.artifacts.ArtifactSelection.Delivery.Project -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val zip = com.jarvis.assistant.tools.files.DocumentGenerator().zip(delivery.zipName, delivery.files.mapValues { it.value.readBytes() })
                        val dir = java.io.File(registry.artifactsDir(), "sites/$turnId").apply { mkdirs() }
                        java.io.File(dir, delivery.zipName).apply { writeBytes(zip.bytes) }
                    }.getOrNull()
                }
            } ?: continue
            val mime = toolArtifacts.firstOrNull { it.path == file.absolutePath }?.mime
            registry.prepareArtifactForTurn(sourceFile = file, turnId = turnId, mimeType = mime, sourceTag = "jarvis_tool")?.let { extras.add(it) }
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
                "No API key is saved. Add your Gemini API key in Settings or activate a custom provider to use ChatBox."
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
            ?: com.jarvis.assistant.study.ai.GeminiModels.DEFAULT_FLASH_MODEL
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
                model = ModelInfo(
                    id = modelId,
                    displayName = modelId,
                    capabilities = caps,
                    contextWindow = ModelContextWindows.resolve(modelId, 0L),
                    manual = false
                ),
                realtimeUrl = "",
                sttModelId = "",
                settings = emptyMap()
            )
        )
    }

    private fun buildChatSystemPrompt(
        prefs: com.jarvis.assistant.data.preferences.AppPreferences,
        mode: TokenMode,
        workMode: ChatWorkMode = ChatWorkMode.DEVELOP
    ): String = buildString {
        append(ChatContext.systemPrompt(prefs.userName, mode, workMode))
        val appCtx = com.jarvis.assistant.JarvisApp.instance.applicationContext
        val activeIdentity = runCatching {
            com.jarvis.assistant.identity.AIIdentityManager.currentId(appCtx)
        }.getOrDefault(com.jarvis.assistant.identity.AIIdentityId.JARVIS)
        val recentTurns = runCatching {
            com.jarvis.assistant.identity.AIIdentityManager.recentContext(4)
        }.getOrDefault(emptyList())
        append(
            com.jarvis.assistant.identity.AIPersonalityManager.chatBoxDirective(
                id = activeIdentity,
                recentTurns = recentTurns,
                ultronMood = runCatching { com.jarvis.assistant.persona.PersonaMode.ultronMood(appCtx) }
                    .getOrDefault(com.jarvis.assistant.persona.PersonaMode.UltronMood.CONTEMPTUOUS),
                ultronTemperament = runCatching { com.jarvis.assistant.persona.PersonaMode.ultronTemperament(appCtx) }
                    .getOrDefault(1),
                kyraaMood = runCatching { com.jarvis.assistant.persona.KyraaMode.mood(appCtx) }
                    .getOrDefault(com.jarvis.assistant.persona.KyraaMode.Mood.DRAMATIC),
                modeTraitDirective = runCatching {
                    com.jarvis.assistant.identity.AIIdentityManager.modeTraitDirective(appCtx, activeIdentity)
                }.getOrNull(),
                language = prefs.language
            )
        )
        val persona = prefs.personality.trim()
        if (activeIdentity == com.jarvis.assistant.identity.AIIdentityId.JARVIS && persona.isNotEmpty()) {
            append("\n\n[ACTIVE PERSONA STYLE]: ").append(persona)
        }
        val lang = prefs.language.trim()
        if (lang.isNotEmpty() && !lang.equals("Auto", ignoreCase = true)) {
            append("\n[PREFERRED RESPONSE LANGUAGE]: ").append(lang)
        }
        append(skillsPromptSection())
        append(com.jarvis.assistant.ui.chat.capability.CapabilityCatalog.agentDirective())
    }

    /** Installed skills the model can load by name via use_skill; empty when none are switched on. */
    private fun skillsPromptSection(): String = try {
        com.jarvis.assistant.skills.SkillStore.get(com.jarvis.assistant.JarvisApp.instance).promptSection()
    } catch (_: Exception) { "" }
}
