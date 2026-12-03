package com.jarvis.assistant.gmail

import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.repository.ChatRepository
import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.FakeTransport
import com.jarvis.assistant.provider.HttpResponse
import com.jarvis.assistant.provider.KeyVault
import com.jarvis.assistant.provider.OkHttpTransport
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
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GmailAuditPdfAndSchedulerTest {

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
        tempDir = Files.createTempDirectory("jarvis-pdf-audit").toFile()
    }

    @After
    fun tearDown() {
        gmailServer.shutdown()
        tempDir.deleteRecursively()
    }

    @Test
    fun extractorSeparatesMandatesFromSubscriptionsAndPdfContainsClickableLinks() {
        val tMandate = GmailThread(
            threadId = "th_mandate_1",
            subject = "UPI AutoPay Mandate Verification - ₹1.00",
            messages = listOf(
                GmailMessage(
                    messageId = "m1", threadId = "th_mandate_1", subject = "UPI AutoPay Mandate Verification - ₹1.00",
                    from = "Razorpay <alerts@razorpay.com>", to = "me@gmail.com", cc = "", dateHeader = "",
                    rfcMessageId = "<m1@rzp>", inReplyTo = null, references = null,
                    labels = listOf("INBOX"), internalDateMs = 1733200000000L,
                    snippet = "Verification amount ₹1.00 for e-mandate registration",
                    plainBody = "", htmlBody = "", readableBody = "Verification amount ₹1.00 for e-mandate registration.",
                    attachments = emptyList(), isUnread = true, isFromUser = false
                )
            ),
            labels = setOf("INBOX", "UNREAD"), participants = listOf("alerts@razorpay.com"),
            latestDateMs = 1733200000000L, snippet = "Verification amount ₹1.00 for e-mandate",
            gmailUrl = "https://mail.google.com/mail/u/0/#all/th_mandate_1",
            hasUnread = true, latestIncomingMessage = null
        )

        val tSub = GmailThread(
            threadId = "th_sub_1",
            subject = "Your Netflix Standard monthly renewal - ₹649",
            messages = listOf(
                GmailMessage(
                    messageId = "m2", threadId = "th_sub_1", subject = "Your Netflix Standard monthly renewal - ₹649",
                    from = "Netflix <info@members.netflix.com>", to = "me@gmail.com", cc = "", dateHeader = "",
                    rfcMessageId = "<m2@nflx>", inReplyTo = null, references = null,
                    labels = listOf("INBOX"), internalDateMs = 1733200500000L,
                    snippet = "Your recurring monthly plan ₹649 will be charged soon",
                    plainBody = "", htmlBody = "", readableBody = "Your recurring monthly plan ₹649 will renew next week.",
                    attachments = emptyList(), isUnread = false, isFromUser = false
                )
            ),
            labels = setOf("INBOX"), participants = listOf("info@members.netflix.com"),
            latestDateMs = 1733200500000L, snippet = "Recurring plan ₹649",
            gmailUrl = "https://mail.google.com/mail/u/0/#all/th_sub_1",
            hasUnread = false, latestIncomingMessage = null
        )

        val tReply = GmailThread(
            threadId = "th_reply_1",
            subject = "Confirm contract deadline by Friday",
            messages = listOf(
                GmailMessage(
                    messageId = "m3", threadId = "th_reply_1", subject = "Confirm contract deadline by Friday",
                    from = "Ananya <ananya@studio.io>", to = "me@gmail.com", cc = "", dateHeader = "",
                    rfcMessageId = "<m3@studio.io>", inReplyTo = null, references = null,
                    labels = listOf("INBOX", "UNREAD"), internalDateMs = 1733201000000L,
                    snippet = "Hi, could you please confirm before Friday deadline?",
                    plainBody = "", htmlBody = "", readableBody = "Hi, could you please confirm before Friday deadline?",
                    attachments = emptyList(), isUnread = true, isFromUser = false
                )
            ),
            labels = setOf("INBOX", "UNREAD"), participants = listOf("ananya@studio.io"),
            latestDateMs = 1733201000000L, snippet = "Could you please confirm before Friday deadline?",
            gmailUrl = "https://mail.google.com/mail/u/0/#all/th_reply_1",
            hasUnread = true, latestIncomingMessage = null
        )

        val analyzed = GmailEvidenceExtractor.analyzeThreads(
            listOf(tMandate, tSub, tReply),
            accountEmail = "me@gmail.com",
            windowLabel = "Last 7 Days"
        )
        assertEquals(1, analyzed.mandatePings.size)
        assertEquals("th_mandate_1", analyzed.mandatePings.single().threadId)
        assertEquals(1, analyzed.subscriptions.size)
        assertEquals("th_sub_1", analyzed.subscriptions.single().threadId)
        assertEquals(1, analyzed.awaitingReply.size)
        assertEquals(1, analyzed.awaitingReply.single().index)
        assertEquals("th_reply_1", analyzed.awaitingReply.single().threadId)

        val outPdf = File(tempDir, "Jarvis_Weekly_Gmail_Report_Test.pdf")
        val pdfRes = GmailPdfReportGenerator.generateReportPdf(analyzed, outPdf, "Test summary line with ₹649.")
        assertTrue(outPdf.isFile && outPdf.length() > 200L)
        assertTrue(pdfRes.clickableLinkCount >= 3)

        val pdfText = String(outPdf.readBytes(), StandardCharsets.ISO_8859_1)
        assertTrue(pdfText.startsWith("%PDF-"))
        assertTrue(pdfText.contains("/Subtype /Link"))
        assertTrue(pdfText.contains("/URI (https://mail.google.com/mail/u/0/#all/th_reply_1)"))
    }

    @Test
    fun auditServiceProducesOutputAAndPdfAndAttachesToChatRepository() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = AppPreferences(ctx)
        val storage = SkillHubStorage(ctx, vault = VaultMem(), appPrefs = prefs)
        storage.saveGmailToken("owner@gmail.com", "ya29.valid_token", System.currentTimeMillis() + 3_600_000L)
        storage.saveGeminiApiKey("AIzaSyFakeKeyForTestPurposes1234567890")

        val bodyB64 = Base64.getUrlEncoder().withoutPadding().encodeToString("Please reply before 5 PM today.".toByteArray())
        queue.add(MockResponse().setResponseCode(200).setBody("""{"threads":[{"id":"t_audit_1","snippet":"Please reply before 5 PM"}]}"""))
        queue.add(MockResponse().setResponseCode(200).setBody("""{"id":"t_audit_1","messages":[{"id":"m1","threadId":"t_audit_1","labelIds":["INBOX","UNREAD"],"internalDate":"1733201000000","snippet":"Please reply before 5 PM","payload":{"mimeType":"text/plain","headers":[{"name":"Subject","value":"Action Required"},{"name":"From","value":"Lead <lead@corp.com>"},{"name":"To","value":"owner@gmail.com"},{"name":"Message-ID","value":"<m1@corp>"}],"body":{"data":"$bodyB64"}}}]}"""))

        val fakeGemini = FakeTransport().apply {
            addRule({ it.url.contains(":generateContent") }) {
                HttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"Priority #1: Lead asked for reply before 5 PM."}]}}]}""")
            }
        }
        val repo = GmailRepository(
            GmailApiService(OkHttpTransport(), gmailServer.url("/").toString().trimEnd('/')),
            { GmailAuthManager.TokenOutcome.Available("ya29.valid_token", "owner@gmail.com") }
        )
        val chatRepo = ChatRepository(prefs)
        val audit = GmailAuditService(ctx, storage = storage, gmailRepository = repo, transport = fakeGemini, chatRepository = chatRepo)

        val outcome = audit.runAuditAndDeliver()
        assertTrue(outcome is GmailAuditService.AuditOutcome.Success)
        val ok = outcome as GmailAuditService.AuditOutcome.Success
        assertTrue(ok.pdfFile.isFile)
        assertTrue(ok.chatMarkdown.contains("Priority #1"))
        val savedTurn = chatRepo.turnById(ok.turnId!!)!!
        assertEquals(1, savedTurn.resolvedFileArtifacts.size)
        assertEquals("application/pdf", savedTurn.resolvedFileArtifacts.single().mimeType)
    }

    @Test
    fun sundaySchedulerCalculatesLocalSundayAcrossWeekdaysAndDst() {
        val zone = ZoneId.of("America/New_York")
        // Wednesday Dec 2, 2026 14:30 -> Sunday Dec 6, 2026 09:00
        val wed = ZonedDateTime.of(2026, 12, 2, 14, 30, 0, 0, zone).toInstant().toEpochMilli()
        val next = ZonedDateTime.ofInstant(
            Instant.ofEpochMilli(GmailReportScheduler.nextSundayTriggerAtMs(wed, zone, 9, 0)),
            zone
        )
        assertEquals(DayOfWeek.SUNDAY, next.dayOfWeek)
        assertEquals(6, next.dayOfMonth)
        assertEquals(9, next.hour)
        assertEquals(0, next.minute)

        // Sunday Dec 6, 2026 08:59 -> SAME Sunday 09:00
        val sunBefore = ZonedDateTime.of(2026, 12, 6, 8, 59, 0, 0, zone).toInstant().toEpochMilli()
        val sameDay = ZonedDateTime.ofInstant(
            Instant.ofEpochMilli(GmailReportScheduler.nextSundayTriggerAtMs(sunBefore, zone, 9, 0)),
            zone
        )
        assertEquals(6, sameDay.dayOfMonth)

        // Sunday Dec 6, 2026 09:05 -> NEXT Sunday Dec 13 09:00
        val sunAfter = ZonedDateTime.of(2026, 12, 6, 9, 5, 0, 0, zone).toInstant().toEpochMilli()
        val nextWeek = ZonedDateTime.ofInstant(
            Instant.ofEpochMilli(GmailReportScheduler.nextSundayTriggerAtMs(sunAfter, zone, 9, 0)),
            zone
        )
        assertEquals(13, nextWeek.dayOfMonth)
    }
}
