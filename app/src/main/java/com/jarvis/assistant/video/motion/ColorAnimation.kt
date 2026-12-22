package com.jarvis.assistant.video.motion

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-JVM ARGB & perceptual HSL color utilities and keyframe tracks for Alight Motion–style
 * dynamic color animation (neon flash, hue shifts, tint sweeps, glow intensity).
 */
object MotionColorMath {

    fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a.coerceIn(0, 255) shl 24) or
            (r.coerceIn(0, 255) shl 16) or
            (g.coerceIn(0, 255) shl 8) or
            b.coerceIn(0, 255))

    fun alpha(color: Int): Int = (color ushr 24) and 0xFF
    fun red(color: Int): Int = (color ushr 16) and 0xFF
    fun green(color: Int): Int = (color ushr 8) and 0xFF
    fun blue(color: Int): Int = color and 0xFF

    fun withAlpha(color: Int, alpha01: Float): Int {
        val a = (alpha(color) * alpha01.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    fun withAlphaByte(color: Int, alphaByte: Int): Int =
        (color and 0x00FFFFFF) or (alphaByte.coerceIn(0, 255) shl 24)

    /** Linearly blends two ARGB colors in sRGB space (clean for tint & flash overlays). */
    fun lerpArgb(startColor: Int, endColor: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a = (alpha(startColor) + (alpha(endColor) - alpha(startColor)) * t).roundToInt()
        val r = (red(startColor) + (red(endColor) - red(startColor)) * t).roundToInt()
        val g = (green(startColor) + (green(endColor) - green(startColor)) * t).roundToInt()
        val b = (blue(startColor) + (blue(endColor) - blue(startColor)) * t).roundToInt()
        return argb(a, r, g, b)
    }

    /**
     * Perceptual HSL shortest-arc color interpolation: keeps vibrant neon/gold/cyan transitions
     * saturated rather than passing through dull gray in the midpoint.
     */
    fun lerpHsl(startColor: Int, endColor: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        if (t <= 0f) return startColor
        if (t >= 1f) return endColor

        val hslA = rgbToHsl(startColor)
        val hslB = rgbToHsl(endColor)

        val h: Float = when {
            hslA[1] < 0.02f -> hslB[0]
            hslB[1] < 0.02f -> hslA[0]
            else -> {
                var dh = hslB[0] - hslA[0]
                if (dh > 180f) dh -= 360f
                if (dh < -180f) dh += 360f
                ((hslA[0] + dh * t) % 360f + 360f) % 360f
            }
        }
        val s = hslA[1] + (hslB[1] - hslA[1]) * t
        val l = hslA[2] + (hslB[2] - hslA[2]) * t
        val a = (alpha(startColor) + (alpha(endColor) - alpha(startColor)) * t).roundToInt()
        return hslToArgb(a, h, s, l)
    }

    /**
     * Applies Alight Motion–style brightness flash (`-1f..+1f`, where `>0` lifts toward pure white),
     * hue shift (`deg`), and saturation multiplier to [color].
     */
    fun transformColor(
        color: Int,
        brightnessBoost: Float = 0f,
        hueShiftDeg: Float = 0f,
        saturationScale: Float = 1f
    ): Int {
        var result = color
        if (abs(hueShiftDeg) > 0.05f || abs(saturationScale - 1f) > 0.005f) {
            val hsl = rgbToHsl(result)
            val newH = ((hsl[0] + hueShiftDeg) % 360f + 360f) % 360f
            val newS = (hsl[1] * saturationScale).coerceIn(0f, 1f)
            result = hslToArgb(alpha(result), newH, newS, hsl[2])
        }
        val b = brightnessBoost.coerceIn(-1f, 1f)
        if (b > 0.001f) {
            val targetWhite = withAlphaByte(0x00FFFFFF, alpha(result))
            result = lerpArgb(result, targetWhite, b)
        } else if (b < -0.001f) {
            val targetBlack = withAlphaByte(0x00000000, alpha(result))
            result = lerpArgb(result, targetBlack, -b)
        }
        return result
    }

    fun rgbToHsl(color: Int): FloatArray {
        val r = red(color) / 255f
        val g = green(color) / 255f
        val b = blue(color) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f

        val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-6f)
        val h = when {
            delta == 0f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
        return floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    fun hslToArgb(alphaByte: Int, hueDeg: Float, sat: Float, light: Float): Int {
        val h = ((hueDeg % 360f) + 360f) % 360f
        val s = sat.coerceIn(0f, 1f)
        val l = light.coerceIn(0f, 1f)
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c * 0.5f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return argb(
            alphaByte,
            ((r1 + m) * 255f).roundToInt(),
            ((g1 + m) * 255f).roundToInt(),
            ((b1 + m) * 255f).roundToInt()
        )
    }
}
