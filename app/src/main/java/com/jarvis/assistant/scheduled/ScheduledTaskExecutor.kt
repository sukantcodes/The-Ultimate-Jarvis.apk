package com.jarvis.assistant.scheduled

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.repository.ChatRepository
import com.jarvis.assistant.provider.AuthSpec
import com.jarvis.assistant.provider.ChatContext
import com.jarvis.assistant.provider.ChatMessage
import com.jarvis.assistant.provider.ChatRequest
import com.jarvis.assistant.provider.ChatResolution
import com.jarvis.assistant.provider.ChatRole
import com.jarvis.assistant.provider.GeminiToolLoop
import com.jarvis.assistant.provider.KeyLease
import com.jarvis.assistant.provider.ModelInfo
import com.jarvis.assistant.provider.OpenAiToolLoop
import com.jarvis.assistant.provider.ProviderChatEngine
import com.jarvis.assistant.provider.ProviderException
import com.jarvis.assistant.provider.ProviderProtocol
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.Thinking
import com.jarvis.assistant.provider.TokenMode
import com.jarvis.assistant.provider.WorkCategory
import com.jarvis.assistant.tools.DenyingConfirmer
import com.jarvis.assistant.tools.ExecutorBackend
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolExecutor
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Headless background executor for scheduled tasks.
 * Never calls `ProviderChatEngine.send()` (which owns interactive ChatBox UI state);
 * instead executes directly through [OpenAiToolLoop] / [GeminiToolLoop] with [DenyingConfirmer]
 * so destructive or approval-gated actions can never run unattended.
 */
class ScheduledTaskExecutor(private val appContext: Context) {

    sealed class Outcome {
        data class Succeeded(
            val output: String,
            val turnId: String,
            val providerUsed: String,
            val runId: Long
        ) : Outcome()

        data class Failed(
            val error: String,
            val transient: Boolean,
            val providerUsed: String,
            val runId: Long
        ) : Outcome()
    }

    private val app = appContext.applicationContext

    suspend fun execute(
        task: ScheduledTaskEntity,
        slotKey: String,
        attempt: Int,
        manualRun: Boolean
    ): Outcome {
        val dao = ScheduledTaskDatabase.get(app).dao()
        val startedAt = System.currentTimeMillis()
        val runId = dao.insertRun(
            ScheduledTaskRunEntity(
                taskId = task.id,
                slotKey = slotKey,
                attempt = attempt,
                status = RunStatus.RUNNING.name,
                startedAtMs = startedAt,
                manualRun = manualRun
            )
        )

        return try {
            val (output, providerUsed) = when (task.kindEnum()) {
                TaskActionKind.REMINDER -> formatReminderOutput(task) to "Reminder"
                TaskActionKind.AI_PROMPT -> runHeadlessAiPrompt(task)
            }

            val cleanOutput = output.trim().ifBlank { "Task completed with no output text." }
            val turnId = if (task.postToChatBox) {
                deliverToChatBox(task, cleanOutput, manualRun)
            } else {
                ""
            }

            val style = task.effectiveAnnounceStyle()
            if (task.notifyOnComplete && style != AnnounceStyle.ALARM) {
                ScheduledTaskScheduler.postTaskNotification(
                    context = app,
                    taskId = task.id,
                    title = task.title,
                    body = cleanOutput,
                    turnId = turnId.ifBlank { null },
                    isFailure = false,
                    announceStyle = style,
                    snoozeMinutes = task.snoozeMinutes,
                    isReminder = task.kindEnum() == TaskActionKind.REMINDER
                )
            }
            if (style == AnnounceStyle.TONE_AND_VOICE) {
                runCatching { ScheduledAnnouncementPlayer.announce(app, task, cleanOutput) }
            } else if (style == AnnounceStyle.ALARM && (manualRun || task.typeEnum() == ScheduleType.INTERVAL)) {
                val alarmId = task.linkedAlarmId
                if (alarmId > 0L) {
                    runCatching { com.jarvis.assistant.clock.AlarmRingService.start(app, alarmId) }
                } else {
                    ScheduledTaskScheduler.postTaskNotification(
                        context = app,
                        taskId = task.id,
                        title = task.title,
                        body = cleanOutput,
                        turnId = turnId.ifBlank { null },
                        isFailure = false,
                        announceStyle = AnnounceStyle.TONE_AND_VOICE,
                        snoozeMinutes = task.snoozeMinutes,
                        isReminder = task.kindEnum() == TaskActionKind.REMINDER
                    )
                    runCatching {
                        ScheduledAnnouncementPlayer.announce(app, task.copy(announceStyle = AnnounceStyle.TONE_AND_VOICE.name), cleanOutput)
                    }
                }
            }

            dao.updateRun(
                runId = runId,
                status = RunStatus.SUCCEEDED.name,
                finishedAtMs = System.currentTimeMillis(),
                outputPreview = cleanOutput.take(MAX_PREVIEW_CHARS),
                errorMessage = "",
                turnId = turnId,
                providerUsed = providerUsed
            )
            dao.pruneOldRuns(DEFAULT_RUNS_TO_KEEP)
            Outcome.Succeeded(cleanOutput, turnId, providerUsed, runId)
        } catch (e: CancellationException) {
            dao.updateRun(
                runId = runId,
                status = RunStatus.SKIPPED.name,
                finishedAtMs = System.currentTimeMillis(),
                outputPreview = "",
                errorMessage = "Cancelled before completion.",
                turnId = "",
                providerUsed = ""
            )
            throw e
        } catch (e: ProviderException) {
            val transient = e.error.isTransient
            val message = e.error.message.ifBlank { e.error.kind.name }
            val status = if (transient && attempt <= task.maxRetries) RunStatus.RETRYING else RunStatus.FAILED
            dao.updateRun(
                runId = runId,
                status = status.name,
                finishedAtMs = System.currentTimeMillis(),
                outputPreview = "",
                errorMessage = message.take(MAX_PREVIEW_CHARS),
                turnId = "",
                providerUsed = ""
            )
            Outcome.Failed(message, transient, "", runId)
        } catch (e: Exception) {
            val transient = isTransientIo(e)
            val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            val status = if (transient && attempt <= task.maxRetries) RunStatus.RETRYING else RunStatus.FAILED
            dao.updateRun(
                runId = runId,
                status = status.name,
                finishedAtMs = System.currentTimeMillis(),
                outputPreview = "",
                errorMessage = message.take(MAX_PREVIEW_CHARS),
                turnId = "",
                providerUsed = ""
            )
            Outcome.Failed(message, transient, "", runId)
        }
    }

