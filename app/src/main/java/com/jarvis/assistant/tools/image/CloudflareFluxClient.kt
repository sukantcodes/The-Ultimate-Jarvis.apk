package com.jarvis.assistant.tools.image

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpResponse
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.provider.MultipartPart
import com.jarvis.assistant.provider.TransportException
import com.jarvis.assistant.provider.TransportFailure
import java.util.Base64

sealed class FluxGenerateResult {
    data class Ok(
        val image: GeneratedImage,
        val modelId: String,
        val usedProxy: Boolean
    ) : FluxGenerateResult()

    data class Error(
        val message: String,
        val code: Int? = null,
        val isAuthError: Boolean = false,
        val isRateLimit: Boolean = false,
        val isTimeout: Boolean = false
    ) : FluxGenerateResult()
}

/**
 * Pure Kotlin Cloudflare Workers AI FLUX REST client backed by JARVIS's shared [HttpTransport].
 *
 * Implements official Cloudflare Workers AI wire formats:
 *  - `@cf/black-forest-labs/flux-1-schnell`: JSON payload (`prompt`, `steps` 1..8, optional `seed`).
 *  - `@cf/black-forest-labs/flux-2-*` (`flux-2-dev`, `flux-2-klein-4b`, `flux-2-klein-9b`):
 *    `multipart/form-data` payload (`prompt`, `width`, `height`, `steps` where non-distilled, optional `seed` & reference images).
 *  - Supports optional HTTPS backend proxy mode (`proxyUrl`) so secrets can stay server-side in Supabase Edge Functions or Cloudflare Workers.
 */
