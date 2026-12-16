package com.jarvis.assistant.ui.chat.capability

import android.content.Context
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.skills.SkillStore
import com.jarvis.assistant.tools.mcp.McpConfigStore
import com.jarvis.assistant.tools.mcp.McpRuntime

/**
 * The single source of truth the new composer reads to show what JARVIS can do right now.
 *
 * Everything shown here is backed by something that actually executes: agent backends that run in-process,
 * native tool groups from [com.jarvis.assistant.tools.ToolRuntime], installed skills, and MCP servers that
 * answered their handshake. Nothing is listed as "on" unless it can be called.
 */
object CapabilityCatalog {

    enum class AgentStatus { ACTIVE, AVAILABLE }

    data class Agent(
        val id: String,
        val label: String,
        val role: String,
        val status: AgentStatus,
        val accentHint: Int = 0
    )

    data class Integration(
        val key: String,
        val label: String,
        val detail: String,
        val connected: Boolean,
        val pending: Boolean
    )

    data class Snapshot(
        val agents: List<Agent>,
        val skills: List<String>,
        val integrations: List<Integration>,
        val mcpToolCount: Int,
        val nativeToolCount: Int,
        val activeAgentId: String
    )

    private const val PREFS = "jarvis_capabilities"
    private const val KEY_AGENT = "active_agent"

    /** In-process backends the Main chat genuinely runs. */
    private fun agents(context: Context): List<Agent> {
        val active = activeAgentId(context)
        return listOf(
            Agent("jarvis", "JARVIS Core", "Primary reasoning · Ask, Debug, Code, Develop", AgentStatus.ACTIVE),
            Agent("explorer", "Explorer", "Read-only repository & file scout", AgentStatus.AVAILABLE),
            Agent("reviewer", "Reviewer", "Independent second-opinion review", AgentStatus.AVAILABLE),
            Agent("worker", "Worker", "Scoped writer for multi-step builds", AgentStatus.AVAILABLE)
        ).map { if (it.id == active) it.copy(status = AgentStatus.ACTIVE) else it }
    }

    fun activeAgentId(context: Context): String {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_AGENT, "jarvis").orEmpty()
        return if (stored in setOf("jarvis", "explorer", "reviewer", "worker")) stored else "jarvis"
    }

    fun setActiveAgent(context: Context, id: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_AGENT, id).apply()
    }

    /** The helper-agent role for a given id, or null for the primary agent. */
    fun agentRoleFor(id: String): com.jarvis.assistant.agent.AgentRole? = when (id) {
        "explorer" -> com.jarvis.assistant.agent.AgentRoles.EXPLORE
        "reviewer" -> com.jarvis.assistant.agent.AgentRoles.REVIEW
        "worker" -> com.jarvis.assistant.agent.AgentRoles.WORKER
        else -> null
    }

    private var appContext: Context? = null

    /** Lets non-UI code (the chat engine's prompt builder) read the chosen agent without holding a Context. */
    fun remember(context: Context) { appContext = context.applicationContext }

    /**
     * The selected agent as prompt guidance: helper agents get their role's own instructions layered
     * onto JARVIS, the primary agent gets nothing extra. Empty when no agent is selected.
     */
    fun agentDirective(): String {
        val ctx = appContext ?: return ""
        val id = activeAgentId(ctx)
        val role = agentRoleFor(id) ?: return ""
        val label = agents(ctx).firstOrNull { it.id == id }?.label ?: id
        return "\n\n[ACTIVE AGENT: $label]: " + role.system
    }

    private fun skills(context: Context): List<String> = try {
        SkillStore.get(context).enabledSkills().map { it.name }
    } catch (_: Exception) { emptyList() }

    private fun integrations(context: Context): List<Integration> {
        val mcp = McpRuntime.state
        val saved = McpConfigStore.get(context).all()
        val list = ArrayList<Integration>()
        // Every saved MCP server is reported honestly: connected only when its handshake succeeded and tools registered.
        for (status in mcp.servers) {
            list.add(
                Integration(
                    key = "mcp:${status.key}",
                    label = status.label,
                    detail = if (status.connected) "${status.toolCount} tools · MCP" else (status.error ?: "Not reachable"),
                    connected = status.connected,
                    pending = mcp.loading
                )
            )
        }
        // Saved but not yet attempted (loading) servers still show, marked pending.
        if (mcp.loading) {
            for (cfg in saved.filter { it.enabled && mcp.servers.none { s -> s.key == cfg.key } }) {
                list.add(Integration("mcp:${cfg.key}", cfg.label, "Connecting…", connected = false, pending = true))
            }
        }
        return list
    }

    fun snapshot(context: Context): Snapshot {
        val mcp = McpRuntime.state
        val native = try {
            com.jarvis.assistant.tools.ToolRuntime.get(context).registry.specs().count { it.group != "mcp" }
        } catch (_: Exception) { 0 }
        return Snapshot(
            agents = agents(context),
            skills = skills(context),
            integrations = integrations(context),
            mcpToolCount = mcp.toolCount,
            nativeToolCount = native,
            activeAgentId = activeAgentId(context)
        )
    }

    /** One tidy word for how full the capability surface is, for the composer's live stat. */
    fun summary(context: Context): String {
        val snap = snapshot(context)
        val parts = ArrayList<String>()
        parts.add("${snap.nativeToolCount} tools")
        if (snap.skills.isNotEmpty()) parts.add("${snap.skills.size} skills")
        if (snap.mcpToolCount > 0) parts.add("${snap.mcpToolCount} MCP")
        return parts.joinToString(" · ")
    }

    /** A short, mode-aware label for the active work mode, so the composer chip can shift with it. */
    fun modeBlurb(mode: ChatWorkMode): String = when (mode) {
        ChatWorkMode.ASK -> "Everyday answers"
        ChatWorkMode.DEBUG -> "Trace & fix"
        ChatWorkMode.CODE -> "Write software"
        ChatWorkMode.DEVELOP -> "Build & ship"
    }
}
