package com.jarvis.assistant.tools.image

import android.content.Context
import com.jarvis.assistant.provider.AndroidKeyVault
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.ToolRuntime

enum class FluxPayloadFormat { JSON, MULTIPART }

data class FluxModelSpec(
    val id: String,
    val displayName: String,
    val payloadFormat: FluxPayloadFormat,
    val defaultSteps: Int,
    val maxSteps: Int,
    val supportsDimensions: Boolean,
    val supportsReferenceImages: Boolean,
    val summary: String
)

data class FluxConnectionStatus(
    val ok: Boolean,
    val message: String,
    val testedAtMs: Long,
    val verifiedModel: String = ""
)

data class FluxSnapshotConfig(
    val accountId: String,
    val apiToken: String,
    val modelId: String,
    val proxyUrl: String,
    val width: Int,
    val height: Int,
    val steps: Int,
    val proxyAuthBearer: String = "",
    val proxyApiKeyHeader: String = ""
) {
    val usesProxy: Boolean get() = proxyUrl.startsWith("https://", ignoreCase = true)
    val isConfigured: Boolean
        get() = usesProxy || (accountId.isNotBlank() && apiToken.isNotBlank())
}

/**
 * Encrypted on-device configuration and model registry for Cloudflare FLUX image generation.
 *
 * Account ID and Bearer API Token live exclusively inside AES-256 [AndroidKeyVault]
 * (never logged, never stored in plain preferences) and are registered with [SecretRedactor].
 */
object CloudflareFluxCatalog {
    const val MODEL_FLUX_1_SCHNELL = "@cf/black-forest-labs/flux-1-schnell"
    const val MODEL_FLUX_2_DEV = "@cf/black-forest-labs/flux-2-dev"
    const val MODEL_FLUX_2_KLEIN_4B = "@cf/black-forest-labs/flux-2-klein-4b"
    const val MODEL_FLUX_2_KLEIN_9B = "@cf/black-forest-labs/flux-2-klein-9b"

    val MODELS = listOf(
        FluxModelSpec(
            id = MODEL_FLUX_1_SCHNELL,
            displayName = "FLUX.1 [schnell] (Fast 4-Step JSON)",
            payloadFormat = FluxPayloadFormat.JSON,
            defaultSteps = 4,
            maxSteps = 8,
            supportsDimensions = false,
            supportsReferenceImages = false,
            summary = "Ultra-fast 1-8 step generation using JSON payload"
        ),
        FluxModelSpec(
            id = MODEL_FLUX_2_DEV,
            displayName = "FLUX.2 [dev] (High-Craft Studio)",
            payloadFormat = FluxPayloadFormat.MULTIPART,
            defaultSteps = 20,
            maxSteps = 50,
            supportsDimensions = true,
            supportsReferenceImages = true,
            summary = "High-detail photorealistic & multi-reference multipart pipeline"
        ),
        FluxModelSpec(
            id = MODEL_FLUX_2_KLEIN_4B,
            displayName = "FLUX.2 [klein-4B] (Rapid Distilled)",
            payloadFormat = FluxPayloadFormat.MULTIPART,
            defaultSteps = 4,
            maxSteps = 4,
            supportsDimensions = true,
            supportsReferenceImages = true,
            summary = "Fast distilled 4B model with custom dimensions & reference editing"
        ),
        FluxModelSpec(
            id = MODEL_FLUX_2_KLEIN_9B,
            displayName = "FLUX.2 [klein-9B] (Ultra Fidelity)",
            payloadFormat = FluxPayloadFormat.MULTIPART,
            defaultSteps = 4,
            maxSteps = 4,
            supportsDimensions = true,
            supportsReferenceImages = true,
            summary = "Sharp typography & flagship multi-image editing"
        )
    )

    fun specFor(modelId: String): FluxModelSpec {
        val trimmed = modelId.trim()
        MODELS.firstOrNull { it.id.equals(trimmed, ignoreCase = true) }?.let { return it }
        return if (trimmed.contains("flux-2", ignoreCase = true)) {
            FluxModelSpec(
                id = trimmed.ifBlank { MODEL_FLUX_2_DEV },
                displayName = trimmed.ifBlank { "Custom FLUX.2" },
                payloadFormat = FluxPayloadFormat.MULTIPART,
                defaultSteps = 20,
                maxSteps = 50,
                supportsDimensions = true,
                supportsReferenceImages = true,
                summary = "Custom FLUX.2 endpoint (multipart/form-data)"
            )
        } else {
            MODELS.first()
        }
    }
}

