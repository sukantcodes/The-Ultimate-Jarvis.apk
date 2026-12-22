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
    private const val VISION_NAMES = "vision|vij+an|vish+an|विज़न|विजन"
    private const val EDITH_NAMES = "e\\.?d\\.?i\\.?t\\.?h\\.?|edith|edis|idith|ईडिथ|एडिथ|इडिथ"
    private const val ARES_NAMES = "ares|aress|air+e?s|एरेस|अरेस"
    private const val FRIDAY_NAMES = "friday|fryday|फ्राइडे|फ्राईडे"
    private const val K2_NAMES = "k[\\s-]?2|k[\\s-]?two|kay[\\s-]?two|के[\\s-]?2|के[\\s-]?टू"
    private const val HAL_NAMES = "hal(?:[\\s-]?9000)?|हॉल\\s*9000|हाल\\s*9000|हॉल"
    private const val VENOM_NAMES = "venom|venum|वेनम|वीनम|वेनॉम"

    private const val CMD_GREETINGS = "hey|hi|hello|ok|okay|wake up|suno|sunno|sunao|sun|हे|हेलो|हैलो|सुनो|सुन"

    private val wakePrefix = Regex(
        "^(?:(?:hey|hi|hello|ok|okay|suno|sunno|sunao|sun|सुनो|सुन)\\s+)?(?:$JARVIS_NAMES)(?:[,.!?;:।]|\\s|$)",
        RegexOption.IGNORE_CASE
    )

    /** Kyraa is called with a greeting in front: "hey kyraa", "hello kyraa". Her bare name is not a wake word. */
    private val kyraaPrefix = Regex(
        "^(?:$CMD_GREETINGS)\\s+(?:$KYRAA_NAMES)(?:[,.!?;:।]|\\s|$)",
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
        "^(?:$CMD_GREETINGS)\\s+(?:$ULTRON_NAMES)(?:[,.!?;:।]|\\s|$)",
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

    private val identityCmdPrefixes = listOf(
        WakeTarget.VISION to Regex("^(?:$CMD_GREETINGS)\\s+(?:$VISION_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        WakeTarget.EDITH to Regex("^(?:$CMD_GREETINGS)\\s+(?:$EDITH_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        WakeTarget.ARES to Regex("^(?:$CMD_GREETINGS)\\s+(?:$ARES_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        WakeTarget.FRIDAY to Regex("^(?:$CMD_GREETINGS)\\s+(?:$FRIDAY_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        WakeTarget.K2 to Regex("^(?:$CMD_GREETINGS)\\s+(?:$K2_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        WakeTarget.HAL to Regex("^(?:$CMD_GREETINGS)\\s+(?:$HAL_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        WakeTarget.VENOM to Regex("^(?:$CMD_GREETINGS)\\s+(?:$VENOM_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE)
    )

    private val identityStandbyPrefixes = listOf(
        Regex("^(?:$STANDBY_GREETINGS)\\s+(?:$VISION_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        Regex("^(?:$STANDBY_GREETINGS)\\s+(?:$EDITH_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        Regex("^(?:$STANDBY_GREETINGS)\\s+(?:$ARES_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        Regex("^(?:$STANDBY_GREETINGS)\\s+(?:$FRIDAY_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        Regex("^(?:$STANDBY_GREETINGS)\\s+(?:$K2_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        Regex("^(?:$STANDBY_GREETINGS)\\s+(?:$HAL_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE),
        Regex("^(?:$STANDBY_GREETINGS)\\s+(?:$VENOM_NAMES)(?:[,.!?;:।]|\\s|$)", RegexOption.IGNORE_CASE)
    )

    /** True only for "hey / hello / suno" followed by a known AI identity at the start of the utterance. */
    fun hasStandbyWakePrefix(text: String): Boolean {
        val t = normalize(text)
        return standbyJarvisPrefix.containsMatchIn(t) ||
            standbyKyraaPrefix.containsMatchIn(t) ||
            standbyUltronPrefix.containsMatchIn(t) ||
            identityStandbyPrefixes.any { it.containsMatchIn(t) }
    }

    /** Who is being called at the start of an utterance. */
    enum class WakeTarget { JARVIS, KYRAA, ULTRON, VISION, EDITH, ARES, FRIDAY, K2, HAL, VENOM }

    fun wakeTarget(text: String): WakeTarget? {
        val t = normalize(text)
        return when {
            wakePrefix.containsMatchIn(t) -> WakeTarget.JARVIS
            kyraaPrefix.containsMatchIn(t) -> WakeTarget.KYRAA
            ultronPrefix.containsMatchIn(t) -> WakeTarget.ULTRON
            else -> identityCmdPrefixes.firstOrNull { it.second.containsMatchIn(t) }?.first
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
            kyraaPrefix.containsMatchIn(t) -> kyraaPrefix
            else -> identityCmdPrefixes.firstOrNull { it.second.containsMatchIn(t) }?.second ?: kyraaPrefix
        }
        return t.replaceFirst(regex, "").trim().trimStart(',', ':', ';', '-', ' ')
    }

    fun isWakeOnly(text: String): Boolean = hasWakePrefix(text) && stripWakePrefix(text).isBlank()

    /** True for a direct wake-prefixed request, or a caller-supplied one-shot wake token. */
    fun isAuthorized(text: String, oneShotWakeToken: Boolean = false): Boolean =
        hasWakePrefix(text) || oneShotWakeToken
}
