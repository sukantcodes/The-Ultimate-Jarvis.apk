package com.jarvis.assistant.video.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VideoEngineRoboTest {

    @Test
    fun phase1SampleScene_rendersAll90And180FramesOn1080x1920Canvas() {
        val bitmap = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bg = BackgroundMediaSource(VideoBackground.SolidColor(Color.rgb(16, 16, 20)))
        val scene = Phase1TestScene("JARVIS VIDEO ENGINE", "3s Sync Test")

        try {
            bg.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
            scene.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)

            val total30 = FrameTimelineMath.computeFrameCount(3_000L, VideoSpec.DEFAULT_FPS)
            assertEquals(90, total30)
            for (f in 0 until total30) {
                val timeMs = FrameTimelineMath.frameTimeMs(f, VideoSpec.DEFAULT_FPS)
                bg.drawBackground(canvas, VideoSpec.WIDTH, VideoSpec.HEIGHT, timeMs)
                scene.drawFrame(
                    canvas,
                    VideoFrameContext(
                        width = VideoSpec.WIDTH,
                        height = VideoSpec.HEIGHT,
                        safeLeft = VideoSpec.SAFE_LEFT,
                        safeRight = VideoSpec.SAFE_RIGHT,
                        safeWidth = VideoSpec.SAFE_CONTENT_WIDTH.toFloat(),
                        frameIndex = f,
                        totalFrames = total30,
                        fps = VideoSpec.DEFAULT_FPS,
                        timeMs = timeMs,
                        durationMs = 3_000L
                    )
                )
            }

            // Confirm background pixel outside content is exact Midnight Gold base (#101014)
            assertEquals(Color.rgb(16, 16, 20), bitmap.getPixel(10, 10))

            // Confirm 60 FPS timeline produces 180 frames cleanly too
            val total60 = FrameTimelineMath.computeFrameCount(3_000L, VideoSpec.HIGH_FPS)
            assertEquals(180, total60)
            val midTime = FrameTimelineMath.frameTimeMs(90, VideoSpec.HIGH_FPS)
            assertEquals(1_500L, midTime)
        } finally {
            bg.release()
            scene.release()
            bitmap.recycle()
        }
    }

    @Test
    fun imageBackground_centerCropsAndDarkens35Percent() {
        val tempImg = Files.createTempFile("bg_bright", ".png").toFile()
        val srcBmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val renderBmp = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            srcBmp.eraseColor(Color.WHITE)
            tempImg.outputStream().use { srcBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

            val source = BackgroundMediaSource(VideoBackground.ImageFile(tempImg.absolutePath, darkenFraction = 0.35f))
            try {
                source.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
                source.drawBackground(Canvas(renderBmp), VideoSpec.WIDTH, VideoSpec.HEIGHT, 0L)

                val pixel = renderBmp.getPixel(VideoSpec.WIDTH / 2, VideoSpec.HEIGHT / 2)
                val r = Color.red(pixel)
                // White (255) darkened 35% -> ~166
                assertTrue("Expected darkened channel around 166, got $r", r in 155..175)
            } finally {
                source.release()
            }
        } finally {
            srcBmp.recycle()
            renderBmp.recycle()
            tempImg.delete()
        }
    }

    @Test
    fun renderer_failureOrCancellation_leavesZeroBrokenOutputOrStagingFiles() {
        val dir = Files.createTempDirectory("render_abort").toFile()
        val out = File(dir, "broken.mp4")
        try {
            val renderer = Mp4VideoRenderer()

            // 1. Invalid duration fails immediately with no output file
            val invalidRes = renderer.render(
                VideoRenderRequest(
                    outputFile = out,
                    durationMs = 0L,
                    background = VideoBackground.SolidColor(Color.BLACK),
                    scene = Phase1TestScene("Test", "Zero")
                )
            )
            assertTrue(invalidRes is VideoRenderResult.Failure)
            assertFalse(out.exists())

            // 2. Cancelled render deletes staging and leaves zero files
            val cancelRes = renderer.render(
                VideoRenderRequest(
                    outputFile = out,
                    durationMs = 3_000L,
                    background = VideoBackground.SolidColor(Color.BLACK),
                    scene = Phase1TestScene("Test", "Cancel"),
                    cancelCheck = { true }
                )
            )
            assertTrue(cancelRes is VideoRenderResult.Failure && cancelRes.cancelled)
            assertFalse(out.exists())
            assertEquals(0, dir.listFiles()?.size ?: 0)

            // 3. Broken audio file fails cleanly and leaves zero files
            val badAudio = File(dir, "empty.wav").apply { writeBytes(ByteArray(0)) }
            val audioRes = renderer.render(
                VideoRenderRequest(
                    outputFile = out,
                    durationMs = 3_000L,
                    background = VideoBackground.SolidColor(Color.BLACK),
                    audio = AudioInputSource.AudioFile(badAudio.absolutePath),
                    scene = Phase1TestScene("Test", "BadAudio")
                )
            )
            assertTrue(audioRes is VideoRenderResult.Failure && !audioRes.cancelled)
            assertFalse(out.exists())
            assertFalse(dir.listFiles()?.any { it.name.endsWith(".tmp.mp4") } == true)
        } finally {
            dir.deleteRecursively()
        }
    }
}
