package com.jarvis.assistant.tools.image

import com.jarvis.assistant.provider.FakeTransport
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpResponse
import com.jarvis.assistant.provider.TransportException
import com.jarvis.assistant.provider.TransportFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class CloudflareFluxClientTest {

    private fun validPngBytes(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    )

    private fun flux1Config(accountId: String = "0123456789abcdef0123456789abcdef", token: String = "cf_token_secret") =
        FluxSnapshotConfig(
            accountId = accountId,
            apiToken = token,
            modelId = CloudflareFluxCatalog.MODEL_FLUX_1_SCHNELL,
            proxyUrl = "",
            width = 1024,
            height = 1024,
            steps = 4
        )

    @Test
    fun flux1SchnellSendsJsonAndParsesBase64Result() {
        val tr = FakeTransport()
        val pngB64 = Base64.getEncoder().encodeToString(validPngBytes())
        tr.addRule({ it.url.contains("/ai/run/@cf/black-forest-labs/flux-1-schnell") }) {
            HttpResponse(200, """{"success":true,"result":{"image":"$pngB64"}}""")
        }

        val client = CloudflareFluxClient(tr) { 1000L }
        val res = runBlocking { client.generate(flux1Config(), "neon rain in Mumbai", "16:9", seed = 42) }

        assertTrue(res is FluxGenerateResult.Ok)
        val ok = res as FluxGenerateResult.Ok
        assertEquals("image/png", ok.image.mimeType)
        assertArrayEquals(validPngBytes(), ok.image.bytes)
        val req = tr.requests.single()
        assertTrue(req.body is HttpBody.Text)
        val bodyStr = (req.body as HttpBody.Text).content
        assertTrue(bodyStr.contains("\"steps\":4"))
        assertTrue(bodyStr.contains("\"seed\":42"))
        assertEquals("Bearer cf_token_secret", req.headers["Authorization"])
    }

    @Test
    fun flux2DevSendsMultipartFormWithDimensionsAndRawBinaryPng() {
        val tr = FakeTransport()
        val rawPng = validPngBytes()
        tr.addRule({ it.url.contains("/ai/run/@cf/black-forest-labs/flux-2-dev") }) {
            HttpResponse(200, body = "", headers = mapOf("content-type" to "image/png"), bodyBytes = rawPng)
        }

        val cfg = flux1Config().copy(
            modelId = CloudflareFluxCatalog.MODEL_FLUX_2_DEV,
            steps = 20
        )
        val client = CloudflareFluxClient(tr)
        val res = runBlocking { client.generate(cfg, "architectural glass pavilion", "16:9") }

        assertTrue(res is FluxGenerateResult.Ok)
        val ok = res as FluxGenerateResult.Ok
        assertEquals("image/png", ok.image.mimeType)
        val req = tr.requests.single()
        assertTrue(req.body is HttpBody.Multipart)
        val parts = (req.body as HttpBody.Multipart).parts.associateBy { it.name }
        assertEquals("1280", parts["width"]?.value)
        assertEquals("720", parts["height"]?.value)
        assertEquals("20", parts["steps"]?.value)
    }

    @Test
    fun authRateLimitAndTimeoutErrorsAreClassifiedCleanly() {
        val tr = FakeTransport()
        val client = CloudflareFluxClient(tr)
        val cfg = flux1Config()

        tr.addRule({ true }) { HttpResponse(401, """{"success":false,"errors":[{"message":"Invalid API token"}]}""") }
        val authErr = runBlocking { client.generate(cfg, "skyline") } as FluxGenerateResult.Error
        assertTrue(authErr.isAuthError)
        assertTrue(authErr.message.contains("Invalid API token"))

        tr.clearRules()
        tr.addRule({ true }) { HttpResponse(429, """{"success":false,"errors":[{"message":"Rate limit hit"}]}""") }
        val rateErr = runBlocking { client.generate(cfg, "skyline") } as FluxGenerateResult.Error
        assertTrue(rateErr.isRateLimit)

        tr.clearRules()
        tr.onThrow({ true }, TransportException(TransportFailure.TIMEOUT, "Request timed out"))
        val timeoutErr = runBlocking { client.generate(cfg, "skyline") } as FluxGenerateResult.Error
        assertTrue(timeoutErr.isTimeout)
    }

    @Test
    fun verifyConnectionUsesTokenVerifyThenWorkersAiSearch() {
        val tr = FakeTransport()
        tr.onUrl("/tokens/verify", 200, """{"success":true,"result":{"status":"active"}}""")
        tr.onUrl("/ai/models/search", 200, """{"success":true,"result":[{"name":"@cf/black-forest-labs/flux-1-schnell"}]}""")

        val status = runBlocking { CloudflareFluxClient(tr) { 999L }.testConnection(flux1Config()) }
        assertTrue(status.ok)
        assertEquals(999L, status.testedAtMs)
        assertEquals(2, tr.requests.size)
        assertEquals("GET", tr.requests[0].method)
        assertTrue(tr.requests[0].url.endsWith("/user/tokens/verify"))
        assertNull(tr.requests[0].body)
        assertEquals("GET", tr.requests[1].method)
        assertNull(tr.requests[1].body)
    }

    @Test
    fun tokenVerifyUrlInProxyFieldIsRejectedInsteadOfPostingToCloudflare() {
        val tr = FakeTransport()
        val config = flux1Config().copy(
            proxyUrl = "https://api.cloudflare.com/client/v4/user/tokens/verify"
        )

        val status = runBlocking { CloudflareFluxClient(tr).testConnection(config) }

        assertFalse(status.ok)
        assertTrue(status.message.contains("Clear the Proxy URL field"))
        assertTrue(tr.requests.isEmpty())
    }

    @Test
    fun imageServiceUsesCloudflareFluxAndStrictlySkipsCodingPrompts() {
        val tr = FakeTransport()
        val outDir = Files.createTempDirectory("flux-svc").toFile()
        try {
            tr.addRule({ it.url.contains("flux-1-schnell") }) {
                HttpResponse(200, body = "", headers = mapOf("content-type" to "image/png"), bodyBytes = validPngBytes())
            }
            val service = ImageService(tr, apiKey = { "" }, outDir = outDir, fluxConfig = { flux1Config() })
            val stages = mutableListOf<String>()
            val outcome = runBlocking {
                service.run("futuristic electric supercar studio shot", emptyList(), "16:9", null, seed = 7) { stages += it }
            }
            assertTrue(outcome is ImageOutcome.Done)
            val done = outcome as ImageOutcome.Done
            assertEquals("Cloudflare FLUX", done.engine)
            assertEquals(7, done.seed)
            assertTrue(done.files.single().exists())
            assertTrue(stages.any { it.contains("Cloudflare") })

            // Intent isolation checks
            assertEquals(ImageIntent.Kind.NONE, ImageIntent.classify("Build a website with a hero image carousel using Kotlin", hasImageAttachment = false))
            assertEquals(ImageIntent.Kind.NONE, ImageIntent.classify("Analyze this PDF and draw conclusions about revenue", hasImageAttachment = false))
            assertEquals(ImageIntent.Kind.NONE, ImageIntent.classify("Create a 10 slide PowerPoint presentation with nice visuals", hasImageAttachment = false))
            assertEquals(ImageIntent.Kind.GENERATE, ImageIntent.classify("Generate a cyberpunk poster of a neon library in rain", hasImageAttachment = false))
        } finally {
            outDir.deleteRecursively()
        }
    }
}
