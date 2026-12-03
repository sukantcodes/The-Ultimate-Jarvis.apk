package com.jarvis.assistant.gmail

import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpResponse
import com.jarvis.assistant.provider.TransportException
import com.jarvis.assistant.provider.TransportFailure
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Translates Gmail HTTP error payloads and network exceptions into structured, non-secret [GmailError]s.
 */
object GmailErrorHandler {

    fun fromHttpResponse(response: HttpResponse): GmailError {
        val code = response.code
        val extracted = extractGoogleErrorMessage(response.body)
        return when (code) {
            401 -> GmailError.Unauthorized(
                extracted?.takeIf { it.isNotBlank() }
                    ?: "Gmail access token expired or was revoked (HTTP 401). Please re-authorize Gmail."
            )
            403 -> {
                val lower = extracted.orEmpty().lowercase()
                val msg = when {
                    "insufficientscopes" in lower || "insufficient permission" in lower ->
                        "Gmail permission scope is incomplete. Disconnect and re-authorize Gmail in API & Email Skill Hub."
                    "accessnotconfigured" in lower || "has not been used" in lower ->
                        "Gmail API is not enabled in the linked Google Cloud project."
                    "ratelimit" in lower || "userratelimitexceeded" in lower || "quota" in lower ->
                        "Gmail API quota limit reached temporarily. Please wait a minute and retry."
                    else -> extracted?.takeIf { it.isNotBlank() } ?: "Access denied by Gmail API (HTTP 403)."
                }
                GmailError.Forbidden(msg, code)
            }
            404 -> GmailError.NotFound(
                extracted?.takeIf { it.isNotBlank() } ?: "Requested Gmail thread or message was not found (HTTP 404).",
                code
            )
            429 -> {
                val retrySec = response.headers.entries
                    .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
                    ?.value?.trim()?.toLongOrNull()?.coerceIn(1L, 30L) ?: 2L
                GmailError.RateLimited(
                    retrySec,
                    extracted?.takeIf { it.isNotBlank() }
                        ?: "Gmail rate limit reached (HTTP 429). Retry after ${retrySec}s."
                )
            }
            in 400..499 -> GmailError.BadRequest(
                extracted?.takeIf { it.isNotBlank() } ?: "Invalid Gmail request (HTTP $code).",
                code
            )
            in 500..599 -> GmailError.ServerError(
                code,
                extracted?.takeIf { it.isNotBlank() } ?: "Temporary Gmail service issue (HTTP $code)."
            )
            else -> GmailError.Network("Unexpected Gmail HTTP status $code${extracted?.let { ": $it" } ?: ""}")
        }
    }

    fun fromThrowable(t: Throwable): GmailError = when (t) {
        is CancellationException -> throw t
        is GmailOperationException -> t.error
        is TransportException -> when (t.kind) {
            TransportFailure.TIMEOUT -> GmailError.Network("Gmail request timed out. Check your internet connection.")
            TransportFailure.TLS -> GmailError.Network("Secure TLS connection to Gmail failed.")
            TransportFailure.INVALID_URL -> GmailError.BadRequest("Invalid Gmail request endpoint.")
            TransportFailure.UNREACHABLE -> GmailError.Network("Could not reach Gmail servers. Check your internet connection.")
        }
        is SocketTimeoutException -> GmailError.Network("Gmail request timed out. Check your internet connection.")
        is IOException -> GmailError.Network("Network error contacting Gmail: ${t.message ?: "connection interrupted"}")
        else -> GmailError.Network(t.message?.take(200) ?: "Unexpected Gmail failure (${t.javaClass.simpleName}).")
    }

    internal fun extractGoogleErrorMessage(body: String): String? {
        if (body.isBlank()) return null
        return try {
            val root = JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val errObj = root.get("error")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val message = errObj.get("message")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            val reasons = errObj.get("errors")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { el ->
                    el.takeIf { it.isJsonObject }?.asJsonObject?.get("reason")
                        ?.takeIf { it.isJsonPrimitive }?.asString
                }
                ?.joinToString(", ")
                ?.takeIf { it.isNotBlank() }
            when {
                !message.isNullOrBlank() && !reasons.isNullOrBlank() -> "$message [$reasons]"
                !message.isNullOrBlank() -> message
                else -> reasons
            }
        } catch (_: Exception) {
            null
        }
    }
}
