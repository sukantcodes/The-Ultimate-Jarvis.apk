package com.jarvis.assistant.provider

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.AuditLog
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.ExecutorBackend
import com.jarvis.assistant.tools.MapSettings
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ScriptedConfirmer
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolExecutor
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolRegistry
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.builtin.FileTools
import com.jarvis.assistant.tools.memory.MemoryAutoExtractor
import com.jarvis.assistant.tools.memory.MemoryStore
import com.jarvis.assistant.tools.Workspace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SectionDContextAndMemoryTest {

    private val tmpDir: File = Files.createTempDirectory("jarvis-sec-d").toFile()

    @After
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun contextAccountingCountsToolSchemasAndRejectsOverflowWithoutSilentTruncation() {
        val result = PromptContextManager.buildContextSafely(
            history = emptyList(),
            newText = "x".repeat(4_000),
            attachments = emptyList(),
            systemText = "sys",
            tokenMode = TokenMode.HIGH,
            modelContextTokens = 8_192L,
            toolSchemaTokens = 5_000,
            toolSystemTokens = 1_000
        )
        assertTrue(result is ContextFitResult.ExceedsModelCapacity)
        val overflow = result as ContextFitResult.ExceedsModelCapacity
        assertTrue(overflow.reason.contains("tool schemas 5000"))
    }

    @Test
    fun modelContextWindowsResolvesKnownFamilies() {
        assertEquals(1_048_576L, ModelContextWindows.resolve("gemini-3.5-flash-lite", 0L))
        assertEquals(200_000L, ModelContextWindows.resolve("anthropic/claude-sonnet-4", 0L))
        assertEquals(65_536L, ModelContextWindows.resolve("deepseek-r1", 0L))
        assertEquals(32_768L, ModelContextWindows.resolve("llama-3.3-70b-versatile", 0L))
        assertEquals(99_000L, ModelContextWindows.resolve("custom-model", 99_000L))
    }

    @Test
    fun historySelectionIsStrictlyContiguousAndReservesSummaryBudget() {
        val turns = listOf(
            StoredTurn("1", "my name is Sukant and remember I prefer Kotlin", "Noted."),
            StoredTurn("2", "tiny middle", "ok"),
            StoredTurn("3", "HUGE ".repeat(1_200), "BIG ".repeat(1_200)),
            StoredTurn("4", "latest small question", "latest small answer")
        )
        val fit = PromptContextManager.buildContextSafely(
            history = turns,
            newText = "follow up",
            attachments = emptyList(),
            systemText = "sys",
            tokenMode = TokenMode.LOW,
            modelContextTokens = 12_000L,
            toolSchemaTokens = 1_200,
            toolSystemTokens = 400
        ) as ContextFitResult.Ready
        // Turn 3 overflowed so turns 1, 2, 3 must ALL move into dropped/summary; turn 2 must NOT stay non-contiguously.
        assertTrue(fit.droppedTurns.map { it.id }.containsAll(listOf("1", "2", "3")))
        assertTrue(fit.messages.first().text.contains("PRIOR CONVERSATION SUMMARY"))
        assertTrue(fit.budgetReport != null && fit.budgetReport!!.summaryTokens > 0)
    }

    @Test
    fun lazyToolBackendDiscoversAndLoadsHiddenTools() = runBlocking {
        val hidden = object : Tool {
            override val spec = ToolSpec("gmail_search", "Search emails in Gmail inbox", listOf(ToolParam("q", required = true)), Risk.READ, "gmail")
            override suspend fun run(args: JsonObject, ctx: ToolContext) = ToolResult.Ok("email_hit")
        }
        val core = object : Tool {
            override val spec = ToolSpec("read_file", "Read a workspace file", emptyList(), Risk.READ, "files")
            override suspend fun run(args: JsonObject, ctx: ToolContext) = ToolResult.Ok("content")
        }
        val inner = object : ToolBackend {
            override fun specs() = listOf(core.spec, hidden.spec)
            override suspend fun execute(call: ToolCall) = if (call.name == "gmail_search") ToolResult.Ok("email_hit") else ToolResult.Ok("content")
        }
        val lazy = LazyToolBackend(inner, initialAllowed = setOf("read_file"))
        assertFalse(lazy.specs().any { it.name == "gmail_search" })
        assertTrue(lazy.specs().any { it.name == LazyToolBackend.TOOL_SEARCH })

        val searchRes = lazy.execute(ToolCall("1", LazyToolBackend.TOOL_SEARCH, JsonParser.parseString("""{"query":"gmail"}""").asJsonObject, "t"))
        assertTrue(searchRes.isOk && searchRes.text.contains("gmail_search"))

        val loadRes = lazy.execute(ToolCall("2", LazyToolBackend.TOOL_LOAD, JsonParser.parseString("""{"names":"gmail_search"}""").asJsonObject, "t"))
        assertTrue(loadRes.isOk)
        assertTrue(lazy.specs().any { it.name == "gmail_search" })
    }

    @Test
    fun memoryAutoExtractorCapturesMultilingualFactsAndBlocksSecrets() {
        val store = MemoryStore(File(tmpDir, "memories.json"))
        val saved = MemoryAutoExtractor.extractAndSave(
            "Yaad rakhna mera naam Sukant hai. I prefer dark theme. Always keep responses concise.",
            store
        )
        assertTrue(saved.isNotEmpty())
        assertTrue(store.list().any { it.text.contains("Sukant", ignoreCase = true) })

        val refused = MemoryAutoExtractor.extractAndSave(
            "Remember my api_key=sk-1234567890abcdefghijklmnop",
            store
        )
        assertTrue(refused.isEmpty())
    }

    @Test
    fun steeringMessageAndFocusReminderAreInjectedIntoToolLoop() = runBlocking {
        val ws = Workspace(tmpDir)
        val redactor = SecretRedactor()
        val registry = ToolRegistry().also { r -> FileTools.all().forEach(r::register) }
        val exec = ToolExecutor(registry, PermissionPolicy(MapSettings()), AuditLog(File(tmpDir, ".a/audit.jsonl"), redactor), { ScriptedConfirmer(Decision.ALLOW_ONCE) }, redactor, ws)
        val backend = ExecutorBackend(registry, exec)
        val tr = FakeTransport()
        val callBody = { i: Int ->
            """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c$i","type":"function","function":{"name":"write_file","arguments":"{\"path\":\"f$i.txt\",\"content\":\"ok\"}"}}]}}]}"""
        }
        var round = 0
        tr.addRule({ it.url.endsWith("chat/completions") }) {
            val r = round++
            HttpResponse(200, if (r < 6) callBody(r) else Fixtures.completion("done"))
        }
        var steerOnce = true
        val loop = OpenAiToolLoop(tr, backend, maxRounds = 10).apply {
            focusReminder = "[GOAL REMINDER] Keep dark theme."
            pendingSteeringProvider = {
                if (round == 1 && steerOnce) {
                    steerOnce = false
                    listOf("Switch header to compact layout")
                } else emptyList()
            }
        }
        val res = loop.run(ChatRequest(Fixtures.resolved(), "sys", listOf(ChatMessage(ChatRole.USER, "go"))), "t")
        assertEquals("done", res.text)
        val allBodies = tr.requests.map { (it.body as HttpBody.Text).content }
        assertTrue("steering message must be injected", allBodies.any { it.contains("Switch header to compact layout") })
        assertTrue("focus reminder must be injected at round 6", allBodies.any { it.contains("[GOAL REMINDER] Keep dark theme.") })
    }

    @Test
    fun streamingOpenAiToolLoopEmitsTextDeltas() = runBlocking {
        val ws = Workspace(tmpDir)
        val redactor = SecretRedactor()
        val registry = ToolRegistry().also { r -> FileTools.all().forEach(r::register) }
        val exec = ToolExecutor(registry, PermissionPolicy(MapSettings()), AuditLog(File(tmpDir, ".a/audit.jsonl"), redactor), { ScriptedConfirmer(Decision.ALLOW_ONCE) }, redactor, ws)
        val backend = ExecutorBackend(registry, exec)
        val streamTransport = object : HttpTransport {
            override suspend fun execute(request: HttpRequestSpec): HttpResponse = HttpResponse(500, "unexpected non-stream")
            override fun streamLines(request: HttpRequestSpec): Flow<String> = flowOf(
                """data: {"choices":[{"delta":{"content":"Hello "}}]}""",
                "",
                """data: {"choices":[{"delta":{"content":"world"},"finish_reason":"stop"}]}""",
                "",
                "data: [DONE]"
            )
            override suspend fun probeWebSocket(request: HttpRequestSpec, firstMessage: String, timeoutMs: Long): WsProbe =
                WsProbe(ok = false, detail = "not used")
        }
        val deltas = mutableListOf<String>()
        val loop = OpenAiToolLoop(streamTransport, backend).apply {
            streamEnabled = true
            onStreamDelta = { deltas += it }
        }
        val res = loop.run(ChatRequest(Fixtures.resolved(), "sys", listOf(ChatMessage(ChatRole.USER, "hi"))), "s")
        assertEquals("Hello world", res.text)
        assertEquals(listOf("Hello ", "world"), deltas)
    }

    @Test
    fun oversizedToolOutputSpillsToDiskWhenConfigured() = runBlocking {
        File(tmpDir, "big.txt").writeText("A".repeat(12_000))
        val spill = File(tmpDir, "spill")
        val ws = Workspace(tmpDir)
        val redactor = SecretRedactor()
        val registry = ToolRegistry().also { r -> FileTools.all().forEach(r::register) }
        val exec = ToolExecutor(registry, PermissionPolicy(MapSettings()), AuditLog(File(tmpDir, ".a/audit.jsonl"), redactor), { ScriptedConfirmer(Decision.ALLOW_ONCE) }, redactor, ws)
        val backend = ExecutorBackend(registry, exec)
        val tr = FakeTransport()
        var idx = 0
        tr.addRule({ it.url.endsWith("chat/completions") }) {
            HttpResponse(200, if (idx++ == 0) """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"read_file","arguments":"{\"path\":\"big.txt\",\"max_chars\":12000}"}}]}}]}""" else Fixtures.completion("done"))
        }
        val loop = OpenAiToolLoop(tr, backend, maxResultChars = 1_000).apply { spilloverDir = spill }
        loop.run(ChatRequest(Fixtures.resolved(), "sys", listOf(ChatMessage(ChatRole.USER, "read"))), "sp")
        val sentToolText = JsonParser.parseString((tr.requests[1].body as HttpBody.Text).content).asJsonObject
            .getAsJsonArray("messages").last().asJsonObject.get("content").asString
        assertTrue(sentToolText.contains("Full output saved to"))
        assertNotNull(spill.listFiles()?.firstOrNull())
    }
}
