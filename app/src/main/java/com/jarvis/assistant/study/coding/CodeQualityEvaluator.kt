package com.jarvis.assistant.study.coding

data class Evaluation(
    val correctness: Int,
    val readability: Int,
    val efficiency: Int,
    val conceptUse: Int,
    val total: Int,
    val passed: Boolean,
    val feedback: List<String>
)

/** Scores a submission on behaviour first (tests), then readability, efficiency and use of the taught concept. Alternative solutions score the same. */
object CodeQualityEvaluator {

    fun evaluate(challenge: CodingChallenge, code: String, report: RunReport): Evaluation {
        val fb = ArrayList<String>()
        val correctness = when {
            !report.executable -> if (code.isBlank()) 0 else 50
            report.error != null -> 0
            report.outcomes.isEmpty() -> 0
            else -> report.passedCount * 100 / report.outcomes.size
        }
        if (report.executable) {
            if (report.error != null) fb += "Your code stopped with an error: ${report.error}"
            else if (report.passedCount < report.outcomes.size) fb += "${report.passedCount} of ${report.outcomes.size} tests passed. Check the failing cases."
            else if (report.outcomes.isNotEmpty()) fb += "All ${report.outcomes.size} tests passed."
        }
        val readability = readability(code, fb)
        val efficiency = efficiency(code, report, fb)
        val concept = conceptUse(challenge, code, fb)
        val total = (correctness * 60 + readability * 15 + efficiency * 10 + concept * 15) / 100
        val passed = report.allPassed && concept > 0
        if (report.allPassed && concept == 0) fb += "It works, but try to use the idea from the lesson: ${challenge.concept}."
        return Evaluation(correctness, readability, efficiency, concept, total, passed, fb)
    }

    private fun readability(code: String, fb: MutableList<String>): Int {
        var s = 100
        val lines = code.lines()
        if (lines.any { it.length > 100 }) { s -= 20; fb += "Some lines are very long; split them to read easier." }
        if (lines.any { it.contains("your code here", ignoreCase = true) }) { s -= 20; fb += "Remove the placeholder comment once you've written your code." }
        if (lines.any { it.trim() == "pass" }) { s -= 20; fb += "A leftover pass means part of the function is still empty." }
        if (code.lines().any { it.contains('\t') }) { s -= 10; fb += "Use spaces instead of tabs for indentation." }
        return s.coerceAtLeast(0)
    }

    private fun efficiency(code: String, report: RunReport, fb: MutableList<String>): Int {
        if (report.limitHit) { fb += "Your code took too long. Check that every loop can end."; return 0 }
        var maxDepth = 0; val stack = ArrayList<Int>()
        for (raw in code.lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            val indent = raw.length - raw.trimStart().length
            while (stack.isNotEmpty() && stack.last() >= indent) stack.removeAt(stack.size - 1)
            if (t.startsWith("for ") || t.startsWith("while ")) { stack.add(indent); maxDepth = maxOf(maxDepth, stack.size) }
        }
        return when {
            maxDepth >= 3 -> { fb += "Three nested loops can be slow on large inputs."; 50 }
            maxDepth == 2 -> 80
            else -> 100
        }
    }

    private fun conceptUse(ch: CodingChallenge, code: String, fb: MutableList<String>): Int {
        val key = ch.concept.lowercase()
        val ok = when {
            "recurs" in key -> ch.functionName.isNotBlank() && code.lines().drop(1).any { it.contains(ch.functionName + "(") }
            "function" in key -> code.contains("def ") && code.contains("return")
            "loop" in key -> code.contains("for ") || code.contains("while ")
            else -> true
        }
        if (!ok) fb += "This challenge practises ${ch.concept}; make sure your solution uses it."
        return if (ok) 100 else 0
    }
}
