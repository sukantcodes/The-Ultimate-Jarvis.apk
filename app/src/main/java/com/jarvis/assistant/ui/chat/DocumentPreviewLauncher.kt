package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.Intent
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.util.ActivityLauncherHelper
import java.io.File
import java.util.Locale

/** Opens the preview of a document the moment it is finished, from anywhere, even while the phone is asleep. */
object DocumentPreviewLauncher {
    private val previewable = setOf("pdf", "docx", "xlsx", "pptx", "odt", "ods", "odp", "csv")

    /** The document to show for a finished turn: the newest previewable file it produced, or null. */
    fun pick(artifacts: List<ToolArtifact>): ToolArtifact? =
        artifacts.lastOrNull { it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in previewable && File(it.path).isFile }

    fun open(context: Context, artifact: ToolArtifact): Boolean {
        val intent = Intent(context.applicationContext, ChatAttachmentPreviewActivity::class.java)
            .putExtra(ChatAttachmentPreviewActivity.EXTRA_PATH, artifact.path)
            .putExtra(ChatAttachmentPreviewActivity.EXTRA_NAME, artifact.name)
            .putExtra(ChatAttachmentPreviewActivity.EXTRA_MIME, artifact.mime)
            .putExtra(ChatAttachmentPreviewActivity.EXTRA_WAKE, true)
        return ActivityLauncherHelper.startActivitySafely(context.applicationContext, intent)
    }
}
