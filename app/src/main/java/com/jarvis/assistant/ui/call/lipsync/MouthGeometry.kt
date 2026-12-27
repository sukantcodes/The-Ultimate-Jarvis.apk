package com.jarvis.assistant.ui.call.lipsync

import kotlin.math.exp

/**
 * Mouth outline in units of eye distance, sized from a frame-by-frame measurement of the
 * reference recording: a small mouth that never gapes. One continuous outline covers the closed
 * smile through every open shape, so nothing pops between them.
 */
object MouthGeometry {
    const val MAX_HALF_WIDTH = 0.225f
    const val MAX_HEIGHT = 0.11f // plus the outline stroke this stays under 0.15
    private const val KNEE = 1.5f

    data class Shape(val halfWidth: Float, val height: Float, val sag: Float, val round: Float)

    fun shape(open: Float, width: Float, round: Float, teeth: Float): Shape {
        val r = round.coerceIn(0f, 1f)
        val x = ((open - Viseme.SILENCE.open) / (1f - Viseme.SILENCE.open)).coerceIn(0f, 1f)
        val soft = (1f - exp(-KNEE * x)) / (1f - exp(-KNEE))
        val teethLine = if (x > 0f) 0.045f * teeth else 0f
        val height = maxOf(MAX_HEIGHT * soft * (1f + 0.5f * r), teethLine).coerceAtMost(MAX_HEIGHT)
        val half = ((0.17f + 0.055f * width) * (1f - 0.55f * r)).coerceAtMost(MAX_HALF_WIDTH)
        val sag = 0.06f * (1f - r) * (1f - 0.85f * teeth)
        return Shape(half, height, sag, r)
    }
}
