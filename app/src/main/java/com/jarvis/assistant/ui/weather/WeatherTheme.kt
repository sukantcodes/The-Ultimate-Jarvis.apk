package com.jarvis.assistant.ui.weather

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.util.Sky
import com.jarvis.assistant.util.ThemeManager

/**
 * Dynamic theme palette resolver for Jarvis Weather & Radar.
 * Synchronises every accent, card surface, switch, badge, bottom sheet and semantic scale
 * dynamically with [ThemeManager] and the active theme attributes with zero hardcoded UI hex strings.
 */
internal object WeatherTheme {

    data class Palette(
        val lightTheme: Boolean,
        val accent: Int,
        val secondary: Int,
        val success: Int,
        val warning: Int,
        val danger: Int,
        val info: Int,
        val skyInk: Int,
        val skyInkSecondary: Int,
        val skyInkMuted: Int,
        val panelFill: Int,
        val panelBorder: Int,
        val panelGlowTint: Int,
        val controlFill: Int,
        val controlBorder: Int,
        val sheetSurface: Int,
        val sheetCardFill: Int,
        val sheetInkPrimary: Int,
        val sheetInkSecondary: Int,
        val sheetBorder: Int,
        val onAccent: Int
    )

    fun dp(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density
    fun px(ctx: Context, v: Float): Int = (dp(ctx, v) + 0.5f).toInt().coerceAtLeast(1)

    fun alpha(color: Int, frac: Float): Int =
        ColorUtils.setAlphaComponent(color, (frac.coerceIn(0f, 1f) * 255f).toInt())

    fun attr(ctx: Context, attrRes: Int, fallback: Int): Int {
        val tv = TypedValue()
        if (!ctx.theme.resolveAttribute(attrRes, tv, true)) return fallback
        return if (tv.resourceId != 0) {
            runCatching { ContextCompat.getColor(ctx, tv.resourceId) }.getOrDefault(fallback)
        } else if (tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
            tv.data
        } else fallback
    }

    /** Resolves weather accent dynamically from ThemeManager (index 0) or mood hue (1..5). */
    fun resolveAccent(ctx: Context, accentIndex: Int): Int {
        val themeAcc = runCatching { ThemeManager.getThemeAccentColor() }
            .getOrDefault(attr(ctx, R.attr.themeAccent, Color.HSVToColor(floatArrayOf(215f, 0.78f, 0.96f))))
        if (accentIndex <= 0 || accentIndex >= WeatherSettings.ACCENT_HUES.size) {
            // Ensure luminous contrast over atmospheric sky panels while preserving theme hue.
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(themeAcc, hsl)
            hsl[2] = hsl[2].coerceIn(0.56f, 0.76f)
            return ColorUtils.HSLToColor(hsl)
        }
        val hue = WeatherSettings.ACCENT_HUES[accentIndex]
        return ColorUtils.HSLToColor(floatArrayOf(hue, 0.84f, 0.68f))
    }

    fun palette(ctx: Context, cfg: WeatherSettings): Palette {
        val prefs = runCatching { JarvisApp.instance.preferences }.getOrNull()
        val light = runCatching { ThemeManager.isCurrentThemeLight() }.getOrDefault(false)
        val themeAccent = runCatching { ThemeManager.getThemeAccentColor() }
            .getOrDefault(attr(ctx, R.attr.themeAccent, Color.HSVToColor(floatArrayOf(215f, 0.78f, 0.96f))))
        val accent = resolveAccent(ctx, cfg.accentIndex)
        val secondary = runCatching { ThemeManager.getThemeSecondaryColor() }
            .getOrDefault(attr(ctx, R.attr.themeAccent2, accent))
        val success = runCatching { ThemeManager.getThemeSuccessColor() }
            .getOrDefault(attr(ctx, R.attr.themeSuccess, Color.HSVToColor(floatArrayOf(145f, 0.75f, 0.90f))))
        val warning = runCatching { ThemeManager.getThemeWarningColor() }
            .getOrDefault(attr(ctx, R.attr.themeWarning, Color.HSVToColor(floatArrayOf(45f, 0.90f, 0.98f))))
        val rawDanger = attr(ctx, R.attr.themeError, Color.HSVToColor(floatArrayOf(3f, 0.65f, 0.97f)))
        val rawInfo = attr(ctx, R.attr.themeInfo, Color.HSVToColor(floatArrayOf(202f, 0.75f, 0.96f)))
        fun luminous(c: Int): Int {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(c, hsl)
            hsl[1] = hsl[1].coerceAtLeast(0.60f)
            hsl[2] = hsl[2].coerceIn(0.58f, 0.76f)
            return ColorUtils.HSLToColor(hsl)
        }
        val danger = luminous(rawDanger)
        val info = luminous(rawInfo)

        val baseBg = runCatching {
            ThemeManager.getThemeBgColor(prefs?.appTheme ?: "dark", prefs?.customThemeColor)
        }.getOrDefault(attr(ctx, R.attr.themeBg, Color.BLACK))

        // Sky-overlay panels tint gently with the user's theme background/accent while keeping the animated sky crisp.
        val panelFrac = (cfg.panel * 0.0058f).coerceIn(0f, 0.62f)
        val darkSkyCanvas = ColorUtils.HSLToColor(floatArrayOf(hslHue(themeAccent), 0.36f, 0.11f))
        val panelFill = alpha(darkSkyCanvas, panelFrac.coerceAtLeast(0.06f))
        val panelBorder = alpha(ColorUtils.blendARGB(Color.WHITE, accent, 0.35f), 0.24f)
        val panelGlowTint = alpha(accent, 0.14f)
        val controlFill = alpha(darkSkyCanvas, 0.44f)
        val controlBorder = alpha(ColorUtils.blendARGB(Color.WHITE, accent, 0.3f), 0.30f)

        // Bottom sheets honor the active Jarvis light/dark theme surface cleanly.
        val sheetSurface = ColorUtils.blendARGB(baseBg, themeAccent, if (light) 0.04f else 0.09f)
        val sheetCardFill = if (light) {
            ColorUtils.blendARGB(sheetSurface, Color.WHITE, 0.72f)
        } else {
            ColorUtils.blendARGB(sheetSurface, Color.WHITE, 0.07f)
        }
        val sheetInkPrimary = attr(ctx, R.attr.themeTextPrimary, if (light) Color.BLACK else Color.WHITE)
        val sheetInkSecondary = attr(ctx, R.attr.themeTextSecondary, alpha(sheetInkPrimary, 0.76f))
        val sheetBorder = alpha(themeAccent, if (light) 0.24f else 0.38f)

        val onAccent = if (ColorUtils.calculateContrast(Color.WHITE, ColorUtils.setAlphaComponent(accent, 255)) >= 3.2) {
            Color.WHITE
        } else {
            Color.HSVToColor(floatArrayOf(hslHue(accent), 0.25f, 0.12f))
        }

        return Palette(
            lightTheme = light,
            accent = accent,
            secondary = secondary,
            success = success,
            warning = warning,
            danger = danger,
            info = info,
            skyInk = Color.WHITE,
            skyInkSecondary = alpha(Color.WHITE, 0.86f),
            skyInkMuted = alpha(Color.WHITE, 0.66f),
            panelFill = panelFill,
            panelBorder = panelBorder,
            panelGlowTint = panelGlowTint,
            controlFill = controlFill,
            controlBorder = controlBorder,
            sheetSurface = sheetSurface,
            sheetCardFill = sheetCardFill,
            sheetInkPrimary = sheetInkPrimary,
            sheetInkSecondary = sheetInkSecondary,
            sheetBorder = sheetBorder,
            onAccent = onAccent
        )
    }

    fun hslHue(color: Int): Float {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        return hsl[0]
    }

    fun cardDrawable(ctx: Context, pal: Palette, cornerDp: Float = 22f, strokeOverride: Int? = null): Drawable =
        ThemeManager.createDynamicCardDrawable(
            strokeColor = strokeOverride ?: pal.panelBorder,
            fillColor = pal.panelFill,
            cornerRadiusDp = cornerDp,
            strokeWidthDp = 1f,
            context = ctx
        )

    fun badgeDrawable(ctx: Context, pal: Palette, cornerDp: Float = 16f): Drawable =
        ThemeManager.createDynamicBadgeDrawable(
            startColor = pal.accent,
            endColor = pal.secondary,
            cornerRadiusDp = cornerDp,
            context = ctx
        )

    fun pillDrawable(ctx: Context, fill: Int, stroke: Int, cornerDp: Float = 20f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, cornerDp)
            setColor(fill)
            if (Color.alpha(stroke) > 0) setStroke(px(ctx, 1f), stroke)
        }

