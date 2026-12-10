package com.jarvis.assistant.study.coding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyBoardLenientDetectionTest {
    private fun live(q: String) = CodingIntentDetector.detect(q, lenient = true).intent == CodingIntentDetector.Intent.LIVE_CODING

    @Test fun typicalStudyBoardProblemsOpenTheEditor() {
        assertTrue(live("Write a program to reverse a string"))
        assertTrue(live("Find the factorial of a number in Python"))
        assertTrue(live("Python factorial"))
        assertTrue(live("print fibonacci series in Java"))
        assertTrue(live("explain bubble sort with code"))
    }
    @Test fun strictChatboxModeIsUnchanged() {
        assertFalse(CodingIntentDetector.detect("Python factorial").intent == CodingIntentDetector.Intent.LIVE_CODING)
    }
    @Test fun nonCodingStudyQuestionsStayNormal() {
        assertFalse(live("Explain photosynthesis"))
        assertFalse(live("Solve the quadratic equation x^2 - 5x + 6 = 0"))
        assertFalse(live("What caused the French Revolution?"))
    }
    @Test fun textOnlyOptOutStillWinsInStudyBoard() {
        assertFalse(live("Explain Python functions, text only please"))
    }
}