class CloudflareFluxClient(
    private val transport: HttpTransport,
    private val clock: () -> Long = System::currentTimeMillis
) {

    suspend fun testConnection(config: FluxSnapshotConfig): FluxConnectionStatus {
        val testedAt = clock()
        if (!config.isConfigured) {
            return FluxConnectionStatus(
                ok = false,
                message = "Enter your Cloudflare Account ID & API Token (or an HTTPS backend proxy URL) first.",
                testedAtMs = testedAt
            )
        }
        // The Cloudflare token-verification URL is not a FLUX proxy. If it is entered
        // in the optional proxy field, testProxy() would POST to a GET-only endpoint.
        if (config.usesProxy && isCloudflareTokenVerifyEndpoint(config.proxyUrl)) {
            return FluxConnectionStatus(
                ok = false,
                message = "This is Cloudflare's token-verification URL, not a FLUX backend proxy. Clear the Proxy URL field; enter your Account ID and API Token above. JARVIS verifies the token automatically with GET.",
                testedAtMs = testedAt
            )
        }
        if (config.usesProxy) {
            return testProxy(config, testedAt)
        }
        if (!isValidAccountId(config.accountId)) {
            return FluxConnectionStatus(
                ok = false,
                message = "Account ID format looks invalid (expected 32 hex/alphanumeric characters from Cloudflare dashboard).",
                testedAtMs = testedAt
            )
        }
        val headers = mapOf(
            "Authorization" to "Bearer ${config.apiToken}",
            "Accept" to "application/json"
        )
        // Try user-scoped token verify first, then account-owned token verify per Cloudflare docs
        val verifyUrls = listOf(
            "$CLOUDFLARE_API_BASE/user/tokens/verify",
            "$CLOUDFLARE_API_BASE/accounts/${config.accountId}/tokens/verify"
        )
        var verified = false
        var lastErr = "Token verification failed."
        for (url in verifyUrls) {
            val resp = try {
                transport.execute(HttpRequestSpec("GET", url, headers, null, VERIFY_TIMEOUT_MS))
            } catch (e: TransportException) {
                return FluxConnectionStatus(false, transportErrorText(e), testedAt)
            }
            if (resp.isSuccessful && isCfSuccess(resp.body)) {
                verified = true
                break
            }
            if (resp.code == 401 || resp.code == 403) {
                lastErr = extractCfError(resp.body) ?: "Cloudflare rejected the API token (${resp.code})."
                if (url == verifyUrls.last()) {
                    return FluxConnectionStatus(false, lastErr, testedAt)
                }
            } else {
                lastErr = extractCfError(resp.body) ?: "Cloudflare verify returned HTTP ${resp.code}."
            }
        }
        if (!verified) return FluxConnectionStatus(false, lastErr, testedAt)

        // Check Workers AI endpoint reachability & permissions for this Account ID
        val aiCheckUrl = "$CLOUDFLARE_API_BASE/accounts/${config.accountId}/ai/models/search?search=flux"
        val aiResp = try {
            transport.execute(HttpRequestSpec("GET", aiCheckUrl, headers, null, VERIFY_TIMEOUT_MS))
        } catch (e: TransportException) {
            return FluxConnectionStatus(false, transportErrorText(e), testedAt)
        }
        return if (aiResp.isSuccessful) {
            FluxConnectionStatus(
                ok = true,
                message = "Verified Cloudflare token & Workers AI FLUX access for ${config.modelId}.",
                testedAtMs = testedAt,
                verifiedModel = config.modelId
            )
        } else {
            val msg = extractCfError(aiResp.body)
            FluxConnectionStatus(
                ok = false,
                message = "Token is valid, but Workers AI returned HTTP ${aiResp.code}" +
                    (if (!msg.isNullOrBlank()) ": $msg" else ". Ensure Workers AI Read & Edit permissions are enabled."),
                testedAtMs = testedAt
            )
        }
    }

    private suspend fun testProxy(config: FluxSnapshotConfig, testedAt: Long): FluxConnectionStatus {
        val body = JsonObject().apply {
            addProperty("action", "health")
            addProperty("modelId", config.modelId)
        }.toString()
        val headers = proxyHeaders(config, "application/json")
        val resp = try {
            transport.execute(HttpRequestSpec("POST", config.proxyUrl, headers, HttpBody.Text("application/json", body), VERIFY_TIMEOUT_MS))
        } catch (e: TransportException) {
            return FluxConnectionStatus(false, transportErrorText(e), testedAt)
        }
        return if (resp.isSuccessful && isCfSuccessOrProxyOk(resp.body)) {
            FluxConnectionStatus(
                ok = true,
                message = "Connected to secure FLUX backend proxy (${config.modelId}).",
                testedAtMs = testedAt,
                verifiedModel = config.modelId
            )
        } else {
            FluxConnectionStatus(
                ok = false,
                message = extractCfError(resp.body) ?: "Backend FLUX proxy returned HTTP ${resp.code}.",
                testedAtMs = testedAt
            )
        }
    }

    suspend fun generate(
        config: FluxSnapshotConfig,
        prompt: String,
        aspectRatio: String? = null,
        referenceImages: List<ImageInput> = emptyList(),
        seed: Int? = null
    ): FluxGenerateResult {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return FluxGenerateResult.Error("Describe the image you want Cloudflare FLUX to generate.")
        }
        if (!config.isConfigured) {
            return FluxGenerateResult.Error(
                "Cloudflare FLUX is not configured yet. Add your Account ID & API Token (or proxy URL) in Settings → AI & Models → Cloudflare FLUX.",
                isAuthError = true
            )
        }
        val spec = CloudflareFluxCatalog.specFor(config.modelId)
        val (w, h) = resolveDimensions(aspectRatio, config.width, config.height)

        val requestSpec = if (config.usesProxy) {
            buildProxyRequest(config, spec, cleanPrompt, w, h, referenceImages, seed)
        } else {
            if (!isValidAccountId(config.accountId)) {
                return FluxGenerateResult.Error("Cloudflare Account ID format looks invalid.", isAuthError = true)
            }
            buildDirectRequest(config, spec, cleanPrompt, w, h, referenceImages, seed)
        }

        val resp = try {
            transport.execute(requestSpec)
        } catch (e: TransportException) {
            return FluxGenerateResult.Error(
                message = transportErrorText(e),
                isTimeout = e.kind == TransportFailure.TIMEOUT
            )
        }

        if (!resp.isSuccessful) {
            val apiMsg = extractCfError(resp.body)
            return when (resp.code) {
                401, 403 -> FluxGenerateResult.Error(
                    apiMsg ?: "Cloudflare FLUX authentication failed (HTTP ${resp.code}). Check your API token & Workers AI permissions in Settings.",
                    code = resp.code,
                    isAuthError = true
                )
                429 -> FluxGenerateResult.Error(
                    apiMsg ?: "Cloudflare FLUX rate limit reached (HTTP 429). Please wait a moment and regenerate.",
                    code = 429,
                    isRateLimit = true
                )
                408, 504 -> FluxGenerateResult.Error(
                    apiMsg ?: "Cloudflare FLUX generation timed out (HTTP ${resp.code}). Try again.",
                    code = resp.code,
                    isTimeout = true
                )
                else -> FluxGenerateResult.Error(
                    apiMsg ?: "Cloudflare FLUX returned HTTP ${resp.code}.",
                    code = resp.code
                )
            }
        }

        val img = parseGeneratedImage(resp) ?: return FluxGenerateResult.Error(
            extractCfError(resp.body) ?: "Cloudflare FLUX answered without a readable image payload."
        )
        return FluxGenerateResult.Ok(img, spec.id, config.usesProxy)
    }

    internal fun buildDirectRequest(
        config: FluxSnapshotConfig,
        spec: FluxModelSpec,
        prompt: String,
        width: Int,
        height: Int,
        referenceImages: List<ImageInput>,
        seed: Int?
    ): HttpRequestSpec {
        val modelSlug = spec.id.trimStart('/')
        val url = "$CLOUDFLARE_API_BASE/accounts/${config.accountId}/ai/run/$modelSlug"
        val headers = LinkedHashMap<String, String>()
        headers["Authorization"] = "Bearer ${config.apiToken}"
        headers["Accept"] = "application/json, image/png, image/jpeg"

        return if (spec.payloadFormat == FluxPayloadFormat.JSON) {
            headers["Content-Type"] = "application/json"
            val json = JsonObject().apply {
                addProperty("prompt", prompt.take(2048))
                addProperty("steps", config.steps.coerceIn(1, spec.maxSteps))
                seed?.let { addProperty("seed", it) }
            }
            HttpRequestSpec("POST", url, headers, HttpBody.Text("application/json", json.toString()), GENERATE_TIMEOUT_MS)
        } else {
            val parts = ArrayList<MultipartPart>()
            parts += MultipartPart("prompt", value = prompt.take(2048))
            if (spec.supportsDimensions) {
                parts += MultipartPart("width", value = width.toString())
                parts += MultipartPart("height", value = height.toString())
            }
            // Distilled klein models use fixed steps; dev models accept configurable step counts
            if (!spec.id.contains("klein", ignoreCase = true)) {
                parts += MultipartPart("steps", value = config.steps.coerceIn(1, spec.maxSteps).toString())
            }
            seed?.let { parts += MultipartPart("seed", value = it.toString()) }
            if (spec.supportsReferenceImages && referenceImages.isNotEmpty()) {
                referenceImages.take(4).forEachIndexed { idx, img ->
                    val decoded = runCatching { Base64.getMimeDecoder().decode(img.base64) }.getOrNull()
                    if (decoded != null && decoded.isNotEmpty()) {
                        parts += MultipartPart(
                            name = "input_image_$idx",
                            filename = "ref_$idx.jpg",
                            contentType = img.mimeType.ifBlank { "image/jpeg" },
                            bytes = decoded
                        )
                    }
                }
            }
            HttpRequestSpec("POST", url, headers, HttpBody.Multipart(parts), GENERATE_TIMEOUT_MS)
        }
    }

    private fun buildProxyRequest(
        config: FluxSnapshotConfig,
        spec: FluxModelSpec,
        prompt: String,
        width: Int,
        height: Int,
        referenceImages: List<ImageInput>,
        seed: Int?
    ): HttpRequestSpec {
        val json = JsonObject().apply {
            addProperty("action", "generate")
            addProperty("modelId", spec.id)
            addProperty("prompt", prompt.take(2048))
            addProperty("width", width)
            addProperty("height", height)
            addProperty("steps", config.steps.coerceIn(1, spec.maxSteps))
            seed?.let { addProperty("seed", it) }
            if (referenceImages.isNotEmpty()) {
                val arr = JsonArray()
                referenceImages.take(4).forEach { r ->
                    arr.add(JsonObject().apply {
                        addProperty("mimeType", r.mimeType)
                        addProperty("base64", r.base64)
                    })
                }
                add("referenceImages", arr)
            }
        }
        return HttpRequestSpec(
            method = "POST",
            url = config.proxyUrl,
            headers = proxyHeaders(config, "application/json"),
            body = HttpBody.Text("application/json", json.toString()),
            timeoutMs = GENERATE_TIMEOUT_MS
        )
    }

    private fun proxyHeaders(config: FluxSnapshotConfig, contentType: String): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = contentType
        h["Accept"] = "application/json, image/png, image/jpeg"
        if (config.apiToken.isNotBlank()) h["x-flux-user-token"] = config.apiToken
        if (config.accountId.isNotBlank()) h["x-flux-account-id"] = config.accountId
        if (config.proxyAuthBearer.isNotBlank()) h["Authorization"] = "Bearer ${config.proxyAuthBearer}"
        if (config.proxyApiKeyHeader.isNotBlank()) h["apikey"] = config.proxyApiKeyHeader
        return h
    }

    internal fun parseGeneratedImage(response: HttpResponse): GeneratedImage? {
        response.bodyBytes?.takeIf { it.isNotEmpty() }?.let { raw ->
            val mime = detectImageMime(raw, response.headers["content-type"])
            return GeneratedImage(mime, raw)
        }
        val body = response.body.trim()
        if (body.isEmpty()) return null
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
        if (root.has("success") && !root.get("success").asBoolean) return null
        val resultObj = root.getAsJsonObject("result") ?: root
        val b64Raw = resultObj.get("image")?.takeIf { it.isJsonPrimitive }?.asString
            ?: root.get("image")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return null
        val cleanB64 = b64Raw.substringAfter("base64,", b64Raw).trim()
        val bytes = runCatching { Base64.getMimeDecoder().decode(cleanB64) }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val mime = detectImageMime(bytes, b64Raw.substringBefore(";", "").removePrefix("data:"))
        return GeneratedImage(mime, bytes)
    }

    internal fun detectImageMime(bytes: ByteArray, hint: String? = null): String {
        if (bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
            return "image/png"
        }
        if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        if (bytes.size >= 12 && bytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) && bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())) {
            return "image/webp"
        }
        val h = hint?.lowercase().orEmpty()
        return when {
            "png" in h -> "image/png"
            "webp" in h -> "image/webp"
            else -> "image/jpeg"
        }
    }

    private fun isCloudflareTokenVerifyEndpoint(value: String): Boolean {
        val normalized = value.trim().trimEnd('/').lowercase()
        return normalized == "$CLOUDFLARE_API_BASE/user/tokens/verify" ||
            Regex("^https://api\\.cloudflare\\.com/client/v4/accounts/[^/]+/tokens/verify$").matches(normalized)
    }

    private fun isCfSuccess(body: String): Boolean = runCatching {
        JsonParser.parseString(body).asJsonObject.get("success")?.asBoolean == true
    }.getOrDefault(false)

    private fun isCfSuccessOrProxyOk(body: String): Boolean = runCatching {
        val o = JsonParser.parseString(body).asJsonObject
        o.get("success")?.asBoolean == true || o.get("ok")?.asBoolean == true
    }.getOrDefault(false)

    private fun extractCfError(body: String): String? = runCatching {
        val root = JsonParser.parseString(body).asJsonObject
        val errArr = root.getAsJsonArray("errors")
        val first = errArr?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        first?.get("message")?.asString?.take(260)
            ?: root.get("error")?.takeIf { it.isJsonPrimitive }?.asString?.take(260)
            ?: root.getAsJsonObject("error")?.get("message")?.asString?.take(260)
    }.getOrNull()

    private fun transportErrorText(e: TransportException): String = when (e.kind) {
        TransportFailure.TIMEOUT -> "Cloudflare FLUX took too long to respond (timeout)."
        TransportFailure.UNREACHABLE -> "Could not reach Cloudflare Workers AI. Check your internet connection."
        TransportFailure.TLS -> "TLS certificate verification failed connecting to Cloudflare."
        TransportFailure.INVALID_URL -> "Configured Cloudflare endpoint or proxy URL is invalid."
    }

    companion object {
        const val CLOUDFLARE_API_BASE = "https://api.cloudflare.com/client/v4"
        const val VERIFY_TIMEOUT_MS = 20_000L
        const val GENERATE_TIMEOUT_MS = 180_000L

        fun isValidAccountId(accountId: String): Boolean =
            accountId.trim().matches(Regex("^[A-Za-z0-9_-]{16,64}$"))

        fun resolveDimensions(aspectRatio: String?, defaultW: Int, defaultH: Int): Pair<Int, Int> {
            return when (aspectRatio?.trim()) {
                "16:9" -> 1280 to 720
                "9:16" -> 720 to 1280
                "4:3" -> 1152 to 896
                "3:4" -> 896 to 1152
                "3:2" -> 1216 to 832
                "2:3" -> 832 to 1216
                "21:9" -> 1344 to 576
                "1:1" -> 1024 to 1024
                else -> defaultW.coerceIn(256, 2048) to defaultH.coerceIn(256, 2048)
            }
        }
    }
}
