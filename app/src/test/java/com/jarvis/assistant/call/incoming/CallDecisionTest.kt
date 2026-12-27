package com.jarvis.assistant.call.incoming

import com.jarvis.assistant.notifications.NotificationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDecisionTest {

    private fun baseInput(
        isForeground: Boolean = false,
        isChatVisible: Boolean = false,
        size: NotificationPolicy.WorkSize = NotificationPolicy.WorkSize.BIG,
        isSuccess: Boolean = true,
        requiresAction: Boolean = false,
        explicitAsk: Boolean = false,
        mode: CallDecision.CallMode = CallDecision.CallMode.BIG_WORK_ONLY,
        allowUrgent: Boolean = true,
        hour: Int = 14,
        dnd: Boolean = false,
        onCall: Boolean = false,
        alreadyRang: Boolean = false
    ) = CallDecision.Input(
        eventId = "evt-1",
        isAppForeground = isForeground,
        isChatVisible = isChatVisible,
        workKind = size,
        isSuccess = isSuccess,
        requiresUserAction = requiresAction,
        explicitlyRequestedCall = explicitAsk,
        mode = mode,
        allowUrgentCalls = allowUrgent,
        hourOfDay24 = hour,
        isDndActive = dnd,
        isAlreadyOnCall = onCall,
        alreadyRangForEvent = alreadyRang
    )

    @Test
    fun decisionMatrixMatchesSectionJRulings() {
        // Big work completed while away at 2pm -> CALL
        assertEquals(CallDecision.Outcome.CALL_USER, CallDecision.decide(baseInput()).outcome)

        // Inside chatbox -> SILENT
        assertEquals(CallDecision.Outcome.SILENT, CallDecision.decide(baseInput(isForeground = true, isChatVisible = true)).outcome)

        // Small work -> SILENT
        assertEquals(CallDecision.Outcome.SILENT, CallDecision.decide(baseInput(size = NotificationPolicy.WorkSize.SMALL)).outcome)

        // Explicit ask on small work -> CALL
        assertEquals(CallDecision.Outcome.CALL_USER, CallDecision.decide(baseInput(size = NotificationPolicy.WorkSize.SMALL, explicitAsk = true)).outcome)

        // Explicit-only mode suppresses unrequested big work -> NOTIFY
        assertEquals(CallDecision.Outcome.NOTIFY_INSTEAD, CallDecision.decide(baseInput(mode = CallDecision.CallMode.EXPLICIT_ONLY)).outcome)

        // Never mode -> NOTIFY
        assertEquals(CallDecision.Outcome.NOTIFY_INSTEAD, CallDecision.decide(baseInput(mode = CallDecision.CallMode.NEVER, explicitAsk = true)).outcome)

        // Quiet hours 23..07 -> NOTIFY unless explicit/urgent
        assertEquals(CallDecision.Outcome.NOTIFY_INSTEAD, CallDecision.decide(baseInput(hour = 1)).outcome)
        assertEquals(CallDecision.Outcome.CALL_USER, CallDecision.decide(baseInput(hour = 1, explicitAsk = true)).outcome)

        // DND & already-on-call -> NOTIFY
        assertEquals(CallDecision.Outcome.NOTIFY_INSTEAD, CallDecision.decide(baseInput(dnd = true)).outcome)
        assertEquals(CallDecision.Outcome.NOTIFY_INSTEAD, CallDecision.decide(baseInput(onCall = true)).outcome)

        // Already rang -> SILENT (never rings twice)
        assertEquals(CallDecision.Outcome.SILENT, CallDecision.decide(baseInput(alreadyRang = true)).outcome)
    }

    @Test
    fun quietHoursAndOneLineSummaryAreHonestAndPrivacySafe() {
        assertTrue(CallDecision.isInQuietHours(23, 23, 7))
        assertTrue(CallDecision.isInQuietHours(2, 23, 7))
        assertFalse(CallDecision.isInQuietHours(10, 23, 7))

        assertEquals("Jarvis ko kuch batana hai", CallDecision.buildOneLineSummary("Doctor OTP 1234", isSensitive = true, unlocked = false))
        assertFalse(CallDecision.buildOneLineSummary("Website 100% ready hai", isSensitive = false, unlocked = false).contains("100%"))
    }

    @Test
    fun callRequestDetectorHandlesHinglishAndNegations() {
        assertTrue(CallRequestDetector.requestsCallWhenDone("kaam ho jaye to call karna"))
        assertTrue(CallRequestDetector.requestsCallWhenDone("website ban jaye to mujhe call kar dena"))
        assertTrue(CallRequestDetector.requestsCallWhenDone("build complete par call karke batana"))
        assertTrue(CallRequestDetector.requestsCallWhenDone("Please call me when done"))
        assertTrue(CallRequestDetector.requestsCallWhenDone("काम हो जाए तो कॉल करना"))

        assertFalse(CallRequestDetector.requestsCallWhenDone("kaam ho jaye to call mat karna"))
        assertFalse(CallRequestDetector.requestsCallWhenDone("don't call me when it's ready"))
        assertFalse(CallRequestDetector.requestsCallWhenDone("build a calculator app"))
    }
}
