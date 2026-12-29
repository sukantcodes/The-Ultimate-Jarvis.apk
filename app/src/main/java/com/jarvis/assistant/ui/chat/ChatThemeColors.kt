package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.util.ThemeManager

/**
 * Shared dynamic theme token resolver and contrast helper for all ChatBox UI surfaces.
 * Resolves colors directly from the active JARVIS theme attributes and [ThemeManager]
 * so zero static colors leak into light, dark, sunset, ruby, crystal, or custom palettes.
 */
internal object ChatThemeColors {

    @ColorInt
    fun attr(context: Context, @AttrRes attrRes: Int, @ColorInt fallback: Int = Color.GRAY): Int {
        val tv = TypedValue()
        if (!context.theme.resolveAttribute(attrRes, tv, true)) return fallback
        return if (tv.resourceId != 0) {
            try {
                ContextCompat.getColor(context, tv.resourceId)
            } catch (_: Exception) {
                tv.data
            }
        } else {
            tv.data
        }
    }

    fun isLight(context: Context): Boolean = try {
        ThemeManager.isCurrentThemeLight()
    } catch (_: Throwable) {
        val bg = attr(context, R.attr.themeBg, Color.BLACK)
        Color.alpha(bg) > 0 && ColorUtils.calculateLuminance(bg) > 0.5
    }

    @ColorInt
    fun accent(context: Context): Int = try {
        ThemeManager.getThemeAccentColor()
    } catch (_: Throwable) {
        attr(context, R.attr.themeAccent, attr(context, com.google.android.material.R.attr.colorPrimary, Color.GRAY))
    }

    @ColorInt
    fun secondary(context: Context): Int = try {
        ThemeManager.getThemeSecondaryColor()
    } catch (_: Throwable) {
        attr(context, R.attr.themeAccent2, accent(context))
    }

    @ColorInt
    fun success(context: Context): Int = attr(
        context,
        R.attr.themeSuccess,
        try { ThemeManager.getThemeSuccessColor() } catch (_: Throwable) { accent(context) }
    )

    @ColorInt
    fun warning(context: Context): Int = attr(
        context,
        R.attr.themeWarning,
        try { ThemeManager.getThemeWarningColor() } catch (_: Throwable) { accent(context) }
    )

    @ColorInt
    fun error(context: Context): Int = attr(
        context,
        R.attr.themeError,
        attr(context, com.google.android.material.R.attr.colorError, warning(context))
    )

    @ColorInt
    fun textPrimary(context: Context): Int = attr(
        context,
        R.attr.themeTextPrimary,
        if (isLight(context)) Color.BLACK else Color.WHITE
    )

    @ColorInt
    fun textSecondary(context: Context): Int = attr(
        context,
        R.attr.themeTextSecondary,
        ColorUtils.setAlphaComponent(textPrimary(context), 196)
    )

    @ColorInt
    fun textMuted(context: Context): Int = attr(
        context,
        R.attr.themeTextMuted,
        ColorUtils.setAlphaComponent(textPrimary(context), 145)
    )

    @ColorInt
    fun cardBorder(context: Context): Int = attr(
        context,
        R.attr.themeCardBorder,
        ColorUtils.setAlphaComponent(accent(context), 96)
    )

    @ColorInt
    fun chipBg(context: Context): Int = attr(
        context,
        R.attr.themeChipBg,
        ColorUtils.setAlphaComponent(textPrimary(context), 24)
    )

