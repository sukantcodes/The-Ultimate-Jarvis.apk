package com.jarvis.assistant.ui.chat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM motion curves and geometry math for the Gemini 4 Carbon Task Execution & ChatBox choreography.
 * Kept free of Android framework dependencies so every curve, star morph, orbital trace, and stagger rule
 * can be verified directly by fast JVM unit tests.
 */
object CarbonMotionMath {

    data class OrbitalPoint(
        val x: Float,
        val y: Float,
        val radiusFactor: Float,
        val alpha: Float
    )

    private fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

    /**
     * Crisp Carbon damped spring curve: fast launch, whisper-soft micro-settle (~3.5% overshoot at high damping),
     * and exact 1.0 arrival at [t] >= 1.
     */
    fun carbonSpring(t: Float, damping: Float = 0.78f, cycles: Float = 1.25f): Float {
        val x = clamp01(t)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val decay = exp(-damping * 8.2f * x)
        return 1f - decay * cos(2f * PI.toFloat() * cycles * x)
    }

    /** Quintic Carbon deceleration: brisk departure with a silky zero-bounce glass landing. */
    fun carbonEaseOut(t: Float): Float {
        val inv = 1f - clamp01(t)
        return 1f - inv * inv * inv * inv * inv
    }

    /** Smooth symmetric Carbon S-curve for sweeps, photon transfers, and progress shimmer. */
    fun carbonInOut(t: Float): Float {
        val x = clamp01(t)
        return if (x < 0.5f) 8f * x * x * x * x else 1f - (-2f * x + 2f).pow(4) / 2f
    }

    /**
     * Concave 4-point Gemini Carbon star inner waist ratio over normalized [phase] in 0..1.
     * Morphs smoothly between a sharp precision star waist and a fuller luminous bloom.
     */
    fun starInnerRatio(phase: Float, minRatio: Float = 0.24f, maxRatio: Float = 0.38f): Float {
        val wave = 0.5f + 0.5f * sin(phase * 2f * PI.toFloat())
        return minRatio + (maxRatio - minRatio) * wave
    }

    /**
     * Computes the radial distance from center of a superellipse-concave 4-point Carbon star at polar [angleRad].
     * At cardinal angles (0, 90, 180, 270 deg), returns [outerRadius]; at diagonals, pulls inward smoothly to [innerRadius].
     */
    fun starContourRadius(angleRad: Float, outerRadius: Float, innerRadius: Float): Float {
        val lobe = abs(cos(2.0 * angleRad)).toFloat()
        // Smooth concave diamond interpolation
        val shaped = lobe.pow(0.72f)
        return innerRadius + (outerRadius - innerRadius) * shaped
    }

    /**
     * Computes elliptical orbital coordinates for [nodeIndex] out of [totalNodes] around (0, 0) at [timeMs].
     * Used for the Carbon Reactor micro-particles without allocating arrays per frame.
     */
    fun orbitalNode(
        timeMs: Float,
        nodeIndex: Int,
        totalNodes: Int,
        orbitRadiusX: Float,
        orbitRadiusY: Float,
        periodMs: Float = 2600f
    ): OrbitalPoint {
        val safeTotal = totalNodes.coerceAtLeast(1)
        val baseAngle = (timeMs / periodMs) * 2f * PI.toFloat()
        val offset = (nodeIndex.toFloat() / safeTotal) * 2f * PI.toFloat()
        val theta = baseAngle + offset
        // Slight per-node inclination so the orbit feels 3D instead of flat circular
        val tilt = 0.42f * (nodeIndex % 2 * 2 - 1)
        val x0 = cos(theta) * orbitRadiusX
        val y0 = sin(theta) * orbitRadiusY
        val cosT = cos(tilt)
        val sinT = sin(tilt)
        val x = x0 * cosT - y0 * sinT
        val y = x0 * sinT + y0 * cosT
        val depth = 0.5f + 0.5f * sin(theta)
        return OrbitalPoint(
            x = x,
            y = y,
            radiusFactor = 0.65f + 0.45f * depth,
            alpha = (0.35f + 0.60f * depth).coerceIn(0f, 1f)
        )
    }

    /**
     * Normalized luminance (0..1) of a Carbon compute filament node [segmentIndex] in a 4-node neural trace bar.
     * Creates a fluid directional wave from left to right with soft tail decay.
     */
    fun traceSegmentGlow(phase: Float, segmentIndex: Int, totalSegments: Int = 4): Float {
        val n = totalSegments.coerceAtLeast(1)
        val p = ((phase % 1f) + 1f) % 1f
        val head = p * (n + 1.2f) - 0.6f
        val dist = abs(segmentIndex - head)
        return (1f - (dist / 1.35f)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    }

    /**
     * Luminance (0..1) of a traveling photon packet at normalized track position [u] given packet center [packetCenter].
     */
    fun packetLuminance(u: Float, packetCenter: Float, halfWidth: Float = 0.16f): Float {
        if (halfWidth <= 0f) return 0f
        val d = abs(u - packetCenter)
        if (d >= halfWidth) return 0f
        val x = 1f - d / halfWidth
        return x * x * (3f - 2f * x)
    }

    /**
     * Bounded stagger delay for newly added execution timeline rows so long chains feel crisp without lag.
     */
    fun stepEntranceDelayMs(index: Int, stepMs: Long = 44L, maxDelayMs: Long = 220L): Long {
        if (index <= 0) return 0L
        return (index.toLong() * stepMs).coerceAtMost(maxDelayMs)
    }

    /**
     * Computes dual counter-rotating ring angles (outer clockwise, inner counter-clockwise) at [timeMs].
     */
    fun dualRingAngles(timeMs: Float, outerPeriodMs: Float = 2400f, innerPeriodMs: Float = 1750f): Pair<Float, Float> {
        val outer = ((timeMs / outerPeriodMs) * 360f) % 360f
        val inner = (360f - ((timeMs / innerPeriodMs) * 360f) % 360f) % 360f
        return outer to inner
    }

    /**
     * Distance-compensated easing duration (ms) for scroll / height transitions.
     */
    fun adaptiveDurationMs(distanceDp: Float, minMs: Long = 180L, maxMs: Long = 380L): Long {
        val norm = clamp01(sqrt((distanceDp.coerceAtLeast(0f) / 320f)))
        return (minMs + ((maxMs - minMs) * norm)).toLong().coerceIn(minMs, maxMs)
    }
}
