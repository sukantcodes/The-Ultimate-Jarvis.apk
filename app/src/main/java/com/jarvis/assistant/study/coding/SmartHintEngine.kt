package com.jarvis.assistant.study.coding

/**
 * Dispenses progressive hints one at a time so the student is nudged, never handed the full answer.
 * It remembers how many hints have been revealed and refuses to jump straight to the solution.
 */
class SmartHintEngine(private val hints: List<String>) {

    private var revealed = 0

    val total: Int get() = hints.size
    val revealedCount: Int get() = revealed
    val hasMore: Boolean get() = revealed < hints.size

    /** Reveal and return the next hint, or the last hint once the ladder is exhausted. */
    fun next(): String? {
        if (hints.isEmpty()) return null
        return if (hasMore) hints[revealed++] else hints.last()
    }

    /** The hints revealed so far, in order. */
    fun revealed(): List<String> = hints.take(revealed)

    fun reset() {
        revealed = 0
    }
}
