package com.jarvis.assistant.study.coding

import java.util.Locale

/** Chooses the language JARVIS teaches in: an explicit request wins, then the script/words the student wrote, then the Study Board setting. */
object ExplanationLanguage {

    const val ENGLISH = "English"
    const val HINDI = "Hindi"
    const val HINGLISH = "Hinglish"

    private val NAMES = listOf(
        "English", "Hindi", "Hinglish", "Bengali", "Marathi", "Gujarati", "Tamil", "Telugu", "Kannada", "Malayalam",
        "Punjabi", "Urdu", "Odia", "Assamese", "Nepali", "Spanish", "French", "German", "Portuguese", "Arabic",
        "Indonesian", "Japanese", "Korean", "Chinese"
    )

    private val EXPLICIT: Regex = Regex(
        "\\b(?:in|into)\\s+(" + NAMES.joinToString("|") { it.lowercase(Locale.ROOT) } + ")\\b|\\b(" +
            NAMES.joinToString("|") { it.lowercase(Locale.ROOT) } + ")\\s+(?:me|mein|main|mai|mei|language|medium)\\b"
    )

    /** Roman-script Hindi words. One strong word, or two ordinary ones, marks the message as Hinglish. */
    private val STRONG = setOf(
        "samjhao", "samjhaiye", "samjhana", "samjha", "sikhao", "sikhaiye", "batao", "bataiye", "dikhao", "dikhaiye",
        "kaise", "kyun", "kyu", "mujhe", "mereko", "mujhko", "likho", "banao", "karke", "kijiye", "chahiye", "nahi", "nahin", "bhai", "yaar"
    )
    private val ORDINARY = setOf(
        "kya", "hai", "hain", "ka", "ki", "ke", "ko", "mein", "se", "aur", "ye", "yeh", "wo", "woh", "kar", "karo",
        "karna", "wala", "wali", "liye", "toh", "bahut", "thoda", "sab", "kuch", "iska", "uska", "apna", "mera", "meri"
    )

    fun detect(request: String, preferred: String = "Auto"): String {
        val pref = preferred.trim()
        if (pref.isNotEmpty() && !pref.equals("auto", ignoreCase = true)) return canonical(pref)
        val t = request.lowercase(Locale.ROOT)
        EXPLICIT.find(t)?.let { m -> (m.groups[1]?.value ?: m.groups[2]?.value)?.let { return canonical(it) } }
        scriptLanguage(request)?.let { return it }
        val words = t.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        val strong = words.count { it in STRONG }
        val ordinary = words.count { it in ORDINARY }
        if (strong >= 1 || ordinary >= 3) return HINGLISH
        return ENGLISH
    }

    /**
     * The language to force for one lesson, or null to keep the Study Board setting. Only applies while the setting is Auto: a Hindi,
     * Hinglish or other non-English request is then taught in that language even if the model would have guessed English.
     */
    fun forLesson(preferred: String, text: String): String? {
        if (preferred.isNotBlank() && !preferred.equals("auto", ignoreCase = true)) return null
        val d = detect(text, "Auto")
        return if (isEnglish(d)) null else d
    }

    fun isEnglish(language: String): Boolean = language.equals(ENGLISH, ignoreCase = true)

    fun canonical(name: String): String =
        NAMES.firstOrNull { it.equals(name.trim(), ignoreCase = true) } ?: name.trim().replaceFirstChar { it.uppercase(Locale.ROOT) }

    /** Locale handed to the voice engine; the language hint (the name itself) does the real work for cloud voices. */
    fun localeFor(language: String): Locale = when (language.lowercase(Locale.ROOT)) {
        "hindi", "marathi", "nepali" -> Locale("hi", "IN")
        "hinglish" -> Locale("en", "IN")
        "bengali" -> Locale("bn", "IN")
        "gujarati" -> Locale("gu", "IN")
        "tamil" -> Locale("ta", "IN")
        "telugu" -> Locale("te", "IN")
        "kannada" -> Locale("kn", "IN")
        "malayalam" -> Locale("ml", "IN")
        "punjabi" -> Locale("pa", "IN")
        "urdu" -> Locale("ur", "IN")
        "spanish" -> Locale("es")
        "french" -> Locale.FRENCH
        "german" -> Locale.GERMAN
        "japanese" -> Locale.JAPANESE
        "korean" -> Locale.KOREAN
        "chinese" -> Locale.CHINESE
        "arabic" -> Locale("ar")
        else -> Locale.ENGLISH
    }

