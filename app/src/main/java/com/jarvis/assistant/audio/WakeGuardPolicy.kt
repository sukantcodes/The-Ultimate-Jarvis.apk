package com.jarvis.assistant.audio

/**
 * Pure decision rules that stop the standby wake word from firing on anything that is not the owner
 * calling "Hey / Hello / Suno Jarvis" or "Hey / Hello / Suno Kyraa": classroom speech, family
 * conversation, video dialogue, music, room noise.
 *
 * It is deliberately free of Android classes so it can be unit tested on the JVM. The services feed it
 * what the recognizer heard and whether other apps are playing audio.
 *
 * A wake call must pass every one of these checks:
 *  1. Nothing the recognizer could not match ("[unk]") may come before the wake phrase. Speech that
 *     leads into the name is a sentence, not a call.
 *  2. The call is short and isolated: a few words spoken in under about three seconds.
 *  3. Every word, and the name especially, is recognised with high confidence. A single doubtful word
 *     is enough to reject.
 *  4. Kyraa is held to a stricter bar than Jarvis, because waking her by mistake in front of family is
 *     worse than missing a call.
 *  5. While other apps play audio the speaker output reaches the microphone, so only a clean, isolated,
 *     very confident wake phrase is accepted.
 */
object WakeGuardPolicy {
    // Jarvis
    const val JARVIS_NAME_CONFIDENCE = 0.80
    const val JARVIS_AVERAGE_CONFIDENCE = 0.75
    const val JARVIS_MIN_WORD_CONFIDENCE = 0.60
    const val JARVIS_MAX_SECONDS = 2.6
    const val JARVIS_MAX_TRAILING_UNKNOWN = 2

    // Kyraa (stricter)
    const val KYRAA_NAME_CONFIDENCE = 0.85
    const val KYRAA_AVERAGE_CONFIDENCE = 0.80
    const val KYRAA_MIN_WORD_CONFIDENCE = 0.70
    const val KYRAA_MAX_SECONDS = 3.0
    const val KYRAA_MAX_TRAILING_UNKNOWN = 1

    // Another app is playing audio
    const val MEDIA_NAME_CONFIDENCE = 0.92
    const val MEDIA_AVERAGE_CONFIDENCE = 0.88
    const val MEDIA_MIN_WORD_CONFIDENCE = 0.80
    const val MEDIA_MAX_WORDS = 3

    // Bare "Jarvis" (enabled by default in WakeAudioPipeline, held to stricter confidence & timing checks)
    const val BARE_JARVIS_NAME_CONFIDENCE = 0.88
    const val BARE_JARVIS_MEDIA_CONFIDENCE = 0.94
    const val BARE_JARVIS_MAX_SECONDS = 1.40

    /** A real call lasts at least this long; shorter blips are clicks and noise. */
    const val MIN_SECONDS = 0.30

    enum class Verdict {
        ACCEPT,
        REJECT_LOW_CONFIDENCE,
        REJECT_LEADING_NOISE,
        REJECT_TOO_MUCH_NOISE,
        REJECT_BAD_TIMING,
        REJECT_NOT_A_WAKE_PHRASE,
        REJECT_MEDIA_PLAYING
    }

    data class Heard(
        /** Recognized words, with "[unk]" already removed. */
        val words: List<String>,
        /** Confidence of the name word (Jarvis or Kyraa). */
        val nameConfidence: Double,
        val averageConfidence: Double,
        /** Lowest confidence among the recognized words. */
        val minWordConfidence: Double,
        /** Seconds from the start of the first word to the end of the last word. */
        val durationSeconds: Double,
        /** "[unk]" tokens that came before the first recognized word. */
        val leadingUnknownCount: Int,
        /** All "[unk]" tokens in the segment, before or after the wake word. */
        val totalUnknownCount: Int,
        /** True when the whole segment is exactly one configured wake phrase. */
        val strictWakePhrase: Boolean,
        /** True when the name that was called is Kyraa. */
        val kyraa: Boolean
    )

