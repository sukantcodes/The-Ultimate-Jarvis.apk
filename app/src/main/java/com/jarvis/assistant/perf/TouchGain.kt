package com.jarvis.assistant.perf

import kotlin.math.hypot

/**
 * Doubles how far a finger drag registers (+100% touch response) without making taps jumpy.
 *
 * Movement from the touch-down point is left alone inside a small dead zone (so taps, long-presses and precise placement behave
 * exactly as before), and beyond it every extra pixel counts [GAIN] times. The mapping is continuous at the edge of the dead zone,
 * keeps the direction of the drag, and is applied radially, so diagonal drags are not distorted. Because scrolling and flinging
 * are computed from the finger position, lists scroll and fling twice as fast and swipes trigger after half the travel.
 */
object TouchGain {
    /** +100% sensitivity. */
    const val GAIN = 2.0f

    /** Movement inside this many dp of the touch-down point is not amplified. */
    const val DEAD_ZONE_DP = 3f

    /** Maps a finger offset (dx, dy) from the touch-down point to the offset that should be reported. */
    fun remap(dx: Float, dy: Float, deadZonePx: Float, gain: Float = GAIN): Pair<Float, Float> {
        val m = hypot(dx, dy)
        if (m <= deadZonePx || m == 0f) return dx to dy
        val k = (deadZonePx + gain * (m - deadZonePx)) / m
        return dx * k to dy * k
    }
}
