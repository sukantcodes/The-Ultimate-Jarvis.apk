package com.jarvis.assistant.gmail

import com.google.gson.JsonParser
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.repository.ChatRepository
import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.AuthMethod
import com.jarvis.assistant.provider.AuthSpec
import com.jarvis.assistant.provider.Capability
import com.jarvis.assistant.provider.CapabilityResult
import com.jarvis.assistant.provider.ChatMessage
import com.jarvis.assistant.provider.ChatRequest
import com.jarvis.assistant.provider.ChatRole
import com.jarvis.assistant.provider.Evidence
import com.jarvis.assistant.provider.FakeTransport
import com.jarvis.assistant.provider.GeminiToolLoop
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpResponse
import com.jarvis.assistant.provider.KeyVault
import com.jarvis.assistant.provider.ModelInfo
import com.jarvis.assistant.provider.OkHttpTransport
import com.jarvis.assistant.provider.ProviderProtocol
import com.jarvis.assistant.provider.ResolvedProvider
import com.jarvis.assistant.provider.Support
import com.jarvis.assistant.tools.AuditLog
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.ExecutorBackend
import com.jarvis.assistant.tools.MapSettings
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.ScriptedConfirmer
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.ToolExecutor
import com.jarvis.assistant.tools.ToolRegistry
import com.jarvis.assistant.tools.Workspace
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GeminiGmailToolLoopTest {

    private lateinit var gmailServer: MockWebServer
    private val queue = ConcurrentLinkedQueue<MockResponse>()
    private lateinit var tempDir: File

    private class VaultMem : KeyVault {
        private val map = HashMap<String, String>()
        override val available = true
        override val lastError: String? = null
        override fun load(profileId: String) = map[profileId]?.let { ApiKeySecret.of(it) }
        override fun store(profileId: String, key: String): Boolean { map[profileId] = key; return true }
        override fun delete(profileId: String) { map.remove(profileId) }
    }

    @Before
    fun setUp() {
        EmailActionCoordinator.drainStagedForCurrentTurn()
        EmailActionCoordinator.activeUserInstructionText = null
        queue.clear()
        gmailServer = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    queue.poll() ?: MockResponse().setResponseCode(500)
                        .setBody("""{"error":{"message":"Unexpected mock request: ${request.path}"}}""")
            }
        }
        gmailServer.start()
        tempDir = Files.createTempDirectory("jarvis-gemini-gmail").toFile()
    }

    @After
    fun tearDown() {
        gmailServer.shutdown()
        tempDir.deleteRecursively()
    }

    @Test
    fun geminiToolLoopExecutesSearchGmailAndGeneratePdfReportAndCollectsPdfArtifact() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = AppPreferences(ctx)
        val storage = SkillHubStorage(ctx, vault = VaultMem(), appPrefs = prefs)
        storage.saveGmailToken("me@gmail.com", "ya29.loop_token", System.currentTimeMillis() + 3_600_000L)

        // Gmail server responses for search_gmail + generate_pdf_report
        queue.add(MockResponse().setResponseCode(200).setBody("""{"threads":[{"id":"t_loop_1","snippet":"Your flight itinerary"}]}"""))
        queue.add(MockResponse().setResponseCode(200).setBody("""{"threads":[{"id":"t_loop_1","snippet":"Your flight itinerary"}]}"""))
        queue.add(MockResponse().setResponseCode(200).setBody("""{"id":"t_loop_1","messages":[{"id":"m1","threadId":"t_loop_1","labelIds":["INBOX","UNREAD"],"internalDate":"1733201000000","snippet":"Flight confirmed","payload":{"mimeType":"text/plain","headers":[{"name":"Subject","value":"Flight Itinerary"},{"name":"From","value":"Airline <no-reply@air.com>"}]}}]}"""))

        val repo = GmailRepository(
            GmailApiService(OkHttpTransport(), gmailServer.url("/").toString().trimEnd('/')),
            { GmailAuthManager.TokenOutcome.Available("ya29.loop_token", "me@gmail.com") }
        )
        val chatRepo = ChatRepository(prefs)
        val auditService = GmailAuditService(ctx, storage = storage, gmailRepository = repo, chatRepository = chatRepo)

        val reg = ToolRegistry()
        GmailBackgroundTool(
            context = ctx,
            repositoryProvider = { repo },
            coordinatorProvider = { EmailActionCoordinator(ctx, storage, repo, chatRepo) },
            auditServiceProvider = { auditService }
        ).all().forEach(reg::register)

        val exec = ToolExecutor(
            reg, PermissionPolicy(MapSettings()),
            AuditLog(File(tempDir, "audit.jsonl"), SecretRedactor()),
            { ScriptedConfirmer(Decision.ALLOW_ONCE) }, SecretRedactor(), Workspace(tempDir)
        )
        val backend = ExecutorBackend(reg, exec)

        val geminiRound1 = """
            {
              "candidates": [{
                "content": {
                  "role": "model",
                  "parts": [{
                    "thoughtSignature": "sig_round_1",
                    "functionCall": {
                      "id": "call_search_1",
                      "name": "search_gmail",
                      "args": {"query": "is:unread"}
                    }
                  }]
                }
              }]
            }
        """.trimIndent()
        val geminiRound2 = """
            {
              "candidates": [{
                "content": {
                  "role": "model",
                  "parts": [{
                    "functionCall": {
                      "id": "call_pdf_2",
                      "name": "generate_pdf_report",
                      "args": {"mode": "gmail_audit"}
                    }
                  }]
                }
              }]
            }
        """.trimIndent()
        val geminiRound3 = """
            {
              "candidates": [{
                "content": {
                  "role": "model",
                  "parts": [{"text": "Here is your Gmail report and attached PDF."}]
                },
                "finishReason": "STOP"
              }]
            }
        """.trimIndent()

        var roundIdx = 0
        val responses = listOf(geminiRound1, geminiRound2, geminiRound3)
        val fakeGemini = FakeTransport().apply {
            addRule({ it.url.contains(":generateContent") }) {
                HttpResponse(200, responses[minOf(roundIdx++, responses.size - 1)])
            }
        }

        val resolvedProvider = ResolvedProvider(
            profileId = "builtin-gemini",
            name = "Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            protocol = ProviderProtocol.GEMINI,
            auth = AuthSpec(AuthMethod.X_GOOG_API_KEY, "", ApiKeySecret.of("AIzaFakeKey1234567890")),
            modelId = "gemini-2.5-flash",
            model = ModelInfo(
                id = "gemini-2.5-flash",
                displayName = "Gemini 2.5 Flash",
                capabilities = mapOf(Capability.TOOLS to CapabilityResult(Support.YES, Evidence.METADATA)),
                manual = false
            ),
            realtimeUrl = "",
            sttModelId = "",
            settings = emptyMap()
        )
        val req = ChatRequest(resolvedProvider, "You are Jarvis.", listOf(ChatMessage(ChatRole.USER, "Give me a report of my Gmail")))

        val result = GeminiToolLoop(fakeGemini, backend).run(req, "gemini-chat")
        assertNull(result.stoppedEarly)
        assertEquals(2, result.toolCalls)
        assertEquals("Here is your Gmail report and attached PDF.", result.text)
        assertEquals(1, result.artifacts.size)
        assertEquals("application/pdf", result.artifacts.single().mime)
        assertTrue(File(result.artifacts.single().path).isFile)

        // Verify Gemini declarations & functionResponse ID preservation across rounds
        val req1Body = JsonParser.parseString((fakeGemini.requests[0].body as HttpBody.Text).content).asJsonObject
        val declNames = req1Body.getAsJsonArray("tools")[0].asJsonObject.getAsJsonArray("functionDeclarations")
            .map { it.asJsonObject.get("name").asString }
        assertTrue("search_gmail" in declNames)
        assertTrue("generate_pdf_report" in declNames)
        assertTrue("reply_to_email" in declNames)

        val req2Body = JsonParser.parseString((fakeGemini.requests[1].body as HttpBody.Text).content).asJsonObject
        val req2Contents = req2Body.getAsJsonArray("contents")
        val fnResp = req2Contents.last().asJsonObject.getAsJsonArray("parts")[0].asJsonObject.getAsJsonObject("functionResponse")
        assertEquals("call_search_1", fnResp.get("id").asString)
        assertEquals("search_gmail", fnResp.get("name").asString)
        // Model's original part with thoughtSignature remained intact in conversation state
        val modelTurn = req2Contents[req2Contents.size() - 2].asJsonObject.getAsJsonArray("parts")[0].asJsonObject
        assertEquals("sig_round_1", modelTurn.get("thoughtSignature").asString)
    }
}
