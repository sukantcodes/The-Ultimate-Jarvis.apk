package com.jarvis.assistant.agent

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import java.io.File

enum class TodoStatus(val mark: String) { PENDING("[ ]"), IN_PROGRESS("[~]"), DONE("[x]") }

data class TodoItem(val text: String, val status: TodoStatus)

/**
 * The live checklist the model keeps while it works (Claude Code's TodoWrite). The model sends the WHOLE list every
 * time, so the list can never drift from what really happened. Rules enforced here, not left to the model:
 * at most MAX_ACTIVE items in progress (work that really runs in parallel), and a list is never silently emptied while work is unfinished.
 */
object TodoBoard {
    /** Matches the number of helper agents that can run side by side. */
    const val MAX_ACTIVE = 4

    fun parse(lines: List<String>): List<TodoItem> = lines.map { raw ->
        val t = raw.trim()
        when {
            t.startsWith("[x]", true) || t.startsWith("[X]") -> TodoItem(t.drop(3).trim(), TodoStatus.DONE)
            t.startsWith("[~]") || t.startsWith("[>]") || t.startsWith("[-]") -> TodoItem(t.drop(3).trim(), TodoStatus.IN_PROGRESS)
            t.startsWith("[ ]") -> TodoItem(t.drop(3).trim(), TodoStatus.PENDING)
            else -> TodoItem(t, TodoStatus.PENDING)
        }
    }.filter { it.text.isNotBlank() }.take(40)

    fun validate(items: List<TodoItem>): String? {
        if (items.isEmpty()) return "The todo list is empty. Send every step, marking finished ones [x]."
        val active = items.count { it.status == TodoStatus.IN_PROGRESS }
        if (active > MAX_ACTIVE) return "At most $MAX_ACTIVE steps may be in progress ([~]) at once; you marked $active."
        return null
    }

    fun render(items: List<TodoItem>): String {
        val done = items.count { it.status == TodoStatus.DONE }
        return "Todo list ($done/${items.size} done)\n" + items.joinToString("\n") { "${it.status.mark} ${it.text}" }
    }

    /** Text appended to the tool answer: tells the model what to do next, like Claude Code's reminder. */
    fun nudge(items: List<TodoItem>): String = when {
        items.all { it.status == TodoStatus.DONE } ->
            "All steps are done. Verify the result once, then give the user a short final report."
        items.none { it.status == TodoStatus.IN_PROGRESS } ->
            "Mark the next pending step [~] and continue working on it now."
        else -> "Continue with the step in progress. Mark it [x] as soon as it is really finished (verified), not before."
    }
}

class TodoTools {
    fun all(): List<Tool> = listOf(TodoWrite)

    object TodoWrite : Tool {
        override val spec = ToolSpec(
            "todo_write",
            "Plan and track a multi-step task. Send the COMPLETE list every call. Prefix each item with its status: " +
                "\"[ ] step\" pending, \"[~] step\" in progress (mark several only when they really run in parallel), \"[x] step\" done. " +
                "Use it for any task with 3 or more steps; skip it for a single simple action. " +
                "Mark a step [x] only after it really worked.",
            listOf(ToolParam("todos", "array", "Every step with its [ ] / [~] / [x] prefix, in order.", required = true)),
            Risk.READ,
            "tasks"
        )

        override fun describe(args: JsonObject) = "Update the todo list"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val arr = args.getAsJsonArray("todos") ?: return ToolResult.Error("todos is required.")
            val items = TodoBoard.parse(arr.mapNotNull { runCatching { it.asString }.getOrNull() })
            TodoBoard.validate(items)?.let { return ToolResult.Error(it) }
            runCatching {
                val f = File(ctx.workspace.root, ".jarvis/todos.txt")
                f.parentFile?.mkdirs()
                f.writeText(TodoBoard.render(items))
            }
            ctx.progress(TodoBoard.render(items))
            return ToolResult.Ok(TodoBoard.render(items) + "\n\n" + TodoBoard.nudge(items))
        }
    }
}
