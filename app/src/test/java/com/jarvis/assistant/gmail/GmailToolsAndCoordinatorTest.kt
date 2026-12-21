package com.jarvis.assistant.gmail

import com.google.gson.JsonObject
import com.jarvis.assistant.artifacts.EmailActionStatus
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.repository.ChatRepository
import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.KeyVault
import com.jarvis.assistant.provider.OkHttpTransport
import com.jarvis.assistant.tools.AuditLog
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.MapSettings
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.ScriptedConfirmer
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolExecutor
import com.jarvis.assistant.tools.ToolRegistry
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.Workspace
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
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
class GmailToolsAndCoordinatorTest {

    private lateinit var server: MockWebServer
    private val queue = ConcurrentLinkedQueue<MockResponse>()
    private lateinit var tempDir: File

    private class MemoryVault : KeyVault {
        private val data = HashMap<String, String>()
        override val available = true
        override val lastError: String? = null
        override fun load(profileId: String) = data[profileId]?.let { ApiKeySecret.of(it) }
        override fun store(profileId: String, key: String): Boolean { data[profileId] = key; return true }
        override fun delete(profileId: String) { data.remove(profileId) }
    }

    @Before
    fun setUp() {
        EmailActionCoordinator.drainStagedForCurrentTurn()
        EmailActionCoordinator.activeUserInstructionText = null
        queue.clear()
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    queue.poll() ?: MockResponse().setResponseCode(500)
                        .setBody("""{"error":{"message":"Unexpected mock request: ${request.path}"}}""")
            }
        }
        server.start()
        tempDir = Files.createTempDirectory("jarvis-gmail-tools").toFile()
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
    }

    @Test
    fun modeARequiresConfirmationAndVoiceYesSendItDispatchesReplyCleanly() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = AppPreferences(ctx)
        val chatRepo = ChatRepository(prefs)
        val storage = SkillHubStorage(ctx, vault = MemoryVault(), appPrefs = prefs)
        storage.replyMode = ReplyMode.CONFIRMATION_REQUIRED

        val repo = GmailRepository(
            apiService = GmailApiService(OkHttpTransport(), server.url("/").toString().trimEnd('/')),
            tokenProvider = { GmailAuthManager.TokenOutcome.Available("ya29.test_token", "me@gmail.com") }
        )
        val coordinator = EmailActionCoordinator(ctx, storage = storage, gmailRepository = repo, chatRepository = chatRepo)

        val reg = ToolRegistry()
        GmailBackgroundTool(
            context = ctx,
            repositoryProvider = { repo },
            coordinatorProvider = { coordinator },
            auditServiceProvider = { GmailAuditService(ctx, storage = storage, gmailRepository = repo, chatRepository = chatRepo) }
        ).all().forEach(reg::register)

        val policy = PermissionPolicy(MapSettings())
        val executor = ToolExecutor(reg, policy, AuditLog(File(tempDir, "audit.jsonl"), SecretRedactor()), { ScriptedConfirmer(Decision.ALLOW_ONCE) }, SecretRedactor(), Workspace(tempDir))

        // Numbered target from earlier report ("Reply to #1")
        GmailAuditService.saveLatestReplyTargets(
            ctx,
            listOf(
                AnalyzedThreadItem(
                    index = 1,
                    threadId = "th_recruiter_1",
                    subject = "Interview Slot Confirmation",
                    senderName = "Priya HR",
                    senderEmail = "priya@company.com",
                    senderRaw = "Priya HR <priya@company.com>",
                    category = EmailCategory.NEEDS_REPLY,
                    dateFormatted = "Today",
                    timestampMs = System.currentTimeMillis(),
                    isUnread = true,
                    needsReply = true,
                    urgencyScore = 90,
                    summary = "Can you join Thursday 3 PM?",
                    actionSuggested = "Reply suggested",
                    amountDetected = null,
                    isMandateVerification = false,
                    isRecurringSubscription = false,
                    gmailUrl = "https://mail.google.com/mail/u/0/#all/th_recruiter_1",
                    replyToMessageId = "<hr1@company.com>",
                    referencesHeader = null
                )
            )
        )

        // Even if model sets explicit_send_confirmed=true, Mode A MUST NOT send immediately
        EmailActionCoordinator.activeUserInstructionText = "Yes, send it immediately"
        val args = JsonObject().apply {
            addProperty("thread_id", "#1")
            addProperty("body", "Thursday 3 PM works perfectly. Thank you!")
            addProperty("explicit_send_confirmed", true)
        }
        // Staging verifies the thread with one read-only GET (self-reply guard); zero sends.
        queue.add(MockResponse().setResponseCode(200).setBody("""{"id":"th_recruiter_1","messages":[{"id":"m_hr1","threadId":"th_recruiter_1","payload":{"headers":[{"name":"From","value":"Priya HR <priya@company.com>"},{"name":"Subject","value":"Interview Slot Confirmation"},{"name":"Message-ID","value":"<hr1@company.com>"}]}}]}"""))
        val toolRes = executor.execute(ToolCall("c1", "reply_to_email", args, "gemini-chat"))
        assertTrue(toolRes is ToolResult.Ok)
        assertEquals(1, server.requestCount) // one read-only GET thread verification; zero sends

        // Attach staged preview card to a chat turn
        val turn = chatRepo.addCompletedTurn("Reply to #1", toolRes.text)
        coordinator.flushStagedToChatTurn(turn.id)
        val pending = chatRepo.latestPendingEmailAction()!!
        assertEquals(EmailActionStatus.PENDING_APPROVAL, pending.status)
        assertEquals("priya@company.com", pending.to)
        assertEquals("Re: Interview Slot Confirmation", pending.subject)

        // Now user says "Yes, send it." -> coordinator sends once via Gmail API
        queue.add(MockResponse().setResponseCode(200).setBody("""{"emailAddress":"me@gmail.com"}""")) // getProfile self-reply check
        queue.add(MockResponse().setResponseCode(200).setBody("""{"id":"msg_sent_99","threadId":"th_recruiter_1","labelIds":["SENT"]}"""))
        val confirmOutcome = coordinator.confirmLatestPendingByVoice()
        assertTrue(confirmOutcome is EmailActionCoordinator.CardActionResult.Success)
        assertEquals(3, server.requestCount) // GET thread + GET profile + POST send
        assertEquals(EmailActionStatus.SENT, chatRepo.turnById(turn.id)!!.resolvedEmailActions.single().status)
    }

    @Test
    fun modeBNeverAutoSendsFromGeneralAnalysisButSendsOnExplicitCommand() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = AppPreferences(ctx)
        val chatRepo = ChatRepository(prefs)
        val storage = SkillHubStorage(ctx, vault = MemoryVault(), appPrefs = prefs)
        storage.replyMode = ReplyMode.AUTONOMOUS_SENDING

        val repo = GmailRepository(
            apiService = GmailApiService(OkHttpTransport(), server.url("/").toString().trimEnd('/')),
            tokenProvider = { GmailAuthManager.TokenOutcome.Available("ya29.test_token", "me@gmail.com") }
        )
        val coordinator = EmailActionCoordinator(ctx, storage = storage, gmailRepository = repo, chatRepository = chatRepo)

        // General analysis request MUST still stage for confirmation instead of auto-sending
        val prepAnalysis = coordinator.prepareOrExecuteReply(
            threadId = "th_a",
            to = "a@example.com",
            subject = "Meeting",
            body = "Sounds good",
            userRequestText = "Jarvis, give me a report of my Gmail",
            explicitToolConfirmed = false
        )
        assertTrue(prepAnalysis is EmailActionCoordinator.ReplyPreparationResult.QueuedForConfirmation)
        assertEquals(0, server.requestCount)
        EmailActionCoordinator.drainStagedForCurrentTurn()

        // Explicit send instruction in Mode B sends immediately (profile self-check + getThread auto-header resolution + send)
        queue.add(MockResponse().setResponseCode(200).setBody("""{"emailAddress":"me@gmail.com"}"""))
        queue.add(MockResponse().setResponseCode(200).setBody("""{"id":"th_a","messages":[{"id":"m0","threadId":"th_a","payload":{"headers":[{"name":"Message-ID","value":"<m0@example.com>"}]}}]}"""))
        queue.add(MockResponse().setResponseCode(200).setBody("""{"id":"msg_auto_1","threadId":"th_a","labelIds":["SENT"]}"""))
        val prepExplicit = coordinator.prepareOrExecuteReply(
            threadId = "th_a",
            to = "a@example.com",
            subject = "Meeting",
            body = "Sounds good, sending confirmation.",
            userRequestText = "Reply to Alice and send the email right now",
            explicitToolConfirmed = true
        )
        assertTrue(prepExplicit is EmailActionCoordinator.ReplyPreparationResult.SentAutonomously)
        assertEquals(3, server.requestCount) // GET profile + GET thread + POST send
    }
}
