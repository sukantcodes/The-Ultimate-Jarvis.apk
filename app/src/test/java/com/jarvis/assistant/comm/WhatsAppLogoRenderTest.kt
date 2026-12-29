package com.jarvis.assistant.comm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.ImageView
import androidx.appcompat.content.res.AppCompatResources
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.connectors.WhatsAppBrandIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Verifies the rendered WhatsApp connector logo produces visible, non-transparent #25D366 green
 * and #FFFFFF glyph pixels in both light and dark themes with zero tint or color filter applied.
 * Uses Robolectric NATIVE (Skia) graphics mode so VectorDrawable paths rasterize identically to Android.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WhatsAppLogoRenderTest {

    @Test
    fun drawableRendersBrandGreenAndWhiteInDarkTheme() {
        val ctx = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_JarvisAssistant_Dark)
        verifyTileRendering(ctx, "dark_40dp", 40)
        verifyTileRendering(ctx, "dark_46dp", 46)
    }

    @Test
    fun drawableRendersBrandGreenAndWhiteInLightTheme() {
        val ctx = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_JarvisAssistant)
        verifyTileRendering(ctx, "light_40dp", 40)
        verifyTileRendering(ctx, "light_46dp", 46)
    }

    @Test
    fun rawDrawableResolvesWithoutThemeAttributeCrash() {
        val app = RuntimeEnvironment.getApplication()
        val drawable = AppCompatResources.getDrawable(app, R.drawable.ic_conn_whatsapp)
        assertNotNull("ic_conn_whatsapp must resolve in bare Application context without theme attrs", drawable)
    }

    private fun verifyTileRendering(ctx: Context, label: String, sizeDp: Int) {
        val tile = WhatsAppBrandIcon.createTile(ctx, sizeDp)
        assertEquals(1f, tile.alpha, 0.001f)
        val img = tile.getChildAt(0) as ImageView
        assertNull("$label: ImageView must not have an inherited tint", img.imageTintList)
        assertNull("$label: ImageView must not have an inherited colorFilter", img.colorFilter)
        assertEquals(1f, img.alpha, 0.001f)
        assertNotNull("$label: drawable must be non-null", img.drawable)

        val sizePx = 96
        tile.measure(
            View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY)
        )
        tile.layout(0, 0, sizePx, sizePx)

        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        tile.draw(Canvas(bmp))

        var opaqueCount = 0
        var greenCount = 0
        var whiteCount = 0
        for (y in 0 until sizePx) {
            for (x in 0 until sizePx) {
                val px = bmp.getPixel(x, y)
                val a = Color.alpha(px)
                if (a > 200) {
                    opaqueCount++
                    val r = Color.red(px)
                    val g = Color.green(px)
                    val b = Color.blue(px)
                    // Close to #25D366 (37, 211, 102)
                    if (abs(r - 37) < 40 && abs(g - 211) < 40 && abs(b - 102) < 40) greenCount++
                    // Close to #FFFFFF (255, 255, 255)
                    if (r > 220 && g > 220 && b > 220) whiteCount++
                }
            }
        }
        val total = sizePx * sizePx
        assertTrue("$label: expected >50% opaque pixels, got $opaqueCount/$total", opaqueCount > total / 2)
        assertTrue("$label: expected visible WhatsApp green (#25D366) pixels, got $greenCount", greenCount > total / 4)
        assertTrue("$label: expected visible white glyph (#FFFFFF) pixels, got $whiteCount", whiteCount > 100)
    }
}
