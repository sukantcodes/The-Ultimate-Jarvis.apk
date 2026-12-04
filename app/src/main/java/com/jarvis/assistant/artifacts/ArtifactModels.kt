package com.jarvis.assistant.artifacts

import java.util.Locale
import java.util.UUID

/**
 * Persistent metadata for a downloadable/openable file attached to a Jarvis chat message
 * (PDF reports, ZIP archives, HTML bundles, PPTX/DOCX/XLSX, CSV/JSON/TXT, scripts, APKs).
 */
data class ChatFileArtifact(
    val id: String = UUID.randomUUID().toString(),
    val turnId: String = "",
    val fileName: String,
    val internalPath: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val sourceTag: String = "jarvis",
    val savedToDownloads: Boolean = false,
    val downloadedUri: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val fileMissing: Boolean = false
) {
    fun extensionLower(): String =
        fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun displayTypeBadge(): String {
        val ext = extensionLower()
        return if (ext.isNotEmpty()) ext.uppercase(Locale.ROOT) else when {
            mimeType.contains("pdf", true) -> "PDF"
            mimeType.contains("zip", true) -> "ZIP"
            mimeType.contains("html", true) -> "HTML"
            mimeType.contains("json", true) -> "JSON"
            mimeType.contains("csv", true) -> "CSV"
            else -> "FILE"
        }
    }

    fun formattedSize(): String = formatByteCount(fileSizeBytes)

    companion object {
        fun formatByteCount(bytes: Long): String {
            if (bytes < 0L) return "0 B"
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            return String.format(Locale.US, "%.2f MB", mb)
        }

        fun guessMimeType(fileName: String, fallback: String? = null): String {
            val cleanFallback = fallback?.trim()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return when (ext) {
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                "html", "htm" -> "text/html"
                "txt", "log" -> "text/plain"
                "md" -> "text/markdown"
                "json" -> "application/json"
                "csv" -> "text/csv"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                "odt" -> "application/vnd.oasis.opendocument.text"
                "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
                "odp" -> "application/vnd.oasis.opendocument.presentation"
                "odg" -> "application/vnd.oasis.opendocument.graphics"
                "apk" -> "application/vnd.android.package-archive"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "svg" -> "image/svg+xml"
                "glb" -> "model/gltf-binary"
                "gltf" -> "model/gltf+json"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                "ogg" -> "audio/ogg"
                "mp4" -> "video/mp4"
                "py", "kt", "java", "js", "mjs", "ts", "tsx", "jsx", "css", "xml", "yaml", "yml", "sh" -> "text/plain"
                else -> cleanFallback ?: "application/octet-stream"
            }
        }
    }
}

enum class EmailActionStatus {
    PENDING_APPROVAL,
    SENDING,
    SENT,
    SAVING_DRAFT,
    DRAFT_SAVED,
    CANCELLED,
    FAILED
}

/**
 * Interactive Gmail Reply Preview Card attached to a Jarvis chat message.
 * Persisted in both ChatTurn JSON history and Room database so approval state survives restarts.
 */
data class EmailReplyAction(
    val actionId: String = UUID.randomUUID().toString(),
    val turnId: String = "",
    val threadId: String,
    val to: String,
    val subject: String,
    val body: String,
    val inReplyToMessageId: String? = null,
    val references: String? = null,
    val status: EmailActionStatus = EmailActionStatus.PENDING_APPROVAL,
    val draftId: String? = null,
    val sentMessageId: String? = null,
    val threadUrl: String = "https://mail.google.com/mail/u/0/#all/${threadId.trim()}",
    val statusMessage: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)
