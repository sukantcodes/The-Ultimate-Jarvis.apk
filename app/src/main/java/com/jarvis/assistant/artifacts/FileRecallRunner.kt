package com.jarvis.assistant.artifacts

import android.content.Context
import android.os.Environment
import com.jarvis.assistant.JarvisApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Hands an existing file to the chat as a download card. */
object FileRecallRunner {
    fun start(context: Context, userText: String, request: FileRecall.Request) {
        val app = context.applicationContext
        val chat = JarvisApp.instance.chatRepository
        val turnId = chat.beginPending(userText, null, null, null)
        com.jarvis.assistant.tools.image.ImageRuntime.scope.launch {
            var message = "⚠ I couldn't find that file."
            var card: ChatFileArtifact? = null
            try {
                val registry = UniversalArtifactRegistry.get(app)
                val file = withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    @Suppress("DEPRECATION")
                    val documents = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                    FileRecall.find(request, listOf(File(app.filesDir, "workspace"), registry.artifactsDir(), downloads, documents))
                }
                card = file?.let { registry.prepareArtifactForTurn(it, turnId, sourceTag = "recalled") }
                message = if (card != null) "Here is ${file?.name}."
                else "⚠ I couldn't find a matching file in the workspace, Downloads or Documents. If it is in Downloads, check that Jarvis has All files access."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "⚠ That file could not be read: ${e.javaClass.simpleName}."
            } finally {
                withContext(NonCancellable) {
                    chat.finishPending(turnId, message)
                    card?.let { chat.attachArtifactsAndActions(turnId, newArtifacts = listOf(it)) }
                }
            }
        }
    }
}
