package com.jarvis.assistant.data.repository

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.data.preferences.AppPreferences
import java.io.File
import java.util.concurrent.Executors

/**
 * File-per-conversation persistent chat storage replacing the single huge JSON blob inside
 * SharedPreferences (`prefs.edit().commit()`). Writes run atomically via `.tmp` rename on a
 * single ordered IO executor so the main thread never blocks, and active streaming turns are
 * checkpointed to `pending_turn.json` so process death never wipes streamed text.
 */
class ChatDiskStore(
    private val chatsDir: File,
    private val conversationId: String = "default"
) {
    private val gson = Gson()
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "jarvis-chat-disk").apply { isDaemon = true }
    }
    private val listType = TypeToken.getParameterized(List::class.java, ChatTurn::class.java).type

    private val conversationFile: File
        get() = File(chatsDir, "${sanitize(conversationId)}.json")

    private val pendingFile: File
        get() = File(chatsDir, "${sanitize(conversationId)}_pending.json")

    /**
     * Loads completed turns from disk, migrating once from legacy [AppPreferences] JSON if needed.
     * Also restores any in-flight [pendingFile] left behind by process death so partial streamed
     * text is preserved honestly instead of silently disappearing.
     */
    fun load(legacyPrefs: AppPreferences? = null): List<ChatTurn> {
        val loaded = readList(conversationFile) ?: run {
            val migrated = legacyPrefs?.loadChatHistory().orEmpty()
            if (migrated.isNotEmpty()) {
                writeAtomic(conversationFile, gson.toJson(migrated))
            }
            migrated
        }
        val pending = readSingle(pendingFile)
        if (pending == null) return loaded
        // Merge interrupted pending turn if it wasn't already committed to the main list.
        return if (loaded.any { it.id == pending.id }) {
            runCatching { pendingFile.delete() }
            loaded
        } else {
            val recovered = pending.copy(
                jarvisResponse = if (pending.jarvisResponse.isBlank()) {
                    "⚠ This answer was interrupted when the app closed. Tap Retry to ask again."
                } else {
                    pending.jarvisResponse.trimEnd() + "\n\n⚠ Interrupted when the app closed. Tap Retry or say continue."
                }
            )
            runCatching { pendingFile.delete() }
            val merged = loaded + recovered
            writeAtomic(conversationFile, gson.toJson(merged))
            merged
        }
    }

    /** Queues an atomic off-main save of completed turns. Ordering is preserved by the single executor. */
    fun saveAsync(turns: List<ChatTurn>) {
        val snapshot = turns.toList()
        io.execute {
            runCatching {
                writeAtomic(conversationFile, gson.toJson(snapshot))
            }.onFailure { e ->
                Log.w(TAG, "Failed saving chat conversation", e)
            }
        }
    }

    /** Saves synchronously when critical durability is needed (tests / clear). */
    fun saveSync(turns: List<ChatTurn>) {
        writeAtomic(conversationFile, gson.toJson(turns))
    }

    /** Persists the currently streaming turn to disk asynchronously so process death preserves partial text. */
    fun savePendingAsync(turn: ChatTurn) {
        val snapshot = turn.copy()
        io.execute {
            runCatching {
                writeAtomic(pendingFile, gson.toJson(snapshot))
            }.onFailure { e ->
                Log.w(TAG, "Failed saving pending turn", e)
            }
        }
    }

    fun clearPendingAsync() {
        io.execute { runCatching { pendingFile.delete() } }
    }

    fun clearSync() {
        runCatching { conversationFile.delete() }
        runCatching { pendingFile.delete() }
    }

    fun clearAsync() {
        io.execute {
            runCatching { conversationFile.delete() }
            runCatching { pendingFile.delete() }
        }
    }

    private fun readList(file: File): List<ChatTurn>? {
        if (!file.exists()) return null
        return try {
            val raw = file.readText()
            gson.fromJson<List<ChatTurn>>(raw, listType) ?: emptyList()
        } catch (e: Exception) {
            runCatching {
                val backup = File(chatsDir, "${file.name}.corrupt.${System.currentTimeMillis()}")
                file.copyTo(backup, overwrite = false)
                file.delete()
            }
            Log.e(TAG, "Corrupt chat file moved aside: ${file.name}", e)
            null
        }
    }

    private fun readSingle(file: File): ChatTurn? {
        if (!file.exists()) return null
        return runCatching {
            gson.fromJson(file.readText(), ChatTurn::class.java)
        }.onFailure {
            runCatching { file.delete() }
        }.getOrNull()
    }

    private fun writeAtomic(file: File, json: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json)
        if (!tmp.renameTo(file)) {
            file.writeText(json)
            tmp.delete()
        }
    }

    private fun sanitize(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "default" }.take(64)

    companion object {
        private const val TAG = "ChatDiskStore"

        fun forApp(context: Context, conversationId: String = "default"): ChatDiskStore =
            ChatDiskStore(File(context.applicationContext.filesDir, "chats"), conversationId)
    }
}
