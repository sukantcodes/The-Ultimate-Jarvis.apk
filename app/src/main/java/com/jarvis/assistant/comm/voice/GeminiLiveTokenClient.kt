package com.jarvis.assistant.comm.voice

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.network.NetworkGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Fetches short-lived Gemini Live ephemeral auth tokens from the `gemini-live-token`
 * Supabase Edge Function. Follows Google AI Studio Live API docs:
 * `BidiGenerateContentConstrained` with `Authorization: Token <token>` (or `?access_token=`).
 */
object GeminiLiveTokenClient {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .addInterceptor(NetworkGuard.shared)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    data class EphemeralSession(
        val token: String,
        val model: String,
        val wsUrl: String,
        val authHeader: String,
        val authScheme: String,
        val expiresAtIso: String,
        val newSessionExpiresAtIso: String
    )

    sealed class Outcome {
        data class Issued(val session: EphemeralSession) : Outcome()
        data class Unavailable(val reason: String) : Outcome()
        data class Failed(val reason: String) : Outcome()
    }

    suspend fun requestEphemeralToken(model: String = GeminiConstants.DEFAULT_MODEL): Outcome {
        if (!SupabaseConfig.isConfigured) {
            return Outcome.Unavailable("Supabase backend not configured.")
        }
        val access = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return Outcome.Unavailable("Sign in required for ephemeral Live tokens.")
        }
        val body = JsonObject().apply { addProperty("model", model) }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url("${SupabaseConfig.url}/functions/v1/gemini-live-token")
                    .header("apikey", SupabaseConfig.publishableKey)
                    .header("Authorization", "Bearer $access")
                    .post(body.toString().toRequestBody(jsonType))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                    if (resp.code == 503) {
                        return@withContext Outcome.Unavailable(
                            obj?.safeStr("message") ?: "Server-side Gemini Live key is not configured."
                        )
                    }
                    if (!resp.isSuccessful || obj == null || obj.safeBool("ok") == false) {
                        return@withContext Outcome.Failed(
                            obj?.safeStr("message") ?: "Token request failed (HTTP ${resp.code})."
                        )
                    }
                    val token = obj.safeStr("token").orEmpty()
                    if (token.isBlank()) {
                        return@withContext Outcome.Failed("Backend returned an empty ephemeral token.")
                    }
                    Outcome.Issued(
                        EphemeralSession(
                            token = token,
                            model = obj.safeStr("model") ?: model,
                            wsUrl = obj.safeStr("ws_url") ?: GeminiConstants.WS_BASE_URL,
                            authHeader = obj.safeStr("auth_header") ?: "Authorization",
                            authScheme = obj.safeStr("auth_scheme") ?: "Token",
                            expiresAtIso = obj.safeStr("expires_at").orEmpty(),
                            newSessionExpiresAtIso = obj.safeStr("new_session_expires_at").orEmpty()
                        )
                    )
                }
            } catch (_: IOException) {
                Outcome.Failed("Network error while requesting Gemini Live token.")
            } catch (_: Exception) {
                Outcome.Failed("Unexpected error while requesting Gemini Live token.")
            }
        }
    }

    private fun JsonObject.safeStr(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun JsonObject.safeBool(key: String): Boolean? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() }
}
