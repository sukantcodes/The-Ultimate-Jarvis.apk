package com.jarvis.assistant.ui.clay

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Claymorphism belongs to exactly three themes: Clean Dark, Clean White and Venom Black. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClayModeTest {

    @Test fun onlyTheThreeFlatThemesAreClay() {
        assertEquals(ClayMode.Look.CLEAN_DARK, ClayMode.lookForKey("clean_dark"))
        assertEquals(ClayMode.Look.CLEAN_LIGHT, ClayMode.lookForKey("clean_light"))
        assertEquals(ClayMode.Look.VENOM, ClayMode.lookForKey("venom"))
        for (other in listOf("dark", "light", "red", "ultron", "sunset", "crystal", "custom", "", null)) {
            assertNull("$other must keep its own look", ClayMode.lookForKey(other))
        }
    }

    @Test fun paletteMatchesEachThemesCanvas() {
        assertEquals(Color.parseColor("#131314"), ClayMode.paletteFor(ClayMode.Look.CLEAN_DARK).bg)
        assertEquals(Color.parseColor("#FAF9F5"), ClayMode.paletteFor(ClayMode.Look.CLEAN_LIGHT).bg)
        assertEquals(Color.BLACK, ClayMode.paletteFor(ClayMode.Look.VENOM).bg)
        assertTrue(ClayMode.paletteFor(ClayMode.Look.CLEAN_LIGHT).isLight)
        assertFalse(ClayMode.paletteFor(ClayMode.Look.CLEAN_DARK).isLight)
        assertFalse(ClayMode.paletteFor(ClayMode.Look.VENOM).isLight)
    }

    @Test fun venomStaysMonochromeBlackAndWhite() {
        val p = ClayMode.paletteFor(ClayMode.Look.VENOM)
        for (c in listOf(p.bodyTop, p.bodyBottom, p.wellTop, p.wellBottom, p.accentTop, p.accentBottom)) {
            assertEquals(Color.red(c), Color.green(c))
            assertEquals(Color.green(c), Color.blue(c))
        }
    }

    @Test fun pillowIsLitOnTopAndShadedBelow() {
        val (top, bottom) = ClayMode.pillow(Color.parseColor("#8AB4F8"))
        val lum = { c: Int -> androidx.core.graphics.ColorUtils.calculateLuminance(c) }
        assertTrue(lum(top) > lum(bottom))
    }

    @Test fun drawableRendersAtAnySizeWithoutCrashing() {
        val ctx = RuntimeEnvironment.getApplication()
        val d = ctx.resources.displayMetrics.density
        for (role in ClayDrawable.Role.values()) {
            val clay = ClayDrawable(d, role, 24f * d, 0, false, ClayMode.paletteFor(ClayMode.Look.CLEAN_DARK))
            assertNotNull(clay)
            for ((w, h) in listOf(40 to 40, 320 to 96, 1080 to 900, 2 to 2)) {
                clay.setBounds(0, 0, w, h)
                val bmp = android.graphics.Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
                clay.draw(android.graphics.Canvas(bmp))
            }
        }
    }
}