    private fun formatReminderOutput(task: ScheduledTaskEntity): String {
        val body = task.prompt.trim().ifBlank { task.title.trim() }
        return if (task.title.isNotBlank() && !body.equals(task.title.trim(), ignoreCase = true)) {
            "Reminder: ${task.title.trim()}\n$body"
        } else {
            "Reminder: $body"
        }
    }

    private suspend fun runHeadlessAiPrompt(task: ScheduledTaskEntity): Pair<String, String> {
        val prefs = runCatching { JarvisApp.instance.preferences }.getOrElse { AppPreferences(app) }
        val configManager = ProviderRuntime.manager(app)
        val resolution = when (val custom = configManager.resolveChat(WorkCategory.CHAT)) {
            is ChatResolution.Ready -> custom
            is ChatResolution.Blocked -> throw IllegalStateException("${custom.providerName}: ${custom.reason}")
            ChatResolution.NotActive -> ProviderRuntime.resolveBuiltinGemini(app, prefs)
        }
        val provider = when (resolution) {
            is ChatResolution.Ready -> resolution.provider
            is ChatResolution.Blocked -> throw IllegalStateException("${resolution.providerName}: ${resolution.reason}")
            ChatResolution.NotActive -> throw IllegalStateException("No AI provider or Gemini API key is configured.")
        }

        val backend = buildSafeHeadlessBackend()
        val systemPrompt = buildHeadlessSystemPrompt(prefs, task)
        val userPrompt = task.prompt.trim().ifBlank { task.title.trim() }
        val messages = listOf(ChatMessage(ChatRole.USER, userPrompt))
        val pool = ProviderRuntime.keyRotation(app).takeIf { it.hasKeys(provider.profileId) }
        val tried = HashSet<String>()

        while (true) {
            var lease: KeyLease? = null
            val active = if (pool == null) {
                provider
            } else {
                lease = pool.lease(provider.profileId, tried)
                    ?: throw IllegalStateException(pool.unavailableSummary(provider.profileId))
                provider.copy(
                    auth = AuthSpec(provider.auth.method, provider.auth.name, lease.secret),
                    modelId = lease.modelId.ifBlank { provider.modelId },
                    model = if (lease.modelId.isBlank()) {
                        provider.model
                    } else {
                        provider.model.takeIf { it.id == lease.modelId } ?: ModelInfo(id = lease.modelId, manual = true)
                    }
                )
            }
            try {
                val loop = if (active.protocol == ProviderProtocol.GEMINI) {
                    GeminiToolLoop(
                        transport = ProviderRuntime.transport(),
                        backend = backend,
                        maxRounds = MAX_ROUNDS,
                        maxResultChars = MAX_TOOL_RESULT_CHARS,
                        maxToolCalls = MAX_TOOL_CALLS
                    )
                } else {
                    OpenAiToolLoop(
                        transport = ProviderRuntime.transport(),
                        backend = backend,
                        maxRounds = MAX_ROUNDS,
                        maxResultChars = MAX_TOOL_RESULT_CHARS,
                        maxToolCalls = MAX_TOOL_CALLS
                    )
                }
                loop.deadlineMs = System.currentTimeMillis() + HEADLESS_BUDGET_MS
                val request = ChatRequest(
                    provider = active,
                    system = systemPrompt,
                    messages = messages,
                    maxTokens = MAX_OUTPUT_TOKENS,
                    thinking = Thinking.LOW
                )
                val result = loop.run(request, source = "scheduled:${task.id}")
                lease?.let { pool?.reportSuccess(it.keyId) }
                val text = buildString {
                    append(result.text.trim())
                    result.stoppedEarly?.takeIf { it.isNotBlank() }?.let {
                        if (isNotEmpty()) append("\n\n")
                        append("Note: ").append(it)
                    }
                }.trim()
                val label = "${active.name} (${active.modelId})"
                return text to label
            } catch (e: ProviderException) {
                val used = lease
                if (used != null && pool != null) {
                    val failure = pool.reportFailure(used.keyId, e.error)
                    tried += used.keyId
                    if (failure.rotates && tried.size < ProviderChatEngine.MAX_KEY_ATTEMPTS) continue
                }
                throw e
            } finally {
                lease?.secret?.wipe()
            }
        }
    }

