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
        name: Double = 0.95,
        average: Double = 0.95,
        minWord: Double = 0.90,
        seconds: Double = 1.0,
        leadingUnknown: Int = 0,
        totalUnknown: Int = 0,
        strict: Boolean = true,
        kyraa: Boolean = false
    ) = Heard(words, name, average, minWord, seconds, leadingUnknown, totalUnknown, strict, kyraa)

    private fun kyraaHeard(
        name: Double = 0.95,
        average: Double = 0.95,
        minWord: Double = 0.90,
        seconds: Double = 1.3,
        totalUnknown: Int = 0
    ) = heard(
        words = listOf("hey", "kai", "ra"),
        name = name,
        average = average,
        minWord = minWord,
        seconds = seconds,
        totalUnknown = totalUnknown,
        kyraa = true
    )

    @Test
    fun acceptsCleanJarvisCallWhenNothingIsPlaying() {
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(heard(), mediaPlaying = false))
    }

    @Test
    fun acceptsCleanKyraaCall() {
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(kyraaHeard(), mediaPlaying = false))
    }

    @Test
    fun rejectsLowConfidenceJarvis() {
        assertEquals(Verdict.REJECT_LOW_CONFIDENCE, WakeGuardPolicy.evaluate(heard(name = 0.70), false))
        assertEquals(Verdict.REJECT_LOW_CONFIDENCE, WakeGuardPolicy.evaluate(heard(average = 0.70), false))
        assertEquals(Verdict.REJECT_LOW_CONFIDENCE, WakeGuardPolicy.evaluate(heard(minWord = 0.50), false))
    }

    @Test
    fun oneDoubtfulWordIsEnoughToReject() {
        assertEquals(Verdict.REJECT_LOW_CONFIDENCE, WakeGuardPolicy.evaluate(heard(minWord = 0.55), false))
    }

    @Test
    fun kyraaIsHeldToAStricterBarThanJarvis() {
        // 0.82 is good enough for Jarvis but not for Kyraa.
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(heard(name = 0.82, average = 0.82, minWord = 0.65), false))
        assertEquals(
            Verdict.REJECT_LOW_CONFIDENCE,
            WakeGuardPolicy.evaluate(kyraaHeard(name = 0.82, average = 0.82, minWord = 0.65), false)
        )
    }

    @Test
    fun kyraaAllowsAtMostOneTrailingUnknownWord() {
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(kyraaHeard(totalUnknown = 1), false))
        assertEquals(Verdict.REJECT_TOO_MUCH_NOISE, WakeGuardPolicy.evaluate(kyraaHeard(totalUnknown = 2), false))
    }

    @Test
    fun jarvisAllowsAtMostTwoTrailingUnknownWords() {
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(heard(totalUnknown = 2), false))
        assertEquals(Verdict.REJECT_TOO_MUCH_NOISE, WakeGuardPolicy.evaluate(heard(totalUnknown = 3), false))
    }

    @Test
    fun rejectsSpeechThatLeadsIntoTheWakeWord() {
        val midSentence = heard(leadingUnknown = 2, totalUnknown = 2)
        assertEquals(Verdict.REJECT_LEADING_NOISE, WakeGuardPolicy.evaluate(midSentence, false))
    }

    @Test
    fun rejectsAnythingThatIsNotExactlyAWakePhrase() {
        assertEquals(Verdict.REJECT_NOT_A_WAKE_PHRASE, WakeGuardPolicy.evaluate(heard(strict = false), false))
    }

    @Test
    fun rejectsCallsThatAreTooLongOrTooShort() {
        assertEquals(Verdict.REJECT_BAD_TIMING, WakeGuardPolicy.evaluate(heard(seconds = 3.5), false))
        assertEquals(Verdict.REJECT_BAD_TIMING, WakeGuardPolicy.evaluate(heard(seconds = 0.1), false))
        assertEquals(Verdict.REJECT_BAD_TIMING, WakeGuardPolicy.evaluate(kyraaHeard(seconds = 3.4), false))
    }

    @Test
    fun whileMediaPlaysOnlyACleanVeryConfidentWakePhraseIsAccepted() {
        assertEquals(Verdict.ACCEPT, WakeGuardPolicy.evaluate(heard(), mediaPlaying = true))
        assertEquals(Verdict.REJECT_MEDIA_PLAYING, WakeGuardPolicy.evaluate(heard(totalUnknown = 1), true))
        assertEquals(Verdict.REJECT_MEDIA_PLAYING, WakeGuardPolicy.evaluate(heard(name = 0.85), true))
        assertEquals(Verdict.REJECT_MEDIA_PLAYING, WakeGuardPolicy.evaluate(heard(average = 0.80), true))
        assertEquals(Verdict.REJECT_MEDIA_PLAYING, WakeGuardPolicy.evaluate(heard(minWord = 0.70), true))
        assertEquals(
            Verdict.REJECT_MEDIA_PLAYING,
            WakeGuardPolicy.evaluate(heard(words = listOf("a", "b", "c", "jarvis")), true)
        )
    }

    @Test
    fun emptyWordsAreRejected() {
        assertEquals(Verdict.REJECT_LOW_CONFIDENCE, WakeGuardPolicy.evaluate(heard(words = emptyList()), false))
    }

    @Test
    fun recognizerFinalTextNeedsHeyHelloOrSunoPlusName() {
        assertTrue(WakeGuardPolicy.acceptRecognizerFinalText("hey jarvis open youtube", false))
        assertTrue(WakeGuardPolicy.acceptRecognizerFinalText("Hello Jarvis", false))
        assertTrue(WakeGuardPolicy.acceptRecognizerFinalText("suno jarvis", false))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("hey kai-raa", false))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("jarvis open youtube", false))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("okay jarvis", false))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("hi jarvis", false))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("he said hey jarvis is ready", false))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("open youtube", false))
    }

    @Test
    fun recognizerFinalTextMustBeWakeOnlyWhileMediaPlays() {
        assertTrue(WakeGuardPolicy.acceptRecognizerFinalText("hey jarvis", true))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("hey jarvis open youtube", true))
    }
}
