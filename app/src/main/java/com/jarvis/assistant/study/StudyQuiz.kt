package com.jarvis.assistant.study

import com.google.gson.JsonParser
import kotlin.math.abs

/**
 * Pure-Kotlin post-explanation comprehension check & misconception clarification engine.
 * Generates short diagnostic questions directly anchored to a solved [StudyLesson], checks student answers
 * (both locally via option/numeric/expression matching and semantically via AI), and triggers targeted
 * step-by-step clarification when an answer is incorrect.
 */
data class StudyCheckQuestion(
    val id: Int,
    val question: String,
    val options: List<String> = emptyList(),
    val correctAnswer: String,
    val hint: String = "",
    val explanation: String = "",
    val relatedStep: Int? = null,
    /** True when the student types code as the answer (graded by running it when the language is executable). */
    val isCode: Boolean = false,
    val codeLang: String = "",
    val codeFn: String = "",
    val codeTests: List<StudyCodeTest> = emptyList()
)

/** One test for a code answer; [args] and [expected] are source-code literals (for example "[1, 2]" and "3"). */
data class StudyCodeTest(val args: List<String>, val expected: String, val kind: String = "normal")

data class StudyCheckEvaluation(
    val isCorrect: Boolean,
    val feedback: String,
    val clarifyQuestion: String = "",
    val relatedStep: Int? = null,
    val usedAi: Boolean = false
)

object StudyQuiz {

    fun generateSystemPrompt(profile: StudyProfile, coding: Boolean = false, avoid: List<String> = emptyList()): String = buildString {
        appendLine("You are creating a quick, high-value post-lesson checkup right after teaching on a digital whiteboard.")
        appendLine(profile.levelHint())
        appendLine(profile.languageRule())
        appendLine("Reply with STRICT JSON only (no markdown, no code fences, no extra commentary):")
        appendLine("""{"questions":[{"question":"...","options":["A) ...","B) ...","C) ...","D) ..."],"answer":"A) exact matching option text","hint":"short nudge","explanation":"concise reason why the answer holds","step":1}]}""")
        appendLine("RULES:")
        appendLine("- Create 2 to 3 crisp diagnostic questions directly testing understanding of the concept, formula, diagram, or critical step just taught.")
        appendLine("- Keep questions short, clear, and answerable in 5-15 seconds. Avoid trick wording.")
        appendLine("- Prefer 4 crisp multiple-choice options (`A) ...` to `D) ...`), or set `options:[]` for one short numeric/formula calculation check.")
        appendLine("- Write math symbols in plain Unicode or clean notation (e.g. x², √2, θ, °) — no raw LaTeX braces unless necessary.")
        appendLine("- `step` must be the 1-based step number on the board that relates most closely (or 1).")
        appendLine("- Every question must use the specific names, values, code or formulas from THIS lesson. Never ask a generic textbook question that could follow any lesson on the subject.")
        if (avoid.isNotEmpty()) {
            appendLine("- Do NOT repeat or rephrase any of these earlier questions; ask about different things:")
            avoid.takeLast(25).forEach { appendLine("  * " + it.replace('\n', ' ').take(110)) }
        }
        if (coding) {
            appendLine("CODING LESSON: create exactly 3 questions.")
            appendLine("  1) Predict the output: put a short snippet (use different values than the lesson, keep line breaks) in `question`, with 4 options.")
            appendLine("  2) Spot the bug or explain why something behaves as it does, with 4 options.")
            appendLine("  3) A coding task the student types as code: `options` is [], `answer` is a correct reference solution (with line breaks), and add " +
                "\"code\":{\"lang\":\"python\",\"fn\":\"function_name\",\"tests\":[{\"args\":[\"2\",\"3\"],\"expected\":\"5\"}]} with 4 tests (normal, boundary and edge) whose args and expected are Python literals. " +
                "For languages other than Python still add \"code\" with lang but leave tests empty. The task must practise exactly the concept just taught.")
        }
    }

    fun generateUserPrompt(lesson: StudyLesson): String = buildString {
        appendLine("Lesson just taught on the Study Board:")
        append(StudyPrompt.lessonDigest(lesson))
        appendLine("\nCreate 2-3 checkup questions to verify the student understood every key step.")
    }

