package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import com.jarvis.assistant.R
import com.jarvis.assistant.util.ThemeManager

/** Every MindFresh colour comes from the active JARVIS theme, so a theme change restyles the games too. */
class PlayPalette(context: Context) {
    val accent: Int = ThemeManager.getThemeAccentColor()
    val secondary: Int = ThemeManager.getThemeSecondaryColor()
    val success: Int = ThemeManager.getThemeSuccessColor()
    val warning: Int = ThemeManager.getThemeWarningColor()
    val bg: Int = MaterialColors.getColor(context, R.attr.themeBg, Color.BLACK)
    val card: Int = MaterialColors.getColor(context, R.attr.themeCardBg, Color.DKGRAY)
    val border: Int = MaterialColors.getColor(context, R.attr.themeCardBorder, Color.GRAY)
    val text: Int = MaterialColors.getColor(context, R.attr.themeTextPrimary, Color.WHITE)
    val textSecondary: Int = MaterialColors.getColor(context, R.attr.themeTextSecondary, Color.LTGRAY)

    val boardLight: Int = ColorUtils.blendARGB(card, text, 0.16f)
    val boardDark: Int = ColorUtils.blendARGB(card, accent, 0.30f)
    val frame: Int = ColorUtils.blendARGB(card, bg, 0.45f)

    /** Colour for the player in [index] when [count] players are in the game (two players sit opposite on the colour wheel). */
    fun player(index: Int, count: Int): Int {
        val step = if (count <= 2) 180f else 90f
        val hsv = FloatArray(3)
        Color.colorToHSV(accent, hsv)
        hsv[0] = (hsv[0] + index * step) % 360f
        hsv[1] = hsv[1].coerceIn(0.55f, 0.90f)
        hsv[2] = hsv[2].coerceIn(0.78f, 1f)
        return Color.HSVToColor(hsv)
    }

    /** Ludo seat colours: four evenly spaced hues regardless of how many people play. */
    fun seat(seat: Int): Int = player(seat, 4)

    fun lighten(color: Int, amount: Float): Int = ColorUtils.blendARGB(color, Color.WHITE, amount)
    fun darken(color: Int, amount: Float): Int = ColorUtils.blendARGB(color, Color.BLACK, amount)
    fun blend(a: Int, b: Int, t: Float): Int = ColorUtils.blendARGB(a, b, t)
    fun alpha(color: Int, a: Int): Int = ColorUtils.setAlphaComponent(color, a)
}