    /**
     * Wraps the shared tool registry with [DenyingConfirmer] and removes mutating schedule tools
     * so background runs stay safe and cannot recursively spawn infinite schedules.
     */
    private fun buildSafeHeadlessBackend(): ToolBackend {
        val rt = ToolRuntime.get(app)
        val headlessExecutor = ToolExecutor(
            registry = rt.registry,
            policy = rt.policy,
            audit = rt.audit,
            confirmer = { DenyingConfirmer },
            redactor = rt.redactor,
            workspace = rt.workspace,
            defaultTimeoutMs = 45_000L
        )
        val raw = ExecutorBackend(rt.registry, headlessExecutor)
        return object : ToolBackend {
            override fun specs(): List<ToolSpec> =
                raw.specs().filterNot { it.name in BLOCKED_IN_HEADLESS }

            override suspend fun execute(call: ToolCall): ToolResult {
                if (call.name in BLOCKED_IN_HEADLESS) {
                    return ToolResult.Denied("Scheduled tasks cannot modify or trigger other schedules.")
                }
                return raw.execute(call)
            }
        }
    }

    private fun buildHeadlessSystemPrompt(prefs: AppPreferences, task: ScheduledTaskEntity): String = buildString {
        append(ChatContext.systemPrompt(prefs.userName, TokenMode.HIGH))
        val lang = prefs.language.trim()
        if (lang.isNotEmpty() && !lang.equals("Auto", ignoreCase = true)) {
            append("\n[PREFERRED RESPONSE LANGUAGE]: ").append(lang)
        }
        append(
            "\n\n[SCHEDULED BACKGROUND RUN]: You are executing the user's scheduled task \"${task.title}\" " +
                "in the background with no interactive screen available. " +
                "Destructive or approval-gated actions are automatically denied. " +
                "Deliver a concise, immediately actionable final response suitable for a notification and ChatBox card."
        )
    }

    private fun deliverToChatBox(task: ScheduledTaskEntity, output: String, manualRun: Boolean): String {
        val repo: ChatRepository = runCatching { JarvisApp.instance.chatRepository }
            .getOrElse { ChatRepository(AppPreferences(app)) }
        val userHeader = buildString {
            append(if (manualRun) "[Scheduled · Manual] " else "[Scheduled] ")
            append(task.title.trim())
            if (task.prompt.isNotBlank() && !task.prompt.trim().equals(task.title.trim(), ignoreCase = true)) {
                append(" — ").append(task.prompt.trim().take(180))
            }
        }
        return repo.addCompletedTurn(userText = userHeader, jarvisText = output).id
    }

    private fun isTransientIo(t: Throwable): Boolean =
        t is IOException || t is SocketTimeoutException || t is UnknownHostException ||
            t.cause is IOException || t.cause is SocketTimeoutException || t.cause is UnknownHostException

    private companion object {
        const val MAX_ROUNDS = 8
        const val MAX_TOOL_CALLS = 24
        const val MAX_TOOL_RESULT_CHARS = 16_000
        const val MAX_OUTPUT_TOKENS = 1_200
        const val HEADLESS_BUDGET_MS = 90_000L
        const val MAX_PREVIEW_CHARS = 600
        const val DEFAULT_RUNS_TO_KEEP = 200

        val BLOCKED_IN_HEADLESS = setOf(
            "schedule_create",
            "schedule_update",
            "schedule_toggle",
            "schedule_delete",
            "schedule_run_now"
        )
    }
}
