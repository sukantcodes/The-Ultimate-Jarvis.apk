package com.jarvis.assistant.artifacts

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity
import java.io.File
import java.util.Locale

/**
 * Safely opens or previews any [ChatFileArtifact].
 *
 * Security & reliability design:
 * - Never triggers APK installation implicitly.
 * - Opens internal PDF/image/text/office artifacts in-app via [ChatAttachmentPreviewActivity] or
 *   shares via [JarvisFileProvider] `ACTION_VIEW` URI with `FLAG_GRANT_READ_URI_PERMISSION`.
 * - For `.html` / `.htm`, prefers external browser / viewer app with read-only URI permission
 *   (and never evaluates untrusted HTML JavaScript inside a privileged in-app WebView).
 */
object ArtifactOpener {

    sealed class OpenOutcome {
        object OpenedExternally : OpenOutcome()
        object OpenedInAppPreview : OpenOutcome()
        data class Failed(val reason: String) : OpenOutcome()
    }

    fun openArtifact(context: Context, artifact: ChatFileArtifact): OpenOutcome {
        val internal = File(artifact.internalPath)
        val hasInternal = internal.isFile && internal.canRead()
        val ext = artifact.extensionLower()
        val mime = ChatFileArtifact.guessMimeType(artifact.fileName, artifact.mimeType)

        // Never invoke package installer silently from a chat card click; let external handler or Downloads show info safely.
        if (ext == "apk") {
            if (!artifact.downloadedUri.isNullOrBlank()) {
                return launchViewUri(context, Uri.parse(artifact.downloadedUri), mime)
            }
            if (hasInternal) {
                val uri = runCatching { JarvisFileProvider.uriForFile(context, internal) }.getOrNull()
                    ?: return OpenOutcome.Failed("Tap Download to save the APK to Downloads/Jarvis first.")
                return launchViewUri(context, uri, mime)
            }
            return OpenOutcome.Failed("APK file is unavailable.")
        }

        // Prefer downloaded MediaStore URI if already saved, or JarvisFileProvider URI for external viewer when available
        if (ext == "pdf" && hasInternal) {
            val providerUri = runCatching { JarvisFileProvider.uriForFile(context, internal) }.getOrNull()
            if (providerUri != null && canResolveViewIntent(context, providerUri, "application/pdf")) {
                val external = launchViewUri(context, providerUri, "application/pdf")
                if (external is OpenOutcome.OpenedExternally) return external
            }
            return launchInAppPreview(context, internal, artifact.fileName, mime)
        }

        if (ext == "html" || ext == "htm") {
            val uri = when {
                !artifact.downloadedUri.isNullOrBlank() -> Uri.parse(artifact.downloadedUri)
                hasInternal -> runCatching { JarvisFileProvider.uriForFile(context, internal) }.getOrNull()
                else -> null
            }
            if (uri != null && canResolveViewIntent(context, uri, "text/html")) {
                val external = launchViewUri(context, uri, "text/html")
                if (external is OpenOutcome.OpenedExternally) return external
            }
            // Safe fallback: preview source cleanly as text without privileged WebView JS execution
            if (hasInternal) {
                return launchInAppPreview(context, internal, artifact.fileName, "text/plain")
            }
            return OpenOutcome.Failed("No viewer available for HTML file.")
        }

        if (hasInternal) {
            if (isInAppPreviewSupported(ext, mime)) {
                return launchInAppPreview(context, internal, artifact.fileName, mime)
            }
            val uri = runCatching { JarvisFileProvider.uriForFile(context, internal) }.getOrNull()
            if (uri != null) {
                val external = launchViewUri(context, uri, mime)
                if (external is OpenOutcome.OpenedExternally) return external
            }
            return launchInAppPreview(context, internal, artifact.fileName, mime)
        }

        val dlUri = artifact.downloadedUri?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
            ?: return OpenOutcome.Failed("This file no longer exists on device.")
        return launchViewUri(context, dlUri, mime)
    }

    private fun isInAppPreviewSupported(ext: String, mime: String): Boolean {
        if (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("text/")) return true
        return ext in setOf(
            "pdf", "txt", "md", "json", "csv", "log", "xml", "yaml", "yml",
            "docx", "pptx", "xlsx", "odt", "odp", "ods",
            "png", "jpg", "jpeg", "webp", "gif", "mp4", "webm"
        )
    }

    private fun launchInAppPreview(context: Context, file: File, name: String, mime: String): OpenOutcome {
        return try {
            val intent = Intent(context, ChatAttachmentPreviewActivity::class.java).apply {
                putExtra(ChatAttachmentPreviewActivity.EXTRA_PATH, file.absolutePath)
                putExtra(ChatAttachmentPreviewActivity.EXTRA_NAME, name)
                putExtra(ChatAttachmentPreviewActivity.EXTRA_MIME, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            OpenOutcome.OpenedInAppPreview
        } catch (t: Throwable) {
            OpenOutcome.Failed("Unable to preview file: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun launchViewUri(context: Context, uri: Uri, mime: String): OpenOutcome {
        val resolvedMime = mime.takeIf { it.isNotBlank() }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                uri.toString().substringAfterLast('.', "").lowercase(Locale.ROOT)
            )
            ?: "*/*"
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, resolvedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(viewIntent)
            OpenOutcome.OpenedExternally
        } catch (_: Throwable) {
            OpenOutcome.Failed("No app installed on this phone can open $resolvedMime files.")
        }
    }

    private fun canResolveViewIntent(context: Context, uri: Uri, mime: String): Boolean {
        val probe = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return probe.resolveActivity(context.packageManager) != null
    }
}
