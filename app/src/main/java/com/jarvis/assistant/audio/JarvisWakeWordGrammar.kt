package com.jarvis.assistant.audio

/**
 * Constrained offline wake phrases used with the bundled Vosk acoustic model.
 *
 * This is grammar-based wake detection, not a separately trained neural wake-word model.
 * Keeping the grammar and final-result validation in one place prevents them drifting apart.
 */
object JarvisWakeWordGrammar {
    /**
     * Only "hey", "hello" and "suno" wake a sleeping assistant. A bare "Jarvis", "ok", "okay", "hi" and "sun" are far too
     * common in ordinary speech (a classroom, a family room) and were waking Jarvis by themselves.
     */
    private val standbyGreetings = listOf("hey", "hello", "suno")

    private val jarvisPhrases = standbyGreetings.map { "$it jarvis" }

    /**
     * Kyraa's name as the offline model may hear it. The model has no entry for the spelling "Kyraa", so the grammar lists the
     * words it does know that sound like it; every one of them means Kyraa. Kyraa is woken only with a greeting in front
     * ("hey kyraa", "hello kyraa"), never by the bare name, because "Kira" or "Kiara" is an ordinary name in everyday speech.
     */
    val kyraaNames: Set<String> = linkedSetOf("kyraa", "kyra", "kira", "kiara", "keira", "kyara", "kaira")

    /**
     * Kyraa is said "kai-raa", which the offline model hears as two words. Only words that are surely in its vocabulary are used
     * here, and the tokens are never wake words on their own ("kai" is an ordinary name); they only count after a greeting.
     */
    private val kyraaSpacedNames = listOf("kai ra", "kai rah", "kay ra", "kay rah")

    val kyraaSpacedTokens: Set<String> = kyraaSpacedNames.flatMap { it.split(" ") }.toCollection(linkedSetOf())

    fun isKyraaWord(word: String): Boolean = word in kyraaNames || word in kyraaSpacedTokens

    val ultronNames: Set<String> = linkedSetOf("ultron", "altron", "ultran")

    fun isUltronWord(word: String): Boolean = word in ultronNames

    val jarvisNames: Set<String> = linkedSetOf("jarvis", "jervis", "jarvish", "jarwis")

    val kyraaPhrases: Set<String> = standbyGreetings.flatMap { g -> (kyraaNames + kyraaSpacedNames).map { "$g $it" } }.toCollection(linkedSetOf())

    val ultronPhrases: Set<String> = standbyGreetings.flatMap { g -> ultronNames.map { "$g $it" } }.toCollection(linkedSetOf())

    val phrases: Set<String> = (jarvisPhrases + kyraaPhrases + ultronPhrases).toCollection(linkedSetOf())

    /** Every word that is a name being called (Jarvis or Kyraa), used to read the recognizer's confidence for the name. */
    val nameWords: Set<String> = jarvisNames + kyraaNames + kyraaSpacedTokens + ultronNames

    /**
     * JSON grammar consumed by Vosk's Recognizer constructor.
     *
     * "[unk]" must stay in the list. Without it Vosk has to map every sound (video dialogue, music, room noise)
     * onto one of the wake phrases, which is what made Jarvis wake up on its own. With it, anything that is not a
     * wake phrase decodes as "[unk]" and is ignored.
     */
    val VOSK_JSON: String = (phrases + UNKNOWN_TOKEN).joinToString(prefix = "[", postfix = "]", separator = ",") { "\"$it\"" }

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