    /** Speech recognition tag for the student's spoken answers. */
    fun recognitionTag(language: String): String = localeFor(language).toLanguageTag().let { if (it == "und") "en-IN" else it }

    private fun scriptLanguage(text: String): String? {
        for (ch in text) {
            val c = ch.code
            return when (c) {
                in 0x0900..0x097F -> HINDI
                in 0x0980..0x09FF -> "Bengali"
                in 0x0A00..0x0A7F -> "Punjabi"
                in 0x0A80..0x0AFF -> "Gujarati"
                in 0x0B00..0x0B7F -> "Odia"
                in 0x0B80..0x0BFF -> "Tamil"
                in 0x0C00..0x0C7F -> "Telugu"
                in 0x0C80..0x0CFF -> "Kannada"
                in 0x0D00..0x0D7F -> "Malayalam"
                in 0x0600..0x06FF -> "Urdu"
                in 0x3040..0x30FF -> "Japanese"
                in 0xAC00..0xD7AF -> "Korean"
                in 0x4E00..0x9FFF -> "Chinese"
                else -> continue
            }
        }
        return null
    }
}

/** Lets Hindi (Devanagari) and Hinglish coding requests reach the English-only intent scoring by appending the English meaning of known words. */
object MultilingualHints {

    private val MAP: List<Pair<String, String>> = listOf(
        // languages (longer keys first so "javascript" is consumed before "java")
        "जावास्क्रिप्ट" to "javascript", "पायथन" to "python", "पाइथन" to "python", "जावा" to "java", "कोटलिन" to "kotlin",
        "एचटीएमएल" to "html", "सीएसएस" to "css", "एसक्यूएल" to "sql", "टाइपस्क्रिप्ट" to "typescript",
        // actions
        "समझाइए" to "explain", "समझाओ" to "explain", "समझा" to "explain", "सिखाइए" to "teach", "सिखाओ" to "teach", "सीखना" to "learn", "सीखो" to "learn",
        "बताइए" to "explain", "बताओ" to "explain", "दिखाओ" to "show", "लिखो" to "write", "लिखना" to "write", "बनाओ" to "create",
        // concepts
        "फ़ंक्शन" to "function", "फंक्शन" to "function", "लूप" to "loop", "रिकर्शन" to "recursion", "रिकर्जन" to "recursion",
        "कोड" to "code", "प्रोग्राम" to "program", "क्लास" to "class", "ऐरे" to "array", "एरे" to "array", "वेरिएबल" to "variable",
        "एल्गोरिदम" to "algorithm", "एल्गोरिथ्म" to "algorithm", "स्ट्रिंग" to "string", "लिस्ट" to "list", "डिक्शनरी" to "dictionary"
    ).sortedByDescending { it.first.length }

    private val ROMAN: Map<String, String> = mapOf(
        "samjhao" to "explain", "samjhaiye" to "explain", "samjha" to "explain", "samjhana" to "explain", "samjhado" to "explain",
        "sikhao" to "teach", "sikhaiye" to "teach", "sikha" to "teach", "sikhana" to "teach", "sikhado" to "teach",
        "batao" to "explain", "bataiye" to "explain", "dikhao" to "show", "dikhaiye" to "show", "likho" to "write", "likhna" to "write",
        "banao" to "create", "banaiye" to "create"
    )

    private val TEXT_ONLY_PHRASES = listOf(
        "sirf text", "sirf words", "bina editor", "bina code editor", "editor mat", "केवल टेक्स्ट", "बिना एडिटर", "सिर्फ टेक्स्ट"
    )

    /** Returns [text] plus appended English equivalents, never removing anything the original matched on. */
    fun normalize(text: String): String {
        var rest = text
        val extra = StringBuilder()
        for ((key, english) in MAP) {
            if (rest.contains(key)) { extra.append(' ').append(english); rest = rest.replace(key, " ") }
        }
        val words = text.split(Regex("[\\s,.;:!?()\"'।]+"))
        for (w in words) ROMAN[w]?.let { extra.append(' ').append(it) }
        if (TEXT_ONLY_PHRASES.any { text.contains(it) }) extra.append(" text only")
        return if (extra.isEmpty()) text else text + extra
    }
}
