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

    @Test
    fun `ringAmplitude boosts normal speech RMS smoothly and clamps`() {
        assertEquals(0f, LiveCallController.ringAmplitude(0f), 0.001f)
        assertEquals(0f, LiveCallController.ringAmplitude(-0.2f), 0.001f)
        assertTrue(LiveCallController.ringAmplitude(0.15f) > 0.4f)
        assertEquals(1f, LiveCallController.ringAmplitude(1.5f), 0.001f)
    }

    @Test
    fun `activeTranscript singleton preserves captions across minimize and reopen`() {
        LiveCallController.activeTranscript.clear()
        LiveCallController.activeTranscript.record(CallTranscriptStore.Speaker.USER, "Hello Jarvis")
        assertEquals(1, LiveCallController.activeTranscript.snapshot().size)
        LiveCallController.activeTranscript.clear()
        assertTrue(LiveCallController.activeTranscript.isEmpty())
    }

    @Test
    fun `computePortraitPetSize preserves 448x768 aspect across phone sizes without overflow`() {
        val ratio = 448f / 768f

        // 320dp small phone hero (320 x 350)
        val small = LiveCallController.computePortraitPetSize(320, 350, 20, 52, 212, 12)
        assertTrue(small.widthPx + 40 <= 320)
        assertTrue(small.heightPx + 40 + 52 <= 350)
        assertEquals(ratio, small.widthPx.toFloat() / small.heightPx.toFloat(), 0.02f)

        // 360x800 normal phone hero (360 x 490)
        val normal = LiveCallController.computePortraitPetSize(360, 490, 20, 52, 212, 12)
        assertEquals(212, normal.widthPx)
        assertEquals(363, normal.heightPx)
        assertTrue(normal.heightPx + 40 + 52 <= 490)

        // Landscape phone hero (800 x 190)
        val land = LiveCallController.computePortraitPetSize(800, 190, 12, 44, 212, 12)
        assertTrue(land.heightPx + 24 + 44 <= 190)
        assertEquals(ratio, land.widthPx.toFloat() / land.heightPx.toFloat(), 0.02f)
    }

    @Test
    fun `computeVideoScale prevents stretching for portrait and square clips`() {
        // Exact portrait match -> no scaling
        val exact = LiveCallController.computeVideoScale(448, 768, 448, 768, fitCenter = true)
        assertEquals(1f, exact.scaleX, 0.001f)
        assertEquals(1f, exact.scaleY, 0.001f)

        // 480x480 square inside 448x768 portrait card (FIT_CENTER) -> shrinks Y to keep 1:1
        val sqFit = LiveCallController.computeVideoScale(448, 768, 480, 480, fitCenter = true)
        assertEquals(1f, sqFit.scaleX, 0.001f)
        assertEquals(448f / 768f, sqFit.scaleY, 0.005f)

        // 448x768 portrait inside 480x480 square (center-crop) -> stretches Y to fill without squish
        val portCrop = LiveCallController.computeVideoScale(480, 480, 448, 768, fitCenter = false)
        assertEquals(1f, portCrop.scaleX, 0.001f)
        assertEquals(768f / 448f, portCrop.scaleY, 0.005f)

        // Invalid dimensions -> safe identity
        val bad = LiveCallController.computeVideoScale(0, 768, 448, 768, fitCenter = true)
        assertEquals(1f, bad.scaleX, 0.001f)
        assertEquals(1f, bad.scaleY, 0.001f)
    }
}