    fun parseQuestions(raw: String): List<StudyCheckQuestion> {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        val obj = try {
            JsonParser.parseString(raw.substring(start, end + 1)).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val arr = obj.getAsJsonArray("questions") ?: return emptyList()
        val out = ArrayList<StudyCheckQuestion>(arr.size())
        for (el in arr) {
            val item = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val q = item.get("question")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val ans = (item.get("answer") ?: item.get("correct"))?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (q.isBlank() || ans.isBlank()) continue
            val opts = item.getAsJsonArray("options")
                ?.mapNotNull { it.takeIf { p -> p.isJsonPrimitive }?.asString?.trim()?.takeIf { s -> s.isNotEmpty() } }
                ?.take(5)
                .orEmpty()
            val hint = item.get("hint")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val expl = item.get("explanation")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val step = item.get("step")?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }?.takeIf { it > 0 }
            val codeObj = item.get("code")?.takeIf { it.isJsonObject }?.asJsonObject
            val codeTests = ArrayList<StudyCodeTest>()
            codeObj?.getAsJsonArray("tests")?.forEach { t ->
                val to = t.takeIf { x -> x.isJsonObject }?.asJsonObject ?: return@forEach
                val args = to.getAsJsonArray("args")?.mapNotNull { a -> a.takeIf { x -> x.isJsonPrimitive }?.asString } ?: emptyList()
                val exp = to.get("expected")?.takeIf { x -> x.isJsonPrimitive }?.asString?.trim().orEmpty()
                if (exp.isNotEmpty()) codeTests.add(StudyCodeTest(args, exp, to.get("kind")?.takeIf { x -> x.isJsonPrimitive }?.asString ?: "normal"))
            }
            out.add(
                StudyCheckQuestion(
                    id = out.size + 1,
                    question = StudyAssembler.cleanContent(q),
                    options = opts.map { StudyAssembler.cleanContent(it) },
                    correctAnswer = StudyAssembler.cleanContent(ans),
                    hint = StudyAssembler.cleanExplanation(hint),
                    explanation = StudyAssembler.cleanExplanation(expl),
                    relatedStep = step,
                    isCode = codeObj != null,
                    codeLang = codeObj?.get("lang")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty(),
                    codeFn = codeObj?.get("fn")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty(),
                    codeTests = codeTests
                )
            )
            if (out.size >= 4) break
        }
        return out
    }

    /**
     * Checks an answer locally when possible (MCQ letter/index/text, exact string normalization, or numeric equivalence).
     * Returns null when a free-form conceptual text answer needs AI evaluation.
     */
    fun evaluateLocal(q: StudyCheckQuestion, rawUserAnswer: String): StudyCheckEvaluation? {
        if (q.isCode) return null
        val user = rawUserAnswer.trim()
        if (user.isEmpty()) return null

        val correctIdx = resolveOptionIndex(q.options, q.correctAnswer)
        if (q.options.isNotEmpty() && correctIdx >= 0) {
            val pickedIdx = resolveOptionIndex(q.options, user)
            if (pickedIdx >= 0) {
                return if (pickedIdx == correctIdx) {
                    StudyCheckEvaluation(
                        isCorrect = true,
                        feedback = buildString {
                            append("Correct! ")
                            if (q.explanation.isNotBlank()) append(q.explanation)
                        }.trim(),
                        relatedStep = q.relatedStep
                    )
                } else {
                    val chosen = q.options[pickedIdx]
                    StudyCheckEvaluation(
                        isCorrect = false,
                        feedback = "Not quite — you chose \"$chosen\", while the correct answer is \"${q.options[correctIdx]}\". ${q.explanation}".trim(),
                        clarifyQuestion = clarificationPromptForWrong(q, chosen),
                        relatedStep = q.relatedStep
                    )
                }
            }
        }

        val normUser = normalizeText(stripOptionPrefix(user))
        val normExpected = normalizeText(stripOptionPrefix(q.correctAnswer))
        if (normUser.isNotEmpty() && normUser == normExpected) {
            return StudyCheckEvaluation(
                isCorrect = true,
                feedback = buildString {
                    append("Correct! ")
                    if (q.explanation.isNotBlank()) append(q.explanation)
                }.trim(),
                relatedStep = q.relatedStep
            )
        }

        // Numeric / arithmetic expression equivalence (e.g. "x = 5", "10/2", "5.0")
        val uVal = numericValue(user)
        val eVal = numericValue(q.correctAnswer)
        if (uVal != null && eVal != null) {
            val tol = maxOf(1e-3, abs(eVal) * 0.015)
            return if (abs(uVal - eVal) <= tol) {
                StudyCheckEvaluation(
                    isCorrect = true,
                    feedback = buildString {
                        append("Correct (${q.correctAnswer})! ")
                        if (q.explanation.isNotBlank()) append(q.explanation)
                    }.trim(),
                    relatedStep = q.relatedStep
                )
            } else {
                StudyCheckEvaluation(
                    isCorrect = false,
                    feedback = "Not quite — \"$user\" does not match ${q.correctAnswer}. ${q.explanation}".trim(),
                    clarifyQuestion = clarificationPromptForWrong(q, user),
                    relatedStep = q.relatedStep
                )
            }
        }

        return null
    }

