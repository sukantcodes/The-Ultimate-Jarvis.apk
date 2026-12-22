package com.jarvis.assistant.identity

import android.graphics.Bitmap
import android.graphics.Canvas
import com.jarvis.assistant.identity.hud.AIHudRendererFactory
import com.jarvis.assistant.identity.hud.HudRenderState
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders every new identity's real Canvas HUD into an offscreen Bitmap under Robolectric,
 * verifies non-empty rendering, verifies pairwise visual distinctness across all six new HUDs,
 * and exports PNG preview frames when possible for manual visual inspection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityHudRenderTest {

    private fun renderToBitmap(id: AIIdentityId, state: AIIdentityState, amp: Float = 0.65f, size: Int = 256): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val profile = AIIdentityRegistry.get(id)
        canvas.drawColor(profile.palette.background)
        val renderer = AIHudRendererFactory.create(id)
        renderer.onSizeChanged(size, size, 2.0f)
        val renderState = HudRenderState().apply {
            timeSec = 1.75f
            stateTimeSec = if (state == AIIdentityState.ACTIVATING) 0.55f else 0.45f
            this.state = state
            stateProgress = if (state == AIIdentityState.ACTIVATING || state == AIIdentityState.DEACTIVATING) 0.62f else 0.72f
            activation = when (state) {
                AIIdentityState.DORMANT -> 0f
                AIIdentityState.ACTIVATING -> 0.62f
                else -> 1f
            }
            deactivation = if (state == AIIdentityState.DEACTIVATING) 0.52f else 0f
            interrupted = if (state == AIIdentityState.INTERRUPTED) 0.65f else 0f
            amplitude = amp
            bass = amp * 0.85f
            mid = amp * 0.92f
            high = amp * 0.70f
            audioActive = amp > 0.01f
            quality = HudQuality.BALANCED
            intensity = 1.0f
            isPreview = false
        }
        renderer.draw(canvas, size.toFloat(), size.toFloat(), 2.0f, renderState)
        renderer.release()
        return bmp
    }

    private fun pixelDifferenceFraction(a: Bitmap, b: Bitmap): Double {
        val w = a.width
        val h = a.height
        val pa = IntArray(w * h)
        val pb = IntArray(w * h)
        a.getPixels(pa, 0, w, 0, 0, w, h)
        b.getPixels(pb, 0, w, 0, 0, w, h)
        var diff = 0
        for (i in pa.indices) {
            val dr = kotlin.math.abs(((pa[i] shr 16) and 0xFF) - ((pb[i] shr 16) and 0xFF))
            val dg = kotlin.math.abs(((pa[i] shr 8) and 0xFF) - ((pb[i] shr 8) and 0xFF))
            val db = kotlin.math.abs((pa[i] and 0xFF) - (pb[i] and 0xFF))
            if (dr + dg + db > 18) diff++
        }
        return diff.toDouble() / pa.size.toDouble()
    }

    @Test
    fun everyIdentityUsesDistinctHudRendererClass() {
        val rendererClasses = AIIdentityId.ALL.map { AIHudRendererFactory.create(it)::class.java }
        assertTrue("Every identity (10) must have its own dedicated HUD renderer class", rendererClasses.toSet().size == 10)
    }

    @Test
    fun allSevenNewHudsRenderDistinctFramesAndStatesWithoutCrashing() {
        val outDir = File("build/reports/identity_huds").apply { mkdirs() }
        val bitmaps = LinkedHashMap<AIIdentityId, Bitmap>()

        for (id in AIIdentityId.NEW_IDENTITIES) {
            val speaking = renderToBitmap(id, AIIdentityState.SPEAKING, amp = 0.72f)
            val listening = renderToBitmap(id, AIIdentityState.LISTENING, amp = 0.45f)
            val thinking = renderToBitmap(id, AIIdentityState.THINKING, amp = 0f)
            val idle = renderToBitmap(id, AIIdentityState.IDLE, amp = 0f)
            val error = renderToBitmap(id, AIIdentityState.ERROR, amp = 0f)
            val activating = renderToBitmap(id, AIIdentityState.ACTIVATING, amp = 0f)
            val interrupted = renderToBitmap(id, AIIdentityState.INTERRUPTED, amp = 0f)
            val deactivating = renderToBitmap(id, AIIdentityState.DEACTIVATING, amp = 0f)

            // Verify non-blank canvas (differs from solid background)
            val bgOnly = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(AIIdentityRegistry.palette(id).background)
            }
            val coverage = pixelDifferenceFraction(speaking, bgOnly)
            assertTrue("${id.displayName} HUD rendered too little content (coverage=$coverage)", coverage > 0.04)

            // Verify mid-activation and deactivation differ visibly from full speaking state
            assertTrue(
                "${id.displayName} mid-activation should differ from full speaking frame",
                pixelDifferenceFraction(activating, speaking) > 0.02
            )
            assertTrue(
                "${id.displayName} deactivation should differ from idle frame",
                pixelDifferenceFraction(deactivating, idle) > 0.02
            )

            // Verify lifecycle states don't crash
            assertTrue(
                listening.width == 256 && thinking.height == 256 && error.height == 256 &&
                    interrupted.height == 256 && activating.height == 256 && deactivating.height == 256
            )

            // Export PNG previews for inspection
            runCatching {
                FileOutputStream(File(outDir, "hud_${id.key}.png")).use { fos ->
                    speaking.compress(Bitmap.CompressFormat.PNG, 95, fos)
                }
                FileOutputStream(File(outDir, "hud_${id.key}_activating.png")).use { fos ->
                    activating.compress(Bitmap.CompressFormat.PNG, 95, fos)
                }
            }
            bitmaps[id] = speaking
        }

        // Pairwise distinctness check across all 7 new HUDs (21 pairs, including VENOM vs FRIDAY/ARES/HAL)
        val ids = AIIdentityId.NEW_IDENTITIES
        assertTrue("Expected 7 new identities including VENOM", ids.size == 7 && AIIdentityId.VENOM in ids)
        for (i in ids.indices) {
            for (j in i + 1 until ids.size) {
                val a = ids[i]
                val b = ids[j]
                val diff = pixelDifferenceFraction(bitmaps.getValue(a), bitmaps.getValue(b))
                assertTrue("${a.displayName} and ${b.displayName} HUDs are not sufficiently distinct (diff=$diff)", diff > 0.25)
            }
        }
    }
}
