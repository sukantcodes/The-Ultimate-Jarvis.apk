package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The student must always be able to refuse the interactive editor. These cover the phrasings the
 * original TEXT_ONLY pattern missed, plus the inverse: a request that merely mentions having no code
 * written yet must still open the board.
 */
class TextOnlyOptOutTest {

    @Test fun noCodeEditorPhrasingOptsOut() {
        assertFalse(CodingIntentDetector.isLiveCoding("Explain Python functions in words only, no code editor"))
    }

    @Test fun wordsOnlyPhrasingOptsOut() {
        assertFalse(CodingIntentDetector.isLiveCoding("Teach me Java loops, words only"))
        assertFalse(CodingIntentDetector.isLiveCoding("Explain recursion only in words"))
    }

    @Test fun optOutIsClassifiedAsGeneralEducationNotChat() {
        val r = CodingIntentDetector.detect("Explain Python functions, text only please")
        assertEquals(CodingIntentDetector.Intent.GENERAL_EDUCATION, r.intent)
        assertEquals("Python", r.language)
    }

    @Test fun mentioningNoCodeYetStillOpensTheBoard() {
        assertTrue(CodingIntentDetector.isLiveCoding("I have no code written yet, teach me Python functions"))
    }

    @Test fun originalOptOutsStillWork() {
        assertFalse(CodingIntentDetector.isLiveCoding("Explain Java loops without the code editor"))
        assertFalse(CodingIntentDetector.isLiveCoding("Just explain in words how recursion works"))
    }
}