    /**
     * Grades a typed code answer by running it against the question's tests in the secure sandbox (Python). Returns null when the
     * question is not executable, so the caller falls back to AI judging. Any alternative correct solution passes.
     */
    fun evaluateCode(q: StudyCheckQuestion, answer: String): StudyCheckEvaluation? {
        if (!q.isCode || q.codeFn.isBlank() || q.codeTests.isEmpty()) return null
        val lang = q.codeLang.ifBlank { "Python" }
        if (!com.jarvis.assistant.study.coding.CodeExecutionSandbox.isExecutable(lang)) return null
        val challenge = com.jarvis.assistant.study.coding.CodingChallenge(
            title = "Check", language = lang, concept = "", prompt = q.question, functionName = q.codeFn,
            starterCode = "", referenceSolution = q.correctAnswer,
            tests = q.codeTests.mapIndexed { i, t ->
                com.jarvis.assistant.study.coding.CodingTestCase(
                    "test ${i + 1}", t.args, t.expected,
                    runCatching { com.jarvis.assistant.study.coding.CodingTestCase.Kind.valueOf(t.kind.uppercase()) }.getOrDefault(com.jarvis.assistant.study.coding.CodingTestCase.Kind.NORMAL)
                )
            },
            hints = emptyList()
        )
        val report = com.jarvis.assistant.study.coding.CodeExecutionSandbox.grade(challenge, answer)
        val eval = com.jarvis.assistant.study.coding.CodeQualityEvaluator.evaluate(challenge, answer, report)
        if (report.allPassed) {
            val extra = eval.feedback.filterNot { it.startsWith("All ") }.joinToString(" ")
            return StudyCheckEvaluation(true, ("All ${report.outcomes.size} tests passed. " + extra).trim(), relatedStep = q.relatedStep)
        }
        val why = when {
            report.error != null -> (if (report.errorLine > 0) "Line ${report.errorLine}: " else "") + report.error
            else -> report.outcomes.firstOrNull { !it.passed }?.let { o ->
                "${q.codeFn}(${o.test.args.joinToString(", ")}) should give ${o.test.expected} but " + (o.error ?: "gave ${o.actual}")
            } ?: "A test failed."
        }
        val feedback = "Not quite. " + why + (if (report.limitHit) " Your code was stopped safely." else "")
        val clarify = "My code for the task \"" + q.question.take(300) + "\" is:\n" + answer.take(1500) +
            "\nIt fails because: " + why + "\nExplain on the board, line by line, what is wrong with my code, then show the corrected version."
        return StudyCheckEvaluation(false, feedback, clarify, q.relatedStep)
    }

    fun evaluateSystemPrompt(profile: StudyProfile): String = buildString {
        appendLine("You are checking a student's practice answer after teaching a lesson on the Study Board.")
        appendLine(profile.levelHint())
        appendLine(profile.languageRule())
        appendLine("Reply with STRICT JSON only (no markdown, no code fences):")
        appendLine("""{"correct":true|false,"feedback":"1-2 clear encouraging sentences","clarify_prompt":"clear focused doubt prompt if wrong so the whiteboard explains the exact misconception step-by-step"}""")
        appendLine("RULES:")
        appendLine("- Accept mathematically or conceptually equivalent answers even if phrased differently. For code answers accept ANY correct solution, not only the reference one; judge whether it would run and give the right results.")
        appendLine("- If wrong or incomplete, gently pinpoint the exact misconception in `feedback` and provide `clarify_prompt` summarizing what needs step-by-step clarification on the board.")
    }

