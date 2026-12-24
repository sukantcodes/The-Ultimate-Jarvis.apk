package com.jarvis.assistant.audio

/**
 * Decides, from the loudness of each audio chunk, when the person has started and finished talking.
 * Pure logic (no Android), so it is unit tested.
 */
class DictationEndpointer(
    private val endSilenceMs: Int = 1800,
    private val noSpeechMs: Int = 9000,
    private val maxMs: Int = 60_000
) {
    enum class Verdict { LISTENING, FINISHED, NOTHING_HEARD }

    var heardSpeech = false
        private set
    private var floor = -1.0
    private var totalMs = 0
    private var quietMs = 0
    private var loudMs = 0

    /** [rms] of one PCM16 chunk lasting [chunkMs]. [newWords] is true when the offline recogniser heard new words. */
    fun feed(rms: Double, chunkMs: Int, newWords: Boolean = false): Verdict {
        totalMs += chunkMs
        floor = when {
            floor < 0 -> rms.coerceAtMost(MAX_FIRST_FLOOR)
            rms < floor -> rms
            else -> (floor + (rms - floor) * 0.02).coerceAtMost(MAX_FLOOR)
        }
        val loud = rms > maxOf(floor * 2.2, MIN_SPEECH_RMS)
        loudMs = if (loud) loudMs + chunkMs else 0
        if (loudMs >= START_MS || newWords) heardSpeech = true
        quietMs = if (loud || newWords) 0 else quietMs + chunkMs
        return when {
            totalMs >= maxMs -> if (heardSpeech) Verdict.FINISHED else Verdict.NOTHING_HEARD
            heardSpeech && quietMs >= endSilenceMs -> Verdict.FINISHED
            !heardSpeech && totalMs >= noSpeechMs -> Verdict.NOTHING_HEARD
            else -> Verdict.LISTENING
        }
    }

    private companion object {
        const val MIN_SPEECH_RMS = 180.0
        const val MAX_FLOOR = 1500.0
        const val MAX_FIRST_FLOOR = 250.0
        const val START_MS = 200
    }
}
