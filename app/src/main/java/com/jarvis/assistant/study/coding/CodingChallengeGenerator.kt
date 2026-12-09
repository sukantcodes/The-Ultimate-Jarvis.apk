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
            lang.equals("Python", true) && "recursion" in key -> pythonFactorial()
            lang.equals("Python", true) && "function" in key -> pythonAddFunction()
            lang.equals("Python", true) && ("loop" in key || "for" in key || "while" in key) -> pythonSumLoop()
            lang.equals("Java", true) && ("function" in key || "method" in key) -> javaAddMethod()
            lang.equals("JavaScript", true) && "function" in key -> jsAddFunction()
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

    private fun pythonFactorial(): CodingChallenge = CodingChallenge(
        title = "Your Challenge",
        language = "Python",
        concept = "recursion",
        prompt = "Write a recursive Python function factorial(n) that returns n! (n factorial). factorial(0) must be 1.",
        functionName = "factorial",
        starterCode = "def factorial(n):\n    # base case first, then the recursive case\n    pass\n",
        referenceSolution = "def factorial(n):\n    if n <= 1:\n        return 1\n    return n * factorial(n - 1)\n",
        tests = listOf(
            CodingTestCase("factorial of 5", listOf("5"), "120", CodingTestCase.Kind.NORMAL),
            CodingTestCase("factorial of 1", listOf("1"), "1", CodingTestCase.Kind.BOUNDARY),
            CodingTestCase("factorial of 0", listOf("0"), "1", CodingTestCase.Kind.EDGE)
        ),
        hints = listOf(
            "Handle the base case first: when n is 0 or 1, return 1.",
            "For the recursive case, return n times factorial of n minus 1.",
            "Make sure the value you recurse on gets smaller each time, or it will never stop."
        )
    )

    private fun javaAddMethod(): CodingChallenge = CodingChallenge(
        title = "Your Challenge",
        language = "Java",
        concept = "functions",
        prompt = "Write a Java method int add(int a, int b) that returns the sum of a and b.",
        functionName = "add",
        starterCode = "static int add(int a, int b) {\n    // your code here\n}\n",
        referenceSolution = "static int add(int a, int b) {\n    return a + b;\n}\n",
        tests = listOf(
            CodingTestCase("adds two positives", listOf("2", "3"), "5", CodingTestCase.Kind.NORMAL),
            CodingTestCase("adds zeros", listOf("0", "0"), "0", CodingTestCase.Kind.BOUNDARY),
            CodingTestCase("handles negatives", listOf("-4", "10"), "6", CodingTestCase.Kind.EDGE)
        ),
        hints = listOf(
            "Declare the method with return type int and two int parameters.",
            "Use the + operator to add a and b.",
            "End the return statement with a semicolon: return a + b;."
        )
    )

    private fun jsAddFunction(): CodingChallenge = CodingChallenge(
        title = "Your Challenge",
        language = "JavaScript",
        concept = "functions",
        prompt = "Write a JavaScript function add(a, b) that returns the sum of a and b.",
        functionName = "add",
        starterCode = "function add(a, b) {\n  // your code here\n}\n",
        referenceSolution = "function add(a, b) {\n  return a + b;\n}\n",
        tests = listOf(
            CodingTestCase("adds two positives", listOf("2", "3"), "5", CodingTestCase.Kind.NORMAL),
            CodingTestCase("adds zeros", listOf("0", "0"), "0", CodingTestCase.Kind.BOUNDARY),
            CodingTestCase("handles negatives", listOf("-4", "10"), "6", CodingTestCase.Kind.EDGE)
        ),
        hints = listOf(
            "Declare the function with the function keyword and two parameters.",
            "Use the + operator to add a and b.",
            "Return the result with return a + b; rather than printing it."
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
