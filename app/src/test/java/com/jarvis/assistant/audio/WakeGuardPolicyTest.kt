package com.jarvis.assistant.audio

import com.jarvis.assistant.audio.WakeGuardPolicy.Heard
import com.jarvis.assistant.audio.WakeGuardPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeGuardPolicyTest {
    private fun heard(
        words: List<String> = listOf("hey", "jarvis"),
        jarvis: Double = 0.95,
        average: Double = 0.95,
        leadingUnknown: Int = 0,
        totalUnknown: Int = 0,
        strict: Boolean = true
    ) = Heard(words, jarvis, average, leadingUnknown, totalUnknown, strict)

    @Test
    fun acceptsCleanWakePhraseWhenNothingIsPlaying() {
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(heard(), mediaPlaying = false))
    }

    @Test
    fun rejectsLowConfidenceWhenNothingIsPlaying() {
        assertEquals(
            Verdict.REJECT_LOW_CONFIDENCE,
            WakeGuardPolicy.evaluate(heard(jarvis = 0.60), mediaPlaying = false)
        )
        assertEquals(
            Verdict.REJECT_LOW_CONFIDENCE,
            WakeGuardPolicy.evaluate(heard(average = 0.60), mediaPlaying = false)
        )
    }

    @Test
    fun singleWordNeedsHigherAverageConfidence() {
        val single = heard(words = listOf("jarvis"), jarvis = 0.72, average = 0.72)
        assertEquals(Verdict.REJECT_LOW_CONFIDENCE, WakeGuardPolicy.evaluate(single, mediaPlaying = false))
        val strongSingle = heard(words = listOf("jarvis"), jarvis = 0.80, average = 0.80)
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(strongSingle, mediaPlaying = false))
    }

    @Test
    fun rejectsSpeechThatLeadsIntoTheWakeWord() {
        val midSentence = heard(words = listOf("jarvis"), leadingUnknown = 2, totalUnknown = 2)
        assertEquals(Verdict.REJECT_LEADING_NOISE, WakeGuardPolicy.evaluate(midSentence, mediaPlaying = false))
    }

    @Test
    fun allowsTrailingUnknownWordsWhenNothingIsPlaying() {
        val trailing = heard(totalUnknown = 2)
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(trailing, mediaPlaying = false))
    }

    @Test
    fun whileMediaPlaysOnlyACleanVeryConfidentWakePhraseIsAccepted() {
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(heard(), mediaPlaying = true))
        assertEquals(
            Verdict.REJECT_MEDIA_PLAYING,
            WakeGuardPolicy.evaluate(heard(totalUnknown = 1), mediaPlaying = true)
        )
        assertEquals(
            Verdict.REJECT_MEDIA_PLAYING,
            WakeGuardPolicy.evaluate(heard(strict = false), mediaPlaying = true)
        )
        assertEquals(
            Verdict.REJECT_MEDIA_PLAYING,
            WakeGuardPolicy.evaluate(heard(jarvis = 0.85), mediaPlaying = true)
        )
        assertEquals(
            Verdict.REJECT_MEDIA_PLAYING,
            WakeGuardPolicy.evaluate(heard(average = 0.80), mediaPlaying = true)
        )
        assertEquals(
            Verdict.REJECT_MEDIA_PLAYING,
            WakeGuardPolicy.evaluate(
                heard(words = listOf("a", "b", "c", "jarvis")),
                mediaPlaying = true
            )
        )
    }

    @Test
    fun emptyWordsAreRejected() {
        assertEquals(
            Verdict.REJECT_LOW_CONFIDENCE,
            WakeGuardPolicy.evaluate(heard(words = emptyList()), mediaPlaying = false)
        )
    }

    @Test
    fun recognizerFinalTextNeedsAWakePrefix() {
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("open youtube", mediaPlaying = false))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("he said jarvis is ready", mediaPlaying = false))
        assertTrue(WakeGuardPolicy.acceptRecognizerFinalText("hey jarvis open youtube", mediaPlaying = false))
    }

    @Test
    fun recognizerFinalTextMustBeWakeOnlyWhileMediaPlays() {
        assertTrue(WakeGuardPolicy.acceptRecognizerFinalText("hey jarvis", mediaPlaying = true))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("hey jarvis open youtube", mediaPlaying = true))
    }
}
