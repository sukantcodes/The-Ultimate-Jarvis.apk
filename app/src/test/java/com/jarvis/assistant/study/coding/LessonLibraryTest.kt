package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies every built-in lesson is valid (code always carries its own explanation) and that the
 *  matching challenge lines up with the concept taught. */
class LessonLibraryTest {

    @Test
    fun pythonRecursionLessonIsValidAndTeachesBaseCase() {
        val lesson = CodeLessonPlanner.plan("Python", "recursion")
        assertTrue(lesson.isValid)
        assertEquals("120", lesson.expectedOutput)
        // Base case must be taught before the recursive call appears.
        val code = lesson.fullCode
        assertTrue(code.indexOf("return 1") < code.indexOf("factorial(n - 1)"))
        assertTrue(lesson.commonMistakes.any { it.contains("base case", ignoreCase = true) })
    }

    @Test
    fun javaMethodsLessonIsValidAndWrapsInClass() {
        val lesson = CodeLessonPlanner.plan("Java", "functions")
        assertTrue(lesson.isValid)
        assertTrue(lesson.fullCode.contains("public class Main"))
        assertTrue(lesson.fullCode.contains("static int add(int a, int b)"))
        assertEquals("5", lesson.expectedOutput)
    }

    @Test
    fun javascriptFunctionsLessonIsValid() {
        val lesson = CodeLessonPlanner.plan("JavaScript", "functions")
        assertTrue(lesson.isValid)
        assertTrue(lesson.fullCode.contains("function add(a, b)"))
        assertTrue(lesson.fullCode.contains("console.log"))
    }

    @Test
    fun everyBuiltInChallengeHasThreeHintsAndTests() {
        val combos = listOf(
            "Python" to "functions",
            "Python" to "loops",
            "Python" to "recursion",
            "Java" to "functions",
            "JavaScript" to "functions"
        )
        for ((lang, concept) in combos) {
            val c = CodingChallengeGenerator.generate(lang, concept)
            assertEquals("challenge language for $lang/$concept", lang, c.language)
            assertEquals("three hints for $lang/$concept", 3, c.hints.size)
            assertTrue("tests present for $lang/$concept", c.tests.isNotEmpty())
            assertTrue("has a normal test for $lang/$concept", c.tests.any { it.kind == CodingTestCase.Kind.NORMAL })
        }
    }

    @Test
    fun factorialChallengeCoversZeroEdgeCase() {
        val c = CodingChallengeGenerator.generate("Python", "recursion")
        assertEquals("factorial", c.functionName)
        assertTrue(c.tests.any { it.args == listOf("0") && it.expected == "1" })
    }
}
