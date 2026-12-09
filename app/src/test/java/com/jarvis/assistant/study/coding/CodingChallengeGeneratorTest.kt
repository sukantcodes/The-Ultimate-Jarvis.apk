package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodingChallengeGeneratorTest {

    @Test fun pythonFunctionsProducesSumChallenge() {
        val c = CodingChallengeGenerator.generate("Python", "functions")
        assertEquals("add", c.functionName)
        assertTrue("reference adds the two numbers", c.referenceSolution.contains("a + b"))
        assertTrue("has at least three tests", c.tests.size >= 3)
        assertTrue("covers a boundary case", c.tests.any { it.kind == CodingTestCase.Kind.BOUNDARY })
        assertTrue("gives progressive hints", c.hints.size >= 3)
        assertTrue("a hint warns about the operator", c.hints.any { it.contains("+") })
    }

    @Test fun pythonLoopsProducesSumToChallenge() {
        val c = CodingChallengeGenerator.generate("Python", "for loops")
        assertEquals("sum_to", c.functionName)
        assertTrue(c.tests.any { it.args == listOf("5") && it.expected == "15" })
    }

    @Test fun unknownConceptStillWellFormed() {
        val c = CodingChallengeGenerator.generate("Kotlin", "sealed classes")
        assertEquals("solve", c.functionName)
        assertTrue(c.tests.isNotEmpty())
        assertTrue(c.hints.size >= 3)
    }
}
