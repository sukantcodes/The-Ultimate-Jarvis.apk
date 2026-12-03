package com.jarvis.assistant.gmail

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.artifacts.ArtifactDatabase
import com.jarvis.assistant.artifacts.ChatFileArtifact
import com.jarvis.assistant.artifacts.EmailActionStatus
import com.jarvis.assistant.artifacts.EmailReplyAction
import com.jarvis.assistant.artifacts.UniversalArtifactRegistry
import com.jarvis.assistant.data.repository.ChatRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Coordinates inline Email Reply Preview Cards, Mode A / Mode B authorization checks,
 * voice confirmation ("Yes, send it."), pending tool attachment queues across ChatBox and Voice,
 * and idempotent Gmail execution.
 */
class EmailActionCoordinator(
    private val context: Context,
    private val storage: SkillHubStorage = SkillHubStorage(context.applicationContext),
    private val gmailRepository: GmailRepository = GmailRepository.fromContext(context.applicationContext),
    private val chatRepository: ChatRepository? = runCatching { JarvisApp.instance.chatRepository }.getOrNull(),
    private val artifactRegistry: UniversalArtifactRegistry = UniversalArtifactRegistry.get(context.applicationContext)
) {
    private val actionMutex = Mutex()

    sealed class ReplyPreparationResult {
        data class SentAutonomously(
            val action: EmailReplyAction,
            val sendResult: GmailSendResult
        ) : ReplyPreparationResult()

        data class QueuedForConfirmation(
            val action: EmailReplyAction
        ) : ReplyPreparationResult()

        data class Failed(val reason: String) : ReplyPreparationResult()
    }

    sealed class CardActionResult {
        data class Success(val action: EmailReplyAction, val message: String) : CardActionResult()
        data class Failed(val action: EmailReplyAction?, val message: String) : CardActionResult()
    }

    /**
     * Handles `reply_to_email` requests cleanly according to Skill Hub Reply Mode and user instruction:
     * - Mode A (`CONFIRMATION_REQUIRED`, default): ALWAYS prepares an [EmailReplyAction] in
     *   `PENDING_APPROVAL` and queues/attaches it as a visual Email Reply Preview Card.
     * - Mode B (`AUTONOMOUS_SENDING`): Only sends immediately when [explicitUserSendInstruction] is
     *   true AND no inference from general inbox analysis is occurring; otherwise still stages for review.
     */
    suspend fun prepareOrExecuteReply(
        threadId: String,
        to: String,
        subject: String,
        body: String,
        inReplyToMessageId: String? = null,
        references: String? = null,
        userRequestText: String? = null,
        explicitToolConfirmed: Boolean = false
    ): ReplyPreparationResult = withContext(Dispatchers.IO) {
        val cleanThread = threadId.trim()
        val cleanTo = GmailThreadParser.sanitizeHeaderValue(to)
        val cleanSubject = GmailThreadParser.formatReplySubject(subject)
        val cleanBody = body.trim()

        if (cleanThread.isEmpty() || !cleanTo.contains("@") || cleanBody.isEmpty()) {
            return@withContext ReplyPreparationResult.Failed(
                "Reply requires valid thread_id, recipient email address (to), and non-empty body."
            )
        }

        val actionId = UUID.randomUUID().toString()
        val canAutonomousSend = storage.replyMode == ReplyMode.AUTONOMOUS_SENDING &&
            (isExplicitSendInstruction(userRequestText.orEmpty()) || explicitToolConfirmed)

        if (canAutonomousSend) {
            val sendRes = gmailRepository.replyToEmail(
                threadId = cleanThread,
                to = cleanTo,
                subject = cleanSubject,
                body = cleanBody,
                inReplyToMessageId = inReplyToMessageId,
                references = references,
                idempotencyKey = actionId
            )
            return@withContext sendRes.fold(
                onSuccess = { sent ->
                    val completedAction = EmailReplyAction(
                        actionId = actionId,
                        threadId = sent.threadId.ifBlank { cleanThread },
                        to = cleanTo,
                        subject = cleanSubject,
                        body = cleanBody,
                        inReplyToMessageId = inReplyToMessageId,
                        references = references,
                        status = EmailActionStatus.SENT,
                        sentMessageId = sent.messageId,
                        threadUrl = sent.gmailUrl.ifBlank { GmailThreadParser.threadUrl(cleanThread) },
                        statusMessage = if (sent.deduplicated) "Reply already sent (deduplicated)" else "Sent via Jarvis Autonomous Mode",
                        updatedAtMs = System.currentTimeMillis()
                    )
                    artifactRegistry.upsertEmailAction(completedAction)
                    stageEmailActionForCurrentTurn(completedAction)
                    ReplyPreparationResult.SentAutonomously(completedAction, sent)
                },
                onFailure = { err ->
                    ReplyPreparationResult.Failed(err.message ?: "Failed sending email reply.")
                }
            )
        }

        val pendingAction = EmailReplyAction(
            actionId = actionId,
            threadId = cleanThread,
            to = cleanTo,
            subject = cleanSubject,
            body = cleanBody,
            inReplyToMessageId = inReplyToMessageId,
            references = references,
            status = EmailActionStatus.PENDING_APPROVAL,
            threadUrl = GmailThreadParser.threadUrl(cleanThread),
            statusMessage = "Waiting for your approval — tap Send, Save Draft, or Cancel, or say \"Yes, send it.\"",
            updatedAtMs = System.currentTimeMillis()
        )
        artifactRegistry.upsertEmailAction(pendingAction)
        stageEmailActionForCurrentTurn(pendingAction)
        ReplyPreparationResult.QueuedForConfirmation(pendingAction)
    }

    suspend fun approveAndSendAction(actionId: String): CardActionResult = actionMutex.withLock {
        withContext(Dispatchers.IO) {
            val existing = findActionById(actionId)
                ?: return@withContext CardActionResult.Failed(null, "Pending reply was not found.")
            if (existing.status == EmailActionStatus.SENT) {
                return@withContext CardActionResult.Success(existing, "This reply has already been sent.")
            }
            if (existing.status == EmailActionStatus.SENDING) {
                return@withContext CardActionResult.Failed(existing, "This reply is already being sent.")
            }

            updateEverywhere(existing.copy(status = EmailActionStatus.SENDING, statusMessage = "Sending reply via Gmail…", updatedAtMs = System.currentTimeMillis()))

            val res = gmailRepository.replyToEmail(
                threadId = existing.threadId,
                to = existing.to,
                subject = existing.subject,
                body = existing.body,
                inReplyToMessageId = existing.inReplyToMessageId,
                references = existing.references,
                idempotencyKey = existing.actionId
            )
            res.fold(
                onSuccess = { sent ->
                    val done = existing.copy(
                        status = EmailActionStatus.SENT,
                        sentMessageId = sent.messageId,
                        threadUrl = sent.gmailUrl.ifBlank { existing.threadUrl },
                        statusMessage = "Sent successfully • Message ID ${sent.messageId.take(12)}",
                        updatedAtMs = System.currentTimeMillis()
                    )
                    updateEverywhere(done)
                    CardActionResult.Success(done, "Email reply sent to ${done.to}.")
                },
                onFailure = { ex ->
                    val errMsg = ex.message ?: "Failed to send email reply."
                    val failed = existing.copy(
                        status = EmailActionStatus.FAILED,
                        statusMessage = errMsg,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    updateEverywhere(failed)
                    CardActionResult.Failed(failed, errMsg)
                }
            )
        }
    }

    suspend fun saveActionAsDraft(actionId: String): CardActionResult = actionMutex.withLock {
        withContext(Dispatchers.IO) {
            val existing = findActionById(actionId)
                ?: return@withContext CardActionResult.Failed(null, "Pending reply was not found.")
            if (existing.status == EmailActionStatus.SENT) {
                return@withContext CardActionResult.Failed(existing, "This reply was already sent.")
            }

            updateEverywhere(existing.copy(status = EmailActionStatus.SAVING_DRAFT, statusMessage = "Saving draft to Gmail…", updatedAtMs = System.currentTimeMillis()))

            val res = gmailRepository.createDraft(
                threadId = existing.threadId,
                to = existing.to,
                subject = existing.subject,
                body = existing.body,
                inReplyToMessageId = existing.inReplyToMessageId,
                references = existing.references
            )
            res.fold(
                onSuccess = { draft ->
                    val saved = existing.copy(
                        status = EmailActionStatus.DRAFT_SAVED,
                        draftId = draft.draftId,
                        threadUrl = draft.gmailUrl ?: existing.threadUrl,
                        statusMessage = "Saved to Gmail Drafts (${draft.draftId.take(12)})",
                        updatedAtMs = System.currentTimeMillis()
                    )
                    updateEverywhere(saved)
                    CardActionResult.Success(saved, "Draft saved in Gmail for ${saved.to}.")
                },
                onFailure = { ex ->
                    val errMsg = ex.message ?: "Failed to save draft."
                    val failed = existing.copy(
                        status = EmailActionStatus.PENDING_APPROVAL,
                        statusMessage = errMsg,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    updateEverywhere(failed)
                    CardActionResult.Failed(failed, errMsg)
                }
            )
        }
    }

    suspend fun cancelPendingAction(actionId: String): CardActionResult = actionMutex.withLock {
        withContext(Dispatchers.IO) {
            val existing = findActionById(actionId)
                ?: return@withContext CardActionResult.Failed(null, "Pending reply was not found.")
            if (existing.status == EmailActionStatus.SENT) {
                return@withContext CardActionResult.Failed(existing, "This reply has already been sent and cannot be cancelled.")
            }
            val cancelled = existing.copy(
                status = EmailActionStatus.CANCELLED,
                statusMessage = "Cancelled — nothing was sent.",
                updatedAtMs = System.currentTimeMillis()
            )
            updateEverywhere(cancelled)
            CardActionResult.Success(cancelled, "Email reply cancelled.")
        }
    }

    /** Resolves `"Yes, send it."` from voice or chat cleanly against the latest pending card. */
    suspend fun confirmLatestPendingByVoice(): CardActionResult = withContext(Dispatchers.IO) {
        val pending = findLatestPendingAction()
            ?: return@withContext CardActionResult.Failed(null, "There is no pending email reply awaiting confirmation.")
        approveAndSendAction(pending.actionId)
    }

    suspend fun saveLatestPendingAsDraftByVoice(): CardActionResult = withContext(Dispatchers.IO) {
        val pending = findLatestPendingAction()
            ?: return@withContext CardActionResult.Failed(null, "There is no pending email reply awaiting confirmation.")
        saveActionAsDraft(pending.actionId)
    }

    suspend fun cancelLatestPendingByVoice(): CardActionResult = withContext(Dispatchers.IO) {
        val pending = findLatestPendingAction()
            ?: return@withContext CardActionResult.Failed(null, "There is no pending email reply to cancel.")
        cancelPendingAction(pending.actionId)
    }

    /**
     * Attaches any newly staged email preview cards & files produced during a tool run to [turnId],
     * creating a chat turn automatically if invoked from Live Voice (`turnId == null`).
     */
    suspend fun flushStagedToChatTurn(
        turnId: String?,
        fallbackUserLabel: String = "Gmail Assistant Action",
        fallbackResponseText: String = ""
    ) {
        val (actions, files) = drainStagedForCurrentTurn()
        if (actions.isEmpty() && files.isEmpty()) return
        val repo = chatRepository ?: return

        if (!turnId.isNullOrBlank()) {
            val preparedFiles = files.mapNotNull { file ->
                artifactRegistry.prepareArtifactForTurn(file, turnId, sourceTag = "jarvis_tool")
            }
            val updatedActions = actions.map { act ->
                val tagged = act.copy(turnId = turnId)
                artifactRegistry.upsertEmailAction(tagged)
                tagged
            }
            repo.attachArtifactsAndActions(turnId, preparedFiles, updatedActions)
        } else {
            val replyText = fallbackResponseText.ifBlank {
                actions.joinToString("\n\n") { a ->
                    "Prepared reply preview for **${a.to}** (${a.subject}). Tap Send or say \"Yes, send it.\""
                }
            }
            val created = repo.addCompletedTurn(fallbackUserLabel, replyText)
            val preparedFiles = files.mapNotNull { file ->
                artifactRegistry.prepareArtifactForTurn(file, created.id, sourceTag = "voice_tool")
            }
            val updatedActions = actions.map { act ->
                val tagged = act.copy(turnId = created.id)
                artifactRegistry.upsertEmailAction(tagged)
                tagged
            }
            repo.attachArtifactsAndActions(created.id, preparedFiles, updatedActions)
        }
    }

    private suspend fun findActionById(actionId: String): EmailReplyAction? {
        chatRepository?.turns?.value?.forEach { turn ->
            turn.resolvedEmailActions.firstOrNull { it.actionId == actionId }?.let { return it }
        }
        return artifactRegistry.getEmailActionsForTurn("") // keep compiler clean
            .firstOrNull { it.actionId == actionId }
            ?: ArtifactDatabase.getInstance(context.applicationContext).artifactDao().getEmailActionById(actionId)?.toModel()
    }

    private suspend fun findLatestPendingAction(): EmailReplyAction? {
        chatRepository?.latestPendingEmailAction()?.let { return it }
        return artifactRegistry.getLatestPendingEmailAction()
    }

    private suspend fun updateEverywhere(action: EmailReplyAction) {
        artifactRegistry.upsertEmailAction(action)
        chatRepository?.updateEmailAction(action.actionId) { action }
    }

    companion object {
        private val stageLock = Any()
        private val stagedActions = ArrayList<EmailReplyAction>()
        private val stagedFiles = ArrayList<File>()
        @Volatile var activeUserInstructionText: String? = null

        fun stageEmailActionForCurrentTurn(action: EmailReplyAction) {
            synchronized(stageLock) {
                stagedActions.removeAll { it.actionId == action.actionId }
                stagedActions.add(action)
            }
        }

        fun stageFileForCurrentTurn(file: File) {
            if (!file.isFile) return
            synchronized(stageLock) {
                if (stagedFiles.none { it.absolutePath == file.absolutePath }) {
                    stagedFiles.add(file)
                }
            }
        }

        fun drainStagedForCurrentTurn(): Pair<List<EmailReplyAction>, List<File>> =
            synchronized(stageLock) {
                val a = stagedActions.toList()
                val f = stagedFiles.toList()
                stagedActions.clear()
                stagedFiles.clear()
                a to f
            }

        /**
         * Returns true ONLY when the user explicitly commanded sending (never inferred from
         * general analysis / summary / report queries).
         */
        fun isExplicitSendInstruction(userText: String): Boolean {
            val lower = userText.trim().lowercase(Locale.ROOT)
            if (lower.isEmpty()) return false
            val analysisOnly = listOf("report", "audit", "summarize", "summary", "analyze", "analyse", "categorize", "list my", "check my", "draft", "save draft")
            val explicitSendPhrases = listOf(
                "yes, send it", "yes send it", "send it", "send the reply", "send this reply",
                "send reply immediately", "send email", "send the email", "go ahead and send",
                "confirm send", "approve and send"
            )
            if (explicitSendPhrases.any { lower.contains(it) }) return true
            if (analysisOnly.any { lower.contains(it) } && !lower.contains("and send")) return false
            return Regex("""\b(send|dispatch)\s+(an?\s+)?(email|reply|message)\b""").containsMatchIn(lower)
        }

        fun isVoiceConfirmationUtterance(text: String): Boolean {
            val lower = text.trim().lowercase(Locale.ROOT).replace(Regex("[.!?,]+$"), "")
            return lower in setOf(
                "yes send it", "yes, send it", "send it", "yes send the email",
                "yes send that reply", "confirm send", "approve and send", "go ahead send it"
            )
        }

        fun isVoiceDraftUtterance(text: String): Boolean {
            val lower = text.trim().lowercase(Locale.ROOT).replace(Regex("[.!?,]+$"), "")
            return lower in setOf("save as draft", "save draft", "save that as draft", "save it as a draft")
        }

        fun isVoiceCancelEmailUtterance(text: String): Boolean {
            val lower = text.trim().lowercase(Locale.ROOT).replace(Regex("[.!?,]+$"), "")
            return lower in setOf("cancel email", "cancel that reply", "don't send it", "do not send it")
        }

        fun parseReplyIndexCommand(text: String): Int? {
            val m = Regex("""(?i)\breply\s+to\s+#?(\d{1,3})\b""").find(text.trim()) ?: return null
            return m.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
        }
    }
}