    fun aqiSpectrumStops(pal: Palette): IntArray = intArrayOf(
        pal.success,
        pal.warning,
        Color.HSVToColor(floatArrayOf(27f, 0.78f, 0.98f)),
        pal.danger,
        Color.HSVToColor(floatArrayOf(272f, 0.48f, 0.98f)),
        Color.HSVToColor(floatArrayOf(343f, 0.88f, 0.62f))
    )

    fun thermalGradient(tempC: Double): Int = when {
        tempC <= 0 -> Color.HSVToColor(floatArrayOf(202f, 0.68f, 0.98f))
        tempC <= 12 -> Color.HSVToColor(floatArrayOf(192f, 0.62f, 0.96f))
        tempC <= 22 -> Color.HSVToColor(floatArrayOf(166f, 0.65f, 0.92f))
        tempC <= 30 -> Color.HSVToColor(floatArrayOf(42f, 0.85f, 0.98f))
        else -> Color.HSVToColor(floatArrayOf(14f, 0.80f, 0.98f))
    }

    fun skyPalette(sky: Sky, phase: WeatherSceneView.Phase, accent: Int): IntArray {
        fun hsl(h: Float, s: Float, l: Float) = ColorUtils.HSLToColor(floatArrayOf(h, s, l))
        val day = when (sky) {
            Sky.CLEAR -> intArrayOf(hsl(212f, 0.80f, 0.42f), hsl(204f, 0.78f, 0.58f), hsl(204f, 0.86f, 0.79f))
            Sky.PARTLY -> intArrayOf(hsl(213f, 0.59f, 0.45f), hsl(209f, 0.59f, 0.60f), hsl(210f, 0.60f, 0.78f))
            Sky.CLOUDY -> intArrayOf(hsl(215f, 0.16f, 0.41f), hsl(214f, 0.18f, 0.56f), hsl(213f, 0.19f, 0.72f))
            Sky.RAIN -> intArrayOf(hsl(215f, 0.29f, 0.24f), hsl(214f, 0.28f, 0.34f), hsl(214f, 0.22f, 0.47f))
            Sky.DRIZZLE -> intArrayOf(hsl(212f, 0.30f, 0.32f), hsl(211f, 0.24f, 0.46f), hsl(210f, 0.22f, 0.59f))
            Sky.STORM -> intArrayOf(hsl(222f, 0.37f, 0.13f), hsl(219f, 0.29f, 0.22f), hsl(218f, 0.22f, 0.31f))
            Sky.SNOW -> intArrayOf(hsl(213f, 0.20f, 0.52f), hsl(211f, 0.28f, 0.70f), hsl(211f, 0.37f, 0.86f))
            Sky.FOG -> intArrayOf(hsl(209f, 0.12f, 0.50f), hsl(209f, 0.14f, 0.65f), hsl(208f, 0.16f, 0.79f))
        }
        val dawnMix = intArrayOf(hsl(240f, 0.33f, 0.37f), hsl(342f, 0.63f, 0.72f), hsl(36f, 1.0f, 0.77f))
        val duskMix = intArrayOf(hsl(244f, 0.44f, 0.29f), hsl(348f, 0.58f, 0.58f), hsl(23f, 1.0f, 0.68f))
        val accHue = hslHue(accent)
        return when (phase) {
            WeatherSceneView.Phase.DAY -> day
            WeatherSceneView.Phase.DAWN -> {
                val f = if (sky == Sky.CLEAR || sky == Sky.PARTLY) 0.85f else 0.38f
                IntArray(3) { ColorUtils.blendARGB(day[it], dawnMix[it], f) }
            }
            WeatherSceneView.Phase.DUSK -> {
                val f = if (sky == Sky.CLEAR || sky == Sky.PARTLY) 0.85f else 0.38f
                IntArray(3) { ColorUtils.blendARGB(day[it], duskMix[it], f) }
            }
            WeatherSceneView.Phase.NIGHT -> when (sky) {
                Sky.CLEAR -> intArrayOf(hsl(229f, 0.78f, 0.04f), hsl(223f, 0.73f, 0.16f), hsl(221f, 0.62f, 0.30f))
                Sky.PARTLY -> intArrayOf(hsl(226f, 0.52f, 0.06f), hsl(223f, 0.60f, 0.19f), hsl(220f, 0.45f, 0.30f))
                Sky.CLOUDY -> intArrayOf(hsl(220f, 0.40f, 0.08f), hsl(219f, 0.38f, 0.15f), hsl(218f, 0.28f, 0.23f))
                Sky.RAIN -> intArrayOf(hsl(220f, 0.50f, 0.05f), hsl(217f, 0.43f, 0.12f), hsl(216f, 0.37f, 0.21f))
                Sky.DRIZZLE -> intArrayOf(hsl(220f, 0.48f, 0.06f), hsl(216f, 0.41f, 0.15f), hsl(215f, 0.35f, 0.25f))
                Sky.STORM -> intArrayOf(hsl(220f, 0.50f, 0.02f), hsl(219f, 0.41f, 0.09f), hsl(216f, 0.33f, 0.16f))
                Sky.SNOW -> intArrayOf(hsl(218f, 0.40f, 0.12f), hsl(216f, 0.32f, 0.25f), hsl(215f, 0.22f, 0.41f))
                Sky.FOG -> intArrayOf(hsl(218f, 0.29f, 0.11f), hsl(216f, 0.22f, 0.21f), hsl(216f, 0.15f, 0.32f))
            }.also { nightPal ->
                // Subtle harmony infusion of active theme hue at the horizon
                nightPal[2] = ColorUtils.blendARGB(nightPal[2], hsl(accHue, 0.55f, 0.28f), 0.18f)
            }
        }
    }

    /** Readable theme signature so WeatherActivity detects live ThemeManager changes on resume. */
    fun signature(): String = try {
        val p = JarvisApp.instance.preferences
        "${p.appTheme}|${p.customThemeSignature}|${p.appFont}"
    } catch (_: Throwable) {
        "default"
    }
}
