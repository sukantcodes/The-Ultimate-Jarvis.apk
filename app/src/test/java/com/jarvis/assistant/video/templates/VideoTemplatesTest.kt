package com.jarvis.assistant.video.templates

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.BackgroundMediaSource
import com.jarvis.assistant.video.engine.FrameTimelineMath
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VideoTemplatesTest {

    @Test
    fun palettesAndMarcoColors_matchExactWrittenHexSpec() {
        assertEquals(0xFF101014.toInt(), VideoPalettes.MIDNIGHT_GOLD.backgroundColor)
        assertEquals(0xFFFFFFFF.toInt(), VideoPalettes.MIDNIGHT_GOLD.textColor)
        assertEquals(0xFFF3BF4C.toInt(), VideoPalettes.MIDNIGHT_GOLD.accentColor)

        assertEquals(0xFF0B1D2A.toInt(), VideoPalettes.OCEAN_DEEP.backgroundColor)
        assertEquals(0xFFFFFFFF.toInt(), VideoPalettes.OCEAN_DEEP.textColor)
        assertEquals(0xFF4CC3E8.toInt(), VideoPalettes.OCEAN_DEEP.accentColor)

        assertEquals(0xFF2C2830.toInt(), VideoPalettes.VELVET_ROOM.backgroundColor)
        assertEquals(0xFFF5EFE6.toInt(), VideoPalettes.VELVET_ROOM.textColor)
        assertEquals(0xFFF3BF4C.toInt(), VideoPalettes.VELVET_ROOM.accentColor)

        assertEquals(0xFFF3EADB.toInt(), VideoPalettes.FRESH_PAPER.backgroundColor)
        assertEquals(0xFF1B274A.toInt(), VideoPalettes.FRESH_PAPER.textColor)
        assertEquals(0xFFFF7E50.toInt(), VideoPalettes.FRESH_PAPER.accentColor)

        assertEquals(0xFFFFD21F.toInt(), VideoPalettes.MarcoNeonColors.colorForPhrase(0, 4))
        assertEquals(0xFF4CC3E8.toInt(), VideoPalettes.MarcoNeonColors.colorForPhrase(1, 4))
        assertEquals(0xFF6DEE50.toInt(), VideoPalettes.MarcoNeonColors.colorForPhrase(2, 4))
        assertEquals(0xFFFF1E2D.toInt(), VideoPalettes.MarcoNeonColors.colorForPhrase(3, 4))
    }

    @Test
    fun scriptPhraseBuilder_preservesExactSpellingAcrossScripts() {
        val scriptA = "Build your empire.\nZero excuses left.\nStart right now!"
        val timingsA = TemplateRegistry.buildProportionalTimings(scriptA, 4_500L)
        val phrasesA = ScriptPhraseBuilder.buildPhrases(scriptA, timingsA, 4_500L)

        assertEquals(3, phrasesA.size)
        assertTrue(phrasesA.last().isFinalImpact)
        assertEquals(
            scriptA.trim().split(Regex("\\s+")),
            phrasesA.flatMap { it.words }.map { it.text }
        )

        // Quality gate rejects mutated spelling
        val badTimings = timingsA.mapIndexed { i, w -> if (i == 0) w.copy(text = "Create") else w }
        val check = TemplateQualityGate.validate(
            VideoScriptInput(scriptA, badTimings, 4_500L)
        )
        assertFalse(check.ok)
    }

    @Test
    fun twoScriptsAcrossAllTemplates_renderPremiumFramesWithZeroErrors() {
        val script1 = "Build your focus.\nIgnore the noise.\nMake it real!"
        val script2 = "Apna kaam khud karo.\nSpeed aur quality dono.\nJarvis ready hai!"

        val inputs = listOf(
            VideoScriptInput(
                rawScript = script1,
                timedWords = TemplateRegistry.buildProportionalTimings(script1, 4_000L),
                durationMs = 4_000L,
                templateId = VideoTemplateId.MARCO_NEON_GLOW,
                palette = VideoPalettes.MIDNIGHT_GOLD,
                watermark = "SUKANT"
            ),
            VideoScriptInput(
                rawScript = script2,
                timedWords = TemplateRegistry.buildProportionalTimings(script2, 4_500L),
                durationMs = 4_500L,
                templateId = VideoTemplateId.CLEAN_HEADLINE,
                palette = VideoPalettes.OCEAN_DEEP
            ),
            VideoScriptInput(
                rawScript = script2,
                timedWords = TemplateRegistry.buildProportionalTimings(script2, 4_500L),
                durationMs = 4_500L,
                templateId = VideoTemplateId.PILL_STACK,
                palette = VideoPalettes.FRESH_PAPER
            )
        )

        val bmp = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        try {
            for (input in inputs) {
                val scene = TemplateRegistry.buildScene(input)
                val bg = BackgroundMediaSource(TemplateRegistry.resolveBackground(input))
                try {
                    bg.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
                    scene.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
                    val total = FrameTimelineMath.computeFrameCount(input.durationMs, input.fps)
                    for (idx in listOf(0, total / 4, total / 2, (total * 3) / 4, total - 1)) {
                        val timeMs = FrameTimelineMath.frameTimeMs(idx, input.fps)
                        bg.drawBackground(canvas, VideoSpec.WIDTH, VideoSpec.HEIGHT, timeMs)
                        scene.drawFrame(
                            canvas,
                            VideoFrameContext(
                                width = VideoSpec.WIDTH,
                                height = VideoSpec.HEIGHT,
                                safeLeft = VideoSpec.SAFE_LEFT,
                                safeRight = VideoSpec.SAFE_RIGHT,
                                safeWidth = VideoSpec.SAFE_CONTENT_WIDTH.toFloat(),
                                frameIndex = idx,
                                totalFrames = total,
                                fps = input.fps,
                                timeMs = timeMs,
                                durationMs = input.durationMs
                            )
                        )
                    }

                    // Pill Stack must draw the 6px top progress bar in Fresh Paper accent (#FF7E50)
                    if (input.templateId == VideoTemplateId.PILL_STACK) {
                        val midTime = input.durationMs / 2L
                        bg.drawBackground(canvas, VideoSpec.WIDTH, VideoSpec.HEIGHT, midTime)
                        scene.drawFrame(
                            canvas,
                            VideoFrameContext(
                                VideoSpec.WIDTH, VideoSpec.HEIGHT,
                                VideoSpec.SAFE_LEFT, VideoSpec.SAFE_RIGHT, VideoSpec.SAFE_CONTENT_WIDTH.toFloat(),
                                10, total, input.fps, midTime, input.durationMs
                            )
                        )
                        val barPixel = bmp.getPixel(200, 3)
                        assertEquals(Color.rgb(255, 126, 80), barPixel)
                    }
                } finally {
                    bg.release()
                    scene.release()
                }
            }
        } finally {
            bmp.recycle()
        }
    }
}
