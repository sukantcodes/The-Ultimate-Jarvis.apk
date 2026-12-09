package com.jarvis.assistant.study.coding

import java.util.Locale

/**
 * Generates a relevant coding challenge from the concept that was just taught. Built-in templates
 * cover the common first lessons; anything else falls back to a safe, well-formed generic challenge.
 * Everything here is pure and deterministic so it can be unit-tested without a model or a device.
 */
object CodingChallengeGenerator {

    fun generate(language: String, concept: String): CodingChallenge {
        val lang = language.trim().ifBlank { "Python" }
        val key = concept.lowercase(Locale.ROOT)
        return when {
            lang.equals("Python", true) && "function" in key -> pythonAddFunction()
            lang.equals("Python", true) && ("loop" in key || "for" in key || "while" in key) -> pythonSumLoop()
            else -> generic(lang, concept)
        }
    }

    private fun pythonAddFunction(): CodingChallenge = CodingChallenge(
        title = "Your Challenge",
        language = "Python",
        concept = "functions",
        prompt = "Create a Python function add that accepts two numbers and returns their sum.",
        functionName = "add",
        starterCode = "def add(a, b):\n    # your code here\n    pass\n",
        referenceSolution = "def add(a, b):\n    return a + b\n",
        tests = listOf(
            CodingTestCase("adds two positives", listOf("2", "3"), "5", CodingTestCase.Kind.NORMAL),
            CodingTestCase("adds zeros", listOf("0", "0"), "0", CodingTestCase.Kind.BOUNDARY),
            CodingTestCase("handles negatives", listOf("-4", "10"), "6", CodingTestCase.Kind.EDGE)
        ),
        hints = listOf(
            "Define the function with def and give it two parameters, a and b.",
            "Use the + operator to add the two numbers, not - or *.",
            "Send the result back with return, for example: return a + b."
        )
    )

    private fun pythonSumLoop(): CodingChallenge = CodingChallenge(
        title = "Your Challenge",
        language = "Python",
        concept = "loops",
        prompt = "Write a Python function sum_to(n) that uses a loop to return the sum of all integers from 1 to n.",
        functionName = "sum_to",
        starterCode = "def sum_to(n):\n    total = 0\n    # loop here\n    return total\n",
        referenceSolution = "def sum_to(n):\n    total = 0\n    for i in range(1, n + 1):\n        total += i\n    return total\n",
        tests = listOf(
            CodingTestCase("sum to 5", listOf("5"), "15", CodingTestCase.Kind.NORMAL),
            CodingTestCase("sum to 1", listOf("1"), "1", CodingTestCase.Kind.BOUNDARY),
            CodingTestCase("sum to 0", listOf("0"), "0", CodingTestCase.Kind.EDGE)
        ),
        hints = listOf(
            "Start a running total at 0 before the loop.",
            "Loop with for i in range(1, n + 1) so n itself is included.",
            "Add each i to total inside the loop, then return total after it."
        )
    )

    private fun generic(language: String, concept: String): CodingChallenge = CodingChallenge(
        title = "Your Challenge",
        language = language,
        concept = concept,
        prompt = "Write a $language function called solve that demonstrates $concept and returns the expected result.",
        functionName = "solve",
        starterCode = "// Implement solve to demonstrate $concept\n",
        referenceSolution = "",
        tests = listOf(
            CodingTestCase("produces a result", emptyList(), "", CodingTestCase.Kind.NORMAL)
        ),
        hints = listOf(
            "Re-read the lesson and restate the goal in one sentence.",
            "Write the function signature first, then fill in the body.",
            "Test your function with a simple input before submitting."
        )
    )
}
