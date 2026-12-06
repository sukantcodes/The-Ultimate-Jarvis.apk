package com.jarvis.assistant.tools.image

import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.provider.TransportException
import com.jarvis.assistant.provider.TransportFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What an image request produced: saved files, or a plain reason for the person. */
sealed class ImageOutcome {
    class Done(val files: List<File>, val note: String, val model: String, val seed: Int? = null, val engine: String = "Gemini") : ImageOutcome()
    class Failed(val message: String, val isAuthError: Boolean = false, val isRateLimit: Boolean = false, val isTimeout: Boolean = false) : ImageOutcome()
}

/**
 * Unified JARVIS image generation & editing service.
 * Prioritizes **Cloudflare Workers AI FLUX** whenever configured (account/token or backend proxy),
 * with transparent progress states, error handling, seed regeneration, and fallback to Gemini for
 * image editing when a reference-less FLUX.1 model is active alongside a Gemini key.
 */
class ImageService(
    private val transport: HttpTransport,
    private val apiKey: () -> String,
    private val outDir: File,
    private val preferredModel: () -> String = { "" },
    private val clock: () -> Long = System::currentTimeMillis,
    private val fluxConfig: (() -> FluxSnapshotConfig)? = null
) {
    @Volatile private var discovered: List<String> = emptyList()
    @Volatile private var discoveredAt = 0L
    private val fluxClient by lazy { CloudflareFluxClient(transport, clock) }

    suspend fun run(
        prompt: String,
        inputs: List<ImageInput>,
        aspectRatio: String?,
        size: String?,
        seed: Int? = null,
        onStage: ((String) -> Unit)? = null
    ): ImageOutcome {
        if (prompt.isBlank()) return ImageOutcome.Failed("Describe the picture you want.")
        val flux = fluxConfig?.invoke()
        val key = apiKey().trim()

        if (flux != null && flux.isConfigured) {
            val spec = CloudflareFluxCatalog.specFor(flux.modelId)
            val canUseFluxForInputs = inputs.isEmpty() || spec.supportsReferenceImages
            if (canUseFluxForInputs || key.isEmpty()) {
                onStage?.invoke("Connecting to Cloudflare ${spec.displayName}…")
                return when (val res = fluxClient.generate(flux, prompt, aspectRatio, inputs, seed)) {
                    is FluxGenerateResult.Ok -> {
                        onStage?.invoke("Saving image to JARVIS workspace…")
                        val files = withContext(Dispatchers.IO) { save(listOf(res.image), prefix = "jarvis_flux") }
                        if (files.isEmpty()) return ImageOutcome.Failed("Cloudflare FLUX generated the image but it could not be saved locally.")
                        val engineName = if (res.usedProxy) "Cloudflare FLUX (Proxy)" else "Cloudflare FLUX"
                        ImageOutcome.Done(files, "", res.modelId, seed = seed, engine = engineName)
                    }
                    is FluxGenerateResult.Error -> ImageOutcome.Failed(
                        message = res.message,
                        isAuthError = res.isAuthError,
                        isRateLimit = res.isRateLimit,
                        isTimeout = res.isTimeout
                    )
                }
            }
        }

        if (key.isEmpty()) {
            return ImageOutcome.Failed(
                "Cloudflare FLUX is not configured yet. Open Settings → AI & Models → Cloudflare FLUX to add your Account ID & API Token (or add a Gemini key).",
                isAuthError = true
            )
        }
        onStage?.invoke("Preparing image generation request…")
        val body = ImageGenProtocol.requestBody(prompt.trim(), inputs, aspectRatio, size)
        var lastProblem = "No image model answered."
        for (model in candidates(key)) {
            val response = try {
                transport.execute(HttpRequestSpec("POST", ImageGenProtocol.generateUrl(model), headers(key), HttpBody.Text("application/json", body), REQUEST_TIMEOUT_MS))
            } catch (e: TransportException) {
                return ImageOutcome.Failed(
                    message = when (e.kind) {
                        TransportFailure.TIMEOUT -> "The image service took too long. Try again in a moment."
                        TransportFailure.UNREACHABLE -> "Could not reach the image service. Check the internet connection."
                        else -> "The connection to the image service failed."
                    },
                    isTimeout = e.kind == TransportFailure.TIMEOUT
                )
            }
            when {
                response.isSuccessful -> {
                    val parsed = ImageGenProtocol.parseResponse(response.body)
                    if (parsed.images.isNotEmpty()) {
                        val files = withContext(Dispatchers.IO) { save(parsed.images) }
                        if (files.isEmpty()) return ImageOutcome.Failed("The picture was made but could not be saved on this device.")
                        return ImageOutcome.Done(files, parsed.text, model, seed = seed, engine = "Gemini Image")
                    }
                    // A model that answers without a picture: a refusal is final, anything else tries the next model.
                    lastProblem = parsed.failure ?: lastProblem
                    if (parsed.failure?.contains("refused") == true || parsed.failure?.contains("safety") == true) return ImageOutcome.Failed(lastProblem)
                }
                response.code == 401 -> return ImageOutcome.Failed("The Gemini API key was not accepted (401). Check the key in Settings.", isAuthError = true)
                // Quota and access differ per model (the larger ones often have none on a free key), so the next one is tried.
                response.code == 403 -> lastProblem = "This Gemini key is not allowed to make pictures (403): " + (apiMessage(response.body) ?: "access denied")
                response.code == 429 -> lastProblem = "No image quota is left on this Gemini key (free keys often have none for image models): " + (apiMessage(response.body) ?: "rate limit reached")
                response.code == 404 || response.code == 400 -> lastProblem = apiMessage(response.body) ?: "Model $model is not available for this key."
                else -> lastProblem = apiMessage(response.body) ?: "The image service answered with an error (${response.code})."
            }
        }
        discovered = emptyList() // the list may be stale; look again next time
        return ImageOutcome.Failed(lastProblem)
    }

    private fun headers(key: String) = mapOf("x-goog-api-key" to key, "Accept" to "application/json")

    /** Preferred model first, then discovered models, then the built-in fallbacks. */
    private suspend fun candidates(key: String): List<String> {
        val list = LinkedHashSet<String>()
        preferredModel().trim().takeIf { it.isNotEmpty() }?.let { list += it }
        list += discover(key)
        list += ImageGenProtocol.FALLBACK_MODELS
        return list.toList()
    }

    private suspend fun discover(key: String): List<String> {
        val now = clock()
        if (discovered.isNotEmpty() && now - discoveredAt < DISCOVERY_TTL_MS) return discovered
        val found = ArrayList<String>()
        var token: String? = null
        try {
            var pages = 0
            do {
                val r = transport.execute(HttpRequestSpec("GET", ImageGenProtocol.listModelsUrl(token), headers(key), null, 20_000L))
                if (!r.isSuccessful) break
                found += ImageGenProtocol.imageModelsFromList(r.body)
                token = try { JsonParser.parseString(r.body).asJsonObject.get("nextPageToken")?.asString?.takeIf { it.isNotEmpty() } } catch (_: Exception) { null }
                pages++
            } while (token != null && pages < 3)
        } catch (_: TransportException) { /* fall back to the built-in list */ }
        val ranked = ImageGenProtocol.rank(found)
        if (ranked.isNotEmpty()) { discovered = ranked; discoveredAt = now }
        return ranked
    }

    private fun save(images: List<GeneratedImage>, prefix: String = "jarvis_image"): List<File> {
        outDir.mkdirs()
        val stamp = clock()
        val saved = ArrayList<File>()
        images.forEachIndexed { i, img ->
            val file = File(outDir, "${prefix}_${stamp}_${i + 1}.${img.extension}")
            try { file.writeBytes(img.bytes); saved += file } catch (_: java.io.IOException) { file.delete() }
        }
        return saved
    }

    private fun apiMessage(body: String): String? = try {
        JsonParser.parseString(body).asJsonObject.getAsJsonObject("error")?.get("message")?.asString?.take(300)
    } catch (_: JsonParseException) { null } catch (_: IllegalStateException) { null }

    companion object {
        const val REQUEST_TIMEOUT_MS = 180_000L
        const val DISCOVERY_TTL_MS = 6 * 60 * 60 * 1000L
    }
}
