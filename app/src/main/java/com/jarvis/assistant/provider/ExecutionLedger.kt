package com.jarvis.assistant.provider

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolResult
import java.security.MessageDigest

/** Honest execution lifecycle state required across JARVIS workflows (Section 13). */
enum class OpStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    RETRYING,
    SKIPPED
}

data class OperationRecord(
    val opKey: String,
    val toolName: String,
    val target: String,
    val status: OpStatus,
    val attempts: Int,
    val mutationEpoch: Long,
    val consequential: Boolean,
    val cachedOutput: String? = null,
    val cachedArtifacts: List<ToolArtifact> = emptyList(),
    val lastError: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

sealed class PreExecutionDecision {
    /** Proceed to execute the operation now. */
    data class Execute(val opKey: String, val attempt: Int, val status: OpStatus) : PreExecutionDecision()

    /** Operation already completed validly in the current unmodified state; reuse its result. */
    data class ReuseCached(val record: OperationRecord, val message: String) : PreExecutionDecision()

    /** Operation is blocked from blind retry (e.g., consequential side effect or retry cap exceeded). */
    data class BlockRepeat(val record: OperationRecord, val reason: String) : PreExecutionDecision()
}

/**
 * Task-level idempotency, state tracking, cached-result reuse, and bounded recovery ledger
 * shared across ToolChatLoop, PromptEngineer execution, and multi-step JARVIS workflows.
 *
 * Prevents:
 *  - Repeating already-succeeded checks, scans, preview launches, or file writes when state hasn't changed.
 *  - Blindly re-running consequential actions (sends, deletes, purchases, submissions) after failure.
 *  - Fabricating progress states: emits genuine PENDING -> RUNNING -> RETRYING/COMPLETED/FAILED/SKIPPED transitions.
 */
class ExecutionLedger(
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val records = LinkedHashMap<String, OperationRecord>()
    private val artifactsByPath = LinkedHashMap<String, ToolArtifact>()
    private var mutationEpoch: Long = 0L

    fun currentEpoch(): Long = synchronized(lock) { mutationEpoch }

    fun snapshotRecords(): List<OperationRecord> = synchronized(lock) { records.values.toList() }

    fun reusableArtifacts(): List<ToolArtifact> = synchronized(lock) { artifactsByPath.values.toList() }

    fun countsByStatus(): Map<OpStatus, Int> = synchronized(lock) {
        OpStatus.entries.associateWith { st -> records.values.count { it.status == st } }
    }

    /** Computes deterministic SHA-256 key independent of JSON field insertion ordering. */
    fun computeOpKey(toolName: String, args: JsonObject): String {
        val canonical = canonicalJson(args)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$toolName|$canonical".toByteArray(Charsets.UTF_8))
        return toolName + ":" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    /**
     * Checks whether a tool call should execute, reuse an existing valid completed output,
     * or refuse an unsafe/pointless repeat.
     */
    fun beforeExecute(toolName: String, args: JsonObject, targetLabel: String = ""): PreExecutionDecision = synchronized(lock) {
        val opKey = computeOpKey(toolName, args)
        val target = targetLabel.ifBlank { extractTarget(toolName, args) }
        val consequential = toolName in CONSEQUENTIAL_TOOLS
        val readOnlyOrIdempotent = toolName in READ_OR_IDEMPOTENT_TOOLS
        val existing = records[opKey]

        if (existing != null) {
            // 1. If already COMPLETED and state hasn't mutated for cacheable/consequential steps, reuse it.
            val stateUnchanged = existing.mutationEpoch == mutationEpoch
            val canReuse = existing.status == OpStatus.COMPLETED && existing.cachedOutput != null && (
                consequential || readOnlyOrIdempotent || toolName in SAFE_IDEMPOTENT_SETUP_TOOLS || stateUnchanged
            )
            if (canReuse && toolName !in NEVER_CACHE_TOOLS) {
                val skippedRecord = existing.copy(status = OpStatus.SKIPPED, updatedAtMs = clock())
                records[opKey] = skippedRecord
                return@synchronized PreExecutionDecision.ReuseCached(
                    record = skippedRecord,
                    message = buildString {
                        append("[Reused verified result — skipped duplicate ")
                        append(toolName)
                        if (target.isNotBlank()) append(" on ").append(target)
                        append("]\n")
                        append(existing.cachedOutput.orEmpty())
                    }
                )
            }

            // 2. If a consequential action FAILED earlier, NEVER silently blind-retry with identical args.
            if (consequential && existing.status == OpStatus.FAILED) {
                return@synchronized PreExecutionDecision.BlockRepeat(
                    record = existing,
                    reason = "Safety guard: '$toolName' on '$target' previously failed (${existing.lastError ?: "error"}). Inspect the actual state or adjust parameters instead of blindly repeating a consequential action."
                )
            }

            // 3. Enforce bounded retries when the exact same failing call repeats without state change.
            if (existing.status == OpStatus.FAILED && existing.attempts >= MAX_SAME_OP_FAILURES && existing.mutationEpoch == mutationEpoch) {
                return@synchronized PreExecutionDecision.BlockRepeat(
                    record = existing,
                    reason = "Stopping duplicate retry: '$toolName' failed ${existing.attempts} times with unchanged inputs (${existing.lastError ?: "unknown error"}). Diagnose the root cause or switch strategy."
                )
            }
        }

        val nextAttempt = (existing?.attempts ?: 0) + 1
        val nextStatus = if (existing?.status == OpStatus.FAILED) OpStatus.RETRYING else OpStatus.RUNNING
        records[opKey] = OperationRecord(
            opKey = opKey,
            toolName = toolName,
            target = target,
            status = nextStatus,
            attempts = nextAttempt,
            mutationEpoch = mutationEpoch,
            consequential = consequential,
            cachedOutput = existing?.cachedOutput,
            cachedArtifacts = existing?.cachedArtifacts.orEmpty(),
            lastError = existing?.lastError,
            updatedAtMs = clock()
        )
        PreExecutionDecision.Execute(opKey, nextAttempt, nextStatus)
    }

    fun recordOutcome(opKey: String, toolName: String, targetLabel: String, result: ToolResult) = synchronized(lock) {
        val current = records[opKey]
        val consequential = toolName in CONSEQUENTIAL_TOOLS
        when (result) {
            is ToolResult.Ok -> {
                if (toolName in STATE_MUTATING_TOOLS) {
                    mutationEpoch++
                }
                result.artifacts.forEach { artifactsByPath[it.path] = it }
                records[opKey] = (current ?: OperationRecord(
                    opKey = opKey,
                    toolName = toolName,
                    target = targetLabel,
                    status = OpStatus.COMPLETED,
                    attempts = 1,
                    mutationEpoch = mutationEpoch,
                    consequential = consequential
                )).copy(
                    status = OpStatus.COMPLETED,
                    mutationEpoch = mutationEpoch,
                    cachedOutput = result.output,
                    cachedArtifacts = result.artifacts,
                    lastError = null,
                    updatedAtMs = clock()
                )
            }
            is ToolResult.Error -> {
                records[opKey] = (current ?: OperationRecord(
                    opKey = opKey,
                    toolName = toolName,
                    target = targetLabel,
                    status = OpStatus.FAILED,
                    attempts = 1,
                    mutationEpoch = mutationEpoch,
                    consequential = consequential
                )).copy(
                    status = OpStatus.FAILED,
                    lastError = result.message.take(280),
                    updatedAtMs = clock()
                )
            }
            is ToolResult.Denied -> {
                records[opKey] = (current ?: OperationRecord(
                    opKey = opKey,
                    toolName = toolName,
                    target = targetLabel,
                    status = OpStatus.FAILED,
                    attempts = 1,
                    mutationEpoch = mutationEpoch,
                    consequential = consequential
                )).copy(
                    status = OpStatus.FAILED,
                    lastError = "Denied: ${result.reason.take(220)}",
                    updatedAtMs = clock()
                )
            }
        }
    }

    /** Formats a compact honest summary of executed/reused/failed operations. */
    fun formatAuditSummary(): String = synchronized(lock) {
        if (records.isEmpty()) return ""
        val done = records.values.filter { it.status == OpStatus.COMPLETED || it.status == OpStatus.SKIPPED }
        val failed = records.values.filter { it.status == OpStatus.FAILED }
        buildString {
            append("[EXECUTION LEDGER] Completed/Reused: ").append(done.size)
            append(" | Failed: ").append(failed.size)
            if (failed.isNotEmpty()) {
                append("\nUnresolved failures:\n")
                failed.take(6).forEach { append("- ").append(it.toolName).append("(").append(it.target).append("): ").append(it.lastError ?: "failed").append('\n') }
            }
        }.trim()
    }

    companion object {
        const val MAX_SAME_OP_FAILURES = 2

        /** Tools whose execution has external/irreversible side effects (no blind replay). */
        val CONSEQUENTIAL_TOOLS = setOf(
            "delete_path", "move_path", "reply_to_email", "send_whatsapp_message",
            "uf_apply_organize", "uf_prepare_whatsapp_share", "browser_submit",
            "github_push_file", "create_archive"
        )

        /** Tools that mutate local workspace/storage files and invalidate prior read/check caches. */
        val STATE_MUTATING_TOOLS = setOf(
            "write_file", "edit_file", "append_file", "delete_path", "move_path",
            "make_directory", "create_document", "create_presentation",
            "project_create", "terminal_run", "uf_apply_organize"
        )

        /** Read-only/check/lookup tools safe to reuse whenever [mutationEpoch] hasn't changed. */
        val READ_OR_IDEMPOTENT_TOOLS = setOf(
            "list_files", "read_file", "search_files", "read_document", "search_document",
            "compare_documents", "inspect_archive", "project_check", "project_validate_browser",
            "inspect_3d_model", "web_search", "web_fetch", "web_citations", "uf_search_files",
            "uf_find_duplicates", "uf_storage_analysis", "browser_inspect", "browser_read_page", "browser_screenshot"
        )

        /** Setup/start operations that remain valid across minor edits once active. */
        val SAFE_IDEMPOTENT_SETUP_TOOLS = setOf(
            "preview_start", "port_forward_start", "creation_skill_select"
        )

        /** Dynamic/live tools that must never return stale cached outputs even at same epoch. */
        val NEVER_CACHE_TOOLS = setOf(
            "terminal_run", "device_status", "task_status", "chat_history", "browser_action"
        )

        /** Computes exponential backoff in ms for safe transient retries. */
        fun backoffMs(attempt: Int, baseMs: Long = 800L, capMs: Long = 10_000L): Long =
            (baseMs shl (attempt - 1).coerceIn(0, 6)).coerceAtMost(capMs)

        private fun extractTarget(toolName: String, args: JsonObject): String {
            return args.get("path")?.takeIf { it.isJsonPrimitive }?.asString
                ?: args.get("name")?.takeIf { it.isJsonPrimitive }?.asString
                ?: args.get("url")?.takeIf { it.isJsonPrimitive }?.asString
                ?: args.get("query")?.takeIf { it.isJsonPrimitive }?.asString
                ?: args.get("command")?.takeIf { it.isJsonPrimitive }?.asString
                ?: toolName
        }

        internal fun canonicalJson(el: JsonElement): String = when {
            el.isJsonNull -> "null"
            el.isJsonPrimitive -> el.toString()
            el.isJsonArray -> el.asJsonArray.joinToString(",", "[", "]") { canonicalJson(it) }
            el.isJsonObject -> el.asJsonObject.entrySet()
                .sortedBy { it.key }
                .joinToString(",", "{", "}") { "\"${it.key}\":${canonicalJson(it.value)}" }
            else -> el.toString()
        }
    }
}
