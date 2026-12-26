package com.jarvis.assistant.audio

import com.jarvis.assistant.provider.Support
import com.jarvis.assistant.study.ai.GeminiModels
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DictationCloudTest {

    @Test
    fun geminiModelsDefaultsDoNotReferenceRetiredFlashModels() {
        assertFalse(GeminiModels.DEFAULT_FLASH_MODEL == "gemini-2.5-flash")
        assertFalse(GeminiModels.DEFAULT_FLASH_MODEL == "gemini-2.0-flash")
        assertFalse(GeminiModels.FALLBACK.contains("gemini-2.5-flash"))
        assertFalse(GeminiModels.FALLBACK.contains("gemini-2.0-flash"))
        assertEquals(GeminiModels.DEFAULT_FLASH_MODEL, GeminiModels.FALLBACK.first())
    }

    @Test
    fun isLikelyGeminiKeyRejectsOtherProvidersAndAcceptsAiStudioKeys() {
        assertTrue(GeminiModels.isLikelyGeminiKey("AIzaSyFakeKeyForUnitTesting0123456789"))
        assertFalse(GeminiModels.isLikelyGeminiKey("gsk_12345678901234567890123456"))
        assertFalse(GeminiModels.isLikelyGeminiKey("sk-or-v1-12345678901234567890"))
        assertFalse(GeminiModels.isLikelyGeminiKey("nvapi-12345678901234567890"))
        assertFalse(GeminiModels.isLikelyGeminiKey("thk_live_12345678901234567890"))
        assertFalse(GeminiModels.isLikelyGeminiKey("AIza short key"))
        assertFalse(GeminiModels.isLikelyGeminiKey(""))
    }

    @Test
    fun sttEligibilityBlocksUnverifiedFreePresetsAndAllowsKnownOrProbedHosts() {
        assertTrue(DictationCloud.isSttEligible("https://api.groq.com/openai/v1", "whisper-large-v3", Support.UNKNOWN))
        assertTrue(DictationCloud.isSttEligible("https://api.openai.com/v1", "whisper-1", Support.UNKNOWN))
        assertTrue(DictationCloud.isSttEligible("https://api.siliconflow.com/v1", "FunAudioLLM/SenseVoiceSmall", Support.UNKNOWN))
        assertTrue(DictationCloud.isSttEligible("https://custom.example.com/v1", "whisper-1", Support.YES))

        assertFalse(DictationCloud.isSttEligible("https://tokenharbor.ai/v1", "whisper-1", Support.UNKNOWN))
        assertFalse(DictationCloud.isSttEligible("https://api.cerebras.ai/v1", "whisper-1", Support.UNKNOWN))
        assertFalse(DictationCloud.isSttEligible("https://openrouter.ai/api/v1", "whisper-1", Support.UNKNOWN))
        assertFalse(DictationCloud.isSttEligible("https://api.cloudflare.com/client/v4/accounts/abc/ai/v1", "whisper", Support.UNKNOWN))
        assertFalse(DictationCloud.isSttEligible("https://api.groq.com/openai/v1", "whisper-large-v3", Support.NO))
        assertFalse(DictationCloud.isSttEligible("https://api.openai.com/v1", "", Support.YES))
    }

    @Test
    fun resolveTranscriptionUrlJoinsCleanlyWithoutDuplicates() {
        assertEquals(
            "https://api.openai.com/v1/audio/transcriptions",
            DictationCloud.resolveTranscriptionUrl("https://api.openai.com")
        )
        assertEquals(
            "https://api.groq.com/openai/v1/audio/transcriptions",
            DictationCloud.resolveTranscriptionUrl("https://api.groq.com/openai/v1/audio/transcriptions")
        )
        assertEquals(
            "https://custom.example.com/ai/v1/audio/transcriptions",
            DictationCloud.resolveTranscriptionUrl("https://custom.example.com/ai/v1/")
        )
    }

    @Test
    fun generateContentUrlHandlesBothBaseFormats() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/${GeminiModels.DEFAULT_FLASH_MODEL}:generateContent",
            GeminiModels.generateContentUrl("https://generativelanguage.googleapis.com/v1beta", GeminiModels.DEFAULT_FLASH_MODEL)
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/${GeminiModels.FALLBACK_FLASH_MODEL}:generateContent",
            GeminiModels.generateContentUrl("https://generativelanguage.googleapis.com/v1beta/models/", GeminiModels.FALLBACK_FLASH_MODEL)
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/${GeminiModels.DEFAULT_FLASH_MODEL}:generateContent",
            GeminiModels.generateContentUrl("https://generativelanguage.googleapis.com", GeminiModels.DEFAULT_FLASH_MODEL)
        )
    }

    @Test
    fun geminiRetriesOnceOn404AndOmitsDeprecatedTemperature() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(404)
                    .setBody("""{"error":{"message":"Model not found"}}""")
            )
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("""{"candidates":[{"content":{"parts":[{"text":"Hello Jarvis, kaise ho?"}]}}]}""")
            )
            val engine = DictationCloud.Engine(
                label = "Gemini",
                gemini = true,
                url = server.url("/v1beta/models/").toString(),
                model = GeminiModels.DEFAULT_FLASH_MODEL,
                key = "AIzaSyFakeKeyForUnitTesting0123456789"
            )
            val result = DictationCloud.transcribe(engine, byteArrayOf(1, 2, 3, 4), OkHttpClient())
            assertEquals("Hello Jarvis, kaise ho?", result)

            val first = server.takeRequest()
            val second = server.takeRequest()
            assertEquals("/v1beta/models/${GeminiModels.DEFAULT_FLASH_MODEL}:generateContent", first.path)
            assertEquals("/v1beta/models/${GeminiModels.FALLBACK_FLASH_MODEL}:generateContent", second.path)
            val firstBody = first.body.readUtf8()
            assertFalse(firstBody.contains("\"temperature\""))
            assertTrue(firstBody.contains("\"thinkingLevel\":\"minimal\""))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun geminiDouble404ReportsBothErrorsAndRedactsKey() {
        val server = MockWebServer()
        server.start()
        try {
            val fakeKey = "AIzaSySuperSecretKeyValue01234567890"
            server.enqueue(
                MockResponse().setResponseCode(404)
                    .setBody("""{"error":{"message":"primary missing $fakeKey"}}""")
            )
            server.enqueue(
                MockResponse().setResponseCode(404)
                    .setBody("""{"error":{"message":"fallback missing $fakeKey"}}""")
            )
            val engine = DictationCloud.Engine(
                label = "Gemini",
                gemini = true,
                url = server.url("/v1beta/models/").toString(),
                model = GeminiModels.DEFAULT_FLASH_MODEL,
                key = fakeKey
            )
            try {
                DictationCloud.transcribe(engine, byteArrayOf(1, 2, 3, 4), OkHttpClient())
                fail("Expected IOException when both primary and fallback return 404")
            } catch (e: java.io.IOException) {
                val msg = e.message.orEmpty()
                assertTrue(msg.contains(GeminiModels.DEFAULT_FLASH_MODEL))
                assertTrue(msg.contains(GeminiModels.FALLBACK_FLASH_MODEL))
                assertTrue(msg.contains("fallback"))
                assertFalse(msg.contains(fakeKey))
                assertTrue(msg.contains("***"))
            }
        } finally {
            server.shutdown()
        }
    }
}
