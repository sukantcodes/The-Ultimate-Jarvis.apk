package com.jarvis.assistant.gmail

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Low-level HTTP transport client for Gmail API v1 endpoints.
 * Reuses Jarvis's shared [HttpTransport] (OkHttp) and injects Authorization headers safely.
 */
class GmailApiService(
    private val transport: HttpTransport,
    private val baseUrl: String = DEFAULT_BASE_URL
) {
    private val rootUrl = baseUrl.trimEnd('/')

    suspend fun getProfile(accessToken: String): Result<GmailProfile> = executeJson(
        method = "GET",
        url = "$rootUrl/users/me/profile",
        accessToken = accessToken
    ).map { json ->
        GmailProfile(
            emailAddress = json.str("emailAddress").orEmpty(),
            messagesTotal = json.intVal("messagesTotal"),
            threadsTotal = json.intVal("threadsTotal"),
            historyId = json.str("historyId")
        )
    }

    suspend fun searchThreads(
        accessToken: String,
        query: String,
        maxResults: Int = 50,
        pageToken: String? = null
    ): Result<GmailSearchResult> {
        val clamped = maxResults.coerceIn(1, 500)
        val params = ArrayList<String>(4)
        params.add("maxResults=$clamped")
        if (query.isNotBlank()) {
            params.add("q=${urlEncode(query.trim())}")
        }
        if (!pageToken.isNullOrBlank()) {
            params.add("pageToken=${urlEncode(pageToken.trim())}")
        }
        val url = "$rootUrl/users/me/threads?${params.joinToString("&")}"
        return executeRaw(method = "GET", url = url, accessToken = accessToken)
            .map { body -> GmailThreadParser.parseSearchResponse(body) }
    }

    suspend fun getThread(
        accessToken: String,
        threadId: String,
        userEmail: String? = null
    ): Result<GmailThread> {
        val cleanId = threadId.trim()
        if (cleanId.isEmpty()) {
            return Result.failure(GmailOperationException(GmailError.BadRequest("threadId is required.")))
        }
        val url = "$rootUrl/users/me/threads/${urlEncode(cleanId)}?format=full"
        return executeRaw(method = "GET", url = url, accessToken = accessToken)
            .map { body -> GmailThreadParser.parseThreadResponse(body, userEmail) }
    }

    suspend fun sendMessage(
        accessToken: String,
        rawRfc2822Base64Url: String,
        threadId: String? = null
    ): Result<GmailSendResult> {
        val payload = JsonObject().apply {
            addProperty("raw", rawRfc2822Base64Url)
            if (!threadId.isNullOrBlank()) {
                addProperty("threadId", threadId.trim())
            }
        }
        return executeJson(
            method = "POST",
            url = "$rootUrl/users/me/messages/send",
            accessToken = accessToken,
            bodyJson = payload.toString()
        ).map { json ->
            val resolvedThreadId = json.str("threadId") ?: threadId.orEmpty()
            val messageId = json.str("id").orEmpty()
            val labels = json.stringList("labelIds")
            GmailSendResult(
                messageId = messageId,
                threadId = resolvedThreadId,
                labelIds = labels,
                gmailUrl = if (resolvedThreadId.isNotBlank()) GmailThreadParser.threadUrl(resolvedThreadId) else "",
                deduplicated = false
            )
        }
    }

    suspend fun createDraft(
        accessToken: String,
        rawRfc2822Base64Url: String,
        threadId: String? = null
    ): Result<GmailDraftResult> {
        val messageObj = JsonObject().apply {
            addProperty("raw", rawRfc2822Base64Url)
            if (!threadId.isNullOrBlank()) {
                addProperty("threadId", threadId.trim())
            }
        }
        val payload = JsonObject().apply {
            add("message", messageObj)
        }
        return executeJson(
            method = "POST",
            url = "$rootUrl/users/me/drafts",
            accessToken = accessToken,
            bodyJson = payload.toString()
        ).map { json ->
            val msg = json.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
            val resolvedThreadId = msg?.str("threadId") ?: threadId
            GmailDraftResult(
                draftId = json.str("id").orEmpty(),
                messageId = msg?.str("id"),
                threadId = resolvedThreadId,
                gmailUrl = resolvedThreadId?.takeIf { it.isNotBlank() }?.let { GmailThreadParser.threadUrl(it) }
            )
        }
    }

    suspend fun modifyThreadLabels(
        accessToken: String,
        threadId: String,
        addLabels: List<String>,
        removeLabels: List<String>
    ): Result<GmailLabelModifyResult> {
        val cleanId = threadId.trim()
        if (cleanId.isEmpty()) {
            return Result.failure(GmailOperationException(GmailError.BadRequest("threadId is required.")))
        }
        val payload = JsonObject().apply {
            add("addLabelIds", JsonArray().apply { addLabels.forEach { add(it) } })
            add("removeLabelIds", JsonArray().apply { removeLabels.forEach { add(it) } })
        }
        return executeJson(
            method = "POST",
            url = "$rootUrl/users/me/threads/${urlEncode(cleanId)}/modify",
            accessToken = accessToken,
            bodyJson = payload.toString()
        ).map { json ->
            val msgs = json.get("messages")?.takeIf { it.isJsonArray }?.asJsonArray
            val combinedLabels = LinkedHashSet<String>()
            msgs?.forEach { mEl ->
                val obj = mEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                combinedLabels.addAll(obj.stringList("labelIds"))
            }
            GmailLabelModifyResult(
                threadId = json.str("id") ?: cleanId,
                labelIds = combinedLabels.toList(),
                addedLabels = addLabels,
                removedLabels = removeLabels,
                gmailUrl = GmailThreadParser.threadUrl(cleanId)
            )
        }
    }

    private suspend fun executeJson(
        method: String,
        url: String,
        accessToken: String,
        bodyJson: String? = null
    ): Result<JsonObject> = executeRaw(method, url, accessToken, bodyJson).mapCatching { raw ->
        JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
            ?: throw GmailOperationException(GmailError.ServerError(502, "Unexpected non-JSON response from Gmail."))
    }

    private suspend fun executeRaw(
        method: String,
        url: String,
        accessToken: String,
        bodyJson: String? = null
    ): Result<String> {
        val token = accessToken.trim()
        if (token.isEmpty()) {
            return Result.failure(GmailOperationException(GmailError.NotConnected()))
        }
        val headers = LinkedHashMap<String, String>(3)
        headers["Authorization"] = "Bearer $token"
        headers["Accept"] = "application/json"
        if (bodyJson != null) {
            headers["Content-Type"] = "application/json; charset=UTF-8"
        }
        return try {
            val response = transport.execute(
                HttpRequestSpec(
                    method = method,
                    url = url,
                    headers = headers,
                    body = bodyJson?.let { HttpBody.Text("application/json; charset=UTF-8", it) },
                    timeoutMs = 25_000L
                )
            )
            if (response.isSuccessful) {
                Result.success(response.body)
            } else {
                Result.failure(GmailOperationException(GmailErrorHandler.fromHttpResponse(response)))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Stop/timeout must actually stop: never turn cancellation into a normal failure result that
            // callers (or retries) can mistake for "not sent" and replay.
            throw e
        } catch (t: Throwable) {
            Result.failure(GmailOperationException(GmailErrorHandler.fromThrowable(t), t))
        }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun JsonObject.str(member: String): String? =
        get(member)?.takeIf { it.isJsonPrimitive }?.asString?.trim()

    private fun JsonObject.intVal(member: String): Int =
        get(member)?.takeIf { it.isJsonPrimitive }?.asInt ?: 0

    private fun JsonObject.stringList(member: String): List<String> =
        get(member)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { it.takeIf { p -> p.isJsonPrimitive }?.asString } ?: emptyList()

    companion object {
        const val DEFAULT_BASE_URL = "https://gmail.googleapis.com/gmail/v1"
    }
}
