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

/** One kind of helper agent: what it is called, what it may touch, and how it is told to behave. */
data class AgentRole(
    val toolName: String,
    val description: String,
    val risk: Risk,
    val allowed: Set<String>,
    val system: String,
    val taskHelp: String,
    val resultNote: String = ""
)

object AgentRoles {
    private val READ_ONLY = setOf(
        "read_file", "list_files", "search_files", "web_search", "web_fetch", "search_document", "read_document",
        "github_read_file", "github_list_files", "github_search_code", "github_repo_info", "github_list_repos", "memory_search"
    )
    private val WRITERS = setOf("write_file", "edit_file", "append_file", "make_directory", "todo_write")

    val EXPLORE = AgentRole(
        "agent_explore",
        "Hand a research job to a helper agent that reads files and searches the web in its own clean context, then returns a short report. " +
            "Use it for wide searches (find every place something is used, understand a big project, compare sources) so your own context stays small. " +
            "Several can run at the same time: call it more than once in one turn for independent questions. It cannot change anything.",
        Risk.READ, READ_ONLY,
        "You are a read-only research helper agent. Investigate the task with the tools you have, then reply with a short factual report. " +
            "Never claim you changed anything. Reply in the language of the task.",
        "What to find out, with all the context the helper needs and what the report must contain."
    )

    val REVIEW = AgentRole(
        "agent_review",
        "Hand finished work to an independent reviewer agent that did not write it. It reads the real files, checks them against the request, " +
            "and returns PASS or a list of concrete problems with file and line. Use it after building or changing something non-trivial, before you tell the user it is done. " +
            "It cannot change anything.",
        Risk.READ, READ_ONLY,
        "You are a strict, independent reviewer. You did not write this work. Read the actual files, never trust claims about them. " +
            "Check them against the original request: missing pieces, bugs, broken links or imports, placeholder text, unfinished code. " +
            "Start your reply with PASS or FAIL. For FAIL, list each problem with the file, the line or snippet, and the fix. Do not praise. Do not change anything.",
        "The original request, which files or folders were produced, and what must be true for the work to be correct."
    )

    val WORKER = AgentRole(
        "agent_worker",
        "Hand one well-defined, self-contained piece of work (for example: write these files, apply this change across several files) to a worker agent " +
            "that can read, create and edit files but cannot run programs or start other agents. Give it exact file paths and exact requirements. " +
            "Check its work afterwards with agent_review or by reading the files.",
        Risk.WRITE, READ_ONLY + WRITERS,
        "You are a focused worker agent. Do exactly the task given, nothing more. Read a file before you edit it, write complete files with no placeholders, " +
            "and read back what you wrote. Reply with a short list of the files you created or changed and anything you could not finish.",
        "The exact files to create or change and the exact requirements. The worker knows nothing you have not written here.",
        "The worker has finished. Do not trust its report: read the files or use agent_review before telling the user it is done."
    )

    val ALL = listOf(EXPLORE, REVIEW, WORKER)
}

/**
 * Claude Code's Task agents. The main agent hands a job to a fresh helper with its own context and a restricted set of tools,
 * so a big search or a side job never fills the main conversation, and no helper can start more helpers.
 */
class SubAgentTool(
    private val role: AgentRole,
    private val runner: suspend (prompt: String, onActivity: (String) -> Unit) -> String
) : Tool {

    override val spec = ToolSpec(
        role.toolName, role.description,
        listOf(ToolParam("task", required = true, description = role.taskHelp)),
        role.risk, "agent"
    )

    override val timeoutMs: Long? = 600_000L

    override fun describe(args: JsonObject) = "Helper agent: " + (args.get("task")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().take(80))

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val task = args.get("task")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (task.isEmpty()) return ToolResult.Error("task is required.")
        val prompt = "$task\n\nReply with a concise report (under 300 words): what you found or did, exact file paths or links, and anything you could not do. No guesses."
        val report = runner(prompt) { ctx.progress(it) }.trim()
        val body = if (report.isEmpty()) "The helper agent finished but returned no report." else report
        return ToolResult.Ok(if (role.resultNote.isEmpty()) body else body + "\n\n" + role.resultNote)
    }

    companion object {
        val READ_ONLY: Set<String> get() = AgentRoles.EXPLORE.allowed
        val SYSTEM: String get() = AgentRoles.EXPLORE.system
    }
}
