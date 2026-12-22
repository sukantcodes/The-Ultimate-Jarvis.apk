package com.jarvis.assistant.video.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Motion timing constants matching the written specification.
 *
 * - Word pop: 180ms ease-out scale 0.85 -> 1.0
 * - Line fade: 250ms
 * - Component enter: 350-450ms ease-out or spring
 * - Component stagger: >= 80ms
 * - Exit fade: 200ms
 * - Clean Headline word stagger: 90ms, rise 24px, underline grow 400ms
 */
object MotionSpec {
    const val WORD_POP_DURATION_MS: Long = 180L
    const val WORD_POP_SCALE_START: Float = 0.85f
    const val WORD_POP_SCALE_END: Float = 1.0f
    const val LINE_FADE_DURATION_MS: Long = 250L
    const val COMPONENT_ENTER_MIN_MS: Long = 350L
    const val COMPONENT_ENTER_DEFAULT_MS: Long = 400L
    const val COMPONENT_ENTER_MAX_MS: Long = 450L
    const val STAGGER_MIN_MS: Long = 80L
    const val CLEAN_HEADLINE_WORD_STAGGER_MS: Long = 90L
    const val CLEAN_HEADLINE_RISE_PX: Float = 24f
    const val UNDERLINE_GROW_MS: Long = 400L
    const val EXIT_FADE_DURATION_MS: Long = 200L
}

/**
 * Alight Motion–style easing curve abstraction supporting analytic curves,
 * custom Graph Editor cubic Beziers (with overshoot), damped springs, and bounce.
 */
sealed interface EasingCurve {
    fun sample(t: Float): Float

    data object Linear : EasingCurve {
        override fun sample(t: Float): Float = t.coerceIn(0f, 1f)
    }

    data object Hold : EasingCurve {
        override fun sample(t: Float): Float = if (t >= 1f) 1f else 0f
    }

    data object EaseOut : EasingCurve {
        override fun sample(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            val inv = 1f - x
            return 1f - (inv * inv * inv)
        }
    }

    data object EaseOutQuint : EasingCurve {
        override fun sample(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            val inv = 1f - x
            return 1f - (inv * inv * inv * inv * inv)
        }
    }

    data object EaseIn : EasingCurve {
        override fun sample(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            return x * x * x
        }
    }

    data object EaseInOut : EasingCurve {
        override fun sample(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            return x * x * x * (x * (x * 6f - 15f) + 10f)
        }
    }

    /**
     * Exact cubic-Bezier graph curve `(x1, y1, x2, y2)` matching Alight Motion's keyframe graph editor.
     * Supports anticipation (`y1 < 0`) and overshoot (`y2 > 1`).
     */
    data class CubicBezier(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float
    ) : EasingCurve {
        override fun sample(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            if (x <= 0f) return 0f
            if (x >= 1f) return 1f
            val u = solveForX(x.toDouble())
            return bezierComponent(u, y1.toDouble(), y2.toDouble()).toFloat()
        }

        private fun bezierComponent(u: Double, p1: Double, p2: Double): Double {
            val inv = 1.0 - u
            return 3.0 * inv * inv * u * p1 + 3.0 * inv * u * u * p2 + u * u * u
        }

        private fun bezierDerivative(u: Double, p1: Double, p2: Double): Double {
            val inv = 1.0 - u
            return 3.0 * inv * inv * p1 + 6.0 * inv * u * (p2 - p1) + 3.0 * u * u * (1.0 - p2)
        }

        private fun solveForX(targetX: Double): Double {
            var u = targetX
            // Newton-Raphson fast convergence
            for (i in 0 until 8) {
                val err = bezierComponent(u, x1.toDouble(), x2.toDouble()) - targetX
                if (abs(err) < 1e-6) return u
                val d = bezierDerivative(u, x1.toDouble(), x2.toDouble())
                if (abs(d) < 1e-6) break
                u = (u - err / d).coerceIn(0.0, 1.0)
            }
            // Guaranteed monotonic bisection fallback
            var lo = 0.0
            var hi = 1.0
            u = targetX
            for (i in 0 until 24) {
                val valX = bezierComponent(u, x1.toDouble(), x2.toDouble())
                if (abs(valX - targetX) < 1e-6) return u
                if (targetX > valX) lo = u else hi = u
                u = 0.5 * (lo + hi)
            }
            return u
        }

        companion object {
            val AlightMotionSnappy = CubicBezier(0.16f, 1.0f, 0.30f, 1.0f)
            val AlightMotionOvershoot = CubicBezier(0.22f, 1.24f, 0.36f, 1.0f)
            val AlightMotionWhip = CubicBezier(0.75f, 0f, 0.18f, 1.0f)
        }
    }

    /** Multi-bounce landing curve. */
    data class Bounce(val bounciness: Float = 1.0f) : EasingCurve {
        override fun sample(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            val raw = when {
                x < 1f / 2.75f -> 7.5625f * x * x
                x < 2f / 2.75f -> {
                    val d = x - 1.5f / 2.75f
                    7.5625f * d * d + 0.75f
                }
                x < 2.5f / 2.75f -> {
                    val d = x - 2.25f / 2.75f
                    7.5625f * d * d + 0.9375f
                }
                else -> {
                    val d = x - 2.625f / 2.75f
                    7.5625f * d * d + 0.984375f
                }
            }
            if (bounciness == 1.0f || x >= 1f || x <= 0f) return raw
            // Blend bounce intensity against smooth EaseOut
            val base = EaseOut.sample(x)
            return base + (raw - base) * bounciness.coerceIn(0f, 1.5f)
        }
    }

    /**
     * Analytical damped harmonic spring curve with controlled overshoot (default dampingRatio < 1).
     * Normalized so `sample(0f) == 0f` and `sample(1f) == 1f` seamlessly without end-snap judder.
     */
    data class Spring(
        val stiffness: Float = 240f,
        val dampingRatio: Float = 0.62f,
        val velocityBias: Float = 0f
    ) : EasingCurve {
        override fun sample(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            if (x <= 0f) return 0f
            if (x >= 1f) return 1f

            val raw = evaluateRaw(x)
            val endVal = evaluateRaw(1f)
            val tailBlend = x * x * x
            return raw + (1f - endVal) * tailBlend
        }

        private fun evaluateRaw(x: Float): Float {
            val omega0 = sqrt(stiffness.coerceAtLeast(10f).toDouble()) * 0.45
            val zeta = dampingRatio.coerceIn(0.15f, 1.5f).toDouble()
            val time = x.toDouble()
            return if (zeta < 1.0) {
                val omegaD = omega0 * sqrt(1.0 - zeta * zeta)
                val envelope = exp(-zeta * omega0 * time)
                val bCoeff = (zeta * omega0 - velocityBias.toDouble()) / omegaD
                (1.0 - envelope * (cos(omegaD * time) + bCoeff * sin(omegaD * time))).toFloat()
            } else {
                val envelope = exp(-omega0 * time)
                (1.0 - envelope * (1.0 + omega0 * time)).toFloat()
            }
        }

        companion object {
            val Gentle = Spring(stiffness = 190f, dampingRatio = 0.72f)
            val PillOvershoot = Spring(stiffness = 260f, dampingRatio = 0.58f)
            val Punchy3D = Spring(stiffness = 320f, dampingRatio = 0.54f)
        }
    }
}
