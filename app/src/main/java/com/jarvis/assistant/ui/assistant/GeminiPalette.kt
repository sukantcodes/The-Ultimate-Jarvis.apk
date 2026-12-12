package com.jarvis.assistant.ui.assistant

import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.util.ThemeManager

/**
 * Dynamic multi-color spectral & glass surface palette shared across the Gemini-style
 * edge waves, 3D glowing answer box, base message typing bar, and 3D Jarvis corner logo.
 *
 * Every color is derived dynamically from [ThemeManager] and HSL harmonic math with zero
 * static hex color literals.
 */
data class GeminiPaletteData(
    val isLight: Boolean,
    val accent: Int,
    val secondary: Int,
    val success: Int,
    val warning: Int,
    val bgBase: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val cardFillTop: Int,
    val cardFillBottom: Int,
    val cardInnerHighlight: Int,
    val cardInnerShadow: Int,
    val composerFillTop: Int,
    val composerFillBottom: Int,
    val inputTextColor: Int,
    val inputHintColor: Int,
    val scrimColor: Int,
    val spectralColors: IntArray,
    val sweepColors: IntArray,
    val onAccentInk: Int
)

object GeminiPalette {

    /**
     * Resolves a harmonious Gemini-like multi-color spectrum anchored dynamically to the active
     * Jarvis theme.
     */
    fun resolve(context: Context): GeminiPaletteData {
        val themed = runCatching { ThemeManager.themedContext(context) }.getOrDefault(context)
        val prefs = runCatching { JarvisApp.instance.preferences }.getOrNull()
        val themeKey = prefs?.appTheme ?: "dark"
        val isLight = runCatching { ThemeManager.isCurrentThemeLight() }.getOrDefault(false)

        val fallbackAccent = ColorUtils.HSLToColor(floatArrayOf(216f, 0.92f, if (isLight) 0.50f else 0.64f))
        val fallbackSecondary = ColorUtils.HSLToColor(floatArrayOf(266f, 0.88f, if (isLight) 0.54f else 0.70f))
        val accent = runCatching { ThemeManager.getThemeAccentColor() }.getOrDefault(fallbackAccent)
        val secondary = runCatching { ThemeManager.getThemeSecondaryColor() }.getOrDefault(fallbackSecondary)
        val success = runCatching { ThemeManager.getThemeSuccessColor() }
            .getOrDefault(ColorUtils.HSLToColor(floatArrayOf(152f, 0.85f, 0.50f)))
        val warning = runCatching { ThemeManager.getThemeWarningColor() }
            .getOrDefault(ColorUtils.HSLToColor(floatArrayOf(42f, 0.95f, 0.56f)))

        val bgFallback = ColorUtils.HSLToColor(floatArrayOf(222f, 0.35f, if (isLight) 0.95f else 0.06f))
        val bgBase = runCatching { ThemeManager.getThemeBgColor(themeKey, prefs?.customThemeColor) }
            .getOrDefault(bgFallback)

        val defaultPrimary = if (isLight) ColorUtils.HSLToColor(floatArrayOf(222f, 0.45f, 0.12f)) else Color.WHITE
        val defaultSecondary = ColorUtils.setAlphaComponent(defaultPrimary, 198)
        val defaultMuted = ColorUtils.setAlphaComponent(defaultPrimary, 148)

        val textPrimary = runCatching {
            ThemeManager.resolveAttrColor(themed, R.attr.themeTextPrimary, defaultPrimary)
        }.getOrDefault(defaultPrimary)
        val textSecondary = runCatching {
            ThemeManager.resolveAttrColor(themed, R.attr.themeTextSecondary, defaultSecondary)
        }.getOrDefault(defaultSecondary)
        val textMuted = runCatching {
            ThemeManager.resolveAttrColor(themed, R.attr.themeTextMuted, defaultMuted)
        }.getOrDefault(defaultMuted)

        val spectralColors = buildSpectralStops(accent, secondary, success, warning, isLight)
        val sweepColors = IntArray(spectralColors.size + 1) { i ->
            spectralColors[i % spectralColors.size]
        }

        val glassBase = if (isLight) {
            ColorUtils.blendARGB(bgBase, Color.WHITE, 0.86f)
        } else {
            ColorUtils.blendARGB(bgBase, Color.BLACK, 0.42f)
        }
        val cardFillTop = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(glassBase, accent, if (isLight) 0.05f else 0.11f),
            if (isLight) 244 else 234
        )
        val cardFillBottom = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(glassBase, secondary, if (isLight) 0.04f else 0.08f),
            if (isLight) 238 else 242
        )
        val composerFillTop = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(glassBase, accent, if (isLight) 0.07f else 0.14f),
            if (isLight) 246 else 238
        )
        val composerFillBottom = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(glassBase, secondary, if (isLight) 0.05f else 0.10f),
            if (isLight) 240 else 244
        )

        val opaqueSurface = ColorUtils.setAlphaComponent(cardFillTop, 255)
        val safeInk = bestContrastInk(opaqueSurface, textPrimary)
        val safeSecondaryInk = ColorUtils.setAlphaComponent(safeInk, 196)
        val safeMutedInk = ColorUtils.setAlphaComponent(safeInk, 142)

        val cardInnerHighlight = ColorUtils.setAlphaComponent(
            if (isLight) Color.WHITE else ColorUtils.blendARGB(Color.WHITE, accent, 0.30f),
            if (isLight) 220 else 96
        )
        val cardInnerShadow = ColorUtils.setAlphaComponent(
            if (isLight) ColorUtils.blendARGB(accent, Color.BLACK, 0.65f) else Color.BLACK,
            if (isLight) 38 else 155
        )
        val scrimColor = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(bgBase, Color.BLACK, if (isLight) 0.35f else 0.65f),
            if (isLight) 56 else 92
        )

        val onAccentInk = bestContrastInk(ColorUtils.setAlphaComponent(accent, 255), textPrimary)

        return GeminiPaletteData(
            isLight = isLight,
            accent = accent,
            secondary = secondary,
            success = success,
            warning = warning,
            bgBase = bgBase,
            textPrimary = safeInk,
            textSecondary = safeSecondaryInk,
            textMuted = safeMutedInk,
            cardFillTop = cardFillTop,
            cardFillBottom = cardFillBottom,
            cardInnerHighlight = cardInnerHighlight,
            cardInnerShadow = cardInnerShadow,
            composerFillTop = composerFillTop,
            composerFillBottom = composerFillBottom,
            inputTextColor = safeInk,
            inputHintColor = safeMutedInk,
            scrimColor = scrimColor,
            spectralColors = spectralColors,
            sweepColors = sweepColors,
            onAccentInk = onAccentInk
        )
    }

    /**
     * Generates a 6-stop Gemini-style prismatic spectrum (Sapphire Blue -> Cyan -> Violet ->
     * Aurora Magenta -> Solar Coral-Gold -> Luminous Mint-Teal) harmonized with the active theme.
     */
    private fun buildSpectralStops(
        accent: Int,
        secondary: Int,
        success: Int,
        warning: Int,
        isLight: Boolean
    ): IntArray {
        val sat = if (isLight) 0.92f else 0.96f
        val lum = if (isLight) 0.56f else 0.63f

        fun spectral(hue: Float, anchor: Int, blend: Float): Int {
            val pure = ColorUtils.HSLToColor(floatArrayOf(hue, sat, lum))
            val hslAnchor = FloatArray(3)
            ColorUtils.colorToHSL(anchor, hslAnchor)
            // Avoid muddying the rainbow with dark/grey custom swatches.
            val effectiveBlend = if (hslAnchor[1] < 0.15f) 0f else blend
            return ColorUtils.blendARGB(pure, anchor, effectiveBlend)
        }

        return intArrayOf(
            spectral(218f, accent, 0.22f),     // Electric Sapphire Blue
            spectral(192f, accent, 0.16f),     // Luminous Cyan Aqua
            spectral(266f, secondary, 0.24f),  // Electric Indigo / Violet
            spectral(326f, secondary, 0.20f),  // Aurora Rose Magenta
            spectral(28f, warning, 0.18f),     // Warm Solar Coral-Gold
            spectral(162f, success, 0.16f)     // Prismatic Teal Mint
        )
    }

    private fun bestContrastInk(opaqueBackground: Int, preferredInk: Int): Int {
        if (ColorUtils.calculateContrast(preferredInk, opaqueBackground) >= 4.5) return preferredInk
        val lightContrast = ColorUtils.calculateContrast(Color.WHITE, opaqueBackground)
        val darkInk = ColorUtils.HSLToColor(floatArrayOf(222f, 0.45f, 0.10f))
        val darkContrast = ColorUtils.calculateContrast(darkInk, opaqueBackground)
        return if (lightContrast >= darkContrast) Color.WHITE else darkInk
    }
}
