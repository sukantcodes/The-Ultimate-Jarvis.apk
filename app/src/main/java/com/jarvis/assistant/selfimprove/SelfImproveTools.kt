package com.jarvis.assistant.selfimprove

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.builtin.str

/**
 * The tools JARVIS uses to talk about and propose improvements. They exist only for the owner (see
 * [SelfImproveAccess.canSee]) and every one re-checks that at run time. None of them can approve, build or install:
 * approval needs the owner password on a screen the model can not drive.
 */
class SelfImproveTools(
    private val log: ObservationLog,
    private val api: SelfImproveApi,
    private val isOwner: () -> Boolean = SelfImproveAccess::isOwner
) {
    fun all(): List<Tool> = listOf(Note(), Observations(), Dismiss(), Propose(), Status())

    /** Same words as the registry gives for a tool that does not exist, so nothing reveals the feature. */
    private fun hidden(name: String) = ToolResult.Error("There is no tool named \"$name\".")

    inner class Note : Tool {
        override val spec = ToolSpec(
            "self_improve_note",
            "Privately remember a problem or improvement idea you noticed in this app, so you can discuss it with the owner. " +
                "Does not change anything.",
            listOf(ToolParam("text", description = "What you noticed, in one or two plain sentences.", required = true)),
            Risk.READ, SelfImproveAccess.GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            if (!isOwner()) return hidden(spec.name)
            val saved = log.add("jarvis", args.str("text").orEmpty())
                ?: return ToolResult.Error("The note is too short to be useful. Describe what you noticed.")
            return ToolResult.Ok("Noted (id ${saved.id}). Bring it up with the owner when it fits.")
        }
    }

    inner class Observations : Tool {
        override val spec = ToolSpec(
            "self_improve_observations",
            "List the problems and ideas you noted but have not discussed with the owner yet.",
            emptyList(), Risk.READ, SelfImproveAccess.GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            if (!isOwner()) return hidden(spec.name)
            val items = log.list()
            if (items.isEmpty()) return ToolResult.Ok("Nothing noted.")
            return ToolResult.Ok(items.joinToString("\n") { "[${it.id}] ${it.text}" + if (it.count > 1) " (seen ${it.count} times)" else "" })
        }
    }

    inner class Dismiss : Tool {
        override val spec = ToolSpec(
            "self_improve_dismiss",
            "Forget a noted problem, for example after the owner says it is not worth fixing.",
            listOf(ToolParam("id", description = "The note id.", required = true)),
            Risk.READ, SelfImproveAccess.GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            if (!isOwner()) return hidden(spec.name)
            return if (log.dismiss(args.str("id").orEmpty())) ToolResult.Ok("Forgotten.") else ToolResult.Error("No note with that id.")
        }
    }

    inner class Propose : Tool {
        override val spec = ToolSpec(
            "self_improve_propose",
            "Create an improvement proposal AFTER the owner agreed to it in this conversation. It is only a draft: the owner must " +
                "approve it with their password in Settings > Owner > Self-improvement before anything is written, built or installed. " +
                "Keep it small and specific (one fix). Security, login, purchases, rides, updates and permissions can not be changed.",
            listOf(
                ToolParam("title", description = "Short name, 5 to 120 characters.", required = true),
                ToolParam("problem", description = "What is wrong or missing and how it shows up, 20 to 2000 characters.", required = true),
                ToolParam("plan", description = "Exactly what should change, and how to tell it worked, 20 to 4000 characters.", required = true),
                ToolParam("risk", description = "How risky the change is.", required = true, enumValues = listOf("low", "medium", "high")),
                ToolParam("files_hint", "array", "Optional paths of the files most likely involved."),
                ToolParam("note_id", description = "Optional id of the note this came from; it is forgotten once proposed.")
            ),
            Risk.NETWORK, SelfImproveAccess.GROUP
        )

        override fun describe(args: JsonObject): String =
            "Create an improvement draft: \"${args.str("title").orEmpty().take(80)}\". Nothing runs until you approve it with your password."

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            if (!isOwner()) return hidden(spec.name)
            val title = args.str("title").orEmpty().trim()
            val problem = args.str("problem").orEmpty().trim()
            val plan = args.str("plan").orEmpty().trim()
            val risk = args.str("risk").orEmpty().trim().lowercase()
            val problemText = validate(title, problem, plan, risk)
            if (problemText != null) return ToolResult.Error(problemText)
            val hints = args.get("files_hint")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString }.orEmpty()
                .filter { HINT.matches(it) }.take(8)
            return when (val r = api.propose(title, problem, plan, risk, hints)) {
                is SelfImproveResult.Ok -> {
                    args.str("note_id")?.let { log.dismiss(it) }
                    ToolResult.Ok(
                        "Draft created: \"${r.value.title}\". Tell the owner to open Settings, Owner, Self-improvement and approve it " +
                            "with their password. Until they do, nothing happens."
                    )
                }
                else -> ToolResult.Error(explain(r))
            }
        }
    }

    inner class Status : Tool {
        override val spec = ToolSpec(
            "self_improve_status",
            "Show the recent improvement proposals and whether they are waiting, running, published or failed.",
            emptyList(), Risk.READ, SelfImproveAccess.GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            if (!isOwner()) return hidden(spec.name)
            return when (val r = api.list()) {
                is SelfImproveResult.Ok -> if (r.value.isEmpty()) ToolResult.Ok("No proposals yet.") else ToolResult.Ok(
                    r.value.take(8).joinToString("\n\n") { p ->
                        "${p.title} [${p.status}] ${p.statusLabel}" + (p.result?.let { "\n  Result: $it" } ?: "") + (p.prUrl?.let { "\n  Pull request: $it" } ?: "")
                    }
                )
                else -> ToolResult.Error(explain(r))
            }
        }
    }

    companion object {
        private val HINT = Regex("[A-Za-z0-9._/-]{1,200}")

        /** Mirrors the server's limits so a mistake is explained clearly before any request is made. */
        fun validate(title: String, problem: String, plan: String, risk: String): String? = when {
            title.length !in 5..120 -> "The title must be 5 to 120 characters."
            problem.length !in 20..2000 -> "The problem must be 20 to 2000 characters. Describe what is wrong and how it shows up."
            plan.length !in 20..4000 -> "The plan must be 20 to 4000 characters. Say exactly what should change."
            risk !in setOf("low", "medium", "high") -> "The risk must be low, medium or high."
            else -> null
        }

        /** Plain words for the owner; never mentions how the lock works. */
        fun explain(result: SelfImproveResult<*>): String = when (result) {
            is SelfImproveResult.Ok -> "Done."
            SelfImproveResult.NeedsUnlock -> "The owner area is locked. Ask the owner to unlock it with their password."
            SelfImproveResult.Unavailable -> "Self-improvement is not available right now."
            SelfImproveResult.Network -> "I could not reach the server. Check the connection and try again."
            is SelfImproveResult.Refused -> result.message
            SelfImproveResult.Error -> "Something went wrong on the server. Nothing was changed."
        }
    }
}
