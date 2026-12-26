package com.jarvis.assistant.tools.mcp

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/** Lets the agent see and manage connected apps. Signing in always stays with the person, through a chat card. */
class ConnectorsTool(private val app: Context) : Tool {
    override val spec = ToolSpec(
        name = "connectors",
        description = "See and control the user's app connectors. When a task needs an app that is not connected, " +
            "use action=connect to get a connect card. action=list shows connected and available apps.",
        params = listOf(
            ToolParam("action", "string", "What to do", true, listOf("list", "connect", "pause", "resume", "disconnect")),
            ToolParam("app", "string", "App key from action=list; needed for everything except list")
        ),
        risk = Risk.READ,
        group = "mcp"
    )

    override fun describe(args: JsonObject): String = "Connectors: ${text(args, "action")} ${text(args, "app")}".trim()

    override fun isDestructive(args: JsonObject, ctx: ToolContext): Boolean =
        text(args, "action") in setOf("pause", "resume", "disconnect")

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val store = McpConfigStore.get(app)
        val saved = store.all()
        val action = text(args, "action")
        val key = text(args, "app")
        if (action == "list") {
            val mine = saved.joinToString("\n") { "${it.key} (${it.label}): ${if (it.enabled) "on" else "paused"}" }
            val others = McpCatalog.APPS.filter { a -> saved.none { it.key == a.key } }.joinToString(", ") { it.key }
            return ToolResult.Ok("Added:\n${mine.ifBlank { "none" }}\n\nAvailable to connect: $others")
        }
        if (action == "connect") {
            val target = McpCatalog.APPS.firstOrNull { it.key == key }
                ?: return ToolResult.Error("No app '$key' in the catalog. The user can add it in the Connectors screen.")
            return ToolResult.Ok("Put [[connect: ${target.key}]] on its own line in your reply to show the ${target.name} connect card, then wait for the user.")
        }
        if (saved.none { it.key == key }) return ToolResult.Error("'$key' is not added.")
        when (action) {
            "pause" -> store.setEnabled(key, false)
            "resume" -> store.setEnabled(key, true)
            "disconnect" -> {
                store.remove(key)
                McpSignIn.oauth(app).signOut(key)
            }
            else -> return ToolResult.Error("Unknown action '$action'")
        }
        McpRuntime.refresh(app)
        return ToolResult.Ok("Done: $action $key")
    }

    private fun text(args: JsonObject, name: String): String =
        args.get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
}
