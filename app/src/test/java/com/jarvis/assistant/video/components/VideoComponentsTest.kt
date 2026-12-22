package com.jarvis.assistant.video.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.motion.MotionSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VideoComponentsTest {

    private fun frameAt(timeMs: Long, durationMs: Long = 3_000L): VideoFrameContext =
        VideoFrameContext(
            width = VideoSpec.WIDTH,
            height = VideoSpec.HEIGHT,
            safeLeft = VideoSpec.SAFE_LEFT,
            safeRight = VideoSpec.SAFE_RIGHT,
            safeWidth = VideoSpec.SAFE_CONTENT_WIDTH.toFloat(),
            frameIndex = ((timeMs * 30L) / 1000L).toInt(),
            totalFrames = 90,
            fps = 30,
            timeMs = timeMs,
            durationMs = durationMs
        )

    @Test
    fun textLayoutHelper_wrapsInside936pxAndPreservesExactSpelling() {
        val paint = Paint().apply { textSize = 72f }
        val input = listOf("Build", "premium", "typography", "videos", "directly", "from", "Jarvis.")
            .mapIndexed { idx, w -> TimedWord(w, idx * 250L, (idx + 1) * 250L) }
        val wrapped = TextLayoutHelper.wrapWords(
            words = input,
            measureWidth = { paint.measureText(it) },
            spaceWidth = paint.measureText(" "),
            maxWidthPx = VideoSpec.SAFE_CONTENT_WIDTH.toFloat()
        )
        assertTrue(wrapped.size >= 2)
        for (line in wrapped) {
            assertTrue("Line width ${line.totalWidthPx} exceeded 936px", line.totalWidthPx <= 936f + 0.1f)
        }
        val rejoined = wrapped.flatMap { it.words }.map { it.word.text }
        assertEquals(input.map { it.text }, rejoined)
    }

    @Test
    fun allSevenComponents_renderCleanlyAcrossAnimationLifecycle() {
        val bmp = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val accent = Color.rgb(243, 191, 76)
        val bgDark = Color.rgb(16, 16, 20)

        val words = listOf(
            TimedWord("Build", 0L, 400L),
            TimedWord("Faster", 400L, 900L, isAccent = true),
            TimedWord("Today", 900L, 1500L, isHero = true)
        )

        val bgShapes = BackgroundShapesGlowComponent("bg_glow", accent, Color.WHITE, 0L, 3_000L)
        val progressBar = ProgressBarComponent("top_bar", accent, Color.WHITE, 0f, 6f, 0L, 3_000L)
        val headline = HeadlineWordRevealComponent(
            id = "headline",
            words = words,
            startMs = 0L,
            endMs = 2_800L,
            textColor = Color.WHITE,
            accentColor = accent,
            anchorY = 360f,
            staggerMs = MotionSpec.CLEAN_HEADLINE_WORD_STAGGER_MS
        )
        val neonCaption = CaptionLineComponent(
            id = "neon_cap",
            words = words,
            phraseStartMs = 0L,
            phraseEndMs = 2_500L,
            baseColor = Color.rgb(255, 210, 31),
            allCaps = true,
            style = CaptionLineComponent.Style.ACCUMULATE_NEON_GLOW
        )
        val subCaption = CaptionLineComponent(
            id = "sub_cap",
            words = words,
            phraseStartMs = 200L,
            phraseEndMs = 2_600L,
            baseColor = Color.WHITE,
            centerYFraction = 0.84f,
            baseTextSizePx = 38f,
            style = CaptionLineComponent.Style.CENTERED_SUBTITLE
        )
        val pill = PillBadgeComponent(
            id = "pill_1",
            text = "Automated typography engine on device",
            startMs = 150L,
            activeUntilMs = 1_200L,
            endMs = 2_800L,
            topY = 740f,
            activeFillColor = accent,
            activeTextColor = bgDark,
            inactiveFillColor = Color.rgb(28, 28, 34),
            inactiveTextColor = Color.WHITE
        )
        val counter = NumberCounterComponent(
            id = "counter_1",
            fromValue = 0.0,
            toValue = 1250.0,
            startMs = 100L,
            countDurationMs = 1_200L,
            endMs = 2_800L,
            numberColor = accent,
            labelColor = Color.WHITE,
            prefix = "$",
            suffix = "+",
            label = "Subscribers"
        )
        val watermark = LogoWatermarkComponent("wm", "JARVIS", 0L, 3_000L, Color.WHITE)

        assertTrue(pill.measureWidthPx() <= VideoSpec.SAFE_CONTENT_WIDTH.toFloat())
        assertTrue(pill.measureHeightPx() > 40f)
        assertEquals("$1,250+", counter.formatValue(1250.0))

        try {
            val sampleTimes = listOf(0L, 180L, 550L, 1_100L, 1_800L, 2_450L, 2_900L)
            for (ms in sampleTimes) {
                canvas.drawColor(bgDark)
                val f = frameAt(ms)
                bgShapes.draw(canvas, f)
                progressBar.draw(canvas, f)
                headline.draw(canvas, f)
                neonCaption.draw(canvas, f)
                subCaption.draw(canvas, f)
                pill.draw(canvas, f)
                counter.draw(canvas, f)
                watermark.draw(canvas, f)
            }
            // Confirm top progress bar rendered accent color at 50% time
            canvas.drawColor(bgDark)
            progressBar.draw(canvas, frameAt(1_500L, 3_000L))
            val filledPx = bmp.getPixel(200, 3)
            val emptyPx = bmp.getPixel(800, 3)
            assertTrue(Color.red(filledPx) > Color.red(emptyPx))
        } finally {
            bmp.recycle()
        }
    }
}
