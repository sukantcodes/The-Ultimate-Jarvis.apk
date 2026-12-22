package com.jarvis.assistant.video

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.jarvis.assistant.video.engine.FrameTimelineMath
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.templates.TemplateRegistry
import com.jarvis.assistant.video.templates.VideoPalettes
import com.jarvis.assistant.video.templates.VideoScriptInput
import com.jarvis.assistant.video.templates.VideoTemplateId
import com.jarvis.assistant.video.voice.DeviceTtsSynthesizer
import com.jarvis.assistant.video.voice.VideoVoiceRouter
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
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Phase 10 Final Stress & Edge-Case Verification:
 * - 1min+ long scripts (65s+) across all 3 visual templates
 * - Hindi / English / Hinglish verbatim text & alignment preservation
 * - Offline routing (Sukant's own voice + Device TTS work offline without faking Gemini)
 * - Mid-render crash/abort cleanup leaves zero broken staging files behind
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TypographyVideoPhase10Test {

    @Test
    fun `long script over 1 minute renders cleanly across all templates without starvation or crashes`() {
        val ctx = RuntimeEnvironment.getApplication()
        val lines = List(22) { idx ->
            "Line ${idx + 1}: Consistency beats talent when focus stays locked on daily progress."
        }
        val longScript = lines.joinToString("\n")
        val durationMs = 68_000L
        val timedWords = TemplateRegistry.buildProportionalTimings(longScript, durationMs)
        assertTrue(timedWords.size > 150)
        assertEquals(durationMs, timedWords.last().endMs)

        val templates = listOf(
            VideoTemplateId.MARCO_NEON_GLOW to VideoPalettes.MIDNIGHT_GOLD,
            VideoTemplateId.CLEAN_HEADLINE to VideoPalettes.OCEAN_DEEP,
            VideoTemplateId.PILL_STACK to VideoPalettes.FRESH_PAPER
        )

        val bmp = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val sampleTimesMs = listOf(0L, 1_500L, 15_000L, 34_000L, 52_000L, 67_500L)

        try {
            templates.forEach { (templateId, palette) ->
                val totalFrames = FrameTimelineMath.computeFrameCount(durationMs, 30)
                val scene = TemplateRegistry.buildScene(
                    VideoScriptInput(
                        rawScript = longScript,
                        timedWords = timedWords,
                        durationMs = durationMs,
                        fps = 30,
                        templateId = templateId,
                        palette = palette,
                        watermark = "JARVIS"
                    ),
                    context = ctx
                )
                try {
                    scene.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
                    sampleTimesMs.forEachIndexed { idx, tMs ->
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
                                totalFrames = totalFrames,
                                fps = 30,
                                timeMs = tMs,
                                durationMs = durationMs
                            )
                        )
                        // At active speaking timestamps mid-video, non-background pixels must be drawn
                        if (idx in 1..4) {
                            assertTrue("Empty frame at $tMs for $templateId", hasNonUniformContent(bmp, palette.backgroundColor))
                        }
                    }
                } finally {
                    scene.release()
                }
            }
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun `Hindi English and Hinglish scripts preserve exact spelling across alignment and templates`() {
        val ctx = RuntimeEnvironment.getApplication()
        val mixedScript = "सुकंत! Focus 100% रखो — Aaj ka kaam KAL se behtar hona chahiye."
        val expectedTokens = mixedScript.trim().split(Regex("\\s+"))
        val timedWords = TemplateRegistry.buildProportionalTimings(mixedScript, 6_000L)

        assertEquals(expectedTokens, timedWords.map { it.text })

        val scene = TemplateRegistry.buildScene(
            VideoScriptInput(
                rawScript = mixedScript,
                timedWords = timedWords,
                durationMs = 6_000L,
                templateId = VideoTemplateId.CLEAN_HEADLINE,
                palette = VideoPalettes.VELVET_ROOM
            ),
            context = ctx
        )
        val bmp = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            scene.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
            val c = Canvas(bmp)
            c.drawColor(VideoPalettes.VELVET_ROOM.backgroundColor)
            scene.drawFrame(
                c,
                VideoFrameContext(
                    width = VideoSpec.WIDTH,
                    height = VideoSpec.HEIGHT,
                    safeLeft = VideoSpec.SAFE_LEFT,
                    safeRight = VideoSpec.SAFE_RIGHT,
                    safeWidth = VideoSpec.SAFE_CONTENT_WIDTH.toFloat(),
                    frameIndex = 90,
                    totalFrames = FrameTimelineMath.computeFrameCount(6_000L, 30),
                    fps = 30,
                    timeMs = 3_000L,
                    durationMs = 6_000L
                )
            )
            assertTrue(hasNonUniformContent(bmp, VideoPalettes.VELVET_ROOM.backgroundColor))
        } finally {
            scene.release()
            bmp.recycle()
        }
    }

    @Test
    fun `offline mode supports Sukant voice and explicit Device TTS while honestly disclosing Gemini unavailability`() {
        val ctx = RuntimeEnvironment.getApplication()
        val wavFile = createTestWav(File(ctx.cacheDir, "offline_sukant_${System.nanoTime()}.wav"), 1500)
        val fakeDeviceTts = object : DeviceTtsSynthesizer(ctx) {
            override fun synthesize(script: String, languageHint: String, timeoutSec: Long): Result {
                return Result.Success(
                    pcm44kMono = ByteArray(44100 * 2 * 2) { 0x10 },
                    sampleRate = 44100,
                    durationMs = 2000L,
                    languageTag = "en-IN"
                )
            }
        }

        // Route 1: Sukant voice offline + explicit device TTS requested -> Sukant voice WINS + "Using your voice."
        val offlineUserRouter = VideoVoiceRouter(
            context = ctx,
            deviceTts = fakeDeviceTts,
            keyProvider = { "" },
            networkAvailable = { false }
        )
        val r1 = offlineUserRouter.resolve(
            VideoVoiceRouter.VoiceRequest(
                script = "Offline me bhi full speed",
                userVoicePath = wavFile.absolutePath,
                explicitDeviceTts = true
            )
        )
        assertTrue(r1 is VideoVoiceRouter.Resolution.Ready)
        val ready1 = r1 as VideoVoiceRouter.Resolution.Ready
        assertEquals(VideoVoiceRouter.VoiceSource.USER_VOICE, ready1.voiceSource)
        assertEquals("Using your voice.", ready1.noticeInChat)
        assertEquals("Offline me bhi full speed", ready1.exactScript)

        // Route 2: No voice + explicit Device TTS offline -> DEVICE_TTS
        val r2 = offlineUserRouter.resolve(
            VideoVoiceRouter.VoiceRequest(
                script = "Aaj ka goal complete karo",
                userVoicePath = null,
                explicitDeviceTts = true
            )
        )
        assertTrue(r2 is VideoVoiceRouter.Resolution.Ready)
        assertEquals(VideoVoiceRouter.VoiceSource.DEVICE_TTS, (r2 as VideoVoiceRouter.Resolution.Ready).voiceSource)

        // Route 3: No voice + no device TTS + offline -> fallback discloses Gemini failure honestly
        val r3 = offlineUserRouter.resolve(
            VideoVoiceRouter.VoiceRequest(
                script = "Test offline notice",
                userVoicePath = null,
                explicitDeviceTts = false
            )
        )
        assertTrue(r3 is VideoVoiceRouter.Resolution.Ready)
        val ready3 = r3 as VideoVoiceRouter.Resolution.Ready
        assertEquals(VideoVoiceRouter.VoiceSource.DEVICE_TTS, ready3.voiceSource)
        assertNotNull(ready3.noticeInChat)
        assertTrue(ready3.noticeInChat!!.contains("Device TTS", ignoreCase = true))
    }

    @Test
    fun `mid-render app closure cleanup leaves zero broken staging or half-made MP4 files`() {
        val ctx = RuntimeEnvironment.getApplication()
        val artifactsVideos = File(ctx.filesDir, "artifacts/videos").apply { mkdirs() }
        val workspaceVideos = File(ctx.filesDir, "workspace/videos").apply { mkdirs() }
        val ttsStaging = File(ctx.cacheDir, "video_tts_staging").apply { mkdirs() }

        val orphan1 = File(artifactsVideos, ".staging_broken_render.tmp.mp4").apply { writeBytes(ByteArray(512)) }
        val orphan2 = File(workspaceVideos, "partial_video.tmp.mp4").apply { writeBytes(ByteArray(512)) }
        val staleWav = File(ttsStaging, "old_tts.wav").apply {
            writeBytes(ByteArray(256))
            setLastModified(System.currentTimeMillis() - 900_000L)
        }
        val intactMp4 = File(artifactsVideos, "jarvis_complete_good.mp4").apply { writeBytes(ByteArray(1024)) }

        val removed = VideoRenderCleanup.purgeOrphans(ctx)
        assertTrue(removed >= 3)
        assertFalse(orphan1.exists())
        assertFalse(orphan2.exists())
        assertFalse(staleWav.exists())
        assertTrue(intactMp4.exists())

        intactMp4.delete()
    }

    private fun hasNonUniformContent(bmp: Bitmap, bgColor: Int): Boolean {
        var diffs = 0
        for (y in 80 until bmp.height step 24) {
            for (x in 72 until (bmp.width - 72) step 24) {
                val p = bmp.getPixel(x, y)
                if (Color.red(p) != Color.red(bgColor) ||
                    Color.green(p) != Color.green(bgColor) ||
                    Color.blue(p) != Color.blue(bgColor)
                ) {
                    diffs++
                    if (diffs > 10) return true
                }
            }
        }
        return false
    }

    private fun createTestWav(file: File, durationMs: Int): File {
        val sampleRate = 16000
        val totalSamples = (sampleRate * durationMs) / 1000
        val pcm = ByteArray(totalSamples * 2)
        val buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalSamples) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 300.0 * i / sampleRate) * 6500).toInt().toShort()
            buf.putShort(s)
        }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcm.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcm.size)
        }.array()
        file.outputStream().use {
            it.write(header)
            it.write(pcm)
        }
        return file
    }
}
