package com.jarvis.assistant.ui.call.lipsync

/**
 * Lines up the words Jarvis is saying with the voice that is being heard.
 *
 * The transcript gives the order of the mouth shapes and the audio gives the time: the position
 * moves only while speech is audible, and a real pause snaps it to the nearest punctuation mark so
 * that small timing errors do not build up. Voice engines send no per-word timestamps, so this is a
 * close estimate rather than a measured alignment.
 */
class SpeechTextAligner {
    private var text = ""
    private var visemes: List<Viseme> = emptyList()
    /** End time of each viseme, in milliseconds of audible speech. */
    private var ends = LongArray(0)
    private var breaks = LongArray(0)
    private var cursorMs = 0L
    private var silentMs = 0L
    private var newReply = false

    fun setText(full: String) {
        if (full == text) return
        if (newReply || !full.startsWith(text)) {
            cursorMs = 0L
            silentMs = 0L
        }
        newReply = false
        text = full
        build(full)
    }

    /** The transcript was cleared. Keep following the audio still playing until new text arrives. */
    fun endReply() {
        newReply = true
    }

    fun reset() {
        text = ""
        visemes = emptyList()
        ends = LongArray(0)
        breaks = LongArray(0)
        cursorMs = 0L
        silentMs = 0L
        newReply = false
    }

    /** Moves on by [dtMs] and returns the shape for this moment, or null when the words do not cover it. */
    fun advance(dtMs: Long, voiced: Boolean): Viseme? {
        if (ends.isEmpty()) return null
        if (!voiced) {
            val before = silentMs
            silentMs += dtMs
            if (before < PAUSE_MS && silentMs >= PAUSE_MS) snapToBreak()
            return null
        }
        silentMs = 0L
        val total = ends.last()
        if (cursorMs >= total) return null
        cursorMs = minOf(cursorMs + dtMs, total)
        val found = ends.binarySearch(cursorMs)
        val index = if (found >= 0) found else -found - 1
        return visemes.getOrNull(index)
    }

    private fun snapToBreak() {
        val nearest = breaks.minByOrNull { kotlin.math.abs(it - cursorMs) } ?: return
        if (kotlin.math.abs(nearest - cursorMs) <= SNAP_WINDOW_MS) cursorMs = nearest
    }

    private fun build(source: String) {
        val shapes = ArrayList<Viseme>()
        val times = ArrayList<Long>()
        val marks = ArrayList<Long>()
        var time = 0L
        val word = StringBuilder()

        fun add(shape: Viseme) {
            if (shape == Viseme.SILENCE) return
            time += durationOf(shape)
            shapes.add(shape)
            times.add(time)
        }

        fun flush() {
            if (word.isEmpty()) return
            spokenShapes(word.toString()).forEach { add(it) }
            word.setLength(0)
        }

        for (ch in spellOutNumbers(source)) {
            when {
                ch in PUNCTUATION -> {
                    flush()
                    if (time > 0L && marks.lastOrNull() != time) marks.add(time)
                }
                ch.isLetter() || ch in '\u0900'..'\u097F' -> word.append(ch)
                else -> flush()
            }
        }
        flush()
        visemes = shapes
        ends = times.toLongArray()
        breaks = marks.toLongArray()
    }

    /** Devanagari consonants carry an unwritten "a" unless a vowel sign or virama follows. */
    private fun spokenShapes(word: String): List<Viseme> {
        if (word.none { it in '\u0915'..'\u0939' }) return PhonemeMapper.wordToVisemes(word)
        val out = ArrayList<Viseme>()
        word.forEachIndexed { i, ch ->
            out.addAll(PhonemeMapper.wordToVisemes(ch.toString()))
            val next = word.getOrNull(i + 1)
            val consonant = ch in '\u0915'..'\u0939'
            val vowelFollows = next != null && (next in '\u093E'..'\u094D')
            // Hindi drops the final "a" of a word.
            if (consonant && !vowelFollows && next != null) out.add(Viseme.AA)
        }
        return out
    }

    private fun spellOutNumbers(source: String): String = NUMBER.replace(source) { match ->
        val digits = match.value
        if (digits == "10") " ten " else digits.map { DIGITS[it.digitToInt()] }.joinToString(" ", " ", " ")
    }

    private fun durationOf(shape: Viseme): Long = when (shape) {
        Viseme.AA, Viseme.EE, Viseme.OO -> 95L
        else -> 62L
    }

    private companion object {
        const val PAUSE_MS = 220L
        const val SNAP_WINDOW_MS = 900L
        const val PUNCTUATION = ".,!?;:\u0964\n"
        val NUMBER = Regex("[0-9]+")
        val DIGITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    }
}
