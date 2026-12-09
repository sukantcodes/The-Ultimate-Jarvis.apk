package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Test

class CodingModeDetectorTest {

    @Test fun examPhrasesSelectExamMode() {
        assertEquals(LiveCodingMode.EXAM, CodingModeDetector.detect("give me exam mode, no hints"))
        assertEquals(LiveCodingMode.EXAM, CodingModeDetector.detect("quiz me on this"))
    }

    @Test fun freePracticePhrasesSelectFreeMode() {
        assertEquals(LiveCodingMode.FREE, CodingModeDetector.detect("let me experiment on my own"))
        assertEquals(LiveCodingMode.FREE, CodingModeDetector.detect("free practice please"))
    }

    @Test fun defaultIsGuided() {
        assertEquals(LiveCodingMode.GUIDED, CodingModeDetector.detect("teach me python functions"))
        assertEquals(LiveCodingMode.GUIDED, CodingModeDetector.detect("guide me step by step"))
    }
}
