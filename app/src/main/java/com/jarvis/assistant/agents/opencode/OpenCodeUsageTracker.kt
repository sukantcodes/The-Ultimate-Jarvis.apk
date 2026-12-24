package com.jarvis.assistant.agents.opencode

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class OpenCodeUsageSnapshot(
    val userId: String,
    val requestsUsed: Long,
    val dailyRequestsUsed: Long,
    val dailyLimit: Long,
    val monthlyLimit: Long,
    val remainingDaily: Long,
    val remainingMonthly: Long,
    val tokensInput: Long = 0L,
    val tokensOutput: Long = 0L,
    val dailyResetAt: String = "",
    val monthlyResetAt: String = "",
    val enforcedByServer: Boolean = true
) {
    val isExhausted: Boolean
        get() = enforcedByServer && (remainingDaily <= 0L || remainingMonthly <= 0L)

    fun compactLabel(): String = "$dailyRequestsUsed/$dailyLimit today"
}

sealed class UsageReservation {
    data class Allowed(val snapshot: OpenCodeUsageSnapshot?, val duplicate: Boolean = false) : UsageReservation()
    data class LimitExceeded(val reason: String, val snapshot: OpenCodeUsageSnapshot) : UsageReservation()
    data object Unavailable : UsageReservation()
}

/**
 * Per-user usage & quota accounting client backed by the `opencode-usage` Supabase Edge Function.
 *
 * Security & isolation guarantees:
 * - Sends only `SupabaseConfig.publishableKey` and the authenticated user's own JWT (never a service-role key).
 * - Never sends a client-supplied `user_id` or usage counter to the backend.
 * - Immediately clears cached state and in-memory idempotency keys when the active user changes or signs out.
 * - Degrades honestly when in guest mode, unconfigured builds, offline, or before backend migration deployment:
 *   never fakes counters and never falsely blocks local BYOK OpenCode usage.
 */
