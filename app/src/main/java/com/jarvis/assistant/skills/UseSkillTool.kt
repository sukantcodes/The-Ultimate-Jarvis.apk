package com.jarvis.assistant.skills

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/**
 * Lets the typed chat pull a skill's step-by-step playbook on demand, the same way voice already does.
 * The model sees the installed-skill index in its system prompt and calls this to load the full body when a
 * request matches one. Read-only: loading a playbook never touches files or the network.
 */
class UseSkillTool(private val store: SkillStore) : Tool {
    override val spec = ToolSpec(
        name = "use_skill",
        description = "Load an installed skill's step-by-step playbook by name. Call this FIRST when the user's request matches an installed skill listed in the system prompt, then follow the returned steps using your real tools.",
        params = listOf(ToolParam("name", "string", "The exact installed skill name to load.", required = true)),
        risk = Risk.READ,
        group = "skills"
    )

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val name = args.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (name.isBlank()) return ToolResult.Error("Tell me which skill to load.")
        return ToolResult.Ok(store.useSkill(name))
    }

    /** The names currently switched on, for the tools hub to show without building the playbooks. */
    fun enabledNames(): List<String> = store.enabledSkills().map { it.name }
}
