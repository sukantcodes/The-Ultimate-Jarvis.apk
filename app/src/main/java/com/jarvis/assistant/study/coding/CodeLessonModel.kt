package com.jarvis.assistant.study.coding

/**
 * One synchronized teaching unit: a chunk of code that gets written, together with the explanation
 * that belongs to exactly that chunk. Keeping code and its explanation in the same object is what
 * guarantees the explanation can never run ahead of the code it describes.
 */
data class CodeSegment(
    /** The code appended to the editor in this segment, in writing order (may span several lines). */
    val code: String,
    /** The spoken/printed explanation for THIS chunk only. */
    val explanation: String,
    /** Optional short label, e.g. "Function header". */
    val caption: String = ""
)

/**
 * A complete code lesson: an introduction, the ordered segments that are written and explained, and
 * the supporting material a real teacher adds (expected output, common mistakes, real-world uses).
 */
data class CodeLesson(
    val language: String,
    val concept: String,
    val intro: String,
    val segments: List<CodeSegment>,
    val expectedOutput: String = "",
    val commonMistakes: List<String> = emptyList(),
    val realWorld: List<String> = emptyList()
) {
    /** The full program, assembled in writing order. */
    val fullCode: String get() = segments.joinToString("") { it.code }

    val isEmpty: Boolean get() = segments.isEmpty()

    /** Every segment must carry a non-blank explanation so no code is ever written silently. */
    val isValid: Boolean get() = segments.isNotEmpty() && segments.all { it.explanation.isNotBlank() }
}
