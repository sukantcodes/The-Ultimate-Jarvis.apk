package com.jarvis.assistant.audio

/**
 * Constrained offline wake phrases used with the bundled Vosk acoustic model.
 *
 * This is grammar-based wake detection, not a separately trained neural wake-word model.
 * Keeping the grammar and final-result validation in one place prevents them drifting apart.
 */
object JarvisWakeWordGrammar {
    val phrases: Set<String> = linkedSetOf(
        "jarvis",
        "hey jarvis",
        "hi jarvis",
        "hello jarvis",
        "ok jarvis",
        "okay jarvis",
        "wake up jarvis",
        "sun jarvis",
        "suno jarvis",
        "jarvis jarvis"
    )

    /**
     * JSON grammar consumed by Vosk's Recognizer constructor.
     *
     * "[unk]" must stay in the list. Without it Vosk has to map every sound (video dialogue, music, room noise)
     * onto one of the wake phrases, which is what made Jarvis wake up on its own. With it, anything that is not a
     * wake phrase decodes as "[unk]" and is ignored.
     */
    const val VOSK_JSON = """["jarvis","hey jarvis","hi jarvis","hello jarvis","ok jarvis","okay jarvis","wake up jarvis","sun jarvis","suno jarvis","jarvis jarvis","[unk]"]"""

    /** Token Vosk emits for audio that is not part of the grammar. */
    const val UNKNOWN_TOKEN = "[unk]"

    fun normalize(words: Iterable<String>): String =
        words.map { it.trim().lowercase(java.util.Locale.ROOT) }
            .filter { it.isNotEmpty() && it != "[unk]" }
            .joinToString(" ")

    /** Strict final phrase validation: do not wake on a sentence merely containing a phrase. */
    fun isValidFinalPhrase(phrase: String): Boolean =
        normalize(phrase.split(Regex("\\s+"))) in phrases
}
