package com.jarvis.assistant.tools

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs a tool call requested by any AI provider (custom API or Gemini). The provider only asks; this class
 * validates, applies the permission policy, runs the tool, redacts secrets and writes the audit log. An exact
 * repeat of a call (same source, id, tool and arguments) returns its first result instead of running twice;
 * a reused id with different arguments is a different call and always runs.
 */
class ToolExecutor(
    private val registry: ToolRegistry,
    private val policy: PermissionPolicy,
    private val audit: AuditLog,
    private val confirmer: () -> Confirmer,
    private val redactor: SecretRedactor,
    private val workspace: Workspace,
    private val defaultTimeoutMs: Long = 120_000L
) {
    // Bounded, access-ordered: providers reuse ids like "call_0"/"fallback_1" across turns, so the key must
    // carry the full call identity, and the cache must never grow without limit.
    private val done = object : LinkedHashMap<String, ToolResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ToolResult>) = size > MAX_CACHED_RESULTS
    }
    @Volatile var onProgress: (String) -> Unit = {}
    /**
     * Bumped by the engine on Stop/watchdog pause. Each call captures the generation it started in, so a
     * later turn can never un-cancel a blocking tool from an earlier, stopped turn.
     */
    @Volatile var cancelGeneration: Long = 0L
        private set
    fun requestCancel() { cancelGeneration++ }

    /** Clears per-turn dedup entries when a brand-new user turn begins (D11). */
    fun clearTurnCache() {
        synchronized(done) { done.clear() }
    }

    private fun cacheKey(call: ToolCall): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${call.source}\u0000${call.id}\u0000${call.name}\u0000${call.args}".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    suspend fun execute(rawCall: ToolCall, timeoutMs: Long = defaultTimeoutMs): ToolResult {
        // Repair/normalise ONCE, at entry, before the cache key and every guard: an alias such as
        // "rm" must be seen as delete_path by dedup, permissions and audit alike, never bypass them.
        val call = com.jarvis.assistant.agent.ToolCallRepair.repair(rawCall, registry.specs())
        val key = cacheKey(call)
        synchronized(done) { done[key] }?.let { return it }
        val result = run(call, timeoutMs)
        // Only cache successful outcomes (D11): errors & denials must be retriable and never stick permanently.
        // Agent status changes over time, so it is never served from the cache.
        if (result is ToolResult.Ok && call.name != "agent_status") synchronized(done) { done[key] = result }
        return result
    }

    private suspend fun run(call: ToolCall, timeoutMs: Long): ToolResult {
        // [call] is already repaired by execute(); do not repair again here.
        val tool = registry.get(call.name)
            ?: return ToolResult.Error(
                "There is no tool named \"${call.name}\". Closest tools: " +
                    com.jarvis.assistant.agent.ToolCallRepair.suggestions(call.name, registry.specs().map { it.name }).joinToString(", ") + "."
            ).also { audit.record(call.name, call.source, Risk.READ, "n/a", "unknown tool", "error") }
        val spec = tool.spec
        // Full type/enum/null/range validation: a wrong-typed value is reported to the model so it
        // can correct the call, never silently coerced into a different value and executed.
        val problems = com.jarvis.assistant.agent.ToolCallRepair.validate(spec, call.args)
        if (problems.isNotEmpty()) {
            return ToolResult.Error("Invalid call to ${spec.name}: ${problems.joinToString("; ")}. Fix the arguments and call again; nothing was executed.")
                .also { audit.record(spec.name, call.source, spec.risk, "n/a", "invalid arguments", "error") }
        }
        // Per-call flag: a timeout marks only this call cancelled; Stop bumps the generation for all live calls.
        val callCancelled = AtomicBoolean(false)
        val startGeneration = cancelGeneration
        val ctx = object : ToolContext {
            override val workspace: Workspace = this@ToolExecutor.workspace
            override fun progress(message: String) = onProgress(redactor.redact(message))
            override val cancelled: Boolean
                get() = this@ToolExecutor.cancelGeneration != startGeneration || callCancelled.get()
        }
        val summary = try { tool.describe(call.args) } catch (e: Exception) { spec.description }
        val destructive = try { tool.isDestructive(call.args, ctx) } catch (e: Exception) { true }
        val effectiveRisk = if (destructive) Risk.DESTRUCTIVE else spec.risk
        com.jarvis.assistant.agent.ToolHooks.runPre(call)?.let { return deny(call, effectiveRisk, summary, it) }
        if (!policy.isInternetAllowed() && (spec.risk == Risk.NETWORK || spec.group in PermissionPolicy.INTERNET_GROUPS)) {
            return deny(call, effectiveRisk, summary, "Internet access for tools is switched off. Turn it on from the ChatBox + menu, under Workspace tools.")
        }
        val autoApprove = policy.isAutoApproveAll()
        val mode = if (autoApprove) Mode.ALLOW else policy.modeFor(effectiveRisk, spec.group)

        val decision: String = when {
            autoApprove -> "allowed (auto-approved all)"
            mode == Mode.DENY -> return deny(call, effectiveRisk, summary, "This kind of action is switched off in Permissions.")
            mode == Mode.ASK && !(
                (policy.hasSessionGrant(spec.name) || policy.hasTaskGrant(call.source)) && !destructive
            ) -> {
                val d = confirmer().confirm(ConfirmRequest(spec.name, spec.group, effectiveRisk, redactor.redact(summary), destructive, call.source))
                when (d) {
                    Decision.DENY -> return deny(call, effectiveRisk, summary, "You declined this action.")
                    Decision.ALLOW_SESSION -> {
                        if (!destructive) {
                            policy.grantForSession(spec.name)
                            policy.grantForTask(call.source)
                        }
                        "allowed (session)"
                    }
                    Decision.ALLOW_TASK -> {
                        if (!destructive) policy.grantForTask(call.source)
                        "allowed (task)"
                    }
                    Decision.ALLOW_ONCE -> "allowed (once)"
                }
            }
            mode == Mode.ASK -> "allowed (session or task grant)"
            else -> "allowed (policy)"
        }

        if (ctx.cancelled) return deny(call, effectiveRisk, summary, "Stopped before this action ran.")
        val actionStartMs = System.currentTimeMillis()
        com.jarvis.assistant.comm.control.JarvisControlEngine.onActionStart(
            call.id, spec.name, call.source, redactor.redact(summary), startedAtMs = actionStartMs
        )
        val effectiveTimeoutMs = tool.timeoutMs ?: timeoutMs
        val result = try {
            // Tools do file/network/process work: never on the caller's (Main) thread, or the UI freezes
            // and even the Stop button cannot be processed. Confirmation above stays on the caller thread.
            withTimeout(effectiveTimeoutMs) {
                withContext(Dispatchers.IO) { tool.run(call.args, ctx) }
            }
        } catch (e: TimeoutCancellationException) {
            callCancelled.set(true)
            ToolResult.Error("The tool took longer than ${effectiveTimeoutMs / 1000} seconds and was stopped.")
        } catch (e: CancellationException) {
            com.jarvis.assistant.comm.control.JarvisControlEngine.onActionFinish(
                call.id, spec.name, call.source, redactor.redact(summary), ToolResult.Denied("Stopped before completion."), actionStartMs
            )
            throw e
        } catch (e: Workspace.PathRejected) {
            ToolResult.Error(e.message ?: "That path is not allowed.")
        } catch (e: Exception) {
            ToolResult.Error("${e.javaClass.simpleName}: ${e.message.orEmpty()}")
        }
        val hooked = com.jarvis.assistant.agent.ToolHooks.runPost(call, result)
        val safe = when (hooked) {
            is ToolResult.Ok -> hooked.copy(output = redactor.redact(hooked.output).take(MAX_OUTPUT))
            is ToolResult.Error -> hooked.copy(message = redactor.redact(hooked.message).take(MAX_OUTPUT))
            is ToolResult.Denied -> hooked
        }
        com.jarvis.assistant.comm.control.JarvisControlEngine.onActionFinish(
            call.id, spec.name, call.source, redactor.redact(summary), safe, actionStartMs
        )
        audit.record(spec.name, call.source, effectiveRisk, decision, summary, if (safe.isOk) "ok" else safe.text)
        if (safe is ToolResult.Error) com.jarvis.assistant.selfimprove.SelfImproveObserver.onToolError(spec.name, safe.message)
        return safe
    }

    private fun deny(call: ToolCall, risk: Risk, summary: String, reason: String): ToolResult {
        audit.record(call.name, call.source, risk, "denied", summary, reason)
        return ToolResult.Denied(reason)
    }

    companion object { const val MAX_OUTPUT = 60_000; const val MAX_CACHED_RESULTS = 128 }
}
