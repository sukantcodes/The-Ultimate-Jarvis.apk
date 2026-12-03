package com.jarvis.assistant.dsh

import com.jarvis.assistant.provider.AskModeGuard
import com.jarvis.assistant.provider.AttachmentRef
import com.jarvis.assistant.provider.ChatMessage
import com.jarvis.assistant.provider.ChatRole
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.LiveToolStep
import com.jarvis.assistant.provider.ResolvedProvider
import com.jarvis.assistant.provider.TokenUsage
import com.jarvis.assistant.provider.WorkJournal
import com.jarvis.assistant.tools.SecretRedactor
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DshChatCallbacks(
    val onRequestSent: () -> Unit = {},
    val onActivity: (String) -> Unit = {},
    val onStep: (LiveToolStep) -> Unit = {},
    val onPartialText: (String) -> Unit = {},
    val onUsage: (TokenUsage) -> Unit = {}
)

data class DshChatResult(
    val text: String,
    val toolCalls: Int,
    val usage: TokenUsage?,
    /** Set when Jarvis stopped the run itself (time, step budget or stall) so the work so far is kept and can be continued. */
    val stoppedEarly: String? = null,
    /** Files DSH wrote or edited during this turn. */
    val touchedFiles: List<String> = emptyList(),
    val tier: DshTier = DshTier.STANDARD,
    val workdir: String? = null
)

/**
 * Coordinates DeepSeek Harness (`dsh --profile headless`) execution for ChatBox turns:
 * preserves Jarvis system prompt, custom rules, persona, conversation history, and work mode,
 * synchronizes provider config cleanly via [DshRunner], and streams stdout/stderr/tool steps live.
 */
