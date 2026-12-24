package com.jarvis.assistant.video.voice

import java.util.Locale

/**
 * Pure-JVM helper for Hindi / Hinglish / English detection, safe Roman Hinglish transliteration
 * (used only when an external Hindi STT returns Devanagari and no LLM polish is available),
 * and hard script-size guards.
 */
object HinglishScriptHelper {

    /** Supports 2000+ character scripts cleanly while capping pathological runaway pastes. */
    const val MAX_SCRIPT_CHARS: Int = 4_000

    private val DEVANAGARI_RANGE = '\u0900'..'\u097F'

    private val HINGLISH_MARKERS = setOf(
        "aaj", "aap", "aapka", "aapki", "aapko", "ab", "abhi", "achha", "accha", "agar", "apna",
        "apne", "apni", "aur", "baat", "banao", "bata", "batao", "behtar", "bhai", "bhi", "bol",
        "bolo", "chal", "chalo", "chahiye", "dil", "din", "dost", "doston", "ek", "gaya", "gaye",
        "gayi", "haan", "hai", "hain", "ham", "hum", "hota", "hoti", "hua", "hui", "hun", "hoon",
        "iska", "iski", "isme", "itna", "ja", "jao", "jab", "jeena", "jeet", "jindagi", "jo", "ka",
        "kaam", "kab", "kabhi", "kaha", "kahan", "kaise", "kal", "kar", "karna", "karo", "karta",
        "karti", "kartey", "ke", "kuch", "kyu", "kyun", "kyunki", "ki", "ko", "koi", "kya", "lagta",
        "lekin", "liye", "log", "main", "matlab", "me", "mein", "mera", "mere", "meri", "mil",
        "mujhe", "na", "nahi", "nahin", "namaste", "ne", "paas", "par", "pe", "phir", "pyaar",
        "raha", "rahe", "rahi", "raho", "rakho", "sab", "sabr", "sakta", "sakti", "samajh", "saath",
        "se", "sirf", "soch", "sun", "suno", "tab", "tak", "tera", "tere", "teri", "tha", "the",
        "thi", "thoda", "toh", "tujhe", "tum", "tumhara", "tumhari", "tumhe", "un", "unka", "unki",
        "uska", "uski", "vo", "woh", "waqt", "wala", "wali", "ya", "yaar", "yahi", "yeh", "ye",
        "zindagi", "zyada", "bahut", "duniya", "khush", "dard", "sapna", "sapne", "mehnat", "kaamyab",
        "bharosa", "himmat", "koshish", "suno", "dekho", "likho", "padho", "samay", "jaise", "waise"
    )

    private val CONSONANTS: Map<Char, String> = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'ळ' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        'क़' to "q", 'ख़' to "kh", 'ग़' to "gh", 'ज़' to "z", 'ड़' to "r",
        'ढ़' to "rh", 'फ़' to "f", 'य़' to "y"
    )

    private val INDEPENDENT_VOWELS: Map<Char, String> = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri", 'ए' to "e",
        'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e"
    )

    private val MATRAS: Map<Char, String> = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u",
        'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
        'ॉ' to "o", 'ॅ' to "e"
    )

    private const val VIRAMA = '्'
    private const val NUKTA = '़'
    private const val ANUSVARA = 'ं'
    private const val CHANDRABINDU = 'ँ'
    private const val VISARGA = 'ः'
    private const val DANDA = '।'

    fun containsDevanagari(text: String): Boolean = text.any { it in DEVANAGARI_RANGE }

    /** Returns true when [text] contains Devanagari or recognizable Roman Hinglish vocabulary. */
    fun looksLikeHindiOrHinglish(text: String): Boolean {
        if (text.isBlank()) return false
        if (containsDevanagari(text)) return true
        val tokens = text.lowercase(Locale.ROOT)
            .split(Regex("[^a-z]+"))
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val hits = tokens.count { it in HINGLISH_MARKERS }
        return hits >= 2 || (tokens.size <= 5 && hits >= 1)
    }

    /** True when the user's explicit language hint asks for Hindi/Hinglish (or auto defaults safely to hi-IN friendly STT). */
    fun prefersHindiStt(languageHint: String?, scriptHint: String?): Boolean {
        val hint = languageHint?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (hint.startsWith("hi") || hint.contains("hindi") || hint.contains("hinglish") || hint == "codemix") {
            return true
        }
        if (hint.startsWith("en") && !hint.contains("hinglish")) {
            return scriptHint?.let { looksLikeHindiOrHinglish(it) } == true
        }
        // In auto mode, default to Hindi/Hinglish-capable STT unless script is strictly non-Hindi?
        // Using Hindi/Hinglish cloud STT handles both Hindi AND English code-mixing far better than English-only Vosk.
        return true
    }

    /**
     * Converts Devanagari Hindi words into clean, readable Roman Hinglish while preserving English words,
     * numbers, and punctuation verbatim.
     */
    fun toRomanHinglishIfDevanagari(text: String): String {
        if (!containsDevanagari(text)) return text
        val out = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == DANDA -> {
                    out.append('.')
                    i++
                }
                ch in INDEPENDENT_VOWELS -> {
                    out.append(INDEPENDENT_VOWELS[ch])
                    i++
                }
                ch in CONSONANTS -> {
                    var base = CONSONANTS[ch]!!
                    var nextIdx = i + 1
                    // Handle nukta variants (e.g., ज़ -> z, फ़ -> f, ड़ -> r)
                    if (nextIdx < text.length && text[nextIdx] == NUKTA) {
                        base = when (ch) {
                            'ज' -> "z"
                            'फ' -> "f"
                            'क' -> "q"
                            'ख' -> "kh"
                            'ग' -> "gh"
                            'ड' -> "r"
                            'ढ' -> "rh"
                            else -> base
                        }
                        nextIdx++
                    }
                    val next = text.getOrNull(nextIdx)
                    when {
                        next == VIRAMA -> {
                            out.append(base)
                            i = nextIdx + 1
                        }
                        next != null && next in MATRAS -> {
                            out.append(base).append(MATRAS[next])
                            i = nextIdx + 1
                        }
                        else -> {
                            // Schwa deletion at word end / before whitespace or punctuation
                            val isWordEnd = next == null || next.isWhitespace() ||
                                (next !in DEVANAGARI_RANGE)
                            out.append(base)
                            if (!isWordEnd) out.append('a')
                            i = nextIdx
                        }
                    }
                }
                ch == ANUSVARA || ch == CHANDRABINDU -> {
                    val nextCons = text.getOrNull(i + 1)
                    out.append(if (nextCons == 'प' || nextCons == 'फ' || nextCons == 'ब' || nextCons == 'भ' || nextCons == 'म') 'm' else 'n')
                    i++
                }
                ch == VISARGA -> {
                    out.append('h')
                    i++
                }
                ch == VIRAMA || ch == NUKTA -> {
                    i++
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }
}
