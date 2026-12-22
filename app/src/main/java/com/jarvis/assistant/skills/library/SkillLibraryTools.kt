package com.jarvis.assistant.skills.library

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/**
 * Tools giving Jarvis direct access to Sukant's personal Skill Library before working on a task.
 */
object SkillLibraryTools {

    const val GROUP = "skill_library"

    fun all(context: Context): List<Tool> = listOf(
        ListSkillLibraryTool(context),
        LoadSkillLibraryTool(context)
    )

    private class ListSkillLibraryTool(private val context: Context) : Tool {
        override val spec = ToolSpec(
            name = "skill_library_list",
            description = "List all personal skills saved by Sukant in his Skill Library, with reference file counts and honest local storage usage.",
            params = emptyList(),
            risk = Risk.READ,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val store = SkillLibraryStore.get(context)
            val skills = store.listActive()
            val storage = store.storageSummary()
            if (skills.isEmpty()) {
                return ToolResult.Ok("Skill Library is currently empty (${storage.formatHuman()} used).")
            }
            val text = buildString {
                appendLine("Personal Skill Library (${skills.size} skills, ${storage.referenceCount} references, ${storage.formatHuman()} used):")
                skills.forEach { s ->
                    val status = if (s.enabled) "enabled" else "disabled"
                    appendLine("- ${s.name} [$status] (${s.instructionFileName}, ${s.references.size} refs): ${s.description.ifBlank { "No description" }}")
                }
            }.trim()
            return ToolResult.Ok(text)
        }
    }

    private class LoadSkillLibraryTool(private val context: Context) : Tool {
        override val spec = ToolSpec(
            name = "skill_library_load",
            description = "Load instructions and attached reference files from a matching skill in Sukant's personal Skill Library before executing a task.",
            params = listOf(
                ToolParam(
                    name = "query",
                    type = "string",
                    description = "Skill name or task description to match (for example 'video skill').",
                    required = true
                ),
                ToolParam(
                    name = "pin_for_session",
                    type = "boolean",
                    description = "Keep this skill active for follow-up tasks in the current session."
                )
            ),
            risk = Risk.READ,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val query = args.get("query")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val pin = args.get("pin_for_session")?.takeIf { !it.isJsonNull }?.let { runCatching { it.asBoolean }.getOrDefault(false) } ?: false
            val store = SkillLibraryStore.get(context)
            val bundle = store.buildPromptContextForTask(query, explicitSkillName = query)
            if (bundle.matchedSkills.isEmpty()) {
                return ToolResult.Ok("No matching enabled skill found in Skill Library for '$query'.")
            }
            if (pin) {
                store.pinSkillForSession(bundle.matchedSkills.first().id)
            }
            return ToolResult.Ok(bundle.promptBlock)
        }
    }
}
