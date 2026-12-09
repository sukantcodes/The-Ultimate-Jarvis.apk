package com.jarvis.assistant.agent

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/** A backend that offers only some tools. A sub-agent gets one of these, so it can never write, run or spawn more agents. */
class RestrictedBackend(private val inner: ToolBackend, private val allowed: Set<String>) : ToolBackend {
    override fun specs(): List<ToolSpec> = inner.specs().filter { it.name in allowed }
    override suspend fun execute(call: ToolCall): ToolResult =
        if (call.name in allowed) inner.execute(call)
        else ToolResult.Denied("This helper agent can only read and search. It cannot use ${call.name}.")
}

/**
 * Claude Code's Task / Explore agent. The main agent hands a research job to a fresh helper with its own context,
 * so a big search never fills the main conversation. The helper reads and searches only and returns a short report.
 */
class SubAgentTool(private val runner: suspend (prompt: String, onActivity: (String) -> Unit) -> String) : Tool {

    override val spec = ToolSpec(
        "agent_explore",
        "Hand a research job to a helper agent that reads files and searches the web in its own clean context, then returns a short report. " +
            "Use it for wide searches (find every place something is used, understand a big project, compare sources) so your own context stays small. " +
            "The helper cannot change anything. Give it a complete, self-contained task: it knows nothing you have not told it.",
        listOf(ToolParam("task", required = true, description = "What to find out, with all the context the helper needs and what the report must contain.")),
        Risk.READ,
        "agent"
    )

    override val timeoutMs: Long? = 600_000L

    override fun describe(args: JsonObject) = "Helper agent: " + (args.get("task")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().take(80))

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val task = args.get("task")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (task.isEmpty()) return ToolResult.Error("task is required.")
        val prompt = "$task\n\nReply with a concise report (under 300 words): what you found, exact file paths or links, and anything you could not find. No guesses."
        val report = runner(prompt) { ctx.progress(it) }.trim()
        return ToolResult.Ok(if (report.isEmpty()) "The helper agent finished but returned no report." else report)
    }

    companion object {
        val READ_ONLY: Set<String> = setOf(
            "read_file", "list_files", "search_files", "web_search", "web_fetch", "search_document", "read_document",
            "github_read_file", "github_list_files", "github_search_code", "github_repo_info", "github_list_repos", "memory_search"
        )
        const val SYSTEM: String = "You are a read-only research helper agent. Investigate the task with the tools you have, then reply with a short factual report. " +
            "Never claim you changed anything. Reply in the language of the task."
    }
}
