package com.jarvis.assistant.study

import kotlin.math.abs
import kotlin.math.sqrt

/** Splits a narration into the sentences that are spoken (and highlighted) one at a time. Pure. */
object SpeechUnits {
    private val BOUNDARY = Regex("(?<=[.!?।۔。])\\s+")

    /**
     * One unit per sentence. A sentence shorter than [minChars] is joined to the next one, so the voice does not turn
     * into a string of tiny fragments, and a trailing short one is joined to the previous.
     */
    fun split(text: String, minChars: Int = 38): List<String> {
        val raw = text.trim().split(BOUNDARY).map { it.trim() }.filter { it.isNotEmpty() }
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var carry = ""
        for (s in raw) {
            val joined = if (carry.isEmpty()) s else "$carry $s"
            if (joined.length >= minChars) { out.add(joined); carry = "" } else carry = joined
        }
        if (carry.isNotEmpty()) { if (out.isEmpty()) out.add(carry) else out[out.lastIndex] = out.last() + " " + carry }
        return out
    }
}

/**
 * Decides which printed paragraph each spoken unit is about. Units are spoken in order and a board is written in order, so
 * the answer is the best non-decreasing assignment by shared words (a dynamic programme), not a guess from the clock.
 * Pure and deterministic.
 */
object SpokenAlign {
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val STOP = setOf("the", "and", "for", "that", "this", "with", "are", "you", "your", "from", "its", "has", "have", "was", "will", "can", "now", "here", "let", "lets", "then", "also", "which", "into", "when", "what", "how", "why")

    fun words(text: String): Set<String> =
        text.lowercase().split(NOT_WORD).filter { (it.length >= 3 && it !in STOP) || (it.isNotEmpty() && it.all { c -> c.isDigit() }) }.toSet()

    fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val common = a.count { it in b }
        return common / sqrt(a.size.toDouble() * b.size.toDouble())
    }

    /** For each unit, the index of the paragraph it is explaining. Empty when there are no paragraphs. */
    fun assign(paragraphs: List<String>, units: List<String>): IntArray {
        val p = paragraphs.size
        val u = units.size
        if (p == 0 || u == 0) return IntArray(0)
        if (p == 1) return IntArray(u)
        val pw = paragraphs.map { words(it) }
        val uw = units.map { words(it) }
        // a small pull towards the proportional position decides ties and covers text in a language the board does not use
        fun score(i: Int, j: Int): Double {
            val prior = 0.03 * (1.0 - abs(j.toDouble() / (p - 1) - (if (u == 1) 0.0 else i.toDouble() / (u - 1))))
            return similarity(uw[i], pw[j]) + prior
        }
        val best = Array(u) { DoubleArray(p) }
        val from = Array(u) { IntArray(p) }
        for (j in 0 until p) best[0][j] = score(0, j)
        for (i in 1 until u) {
            var runBest = Double.NEGATIVE_INFINITY
            var runArg = 0
            for (j in 0 until p) {
                if (best[i - 1][j] > runBest) { runBest = best[i - 1][j]; runArg = j }
                best[i][j] = runBest + score(i, j)
                from[i][j] = runArg
            }
        }
        var j = (0 until p).maxByOrNull { best[u - 1][it] } ?: 0
        val out = IntArray(u)
        for (i in u - 1 downTo 0) { out[i] = j; if (i > 0) j = from[i][j] }
        return out
    }
}
