package com.jarvis.assistant.study.coding

/**
 * Pure, Android-free auto-indent rules for the student's editor.
 *
 * Kept out of the view so the behaviour is unit-testable on a plain JVM, exactly like the rest of the
 * Study Board core. The view only asks: "the student just pressed Enter after this text, what should
 * the new line start with?"
 */
object CodeIndenter {

    /** Languages that open a block with a trailing colon rather than a brace. */
    private val COLON_LANGUAGES = setOf("python", "py")

    /** Indent unit: four spaces for Python, two for the brace languages used in the lessons. */
    fun indentUnit(language: String): String =
        if (language.lowercase() in COLON_LANGUAGES) "    " else "  "

    /** The leading whitespace of [line]. */
    fun leadingWhitespace(line: String): String =
        line.takeWhile { it == ' ' || it == '\t' }

    /**
     * The indentation the next line should start with, given everything typed up to the caret.
     * Adds one unit after a block opener (`:` for Python, `{` elsewhere), otherwise keeps the current
     * indentation so code stays aligned.
     *
     * The editable view calls this immediately AFTER inserting a newline, so remove that one trailing
     * newline before selecting the previous line. It also works when callers pass text ending at the
     * caret without a newline (useful for tests and future hardware-keyboard integration).
     */
    fun nextIndent(textBeforeCaret: String, language: String): String {
        val beforeNewLine = textBeforeCaret.removeSuffix("\n")
        val currentLine = beforeNewLine.substringAfterLast('\n')
        val base = leadingWhitespace(currentLine)
        val trimmed = currentLine.trimEnd()
        val opensBlock = if (language.lowercase() in COLON_LANGUAGES) {
            trimmed.endsWith(":")
        } else {
            trimmed.endsWith("{")
        }
        return if (opensBlock) base + indentUnit(language) else base
    }
}
