package com.jarvis.assistant.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationEndpointerTest {

    private fun run(e: DictationEndpointer, rms: Double, ms: Int): DictationEndpointer.Verdict {
        var last = DictationEndpointer.Verdict.LISTENING
        repeat(ms / 100) {
            if (last == DictationEndpointer.Verdict.LISTENING) last = e.feed(rms, 100)
        }
        return last
    }

    @Test
    fun speechThenSilenceFinishes() {
        val e = DictationEndpointer()
        assertEquals(DictationEndpointer.Verdict.LISTENING, run(e, 60.0, 500))
        assertEquals(DictationEndpointer.Verdict.LISTENING, run(e, 1200.0, 1000))
        assertTrue(e.heardSpeech)
        assertEquals(DictationEndpointer.Verdict.FINISHED, run(e, 60.0, 2000))
    }

    @Test
    fun quietRoomReportsNothingHeard() {
        val e = DictationEndpointer()
        assertEquals(DictationEndpointer.Verdict.NOTHING_HEARD, run(e, 60.0, 10_000))
        assertFalse(e.heardSpeech)
    }

    @Test
    fun softMicrophoneStillCountsAsSpeech() {
        val e = DictationEndpointer()
        run(e, 30.0, 500)
        run(e, 300.0, 600)
        assertTrue(e.heardSpeech)
    }

    @Test
    fun verySoftSpeechOverQuietFloorCountsAsSpeech() {
        val e = DictationEndpointer()
        run(e, 25.0, 500)
        run(e, 140.0, 300)
        assertTrue(e.heardSpeech)
    }

    @Test
    fun steadyModerateNoiseDoesNotTriggerSpeech() {
        val e = DictationEndpointer()
        assertEquals(DictationEndpointer.Verdict.NOTHING_HEARD, run(e, 100.0, 10_000))
        assertFalse(e.heardSpeech)
    }
}
