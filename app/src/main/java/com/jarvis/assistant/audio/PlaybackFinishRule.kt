package com.jarvis.assistant.audio

/**
 * Decides when a reply is over. Audio arrives much faster than it is spoken, so an empty queue
 * says nothing: the reply is over only once the speaker has played what was written to it.
 */
object PlaybackFinishRule {
    /** About 25ms at 24kHz: close enough to the end to count as heard. */
    const val DRAINED_SAMPLES = 600L
    /** A playhead that has not moved for this long will not finish on its own. */
    const val STALL_TIMEOUT_MS = 1_500L
    private const val IDLE_POLLS_AFTER_TURN = 6
    private const val IDLE_POLLS_MID_TURN = 48

    fun shouldFinish(turnComplete: Boolean, idlePolls: Int, remainingSamples: Long, headStalledMs: Long): Boolean {
        val heard = remainingSamples <= DRAINED_SAMPLES || headStalledMs >= STALL_TIMEOUT_MS
        val neededPolls = if (turnComplete) IDLE_POLLS_AFTER_TURN else IDLE_POLLS_MID_TURN
        return heard && idlePolls >= neededPolls
    }
}
