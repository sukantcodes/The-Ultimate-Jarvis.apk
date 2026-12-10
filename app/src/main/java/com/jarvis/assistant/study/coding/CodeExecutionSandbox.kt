package com.jarvis.assistant.study.coding

/** Outcome of one test case run against the student's code. */
data class TestOutcome(val test: CodingTestCase, val passed: Boolean, val actual: String, val error: String?)

/** Everything the Study Board needs to show in the test-output panel. */
data class RunReport(
    val language: String,
    /** False when this language has no in-app sandbox; only static analysis is possible. */
    val executable: Boolean,
    val outcomes: List<TestOutcome>,
    val stdout: String,
    val error: String?,
    val errorLine: Int,
    val limitHit: Boolean,
    val steps: Int,
    val note: String = ""
) {
    val passedCount: Int get() = outcomes.count { it.passed }
    val allPassed: Boolean get() = executable && error == null && outcomes.isNotEmpty() && outcomes.all { it.passed }
}

/**
 * Secure execution boundary for student code. Python runs in [MiniPython], an in-process interpreter with no import,
 * filesystem, network, reflection or process access, bounded by step, time, recursion, output and collection limits, so
 * an infinite loop or runaway allocation ends cleanly instead of hanging the app. Other languages cannot be executed
 * safely on-device without an external sandbox service, so they report [RunReport.executable] = false rather than pretending.
 */
object CodeExecutionSandbox {

    private const val MAX_CODE = 20_000

    fun isExecutable(language: String): Boolean = language.trim().equals("Python", ignoreCase = true)

    /** Validates raw student input before it reaches any interpreter. */
    fun validate(code: String): String? = when {
        code.length > MAX_CODE -> "Your code is longer than $MAX_CODE characters. Please shorten it."
        code.any { it == '\u0000' } -> "Your code contains an invalid character."
        else -> null
    }

    /** Runs the program as a script and returns its printed output (used by the Run button in free practice). */
    fun runScript(language: String, code: String, stdin: List<String> = emptyList()): RunReport {
        validate(code)?.let { return fail(language, it) }
        if (!isExecutable(language)) return unsupported(language)
        val r = MiniPython.run(code, stdin)
        return RunReport(language, true, emptyList(), r.output, r.error, r.errorLine, r.limit, r.steps)
    }

    /** Runs every test of [challenge] against [code]. */
    fun grade(challenge: CodingChallenge, code: String): RunReport {
        validate(code)?.let { return fail(challenge.language, it) }
        if (!isExecutable(challenge.language)) return unsupported(challenge.language)
        MiniPython.syntaxError(code)?.let {
            return RunReport(challenge.language, true, emptyList(), "", "SyntaxError: ${it.message}", it.line, false, 0)
        }
        val outcomes = ArrayList<TestOutcome>()
        var out = ""; var steps = 0; var limit = false
        for (t in challenge.tests) {
            val call = challenge.functionName + "(" + t.args.joinToString(", ") + ")"
            val r = MiniPython.evaluate(code, call)
            steps += r.steps; out = r.output.ifEmpty { out }
            if (r.limit) limit = true
            val expectError = t.kind == CodingTestCase.Kind.INVALID && t.expected.equals("error", ignoreCase = true)
            val outcome = when {
                !r.ok && expectError -> TestOutcome(t, true, "raised an error as expected", null)
                !r.ok -> TestOutcome(t, false, "", friendly(r.error, challenge.functionName))
                else -> {
                    val expected = MiniPython.literal(t.expected)
                    val want = if (expected.ok) expected.value else t.expected
                    val ok = MiniPython.equal(r.value, want)
                    TestOutcome(t, ok, MiniPython.repr(r.value), null)
                }
            }
            outcomes += outcome
        }
        return RunReport(challenge.language, true, outcomes, out, null, 0, limit, steps)
    }

    private fun friendly(error: String?, fn: String): String {
        val e = error ?: "Unknown error"
        return if (e.startsWith("NameError") && e.contains("'$fn'")) "I couldn't find a function named $fn. Check its name and that it starts with def." else e
    }

    private fun fail(language: String, msg: String) = RunReport(language, true, emptyList(), "", msg, 0, false, 0)

    private fun unsupported(language: String) = RunReport(
        language, false, emptyList(), "", null, 0, false, 0,
        note = "$language can't be executed safely on this device yet (it needs an external sandbox service). Live analysis and hints still work."
    )
}
