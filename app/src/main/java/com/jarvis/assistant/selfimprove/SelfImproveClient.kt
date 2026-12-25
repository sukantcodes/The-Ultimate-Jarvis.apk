package com.jarvis.assistant.selfimprove

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import com.jarvis.assistant.owner.OwnerSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Outcome of a call to the `self-improve` backend, in terms the screens and tools can explain to the owner. */
sealed class SelfImproveResult<out T> {
    data class Ok<T>(val value: T) : SelfImproveResult<T>()
    /** The owner area is locked: the password session is missing or has expired. */
    object NeedsUnlock : SelfImproveResult<Nothing>()
    /** Not the owner, not signed in, or the feature is not available. Deliberately not explained any further. */
    object Unavailable : SelfImproveResult<Nothing>()
    object Network : SelfImproveResult<Nothing>()
    /** The server refused with a reason the owner can act on (limit reached, paused, busy, not set up). */
    data class Refused(val code: String, val message: String) : SelfImproveResult<Nothing>()
    object Error : SelfImproveResult<Nothing>()
}

/** What the tools and the screen need from the backend. An interface so tests can use a fake. */
interface SelfImproveApi {
    suspend fun propose(title: String, problem: String, plan: String, risk: String, filesHint: List<String>): SelfImproveResult<Proposal>
    suspend fun list(): SelfImproveResult<List<Proposal>>
    suspend fun status(): SelfImproveResult<PipelineStatus>
    suspend fun approve(id: String): SelfImproveResult<Proposal>
    suspend fun reject(id: String): SelfImproveResult<Proposal>
    suspend fun resume(): SelfImproveResult<Unit>
}

/**
 * Talks to the `self-improve` Edge Function. Approving and resuming additionally send the owner-password session, which
 * only exists in memory after the owner typed the password. Bodies are never logged.
 */
object SelfImproveClient : SelfImproveApi {
    private val http = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private class Raw(val code: Int, val body: JsonObject?)

    override suspend fun propose(title: String, problem: String, plan: String, risk: String, filesHint: List<String>): SelfImproveResult<Proposal> =
        call(JsonObject().apply {
            addProperty("action", "propose")
            addProperty("title", title)
            addProperty("problem", problem)
            addProperty("plan", plan)
            addProperty("risk", risk)
            if (filesHint.isNotEmpty()) add("files_hint", JsonArray().also { a -> filesHint.forEach { a.add(it) } })
        }, needsSession = false, successCodes = setOf(200, 201)) { b -> b.obj("proposal")?.let(SelfImproveParsing::proposal) }

    override suspend fun list(): SelfImproveResult<List<Proposal>> =
        call(JsonObject().apply { addProperty("action", "list") }, needsSession = false) { SelfImproveParsing.proposals(it) }

    override suspend fun status(): SelfImproveResult<PipelineStatus> =
        call(JsonObject().apply { addProperty("action", "status") }, needsSession = false) { SelfImproveParsing.status(it) }

    override suspend fun approve(id: String): SelfImproveResult<Proposal> =
        call(JsonObject().apply { addProperty("action", "approve"); addProperty("id", id) }, needsSession = true) {
            it.obj("proposal")?.let(SelfImproveParsing::proposal)
        }

    override suspend fun reject(id: String): SelfImproveResult<Proposal> =
        call(JsonObject().apply { addProperty("action", "reject"); addProperty("id", id) }, needsSession = false) {
            it.obj("proposal")?.let(SelfImproveParsing::proposal)
        }

    override suspend fun resume(): SelfImproveResult<Unit> =
        call(JsonObject().apply { addProperty("action", "resume") }, needsSession = true) { Unit }

    private suspend fun <T : Any> call(
        payload: JsonObject,
        needsSession: Boolean,
        successCodes: Set<Int> = setOf(200),
        parse: (JsonObject) -> T?
    ): SelfImproveResult<T> {
        if (!SelfImproveAccess.isOwner() || !SupabaseConfig.isConfigured) return SelfImproveResult.Unavailable
        val session = if (needsSession) (OwnerSession.token() ?: return SelfImproveResult.NeedsUnlock) else null
        val access = when (val t = AuthManager.validAccessToken()) {
            is AuthResult.Success -> t.value
            is AuthResult.Failure -> return SelfImproveResult.Unavailable
        }
        val raw = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(SupabaseConfig.url + "/functions/v1/self-improve")
                    .header("apikey", SupabaseConfig.publishableKey)
                    .header("Authorization", "Bearer $access")
                    .apply { if (session != null) header("x-dashboard-session", session) }
                    .post(payload.toString().toRequestBody(jsonType))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    Raw(resp.code, runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull())
                }
            } catch (_: IOException) {
                return@withContext null
            } catch (_: Exception) {
                return@withContext Raw(-1, null)
            }
        } ?: return SelfImproveResult.Network
        return interpret(raw.code, raw.body, successCodes, parse)
    }

    private fun <T : Any> interpret(code: Int, body: JsonObject?, successCodes: Set<Int>, parse: (JsonObject) -> T?): SelfImproveResult<T> {
        if (code in successCodes && body != null) {
            return try {
                parse(body)?.let { SelfImproveResult.Ok(it) } ?: SelfImproveResult.Error
            } catch (_: Exception) {
                SelfImproveResult.Error
            }
        }
        return when (code) {
            401 -> if (body?.get("error")?.asStringOrNull() == "session_invalid") {
                OwnerSession.clear()
                SelfImproveResult.NeedsUnlock
            } else SelfImproveResult.Unavailable
            404 -> SelfImproveResult.Unavailable
            409, 423, 429, 502, 503 -> SelfImproveResult.Refused(
                body?.get("error")?.asStringOrNull().orEmpty(),
                body?.get("message")?.asStringOrNull() ?: "The request was not accepted."
            )
            else -> SelfImproveResult.Error
        }
    }

    private fun com.google.gson.JsonElement.asStringOrNull(): String? =
        takeIf { it.isJsonPrimitive }?.let { runCatching { it.asString }.getOrNull() }

    private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
}