    fun evaluate(heard: Heard, mediaPlaying: Boolean, allowBareJarvis: Boolean = false): Verdict {
        if (heard.words.isEmpty()) return Verdict.REJECT_LOW_CONFIDENCE
        if (heard.leadingUnknownCount > 0) return Verdict.REJECT_LEADING_NOISE
        if (!heard.strictWakePhrase) return Verdict.REJECT_NOT_A_WAKE_PHRASE

        val isBareJarvis = heard.words.size == 1 && !heard.kyraa && heard.words[0] in JarvisWakeWordGrammar.jarvisNames
        if (isBareJarvis) {
            if (!allowBareJarvis) return Verdict.REJECT_NOT_A_WAKE_PHRASE
            if (heard.totalUnknownCount > 0) return Verdict.REJECT_TOO_MUCH_NOISE
            if (heard.durationSeconds < MIN_SECONDS || heard.durationSeconds > BARE_JARVIS_MAX_SECONDS) {
                return Verdict.REJECT_BAD_TIMING
            }
            val bar = if (mediaPlaying) BARE_JARVIS_MEDIA_CONFIDENCE else BARE_JARVIS_NAME_CONFIDENCE
            if (heard.nameConfidence < bar || heard.minWordConfidence < bar) {
                return if (mediaPlaying) Verdict.REJECT_MEDIA_PLAYING else Verdict.REJECT_LOW_CONFIDENCE
            }
            return Verdict.ACCEPT
        }

        val maxSeconds = if (heard.kyraa) KYRAA_MAX_SECONDS else JARVIS_MAX_SECONDS
        if (heard.durationSeconds < MIN_SECONDS || heard.durationSeconds > maxSeconds) {
            return Verdict.REJECT_BAD_TIMING
        }

        if (mediaPlaying) {
            if (heard.totalUnknownCount > 0 || heard.words.size > MEDIA_MAX_WORDS) {
                return Verdict.REJECT_MEDIA_PLAYING
            }
            if (heard.nameConfidence < MEDIA_NAME_CONFIDENCE ||
                heard.averageConfidence < MEDIA_AVERAGE_CONFIDENCE ||
                heard.minWordConfidence < MEDIA_MIN_WORD_CONFIDENCE
            ) {
                return Verdict.REJECT_MEDIA_PLAYING
            }
            return Verdict.ACCEPT
        }

        val nameBar = if (heard.kyraa) KYRAA_NAME_CONFIDENCE else JARVIS_NAME_CONFIDENCE
        val averageBar = if (heard.kyraa) KYRAA_AVERAGE_CONFIDENCE else JARVIS_AVERAGE_CONFIDENCE
        val minWordBar = if (heard.kyraa) KYRAA_MIN_WORD_CONFIDENCE else JARVIS_MIN_WORD_CONFIDENCE
        if (heard.nameConfidence < nameBar ||
            heard.averageConfidence < averageBar ||
            heard.minWordConfidence < minWordBar
        ) {
            return Verdict.REJECT_LOW_CONFIDENCE
        }

        val maxTrailingUnknown = if (heard.kyraa) KYRAA_MAX_TRAILING_UNKNOWN else JARVIS_MAX_TRAILING_UNKNOWN
        if (heard.totalUnknownCount > maxTrailingUnknown) return Verdict.REJECT_TOO_MUCH_NOISE
        return Verdict.ACCEPT
    }

    /**
     * Policy for the Google SpeechRecognizer wake path, which has no per-word confidence.
     * It never wakes on partial text. On a final result it accepts only "hey / hello / suno" followed by
     * the name, or bare "Jarvis" when [allowBareJarvis] is explicitly enabled while no media is playing.
     */
    fun acceptRecognizerFinalText(
        text: String,
        mediaPlaying: Boolean,
        allowBareJarvis: Boolean = false
    ): Boolean {
        if (VoiceIntentGate.hasStandbyWakePrefix(text)) {
            return !mediaPlaying || VoiceIntentGate.isWakeOnly(text)
        }
        if (allowBareJarvis && !mediaPlaying && VoiceIntentGate.wakeTarget(text) == VoiceIntentGate.WakeTarget.JARVIS) {
            return VoiceIntentGate.isWakeOnly(text)
        }
        return false
    }
}
