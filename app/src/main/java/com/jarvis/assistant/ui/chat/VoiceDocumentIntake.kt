package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.jarvis.assistant.provider.AttachmentRef
import com.jarvis.assistant.provider.ChatAttachment
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.SendOutcome
import com.jarvis.assistant.util.ActivityLauncherHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The data a spoken document request is built from: Jarvis opens the gallery, camera or file picker, waits for the
 * choice, and sends it to the ChatBox together with the request, so the document is made from the user's own data.
 */
object VoiceDocumentIntake {
    enum class Source { GALLERY, CAMERA, FILES;
        companion object { fun of(word: String): Source? = when (word.trim().lowercase()) {
            "gallery", "photo", "photos", "picture", "image", "images" -> GALLERY
            "camera", "capture", "click", "scan" -> CAMERA
            "files", "file", "pdf", "document", "documents", "storage" -> FILES
            else -> null
        } }
    }

    private const val WAIT_MS = 5 * 60_000L

    @Volatile private var pending: CompletableDeferred<Uri?>? = null

    /** Called by the picker screen with the chosen item, or null when the user backed out. */
    fun complete(uri: Uri?) {
        pending?.complete(uri)
        pending = null
    }

    /** Opens the picker and waits. Returns null when it could not be opened, was cancelled, or timed out. */
    suspend fun pick(context: Context, source: Source): Uri? {
        pending?.cancel()
        val wait = CompletableDeferred<Uri?>()
        pending = wait
        val intent = Intent(context, DocumentSourcePickerActivity::class.java)
            .putExtra(DocumentSourcePickerActivity.EXTRA_SOURCE, source.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (!ActivityLauncherHelper.startActivitySafely(context, intent)) {
            pending = null
            return null
        }
        return withTimeoutOrNull(WAIT_MS) { wait.await() }.also { if (pending === wait) pending = null }
    }

    class Sent(val outcome: SendOutcome?, val askedTime: Boolean, val name: String, val recommendedMinutes: Int = 10)

    /** Sends [task] together with the chosen item to the ChatBox, the same way an attachment typed into the chat is sent. */
    suspend fun send(context: Context, uri: Uri, task: String): Sent {
        val app = context.applicationContext
        val engine = ProviderRuntime.chatEngine(app)
        val document = DocumentAnalysisClient.persistForChat(app, DocumentAnalysisClient.describe(app, uri))
        val payload = DocumentAnalysisClient.prepareForProvider(app, document)
        if (payload.unsupportedReason != null) throw IllegalStateException(payload.unsupportedReason)
        var pdfText: String? = null
        if (payload.attachments.any { it is ChatAttachment.Pdf } && !engine.activeModelSupportsPdf()) {
            val key = com.jarvis.assistant.JarvisApp.instance.preferences.apiKey.trim()
            if (key.isNotEmpty()) {
                pdfText = runCatching {
                    DocumentAnalysisClient.analyze(app, document, "Read this PDF completely. Return all of its text faithfully, including tables and any text inside images, organised by page. Add no commentary.", key)
                }.getOrNull()
            }
        }
        val request = task.trim() + "\n\nBuild the document from the attached data exactly as it is; do not invent rows, names or figures that are not in it."
        val display = "📎 ${document.name}\n$request"
        val sendText = buildString {
            append("File name: ").append(document.name).append('\n').append(request)
            if (pdfText != null) append("\n\nPDF CONTENT (read by Gemini) BEGIN\n").append(pdfText).append("\nPDF CONTENT END")
            else if (payload.inlineText.isNotEmpty()) append("\n\n").append(payload.inlineText)
        }
        val attachments = if (pdfText != null) emptyList() else payload.attachments
        val ref = document.savedPath?.let { AttachmentRef(it, document.name, document.mimeType) }
        if (engine.shouldAskTime(display, ChatWorkMode.DEVELOP)) {
            val analysis = engine.prepareTimeChoice(display, sendText, attachments, ref, ChatWorkMode.DEVELOP)
            return Sent(null, true, document.name, analysis.recommendedMinutes)
        }
        return Sent(engine.send(display, sendText, attachments, ref, mode = ChatWorkMode.DEVELOP), false, document.name)
    }
}