class DshChatExecutor(
    private val runner: DshRunner,
    private val workdirProvider: (() -> String?)? = null,
    private val redactorProvider: (() -> SecretRedactor?)? = null,
    private val timeoutMs: Long? = null
) {
    suspend fun execute(
        provider: ResolvedProvider,
        mode: ChatWorkMode,
        systemPrompt: String,
        messages: List<ChatMessage>,
        attachmentRef: AttachmentRef? = null,
        resume: WorkJournal? = null,
        callbacks: DshChatCallbacks = DshChatCallbacks()
    ): DshChatResult {
        val (spec, secret) = DshProviderSyncMapper.prepare(provider)
        val redactor = redactorProvider?.invoke()
        val revealedForRedaction = secret?.takeIf { !it.isBlank }?.reveal()
        if (revealedForRedaction != null) redactor?.register(revealedForRedaction)

        val workdir = workdirProvider?.invoke()?.trim()?.takeIf { it.isNotEmpty() }
        val profile = DshTaskProfile.classify(messages.lastOrNull()?.text.orEmpty(), mode)
        val composedSystem = composeSystemPrompt(systemPrompt, workdir) + profile.directive
        val budgetMs = timeoutMs ?: profile.timeoutMs
        val taskPrompt = composeTaskPrompt(messages, attachmentRef, resume)

        val request = DshExecutionRequest(
            provider = spec,
            apiKey = secret,
            policy = DshRuntimePolicy.forWorkMode(mode),
            systemPrompt = composedSystem,
            taskPrompt = taskPrompt,
            workdir = workdir,
            // The soft watchdog below stops the run first so finished work is kept; this hard limit is only a backstop.
            timeoutMs = budgetMs + 60_000L,
            redactor = redactor
        )

        val sentNotified = AtomicBoolean(false)
        fun ensureSent() {
            if (sentNotified.compareAndSet(false, true)) callbacks.onRequestSent()
        }

        val liveAnswer = StringBuilder()
        val liveStderrErrors = StringBuilder()
        val textLock = Any()
        val stepCounter = AtomicInteger(0)
        val activeCalls = ConcurrentHashMap<String, CallRecord>()
        val lastEvent = AtomicLong(System.currentTimeMillis())
        val stopReason = AtomicReference<String?>(null)
        val touched = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        fun touch() { lastEvent.set(System.currentTimeMillis()) }

        val streamCallbacks = object : DshStreamCallbacks {
            override fun onSessionStarted(sessionId: String, cwd: String) {
                touch()
                ensureSent()
                val where = cwd.ifBlank { workdir ?: "Termux workspace" }
                callbacks.onActivity("DSH headless connected ($where)…")
            }

            override fun onActivity(message: String) {
                touch()
                ensureSent()
                callbacks.onActivity(message)
            }

            override fun onThinkingDelta(text: String) {
                touch()
                ensureSent()
                val preview = text.trim().lineSequence().lastOrNull().orEmpty().take(90)
                if (preview.isNotEmpty()) callbacks.onActivity("Thinking: $preview")
            }

            override fun onToolCallStarted(event: DshEvent.ToolCallStarted) {
                touch()
                ensureSent()
                val round = stepCounter.incrementAndGet()
                if (profile.tier != DshTier.SIMPLE || mode == ChatWorkMode.DEVELOP || mode == ChatWorkMode.DEBUG) {
                    if (round > profile.maxToolCalls) {
                        stopReason.compareAndSet(null, "I reached the step limit for this kind of task (${profile.maxToolCalls} tool calls) and stopped so it does not run forever.")
                    }
                }
                val target = event.target.ifBlank { event.toolName }
                activeCalls[event.callId] = CallRecord(event.toolName, target, round)
                callbacks.onActivity("Running ${event.toolName}: ${target.take(60)}…")
                callbacks.onStep(
                    LiveToolStep(
                        toolName = event.toolName,
                        target = target,
                        language = languageForTool(event.toolName, target),
                        codeOrOutput = event.rawInputSummary,
                        isWriting = true,
                        round = round,
                        maxRounds = profile.maxToolCalls
                    )
                )
            }

            override fun onToolCallResult(event: DshEvent.ToolCallResult) {
                touch()
                ensureSent()
                val rec = activeCalls.remove(event.callId)
                val toolName = rec?.toolName ?: "tool"
                val target = rec?.target ?: ""
                val round = rec?.round ?: stepCounter.get().coerceAtLeast(1)
                val failed = event.status.equals("error", ignoreCase = true)
                if (!failed && target.isNotBlank() && toolName in WRITE_TOOLS) touched.add(target)
                val body = buildString {
                    if (event.result.isNotBlank()) append(DshErrorMapper.redact(event.result, request))
                    if (!event.errorMessage.isNullOrBlank()) {
                        if (isNotEmpty()) append('\n')
                        append("Error: ").append(DshErrorMapper.redact(event.errorMessage, request))
                    }
                }
                callbacks.onStep(
                    LiveToolStep(
                        toolName = toolName,
                        target = target,
                        language = languageForTool(toolName, target),
                        codeOrOutput = body,
                        isWriting = false,
                        round = round,
                        maxRounds = profile.maxToolCalls,
                        failed = failed
                    )
                )
            }

            override fun onTextDelta(text: String) {
                touch()
                ensureSent()
                val snapshot = synchronized(textLock) {
                    liveAnswer.append(text)
                    liveAnswer.toString()
                }
                val visible = if (mode == ChatWorkMode.ASK) AskModeGuard.strip(snapshot) else snapshot
                if (visible.isNotBlank()) callbacks.onPartialText(visible)
            }

            override fun onStderr(line: String) {
                touch()
                val safe = DshErrorMapper.redact(line, request)
                if (safe.isBlank()) return
                if (isNoiseStderr(safe)) return
                callbacks.onActivity(safe.take(140))
                if (isDiagnosticErrorLine(safe)) {
                    val preview = synchronized(textLock) {
                        if (liveStderrErrors.length < 4096) {
                            if (liveStderrErrors.isNotEmpty()) liveStderrErrors.append('\n')
                            liveStderrErrors.append(safe)
                        }
                        if (liveAnswer.isEmpty()) "[DSH stderr] ${liveStderrErrors}" else null
                    }
                    if (!preview.isNullOrBlank()) callbacks.onPartialText(preview)
                }
            }

            override fun onUsage(usage: TokenUsage) {
                callbacks.onUsage(usage)
            }
        }

        ensureSent()
        val outcome: DshRunOutcome? = try {
            coroutineScope {
                val run = async { runner.run(request, streamCallbacks) }
                val watchdog = launch {
                    val started = System.currentTimeMillis()
                    while (isActive && run.isActive) {
                        delay(2_000L)
                        val now = System.currentTimeMillis()
                        val reason = stopReason.get() ?: when {
                            now - started > budgetMs ->
                                "I used the full ${budgetMs / 60_000L} minutes allowed for this kind of task and stopped here."
                            now - lastEvent.get() > profile.stallMs ->
                                "DeepSeek Harness stopped responding for ${profile.stallMs / 1000L} seconds, so I stopped it."
                            else -> null
                        }
                        if (reason != null) {
                            stopReason.compareAndSet(null, reason)
                            run.cancel(CancellationException("dsh-soft-stop"))
                            break
                        }
                    }
                }
                try {
                    run.await()
                } catch (e: CancellationException) {
                    if (stopReason.get() != null) null else throw e
                } finally {
                    watchdog.cancel()
                }
            }
        } finally {
            if (revealedForRedaction != null) redactor?.forget(revealedForRedaction)
        }

        val stopped = if (outcome == null) stopReason.get() else null
        val finalRaw = outcome?.finalText?.ifBlank { synchronized(textLock) { liveAnswer.toString() } }
            ?: synchronized(textLock) { liveAnswer.toString() }
        var finalClean = DshErrorMapper.redact(
            if (mode == ChatWorkMode.ASK) AskModeGuard.strip(finalRaw) else finalRaw,
            request
        )
        val files = touched.toList()
        if (finalClean.isBlank() && mode != ChatWorkMode.ASK) {
            // DSH did the work but never wrote a closing message: never show an empty answer.
            finalClean = fallbackSummary(files, stopped)
        }
        return DshChatResult(
            text = finalClean,
            toolCalls = outcome?.toolCalls ?: stepCounter.get(),
            usage = outcome?.usage,
            stoppedEarly = stopped,
            touchedFiles = files,
            tier = profile.tier,
            workdir = workdir
        )
    }

    internal fun fallbackSummary(files: List<String>, stopped: String?): String = buildString {
        if (stopped == null) append("Done. ") else append("I stopped before finishing. ")
        if (files.isNotEmpty()) {
            append("Files written: ")
            append(files.take(8).joinToString(", ") { it.substringAfterLast('/') })
            if (files.size > 8) append(" and ${files.size - 8} more")
            append(". ")
        }
    }.trim()

    internal fun composeSystemPrompt(baseSystemPrompt: String, workdir: String?): String = buildString {
        append(baseSystemPrompt.trim())
        if (!workdir.isNullOrBlank()) {
            append("\n\n[EXECUTION WORKSPACE]: ").append(workdir)
        }
    }

    internal fun composeTaskPrompt(
        messages: List<ChatMessage>,
        attachmentRef: AttachmentRef?,
        resume: WorkJournal?
    ): String {
        val history = if (messages.size > 1) messages.dropLast(1) else emptyList()
        val currentUser = messages.lastOrNull()?.text.orEmpty()
        return buildString {
            if (history.isNotEmpty()) {
                append("<conversation_context>\n")
                for (m in history) {
                    val role = if (m.role == ChatRole.USER) "User" else "Assistant"
                    append("[").append(role).append("]: ").append(m.text.trim()).append("\n\n")
                }
                append("</conversation_context>\n\n")
            }
            if (attachmentRef != null) {
                append("<attachment name=\"").append(attachmentRef.name)
                    .append("\" mime=\"").append(attachmentRef.mimeType)
                    .append("\" path=\"").append(attachmentRef.path).append("\" />\n\n")
            }
            if (resume != null && history.isEmpty() && !currentUser.contains("Already completed")) {
                append("Resume previous unfinished task cleanly.\n\n")
            }
            append(currentUser)
        }.trim()
    }

    private fun languageForTool(toolName: String, target: String): String = when {
        toolName == "bash" -> "bash"
        target.endsWith(".kt") -> "kotlin"
        target.endsWith(".ts") -> "ts"
        target.endsWith(".js") -> "js"
        target.endsWith(".py") -> "python"
        target.endsWith(".json") -> "json"
        target.endsWith(".yml") || target.endsWith(".yaml") -> "yaml"
        target.endsWith(".html") -> "html"
        else -> "text"
    }

    private fun isNoiseStderr(line: String): Boolean {
        val l = line.lowercase()
        return l.contains("pending (waiting for service:") ||
            l.startsWith("dsh: warning: 3 entries did not activate")
    }

    private fun isDiagnosticErrorLine(line: String): Boolean {
        val l = line.lowercase()
        return l.startsWith("dsh:") || l.contains("error") || l.contains("failed") || l.contains("exception") || l.contains("denied")
    }

    private companion object {
        val WRITE_TOOLS = setOf("write", "edit", "write_file", "append_file", "edit_file", "create_file", "multi_edit")
    }

    private data class CallRecord(val toolName: String, val target: String, val round: Int)
}

/** Alias helper kept in its own small object so [DshProviderSyncMapper] validates cleanly from tests or engine. */
object DshProviderSyncMapper {
    fun prepare(provider: ResolvedProvider) = DshProviderSpec.fromResolved(provider)
}
