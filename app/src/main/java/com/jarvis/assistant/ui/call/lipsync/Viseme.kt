package com.jarvis.assistant.ui.call.lipsync

/**
 * Exact 10 visemes from `animations/animation-spec.json`.
 * Parameters are normalized 0..1 (`open`, `width`, `round`, `teeth`, `tongue`).
 */
enum class Viseme(
    val open: Float,
    val width: Float,
    val round: Float,
    val teeth: Float = 0f,
    val tongue: Float = 0f
) {
    SILENCE(0.05f, 0.45f, 0.10f),
    AA(1.00f, 0.65f, 0.15f),
    EE(0.35f, 1.00f, 0.00f),
    OO(0.55f, 0.25f, 1.00f),
    MBP(0.00f, 0.55f, 0.10f),
    FV(0.18f, 0.80f, 0.00f, teeth = 1.0f),
    SZ(0.22f, 0.85f, 0.00f, teeth = 0.7f),
    TH(0.30f, 0.70f, 0.00f, tongue = 1.0f),
    RL(0.45f, 0.50f, 0.35f),
    KG(0.50f, 0.60f, 0.10f)
}

/** Timed viseme cue used by [LipSyncEngine]'s scheduler queue. */
data class TimedViseme(val viseme: Viseme, val durationMs: Long)

/**
 * Converts Hinglish, English, and Devanagari Hindi text into viseme sequences with
 * natural timing (110ms/phoneme, 95ms spaces, 220ms punctuation pauses).
 */
object PhonemeMapper {

    // Hindi digraphs checked before single letters (exact pack mapping).
    private val digraphs = listOf(
        "kh" to Viseme.KG,
        "gh" to Viseme.KG,
        "bh" to Viseme.MBP,
        "ph" to Viseme.FV,
        "dh" to Viseme.TH,
        "jh" to Viseme.SZ,
        "ch" to Viseme.SZ,
        "sh" to Viseme.SZ,
        "aa" to Viseme.AA,
        "ee" to Viseme.EE,
        "oo" to Viseme.OO,
        "ai" to Viseme.AA,
        "au" to Viseme.OO,
        "ng" to Viseme.KG
    )

    fun wordToVisemes(word: String): List<Viseme> {
        val w = word.lowercase().trim()
        if (w.isEmpty()) return listOf(Viseme.SILENCE)
        val out = ArrayList<Viseme>(w.length)
        var i = 0
        while (i < w.length) {
            if (i + 1 < w.length) {
                val two = w.substring(i, i + 2)
                val dg = digraphs.firstOrNull { it.first == two }
                if (dg != null) {
                    out.add(dg.second)
                    i += 2
                    continue
                }
            }
            out.add(mapChar(w[i]))
            i++
        }
        return out.ifEmpty { listOf(Viseme.SILENCE) }
    }

    /** Produces a timed viseme sequence for a full phrase or word with natural pauses. */
    fun textToTimedSequence(text: String): List<TimedViseme> {
        if (text.isBlank()) return listOf(TimedViseme(Viseme.SILENCE, CallAnimationSpec.SPACE_PAUSE_MS))
        val result = ArrayList<TimedViseme>(text.length)
        val wordBuf = StringBuilder()

        fun flushWord() {
            if (wordBuf.isEmpty()) return
            val visemes = wordToVisemes(wordBuf.toString())
            wordBuf.setLength(0)
            for (v in visemes) {
                // Skip back-to-back duplicates to stay smooth and below 14Hz jitter.
                if (result.lastOrNull()?.viseme == v && v != Viseme.SILENCE) continue
                result.add(TimedViseme(v, CallAnimationSpec.PHONEME_STEP_MS))
            }
        }

        for (ch in text) {
            when {
                ch.isWhitespace() -> {
                    flushWord()
                    result.add(TimedViseme(Viseme.SILENCE, CallAnimationSpec.SPACE_PAUSE_MS))
                }
                ch == '.' || ch == ',' || ch == '!' || ch == '?' || ch == '।' || ch == ';' || ch == ':' -> {
                    flushWord()
                    result.add(TimedViseme(Viseme.SILENCE, CallAnimationSpec.PUNCTUATION_PAUSE_MS))
                }
                ch.isLetter() || ch in '\u0900'..'\u097F' -> wordBuf.append(ch)
                else -> Unit
            }
        }
        flushWord()
        return result.ifEmpty { listOf(TimedViseme(Viseme.SILENCE, CallAnimationSpec.SPACE_PAUSE_MS)) }
    }

    private fun mapChar(ch: Char): Viseme = when (ch) {
        // Latin letters
        'a' -> Viseme.AA
        'e', 'i', 'y' -> Viseme.EE
        'o', 'u', 'w' -> Viseme.OO
        'm', 'b', 'p' -> Viseme.MBP
        'f', 'v' -> Viseme.FV
        's', 'z', 'j', 'c' -> Viseme.SZ
        't', 'd', 'n' -> Viseme.TH
        'r', 'l' -> Viseme.RL
        'k', 'g', 'h', 'q', 'x' -> Viseme.KG
        // Devanagari Hindi vowels & matras
        'अ', 'आ', 'ा', 'ऐ', 'ै' -> Viseme.AA
        'इ', 'ई', 'ि', 'ी', 'ए', 'े', 'य' -> Viseme.EE
        'उ', 'ऊ', 'ु', 'ू', 'ओ', 'औ', 'ो', 'ौ', 'व' -> Viseme.OO
        // Devanagari consonants
        'म', 'ब', 'भ', 'प', 'फ' -> Viseme.MBP
        'स', 'श', 'ष', 'च', 'छ', 'ज', 'झ' -> Viseme.SZ
        '\u093C' -> Viseme.SILENCE // Devanagari nukta modifier
        'त', 'थ', 'द', 'ध', 'न', 'ट', 'ठ', 'ड', 'ढ', 'ण' -> Viseme.TH
        'र', 'ल', 'ळ' -> Viseme.RL
        'क', 'ख', 'ग', 'घ', 'ङ', 'ह' -> Viseme.KG
        else -> Viseme.SILENCE
    }
}
