package com.jarvis.assistant.video.voice

import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import com.jarvis.assistant.video.engine.VideoSpec
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VideoVoiceRouterTest {

    private class FakeDeviceTts(
        private val shouldSucceed: Boolean = true
    ) : DeviceTtsSynthesizer(RuntimeEnvironment.getApplication()) {
        var calls = 0
        override fun synthesize(script: String, languageHint: String, timeoutSec: Long): Result {
            calls++
            if (!shouldSucceed) return Result.Failure("Mock device TTS failure")
            val pcm = AudioTrackProcessor.generateTonePcm16Mono(1_600L, VideoSpec.AUDIO_SAMPLE_RATE)
            return Result.Success(pcm, VideoSpec.AUDIO_SAMPLE_RATE, 1_600L, "en-IN")
        }
    }

    @Test
    fun sukantVoiceWinsOverDeviceTtsAndGemini_andSaysUsingYourVoice() {
        val dir = Files.createTempDirectory("router_user_voice").toFile()
        try {
            val wav = dir.resolve("sukant.wav").apply {
                val pcm = AudioTrackProcessor.generateTonePcm16Mono(1_800L, 24_000)
                writeBytes(StudyVoiceCodec.pcm16ToWav(pcm, 24_000, 1))
            }
            val fakeDevice = FakeDeviceTts()
            val router = VideoVoiceRouter(
                context = RuntimeEnvironment.getApplication(),
                deviceTts = fakeDevice,
                keyProvider = { "AIzaFakeKeyNeverSent" },
                voskAlignerHelper = { SpeechToTextExtractor.ExtractionResult("", emptyList(), "none") }
            )

            val res = router.resolve(
                VideoVoiceRouter.VoiceRequest(
                    script = "Make this edit legendary.",
                    userVoicePath = wav.absolutePath,
                    explicitDeviceTts = true
                )
            )
            assertTrue(res is VideoVoiceRouter.Resolution.Ready)
            val ready = res as VideoVoiceRouter.Resolution.Ready
            assertEquals(VideoVoiceRouter.VoiceSource.USER_VOICE, ready.voiceSource)
            assertEquals("Using your voice.", ready.noticeInChat)
            assertEquals(0, fakeDevice.calls)
            assertEquals(listOf("Make", "this", "edit", "legendary."), ready.timedWords.map { it.text })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun brokenVoiceFile_refusesVideoCreationWithoutTtsFallback() {
        val dir = Files.createTempDirectory("router_broken_voice").toFile()
        try {
            val corrupt = dir.resolve("broken.wav").apply { writeBytes(byteArrayOf(0x11, 0x22, 0x33)) }
            val fakeDevice = FakeDeviceTts()
            val router = VideoVoiceRouter(
                context = RuntimeEnvironment.getApplication(),
                deviceTts = fakeDevice,
                keyProvider = { "AIzaFakeKey" }
            )

            val res = router.resolve(
                VideoVoiceRouter.VoiceRequest(
                    script = "Test script",
                    userVoicePath = corrupt.absolutePath
                )
            )
            assertTrue(res is VideoVoiceRouter.Resolution.Error)
            assertEquals(0, fakeDevice.calls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun voiceWithoutScript_extractsTranscriptViaSttForCaptions() {
        val dir = Files.createTempDirectory("router_stt").toFile()
        try {
            val wav = dir.resolve("voice_only.wav").apply {
                val pcm = AudioTrackProcessor.generateTonePcm16Mono(1_500L, 16_000)
                writeBytes(StudyVoiceCodec.pcm16ToWav(pcm, 16_000, 1))
            }
            val router = VideoVoiceRouter(
                context = RuntimeEnvironment.getApplication(),
                sttExtractor = { _, _ ->
                    Result.success(
                        SpeechToTextExtractor.ExtractionResult(
                            transcript = "Jarvis create video",
                            timedWords = listOf(
                                RecognizedTimedWord("Jarvis", 100L, 450L),
                                RecognizedTimedWord("create", 480L, 900L),
                                RecognizedTimedWord("video", 930L, 1_350L)
                            ),
                            source = "vosk"
                        )
                    )
                }
            )

            val res = router.resolve(VideoVoiceRouter.VoiceRequest(script = null, userVoicePath = wav.absolutePath))
            assertTrue(res is VideoVoiceRouter.Resolution.Ready)
            val ready = res as VideoVoiceRouter.Resolution.Ready
            assertEquals("Jarvis create video", ready.exactScript)
            assertEquals(listOf("Jarvis", "create", "video"), ready.timedWords.map { it.text })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun noVoiceGiven_usesGeminiTtsViaMockServer_andFallsBackHonestlyOnFailure() {
        val server = MockWebServer()
        server.start()
        try {
            val pcm24k = AudioTrackProcessor.generateTonePcm16Mono(1_400L, 24_000)
            val wavB64 = Base64.encodeToString(StudyVoiceCodec.pcm16ToWav(pcm24k, 24_000, 1), Base64.NO_WRAP)

            // 1. Models list response + 2. generateContent TTS audio response
            val modelsJson = JsonObject().apply {
                add("models", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("name", "models/gemini-3.8-flash-tts")
                        add("supportedGenerationMethods", JsonArray().apply { add("generateContent") })
                    })
                })
            }.toString()

            val ttsJson = JsonObject().apply {
                add("candidates", JsonArray().apply {
                    add(JsonObject().apply {
                        add("content", JsonObject().apply {
                            add("parts", JsonArray().apply {
                                add(JsonObject().apply {
                                    add("inlineData", JsonObject().apply {
                                        addProperty("mimeType", "audio/wav")
                                        addProperty("data", wavB64)
                                    })
                                })
                            })
                        })
                    })
                })
            }.toString()

            server.enqueue(MockResponse().setResponseCode(200).setBody(modelsJson))
            server.enqueue(MockResponse().setResponseCode(200).setBody(ttsJson))

            val geminiClient = GeminiVideoTtsClient(
                context = RuntimeEnvironment.getApplication(),
                baseUrl = server.url("/").toString()
            )
            val fakeDevice = FakeDeviceTts()
            val router = VideoVoiceRouter(
                context = RuntimeEnvironment.getApplication(),
                geminiTts = geminiClient,
                deviceTts = fakeDevice,
                keyProvider = { "test-gemini-key" },
                networkAvailable = { true },
                voskAlignerHelper = { SpeechToTextExtractor.ExtractionResult("", emptyList(), "none") }
            )

            val res = router.resolve(VideoVoiceRouter.VoiceRequest(script = "Welcome to Jarvis Studio!"))
            assertTrue(res is VideoVoiceRouter.Resolution.Ready)
            val ready = res as VideoVoiceRouter.Resolution.Ready
            assertEquals(VideoVoiceRouter.VoiceSource.GEMINI_TTS, ready.voiceSource)
            assertNull(ready.noticeInChat)
            assertEquals(0, fakeDevice.calls)
            assertEquals(listOf("Welcome", "to", "Jarvis", "Studio!"), ready.timedWords.map { it.text })

            // Now test honest fallback when Gemini returns 500 across model candidates
            repeat(5) { server.enqueue(MockResponse().setResponseCode(500).setBody("{\"error\":{\"message\":\"Quota exceeded\"}}")) }
            val fallbackRes = router.resolve(VideoVoiceRouter.VoiceRequest(script = "Fallback check."))
            assertTrue(fallbackRes is VideoVoiceRouter.Resolution.Ready)
            val fb = fallbackRes as VideoVoiceRouter.Resolution.Ready
            assertEquals(VideoVoiceRouter.VoiceSource.DEVICE_TTS, fb.voiceSource)
            assertEquals(1, fakeDevice.calls)
            assertTrue(fb.noticeInChat?.contains("falling back to device TTS", ignoreCase = true) == true)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun explicitDeviceTtsRequest_usesDeviceTtsDirectlyAndSkipsGemini() {
        val fakeDevice = FakeDeviceTts()
        val router = VideoVoiceRouter(
            context = RuntimeEnvironment.getApplication(),
            deviceTts = fakeDevice,
            keyProvider = { "test-gemini-key" },
            networkAvailable = { true },
            voskAlignerHelper = { SpeechToTextExtractor.ExtractionResult("", emptyList(), "none") }
        )

        assertTrue(VideoVoiceRouter.wantsDeviceTts("make it with device tts"))
        val res = router.resolve(
            VideoVoiceRouter.VoiceRequest(
                script = "Banao device voice ke saath.",
                explicitDeviceTts = true
            )
        )
        assertTrue(res is VideoVoiceRouter.Resolution.Ready)
        val ready = res as VideoVoiceRouter.Resolution.Ready
        assertEquals(VideoVoiceRouter.VoiceSource.DEVICE_TTS, ready.voiceSource)
        assertEquals(1, fakeDevice.calls)
    }

    @Test
    fun longScriptChunking_preservesAllWordsIn1MinPlusText() {
        val sentences = (1..24).map { idx -> "Line number $idx teaches precision engineering on Android devices." }
        val longScript = sentences.joinToString(" ")
        val chunks = GeminiVideoTtsClient.splitIntoSpeechChunks(longScript, maxChars = 480)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.all { it.length <= 480 })
        val rejoinedWords = chunks.joinToString(" ").split(Regex("\\s+"))
        assertEquals(longScript.split(Regex("\\s+")), rejoinedWords)
    }
}
