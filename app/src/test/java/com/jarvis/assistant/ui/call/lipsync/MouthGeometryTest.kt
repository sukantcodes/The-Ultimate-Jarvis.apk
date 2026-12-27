package com.jarvis.assistant.ui.call.lipsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MouthGeometryTest {
    @Test
    fun `mouth never exceeds the measured reference size`() {
        for (v in Viseme.entries) {
            val s = MouthGeometry.shape(v.open, v.width, v.round, v.teeth)
            assertTrue(2f * s.halfWidth <= 0.45f)
            assertTrue(s.height <= MouthGeometry.MAX_HEIGHT)
        }
    }

    @Test
    fun `lips close for rest and bilabials`() {
        for (v in listOf(Viseme.SILENCE, Viseme.MBP)) {
            assertEquals(0f, MouthGeometry.shape(v.open, v.width, v.round, v.teeth).height, 0.001f)
        }
    }

    @Test
    fun `silence before speech does not skip the first phrase`() {
        val aligner = SpeechTextAligner()
        aligner.setText("mo, aa")
        repeat(20) { assertNull(aligner.advance(20L, false)) }
        assertEquals(Viseme.MBP, aligner.advance(20L, true))
    }

    @Test
    fun `hindi nasal mark does not shut the lips`() {
        assertTrue(Viseme.MBP !in PhonemeMapper.wordToVisemes("हूं"))
    }
}
