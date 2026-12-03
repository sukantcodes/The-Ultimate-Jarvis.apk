package com.jarvis.assistant.dsh

import com.jarvis.assistant.provider.ActivationResult
import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.AuthMethod
import com.jarvis.assistant.provider.AuthSpec
import com.jarvis.assistant.provider.Capability
import com.jarvis.assistant.provider.CapabilityResult
import com.jarvis.assistant.provider.ChatResolution
import com.jarvis.assistant.provider.ChatTurnStore
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.EngineState
import com.jarvis.assistant.provider.Evidence
import com.jarvis.assistant.provider.FakeTransport
import com.jarvis.assistant.provider.Fixtures
import com.jarvis.assistant.provider.KeyFailure
import com.jarvis.assistant.provider.KeyLease
import com.jarvis.assistant.provider.KeyRotationSource
import com.jarvis.assistant.provider.MemoryStore
import com.jarvis.assistant.provider.MemoryVault
import com.jarvis.assistant.provider.ModelInfo
import com.jarvis.assistant.provider.ProviderChatEngine
import com.jarvis.assistant.provider.ProviderConfigManager
import com.jarvis.assistant.provider.ProviderError
import com.jarvis.assistant.provider.ProviderErrorKind
import com.jarvis.assistant.provider.ProviderException
import com.jarvis.assistant.provider.ProviderProtocol
import com.jarvis.assistant.provider.ProviderRepository
import com.jarvis.assistant.provider.ResolvedProvider
import com.jarvis.assistant.provider.SendOutcome
import com.jarvis.assistant.provider.StoredTurn
import com.jarvis.assistant.provider.Support
import com.jarvis.assistant.provider.TokenUsage
import com.jarvis.assistant.provider.AttachmentRef
import com.jarvis.assistant.tools.SecretRedactor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DshIntegrationTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    private class RecordingRows : ChatTurnStore {
        class Row(val id: String, var user: String, var assistant: String, var state: String = "pending")
        val rows = ArrayList<Row>()
        val partials = ArrayList<String>()
        private var seq = 0

        @Synchronized override fun completedTurns(excludingId: String?) =
            rows.filter { it.state == "done" && it.id != excludingId }.map { StoredTurn(it.id, it.user, it.assistant) }

        @Synchronized override fun begin(displayText: String, attachment: AttachmentRef?): String {
            val row = Row("t${++seq}", displayText, "")
            rows += row
            return row.id
        }

        @Synchronized override fun updatePartial(id: String, text: String) {
            rows.first { it.id == id }.assistant = text
            partials += text
        }

        @Synchronized override fun finish(id: String, text: String) {
            rows.first { it.id == id }.apply { assistant = text; state = "done" }
        }

        @Synchronized override fun fail(id: String, partial: String, errorText: String) {
            rows.first { it.id == id }.apply {
                assistant = if (partial.isBlank()) errorText else "$partial\n\n$errorText"
                state = "failed"
            }
        }

        @Synchronized override fun resetForRetry(id: String): Boolean {
            val row = rows.firstOrNull { it.id == id } ?: return false
            row.assistant = ""
            row.state = "pending"
            return true
        }

        @Synchronized override fun userText(id: String) = rows.firstOrNull { it.id == id }?.user
    }

    private class FakeDshRunner(
        private val handler: suspend (DshExecutionRequest, DshStreamCallbacks) -> DshRunOutcome
    ) : DshRunner {
        val requests = ArrayList<DshExecutionRequest>()
        val revealedSecrets = ArrayList<String?>()

        override suspend fun run(request: DshExecutionRequest, callbacks: DshStreamCallbacks): DshRunOutcome {
            requests += request
            revealedSecrets += request.apiKey?.takeIf { !it.isBlank }?.reveal()
            return handler(request, callbacks)
        }
    }

    @Test
    fun url_mapper_normalizes_openai_and_gemini_endpoints_and_blocks_remote_http() {
        val deepseek = DshUrlMapper.resolve("https://api.deepseek.com", ProviderProtocol.OPENAI_COMPATIBLE) as DshUrlMapper.UrlResolution.Ok
        assertEquals("https://api.deepseek.com/v1", deepseek.baseUrl)
        assertFalse(deepseek.isOpenAiOfficialHost)

        val customProxy = DshUrlMapper.resolve("https://proxy.example.com/v1/chat/completions", ProviderProtocol.OPENAI_COMPATIBLE) as DshUrlMapper.UrlResolution.Ok
        assertEquals("https://proxy.example.com/v1", customProxy.baseUrl)

        val geminiBare = DshUrlMapper.resolve("https://generativelanguage.googleapis.com", ProviderProtocol.GEMINI) as DshUrlMapper.UrlResolution.Ok
        assertEquals("https://generativelanguage.googleapis.com/v1beta", geminiBare.baseUrl)

        val localMock = DshUrlMapper.resolve("http://127.0.0.1:8080/v1", ProviderProtocol.OPENAI_COMPATIBLE) as DshUrlMapper.UrlResolution.Ok
        assertEquals("http://127.0.0.1:8080/v1", localMock.baseUrl)

        assertTrue(DshUrlMapper.resolve("http://remote.example.com/v1", ProviderProtocol.OPENAI_COMPATIBLE) is DshUrlMapper.UrlResolution.Bad)
    }

    @Test
    fun provider_sync_mapper_maps_protocols_headers_and_rejects_invalid_configs() {
        val openAi = Fixtures.resolved(
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            base = "https://custom.gw.example/v1",
            model = "custom-coder-v2"
        )
        val (spec, secret) = DshProviderSyncMapper.prepare(openAi)
        assertEquals("openai-completions", spec.piAiApi)
        assertEquals("custom-coder-v2", spec.modelName)
        assertEquals("JARVIS_PROVIDER_API_KEY", spec.apiKeyEnv)
        assertEquals(false, spec.supportsDeveloperRole)
        assertEquals("max_tokens", spec.maxTokensField)
        assertEquals(Fixtures.KEY, secret?.reveal())

        val gemini = Fixtures.resolved(
            protocol = ProviderProtocol.GEMINI,
            base = "https://generativelanguage.googleapis.com",
            auth = AuthSpec(AuthMethod.X_GOOG_API_KEY, "", ApiKeySecret.of("AIza-test-1234567890")),
            model = "gemini-2.5-flash"
        )
        val (gemSpec, _) = DshProviderSyncMapper.prepare(gemini)
        assertEquals("google-generative-ai", gemSpec.piAiApi)
        assertEquals("https://generativelanguage.googleapis.com/v1beta", gemSpec.baseUrl)

        val customHdr = Fixtures.resolved(
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            auth = AuthSpec(AuthMethod.X_API_KEY, "", ApiKeySecret.of("sk-header-1234567890"))
        )
        assertEquals("x-api-key", DshProviderSyncMapper.prepare(customHdr).first.authHeaderName)

        try {
            DshProviderSyncMapper.prepare(
                Fixtures.resolved(auth = AuthSpec(AuthMethod.QUERY_PARAM, "key", ApiKeySecret.of("abc")))
            )
            fail("Expected QUERY_PARAM to be rejected")
        } catch (e: ProviderException) {
            assertEquals(ProviderErrorKind.INVALID_CONFIG, e.error.kind)
        }

        try {
            DshProviderSyncMapper.prepare(Fixtures.resolved(model = "  "))
            fail("Expected blank model to fail")
        } catch (e: ProviderException) {
            assertEquals(ProviderErrorKind.INVALID_CONFIG, e.error.kind)
        }
    }

    @Test
    fun bridge_script_resolves_termux_paths_and_never_embeds_secrets() {
        val script = DshBridgeScript.buildTermuxLaunchScript(
            token = "abcdef1234567890",
            syncPort = 41001,
            outPort = 41002,
            errPort = 41003,
            nonce = "0123456789abcdef0123456789abcdef"
        )
        assertTrue(script.contains("PREFIX"))
        assertTrue(script.contains("HOME"))
        assertTrue(script.contains("DSH_NOT_FOUND"))
        assertTrue(script.contains("NODE_NOT_FOUND"))
        assertTrue(script.contains("--profile', 'headless"))
        assertFalse(script.contains(Fixtures.KEY))
        assertEquals(600_000L, DSH_EXECUTION_TIMEOUT_MS)
    }

    @Test
    fun ndjson_parser_and_error_mapper_handle_streaming_and_redact_secrets() {
        val session = DshNdjsonParser.parseLine("""{"type":"session","sessionId":"s1","cwd":"/data/data/com.termux/files/home/jarvis-workspace"}""")
        assertTrue(session is DshEvent.SessionStarted)
        assertEquals("s1", (session as DshEvent.SessionStarted).sessionId)

        val toolCall = DshNdjsonParser.parseLine("""{"type":"tool_call","callId":"c1","tool":"bash","input":{"description":"ls","command":"ls -la"}}""")
        assertEquals("bash", (toolCall as DshEvent.ToolCallStarted).toolName)

        val status = DshNdjsonParser.parseLine("""{"type":"status","phase":"step_end","turn":1,"step":1,"usage":{"inputTokens":12,"outputTokens":8,"totalTokens":20}}""")
        assertEquals(20L, (status as DshEvent.StepStatus).usage?.total)

        val textEv = DshNdjsonParser.parseLine("""{"type":"text","text":"Partial chunk"}""")
        assertEquals("Partial chunk", (textEv as DshEvent.TextDelta).text)

        val errReq = DshExecutionRequest(
            provider = DshProviderSyncMapper.prepare(Fixtures.resolved()).first,
            apiKey = ApiKeySecret.of("sk-super-secret-xyz987654"),
            policy = DshRuntimePolicy.forWorkMode(ChatWorkMode.DEVELOP),
            systemPrompt = "SYS",
            taskPrompt = "hi",
            redactor = SecretRedactor()
        )
        val authErr = DshErrorMapper.fromFailure("INVALID_CREDENTIAL", "HTTP 401 rejected sk-super-secret-xyz987654", 1, false, errReq)
        assertEquals(ProviderErrorKind.AUTH_FAILED, authErr.kind)
        assertFalse(authErr.message.contains("sk-super-secret-xyz987654"))

        val timeoutErr = DshErrorMapper.fromFailure(null, "", null, timedOut = true, errReq)
        assertEquals(ProviderErrorKind.TIMEOUT, timeoutErr.kind)

        val missingErr = DshErrorMapper.fromFailure("DSH_NOT_FOUND", "dsh not installed", 127, false, errReq)
        assertEquals(ProviderErrorKind.INVALID_CONFIG, missingErr.kind)
    }

    @Test
    fun provider_engine_routes_all_modes_via_dsh_preserves_context_and_never_falls_back() {
        val transport = FakeTransport()
        val repo = ProviderRepository(MemoryStore(), MemoryVault())
        val mgr = ProviderConfigManager(repo, transport, clock = { 1000L })
        val textYes = mapOf(Capability.TEXT to CapabilityResult(Support.YES, Evidence.PROBE))
        assertNull(mgr.save(Fixtures.profile(id = "p1", base = "https://gw.example.com/v1", model = "coder-1", models = listOf(ModelInfo("coder-1", capabilities = textYes))), "sk-first-secret-11111111"))
        transport.onUrl("/models", 200, Fixtures.openAiModels("coder-1"))
        runBlocking { mgr.activate("p1") }
        transport.requests.clear()

        val rows = RecordingRows()
        val firstChunkGate = CompletableDeferred<Unit>()
        val finishGate = CompletableDeferred<Unit>()

        val fakeRunner = FakeDshRunner { req, cb ->
            cb.onSessionStarted("sess-1", req.workdir ?: "/tmp")
            cb.onTextDelta("First streaming chunk")
            firstChunkGate.complete(Unit)
            finishGate.await()
            cb.onTextDelta(" and final")
            cb.onUsage(TokenUsage(10, 5, 15))
            DshRunOutcome("First streaming chunk and final", TokenUsage(10, 5, 15), 0, "sess-1")
        }

        val executor = DshChatExecutor(fakeRunner, workdirProvider = { "/data/data/com.termux/files/home/jarvis-workspace" })
        val engine = ProviderChatEngine(
            config = mgr,
            transport = transport,
            store = rows,
            scope = scope,
            systemPrompt = { "JARVIS_BASE_SYSTEM_PROMPT" },
            uiThrottleMs = 0L,
            extraContext = { q -> "EXTRA_RULE_FOR:$q" },
            dshExecutor = executor
        )

        val outcome = engine.send("build demo", mode = ChatWorkMode.DEVELOP) as SendOutcome.Started
        assertNotNull(outcome.turnId)

        runBlocking { withTimeout(5_000) { firstChunkGate.await() } }
        assertTrue("Streaming output reached ChatBox BEFORE process finished", rows.partials.any { it.contains("First streaming chunk") })
        finishGate.complete(Unit)
        runBlocking { withTimeout(5_000) { engine.state.first { it is EngineState.Idle } } }

        assertTrue("HttpTransport must NOT be touched when DSH is enabled", transport.requests.isEmpty())
        val req = fakeRunner.requests.single()
        assertEquals("https://gw.example.com/v1", req.provider.baseUrl)
        assertEquals("coder-1", req.provider.modelName)
        assertEquals("sk-first-secret-11111111", fakeRunner.revealedSecrets.single())
        assertFalse(req.policy.disableTools)
        assertTrue(req.systemPrompt.contains("JARVIS_BASE_SYSTEM_PROMPT"))
        assertTrue(req.systemPrompt.contains("EXTRA_RULE_FOR:build demo"))
        assertTrue(req.systemPrompt.contains("MODE: DEVELOP"))
        assertTrue(req.systemPrompt.contains("/data/data/com.termux/files/home/jarvis-workspace"))

        // Switch provider + key + model and send Ask mode -> tools disabled, AskModeGuard strips code, new config synced
        transport.clearRules()
        assertNull(mgr.save(Fixtures.profile(id = "p2", base = "https://second.example.com", protocol = ProviderProtocol.GEMINI, auth = AuthMethod.X_GOOG_API_KEY, model = "gemini-2.5-pro", models = listOf(ModelInfo("gemini-2.5-pro", capabilities = textYes))), "AIza-second-secret-22222222"))
        transport.onUrl("/models", 200, """{"models":[{"name":"models/gemini-2.5-pro","supportedGenerationMethods":["generateContent"]}]}""")
        assertTrue(runBlocking { mgr.activate("p2") } is ActivationResult.Activated)
        transport.requests.clear()

        val askRunner = FakeDshRunner { _, _ ->
            DshRunOutcome("Answer.\n```python\nprint(1)\n```\nDone.", TokenUsage(5, 5, 10), 0, "sess-2")
        }
        val engine2 = ProviderChatEngine(
            config = mgr,
            transport = transport,
            store = rows,
            scope = scope,
            systemPrompt = { "JARVIS_BASE_SYSTEM_PROMPT" },
            uiThrottleMs = 0L,
            dshExecutor = DshChatExecutor(askRunner)
        )
        engine2.send("explain gravity", mode = ChatWorkMode.ASK)
        runBlocking { withTimeout(5_000) { engine2.state.first { it is EngineState.Idle } } }

        val req2 = askRunner.requests.single()
        assertTrue(req2.policy.disableTools)
        assertEquals("read-only", req2.policy.permissionMode)
        assertEquals("https://second.example.com/v1beta", req2.provider.baseUrl)
        assertEquals("gemini-2.5-pro", req2.provider.modelName)
        assertEquals("AIza-second-secret-22222222", askRunner.revealedSecrets.single())
        assertTrue("Conversation history propagated into DSH", req2.taskPrompt.contains("build demo"))
        assertFalse("AskModeGuard strips code fences", rows.rows.last().assistant.contains("print(1)"))
    }

    @Test
    fun engine_uses_builtin_gemini_fallback_via_dsh_and_never_silently_falls_back_on_error() {
        val transport = FakeTransport()
        val mgr = ProviderConfigManager(ProviderRepository(MemoryStore(), MemoryVault()), transport)
        val rows = RecordingRows()

        val failRunner = FakeDshRunner { _, _ ->
            throw ProviderException(ProviderError(ProviderErrorKind.INVALID_CONFIG, "dsh not installed"))
        }
        val builtin = ResolvedProvider(
            profileId = "builtin-gemini",
            name = "Gemini (Built-in)",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            protocol = ProviderProtocol.GEMINI,
            auth = AuthSpec(AuthMethod.X_GOOG_API_KEY, "", ApiKeySecret.of("AIza-builtin-test-3333333")),
            modelId = "gemini-2.5-flash",
            model = ModelInfo("gemini-2.5-flash"),
            realtimeUrl = "",
            sttModelId = "",
            settings = emptyMap()
        )
        val engine = ProviderChatEngine(
            config = mgr,
            transport = transport,
            store = rows,
            scope = scope,
            systemPrompt = { "SYS" },
            uiThrottleMs = 0L,
            dshExecutor = DshChatExecutor(failRunner),
            builtinProviderFallback = { ChatResolution.Ready(builtin) }
        )
        val out = engine.send("hello", mode = ChatWorkMode.CODE)
        assertTrue(out is SendOutcome.Started)
        val state = runBlocking { withTimeout(5_000) { engine.state.first { it is EngineState.Failed || it is EngineState.Idle } } }
        assertTrue("Failures must surface clearly and not fall back", state is EngineState.Failed)
        assertTrue("HttpTransport must remain untouched on DSH failure", transport.requests.isEmpty())
        assertTrue(rows.rows.single().assistant.contains("dsh not installed"))
    }

    @Test
    fun key_rotation_works_across_dsh_attempts() {
        val transport = FakeTransport()
        val repo = ProviderRepository(MemoryStore(), MemoryVault())
        val poolRotation = object : KeyRotationSource {
            var reportedFailure = 0
            var reportedSuccess = 0
            override fun hasKeys(profileId: String) = true
            override fun lease(profileId: String, exclude: Set<String>): KeyLease? = when {
                "k1" !in exclude -> KeyLease("k1", "Primary", "", ApiKeySecret.of("sk-pool-key-111111"))
                "k2" !in exclude -> KeyLease("k2", "Backup", "backup-model", ApiKeySecret.of("sk-pool-key-222222"))
                else -> null
            }
            override fun reportSuccess(keyId: String) { reportedSuccess++ }
            override fun reportFailure(keyId: String, error: ProviderError): KeyFailure {
                reportedFailure++
                return KeyFailure.AUTH
            }
            override fun unavailableSummary(profileId: String) = "None"
        }
        val textYes = mapOf(Capability.TEXT to CapabilityResult(Support.YES, Evidence.PROBE))
        val mgr = ProviderConfigManager(repo, transport, keyRotation = poolRotation)
        assertNull(mgr.save(Fixtures.profile(id = "p1", model = "m1", models = listOf(ModelInfo("m1", capabilities = textYes))), "sk-initial-key-1234567890"))
        transport.onUrl("/models", 200, Fixtures.openAiModels("m1"))
        val act = runBlocking { mgr.activate("p1") }
        assertTrue(act is ActivationResult.Activated)

        val rows = RecordingRows()
        val runner = FakeDshRunner { req, _ ->
            if (req.apiKey?.reveal() == "sk-pool-key-111111") {
                throw ProviderException(ProviderError(ProviderErrorKind.AUTH_FAILED, "HTTP 401", 401))
            }
            DshRunOutcome("Rotated success", null, 0, "s-rot")
        }
        val engine = ProviderChatEngine(
            config = mgr,
            transport = transport,
            store = rows,
            scope = scope,
            systemPrompt = { "SYS" },
            keyRotation = poolRotation,
            dshExecutor = DshChatExecutor(runner)
        )
        engine.send("test rotation")
        runBlocking { withTimeout(5_000) { engine.state.first { it is EngineState.Idle } } }

        assertEquals(2, runner.requests.size)
        assertEquals("m1", runner.requests[0].provider.modelName)
        assertEquals("backup-model", runner.requests[1].provider.modelName)
        assertEquals(1, poolRotation.reportedFailure)
        assertEquals(1, poolRotation.reportedSuccess)
        assertEquals("Rotated success", rows.rows.single().assistant)
    }
}
