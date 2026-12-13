package com.jarvis.assistant.study

import com.jarvis.assistant.study.voice.StudyVoiceCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenAlignTest {
    @Test fun sentencesAreSplitAndShortOnesJoined() {
        val u = SpeechUnits.split("Water boils at 100 degrees Celsius at sea level. Yes. Pressure changes that, so on a mountain it boils sooner.")
        assertEquals(2, u.size)
        assertTrue(u[0].startsWith("Water boils"))
        assertTrue(u[1].startsWith("Yes."))
        assertEquals(emptyList<String>(), SpeechUnits.split("   "))
        assertEquals(1, SpeechUnits.split("Short.").size)
    }

    @Test fun eachSentenceLandsOnTheParagraphItIsAbout() {
        val paragraphs = listOf(
            "Force equals mass times acceleration",
            "Mass is measured in kilograms",
            "Acceleration is measured in metres per second squared",
            "So a heavier body needs a bigger force"
        )
        val units = listOf(
            "Newton's second law says force equals mass times acceleration.",
            "Mass is the amount of matter, measured in kilograms.",
            "Acceleration is how fast velocity changes, in metres per second squared.",
            "That is why a heavier body needs a bigger force."
        )
        assertEquals(listOf(0, 1, 2, 3), SpokenAlign.assign(paragraphs, units).toList())
    }

    @Test fun assignmentNeverGoesBackwards() {
        val paragraphs = listOf("alpha beta gamma", "delta epsilon zeta", "eta theta iota")
        val units = listOf("talking about eta theta iota first", "then alpha beta gamma", "and delta epsilon zeta")
        val a = SpokenAlign.assign(paragraphs, units)
        for (i in 1 until a.size) assertTrue(a[i] >= a[i - 1])
    }

    @Test fun severalSentencesCanShareOneParagraph() {
        val paragraphs = listOf("photosynthesis turns light into sugar", "respiration releases energy from sugar")
        val units = listOf("Photosynthesis uses light.", "It turns light into sugar inside leaves.", "Respiration releases energy from that sugar.")
        assertEquals(listOf(0, 0, 1), SpokenAlign.assign(paragraphs, units).toList())
    }

    @Test fun otherLanguageFallsBackToProportionalAndStaysInRange() {
        val a = SpokenAlign.assign(listOf("first idea here", "second idea here", "third idea here"), listOf("पहला विचार।", "दूसरा विचार।", "तीसरा विचार।"))
        assertEquals(listOf(0, 1, 2), a.toList())
    }

    @Test fun degenerateInput() {
        assertEquals(0, SpokenAlign.assign(emptyList(), listOf("x")).size)
        assertEquals(0, SpokenAlign.assign(listOf("x"), emptyList()).size)
        assertEquals(listOf(0, 0), SpokenAlign.assign(listOf("only one"), listOf("a b c", "d e f")).toList())
    }

    @Test fun everyUnitIsItsOwnSegmentWithItsUnitNumber() {
        val plan = StudyVoiceCodec.buildUnitPlan(listOf(
            StudyVoiceCodec.SpeechUnit(2, 0, "Intro line here for the block"),
            StudyVoiceCodec.SpeechUnit(2, 1, "Second sentence of the block"),
            StudyVoiceCodec.SpeechUnit(3, 4, "Code line number five explained")
        ))
        assertEquals(3, plan.segments.size)
        assertEquals(listOf(0, 1, 4), plan.segments.map { it.unit })
        assertEquals(listOf(2, 2, 3), plan.segments.map { it.blockIndex })
        assertEquals(0f, plan.segments.first().startFrac, 0f)
        assertEquals(1f, plan.segments.last().endFrac, 0f)
        for (i in 1 until plan.segments.size) assertEquals(plan.segments[i - 1].endFrac, plan.segments[i].startFrac, 0.0001f)
    }

    @Test fun progressMapsToTheExactSegmentUnit() {
        val plan = StudyVoiceCodec.buildUnitPlan(listOf(
            StudyVoiceCodec.SpeechUnit(0, 0, "aaaaaaaaaaaaaaaaaaaa"),
            StudyVoiceCodec.SpeechUnit(0, 1, "bbbbbbbbbbbbbbbbbbbb"),
            StudyVoiceCodec.SpeechUnit(1, 7, "cccccccccccccccccccc")
        ))
        val segs = plan.segments
        for (seg in segs) {
            val mid = (seg.startFrac + seg.endFrac) / 2f
            val st = StudyVoiceCodec.unitStateForProgress(segs, mid)!!
            assertEquals(seg.blockIndex, st.blockIndex)
            assertEquals(seg.unit, st.unit)
            assertEquals(0.5f, st.unitFrac, 0.01f)
        }
        val inBlock0 = StudyVoiceCodec.unitStateForProgress(segs, (segs[0].startFrac + segs[1].endFrac) / 2f)!!
        assertEquals(0.5f, inBlock0.blockFrac, 0.01f)
        assertNull(StudyVoiceCodec.unitStateForProgress(emptyList(), 0.5f))
    }

    @Test fun legacyPlanStillOneSegmentPerBlock() {
        val plan = StudyVoiceCodec.buildContinuousPlan(listOf(0 to "First block text.", 1 to "Second block text."))
        assertEquals(2, plan.segments.size)
        assertEquals(listOf(0, 0), plan.segments.map { it.unit })
    }
}
