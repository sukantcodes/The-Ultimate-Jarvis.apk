package com.jarvis.assistant.ui.call

import com.jarvis.assistant.ui.call.lipsync.SpeechTextAligner
import com.jarvis.assistant.ui.call.lipsync.Viseme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechTextAlignerTest {
    private fun SpeechTextAligner.play(ms: Long): List<Viseme?> = (1..ms / 20).map { advance(20L, true) }

    @Test
    fun `shapes follow the words in order and only while speech is heard`() {
        val aligner = SpeechTextAligner()
        aligner.setText("mo")
        assertEquals(Viseme.MBP, aligner.advance(20L, true))
        repeat(50) { assertNull(aligner.advance(20L, false)) }
        assertEquals(Viseme.OO, aligner.play(80L).last())
        assertNull(aligner.play(400L).last())
    }

    @Test
    fun `a pause snaps to the punctuation so drift does not build up`() {
        val aligner = SpeechTextAligner()
        aligner.setText("aaaa, mo")
        aligner.play(40L)
        repeat(15) { aligner.advance(20L, false) }
        assertEquals(Viseme.MBP, aligner.advance(20L, true))
    }

    @Test
    fun `hindi consonants get their vowel and growing text keeps the position`() {
        val aligner = SpeechTextAligner()
        aligner.setText("\u0915\u092E")
        assertEquals(Viseme.KG, aligner.advance(20L, true))
        aligner.setText("\u0915\u092E \u0915")
        assertEquals(Viseme.AA, aligner.play(60L).last())
    }
}
