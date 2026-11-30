package com.jarvis.assistant.audio

/**
 * Pure decision rules that stop the standby wake word from firing on audio that is not the owner
 * saying "Jarvis": movie or video dialogue, music, room noise.
 *
 * It is deliberately free of Android classes so it can be unit tested on the JVM. The services feed it
 * what the recognizer heard and whether other apps are playing audio.
 *
 * Rules:
 *  1. Words the recognizer could not match to the wake grammar ("[unk]") must not come before the
 *     wake word. Speech that leads into "Jarvis" is a sentence, not a call.
 *  2. Confidence thresholds are always enforced.
 *  3. While other apps are playing audio (a video, music) the speaker output reaches the microphone,
 *     so the bar is much higher: only a clean, isolated wake phrase with no unknown words and very high
 *     confidence is accepted.
 */
object WakeGuardPolicy {
    const val JARVIS_CONFIDENCE = 0.70
    const val AVERAGE_CONFIDENCE = 0.65
    const val SINGLE_WORD_AVERAGE_CONFIDENCE = 0.75

    const val MEDIA_JARVIS_CONFIDENCE = 0.92
    const val MEDIA_AVERAGE_CONFIDENCE = 0.88
    const val MEDIA_MAX_WORDS = 3

    enum class Verdict { ACCEPT, REJECT_LOW_CONFIDENCE, REJECT_LEADING_NOISE, REJECT_MEDIA_PLAYING }

    data class Heard(
        /** Recognized words, with "[unk]" already removed. */
        val words: List<String>,
        val jarvisConfidence: Double,
        val averageConfidence: Double,
        /** "[unk]" tokens that came before the first recognized word. */
        val leadingUnknownCount: Int,
        /** All "[unk]" tokens in the segment, before or after the wake word. */
        val totalUnknownCount: Int,
        /** True when the whole segment is exactly one configured wake phrase. */
        val strictWakePhrase: Boolean
    )

    fun evaluate(heard: Heard, mediaPlaying: Boolean): Verdict {
        if (heard.words.isEmpty()) return Verdict.REJECT_LOW_CONFIDENCE
        if (heard.leadingUnknownCount > 0) return Verdict.REJECT_LEADING_NOISE

        if (mediaPlaying) {
            if (!heard.strictWakePhrase ||
                heard.totalUnknownCount > 0 ||
                heard.words.size > MEDIA_MAX_WORDS
            ) {
                return Verdict.REJECT_MEDIA_PLAYING
            }
            if (heard.jarvisConfidence < MEDIA_JARVIS_CONFIDENCE ||
                heard.averageConfidence < MEDIA_AVERAGE_CONFIDENCE
            ) {
                return Verdict.REJECT_MEDIA_PLAYING
            }
            return Verdict.ACCEPT
        }

        if (heard.jarvisConfidence < JARVIS_CONFIDENCE || heard.averageConfidence < AVERAGE_CONFIDENCE) {
            return Verdict.REJECT_LOW_CONFIDENCE
        }
        if (heard.words.size == 1 && heard.averageConfidence < SINGLE_WORD_AVERAGE_CONFIDENCE) {
            return Verdict.REJECT_LOW_CONFIDENCE
        }
        return Verdict.ACCEPT
    }

    /**
     * Policy for the Google SpeechRecognizer wake path, which has no per-word confidence.
     * It never wakes on partial text. On a final result it accepts a bare wake phrase only, and while
     * other apps are playing audio it also requires the text to be a wake-only utterance.
     */
    fun acceptRecognizerFinalText(text: String, mediaPlaying: Boolean): Boolean {
        if (!VoiceIntentGate.hasWakePrefix(text)) return false
        return !mediaPlaying || VoiceIntentGate.isWakeOnly(text)
    }
}
