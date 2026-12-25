package com.jarvis.assistant.agent

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

private fun JsonObject.text(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()

class AgentStatusTool(private val manager: AgentManager) : Tool {
    override val spec = ToolSpec(
        "agent_status",
        "See background agents and read their reports. Give an id for one report, or nothing to list them all.",
        listOf(ToolParam("id", description = "Agent run id")), Risk.READ, "agent"
    )

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val id = args.text("id")
        if (id.isEmpty()) {
            val lines = manager.list().take(20).joinToString("\n") { "${it.id} ${it.agent} ${it.status}: ${it.task.take(80)}" }
            return ToolResult.Ok(lines.ifEmpty { "No agents have run yet." })
        }
        val run = manager.get(id) ?: return ToolResult.Error("There is no agent run $id.")
        return ToolResult.Ok("${run.agent} ${run.status}\n" + run.report.ifEmpty { run.activity.ifEmpty { "Still working." } })
    }
}

class AgentStopTool(private val manager: AgentManager) : Tool {
    override val spec = ToolSpec(
        "agent_stop", "Stop a running agent.",
        listOf(ToolParam("id", required = true, description = "Agent run id")), Risk.READ, "agent"
    )

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult =
        if (manager.stop(args.text("id"))) ToolResult.Ok("Stopped.") else ToolResult.Error("No running agent has that id.")
}

/** Continues a finished agent: the same kind of agent starts again with its earlier task and report in front of it. */
class AgentSendTool(private val manager: AgentManager, private val resolve: (String) -> Tool?) : Tool {
    override val spec = ToolSpec(
        "agent_send", "Send a follow-up to an agent that has finished. It is given its earlier task and report.",
        listOf(
            ToolParam("id", required = true, description = "Agent run id"),
            ToolParam("message", required = true, description = "What to do next")
        ),
        Risk.WRITE, "agent"
    )

    override val timeoutMs: Long = 1_290_000L

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val old = manager.get(args.text("id")) ?: return ToolResult.Error("There is no agent run with that id.")
        if (old.status == AgentStatus.RUNNING) return ToolResult.Error("That agent is still running.")
        val message = args.text("message")
        if (message.isEmpty()) return ToolResult.Error("message is required.")
        val tool = resolve(old.agent) ?: return ToolResult.Error("The agent ${old.agent} no longer exists.")
        val next = JsonObject().apply {
            addProperty("task", "Your earlier task:\n${old.task.take(1_500)}\n\nYour earlier report:\n${old.report.take(6_000)}\n\nFollow-up:\n$message")
            if (old.claims.isNotEmpty()) add("files", com.google.gson.JsonArray().also { a -> old.claims.forEach(a::add) })
        }
        return tool.run(next, ctx)
    }
}
