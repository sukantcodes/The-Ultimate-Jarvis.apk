package com.jarvis.assistant.util

import android.graphics.Color
import android.util.TypedValue
import android.view.ContextThemeWrapper
import com.jarvis.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Pitch Venom Black: true black, strictly monochrome, no glow. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VenomThemeTest {

    private fun colorOf(theme: android.content.res.Resources.Theme, attr: Int): Int {
        val tv = TypedValue()
        assertTrue("attribute $attr must resolve", theme.resolveAttribute(attr, tv, true))
        assertTrue("attribute $attr must be a colour", tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT)
        return tv.data
    }

    private fun venomTheme() = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_JarvisAssistant_Venom).theme

    @Test fun backgroundsAreTruePitchBlack() {
        val t = venomTheme()
        for (attr in listOf(R.attr.themeBg, R.attr.themeSurface, R.attr.themeCardBg, R.attr.themeDockBg)) {
            assertEquals(Color.BLACK, colorOf(t, attr))
        }
        assertEquals(Color.BLACK, ThemeManager.getThemeBgColor("venom", null))
    }

    @Test fun everyThemeColourIsGreyOrWhiteNeverTinted() {
        val t = venomTheme()
        val attrs = listOf(
            R.attr.themeBg, R.attr.themeSurface, R.attr.themeCardBg, R.attr.themeCardBorder, R.attr.themeChipBg, R.attr.themeInputBg,
            R.attr.themeTextPrimary, R.attr.themeTextSecondary, R.attr.themeTextMuted,
            R.attr.themeAccent, R.attr.themeAccent1, R.attr.themeAccent2, R.attr.themeAccent3, R.attr.themeAccentLight,
            R.attr.themeSuccess, R.attr.themeWarning, R.attr.themeError, R.attr.themeInfo, R.attr.themeNeutral,
            R.attr.themeSuccessContainer, R.attr.themeWarningContainer, R.attr.themeErrorContainer, R.attr.themeInfoContainer
        )
        for (a in attrs) {
            val c = colorOf(t, a)
            assertTrue("colour ${Integer.toHexString(c)} has a tint", Color.red(c) == Color.green(c) && Color.green(c) == Color.blue(c))
        }
    }

    @Test fun noGlowOrGlassSurfaces() {
        val t = venomTheme()
        // glass specular highlight is fully transparent, card/dock glass gradients are flat black
        assertEquals(0, Color.alpha(colorOf(t, R.attr.themeGlassSpecular)))
        assertEquals(colorOf(t, R.attr.themeCardGlassStart), colorOf(t, R.attr.themeCardGlassEnd))
        assertEquals(colorOf(t, R.attr.themeDockGlassStart), colorOf(t, R.attr.themeDockGlassEnd))
    }

    @Test fun orbIsWhiteAndGreyOnly() {
        val (isLight, first, second) = ThemeManager.getOrbThemeSpec("venom")
        assertFalse(isLight)
        assertEquals("#FFFFFF", first)
        assertEquals("#8C8C8C", second)
    }

    @Test fun themeKeyIsRecognised() {
        assertTrue(VenomMode.isKey("venom"))
        assertFalse(VenomMode.isKey("clean_dark"))
        assertFalse(VenomMode.isKey(null))
    }
}
