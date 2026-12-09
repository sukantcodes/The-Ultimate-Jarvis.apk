package com.jarvis.assistant.study.coding

/** A single test for a student's solution. */
data class CodingTestCase(
    val name: String,
    val args: List<String>,
    val expected: String,
    val kind: Kind = Kind.NORMAL
) {
    enum class Kind { NORMAL, BOUNDARY, EDGE, INVALID }
}

/**
 * A challenge the student solves after a lesson: a prompt, starter code, a hidden reference solution,
 * a graded set of test cases and a ladder of progressive hints. Alternative correct solutions pass as
 * long as the test cases pass; nothing is matched textually against the reference.
 */
data class CodingChallenge(
    val title: String,
    val language: String,
    val concept: String,
    val prompt: String,
    val functionName: String,
    val starterCode: String,
    val referenceSolution: String,
    val tests: List<CodingTestCase>,
    val hints: List<String>
)
