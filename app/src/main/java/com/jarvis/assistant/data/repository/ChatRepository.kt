package com.jarvis.assistant.data.repository

import com.jarvis.assistant.artifacts.ChatFileArtifact
import com.jarvis.assistant.artifacts.EmailActionStatus
import com.jarvis.assistant.artifacts.EmailReplyAction
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.data.preferences.AppPreferences
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ChatRepository(
    private val preferences: AppPreferences,
    private val diskStore: ChatDiskStore? = null
) {

    private val _turns = MutableStateFlow<List<ChatTurn>>(emptyList())
    val turns: StateFlow<List<ChatTurn>> = _turns.asStateFlow()

    /** Turns whose answer is still streaming. Checkpointed to disk asynchronously so process death preserves partial text. */
    private val pendingIds = HashSet<String>()
    private var lastPendingSaveMs: Long = 0L

    init {
        val loaded = diskStore?.load(preferences) ?: preferences.loadChatHistory()
        // A turn saved without an answer can only come from a process that died mid-answer; show it as
        // interrupted instead of leaving the chat waiting forever.
        // Purge any legacy audio turns from persisted history so ChatBox remains strictly for Work Purpose.
        _turns.value = loaded
            .filter { it.userTranscript != "(Audio query)" && it.jarvisResponse != "(Audio response)" }
            .map {
                if (it.jarvisResponse.isBlank()) it.copy(jarvisResponse = "⚠ This answer was interrupted. Tap Retry to ask again.") else it
            }
    }

    private fun persist(list: List<ChatTurn>) {
        val completed = list.filter { it.id !in pendingIds }
        if (diskStore != null) {
            diskStore.saveAsync(completed)
        } else {
            preferences.saveChatHistory(completed)
        }
    }

    /** Starts a text-chat turn whose answer will stream in. Returns its id. Checkpointed to disk if [diskStore] is active. */
    @Synchronized
    fun beginPending(userText: String, attachmentPath: String?, attachmentName: String?, attachmentMimeType: String?): String {
        val turn = ChatTurn(
            userTranscript = userText.trim().ifEmpty { "(Message)" },
            jarvisResponse = "",
            attachmentPath = attachmentPath,
            attachmentName = attachmentName,
            attachmentMimeType = attachmentMimeType,
            identityId = com.jarvis.assistant.identity.AIIdentityManager.activeIdentity.value.key
        )
        pendingIds.add(turn.id)
        _turns.value = _turns.value + turn
        lastPendingSaveMs = System.currentTimeMillis()
        diskStore?.savePendingAsync(turn)
        return turn.id
    }

    /** Updates the streaming text of a pending turn (checkpointed off-main at most every ~1.5s). */
    @Synchronized
    fun updatePending(id: String, text: String) {
        if (id !in pendingIds) return
        var updatedTurn: ChatTurn? = null
        _turns.value = _turns.value.map {
            if (it.id == id) it.copy(jarvisResponse = text).also { c -> updatedTurn = c } else it
        }
        val now = System.currentTimeMillis()
        if (updatedTurn != null && now - lastPendingSaveMs >= 1_500L) {
            lastPendingSaveMs = now
            diskStore?.savePendingAsync(updatedTurn!!)
        }
    }

    /** Stores the final answer (or an error notice) of a turn and saves the history. */
    @Synchronized
    fun finishPending(id: String, text: String) {
        val clean = text.trim().ifEmpty { "⚠ The provider returned an empty answer. Tap Retry to ask again." }
        pendingIds.remove(id)
        val list = _turns.value.map { if (it.id == id) it.copy(jarvisResponse = clean) else it }
        _turns.value = list
        diskStore?.clearPendingAsync()
        persist(list)
    }

    /** Clears a failed answer so the same turn can be asked again without adding a duplicate message. */
    @Synchronized
    fun resetPending(id: String): Boolean {
        val existing = _turns.value.firstOrNull { it.id == id } ?: return false
        pendingIds.add(id)
        val reset = existing.copy(jarvisResponse = "")
        _turns.value = _turns.value.map { if (it.id == id) reset else it }
        diskStore?.savePendingAsync(reset)
        return true
    }

    /** True while [id] is an actively streaming / in-flight pending turn. */
    @Synchronized
    fun isPending(id: String): Boolean = id in pendingIds

    fun userTextOf(id: String): String? = _turns.value.firstOrNull { it.id == id }?.userTranscript

    fun turnById(id: String): ChatTurn? = _turns.value.firstOrNull { it.id == id }

    @Synchronized
    fun addTurn(
        userText: String,
        jarvisText: String,
        attachmentPath: String? = null,
        attachmentName: String? = null,
        attachmentMimeType: String? = null
    ) {
        val cleanUser = userText.trim()
        val cleanJarvis = jarvisText.trim()
        if (cleanUser.isEmpty() && cleanJarvis.isEmpty()) return
        // ChatBox is strictly for work purpose: conversational audio placeholders are excluded
        if (cleanUser == "(Audio query)" || cleanJarvis == "(Audio response)") return

        val currentList = _turns.value.toMutableList()
        if (currentList.isNotEmpty()) {
            val last = currentList.last()
            if (last.userTranscript == cleanUser && last.jarvisResponse == cleanJarvis &&
                last.attachmentPath == attachmentPath) return
        }

        currentList.add(
            ChatTurn(
                userTranscript = cleanUser,
                jarvisResponse = cleanJarvis,
                attachmentPath = attachmentPath,
                attachmentName = attachmentName,
                attachmentMimeType = attachmentMimeType,
                identityId = com.jarvis.assistant.identity.AIIdentityManager.activeIdentity.value.key
            )
        )
        // Chat history is persisted locally; don't silently discard older conversations at 100 turns.
        _turns.value = currentList
        persist(currentList)
    }

    /** Completes the most recent pending text-chat turn with its written assistant response. */
    @Synchronized
    fun completeLatestTextTurn(userText: String, jarvisText: String) {
        val cleanUser = userText.trim()
        val cleanResponse = jarvisText.trim()
        if (cleanUser.isEmpty() || cleanResponse.isEmpty()) return

        val currentList = _turns.value.toMutableList()
        val index = currentList.indexOfLast {
            it.userTranscript == cleanUser && it.jarvisResponse.isBlank()
        }
        if (index < 0) return

        currentList[index] = currentList[index].copy(jarvisResponse = cleanResponse)
        _turns.value = currentList
        persist(currentList)
    }

    /** Appends a complete assistant/report turn with optional downloadable artifacts and email action cards. */
    @Synchronized
    fun addCompletedTurn(
        userText: String,
        jarvisText: String,
        fileArtifacts: List<ChatFileArtifact> = emptyList(),
        emailActions: List<EmailReplyAction> = emptyList()
    ): ChatTurn {
        val turnId = java.util.UUID.randomUUID().toString()
        val taggedArtifacts = fileArtifacts.map { art ->
            if (art.turnId == turnId) art else art.copy(turnId = turnId)
        }.ifEmpty { null }
        val taggedActions = emailActions.map { act ->
            if (act.turnId == turnId) act else act.copy(turnId = turnId)
        }.ifEmpty { null }
        val turn = ChatTurn(
            id = turnId,
            userTranscript = userText.trim(),
            jarvisResponse = jarvisText.trim(),
            fileArtifacts = taggedArtifacts,
            emailActions = taggedActions,
            identityId = com.jarvis.assistant.identity.AIIdentityManager.activeIdentity.value.key
        )
        val currentList = _turns.value + turn
        _turns.value = currentList
        persist(currentList)
        return turn
    }

    /** Attaches or merges file artifacts and email reply cards onto an existing turn. */
    @Synchronized
    fun attachArtifactsAndActions(
        turnId: String,
        newArtifacts: List<ChatFileArtifact> = emptyList(),
        newEmailActions: List<EmailReplyAction> = emptyList()
    ): Boolean {
        if (newArtifacts.isEmpty() && newEmailActions.isEmpty()) return false
        var updated = false
        val list = _turns.value.map { turn ->
            if (turn.id != turnId) return@map turn
            updated = true
            val existingArts = turn.resolvedFileArtifacts
            val mergedArts = existingArts.toMutableList()
            for (item in newArtifacts) {
                val tagged = if (item.turnId == turnId) item else item.copy(turnId = turnId)
                val idx = mergedArts.indexOfFirst { it.id == tagged.id || it.internalPath == tagged.internalPath }
                if (idx >= 0) mergedArts[idx] = tagged else mergedArts.add(tagged)
            }
            val existingActs = turn.resolvedEmailActions
            val mergedActs = existingActs.toMutableList()
            for (act in newEmailActions) {
                val tagged = if (act.turnId == turnId) act else act.copy(turnId = turnId)
                val idx = mergedActs.indexOfFirst { it.actionId == tagged.actionId }
                if (idx >= 0) mergedActs[idx] = tagged else mergedActs.add(tagged)
            }
            turn.copy(
                fileArtifacts = mergedArts.ifEmpty { null },
                emailActions = mergedActs.ifEmpty { null }
            )
        }
        if (updated) {
            _turns.value = list
            persist(list)
        }
        return updated
    }

    /** Updates a single attached file artifact (e.g., marking saved to Downloads/Jarvis). */
    @Synchronized
    fun updateFileArtifact(
        turnId: String,
        artifactId: String,
        transform: (ChatFileArtifact) -> ChatFileArtifact
    ): ChatFileArtifact? {
        var result: ChatFileArtifact? = null
        val list = _turns.value.map { turn ->
            if (turn.id != turnId) return@map turn
            val updated = turn.resolvedFileArtifacts.map { art ->
                if (art.id == artifactId) transform(art).also { result = it } else art
            }
            turn.copy(fileArtifacts = updated.ifEmpty { null })
        }
        if (result != null) {
            _turns.value = list
            persist(list)
        }
        return result
    }

    /** Updates an interactive EmailReplyAction across chat history by [actionId]. */
    @Synchronized
    fun updateEmailAction(
        actionId: String,
        transform: (EmailReplyAction) -> EmailReplyAction
    ): EmailReplyAction? {
        var updatedAction: EmailReplyAction? = null
        val list = _turns.value.map { turn ->
            val current = turn.resolvedEmailActions
            if (current.none { it.actionId == actionId }) return@map turn
            val next = current.map { act ->
                if (act.actionId == actionId) transform(act).also { updatedAction = it } else act
            }
            turn.copy(emailActions = next.ifEmpty { null })
        }
        if (updatedAction != null) {
            _turns.value = list
            persist(list)
        }
        return updatedAction
    }

    @Synchronized
    fun latestPendingEmailAction(): EmailReplyAction? {
        return _turns.value.asReversed()
            .asSequence()
            .flatMap { it.resolvedEmailActions.asReversed().asSequence() }
            .firstOrNull { it.status == EmailActionStatus.PENDING_APPROVAL }
    }

    /** Turns that are finished and saved (a streaming answer is left alone). Oldest first. */
    @Synchronized
    fun savedTurns(): List<ChatTurn> = _turns.value.filter { it.id !in pendingIds }

    /** Removes one saved turn and its attachment file. A turn whose answer is still streaming can not be removed. */
    @Synchronized
    fun deleteTurn(id: String): Boolean {
        if (id in pendingIds) return false
        val turn = _turns.value.firstOrNull { it.id == id } ?: return false
        turn.attachmentPath?.let { path -> try { File(path).delete() } catch (_: Exception) { } }
        val list = _turns.value.filter { it.id != id }
        _turns.value = list
        persist(list)
        return true
    }

    /** Rewrites the text of a saved turn. Null leaves that side as it is. A streaming turn can not be edited. */
    @Synchronized
    fun editTurn(id: String, userText: String?, jarvisText: String?): Boolean {
        if (id in pendingIds || _turns.value.none { it.id == id }) return false
        val list = _turns.value.map {
            if (it.id != id) it
            else it.copy(
                userTranscript = userText?.trim()?.ifEmpty { null } ?: it.userTranscript,
                jarvisResponse = jarvisText?.trim()?.ifEmpty { null } ?: it.jarvisResponse
            )
        }
        _turns.value = list
        persist(list)
        return true
    }

    /** Completes a specific pending turn by [turnId] and persists it (D51). */
    @Synchronized
    fun completeTurnById(turnId: String, jarvisText: String): Boolean {
        val cleanResponse = jarvisText.trim()
        if (cleanResponse.isEmpty()) return false
        val currentList = _turns.value.toMutableList()
        val index = currentList.indexOfFirst { it.id == turnId }
        if (index < 0) return false
        pendingIds.remove(turnId)
        currentList[index] = currentList[index].copy(jarvisResponse = cleanResponse)
        _turns.value = currentList
        persist(currentList)
        return true
    }

    /** Persists the chosen emoji reaction for a user message so it never drifts across scroll/restart (#64). */
    @Synchronized
    fun setReactionEmoji(turnId: String, emoji: String?): Boolean {
        val clean = emoji?.takeIf { it.isNotBlank() } ?: return false
        val list = _turns.value
        val existing = list.firstOrNull { it.id == turnId } ?: return false
        if (existing.reactionEmoji == clean) return false
        val updated = list.map { if (it.id == turnId) it.copy(reactionEmoji = clean) else it }
        _turns.value = updated
        if (turnId !in pendingIds) persist(updated)
        return true
    }

    /** Archives current turns in memory for Undo before clearing (#6). Returns snapshot to restore. */
    @Synchronized
    fun archiveAndClearHistory(clearAttachmentsOnDisk: Boolean = false): List<ChatTurn> {
        val snapshot = _turns.value.toList()
        if (clearAttachmentsOnDisk) {
            snapshot.forEach { turn ->
                turn.attachmentPath?.let { path ->
                    try { File(path).delete() } catch (_: Exception) { }
                }
            }
        }
        pendingIds.clear()
        _turns.value = emptyList()
        diskStore?.clearAsync()
        preferences.clearChatHistory()
        return snapshot
    }

    /** Restores a previously archived snapshot when the user taps Undo on New Chat (#6). */
    @Synchronized
    fun restoreArchivedHistory(snapshot: List<ChatTurn>) {
        if (snapshot.isEmpty()) return
        pendingIds.clear()
        _turns.value = snapshot
        persist(snapshot)
    }

    @Synchronized
    fun clearHistory() {
        _turns.value.forEach { turn ->
            turn.attachmentPath?.let { path ->
                try { File(path).delete() } catch (_: Exception) { }
            }
        }
        pendingIds.clear() // D50: never leak stale pending ids after clearing history
        _turns.value = emptyList()
        diskStore?.clearAsync()
        preferences.clearChatHistory()
    }
}