class CloudflareFluxStore(
    context: Context,
    private val redactor: SecretRedactor? = ToolRuntime.redactorIfBuilt()
) {
    private val app = context.applicationContext
    private val vault = AndroidKeyVault(app)
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val isVaultAvailable: Boolean get() = vault.available

    fun saveCredentials(accountId: String, apiToken: String): Boolean {
        val acc = accountId.trim()
        val tok = apiToken.trim()
        if (!vault.available) return false
        val okAcc = if (acc.isEmpty()) { vault.delete(KEY_ACCOUNT_ID); true } else vault.store(KEY_ACCOUNT_ID, acc)
        val okTok = if (tok.isEmpty()) { vault.delete(KEY_API_TOKEN); true } else vault.store(KEY_API_TOKEN, tok)
        if (tok.isNotBlank()) redactor?.register(tok)
        return okAcc && okTok
    }

    fun clearCredentials() {
        vault.load(KEY_API_TOKEN)?.reveal()?.let { redactor?.forget(it) }
        vault.delete(KEY_ACCOUNT_ID)
        vault.delete(KEY_API_TOKEN)
        prefs.edit().remove(KEY_LAST_TEST_OK).remove(KEY_LAST_TEST_MSG).remove(KEY_LAST_TEST_AT).apply()
    }

    fun getAccountId(): String = vault.load(KEY_ACCOUNT_ID)?.reveal().orEmpty().trim()

    fun getApiToken(): String = vault.load(KEY_API_TOKEN)?.reveal().orEmpty().trim().also { tok ->
        if (tok.isNotBlank()) redactor?.register(tok)
    }

    fun maskedToken(): String {
        val tok = getApiToken()
        return when {
            tok.isBlank() -> "Not set"
            tok.length <= 8 -> "••••••••"
            else -> tok.take(4) + "••••••••" + tok.takeLast(4)
        }
    }

    var modelId: String
        get() = prefs.getString(KEY_MODEL_ID, CloudflareFluxCatalog.MODEL_FLUX_1_SCHNELL)
            ?.ifBlank { CloudflareFluxCatalog.MODEL_FLUX_1_SCHNELL }
            ?: CloudflareFluxCatalog.MODEL_FLUX_1_SCHNELL
        set(value) { prefs.edit().putString(KEY_MODEL_ID, value.trim().ifBlank { CloudflareFluxCatalog.MODEL_FLUX_1_SCHNELL }).apply() }

    var proxyUrl: String
        get() = prefs.getString(KEY_PROXY_URL, "").orEmpty().trim()
        set(value) { prefs.edit().putString(KEY_PROXY_URL, value.trim()).apply() }

    var steps: Int
        get() = prefs.getInt(KEY_STEPS, 4).coerceIn(1, 50)
        set(value) { prefs.edit().putInt(KEY_STEPS, value.coerceIn(1, 50)).apply() }

    var width: Int
        get() = prefs.getInt(KEY_WIDTH, 1024).coerceIn(256, 2048)
        set(value) { prefs.edit().putInt(KEY_WIDTH, value.coerceIn(256, 2048)).apply() }

    var height: Int
        get() = prefs.getInt(KEY_HEIGHT, 1024).coerceIn(256, 2048)
        set(value) { prefs.edit().putInt(KEY_HEIGHT, value.coerceIn(256, 2048)).apply() }

    fun saveTestStatus(status: FluxConnectionStatus) {
        prefs.edit()
            .putBoolean(KEY_LAST_TEST_OK, status.ok)
            .putString(KEY_LAST_TEST_MSG, status.message.take(280))
            .putLong(KEY_LAST_TEST_AT, status.testedAtMs)
            .apply()
    }

    fun lastTestStatus(): FluxConnectionStatus? {
        val ts = prefs.getLong(KEY_LAST_TEST_AT, 0L)
        if (ts <= 0L) return null
        return FluxConnectionStatus(
            ok = prefs.getBoolean(KEY_LAST_TEST_OK, false),
            message = prefs.getString(KEY_LAST_TEST_MSG, "").orEmpty(),
            testedAtMs = ts
        )
    }

    fun snapshot(): FluxSnapshotConfig {
        val tok = getApiToken()
        val supaJwt = runCatching { com.jarvis.assistant.auth.AuthManager.session.value?.accessToken.orEmpty() }.getOrDefault("")
        val supaAnon = com.jarvis.assistant.BuildConfig.SUPABASE_PUBLISHABLE_KEY
        return FluxSnapshotConfig(
            accountId = getAccountId(),
            apiToken = tok,
            modelId = modelId,
            proxyUrl = proxyUrl,
            width = width,
            height = height,
            steps = steps,
            proxyAuthBearer = supaJwt,
            proxyApiKeyHeader = supaAnon
        )
    }

    companion object {
        private const val PREFS_NAME = "jarvis_cloudflare_flux"
        private const val KEY_ACCOUNT_ID = "cf_flux_account_id"
        private const val KEY_API_TOKEN = "cf_flux_api_token"
        private const val KEY_MODEL_ID = "cf_flux_model_id"
        private const val KEY_PROXY_URL = "cf_flux_proxy_url"
        private const val KEY_STEPS = "cf_flux_steps"
        private const val KEY_WIDTH = "cf_flux_width"
        private const val KEY_HEIGHT = "cf_flux_height"
        private const val KEY_LAST_TEST_OK = "cf_flux_test_ok"
        private const val KEY_LAST_TEST_MSG = "cf_flux_test_msg"
        private const val KEY_LAST_TEST_AT = "cf_flux_test_at"
    }
}
