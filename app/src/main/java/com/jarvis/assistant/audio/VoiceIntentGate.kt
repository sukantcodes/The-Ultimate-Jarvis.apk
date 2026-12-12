package com.jarvis.assistant.audio

import java.util.Locale

/**
 * Explicit voice-intent boundary.
 *
 * A transcript is actionable only when the user addresses Jarvis at the start
 * of the utterance. Mentioning "Jarvis" later in a sentence is not activation.
 * A separately detected standby wake phrase may authorize exactly one next
 * utterance; callers must consume that one-shot authorization.
 */
object VoiceIntentGate {
    private const val JARVIS_NAMES = "jarvis|jervis|jarvish|jarwis|जार्विस|जारविस|जारवीस"
    private const val KYRAA_NAMES = "kai[\\s-]?ra+h?|kay[\\s-]?ra+h?|kaa[\\s-]?i?ra+h?|kaera|kyraa|kyra|kira|kiara|keira|kyara|kaira|kiyara|क्यारा|कायरा|कियारा|किआरा|कैरा|काइरा|कीरा|काईरा|कै\\s?रा"
    private const val ULTRON_NAMES = "ultron|ultra+on|altron|ultr+an|ult+r[ao]n|ul+[ie]tra+n|अल्ट्रोन|उल्ट्रोन|अलट्रॉन|उलट्रॉन"

    private val wakePrefix = Regex(
        "^(?:(?:hey|hi|hello|ok|okay|suno|sunno|sunao|sun|सुनो|सुन)\\s+)?(?:$JARVIS_NAMES)(?:[,.!?;:।]|\\s|$)",
        RegexOption.IGNORE_CASE
    )

    /** Kyraa is called with a greeting in front: "hey kyraa", "hello kyraa". Her bare name is not a wake word. */
    private val kyraaPrefix = Regex(
        "^(?:hey|hi|hello|ok|okay|wake up|suno|sunno|sunao|sun|हे|हेलो|हैलो|सुनो|सुन)\\s+(?:$KYRAA_NAMES)(?:[,.!?;:।]|\\s|$)",
        RegexOption.IGNORE_CASE
    )

    /**
     * Greetings that may wake an assistant that is asleep in standby. Deliberately narrower than the prefixes
     * accepted for commands: "ok", "okay", "hi", "sun" and a bare name are common in ordinary speech and in
     * classrooms, so they never wake a sleeping assistant.
     */
    private const val STANDBY_GREETINGS = "hey|hello|suno|sunno|हे|हेलो|हैलो|सुनो"

    private val standbyJarvisPrefix = Regex(
        "^(?:$STANDBY_GREETINGS)\\s+(?:$JARVIS_NAMES)(?:[,.!?;:।]|\\s|$)",
        RegexOption.IGNORE_CASE
    )

    private val ultronPrefix = Regex(
        "^(?:hey|hi|hello|ok|okay|suno|sunno|sunao|sun|हे|हेलो|हैलो|सुनो|सुन)\\s+(?:$ULTRON_NAMES)(?:[,.!?;:।]|\\s|$)",
        RegexOption.IGNORE_CASE
    )

    private val standbyUltronPrefix = Regex(
        "^(?:$STANDBY_GREETINGS)\\s+(?:$ULTRON_NAMES)(?:[,.!?;:।]|\\s|$)",
        RegexOption.IGNORE_CASE
    )

    private val standbyKyraaPrefix = Regex(
        "^(?:$STANDBY_GREETINGS)\\s+(?:$KYRAA_NAMES)(?:[,.!?;:।]|\\s|$)",
        RegexOption.IGNORE_CASE
    )

    /** True only for "hey / hello / suno" followed by Jarvis or Kyraa at the start of the utterance. */
    fun hasStandbyWakePrefix(text: String): Boolean {
        val t = normalize(text)
        return standbyJarvisPrefix.containsMatchIn(t) || standbyKyraaPrefix.containsMatchIn(t) || standbyUltronPrefix.containsMatchIn(t)
    }

    /** Who is being called at the start of an utterance. */
    enum class WakeTarget { JARVIS, KYRAA, ULTRON }

    fun wakeTarget(text: String): WakeTarget? {
        val t = normalize(text)
        return when {
            wakePrefix.containsMatchIn(t) -> WakeTarget.JARVIS
            kyraaPrefix.containsMatchIn(t) -> WakeTarget.KYRAA
            ultronPrefix.containsMatchIn(t) -> WakeTarget.ULTRON
            else -> null
        }
    }

    fun normalize(text: String): String = text
        .replace('’', '\'')
        .trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")

    fun hasWakePrefix(text: String): Boolean = wakeTarget(text) != null

    fun stripWakePrefix(text: String): String {
        val t = normalize(text)
        val regex = when {
            wakePrefix.containsMatchIn(t) -> wakePrefix
            ultronPrefix.containsMatchIn(t) -> ultronPrefix
            else -> kyraaPrefix
        }
        return t.replaceFirst(regex, "").trim().trimStart(',', ':', ';', '-', ' ')
    }

    fun isWakeOnly(text: String): Boolean = hasWakePrefix(text) && stripWakePrefix(text).isBlank()

    /** True for a direct wake-prefixed request, or a caller-supplied one-shot wake token. */
    fun isAuthorized(text: String, oneShotWakeToken: Boolean = false): Boolean =
        hasWakePrefix(text) || oneShotWakeToken
}
