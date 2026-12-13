package com.jarvis.assistant.study

import com.jarvis.assistant.study.voice.StudyVoiceCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnitPlanTest {
    private fun plan() = StudyVoiceCodec.buildUnitPlan(listOf(
        StudyVoiceCodec.SpeechUnit(0, 0, "aaaaaaaaaaaaaaaaaaaa"),
        StudyVoiceCodec.SpeechUnit(0, 1, "bbbbbbbbbbbbbbbbbbbb"),
        StudyVoiceCodec.SpeechUnit(1, 7, "cccccccccccccccccccc")
    ))

    @Test fun everyUnitIsItsOwnSegmentWithItsUnitNumber() {
        val p = plan()
        assertEquals(listOf(0, 1, 7), p.segments.map { it.unit })
        assertEquals(listOf(0, 0, 1), p.segments.map { it.blockIndex })
        assertEquals(0f, p.segments.first().startFrac, 0f)
        assertEquals(1f, p.segments.last().endFrac, 0f)
        for (i in 1 until p.segments.size) assertEquals(p.segments[i - 1].endFrac, p.segments[i].startFrac, 0.0001f)
    }

    @Test fun progressMapsToTheExactSegmentUnit() {
        val segs = plan().segments
        for (seg in segs) {
            val st = StudyVoiceCodec.unitStateForProgress(segs, (seg.startFrac + seg.endFrac) / 2f)!!
            assertEquals(seg.blockIndex, st.blockIndex)
            assertEquals(seg.unit, st.unit)
            assertEquals(0.5f, st.unitFrac, 0.01f)
        }
        val inBlock0 = StudyVoiceCodec.unitStateForProgress(segs, (segs[0].startFrac + segs[1].endFrac) / 2f)!!
        assertEquals(0.5f, inBlock0.blockFrac, 0.01f)
        assertNull(StudyVoiceCodec.unitStateForProgress(emptyList(), 0.5f))
    }

    @Test fun legacyPlanIsStillOneSegmentPerBlock() {
        val p = StudyVoiceCodec.buildContinuousPlan(listOf(0 to "First block text.", 1 to "Second block text."))
        assertEquals(listOf(0, 0), p.segments.map { it.unit })
        assertEquals(listOf(0, 1), p.segments.map { it.blockIndex })
    }
}
