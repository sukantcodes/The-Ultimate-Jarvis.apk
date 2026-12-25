package com.jarvis.assistant.audio

/**
 * Works out which sample the listener is hearing, on the same sample count the player uses for
 * what it has written. The hardware counters of an AudioTrack keep running from one reply to the
 * next and only return to zero when the track is flushed or recreated, so [reset] must be called
 * only then. A new reply on the same track is announced with [onUtteranceStart].
 *
 * Pure Kotlin so it can be unit tested. Not thread safe: callers hold the track lock.
 */
class PlayheadTracker(private val sampleRate: Int) {
    private var lastRawHead = 0L
    private var headSamples = 0L
    private var lastAdvanceNanos = 0L
    private var headHasMoved = false
    private var utteranceStartSample = 0L
    private var utteranceStartNanos = 0L
    private var lastPosition = 0L

    fun reset() {
        lastRawHead = 0L
        headSamples = 0L
        lastAdvanceNanos = 0L
        headHasMoved = false
        utteranceStartSample = 0L
        utteranceStartNanos = 0L
        lastPosition = 0L
    }

    fun onUtteranceStart(writtenSamples: Long, nowNanos: Long) {
        utteranceStartSample = writtenSamples
        utteranceStartNanos = nowNanos
    }

    /**
     * @param rawHead `playbackHeadPosition` as an unsigned 32-bit value
     * @param timestampFrame `AudioTimestamp.framePosition`, or -1 when there is no timestamp
     */
    fun resolve(
        nowNanos: Long,
        rawHead: Long,
        timestampFrame: Long,
        timestampNanos: Long,
        writtenSamples: Long
    ): Long {
        if (rawHead != lastRawHead) {
            headSamples += if (rawHead > lastRawHead) rawHead - lastRawHead else WRAP - lastRawHead + rawHead
            lastRawHead = rawHead
            lastAdvanceNanos = nowNanos
            headHasMoved = true
        }

        val ageNanos = nowNanos - timestampNanos
        val timestampUsable = timestampFrame >= 0L && timestampFrame <= writtenSamples &&
            timestampNanos > 0L && ageNanos in -20_000_000L..450_000_000L

        val position = when {
            timestampUsable -> {
                // Extrapolate only once the new reply has really reached the speaker.
                val audible = timestampFrame > utteranceStartSample && timestampNanos >= utteranceStartNanos
                if (audible) timestampFrame + ageNanos.coerceAtLeast(0L) * sampleRate / NANOS else timestampFrame
            }
            headHasMoved -> {
                val idle = nowNanos - lastAdvanceNanos
                val moving = headSamples > utteranceStartSample && idle in 0L..MAX_EXTRAPOLATION_NANOS
                if (moving) headSamples + idle * sampleRate / NANOS else headSamples
            }
            utteranceStartNanos > 0L -> {
                // The device reports no playhead yet: assume about 40ms of output delay.
                val elapsed = (nowNanos - utteranceStartNanos).coerceIn(0L, 180_000_000L)
                utteranceStartSample + (elapsed - 40_000_000L).coerceAtLeast(0L) * sampleRate / NANOS
            }
            else -> 0L
        }
        lastPosition = maxOf(lastPosition, position).coerceIn(0L, writtenSamples.coerceAtLeast(0L))
        return lastPosition
    }

    private companion object {
        const val WRAP = 0x1_0000_0000L
        const val NANOS = 1_000_000_000L
        const val MAX_EXTRAPOLATION_NANOS = 120_000_000L
    }
}
