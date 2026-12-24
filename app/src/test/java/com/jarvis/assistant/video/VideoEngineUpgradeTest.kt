package com.jarvis.assistant.video

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.jarvis.assistant.video.components.KeywordPillBadgeComponent
import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import com.jarvis.assistant.video.engine.FrameTimelineMath
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.templates.TemplateRegistry
import com.jarvis.assistant.video.templates.VideoPalettes
import com.jarvis.assistant.video.templates.VideoScriptInput
import com.jarvis.assistant.video.templates.VideoTemplateId
import com.jarvis.assistant.video.voice.HinglishScriptHelper
import com.jarvis.assistant.video.voice.SpeechToTextExtractor
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies all 3 critical bug fixes + all 6 reference-matched video templates +
 * Hinglish STT (Groq `language=hi` / Sarvam codemix) + long-script direct routing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VideoEngineUpgradeTest {

    @Test
    fun `BUG1 - Hinglish detection and Devanagari transliteration work without mangling English`() {
        assertTrue(HinglishScriptHelper.looksLikeHindiOrHinglish("Agar aaj tum haar rahe ho toh rukna mat"))
        assertTrue(HinglishScriptHelper.looksLikeHindiOrHinglish("आज का दिन तुम्हारा है Focus"))
        assertFalse(HinglishScriptHelper.looksLikeHindiOrHinglish("Quarterly earnings beat analyst consensus by four percent."))

        val roman = HinglishScriptHelper.toRomanHinglishIfDevanagari("आज हम Focus करेंगे।")
        assertTrue(roman.contains("Focus"))
        assertFalse(HinglishScriptHelper.containsDevanagari(roman))
    }

    @Test
    fun `BUG1 - Groq Whisper sends language hi and word timestamps and Sarvam sends codemix`() {
        val server = MockWebServer()
        server.start()
        try {
            val pcm44k = AudioTrackProcessor.generateTonePcm16Mono(600L, VideoSpec.AUDIO_SAMPLE_RATE)

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"text":"Aaj hum jeetenge","words":[{"word":"Aaj","start":0.0,"end":0.2},{"word":"hum","start":0.22,"end":0.4},{"word":"jeetenge","start":0.42,"end":0.8}]}"""
                )
            )
            val groqRes = SpeechToTextExtractor.transcribeViaGroqWhisper(
                apiKey = "test-groq-key",
                pcm44kMono = pcm44k,
                language = "hi",
                requireRomanHinglish = true,
                url = server.url("/openai/v1/audio/transcriptions").toString()
            )
            assertTrue(groqRes.isSuccess)
            val groqOut = groqRes.getOrThrow()
            assertEquals("Aaj hum jeetenge", groqOut.transcript)
            assertEquals(3, groqOut.timedWords.size)
            val groqReq = server.takeRequest()
            val groqBody = groqReq.body.readUtf8()
            assertTrue(groqBody.contains("whisper-large-v3-turbo"))
            assertTrue(
                "Expected multipart language=hi part",
                Regex("""name="language"\r?\n(?:[^\r\n]+\r?\n)*\r?\nhi\r?\n""").containsMatchIn(groqBody)
            )
            assertTrue(groqBody.contains("timestamp_granularities[]"))

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"transcript":"Focus rakho bhai"}"""))
            val sarvamRes = SpeechToTextExtractor.transcribeViaSarvamCodemix(
                apiKey = "test-sarvam-key",
                pcm44kMono = pcm44k,
                url = server.url("/speech-to-text").toString()
            )
            assertTrue(sarvamRes.isSuccess)
            assertEquals("Focus rakho bhai", sarvamRes.getOrThrow().transcript)
            val sarvamReq = server.takeRequest()
            val sarvamBody = sarvamReq.body.readUtf8()
            assertTrue(sarvamBody.contains("codemix"))
            assertTrue(sarvamBody.contains("hi-IN"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `BUG3 - long 1500+ char script routes directly without dropping colons or hitting chat LLM`() {
        val body = buildString {
            append("Rule 1: Never stop improving when momentum slows down.\n")
            repeat(28) { idx ->
                append("Step ${idx + 2}: Focus daily, build real skills, ship consistently, ignore distractions.\n")
            }
        }.trim()
        assertTrue(body.length > 1_500)

        val prompt = "$body\nmake video marco style me banao"
        assertTrue(VideoCommandParser.shouldHandleDirectly(prompt, hasAudioAttachment = false))
        assertFalse(VideoCommandParser.shouldHandleDirectly("how to make a video go viral on instagram?", hasAudioAttachment = false))
        assertFalse(VideoCommandParser.shouldHandleDirectly("write a script for a video about discipline", hasAudioAttachment = false))

        val parsed = VideoCommandParser.parse(prompt)
        assertEquals("marco_neon_glow", parsed.template)
        assertNotNull(parsed.script)
        assertTrue(parsed.script!!.startsWith("Rule 1: Never stop improving"))
        assertTrue(parsed.script!!.length > 1_500)

        assertEquals("editorial_paper", VideoCommandParser.parse("editorial style me banao: Sabr rakho").template)
        assertEquals("split_emotional", VideoCommandParser.parse("split style video banao: Tujhe meri doori pasand hai").template)
        assertEquals("story_mood", VideoCommandParser.parse("story mood reel banao: Aaj raat phir khamoshi thi").template)
        assertEquals("clean_headline", VideoCommandParser.parse("Clean Headline style: Focus daily").template)
        assertEquals("pill_stack", VideoCommandParser.parse("Pill stack video: One step at a time").template)
    }

    @Test
    fun `all 6 templates render layered frames with default SUKANT watermark and exact defaults`() {
        val ctx = RuntimeEnvironment.getApplication()
        val script = "Agar aaj tum haar rahe ho.\nToh iska matlab ye nahi.\nBas thoda sabr rakho!"
        val durationMs = 6_000L
        val timedWords = TemplateRegistry.buildProportionalTimings(script, durationMs)

        assertEquals(VideoPalettes.FRESH_PAPER, TemplateRegistry.defaultPaletteFor(VideoTemplateId.EDITORIAL_PAPER))
        assertEquals(VideoPalettes.OCEAN_DEEP, TemplateRegistry.defaultPaletteFor(VideoTemplateId.SPLIT_EMOTIONAL))
        assertEquals(VideoPalettes.VELVET_ROOM, TemplateRegistry.defaultPaletteFor(VideoTemplateId.STORY_MOOD))

        assertEquals("SUKANT", VideoScriptInput(script, timedWords, durationMs).effectiveWatermark())
        assertEquals("CUSTOM", VideoScriptInput(script, timedWords, durationMs, watermark = "custom").effectiveWatermark().uppercase())

        val keyword = KeywordPillBadgeComponent.pickKeyword(
            listOf(
                TimedWord("toh", 0, 200),
                TimedWord("hai", 200, 400),
                TimedWord("CONSISTENCY!", 400, 900)
            )
        )
        assertEquals("CONSISTENCY", keyword)

        val bmp = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        try {
            VideoTemplateId.entries.forEach { tid ->
                val palette = TemplateRegistry.defaultPaletteFor(tid)
                val input = VideoScriptInput(
                    rawScript = script,
                    timedWords = timedWords,
                    durationMs = durationMs,
                    fps = 30,
                    templateId = tid,
                    palette = palette
                )
                val scene = TemplateRegistry.buildScene(input, ctx)
                try {
                    scene.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
                    val total = FrameTimelineMath.computeFrameCount(durationMs, 30)
                    val snap1 = IntArray(100)
                    val snap2 = IntArray(100)
                    listOf(900L, 3_000L, 5_100L).forEachIndexed { step, tMs ->
                        canvas.drawColor(palette.backgroundColor)
                        scene.drawFrame(
                            canvas,
                            VideoFrameContext(
                                width = VideoSpec.WIDTH,
                                height = VideoSpec.HEIGHT,
                                safeLeft = VideoSpec.SAFE_LEFT,
                                safeRight = VideoSpec.SAFE_RIGHT,
                                safeWidth = VideoSpec.SAFE_CONTENT_WIDTH.toFloat(),
                                frameIndex = ((tMs * 30L) / 1000L).toInt(),
                                totalFrames = total,
                                fps = 30,
                                timeMs = tMs,
                                durationMs = durationMs
                            )
                        )
                        assertTrue("Blank frame for $tid at $tMs", countNonBg(bmp, palette.backgroundColor) > 20)
                        if (step == 0) {
                            for (k in 0 until 100) snap1[k] = bmp.getPixel(120 + (k % 10) * 84, 580 + (k / 10) * 90)
                        } else if (step == 2) {
                            for (k in 0 until 100) snap2[k] = bmp.getPixel(120 + (k % 10) * 84, 580 + (k / 10) * 90)
                        }
                    }
                    // Verify headline & scene actually advance across phrases (BUG 2 regression guard)
                    val changedPixels = snap1.indices.count { snap1[it] != snap2[it] }
                    assertTrue("Template $tid appeared static across phrases", changedPixels > 0)
                } finally {
                    scene.release()
                }
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun countNonBg(bmp: Bitmap, bgColor: Int): Int {
        var diffs = 0
        for (y in 0 until bmp.height step 28) {
            for (x in 0 until bmp.width step 28) {
                val p = bmp.getPixel(x, y)
                if (Color.red(p) != Color.red(bgColor) ||
                    Color.green(p) != Color.green(bgColor) ||
                    Color.blue(p) != Color.blue(bgColor)
                ) {
                    diffs++
                }
            }
        }
        return diffs
    }
}
