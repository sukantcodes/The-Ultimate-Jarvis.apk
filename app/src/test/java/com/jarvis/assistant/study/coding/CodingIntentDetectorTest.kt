package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodingIntentDetectorTest {
    @Test fun pythonFunctionsTriggerLiveCoding() {
        val r = CodingIntentDetector.detect("Explain Python functions")
        assertEquals(CodingIntentDetector.Intent.LIVE_CODING, r.intent)
        assertEquals("Python", r.language)
    }
    @Test fun javaLoopsAndCppProblemsTrigger() {
        assertTrue(CodingIntentDetector.isLiveCoding("Teach Java loops"))
        assertTrue(CodingIntentDetector.isLiveCoding("Solve a C++ programming problem"))
        assertEquals("C++", CodingIntentDetector.detect("Solve a C++ programming problem").language)
    }
    @Test fun javascriptIsNotJava() {
        assertEquals("JavaScript", CodingIntentDetector.detect("Explain JavaScript closures with code").language)
    }
    @Test fun debugAndRecursionTrigger() {
        assertTrue(CodingIntentDetector.isLiveCoding("Debug my Kotlin code"))
        assertTrue(CodingIntentDetector.isLiveCoding("Explain recursion with an example program"))
    }
    @Test fun generalEducationDoesNotTrigger() {
        assertFalse(CodingIntentDetector.isLiveCoding("Explain photosynthesis"))
        assertFalse(CodingIntentDetector.isLiveCoding("Who was Newton and what did he discover?"))
    }
    @Test fun chatDoesNotTrigger() {
        assertEquals(CodingIntentDetector.Intent.CHAT, CodingIntentDetector.detect("how are you today").intent)
    }
    @Test fun explicitTextOnlyOptOutWins() {
        assertFalse(CodingIntentDetector.isLiveCoding("Explain Python functions, text only please"))
        assertFalse(CodingIntentDetector.isLiveCoding("Explain Java loops without the code editor"))
    }
}
