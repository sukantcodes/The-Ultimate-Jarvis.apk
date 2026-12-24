package com.jarvis.assistant.ui.call

import com.jarvis.assistant.audio.HeadsetAudioRouter
import com.jarvis.assistant.data.model.ConversationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCallLogicTest {

    @Test
    fun `formatDuration handles mm_ss and hh_mm_ss cleanly`() {
        assertEquals("00:00", LiveCallController.formatDuration(0L))
        assertEquals("00:00", LiveCallController.formatDuration(-5000L))
        assertEquals("02:14", LiveCallController.formatDuration(134_000L))
        assertEquals("1:02:14", LiveCallController.formatDuration(3734_000L))
    }

    @Test
    fun `phaseLabel returns honest Hinglish states`() {
        assertEquals(
            "Connect ho raha hai…",
            LiveCallController.phaseLabel(false, "READY", ConversationState.IDLE, false, isConnecting = true)
        )
        assertEquals(
            "Mic mute hai",
            LiveCallController.phaseLabel(true, "LIVE", ConversationState.LISTENING, true, false)
        )
        assertEquals(
            "Sun raha hoon…",
            LiveCallController.phaseLabel(true, "LIVE", ConversationState.LISTENING, false, false)
        )
        assertEquals(
            "Soch raha hoon…",
            LiveCallController.phaseLabel(true, "LIVE", ConversationState.THINKING, false, false)
        )
        assertTrue(
            LiveCallController.phaseLabel(true, "LIVE", ConversationState.SPEAKING, false, false).contains("Bol raha")
        )
    }

    @Test
    fun `routeLabel respects AUTO and explicit overrides`() {
        assertEquals("Speaker", LiveCallController.routeLabel(HeadsetAudioRouter.AudioRoute.AUTO, false))
        assertEquals("Headset", LiveCallController.routeLabel(HeadsetAudioRouter.AudioRoute.AUTO, true))
        assertEquals("Earpiece", LiveCallController.routeLabel(HeadsetAudioRouter.AudioRoute.EARPIECE, false))
        assertEquals("Speaker", LiveCallController.routeLabel(HeadsetAudioRouter.AudioRoute.SPEAKER, true))
    }

    @Test
    fun `CallTranscriptStore deduplicates streaming lines redacts secrets and flags grief`() {
        val store = CallTranscriptStore(maxEntries = 3)
        store.record(CallTranscriptStore.Speaker.USER, "mera")
        store.record(CallTranscriptStore.Speaker.USER, "mera key gsk_1234567890abcdefghijklmnop hai")
        assertEquals(1, store.snapshot().size)
        assertFalse(store.snapshot()[0].text.contains("gsk_1234567890abcdefghijklmnop"))

        store.record(CallTranscriptStore.Speaker.ASSISTANT, "Theek hai")
        store.record(CallTranscriptStore.Speaker.USER, "mera death ho gaya")
        assertTrue(store.hasGriefContent())

        store.record(CallTranscriptStore.Speaker.ASSISTANT, "I am sorry")
        assertEquals(3, store.snapshot().size)
        val formatted = store.formatPlain("01:05", "Jolly")
        assertTrue(formatted.contains("Live Call with Jolly · 01:05"))
        assertTrue(formatted.contains("Jolly: I am sorry"))
    }
}
