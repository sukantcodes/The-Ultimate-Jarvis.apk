package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.abs

/**
 * Each answer gets its own identity: a cohesive triad (a lead hue, an analogous support hue and a complementary
 * emphasis) rotated around the colour wheel by the answer's id, so two answers never look the same, while every
 * answer internally stays harmonious. Luminance is clamped per theme so the text is always readable.
 */
object AnswerPalette {

    class Palette(
        val accent: Int,
        val accent2: Int,
        val emphasis: Int,
        val variant: Int,
        val muted: Int = 0xFF90A4AE.toInt(),
        val success: Int = 0xFF00E676.toInt()
    )

    /** Eight base rotations (was six) so consecutive answers separate more clearly. */
    private const val STEPS = 8

    fun forKey(key: String, context: Context? = null): Palette {
        val base = if (context != null) ChatThemeColors.accent(context) else try { ThemeManager.getThemeAccentColor() } catch (_: Throwable) { 0xFF00E5FF.toInt() }
        val second = if (context != null) ChatThemeColors.secondary(context) else try { ThemeManager.getThemeSecondaryColor() } catch (_: Throwable) { 0xFFA78BFA.toInt() }
        val light = if (context != null) ChatThemeColors.isLight(context) else try { ThemeManager.isCurrentThemeLight() } catch (_: Throwable) { false }
        val muted = if (context != null) ChatThemeColors.textSecondary(context) else if (light) Color.rgb(71, 85, 105) else Color.rgb(148, 163, 184)
        val success = if (context != null) ChatThemeColors.success(context) else try { ThemeManager.getThemeSuccessColor() } catch (_: Throwable) { 0xFF00E676.toInt() }
        val h = abs(key.hashCode())
        val shift = (h % STEPS) * 37f
        val variant = (h / STEPS) % 3
        val lead = tune(base, shift, light)
        val support = tune(second, shift * 0.4f + 26f, light, sat = 0.62f)
        val emphasis = tune(second, shift + 150f, light, boost = true)
        return Palette(lead, support, emphasis, variant, muted, success)
    }

    fun themed(accent: Int, context: Context? = null): Palette {
        val light = if (context != null) ChatThemeColors.isLight(context) else try { ThemeManager.isCurrentThemeLight() } catch (_: Throwable) { false }
        val second = if (context != null) ChatThemeColors.secondary(context) else try { ThemeManager.getThemeSecondaryColor() } catch (_: Throwable) { accent }
        val muted = if (context != null) ChatThemeColors.textSecondary(context) else if (light) Color.rgb(71, 85, 105) else Color.rgb(148, 163, 184)
        val success = if (context != null) ChatThemeColors.success(context) else try { ThemeManager.getThemeSuccessColor() } catch (_: Throwable) { 0xFF00E676.toInt() }
        return Palette(accent, tune(second, 26f, light, sat = 0.62f), tune(second, 150f, light, boost = true), 0, muted, success)
    }

    private fun tune(color: Int, shift: Float, light: Boolean, boost: Boolean = false, sat: Float = 0f): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[0] = (hsl[0] + shift) % 360f
        val minSat = when {
            sat > 0f -> sat
            boost -> 0.6f
            else -> 0.5f
        }
        hsl[1] = hsl[1].coerceIn(minSat, 0.95f)
        hsl[2] = if (light) 0.34f else if (boost) 0.78f else 0.66f
        return ColorUtils.setAlphaComponent(ColorUtils.HSLToColor(hsl), 255).let { if (Color.alpha(it) == 0) color else it }
    }
}
