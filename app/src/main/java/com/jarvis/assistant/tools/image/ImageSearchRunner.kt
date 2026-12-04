package com.jarvis.assistant.tools.image

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.ui.chat.ChatImageRefs
import com.jarvis.assistant.ui.chat.ImageExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Puts searched pictures into the ChatBox, and saves them to the phone when asked. Used by typing and by voice. */
object ImageSearchRunner {
    fun search(context: Context): WebImageSearch = WebImageSearch(File(context.applicationContext.filesDir, "found_images"))

    /** Adds a chat turn at once and fills it when the pictures arrive. */
    fun start(context: Context, userText: String, request: ImageSearchIntent.Request, onDone: (String) -> Unit = {}): Job {
        val app = context.applicationContext
        val chat = JarvisApp.instance.chatRepository
        val turnId = chat.beginPending(userText, null, null, null)
        return ImageRuntime.scope.launch {
            var message = "⚠ The pictures could not be fetched."
            try {
                val found = search(app).find(request.topic, request.count)
                message = if (found.isEmpty()) {
                    "⚠ I couldn't download pictures of \"${request.topic}\". Check the internet connection and try again."
                } else {
                    val saved = if (request.download) saveAll(app, found.map { it.file }) else 0
                    val head = if (found.size < request.count) "I found ${found.size} of the ${request.count} pictures of ${request.topic}."
                    else "Here are ${found.size} pictures of ${request.topic}."
                    val tail = if (request.download) " Saved $saved to Pictures/JARVIS." else " Say \"download them\" to save them to your phone."
                    head + tail + "\n\n" + found.joinToString("\n") { ChatImageRefs.line(it.file.absolutePath, it.title.ifBlank { request.topic }) }
                }
            } catch (e: CancellationException) {
                message = "Stopped."
                throw e
            } catch (e: Exception) {
                message = "⚠ The pictures could not be fetched: ${e.javaClass.simpleName}."
            } finally {
                withContext(NonCancellable) { chat.finishPending(turnId, message) }
                onDone(message)
            }
        }
    }

    suspend fun saveAll(context: Context, files: List<File>): Int =
        withContext(Dispatchers.IO) { files.count { ImageExporter.saveToGallery(context, it) != null } }

    /** The pictures of the most recent answer that has any. */
    fun lastShown(): List<File> = JarvisApp.instance.chatRepository.savedTurns().asReversed()
        .asSequence().map { turn -> ChatImageRefs.extract(turn.jarvisResponse).second.map { File(it.path) } }
        .firstOrNull { it.isNotEmpty() }.orEmpty()

    /** Handles "download them": saves the last shown pictures and answers in the chat. */
    fun downloadLast(context: Context, userText: String): Boolean {
        val files = lastShown()
        if (files.isEmpty()) return false
        val app = context.applicationContext
        ImageRuntime.scope.launch {
            val saved = saveAll(app, files)
            JarvisApp.instance.chatRepository.addTurn(userText, "Saved $saved of ${files.size} pictures to your phone, in Pictures/JARVIS.")
        }
        return true
    }
}
