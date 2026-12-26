package com.jarvis.assistant.gmail

import android.content.Context
import android.content.SharedPreferences
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.provider.AndroidKeyVault
import com.jarvis.assistant.provider.KeyVault
import com.jarvis.assistant.tools.SecretRedactor

/**
 * Keystore-backed encrypted credential and configuration store for API & Email Skill Hub.
 *
 * All secrets (Gemini API key, Gmail OAuth access tokens, Google Custom Search API key,
 * Custom Webhook URL/secret) live exclusively inside Android Keystore / EncryptedSharedPreferences
 * via [KeyVault] and [AppPreferences], never in plaintext prefs, logs, or prompts.
 */
class SkillHubStorage @JvmOverloads constructor(
    context: Context,
    private val vault: KeyVault = AndroidKeyVault(context.applicationContext),
    private val redactor: SecretRedactor? = null,
    private val appPrefs: AppPreferences? = null,
    private val useAppPrefsForGemini: Boolean = vault is AndroidKeyVault
) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun prefsBackend(): AppPreferences =
        appPrefs
            ?: runCatching { com.jarvis.assistant.JarvisApp.instance.preferences }.getOrNull()
            ?: AppPreferences(appContext)

    // --- Gemini Intelligence Configuration ---

    var selectedIntelligenceModel: String
        get() {
            val saved = prefs.getString(KEY_GEMINI_MODEL, DEFAULT_INTELLIGENCE_MODEL).orEmpty().trim()
            return if (saved.isNotEmpty()) saved else DEFAULT_INTELLIGENCE_MODEL
        }
        set(value) {
            val clean = value.trim().removePrefix("models/").ifBlank { DEFAULT_INTELLIGENCE_MODEL }
            prefs.edit().putString(KEY_GEMINI_MODEL, clean).apply()
        }

    fun getGeminiApiKey(): String {
        val raw = if (useAppPrefsForGemini) {
            runCatching { prefsBackend().apiKey.trim() }.getOrElse {
                vault.load(VAULT_GEMINI_API_KEY)?.reveal()?.trim().orEmpty()
            }
        } else {
            vault.load(VAULT_GEMINI_API_KEY)?.reveal()?.trim().orEmpty()
        }
        if (raw.isNotEmpty()) redactor?.register(raw)
        return raw
    }

    fun hasGeminiApiKey(): Boolean = getGeminiApiKey().isNotEmpty()

    fun getMaskedGeminiKey(): String = OAuthConfigParser.maskSecret(getGeminiApiKey())

    fun saveGeminiApiKey(key: String) {
        val clean = key.trim()
        val previous = getGeminiApiKey()
        if (previous.isNotEmpty()) redactor?.forget(previous)
        if (useAppPrefsForGemini) {
            runCatching { prefsBackend().apiKey = clean }.onFailure {
                vault.store(VAULT_GEMINI_API_KEY, clean)
            }
        } else {
            if (clean.isEmpty()) vault.delete(VAULT_GEMINI_API_KEY)
            else vault.store(VAULT_GEMINI_API_KEY, clean)
        }
        if (clean.isNotEmpty()) redactor?.register(clean)
    }

    fun clearGeminiApiKey() {
        val previous = getGeminiApiKey()
        if (previous.isNotEmpty()) redactor?.forget(previous)
        if (useAppPrefsForGemini) {
            runCatching { prefsBackend().apiKey = "" }.onFailure {
                vault.delete(VAULT_GEMINI_API_KEY)
            }
        } else {
            vault.delete(VAULT_GEMINI_API_KEY)
        }
    }

    // --- Gmail OAuth Credentials & Connection State ---

    fun saveGmailToken(
        email: String?,
        accessToken: String,
        expiresAtEpochMs: Long,
        scopes: Set<String> = setOf(SkillHubCatalog.GMAIL_SCOPE)
    ): Boolean {
        val cleanToken = accessToken.trim()
        if (cleanToken.isEmpty()) return false
        getGmailAccessToken()?.let { redactor?.forget(it) }
        val stored = vault.store(VAULT_GMAIL_ACCESS_TOKEN, cleanToken)
        if (!stored) return false
        redactor?.register(cleanToken)
        prefs.edit()
            .putString(KEY_GMAIL_EMAIL, email?.trim().orEmpty())
            .putLong(KEY_GMAIL_TOKEN_EXPIRY_MS, expiresAtEpochMs)
            .putString(KEY_GMAIL_STATUS, GmailConnectionStatus.CONNECTED.name)
            .putString(KEY_GMAIL_LAST_ERROR, "")
            .putStringSet(KEY_GMAIL_SCOPES, scopes)
            .putLong(KEY_GMAIL_CONNECTED_AT_MS, System.currentTimeMillis())
            .apply()
        return true
    }

    fun getGmailAccessToken(): String? =
        vault.load(VAULT_GMAIL_ACCESS_TOKEN)?.reveal()?.trim()?.takeIf { it.isNotEmpty() }?.also {
            redactor?.register(it)
        }

    fun isGmailTokenExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val exp = prefs.getLong(KEY_GMAIL_TOKEN_EXPIRY_MS, 0L)
        if (exp <= 0L) return false
        // Refresh 90 seconds early so API requests do not race expiry mid-flight.
        return nowMs >= (exp - 90_000L)
    }

    fun getConnectedGmailEmail(): String =
        prefs.getString(KEY_GMAIL_EMAIL, "").orEmpty().trim()

    fun setConnectedGmailEmail(email: String) {
        prefs.edit().putString(KEY_GMAIL_EMAIL, email.trim()).apply()
    }

    fun getGmailStatus(): GmailConnectionStatus {
        val raw = prefs.getString(KEY_GMAIL_STATUS, GmailConnectionStatus.DISCONNECTED.name)
        val parsed = runCatching { GmailConnectionStatus.valueOf(raw ?: "") }
            .getOrDefault(GmailConnectionStatus.DISCONNECTED)
        if (parsed == GmailConnectionStatus.CONNECTED && getGmailAccessToken() == null) {
            return GmailConnectionStatus.REAUTH_REQUIRED
        }
        return parsed
    }

    fun getGmailLastError(): String = prefs.getString(KEY_GMAIL_LAST_ERROR, "").orEmpty()

    fun markGmailError(status: GmailConnectionStatus, message: String) {
        prefs.edit()
            .putString(KEY_GMAIL_STATUS, status.name)
            .putString(KEY_GMAIL_LAST_ERROR, message.trim().take(300))
            .apply()
    }

    fun clearGmailTokenOnly() {
        getGmailAccessToken()?.let { redactor?.forget(it) }
        vault.delete(VAULT_GMAIL_ACCESS_TOKEN)
        prefs.edit().putLong(KEY_GMAIL_TOKEN_EXPIRY_MS, 0L).apply()
    }

    fun disconnectGmail() {
        clearGmailTokenOnly()
        prefs.edit()
            .remove(KEY_GMAIL_EMAIL)
            .remove(KEY_GMAIL_SCOPES)
            .remove(KEY_GMAIL_CONNECTED_AT_MS)
            .putString(KEY_GMAIL_STATUS, GmailConnectionStatus.DISCONNECTED.name)
            .putString(KEY_GMAIL_LAST_ERROR, "")
            .apply()
    }

    // --- Public OAuth Config Import (Zero Client Secrets) ---

    fun saveImportedPublicOAuthConfig(config: ParsedOAuthConfig) {
        prefs.edit()
            .putString(KEY_OAUTH_PUBLIC_CLIENT_ID, config.clientId)
            .putString(KEY_OAUTH_PROJECT_ID, config.projectId.orEmpty())
            .putString(KEY_OAUTH_CLIENT_TYPE, config.clientType)
            .putString(KEY_OAUTH_PACKAGE_NAME, config.packageName.orEmpty())
            .apply()
    }

    fun getImportedPublicClientId(): String =
        prefs.getString(KEY_OAUTH_PUBLIC_CLIENT_ID, "").orEmpty().trim()

    fun getImportedOAuthSummary(): String {
        val cid = getImportedPublicClientId()
        if (cid.isEmpty()) return "Using app's default Android OAuth registration"
        val maskedId = if (cid.length > 26) cid.take(14) + "…" + cid.takeLast(12) else cid
        val project = prefs.getString(KEY_OAUTH_PROJECT_ID, "").orEmpty().trim()
        return if (project.isNotEmpty()) "Project $project ($maskedId)" else maskedId
    }

    fun clearImportedPublicOAuthConfig() {
        prefs.edit()
            .remove(KEY_OAUTH_PUBLIC_CLIENT_ID)
            .remove(KEY_OAUTH_PROJECT_ID)
            .remove(KEY_OAUTH_CLIENT_TYPE)
            .remove(KEY_OAUTH_PACKAGE_NAME)
            .apply()
    }

    // --- Optional Integrations ---

    fun getCustomSearchConfig(): CustomSearchConfig {
        val key = vault.load(VAULT_CSE_API_KEY)?.reveal()?.trim().orEmpty()
        if (key.isNotEmpty()) redactor?.register(key)
        val cx = prefs.getString(KEY_CSE_ENGINE_ID, "").orEmpty().trim()
        val enabled = prefs.getBoolean(KEY_CSE_ENABLED, false)
        return CustomSearchConfig(apiKey = key, engineId = cx, enabled = enabled)
    }

    fun saveCustomSearchConfig(apiKey: String?, engineId: String?, enabled: Boolean): Boolean {
        val cleanEngine = engineId?.trim().orEmpty()
        val existingKey = vault.load(VAULT_CSE_API_KEY)?.reveal()?.trim().orEmpty()
        val finalKey = apiKey?.trim()?.takeIf { it.isNotEmpty() } ?: existingKey
        var ok = true
        if (apiKey != null) {
            if (existingKey.isNotEmpty()) redactor?.forget(existingKey)
            if (apiKey.trim().isEmpty()) {
                vault.delete(VAULT_CSE_API_KEY)
            } else {
                ok = vault.store(VAULT_CSE_API_KEY, apiKey.trim())
                if (ok) redactor?.register(apiKey.trim())
            }
        } else if (finalKey.isNotEmpty()) {
            redactor?.register(finalKey)
        }
        prefs.edit()
            .putString(KEY_CSE_ENGINE_ID, cleanEngine)
            .putBoolean(KEY_CSE_ENABLED, enabled)
            .apply()
        return ok
    }

    fun setCustomSearchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CSE_ENABLED, enabled).apply()
    }

    fun getWebhookConfig(): WebhookConfig {
        val url = vault.load(VAULT_WEBHOOK_URL)?.reveal()?.trim().orEmpty()
        val secret = vault.load(VAULT_WEBHOOK_SECRET)?.reveal()?.trim().orEmpty()
        if (secret.isNotEmpty()) redactor?.register(secret)
        val enabled = prefs.getBoolean(KEY_WEBHOOK_ENABLED, false)
        return WebhookConfig(url = url, secret = secret, enabled = enabled)
    }

    fun saveWebhookConfig(url: String, secret: String?, enabled: Boolean): Boolean {
        val cleanUrl = url.trim()
        var ok = true
        if (cleanUrl.isEmpty()) {
            vault.delete(VAULT_WEBHOOK_URL)
        } else {
            ok = vault.store(VAULT_WEBHOOK_URL, cleanUrl)
        }
        if (secret != null) {
            vault.load(VAULT_WEBHOOK_SECRET)?.reveal()?.let { redactor?.forget(it) }
            val cleanSecret = secret.trim()
            if (cleanSecret.isEmpty()) {
                vault.delete(VAULT_WEBHOOK_SECRET)
            } else {
                ok = ok && vault.store(VAULT_WEBHOOK_SECRET, cleanSecret)
                if (ok) redactor?.register(cleanSecret)
            }
        }
        prefs.edit().putBoolean(KEY_WEBHOOK_ENABLED, enabled).apply()
        return ok
    }

    fun setWebhookEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEBHOOK_ENABLED, enabled).apply()
    }

    // --- Autonomous Reply Mode ---

    var replyMode: ReplyMode
        get() = ReplyMode.fromStorage(prefs.getString(KEY_REPLY_MODE, ReplyMode.CONFIRMATION_REQUIRED.storageValue))
        set(value) {
            prefs.edit().putString(KEY_REPLY_MODE, value.storageValue).apply()
        }

    // --- Sunday Weekly Auto-Report Config & Status ---

    fun getSundayScheduleState(nextRunCalculator: (Boolean, Int, Int) -> Long = { _, _, _ -> 0L }): SundayScheduleState {
        val enabled = prefs.getBoolean(KEY_SUNDAY_ENABLED, true)
        val hour = prefs.getInt(KEY_SUNDAY_HOUR, 9).coerceIn(0, 23)
        val minute = prefs.getInt(KEY_SUNDAY_MINUTE, 0).coerceIn(0, 59)
        val lastRunAtMs = prefs.getLong(KEY_SUNDAY_LAST_RUN_MS, 0L)
        val lastSuccessAtMs = prefs.getLong(KEY_SUNDAY_LAST_SUCCESS_MS, 0L)
        val rawStatus = prefs.getString(KEY_SUNDAY_LAST_STATUS, ReportExecutionStatus.NEVER_RUN.name)
        val status = runCatching { ReportExecutionStatus.valueOf(rawStatus ?: "") }
            .getOrDefault(ReportExecutionStatus.NEVER_RUN)
        val lastMsg = prefs.getString(KEY_SUNDAY_LAST_MSG, "").orEmpty()
        val lastPdf = prefs.getString(KEY_SUNDAY_LAST_PDF, null)?.takeIf { it.isNotBlank() }
        val lastTurn = prefs.getString(KEY_SUNDAY_LAST_TURN_ID, null)?.takeIf { it.isNotBlank() }
        val savedNext = prefs.getLong(KEY_SUNDAY_NEXT_RUN_MS, 0L)
        val computedNext = if (enabled) nextRunCalculator(enabled, hour, minute) else 0L
        val next = if (computedNext > 0L) computedNext else savedNext
        return SundayScheduleState(
            enabled = enabled,
            hour = hour,
            minute = minute,
            lastRunAtMs = lastRunAtMs,
            lastSuccessAtMs = lastSuccessAtMs,
            lastStatus = status,
            lastMessage = lastMsg,
            lastPdfPath = lastPdf,
            lastTurnId = lastTurn,
            nextRunAtMs = next
        )
    }

    fun updateSundayScheduleConfig(enabled: Boolean, hour: Int, minute: Int, nextRunAtMs: Long) {
        prefs.edit()
            .putBoolean(KEY_SUNDAY_ENABLED, enabled)
            .putInt(KEY_SUNDAY_HOUR, hour.coerceIn(0, 23))
            .putInt(KEY_SUNDAY_MINUTE, minute.coerceIn(0, 59))
            .putLong(KEY_SUNDAY_NEXT_RUN_MS, nextRunAtMs)
            .apply()
    }

    fun recordSundayRunStatus(
        status: ReportExecutionStatus,
        message: String,
        pdfPath: String? = null,
        turnId: String? = null,
        nextRunAtMs: Long? = null
    ) {
        val now = System.currentTimeMillis()
        prefs.edit().apply {
            putString(KEY_SUNDAY_LAST_STATUS, status.name)
            putString(KEY_SUNDAY_LAST_MSG, message.take(400))
            if (status != ReportExecutionStatus.RUNNING) {
                putLong(KEY_SUNDAY_LAST_RUN_MS, now)
            }
            if (status == ReportExecutionStatus.SUCCEEDED) {
                putLong(KEY_SUNDAY_LAST_SUCCESS_MS, now)
            }
            if (!pdfPath.isNullOrBlank()) putString(KEY_SUNDAY_LAST_PDF, pdfPath)
            if (!turnId.isNullOrBlank()) putString(KEY_SUNDAY_LAST_TURN_ID, turnId)
            if (nextRunAtMs != null) putLong(KEY_SUNDAY_NEXT_RUN_MS, nextRunAtMs)
        }.apply()
    }

    fun lastSundayReportSlotKey(): String =
        prefs.getString(KEY_SUNDAY_LAST_SLOT_KEY, "").orEmpty()

    fun markSundayReportSlotExecuted(slotKey: String) {
        prefs.edit().putString(KEY_SUNDAY_LAST_SLOT_KEY, slotKey).apply()
    }

    val isKeystoreAvailable: Boolean get() = vault.available
    val keystoreError: String? get() = vault.lastError

    companion object {
        private const val PREFS_NAME = "jarvis_skill_hub_prefs"
        private const val DEFAULT_INTELLIGENCE_MODEL = com.jarvis.assistant.study.ai.GeminiModels.DEFAULT_FLASH_MODEL

        private const val VAULT_GEMINI_API_KEY = "hub_secret_gemini_api_key"
        private const val VAULT_GMAIL_ACCESS_TOKEN = "hub_secret_gmail_access_token"
        private const val VAULT_CSE_API_KEY = "hub_secret_cse_api_key"
        private const val VAULT_WEBHOOK_URL = "hub_secret_webhook_url"
        private const val VAULT_WEBHOOK_SECRET = "hub_secret_webhook_secret"

        private const val KEY_GEMINI_MODEL = "gemini_intelligence_model"
        private const val KEY_GMAIL_EMAIL = "gmail_email"
        private const val KEY_GMAIL_TOKEN_EXPIRY_MS = "gmail_token_expiry_ms"
        private const val KEY_GMAIL_STATUS = "gmail_status"
        private const val KEY_GMAIL_LAST_ERROR = "gmail_last_error"
        private const val KEY_GMAIL_SCOPES = "gmail_scopes"
        private const val KEY_GMAIL_CONNECTED_AT_MS = "gmail_connected_at_ms"

        private const val KEY_OAUTH_PUBLIC_CLIENT_ID = "oauth_public_client_id"
        private const val KEY_OAUTH_PROJECT_ID = "oauth_project_id"
        private const val KEY_OAUTH_CLIENT_TYPE = "oauth_client_type"
        private const val KEY_OAUTH_PACKAGE_NAME = "oauth_package_name"

        private const val KEY_CSE_ENGINE_ID = "cse_engine_id"
        private const val KEY_CSE_ENABLED = "cse_enabled"
        private const val KEY_WEBHOOK_ENABLED = "webhook_enabled"
        private const val KEY_REPLY_MODE = "reply_mode"

        private const val KEY_SUNDAY_ENABLED = "sunday_enabled"
        private const val KEY_SUNDAY_HOUR = "sunday_hour"
        private const val KEY_SUNDAY_MINUTE = "sunday_minute"
        private const val KEY_SUNDAY_LAST_RUN_MS = "sunday_last_run_ms"
        private const val KEY_SUNDAY_LAST_SUCCESS_MS = "sunday_last_success_ms"
        private const val KEY_SUNDAY_LAST_STATUS = "sunday_last_status"
        private const val KEY_SUNDAY_LAST_MSG = "sunday_last_msg"
        private const val KEY_SUNDAY_LAST_PDF = "sunday_last_pdf"
        private const val KEY_SUNDAY_LAST_TURN_ID = "sunday_last_turn_id"
        private const val KEY_SUNDAY_NEXT_RUN_MS = "sunday_next_run_ms"
        private const val KEY_SUNDAY_LAST_SLOT_KEY = "sunday_last_slot_key"
    }
}
