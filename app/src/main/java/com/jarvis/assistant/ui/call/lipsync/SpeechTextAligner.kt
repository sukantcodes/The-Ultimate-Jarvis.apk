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
    /** Text-timeline milliseconds per audible millisecond, learned at pauses and kept across replies. */
    private var rate = 1f
    private var segmentStartMs = 0L

    fun setText(full: String) {
        if (full == text) return
        if (newReply || !full.startsWith(text)) {
            cursorMs = 0L
            silentMs = 0L
            segmentStartMs = 0L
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
        segmentStartMs = 0L
        newReply = false
    }

    /** Moves on by [dtMs] of real voiced speaker output and returns the shape for this moment. */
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
        cursorMs = minOf(cursorMs + (dtMs * rate).toLong(), total)
        return visemeAt(cursorMs)
    }

    private fun visemeAt(timeMs: Long): Viseme? {
        val found = ends.binarySearch(timeMs)
        val index = if (found >= 0) found else -found - 1
        return visemes.getOrNull(index)
    }

    private fun snapToBreak() {
        val nearest = breaks.minByOrNull { kotlin.math.abs(it - cursorMs) } ?: return
        // Silence before anything was spoken must not skip the first phrase.
        if (cursorMs <= segmentStartMs || kotlin.math.abs(nearest - cursorMs) > SNAP_WINDOW_MS) return
        val moved = cursorMs - segmentStartMs
        val wanted = nearest - segmentStartMs
        if (moved > 300L && wanted > 300L) {
            rate = (rate * (0.5f + 0.5f * wanted / moved)).coerceIn(0.7f, 1.4f)
        }
        cursorMs = nearest
        segmentStartMs = nearest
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

    /**
     * Devanagari schwa rules:
     * - Inherent 'a' follows consonants unless followed by a matra, virama ('\u094D'), or end of word.
     * - Medial schwa deletion: in 3+ consonant stems where a consonant is followed by a consonant+matra
     *   (e.g. "लड़का" = lad-ka, "करना" = kar-na), suppress the unwritten schwa so lips close naturally.
     */
    private fun spokenShapes(word: String): List<Viseme> {
        val hasDevanagari = word.any { it in '\u0915'..'\u0939' }
        if (!hasDevanagari) return PhonemeMapper.wordToVisemes(word)
        val out = ArrayList<Viseme>()
        // फ़ is a lip-teeth "f"; every other nukta only changes the tongue, so drop it.
        val chars = word.replace("\u092B\u093C", "f").replace("\u093C", "").toCharArray()
        for (i in chars.indices) {
            val ch = chars[i]
            val vis = PhonemeMapper.wordToVisemes(ch.toString()).filter { it != Viseme.SILENCE }
            out.addAll(vis)
            val isConsonant = ch in '\u0915'..'\u0939'
            if (!isConsonant) continue
            val next = chars.getOrNull(i + 1)
            val afterNext = chars.getOrNull(i + 2)
            val matraOrViramaFollows = next != null && (next in '\u093E'..'\u094D' || next == '\u0902' || next == '\u0901')
            val isWordFinal = next == null
            val medialSchwaDeleted = i >= 1 &&
                next != null && next in '\u0915'..'\u0939' &&
                afterNext != null && afterNext in '\u093E'..'\u094C' &&
                chars[i - 1] !in '\u094D'..'\u094D'
            if (!matraOrViramaFollows && !isWordFinal && !medialSchwaDeleted) {
                out.add(Viseme.AA)
            }
        }
        return out
    }

    private fun spellOutNumbers(source: String): String = NUMBER.replace(source) { match ->
        val digits = match.value
        if (digits == "10") " ten " else digits.map { DIGITS[it.digitToInt()] }.joinToString(" ", " ", " ")
    }

    private fun durationOf(shape: Viseme): Long = when (shape) {
        Viseme.AA, Viseme.EE, Viseme.OO -> 92L
        Viseme.MBP, Viseme.FV -> 54L
        else -> 60L
    }

    private companion object {
        const val PAUSE_MS = 210L
        const val SNAP_WINDOW_MS = 850L
        const val PUNCTUATION = ".,!?;:\u0964\n"
        val NUMBER = Regex("[0-9]+")
        val DIGITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    }
}
