package com.jarvis.assistant.provider

import com.google.gson.JsonParser
import com.jarvis.assistant.tools.AuditLog
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.ExecutorBackend
import com.jarvis.assistant.tools.MapSettings
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.ScriptedConfirmer
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolExecutor
import com.jarvis.assistant.tools.ToolRegistry
import com.jarvis.assistant.tools.Workspace
import com.jarvis.assistant.tools.builtin.FileTools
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
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalTaskIntelligenceAndToolsTest {

    private val dir: File = Files.createTempDirectory("jarvis-local-intel").toFile()
    private val ws = Workspace(dir)
    private val redactor = SecretRedactor()
    private val registry = ToolRegistry().also { r -> FileTools.all().forEach(r::register) }
    private val exec = ToolExecutor(
        registry,
        PermissionPolicy(MapSettings()),
        AuditLog(File(dir, ".a/audit.jsonl"), redactor),
        { ScriptedConfirmer(Decision.ALLOW_ONCE) },
        redactor,
        ws
    )
    private val backend = ExecutorBackend(registry, exec)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        dir.deleteRecursively()
    }

    @Test
    fun local_intelligence_classifies_tiers_and_domain_lenses_with_rich_rules() {
        val simpleGame = LocalTaskIntelligence.classify("Build a sleek snake game", ChatWorkMode.DEVELOP, workdir = dir.path)
        assertEquals(TaskTier.SIMPLE, simpleGame.tier)
        assertTrue(DomainLens.GAME_INTERACTIVE in simpleGame.lenses)
        assertTrue(DomainLens.WEB_UI in simpleGame.lenses)
        assertTrue(simpleGame.directive.contains("Interactive Game Engineering Advice"))
        assertTrue(simpleGame.directive.contains("project_check"))

        val complex = LocalTaskIntelligence.classify(
            "Build a full stack e-commerce dashboard with authentication, database, and Three.js product viewer",
            ChatWorkMode.DEVELOP
        )
        assertEquals(TaskTier.COMPLEX, complex.tier)
        assertEquals(Int.MAX_VALUE, complex.maxToolCalls)
        assertTrue(complex.directive.contains("VERIFY REALITY FIRST"))
        assertTrue(complex.directive.contains("edit_file"))

        val gmailAudit = LocalTaskIntelligence.classify("Check my Gmail inbox and draft a reply", ChatWorkMode.DEVELOP)
        assertTrue(DomainLens.GMAIL_AUTOMATION in gmailAudit.lenses)
        assertTrue(gmailAudit.directive.contains("search_gmail"))

        val ask = LocalTaskIntelligence.classify("Compare Kotlin and Java", ChatWorkMode.ASK)
        assertEquals(TaskTier.CONVERSATIONAL, ask.tier)
        assertEquals(0, ask.maxToolCalls)
        assertFalse(ask.directive.contains("write_file"))
    }


    private suspend fun readFirst(path: String) = backend.execute(
        ToolCall(id = "r-" + System.nanoTime(), name = "read_file", args = JsonParser.parseString("""{"path":"$path"}""").asJsonObject, source = "test")
    )

    @Test
    fun edit_file_refuses_a_file_that_was_not_read_first() = runBlocking {
        val target = File(dir, "unread.js")
        target.writeText("let x = 1;\n")
        val res = backend.execute(
            ToolCall(
                id = "g1",
                name = "edit_file",
                args = JsonParser.parseString("""{"path":"unread.js","target":"x = 1","replacement":"x = 2"}""").asJsonObject,
                source = "test"
            )
        )
        assertFalse(res.isOk)
        assertTrue(res.text.contains("read_file"))
        assertEquals("let x = 1;\n", target.readText())
    }

    @Test
    fun edit_file_tool_performs_surgical_edits_and_enforces_exact_match_guards() = runBlocking {
        val target = File(dir, "app.js")
        target.writeText("const a = 1;\nconst b = 2;\nconsole.log(a + b);\n")
        assertTrue(readFirst("app.js").isOk)

        // Single exact replacement succeeds
        val okRes = backend.execute(
            ToolCall(
                id = "e1",
                name = "edit_file",
                args = JsonParser.parseString("""{"path":"app.js","target":"const b = 2;","replacement":"const b = 42;"}""").asJsonObject,
                source = "test"
            )
        )
        assertTrue(okRes.text, okRes.isOk)
        assertEquals("const a = 1;\nconst b = 42;\nconsole.log(a + b);\n", target.readText())

        // Ambiguous duplicate match without replace_all fails clearly
        target.writeText("item\nitem\n")
        assertTrue(readFirst("app.js").isOk)
        val dupErr = backend.execute(
            ToolCall(
                id = "e2",
                name = "edit_file",
                args = JsonParser.parseString("""{"path":"app.js","target":"item","replacement":"entry"}""").asJsonObject,
                source = "test"
            )
        )
        assertFalse(dupErr.isOk)
        assertTrue(dupErr.text.contains("matches 2 places"))

        // replace_all=true updates all occurrences
        val allOk = backend.execute(
            ToolCall(
                id = "e3",
                name = "edit_file",
                args = JsonParser.parseString("""{"path":"app.js","target":"item","replacement":"entry","replace_all":true}""").asJsonObject,
                source = "test"
            )
        )
        assertTrue(allOk.isOk)
        assertEquals("entry\nentry\n", target.readText())
    }

    @Test
    fun openai_tool_loop_preserves_multimodal_attachments_and_reasoning_content() = runBlocking {
        val transport = FakeTransport()
        var turn = 0
        transport.addRule({ it.url.endsWith("/chat/completions") }) {
            if (turn++ == 0) {
                HttpResponse(
                    200,
                    """{"choices":[{"message":{"role":"assistant","reasoning_content":"Inspecting image then writing index.html","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"write_file","arguments":"{\"path\":\"index.html\",\"content\":\"<h1>Hi</h1>\",\"overwrite\":true}"}}]}}]}"""
                )
            } else {
                HttpResponse(200, Fixtures.completion("Created index.html from the image."))
            }
        }

        val req = ChatRequest(
            provider = Fixtures.resolved(model = "deepseek-reasoner"),
            system = "SYS",
            messages = listOf(ChatMessage(ChatRole.USER, "Build this UI", listOf(ChatAttachment.Image("image/png", "AAAA")))),
            maxTokens = 2048
        )
        val activities = ArrayList<String>()
        val loop = OpenAiToolLoop(transport, backend).apply {
            onHeartbeat = { msg -> if (msg != null) activities += msg }
        }
        val result = loop.run(req, "test-source")
        assertEquals("Created index.html from the image.", result.text)
        assertEquals("<h1>Hi</h1>", File(dir, "index.html").readText())

        val firstBody = JsonParser.parseString(transport.bodyOf(transport.requests[0])).asJsonObject
        val firstParts = firstBody["messages"].asJsonArray[1].asJsonObject["content"].asJsonArray
        assertEquals("image_url", firstParts[1].asJsonObject["type"].asString)
        assertEquals(2048, firstBody["max_tokens"].asInt)

        val secondBody = JsonParser.parseString(transport.bodyOf(transport.requests[1])).asJsonObject
        val assistantMsg = secondBody["messages"].asJsonArray[2].asJsonObject
        assertEquals("Inspecting image then writing index.html", assistantMsg["reasoning_content"].asString)
        assertTrue(activities.any { it.contains("Thinking: Inspecting image") })
    }

    @Test
    fun provider_engine_runs_tools_with_image_attachments_and_never_returns_empty_summary() {
        val store = MemoryStore()
        val vault = MemoryVault()
        val repo = ProviderRepository(store, vault)
        val routes = RoutingStore(store)
        val transport = FakeTransport()
        val mgr = ProviderConfigManager(repo, transport, routes = routes)

        val caps = mapOf(
            Capability.TEXT to CapabilityResult(Support.YES, Evidence.PROBE),
            Capability.IMAGE_INPUT to CapabilityResult(Support.YES, Evidence.PROBE),
            Capability.TOOLS to CapabilityResult(Support.YES, Evidence.PROBE)
        )
        val profile = Fixtures.profile(
            id = "custom-gw",
            base = "https://gw.custom.example/v1",
            model = "custom-vision-coder",
            models = listOf(ModelInfo("custom-vision-coder", capabilities = caps))
        )
        assertNull(mgr.save(profile, "sk-custom-key-1234567890"))
        transport.onUrl("/models", 200, Fixtures.openAiModels("custom-vision-coder"))
        assertTrue(runBlocking { mgr.activate("custom-gw") } is ActivationResult.Activated)

        // Ensure even with a built-in Gemini fallback supplied, active custom provider wins for CHAT and CODING
        var n = 0
        transport.addRule({ it.url.endsWith("/chat/completions") }) {
            if (n++ == 0) {
                HttpResponse(
                    200,
                    """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"write_file","arguments":"{\"path\":\"ui.html\",\"content\":\"<div>Done</div>\",\"overwrite\":true}"}}]}}]}"""
                )
            } else {
                // Model returns no text after writing file -> fallback summary prevents empty bubble
                HttpResponse(200, """{"choices":[{"message":{"role":"assistant","content":"   "}}]}""")
            }
        }

        val chatRows = object : ChatTurnStore {
            val rows = ArrayList<Pair<String, String>>()
            override fun completedTurns(excludingId: String?) = emptyList<StoredTurn>()
            override fun begin(displayText: String, attachment: AttachmentRef?): String {
                rows += displayText to ""; return "turn-${rows.size}"
            }
            override fun updatePartial(id: String, text: String) {}
            override fun finish(id: String, text: String) { rows[0] = rows[0].first to text }
            override fun fail(id: String, partial: String, errorText: String) { rows[0] = rows[0].first to errorText }
            override fun resetForRetry(id: String) = true
            override fun userText(id: String) = rows.firstOrNull()?.first
        }

        val geminiFallback = ChatResolution.Ready(
            Fixtures.resolved(
                protocol = ProviderProtocol.GEMINI,
                base = "https://generativelanguage.googleapis.com/v1beta",
                model = "gemini-2.5-flash"
            )
        )
        val engine = ProviderChatEngine(
            config = mgr,
            transport = transport,
            store = chatRows,
            scope = scope,
            systemPrompt = { "SYS" },
            uiThrottleMs = 0L,
            toolBackend = { backend },
            builtinProviderFallback = { geminiFallback },
            workdirProvider = { dir.absolutePath }
        )

        val out = engine.send(
            "Make ui.html from this image",
            attachments = listOf(ChatAttachment.Image("image/png", "AAAA"))
        )
        assertTrue(out is SendOutcome.Started)
        assertTrue((out as SendOutcome.Started).providerLabel.contains("custom-vision-coder"))
        runBlocking { withTimeout(5_000) { engine.state.first { it is EngineState.Idle || it is EngineState.Failed } } }

        assertTrue(File(dir, "ui.html").exists())
        assertTrue(transport.requests.any { it.url.startsWith("https://gw.custom.example/v1/chat/completions") })
        assertTrue(transport.requests.none { it.url.contains("generativelanguage.googleapis.com") })
        val firstReqBody = JsonParser.parseString(transport.bodyOf(transport.requests.last { it.url.contains("chat/completions") && transport.bodyOf(it).contains("image_url") })).asJsonObject
        assertTrue("Tools must remain enabled when image is attached", firstReqBody.has("tools"))
        assertTrue("Final answer must never be blank", chatRows.rows[0].second.isNotBlank())
        assertNotNull(LocalTaskIntelligence.fallbackSummary(listOf("ui.html"), listOf(ToolArtifact("p", "ui.html", "text/html")), null))
    }
}
