package com.jarvis.assistant.ui.chat

import java.util.Locale

/**
 * Picks the emoji Jarvis reacts with on a short, conversational user message
 * (English and Hinglish). Long messages and plain requests get no reaction, so
 * a reaction always means something. Deterministic: the same text always gets
 * the same reaction, so a re-bind never changes it.
 */
object MessageReactions {

    private const val MAX_LENGTH = 90

    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("\\b(thanks|thank you|thankyou|thx|shukriya|dhanyavad|dhanyawad)\\b") to "\u2764\uFE0F",
        Regex("\\b(congrats|congratulations|badhai|mubarak)\\b") to "\uD83C\uDF89",
        Regex("\\b(love you|love it|i love)\\b") to "\u2764\uFE0F",
        Regex("\\b(awesome|amazing|great job|good job|well done|superb|mast|badhiya|zabardast|fantastic|perfect|excellent|nice work)\\b") to "\uD83D\uDD25",
        Regex("\\b(lol|lmao|haha+|hehe+)\\b|\uD83D\uDE02|\uD83E\uDD23") to "\uD83D\uDE02",
        Regex("\\b(sorry|maaf|my bad)\\b") to "\uD83E\uDD17",
        Regex("\\b(good morning|suprabhat)\\b") to "\u2600\uFE0F",
        Regex("\\b(good night|shubh ratri)\\b") to "\uD83C\uDF19",
        Regex("\\b(bye|goodbye|see you|alvida|tata)\\b") to "\uD83D\uDC4B",
        Regex("\\b(hello|hi+|hey+|heya|hola|namaste|namaskar|kaise ho|kya haal)\\b") to "\uD83D\uDC4B"
    )

    /** The reaction emoji for [text], or null when the message should get none. */
    fun pick(text: String): String? {
        val t = text.trim().lowercase(Locale.ROOT)
        if (t.isEmpty() || t.length > MAX_LENGTH) return null
        return rules.firstOrNull { it.first.containsMatchIn(t) }?.second
    }
}
