package com.jarvis.assistant.call.incoming

import java.util.Locale

/**
 * Pure-JVM detector for explicit user requests asking Jarvis to call them when a task finishes
 * ("kaam ho jaye to call karna", "mujhe call karke batana", "call me when done").
 */
object CallRequestDetector {

    private val PATTERNS = listOf(
        Regex("\\b(?:kaam|task|build|website|game|app|video|pdf|report)\\s+(?:ho\\s*jaye|complete|finish|ready|ban\\s*jaye)\\s+(?:to|par|pe)?\\s*(?:mujhe\\s*)?call\\s*(?:karna|kar\\s*dena|karo|lagana|karke\\s*batana)?\\b"),
        Regex("\\bmujhe\\s+call\\s+(?:karke\\s*batana|kar\\s*dena|karna)\\b"),
        Regex("\\bcall\\s+(?:karke\\s+batana|me\\s+when\\s+(?:it(?:'s|\\s+is)\\s+)?(?:done|ready|finished|complete))\\b"),
        Regex("\\b(?:jab\\s+ho\\s+jaye|finish\\s+hone\\s+par|ready\\s+hone\\s+par)\\s+(?:mujhe\\s*)?call\\b"),
        Regex("\\b(?:ring|notify\\s+by\\s+call)\\s+(?:me\\s+)?when\\s+(?:done|ready|finished)\\b"),
        Regex("कॉल\\s*(?:करना|कर\\s*देना|करके\\s*बताना)")
    )

    private val NEGATIONS = listOf("call mat", "don't call", "dont call", "no call", "call nahi", "call nahin")

    fun requestsCallWhenDone(userPrompt: String): Boolean {
        val text = userPrompt.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return false
        if (NEGATIONS.any { text.contains(it) }) return false
        return PATTERNS.any { it.containsMatchIn(text) }
    }
}
