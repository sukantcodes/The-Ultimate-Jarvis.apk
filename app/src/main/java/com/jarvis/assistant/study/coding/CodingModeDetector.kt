package com.jarvis.assistant.study.coding

/**
 * Picks the interactive learning mode from the user's phrasing. Pure and testable; defaults to the
 * guided experience, which is the safest and most helpful for a first lesson.
 */
object CodingModeDetector {

    private val EXAM = Regex(
        "\\b(exam mode|test mode|no hints?|without hints?|don'?t help|quiz me|evaluate me|assess me)\\b",
        RegexOption.IGNORE_CASE
    )
    private val FREE = Regex(
        "\\b(free practice|practice freely|let me (try|experiment|practice)|on my own|sandbox|just practice)\\b",
        RegexOption.IGNORE_CASE
    )
    private val GUIDED = Regex(
        "\\b(guide me|guided|hold my hand|with hints?|help me as i|step by step)\\b",
        RegexOption.IGNORE_CASE
    )

    fun detect(text: String): LiveCodingMode {
        val t = text.trim()
        return when {
            EXAM.containsMatchIn(t) -> LiveCodingMode.EXAM
            FREE.containsMatchIn(t) -> LiveCodingMode.FREE
            GUIDED.containsMatchIn(t) -> LiveCodingMode.GUIDED
            else -> LiveCodingMode.GUIDED
        }
    }
}
