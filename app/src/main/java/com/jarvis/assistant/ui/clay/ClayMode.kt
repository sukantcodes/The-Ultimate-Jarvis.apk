package com.jarvis.assistant.ui.clay

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.JarvisApp

/**
 * Claymorphism for the three flat themes: Clean Dark, Clean White (key "clean_light") and Venom Black.
 *
 * Every other theme keeps its own look. While one of these three is selected, [ClayMode.active] is true and every card,
 * button, field, dialog and sheet in the app is drawn as soft, inflated clay by [ClayDrawable] (applied app-wide by
 * [ClayPolish]).
 */
object ClayMode {

    enum class Look(val key: String) { CLEAN_DARK("clean_dark"), CLEAN_LIGHT("clean_light"), VENOM("venom") }

    /**
     * The colours of one clay material. Clay is built from five light effects: a soft dark shadow under the shape, a soft
     * light glow above it, a puffy gradient body, a bright inner edge on the lit side and a dark inner edge on the far side.
     */
    class Palette(
        val look: Look,
        val isLight: Boolean,
        val bg: Int,
        val bodyTop: Int,
        val bodyBottom: Int,
        val wellTop: Int,
        val wellBottom: Int,
        val outerDark: Int,
        val outerLight: Int,
        val innerLight: Int,
        val innerDark: Int,
        val sheen: Int,
        val rim: Int,
        val accentTop: Int,
        val accentBottom: Int,
        val onAccent: Int
    )

    private val CLEAN_DARK = Palette(
        look = Look.CLEAN_DARK, isLight = false,
        bg = 0xFF131314.toInt(),
        bodyTop = 0xFF2D3035.toInt(), bodyBottom = 0xFF202225.toInt(),
        wellTop = 0xFF0E0F10.toInt(), wellBottom = 0xFF17181A.toInt(),
        outerDark = 0xB8000000.toInt(), outerLight = 0x16FFFFFF,
        innerLight = 0x36FFFFFF, innerDark = 0x70000000,
        sheen = 0x12FFFFFF, rim = 0x10FFFFFF,
        accentTop = 0xFF9DC1FC.toInt(), accentBottom = 0xFF6D9CE6.toInt(), onAccent = 0xFF062E6F.toInt()
    )

    private val CLEAN_LIGHT = Palette(
        look = Look.CLEAN_LIGHT, isLight = true,
        bg = 0xFFFAF9F5.toInt(),
        bodyTop = 0xFFFFFFFF.toInt(), bodyBottom = 0xFFF1EEE6.toInt(),
        wellTop = 0xFFE7E3D8.toInt(), wellBottom = 0xFFF5F2EB.toInt(),
        outerDark = 0x558A7B5E, outerLight = 0xFFFFFFFF.toInt(),
        innerLight = 0xFFFFFFFF.toInt(), innerDark = 0x3A9C8F73,
        sheen = 0x30FFFFFF, rim = 0x145A4A2A,
        accentTop = 0xFFDB7C5D.toInt(), accentBottom = 0xFFBA563A.toInt(), onAccent = 0xFFFFFFFF.toInt()
    )

    // True black has no room for a dark shadow, so Venom builds its depth from light: a faint halo, bright lit edges and a
    // deep inner shade, which is also what reads best on an AMOLED panel.
    private val VENOM = Palette(
        look = Look.VENOM, isLight = false,
        bg = 0xFF000000.toInt(),
        bodyTop = 0xFF1C1C1C.toInt(), bodyBottom = 0xFF0B0B0B.toInt(),
        wellTop = 0xFF000000.toInt(), wellBottom = 0xFF0E0E0E.toInt(),
        outerDark = 0xFF000000.toInt(), outerLight = 0x26FFFFFF,
        innerLight = 0x42FFFFFF, innerDark = 0xD0000000.toInt(),
        sheen = 0x16FFFFFF, rim = 0x1CFFFFFF,
        accentTop = 0xFFFFFFFF.toInt(), accentBottom = 0xFFC9C9C9.toInt(), onAccent = 0xFF000000.toInt()
    )

    fun paletteFor(look: Look): Palette = when (look) {
        Look.CLEAN_DARK -> CLEAN_DARK
        Look.CLEAN_LIGHT -> CLEAN_LIGHT
        Look.VENOM -> VENOM
    }

    fun lookForKey(key: String?): Look? = Look.values().firstOrNull { it.key == key }

    @Volatile private var cachedLook: Look? = null
    @Volatile private var checkedAt = 0L

    /** The active clay look, or null when another theme is selected. Cached briefly so hot paths never read preferences. */
    fun look(): Look? {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - checkedAt > 400L) {
            cachedLook = lookForKey(currentThemeKey())
            checkedAt = now
        }
        return cachedLook
    }

    fun active(): Boolean = look() != null

    fun palette(): Palette? = look()?.let(::paletteFor)

    /** Forgets the cached answer, so the next call reads the theme again (used right after the theme changes). */
    fun invalidate() { checkedAt = 0L }

    private fun currentThemeKey(): String? = try {
        com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(JarvisApp.instance)
    } catch (_: Throwable) {
        try { JarvisApp.instance.preferences.appTheme } catch (_: Throwable) { null }
    }

    /** A clay pillow colour for [base]: a lit top and a shaded bottom of the same hue. */
    fun pillow(base: Int): Pair<Int, Int> {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(base, hsl)
        val top = floatArrayOf(hsl[0], hsl[1], (hsl[2] + 0.07f).coerceAtMost(0.97f))
        val bottom = floatArrayOf(hsl[0], hsl[1], (hsl[2] - 0.08f).coerceAtLeast(0.03f))
        val alpha = Color.alpha(base)
        return ColorUtils.setAlphaComponent(ColorUtils.HSLToColor(top), alpha) to
            ColorUtils.setAlphaComponent(ColorUtils.HSLToColor(bottom), alpha)
    }
}