    @ColorInt
    fun opaqueThemeBase(context: Context): Int {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Throwable) { null }
        val key = try {
            ThemeManager.liveThemeKey()
        } catch (_: Throwable) {
            prefs?.appTheme ?: if (isLight(context)) "light" else "dark"
        }
        return try {
            ThemeManager.getThemeBgColor(key, prefs?.customThemeColor)
        } catch (_: Throwable) {
            attr(context, com.google.android.material.R.attr.colorSurfaceVariant, if (isLight(context)) Color.WHITE else Color.BLACK)
        }
    }

    /** Returns an opaque, subtly tinted surface suitable for modal bottom sheets on any theme (including Crystal/Custom). */
    @ColorInt
    fun sheetSurfaceColor(context: Context): Int {
        val base = opaqueThemeBase(context)
        val acc = accent(context)
        val light = isLight(context)
        return ColorUtils.blendARGB(base, acc, if (light) 0.04f else 0.08f)
    }

    /** Returns an inset card background for inside modal sheets that contrasts cleanly on both Light and Dark themes. */
    @ColorInt
    fun sheetCardFillColor(context: Context): Int {
        val base = sheetSurfaceColor(context)
        val light = isLight(context)
        // Light, clean Muse-like cards: a whisper of lift over
        // the canvas, never a heavy slab (12220 video).
        return if (light) {
            ColorUtils.blendARGB(base, Color.WHITE, 0.45f)
        } else {
            ColorUtils.blendARGB(base, Color.WHITE, 0.035f)
        }
    }

    @ColorInt
    fun sheetSubtleFillColor(context: Context): Int {
        val base = sheetSurfaceColor(context)
        val light = isLight(context)
        return if (light) {
            ColorUtils.blendARGB(base, Color.BLACK, 0.04f)
        } else {
            ColorUtils.blendARGB(base, Color.WHITE, 0.05f)
        }
    }

    /** Returns whichever of [lightInk] or [darkInk] achieves higher WCAG contrast over [backgroundColor]. */
    @ColorInt
    fun onColor(
        @ColorInt backgroundColor: Int,
        @ColorInt lightInk: Int = Color.WHITE,
        @ColorInt darkInk: Int = Color.rgb(15, 23, 42)
    ): Int {
        val opaqueBg = ColorUtils.setAlphaComponent(backgroundColor, 255)
        val contrastLight = ColorUtils.calculateContrast(lightInk, opaqueBg)
        val contrastDark = ColorUtils.calculateContrast(darkInk, opaqueBg)
        if (contrastLight >= 4.5 || contrastDark >= 4.5) {
            return if (contrastLight >= contrastDark) lightInk else darkInk
        }
        val pureLight = ColorUtils.calculateContrast(Color.WHITE, opaqueBg)
        val pureDark = ColorUtils.calculateContrast(Color.BLACK, opaqueBg)
        return if (pureLight >= pureDark) Color.WHITE else Color.BLACK
    }

    /**
     * Ink for glyphs drawn directly on a solid accent-tinted swatch, such as the tick and
     * cross inside a filled to-do checkbox or a solid state pill.
     *
     * Light themes keep their own dark primary ink as the dark candidate so a filled chip
     * matches the surrounding ChatBox type instead of jumping to a different near-black.
     * On dark themes the theme ink is already light, so the neutral slate candidate is used
     * to guarantee a readable glyph on a bright accent fill. Either way the winner is chosen
     * by real WCAG contrast in [onColor], never assumed.
     */
    @ColorInt
    fun onAccent(context: Context, @ColorInt swatchColor: Int): Int {
        val themeInk = textPrimary(context)
        val darkCandidate = if (isLight(context)) themeInk else Color.rgb(15, 23, 42)
        val lightCandidate = if (isLight(context)) Color.WHITE else themeInk
        return onColor(swatchColor, lightCandidate, darkCandidate)
    }

    /**
     * Darkens or lightens [color] until it is readable on the active theme surface.
     * Use it for status text that carries its own hue (green, amber, red).
     */
    @ColorInt
    fun readableOnBase(context: Context, @ColorInt color: Int): Int {
        val bg = opaqueThemeBase(context)
        val light = isLight(context)
        var ink = ColorUtils.setAlphaComponent(color, 255)
        repeat(10) {
            if (ColorUtils.calculateContrast(ink, bg) >= 4.5f) return ink
            ink = ColorUtils.blendARGB(ink, if (light) Color.BLACK else Color.WHITE, 0.15f)
        }
        return onColor(bg)
    }

    /** Computes a readable text color on top of a translucent tinted fill composited over [backdropColor]. */
    @ColorInt
    fun readableInkOverTint(
        context: Context,
        @ColorInt tintColor: Int,
        alphaFraction: Float,
        @ColorInt backdropColor: Int = opaqueThemeBase(context)
    ): Int {
        val composited = ColorUtils.blendARGB(
            ColorUtils.setAlphaComponent(backdropColor, 255),
            ColorUtils.setAlphaComponent(tintColor, 255),
            alphaFraction.coerceIn(0f, 1f)
        )
        val primary = textPrimary(context)
        if (ColorUtils.calculateContrast(primary, composited) >= 4.5) {
            return primary
        }
        return onColor(composited)
    }

    fun cardDrawable(
        context: Context,
        @ColorInt fillColor: Int,
        @ColorInt strokeColor: Int,
        cornerRadiusDp: Float = 14f,
        strokeWidthDp: Float = 1f
    ): Drawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusDp * d
            setColor(fillColor)
            setStroke((strokeWidthDp * d).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun circleDrawable(
        context: Context,
        @ColorInt fillColor: Int,
        @ColorInt strokeColor: Int = Color.TRANSPARENT,
        strokeWidthDp: Float = 1f
    ): Drawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            if (Color.alpha(strokeColor) > 0) {
                setStroke((strokeWidthDp * d).toInt().coerceAtLeast(1), strokeColor)
            }
        }
    }

    fun pillDrawable(
        context: Context,
        @ColorInt startColor: Int,
        @ColorInt endColor: Int = startColor,
        cornerRadiusDp: Float = 16f,
        @ColorInt strokeColor: Int = Color.TRANSPARENT,
        strokeWidthDp: Float = 1f
    ): Drawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(startColor, endColor)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusDp * d
            if (Color.alpha(strokeColor) > 0) {
                setStroke((strokeWidthDp * d).toInt().coerceAtLeast(1), strokeColor)
            }
        }
    }

    fun applyBottomSheetSurface(dialog: BottomSheetDialog, contentRoot: View) {
        val ctx = contentRoot.context
        val d = ctx.resources.displayMetrics.density
        val surface = sheetSurfaceColor(ctx)
        val border = ColorUtils.setAlphaComponent(accent(ctx), if (isLight(ctx)) 48 else 68)
        contentRoot.setBackgroundColor(Color.TRANSPARENT)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet) ?: return@setOnShowListener
            val radius = 28f * d
            val shape = ShapeAppearanceModel.builder()
                .setTopLeftCorner(CornerFamily.ROUNDED, radius)
                .setTopRightCorner(CornerFamily.ROUNDED, radius)
                .setBottomLeftCorner(CornerFamily.ROUNDED, 0f)
                .setBottomRightCorner(CornerFamily.ROUNDED, 0f)
                .build()
            sheet.background = MaterialShapeDrawable(shape).apply {
                fillColor = ColorStateList.valueOf(surface)
                strokeColor = ColorStateList.valueOf(border)
                strokeWidth = 1f * d
            }
            sheet.clipToOutline = true
        }
    }

    /** Returns a snapshot key of the active appearance settings for reactive UI refreshes. */
    fun signature(): String = try {
        val p = JarvisApp.instance.preferences
        "${ThemeManager.liveThemeKey()}|${p.customThemeSignature}|${p.liquidGlassEnabled}|${p.liquidGlassStrength}"
    } catch (_: Throwable) {
        "default"
    }
}
