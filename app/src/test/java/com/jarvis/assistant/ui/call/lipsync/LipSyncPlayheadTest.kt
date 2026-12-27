package com.jarvis.assistant.ui.call.lipsync

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LipSyncPlayheadTest {

    @Test
    fun playheadCursorLocksMouthShapesDeterministically() {
        var lastOpen = 0f
        var lastWidth = 0f
        var lastRound = 0f
        var lastTeeth = 0f
        var lastTongue = 0f
        val engine = LipSyncEngine { open, width, round, teeth, tongue ->
            lastOpen = open
            lastWidth = width
            lastRound = round
            lastTeeth = teeth
            lastTongue = tongue
        }

        engine.speakStreamingDelta("hello moon please stop now", 0L)
        val voicedFrame = AcousticMouthFrame(
            amplitude = 0.7f,
            open = 0.65f,
            width = 0.5f,
            round = 0.1f,
            teeth = 0f,
            tongue = 0f,
            viseme = Viseme.AA,
            voiced = true
        )

        // Advance with playhead at start ("hello")
        repeat(6) { idx ->
            engine.tick(
                nowMs = (idx + 1) * 20L,
                isSpeaking = true,
                mouthFrame = voicedFrame,
                playheadMs = 20L
            )
        }
        val stateAtStart = Triple(lastOpen, lastWidth, lastRound)
        assertTrue("Mouth should open while voiced at playhead start", lastOpen > 0.2f)

        // Jump playhead forward into "moon" (rounded lips!)
        repeat(8) { idx ->
            engine.tick(
                nowMs = 200L + (idx + 1) * 20L,
                isSpeaking = true,
                mouthFrame = voicedFrame,
                playheadMs = 600L
            )
        }
        val stateAtMoon = Triple(lastOpen, lastWidth, lastRound)
        assertNotEquals("Seeking playhead must update lip-sync mouth shape", stateAtStart, stateAtMoon)
        assertTrue("Mouth shape values stay bounded", lastTeeth in 0f..1f && lastTongue in 0f..1f)
    }
}
