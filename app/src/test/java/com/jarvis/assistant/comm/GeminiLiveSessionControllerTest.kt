package com.jarvis.assistant.comm

import com.jarvis.assistant.comm.voice.GeminiLiveSessionController
import com.jarvis.assistant.comm.voice.GeminiLiveSessionController.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveSessionControllerTest {

    @Test
    fun backoffIsBoundedAndGrowsExponentially() {
        assertEquals(1_000L, GeminiLiveSessionController.computeBackoffMs(1, 1_000L, 30_000L, 0L))
        assertEquals(2_000L, GeminiLiveSessionController.computeBackoffMs(2, 1_000L, 30_000L, 0L))
        assertEquals(4_000L, GeminiLiveSessionController.computeBackoffMs(3, 1_000L, 30_000L, 0L))
        assertEquals(30_000L, GeminiLiveSessionController.computeBackoffMs(10, 1_000L, 30_000L, 0L))
    }

    @Test
    fun humanTakeoverBlocksAutomaticReconnect() {
        val controller = GeminiLiveSessionController(maxReconnectAttempts = 3)
        controller.beginTokenFetch()
        controller.onConnecting(usingEphemeralToken = true)
        controller.onSessionActive("models/gemini-3.8-live")
        controller.requestHumanTakeover("caller_requested_human")
        assertTrue(controller.isHumanTakeover())
        assertTrue(controller.state.value is SessionState.HumanTakeover)
        assertNull(controller.scheduleReconnectOrFail("socket_drop"))
    }

    @Test
    fun reconnectStopsAfterRetryBudgetExhausted() {
        val controller = GeminiLiveSessionController(maxReconnectAttempts = 2)
        controller.onSessionActive("models/gemini-3.1-flash-live-preview")
        assertTrue(controller.scheduleReconnectOrFail("drop_1") != null)
        assertTrue(controller.scheduleReconnectOrFail("drop_2") != null)
        assertNull(controller.scheduleReconnectOrFail("drop_3"))
        assertTrue(controller.state.value is SessionState.Failed)
    }

    @Test
    fun sessionSummaryTracksTurnsInterruptionsAndTools() {
        val controller = GeminiLiveSessionController()
        controller.onSessionActive("models/gemini-3.8-live")
        controller.onUserSpeechDetected(true)
        controller.onInterrupted()
        controller.onToolCall("whatsapp_status")
        controller.onTurnCompleted()
        val ended = controller.endSession()
        assertTrue(ended.summary.contains("Turns: 1"))
        assertTrue(ended.summary.contains("Interruptions: 1"))
        assertTrue(ended.summary.contains("whatsapp_status"))
    }
}