class OpenCodeUsageTracker(
    private val context: Context? = null,
    private val httpClient: OkHttpClient = defaultClient(),
    private val endpointOverride: String? = null
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val _snapshot = MutableStateFlow<OpenCodeUsageSnapshot?>(null)
    val snapshot: StateFlow<OpenCodeUsageSnapshot?> = _snapshot.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val recordedIds = Collections.synchronizedSet(LinkedHashSet<String>())

    @Volatile private var activeUserId: String? = null

    fun syncActiveUser(userId: String?) {
        val normalized = userId?.takeIf { it.isNotBlank() }
        if (normalized != activeUserId) {
            activeUserId = normalized
            _snapshot.value = null
            _lastError.value = null
            synchronized(recordedIds) { recordedIds.clear() }
        }
    }

    suspend fun refreshStatus(): OpenCodeUsageSnapshot? = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext null
        if (!SupabaseConfig.isConfigured && endpointOverride == null) return@withContext null
        runCatching { AuthManager.init(ctx) }
        val userId = AuthManager.session.value?.userId
        syncActiveUser(userId)
        if (userId.isNullOrBlank()) return@withContext null
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return@withContext null
        }
        val body = JsonObject().apply { addProperty("action", "status") }
        execute(body, token, userId).getOrNull()?.also { snap ->
            if (activeUserId == userId) {
                _snapshot.value = snap
                _lastError.value = null
            }
        }
    }

    suspend fun reserveRequest(
        requestId: String,
        modelId: String,
        source: String = "agents"
    ): UsageReservation = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext UsageReservation.Unavailable
        if (!SupabaseConfig.isConfigured && endpointOverride == null) return@withContext UsageReservation.Unavailable
        runCatching { AuthManager.init(ctx) }
        val userId = AuthManager.session.value?.userId
        syncActiveUser(userId)
        if (userId.isNullOrBlank()) return@withContext UsageReservation.Unavailable
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return@withContext UsageReservation.Unavailable
        }
        val dedupeKey = "$userId:$requestId"
        if (dedupeKey in recordedIds) {
            return@withContext UsageReservation.Allowed(_snapshot.value, duplicate = true)
        }
        val body = JsonObject().apply {
            addProperty("action", "reserve")
            addProperty("request_id", requestId)
            addProperty("source", source)
            addProperty("model_id", modelId.take(160))
        }
        val url = endpointOverride ?: "${SupabaseConfig.url}/functions/v1/opencode-usage"
        val req = Request.Builder()
            .url(url)
            .header("apikey", SupabaseConfig.publishableKey)
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val root = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
                val usageObj = root?.getAsJsonObject("usage")
                val snap = usageObj?.let { parseSnapshot(it, userId) }
                when {
                    resp.code in 200..299 -> {
                        rememberId(dedupeKey)
                        if (snap != null && activeUserId == userId) {
                            _snapshot.value = snap
                            _lastError.value = null
                        }
                        UsageReservation.Allowed(snap, duplicate = root?.get("duplicate")?.asBoolean == true)
                    }
                    resp.code == 429 && snap != null -> {
                        if (activeUserId == userId) _snapshot.value = snap
                        val reason = root?.get("reason")?.takeIf { it.isJsonPrimitive }?.asString
                            ?: "Usage limit reached for this account."
                        UsageReservation.LimitExceeded(reason, snap)
                    }
                    else -> {
                        _lastError.value = "Usage service unavailable (HTTP ${resp.code})"
                        UsageReservation.Unavailable
                    }
                }
            }
        }.getOrElse {
            UsageReservation.Unavailable
        }
    }

    /** Records tokens for an already-started request idempotently (never double-counts request_id). */
    suspend fun recordCompletion(
        requestId: String,
        modelId: String,
        tokensInput: Long,
        tokensOutput: Long,
        source: String = "agents"
    ): OpenCodeUsageSnapshot? = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext null
        if (!SupabaseConfig.isConfigured && endpointOverride == null) return@withContext null
        val userId = AuthManager.session.value?.userId
        syncActiveUser(userId)
        if (userId.isNullOrBlank()) return@withContext null
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return@withContext null
        }
        val body = JsonObject().apply {
            addProperty("action", "record")
            addProperty("request_id", requestId)
            addProperty("source", source)
            addProperty("model_id", modelId.take(160))
            addProperty("tokens_input", tokensInput.coerceAtLeast(0L))
            addProperty("tokens_output", tokensOutput.coerceAtLeast(0L))
        }
        execute(body, token, userId).getOrNull()?.also { snap ->
            rememberId("$userId:$requestId")
            if (activeUserId == userId) _snapshot.value = snap
        }
    }

    private fun rememberId(key: String) {
        synchronized(recordedIds) {
            recordedIds.add(key)
            while (recordedIds.size > 200) {
                val it = recordedIds.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                } else break
            }
        }
    }

    private fun execute(body: JsonObject, bearerToken: String, expectedUserId: String): Result<OpenCodeUsageSnapshot> =
        runCatching {
            val url = endpointOverride ?: "${SupabaseConfig.url}/functions/v1/opencode-usage"
            val req = Request.Builder()
                .url(url)
                .header("apikey", SupabaseConfig.publishableKey)
                .header("Authorization", "Bearer $bearerToken")
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val text = resp.body?.string().orEmpty()
                val root = JsonParser.parseString(text).asJsonObject
                val usageObj = root.getAsJsonObject("usage") ?: error("Missing usage payload")
                parseSnapshot(usageObj, expectedUserId)
            }
        }

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()

        internal fun parseSnapshot(o: JsonObject, fallbackUserId: String): OpenCodeUsageSnapshot {
            fun longVal(key: String): Long = o.get(key)?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
            fun strVal(key: String): String = o.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val userId = strVal("user_id").ifBlank { fallbackUserId }
            val dailyUsed = longVal("daily_requests_used").coerceAtLeast(0L)
            val monthlyUsed = longVal("requests_used").coerceAtLeast(0L)
            val dailyLimit = longVal("daily_limit").coerceAtLeast(0L)
            val monthlyLimit = longVal("monthly_limit").coerceAtLeast(0L)
            return OpenCodeUsageSnapshot(
                userId = userId,
                requestsUsed = monthlyUsed,
                dailyRequestsUsed = dailyUsed,
                dailyLimit = dailyLimit,
                monthlyLimit = monthlyLimit,
                remainingDaily = (dailyLimit - dailyUsed).coerceAtLeast(0L),
                remainingMonthly = (monthlyLimit - monthlyUsed).coerceAtLeast(0L),
                tokensInput = longVal("tokens_input").coerceAtLeast(0L),
                tokensOutput = longVal("tokens_output").coerceAtLeast(0L),
                dailyResetAt = strVal("daily_reset_at"),
                monthlyResetAt = strVal("monthly_reset_at"),
                enforcedByServer = true
            )
        }
    }
}
