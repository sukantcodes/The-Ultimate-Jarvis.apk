package com.jarvis.assistant.study.coding

import java.util.Locale

/**
 * Builds a [CodeLesson] out of either (a) raw code plus per-chunk notes produced by the AI on the
 * Android side, or (b) a small library of built-in, deterministic lessons so the Live Coding feature
 * still teaches something correct offline and so the pipeline can be unit-tested without a model.
 *
 * It never emits a lesson whose explanation precedes its code: explanations are attached to the exact
 * segment they describe, so ordering is correct by construction.
 */
object CodeLessonPlanner {

    /**
     * Assemble a validated lesson from AI output. [segments] are taken in writing order; any segment
     * missing an explanation is backfilled from its caption so code is never written silently.
     */
    fun fromSegments(
        language: String,
        concept: String,
        intro: String,
        segments: List<CodeSegment>,
        expectedOutput: String = "",
        commonMistakes: List<String> = emptyList(),
        realWorld: List<String> = emptyList()
    ): CodeLesson {
        val cleaned = segments
            .filter { it.code.isNotEmpty() }
            .map { seg ->
                if (seg.explanation.isBlank()) {
                    val fallback = seg.caption.ifBlank { "This part of the ${language} code." }
                    seg.copy(explanation = fallback)
                } else seg
            }
        return CodeLesson(
            language = language,
            concept = concept,
            intro = intro.ifBlank { "Let's learn $concept in $language, step by step." },
            segments = cleaned,
            expectedOutput = expectedOutput,
            commonMistakes = commonMistakes,
            realWorld = realWorld
        )
    }

    /** A built-in lesson for a known concept, or a minimal generic skeleton otherwise. */
    fun plan(language: String, concept: String): CodeLesson {
        val lang = language.trim().ifBlank { "Python" }
        val key = concept.lowercase(Locale.ROOT)
        return when {
            lang.equals("Python", true) && ("function" in key) -> pythonFunctions()
            lang.equals("Python", true) && ("loop" in key || "for" in key || "while" in key) -> pythonLoops()
            else -> generic(lang, concept)
        }
    }

    private fun pythonFunctions(): CodeLesson = CodeLesson(
        language = "Python",
        concept = "functions",
        intro = "A function is a reusable block of code with a name. You define it once and call it whenever you need it.",
        segments = listOf(
            CodeSegment(
                code = "def greet(name):\n",
                caption = "Function header",
                explanation = "We start with the keyword def, then the function name greet, then its parameter name in brackets. name is an input the caller will pass in. The colon opens the function body."
            ),
            CodeSegment(
                code = "    return f\"Hello, {name}!\"\n",
                caption = "Return value",
                explanation = "Indented by four spaces, this line is the body. return sends a value back to the caller. The f-string drops the value of name straight into the text, so greet produces a personalised greeting."
            ),
            CodeSegment(
                code = "\nprint(greet(\"Sukant\"))\n",
                caption = "Calling the function",
                explanation = "Now we call greet with the argument \"Sukant\". The function returns the greeting, and print shows it on screen."
            )
        ),
        expectedOutput = "Hello, Sukant!",
        commonMistakes = listOf(
            "Forgetting the colon after the parameter list.",
            "Not indenting the function body.",
            "Writing print inside the function when you meant to return a value."
        ),
        realWorld = listOf(
            "Wrapping repeated logic so you write it once and reuse it.",
            "Giving a block of code a clear name that documents intent."
        )
    )

    private fun pythonLoops(): CodeLesson = CodeLesson(
        language = "Python",
        concept = "loops",
        intro = "A loop repeats a block of code. A for loop walks over a sequence of values one at a time.",
        segments = listOf(
            CodeSegment(
                code = "for i in range(3):\n",
                caption = "Loop header",
                explanation = "for takes each value from range(3), which yields 0, 1 and 2, and stores it in i. The colon opens the loop body."
            ),
            CodeSegment(
                code = "    print(i)\n",
                caption = "Loop body",
                explanation = "The indented body runs once per value of i, printing 0, then 1, then 2."
            )
        ),
        expectedOutput = "0\n1\n2",
        commonMistakes = listOf(
            "Expecting range(3) to include 3 (it stops before it).",
            "Forgetting to indent the loop body."
        ),
        realWorld = listOf("Processing every item in a list.", "Repeating an action a fixed number of times.")
    )

    private fun generic(language: String, concept: String): CodeLesson = CodeLesson(
        language = language,
        concept = concept,
        intro = "Let's learn $concept in $language with a short, runnable example.",
        segments = listOf(
            CodeSegment(
                code = "// $concept example in $language\n",
                caption = "Overview",
                explanation = "We'll build a small $concept example in $language and explain each line as it appears."
            )
        ),
        expectedOutput = ""
    )
}
