package com.jarvis.assistant.study.coding

/**
 * Pure, Android-free model of natural progressive typing for the Live Coding editor.
 *
 * It turns a block of code into a deterministic reveal schedule so the editor view, the explanation
 * voice and the JVM tests all agree on exactly how far the "pen" has travelled at any millisecond.
 * There is no timer here and no Android dependency: the owner ticks it with elapsed time and asks how
 * many characters should currently be visible. This keeps typing, scrolling and narration in step and
 * fully testable on a plain JVM, exactly like the rest of the Study Board core.
 */
class StreamingCodeEngine(
    private val text: String,
    private val profile: Profile = Profile()
) {
    data class Profile(
        /** Base cost of an ordinary visible character. */
        val charMs: Int = 16,
        /** A space inside a line. */
        val spaceMs: Int = 10,
        /** A line break: a natural think/indent pause so code does not appear all at once. */
        val newlineMs: Int = 85,
        /** Extra settle time after structural punctuation such as ) ] } ; : */
        val afterPunctuationMs: Int = 55,
        /** Leading indentation whitespace types faster than mid-line typing. */
        val indentCharMs: Int = 6,
        val minSpeed: Float = 0.25f,
        val maxSpeed: Float = 4f
    )

    /** Cumulative reveal time (ms at speed 1.0) once character i has appeared. Strictly increasing. */
    private val schedule: IntArray = IntArray(text.length)

    /** Total writing time of the whole block in ms at speed 1.0. */
    val totalDurationMs: Int

    init {
        var acc = 0
        var atLineStart = true
        for (i in text.indices) {
            val c = text[i]
            val cost = when {
                c == '\n' -> profile.newlineMs
                c == ' ' || c == '\t' -> if (atLineStart) profile.indentCharMs else profile.spaceMs
                else -> profile.charMs
            }
            acc += cost
            acc += when (c) {
                ')', ']', '}', ';', ':' -> profile.afterPunctuationMs
                else -> 0
            }
            schedule[i] = acc
            atLineStart = c == '\n' || (atLineStart && (c == ' ' || c == '\t'))
        }
        totalDurationMs = acc
    }

    private fun clampSpeed(speed: Float): Float = speed.coerceIn(profile.minSpeed, profile.maxSpeed)

    /** Total writing time for the given [speed]. */
    fun durationAt(speed: Float): Int {
        if (text.isEmpty()) return 0
        return (totalDurationMs / clampSpeed(speed)).toInt()
    }

    /** Number of characters that should be visible at [elapsedMs] for the given [speed]. */
    fun visibleCharsAt(elapsedMs: Long, speed: Float = 1f): Int {
        if (text.isEmpty()) return 0
        val s = clampSpeed(speed)
        val scaled = (elapsedMs * s).toLong()
        if (scaled <= 0L) return 0
        if (scaled >= schedule.last()) return text.length
        // First index whose reveal time is strictly greater than scaled == count of visible chars.
        var lo = 0
        var hi = schedule.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (schedule[mid] <= scaled) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The visible prefix of the block at [elapsedMs]. */
    fun visibleTextAt(elapsedMs: Long, speed: Float = 1f): String =
        if (text.isEmpty()) "" else text.substring(0, visibleCharsAt(elapsedMs, speed))

    /** Elapsed ms (at [speed]) when the character at 1-based count [charCount] has appeared. */
    fun timeForCharCount(charCount: Int, speed: Float = 1f): Int {
        if (text.isEmpty() || charCount <= 0) return 0
        val idx = charCount.coerceAtMost(schedule.size) - 1
        return (schedule[idx] / clampSpeed(speed)).toInt()
    }
}
