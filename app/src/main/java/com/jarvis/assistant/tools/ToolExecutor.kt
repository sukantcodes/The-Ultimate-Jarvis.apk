package com.jarvis.assistant.tools

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs a tool call requested by any AI provider (custom API or Gemini). The provider only asks; this class
 * validates, applies the permission policy, runs the tool, redacts secrets and writes the audit log. A call whose
 * id was already executed returns its first result instead of running twice.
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
    private val done = ConcurrentHashMap<String, ToolResult>()
    @Volatile var onProgress: (String) -> Unit = {}
    @Volatile var cancelled: Boolean = false

    suspend fun execute(call: ToolCall, timeoutMs: Long = defaultTimeoutMs): ToolResult {
        done[call.id]?.let { return it }
        val result = run(call, timeoutMs)
        // Only remember real outcomes: a denied call can be asked again and approved.
        if (result !is ToolResult.Denied) done[call.id] = result
        return result
    }

    private suspend fun run(raw: ToolCall, timeoutMs: Long): ToolResult {
        // Weak models mangle names and arguments; fix them toward what the registered tool declares before anything else.
        val call = com.jarvis.assistant.agent.ToolCallRepair.repair(raw, registry.specs())
        val tool = registry.get(call.name)
            ?: return ToolResult.Error(
                "There is no tool named \"${call.name}\". Closest tools: " +
                    com.jarvis.assistant.agent.ToolCallRepair.suggestions(call.name, registry.specs().map { it.name }).joinToString(", ") + "."
            ).also { audit.record(call.name, call.source, Risk.READ, "n/a", "unknown tool", "error") }
        val spec = tool.spec
        val missing = spec.params.filter { it.required && !call.args.has(it.name) }.map { it.name }
        if (missing.isNotEmpty()) return ToolResult.Error("Missing required argument(s): ${missing.joinToString()}.")
        val ctx = object : ToolContext {
            override val workspace: Workspace = this@ToolExecutor.workspace
            override fun progress(message: String) = onProgress(redactor.redact(message))
            override val cancelled: Boolean get() = this@ToolExecutor.cancelled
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

        val result = try {
            withTimeout(tool.timeoutMs ?: timeoutMs) { tool.run(call.args, ctx) }
        } catch (e: TimeoutCancellationException) {
            ToolResult.Error("The tool took longer than ${timeoutMs / 1000} seconds and was stopped.")
        } catch (e: CancellationException) {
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
        audit.record(spec.name, call.source, effectiveRisk, decision, summary, if (safe.isOk) "ok" else safe.text)
        if (safe is ToolResult.Error) com.jarvis.assistant.selfimprove.SelfImproveObserver.onToolError(spec.name, safe.message)
        return safe
    }

    private fun deny(call: ToolCall, risk: Risk, summary: String, reason: String): ToolResult {
        audit.record(call.name, call.source, risk, "denied", summary, reason)
        return ToolResult.Denied(reason)
    }

    companion object { const val MAX_OUTPUT = 60_000 }
}
