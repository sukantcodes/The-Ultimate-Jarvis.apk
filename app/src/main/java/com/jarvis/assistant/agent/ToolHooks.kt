package com.jarvis.assistant.agent

import com.google.gson.JsonElement
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolResult
import java.io.StringReader
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Hooks run around every tool call, like Claude Code's PreToolUse / PostToolUse. A pre hook can stop a call by
 * returning the reason; a post hook can change the result (for example to add a warning the model must act on).
 * A hook that crashes is ignored, so a bad hook can never break a tool.
 */
object ToolHooks {
    fun interface Pre { fun check(call: ToolCall): String? }
    fun interface Post { fun after(call: ToolCall, result: ToolResult): ToolResult }

    private val pre = CopyOnWriteArrayList<Pre>()
    private val post = CopyOnWriteArrayList<Post>().apply { add(Post { c, r -> jsonCheck(c, r) }); add(Post { c, r -> placeholderCheck(c, r) }) }

    fun addPre(h: Pre) { pre.add(h) }
    fun addPost(h: Post) { post.add(h) }

    fun runPre(call: ToolCall): String? = pre.firstNotNullOfOrNull { runCatching { it.check(call) }.getOrNull() }

    fun runPost(call: ToolCall, result: ToolResult): ToolResult =
        post.fold(result) { acc, h -> runCatching { h.after(call, acc) }.getOrDefault(acc) }

    private val WRITERS = setOf("write_file", "append_file")

    /** A written .json file that is not valid JSON is the kind of silent mistake that breaks an app later. */
    private fun jsonCheck(call: ToolCall, result: ToolResult): ToolResult {
        if (result !is ToolResult.Ok || call.name !in WRITERS) return result
        val path = call.args.get("path")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        if (!path.endsWith(".json", ignoreCase = true) || call.name != "write_file") return result
        val content = call.args.get("content")?.takeIf { it.isJsonPrimitive }?.asString ?: return result
        return if (isValidJson(content)) result
        else result.copy(output = result.output + "\nWARNING: $path is not valid JSON. Fix it now before going on.")
    }

    /** Code with "rest of the code here" in it is the commonest way a weak model ships something broken. Tell it at once. */
    private fun placeholderCheck(call: ToolCall, result: ToolResult): ToolResult {
        if (result !is ToolResult.Ok || (call.name != "write_file" && call.name != "edit_file")) return result
        val path = call.args.get("path")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        if (!WorkChecks.isCode(path)) return result
        val text = listOf("content", "replacement", "new_string", "new_text")
            .firstNotNullOfOrNull { k -> call.args.get(k)?.takeIf { it.isJsonPrimitive }?.asString } ?: return result
        val found = WorkChecks.placeholder(text) ?: return result
        return result.copy(output = result.output + "\nWARNING: $path contains $found. Write the real, complete code now.")
    }

    internal fun isValidJson(s: String): Boolean = try {
        val r = com.google.gson.stream.JsonReader(StringReader(s))
        r.isLenient = false
        com.google.gson.Gson().getAdapter(JsonElement::class.java).read(r)
        r.peek() == com.google.gson.stream.JsonToken.END_DOCUMENT
    } catch (e: Exception) { false }
}
