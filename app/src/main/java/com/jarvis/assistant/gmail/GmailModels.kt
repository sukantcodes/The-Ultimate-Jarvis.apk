package com.jarvis.assistant.gmail

/** Errors surfaced cleanly from Gmail OAuth or REST calls (never contains secrets/tokens). */
sealed class GmailError(val userMessage: String, val httpCode: Int? = null, val retryable: Boolean = false) {
    class NotConnected(message: String = "Gmail is not connected. Open Settings > API & Email Skill Hub to connect your Gmail account.") :
        GmailError(message)

    class Unauthorized(message: String = "Gmail authorization expired or was revoked. Please re-authorize Gmail in API & Email Skill Hub.", httpCode: Int = 401) :
        GmailError(message, httpCode = httpCode, retryable = true)

    class Forbidden(message: String, httpCode: Int = 403) :
        GmailError(message, httpCode = httpCode, retryable = false)

    class NotFound(message: String, httpCode: Int = 404) :
        GmailError(message, httpCode = httpCode, retryable = false)

    class RateLimited(val retryAfterSeconds: Long, message: String = "Gmail API rate limit reached. Retrying shortly.") :
        GmailError(message, httpCode = 429, retryable = true)

    class BadRequest(message: String, httpCode: Int = 400) :
        GmailError(message, httpCode = httpCode, retryable = false)

    class ServerError(httpCode: Int, message: String = "Gmail returned a temporary server error (HTTP $httpCode).") :
        GmailError(message, httpCode = httpCode, retryable = true)

    class Network(message: String = "Network error while contacting Gmail. Check your internet connection.") :
        GmailError(message, retryable = true)

    object Cancelled :
        GmailError("Gmail request was cancelled.")
}

class GmailOperationException(val error: GmailError, cause: Throwable? = null) :
    RuntimeException(error.userMessage, cause)

data class GmailProfile(
    val emailAddress: String,
    val messagesTotal: Int = 0,
    val threadsTotal: Int = 0,
    val historyId: String? = null
)

data class GmailThreadSummary(
    val threadId: String,
    val snippet: String,
    val historyId: String?,
    val gmailUrl: String
)

data class GmailSearchResult(
    val threads: List<GmailThreadSummary>,
    val nextPageToken: String?,
    val resultSizeEstimate: Int
)

data class GmailAttachmentMeta(
    val attachmentId: String?,
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val contentId: String? = null
)

data class GmailMessage(
    val messageId: String,
    val threadId: String,
    val subject: String,
    val from: String,
    val to: String,
    val cc: String,
    val dateHeader: String,
    val rfcMessageId: String?,
    val inReplyTo: String?,
    val references: String?,
    val labels: List<String>,
    val internalDateMs: Long,
    val snippet: String,
    val plainBody: String,
    val htmlBody: String,
    val readableBody: String,
    val attachments: List<GmailAttachmentMeta>,
    val isUnread: Boolean,
    val isFromUser: Boolean
)

data class GmailThread(
    val threadId: String,
    val subject: String,
    val messages: List<GmailMessage>,
    val labels: Set<String>,
    val participants: List<String>,
    val latestDateMs: Long,
    val snippet: String,
    val gmailUrl: String,
    val hasUnread: Boolean,
    val latestIncomingMessage: GmailMessage?
)

data class GmailSendResult(
    val messageId: String,
    val threadId: String,
    val labelIds: List<String>,
    val gmailUrl: String,
    val deduplicated: Boolean = false
)

data class GmailDraftResult(
    val draftId: String,
    val messageId: String?,
    val threadId: String?,
    val gmailUrl: String?
)

data class GmailLabelModifyResult(
    val threadId: String,
    val labelIds: List<String>,
    val addedLabels: List<String>,
    val removedLabels: List<String>,
    val gmailUrl: String
)
