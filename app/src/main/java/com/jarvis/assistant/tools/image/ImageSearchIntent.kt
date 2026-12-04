package com.jarvis.assistant.tools.image

/**
 * Recognises "find / show me N pictures of X" (and "download them") so pictures can be fetched at once, without a
 * model round or a browser. Pure, so it is easy to test.
 */
object ImageSearchIntent {
    data class Request(val topic: String, val count: Int, val download: Boolean)

    const val MAX_COUNT = 30
    private const val DEFAULT_COUNT = 6

    private const val NOUN = "(?:images?|photos?|pictures?|pics?|wallpapers?|photographs?|tasveer(?:ein|on)?|तस्वीर(?:ें|े)?|तस्वीरें|फोटो|फ़ोटो|इमेज|ছবি)"
    private val noun = Regex("(?i)(?<![\\p{L}\\p{M}])$NOUN(?![\\p{L}\\p{M}])")
    private val findVerb = Regex("(?i)\\b(find|search|show|give|get|fetch|bring|send|need|want|collect|download|dikhao|dikha|dhoondo|dhundo|khojo|bhejo|chahiye|do)\\b|दिखा|ढूं|खोज|चाहिए|भेज|দেখাও|খুঁজে|দাও|চাই")
    private val makeVerb = Regex("(?i)\\b(create|generate|make|banao|bana)\\b|बनाओ|বানাও|তৈরি")
    private val other = Regex("(?i)\\b(pdf|pptx?|power ?point|presentation|slides?|docx?|document|report|excel|spreadsheet|website|web ?page|app|code|html|game|folder|gallery|screenshot|my (?:photos?|pictures?|images?)|camera|whatsapp)\\b")
    private val question = Regex("(?i)^\\s*(what|who|why|how|where|when|which|is|are|can you tell|explain|describe)\\b")
    private val download = Regex("(?i)\\b(download|save)\\b|डाउनलोड|सेव|ডাউনলোড|সেভ")
    private val downloadThem = Regex("(?i)^\\s*(?:please\\s+|ok(?:ay)?\\s+|now\\s+)?(?:download|save)\\s+(?:all\\s+)?(?:them|these|those|it|all|(?:the|these|those|all)\\s+(?:\\w+\\s+)?$NOUN)(?:\\s+(?:all|to|in|into)\\b[\\w\\s]*)?[.!]*\\s*$|^\\s*(?:inhe|inko|sabko|in sab ko)\\s+(?:download|save)\\s*(?:karo|kar do|kardo)?\\s*$")

    private val numbers = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9,
        "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30,
        "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "paanch" to 5, "panch" to 5, "chhe" to 6, "saat" to 7, "aath" to 8, "nau" to 9, "das" to 10
    )

    private val filler = Regex(
        "(?i)(?<![\\p{L}\\p{M}])(please|pls|jarvis|hey|ok|okay|can|could|you|i|me|my|us|the|a|an|some|few|of|on|about|for|related|to|regarding|topic|with|and|then|also|now|them|these|it|" +
            "find|search|show|give|get|fetch|bring|send|need|want|collect|download|save|create|generate|make|directly|phone|storage|gallery|in|into|chat|chatbox|here|" +
            "mujhe|muje|ka|ki|ke|ko|karo|kar|do|dikhao|dikha|banao|bana|dhoondo|dhundo|khojo|bhejo|chahiye|wala|wali|new|high|quality|hd)(?![\\p{L}\\p{M}])|" +
            "मुझे|की|के|का|दिखाओ|दिखाइए|ढूंढो|खोजो|चाहिए|भेजो|दो|করে|আমাকে|দেখাও|দাও|এর"
    )

    fun isDownloadPrevious(text: String): Boolean = downloadThem.containsMatchIn(text.trim())

    fun parse(text: String): Request? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 300 || question.containsMatchIn(t) || isDownloadPrevious(t)) return null
        if (!noun.containsMatchIn(t) || other.containsMatchIn(t)) return null
        val finds = findVerb.containsMatchIn(t)
        val makes = makeVerb.containsMatchIn(t)
        if (!finds && !makes) return null
        val lower = t.lowercase()
        val digit = Regex("(?<![\\p{L}\\d])(\\d{1,3})(?![\\p{L}\\d])").find(lower)
        val word = Regex("(?<![\\p{L}])(${numbers.keys.joinToString("|")})(?![\\p{L}])(?=\\s+(?:[\\p{L}]+\\s+){0,3}?$NOUN)").find(lower)
        val explicit = digit?.groupValues?.get(1)?.toIntOrNull() ?: word?.let { numbers[it.groupValues[1]] }
        // "create / generate one picture" stays with the picture maker; several of them are collected from the web.
        if (makes && (explicit == null || explicit < 2)) return null
        val plural = Regex("(?i)\\b(images|photos|pictures|pics|wallpapers|photographs|tasveerein)\\b|तस्वीरें").containsMatchIn(t)
        val count = (explicit ?: if (plural) DEFAULT_COUNT else 1).coerceIn(1, MAX_COUNT)
        var rest = lower
        digit?.let { rest = rest.replaceFirst(it.value, " ") }
        word?.let { rest = rest.replaceFirst(Regex("(?<![\\p{L}])${it.groupValues[1]}(?![\\p{L}])"), " ") }
        rest = noun.replace(rest, " ")
        val topic = filler.replace(rest, " ").replace(Regex("[^\\p{L}\\p{M}\\p{N}' -]"), " ").replace(Regex("\\s+"), " ").trim(' ', '-', '\'')
        if (topic.length < 2) return null
        return Request(topic, count, download.containsMatchIn(t))
    }
}
