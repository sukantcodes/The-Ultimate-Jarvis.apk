package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeLessonPlannerTest {

    @Test fun pythonFunctionsLessonMatchesReferenceShape() {
        val lesson = CodeLessonPlanner.plan("Python", "functions")
        assertTrue(lesson.isValid)
        assertTrue("writes the greet function", lesson.fullCode.contains("def greet(name):"))
        assertTrue("has at least three segments", lesson.segments.size >= 3)
        assertTrue("predicts the output", lesson.expectedOutput.contains("Hello"))
        assertTrue("lists common mistakes", lesson.commonMistakes.isNotEmpty())
    }

    @Test fun everySegmentCarriesAnExplanation() {
        val lesson = CodeLessonPlanner.plan("Python", "for loops")
        assertTrue(lesson.segments.all { it.explanation.isNotBlank() })
    }

    @Test fun fromSegmentsBackfillsMissingExplanation() {
        val lesson = CodeLessonPlanner.fromSegments(
            language = "Java",
            concept = "arrays",
            intro = "",
            segments = listOf(CodeSegment("int[] a = new int[3];\n", "", caption = "Declare an array"))
        )
        assertEquals(1, lesson.segments.size)
        assertTrue(lesson.segments[0].explanation.isNotBlank())
        assertTrue(lesson.isValid)
    }

    @Test fun fromSegmentsDropsEmptyCode() {
        val lesson = CodeLessonPlanner.fromSegments(
            language = "Python", concept = "x", intro = "i",
            segments = listOf(CodeSegment("", "ignored"), CodeSegment("print(1)\n", "prints one"))
        )
        assertEquals(1, lesson.segments.size)
    }
}