    fun evaluateUserPrompt(lesson: StudyLesson, q: StudyCheckQuestion, userAnswer: String): String = buildString {
        appendLine("Topic: ${lesson.topic} (${lesson.subject.label})")
        appendLine("Check Question: ${q.question}")
        if (q.options.isNotEmpty()) appendLine("Options: ${q.options.joinToString(" | ")}")
        appendLine("Expected Answer: ${q.correctAnswer}")
        if (q.explanation.isNotBlank()) appendLine("Reason: ${q.explanation}")
        appendLine("Student's Answer: ${userAnswer.trim()}")
    }

    fun parseEvaluation(raw: String, q: StudyCheckQuestion, userAnswer: String): StudyCheckEvaluation? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = try {
            JsonParser.parseString(raw.substring(start, end + 1)).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        val correctEl = obj.get("correct")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
        val ok = if (correctEl.isBoolean) correctEl.asBoolean else correctEl.asString.equals("true", true)
        val fb = obj.get("feedback")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        val clarify = obj.get("clarify_prompt")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        return StudyCheckEvaluation(
            isCorrect = ok,
            feedback = fb.ifBlank {
                if (ok) "Correct! ${q.explanation}".trim()
                else "Not quite — the right answer is ${q.correctAnswer}. ${q.explanation}".trim()
            },
            clarifyQuestion = if (ok) "" else clarify.ifBlank { clarificationPromptForWrong(q, userAnswer) },
            relatedStep = q.relatedStep,
            usedAi = true
        )
    }

    fun clarificationPromptForWrong(q: StudyCheckQuestion, userAnswer: String): String = buildString {
        append("Check question clarification: \"${q.question}\". ")
        append("I answered \"${userAnswer.trim()}\", which is incorrect (correct answer: \"${q.correctAnswer}\"). ")
        append("Please explain clearly step-by-step why \"${userAnswer.trim()}\" is wrong and how to arrive at \"${q.correctAnswer}\"")
        if (q.relatedStep != null) append(" (connecting back to step ${q.relatedStep})")
        append(".")
    }

    private fun resolveOptionIndex(options: List<String>, input: String): Int {
        if (options.isEmpty()) return -1
        val trimmed = input.trim()
        val lower = trimmed.lowercase()

        // Direct exact or stripped match
        val normIn = normalizeText(stripOptionPrefix(trimmed))
        options.forEachIndexed { idx, opt ->
            if (opt.equals(trimmed, ignoreCase = true) || normalizeText(stripOptionPrefix(opt)) == normIn) return idx
        }

        // Letter reference: "A", "option b", "(c)", "d)"
        val letterMatch = Regex("^(?:option\\s+|choice\\s+)?\\(?([a-d])\\)?[.)\\s]*$", RegexOption.IGNORE_CASE).find(lower)
            ?: Regex("^([a-d])[.):\\s]", RegexOption.IGNORE_CASE).find(lower)
        if (letterMatch != null) {
            val idx = letterMatch.groupValues[1].lowercase().first() - 'a'
            if (idx in options.indices) return idx
        }

        // Ordinal/numeric option index: "1", "2", "option 3", "first", "second"
        val numMatch = Regex("^(?:option\\s+)?([1-4])$").find(lower)
        if (numMatch != null) {
            val idx = numMatch.groupValues[1].toInt() - 1
            if (idx in options.indices) return idx
        }
        return -1
    }

    private fun stripOptionPrefix(s: String): String =
        s.replace(Regex("^\\(?[A-Da-d]\\)[\\s.:-]*|^[A-Da-d][.):\\s-]+"), "").trim()

    private fun normalizeText(s: String): String =
        s.lowercase().replace(Regex("[\\s.,;:!?\"'`]+"), " ").trim()

    private fun numericValue(raw: String): Double? {
        val afterEq = raw.substringAfterLast('=').trim()
        val candidate = afterEq.replace(Regex("\\s+(cm|m|km|mm|kg|g|s|ms|hz|n|j|w|v|a|ohm|deg|degrees?)$", RegexOption.IGNORE_CASE), "").trim()
        StudyExpression.evaluate(candidate)?.let { return it }
        return candidate.toDoubleOrNull()
    }
}
