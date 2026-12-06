package com.jarvis.assistant.skills.lifetime

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lets the owner say "install this skill for website generation, remember it for life" in the ChatBox or by voice. */
object LifetimeSkillTools {
    const val GROUP = "lifetime_skills"

    fun all(context: Context): List<Tool> {
        val library = LifetimeSkills.get(context)
        return listOf(InstallTool(library), ListTool(library), UseTool(library), RemoveTool(library))
    }

    private fun JsonObject.text(key: String): String = get(key)?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

    private val shelves = SkillKind.values().joinToString(", ") { it.key }

    private class InstallTool(private val library: LifetimeSkills) : Tool {
        override val spec = ToolSpec(
            name = "lifetime_skill_install",
            description = "Install a skill for life in Jarvis's skill library. Website skills are applied automatically on every website job and Document skills on every document job, forever, in every conversation, and are saved in the owner's Google account. " +
                "Give the skill text in 'instructions', or a GitHub link in 'source_url'. Use this when the owner says to install, add or remember a skill.",
            params = listOf(
                ToolParam("kind", required = true, description = "Which shelf: $shelves.", enumValues = SkillKind.values().map { it.key }),
                ToolParam("name", description = "Short skill name. Taken from the file when a link is given."),
                ToolParam("description", description = "One line saying when the skill applies."),
                ToolParam("instructions", description = "The full skill text (markdown). Leave empty when source_url is used."),
                ToolParam("source_url", description = "GitHub link to a SKILL.md or a repository that has one.")
            ),
            risk = Risk.WRITE,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val kind = SkillKind.fromText(args.text("kind")) ?: return ToolResult.Error("kind must be one of: $shelves.")
            val url = args.text("source_url")
            val instructions = args.text("instructions")
            val result = withContext(Dispatchers.IO) {
                when {
                    instructions.isNotBlank() -> {
                        val parsed = LifetimeSkillText.parse(instructions, args.text("name"))
                        val name = args.text("name").ifBlank { parsed?.name.orEmpty() }
                        runCatching { library.install(kind, name, args.text("description").ifBlank { parsed?.description.orEmpty() }, parsed?.body ?: instructions, url) }
                    }
                    url.isNotBlank() -> library.installFromUrl(kind, url, args.text("name"), args.text("description"))
                    else -> Result.failure(IllegalArgumentException("Give either 'instructions' or 'source_url'."))
                }
            }
            return result.fold(
                onSuccess = { s ->
                    val rule = when (s.kind) {
                        SkillKind.WEBSITE -> "It will now be used automatically on every website you ask me to build."
                        SkillKind.DOCUMENT -> "It will now be used automatically on every document, presentation or spreadsheet you ask me to make."
                        SkillKind.OTHER -> "It is on the Other shelf; I will load it whenever a job matches it or you name it."
                    }
                    ToolResult.Ok("Installed \"${s.name}\" on the ${s.kind.label} shelf (${s.body.length} characters). $rule ${library.status}")
                },
                onFailure = { ToolResult.Error(it.message ?: "Could not install the skill.") }
            )
        }
    }

    private class ListTool(private val library: LifetimeSkills) : Tool {
        override val spec = ToolSpec(
            name = "lifetime_skill_list",
            description = "List the skills installed for life, by shelf (website, document, other), and whether they are saved to the Google account.",
            params = listOf(ToolParam("kind", description = "Optional shelf filter: $shelves.")),
            risk = Risk.READ,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val filter = SkillKind.fromText(args.text("kind"))
            val skills = library.all().filter { filter == null || it.kind == filter }
            val out = buildString {
                if (skills.isEmpty()) appendLine("No lifetime skills installed yet.")
                SkillKind.values().forEach { kind ->
                    val group = skills.filter { it.kind == kind }
                    if (group.isEmpty()) return@forEach
                    appendLine("${kind.label} (${group.size}):")
                    group.forEach { appendLine("- ${it.name}${if (it.builtIn) " [built in]" else ""}${if (!it.enabled) " [off]" else ""}: ${it.description}") }
                }
                append(library.status)
            }
            return ToolResult.Ok(out.trim())
        }
    }

    private class UseTool(private val library: LifetimeSkills) : Tool {
        override val spec = ToolSpec(
            name = "lifetime_skill_use",
            description = "Read an installed lifetime skill in full (or the rest of one that was cut short). Use it for skills on the Other shelf before doing a job that matches them.",
            params = listOf(
                ToolParam("name", required = true, description = "The skill's name."),
                ToolParam("offset", type = "integer", description = "Character to continue from when a skill was cut short.")
            ),
            risk = Risk.READ,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val skill = library.find(args.text("name")) ?: return ToolResult.Error("No installed skill called \"${args.text("name")}\".")
            if (!skill.enabled) return ToolResult.Error("\"${skill.name}\" is switched off in Skill Store.")
            val offset = (args.get("offset")?.takeIf { !it.isJsonNull }?.asInt ?: 0).coerceIn(0, skill.body.length)
            val end = minOf(skill.body.length, offset + LifetimeSkillPrompt.CONTINUATION_CHARS)
            val more = if (end < skill.body.length) "\n[Continues. Call again with offset $end.]" else ""
            return ToolResult.Ok("SKILL: ${skill.name}\n${skill.body.substring(offset, end)}$more")
        }
    }

    private class RemoveTool(private val library: LifetimeSkills) : Tool {
        override val spec = ToolSpec(
            name = "lifetime_skill_remove",
            description = "Remove a skill the owner installed. Only when the owner asks. Built-in skills can only be switched off in Skill Store.",
            params = listOf(ToolParam("name", required = true, description = "The skill's name.")),
            risk = Risk.WRITE,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val name = args.text("name")
            val found = library.find(name) ?: return ToolResult.Error("No installed skill called \"$name\".")
            if (found.builtIn) return ToolResult.Error("\"${found.name}\" is built into Jarvis. Switch it off in Settings > Skill Store instead.")
            return if (withContext(Dispatchers.IO) { library.remove(found.id) }) ToolResult.Ok("Removed \"${found.name}\" from your skill library and your Google account.")
            else ToolResult.Error("Could not remove \"${found.name}\".")
        }
    }
}
