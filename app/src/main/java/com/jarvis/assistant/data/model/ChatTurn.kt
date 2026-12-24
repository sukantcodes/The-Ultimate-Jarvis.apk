package com.jarvis.assistant.data.model

import com.jarvis.assistant.artifacts.ChatFileArtifact
import com.jarvis.assistant.artifacts.EmailReplyAction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ChatTurn(
    val id: String = UUID.randomUUID().toString(),
    val userTranscript: String,
    val jarvisResponse: String,
    val timestamp: Long = System.currentTimeMillis(),
    /** Absolute app-private path for a chat attachment, if this turn contains one. */
    val attachmentPath: String? = null,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    /** Universal downloadable/openable files generated or detected during this turn (nullable for Gson legacy compatibility). */
    val fileArtifacts: List<ChatFileArtifact>? = null,
    /** Interactive Gmail Reply Preview Cards associated with this turn (nullable for Gson legacy compatibility). */
    val emailActions: List<EmailReplyAction>? = null,
    /** Canonical AIIdentityId key for the identity that generated this reply (nullable for legacy history compatibility). */
    val identityId: String? = null,
    /** Persisted Jarvis emoji reaction for this user message so reactions never drift after 240+ turns (#64). */
    val reactionEmoji: String? = null
) {
    val resolvedFileArtifacts: List<ChatFileArtifact> get() = fileArtifacts.orEmpty()
    val resolvedEmailActions: List<EmailReplyAction> get() = emailActions.orEmpty()
    val formattedTime: String
        get() {
            val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            return sdf.format(Date(timestamp))
        }
}
