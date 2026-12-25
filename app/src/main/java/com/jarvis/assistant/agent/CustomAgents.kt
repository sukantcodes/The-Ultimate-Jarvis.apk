package com.jarvis.assistant.agent

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import java.io.File

/** An agent the user wrote as a Markdown file, in the same shape Claude Code uses. */
data class AgentDefinition(
    val name: String,
    val description: String,
    val tools: Set<String>,
    val model: String?,
    val maxTurns: Int,
    val prompt: String,
    val memory: Boolean = false
) {
    val writes: Boolean get() = tools.any { it in RestrictedBackend.WRITE_TOOLS }

    fun role(toolName: String) = AgentRole(
        toolName, description, if (writes) Risk.WRITE else Risk.READ, tools, prompt,
        "The task.", maxRounds = maxTurns, budgetMs = 600_000L, scoped = writes
    )
}

object AgentFiles {
    private val NAME = Regex("[a-z][a-z0-9-]{1,30}")
    private const val MAX_FILES = 20
    private const val MAX_BYTES = 16_000L
    private const val DEFAULT_TURNS = 24

    /** The most any file can grant: no programs, deleting, or starting other agents. */
    private val CEILING: Set<String> get() = AgentRoles.WORKER.allowed

    fun parse(text: String): AgentDefinition? {
        val lines = text.replace("\r\n", "\n").trimStart('\uFEFF').split('\n')
        if (lines.firstOrNull()?.trim() != "---") return null
        val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
        if (end < 0) return null
        val fields = lines.subList(1, end + 1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) null else line.take(colon).trim() to line.drop(colon + 1).trim().removeSurrounding("\"")
        }.toMap()
        val name = fields["name"].orEmpty()
        val description = fields["description"].orEmpty().take(300)
        val prompt = lines.drop(end + 2).joinToString("\n").trim()
        if (!NAME.matches(name) || description.isEmpty() || prompt.isEmpty()) return null
        val asked = fields["tools"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val tools = asked?.filter { it in CEILING }?.toSet() ?: AgentRoles.EXPLORE.allowed
        if (tools.isEmpty()) return null
        val model = fields["model"]?.takeIf { it.isNotEmpty() && it != "inherit" }
        val turns = fields["maxTurns"]?.toIntOrNull()?.coerceIn(1, 60) ?: DEFAULT_TURNS
        return AgentDefinition(name, description, tools, model, turns, prompt, fields["memory"] == "true")
    }

    fun load(dir: File): List<AgentDefinition> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".md") && f.length() <= MAX_BYTES }
            ?.sortedBy { it.name }
            ?.mapNotNull { runCatching { parse(it.readText()) }.getOrNull() }
            ?.distinctBy { it.name }
            ?.take(MAX_FILES)
            .orEmpty()
}

/**
 * Runs a user-defined agent. There is one instance for read-only agents and one for agents that write, so writing
 * agents go through the write permission. The list is read each time, so a new file works without a restart.
 */
class CustomAgentTool(
    private val writer: Boolean,
    private val definitions: () -> List<AgentDefinition>,
    private val manager: AgentManager? = null,
    private val runner: suspend (AgentDefinition, prompt: String, claims: List<String>, onActivity: (String) -> Unit) -> String
) : Tool {
    private val toolName = if (writer) "agent_custom_writer" else "agent_custom"

    private fun available() = definitions().filter { it.writes == writer }

    override val spec: ToolSpec
        get() {
            val agents = available()
            return ToolSpec(
                toolName,
                "Hand a job to one of the user's own agents. Pick the one whose description fits. It knows only what you write in task. " +
                    agents.joinToString(" ") { "[${it.name}: ${it.description}]" },
                buildList {
                    add(ToolParam("agent", required = true, description = "Which agent", enumValues = agents.map { it.name }))
                    add(ToolParam("task", required = true, description = "The job, with all the context the agent needs."))
                    if (writer) add(ToolParam("files", "array", "Every file or folder the agent may write. It cannot write anywhere else.", required = true))
                    if (manager != null) add(ToolParam("background", "boolean", "True to keep working without waiting."))
                },
                if (writer) Risk.WRITE else Risk.READ, "agent"
            )
        }

    override val timeoutMs: Long = 1_290_000L

    override fun describe(args: JsonObject) =
        "Agent ${args.get("agent")?.asString.orEmpty()}: " + args.get("task")?.asString.orEmpty().take(80)

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val name = args.get("agent")?.asString.orEmpty()
        val def = available().firstOrNull { it.name == name } ?: return ToolResult.Error("There is no agent named \"$name\".")
        return asTool(def).run(args, ctx)
    }

    fun asTool(def: AgentDefinition): Tool =
        SubAgentTool(def.role(toolName), manager, "custom:${def.name}") { prompt, claims, onActivity -> runner(def, prompt, claims, onActivity) }

    fun find(name: String): Tool? = available().firstOrNull { it.name == name }?.let(::asTool)
}
