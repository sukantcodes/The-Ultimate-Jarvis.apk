package com.jarvis.assistant.ui.chat

/**
 * Turns recogniser loudness into a 0..1 voice level.
 *
 * Phones report very different dB ranges from `onRmsChanged`, so a fixed formula leaves the
 * animation flat on some of them. This follows the quietest and loudest values actually heard.
 */
class VoiceLevelMeter {
    private var floor = 0f
    private var peak = 0f
    private var primed = false

    fun reset() {
        primed = false
    }

    fun level(rmsdB: Float): Float {
        if (rmsdB.isNaN() || rmsdB.isInfinite()) return 0f
        if (!primed) {
            floor = rmsdB
            peak = rmsdB + MIN_SPAN
            primed = true
        }
        floor = if (rmsdB < floor) rmsdB else floor + (rmsdB - floor) * DRIFT
        peak = if (rmsdB > peak) rmsdB else peak - (peak - floor) * DRIFT
        val span = (peak - floor).coerceAtLeast(MIN_SPAN)
        return ((rmsdB - floor) / span).coerceIn(0f, 1f)
    }

    private companion object {
        /** Smallest dB spread treated as a full swing, so room hiss does not fill the wave. */
        const val MIN_SPAN = 6f
        const val DRIFT = 0.01f
    }
}
