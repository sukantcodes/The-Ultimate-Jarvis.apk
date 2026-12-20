package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Color
import com.jarvis.assistant.util.ThemeManager

/**
 * One calm, Muse-like palette for every answer: the theme's own accent and secondary
 * ([ChatThemeColors.accent] / [ChatThemeColors.secondary]), identical from answer to
 * answer. There is deliberately no per-answer hue rotation — the answer id no longer
 * recolours headings, links, inline code or dynamic cards, so a conversation reads as
 * one surface instead of a sequence of differently tinted replies.
 *
 * Bold emphasis takes the theme's primary ink, so `**bold**` stays neutral text rather
 * than a coloured highlight. Semantic colours keep their meaning: [Palette.success]
 * still comes from the theme's success token, and warning/error continue to be read
 * directly from [ChatThemeColors.warning] / [ChatThemeColors.error] by callers.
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

    /**
     * The palette for an answer. [key] (the turn id) is kept in the signature for
     * existing callers but is intentionally unused: every answer gets the same
     * theme-based colours, whatever its id.
     */
    @Suppress("UNUSED_PARAMETER")
    fun forKey(key: String, context: Context? = null): Palette {
        val accent = if (context != null) ChatThemeColors.accent(context) else try { ThemeManager.getThemeAccentColor() } catch (_: Throwable) { 0xFF00E5FF.toInt() }
        val accent2 = if (context != null) ChatThemeColors.secondary(context) else try { ThemeManager.getThemeSecondaryColor() } catch (_: Throwable) { 0xFFA78BFA.toInt() }
        val emphasis = if (context != null) ChatThemeColors.textPrimary(context) else accent
        val light = if (context != null) ChatThemeColors.isLight(context) else try { ThemeManager.isCurrentThemeLight() } catch (_: Throwable) { false }
        val muted = if (context != null) ChatThemeColors.textSecondary(context) else if (light) Color.rgb(71, 85, 105) else Color.rgb(148, 163, 184)
        val success = if (context != null) ChatThemeColors.success(context) else try { ThemeManager.getThemeSuccessColor() } catch (_: Throwable) { 0xFF00E676.toInt() }
        return Palette(accent, accent2, emphasis, 0, muted, success)
    }

    fun themed(accent: Int, context: Context? = null): Palette {
        val accent2 = if (context != null) ChatThemeColors.secondary(context) else try { ThemeManager.getThemeSecondaryColor() } catch (_: Throwable) { accent }
        val emphasis = if (context != null) ChatThemeColors.textPrimary(context) else accent
        val light = if (context != null) ChatThemeColors.isLight(context) else try { ThemeManager.isCurrentThemeLight() } catch (_: Throwable) { false }
        val muted = if (context != null) ChatThemeColors.textSecondary(context) else if (light) Color.rgb(71, 85, 105) else Color.rgb(148, 163, 184)
        val success = if (context != null) ChatThemeColors.success(context) else try { ThemeManager.getThemeSuccessColor() } catch (_: Throwable) { 0xFF00E676.toInt() }
        return Palette(accent, accent2, emphasis, 0, muted, success)
    }
}
