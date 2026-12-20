package com.jarvis.assistant.provider

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/**
 * Capability-aware structured-action executor for models that do NOT support native OpenAI/Gemini
 * function calling (`Capability.TOOLS == Support.NO` or runtime tool-schema rejection).
 *
 * The selected model plans via `<jarvis_action>{"tool": "...", "args": {...}}</jarvis_action>`
 * or path-labeled fenced files (e.g. ```html:projects/site/index.html), while JARVIS executes
 * every action safely through its existing [ToolBackend] rather than silently switching models.
 */
object StructuredFallbackExecutor {

    private val actionTagRegex = Regex("""<jarvis_action>[\s\S]*?</jarvis_action>""")
    private val safeFallbackTools = setOf(
        "project_create", "write_file", "edit_file", "append_file", "make_directory",
        "create_document", "generate_pdf_report", "create_archive",
        "project_check", "project_validate_browser", "preview_start",
        "inspect_3d_model", "asset_search", "asset_import", "creation_skill_select"
    )

    fun buildPromptInstruction(specs: List<ToolSpec>): String {
        val offered = specs.filter { it.name in safeFallbackTools }
        return buildString {
            appendLine("[CAPABILITY-AWARE STRUCTURED ACTION MODE]")
            appendLine("The currently selected model does not expose native function-calling tools. Do NOT stop at plain advice if files or documents were requested.")
            appendLine("Emit executable actions using exact <jarvis_action>{\"tool\":\"...\",\"args\":{...}}</jarvis_action> XML tags containing valid JSON (no comments), OR path-tagged code blocks like ```html:projects/my-site/index.html .")
            appendLine("Available structured actions:")
            offered.forEach { s ->
                val params = s.params.joinToString(", ") { p ->
                    p.name + ":" + p.type + (if (p.required) " (required)" else "") +
                        (if (p.enumValues.isNotEmpty()) " one of " + p.enumValues.joinToString("|") else "")
                }
                appendLine("- ${s.name}(${params.ifBlank { "no args" }}): ${s.description.take(120)}")
            }
            append("Wait for nothing—output complete, working content.")
        }
    }

    data class ExecutionReport(
        val parsedCalls: Int,
        val succeeded: Int,
        val failedMessages: List<String>,
        val touchedFiles: List<String>,
        val artifacts: List<ToolArtifact>,
        val summaryLines: List<String>,
        val cleanedResponseText: String,
        /** Actions that were present but malformed/disallowed; they did NOT run and must be surfaced. */
        val malformedMessages: List<String> = emptyList()
    )

    data class ParsedActions(
        val calls: List<ToolCall>,
        val cleanedResponseText: String,
        val malformedMessages: List<String>
    )

    fun extractCalls(rawReply: String, allowedNames: Set<String>): Pair<List<ToolCall>, String> {
        val parsed = parseActions(rawReply, allowedNames)
        return parsed.calls to parsed.cleanedResponseText
    }

    /**
     * Parses every `<jarvis_action>` block. A malformed, unclosed, wrong-typed or disallowed action
     * is reported in [ParsedActions.malformedMessages] instead of silently vanishing (which used to
     * show "finished" for work that never happened), and its raw JSON is always stripped from the
     * visible text. Type mismatches (e.g. `"tool": {...}`) never throw.
     */
    fun parseActions(rawReply: String, allowedNames: Set<String>): ParsedActions {
        val calls = mutableListOf<ToolCall>()
        val malformed = mutableListOf<String>()
        var idx = 0
        val usable = safeFallbackTools intersect allowedNames

        var cursor = 0
        while (true) {
            val open = rawReply.indexOf("<jarvis_action>", cursor)
            if (open < 0) break
            val close = rawReply.indexOf("</jarvis_action>", open)
            if (close < 0) {
                malformed += "an unclosed <jarvis_action> block was not executed; re-emit it as one complete block with valid JSON"
                break
            }
            val jsonText = rawReply.substring(open + "<jarvis_action>".length, close).trim()
            cursor = close + "</jarvis_action>".length
            val obj = runCatching { JsonParser.parseString(jsonText) }.getOrNull()
                ?.takeIf { it.isJsonObject }?.asJsonObject
            if (obj == null) {
                malformed += "a <jarvis_action> block did not contain a valid JSON object and was not executed: ${jsonText.take(120)}"
                continue
            }
            val toolEl = obj.get("tool")
            val rawName = toolEl?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim().orEmpty()
            if (rawName.isEmpty()) {
                malformed += "a <jarvis_action> block had no string \"tool\" name and was not executed"
                continue
            }
            // Aliases are resolved once, only toward tools this fallback is allowed to run, so an
            // alias can neither bypass the allowlist nor be wrongly blocked by it.
            val toolName = com.jarvis.assistant.agent.ToolCallRepair.resolveName(rawName, usable)
            if (toolName == null) {
                malformed += "action \"$rawName\" is not an available structured action and was not executed; available: ${usable.sorted().joinToString(", ")}"
                continue
            }
            val argsEl = obj.get("args")
            val args = when {
                argsEl == null || argsEl.isJsonNull -> JsonObject()
                argsEl.isJsonObject -> argsEl.asJsonObject
                else -> {
                    malformed += "action \"$toolName\" had non-object \"args\" and was not executed; args must be a JSON object"
                    continue
                }
            }
            calls += ToolCall("fallback_${++idx}", toolName, args, "structured-fallback")
        }

        if (calls.isEmpty() && malformed.isEmpty() && "write_file" in allowedNames) {
            val fenceRegex = Regex("""```[a-zA-Z0-9_+-]*:([^\s`\n]+)\n([\s\S]*?)```""")
            for (m in fenceRegex.findAll(rawReply)) {
                val path = m.groupValues[1].trim()
                val content = m.groupValues[2]
                if (path.isNotBlank() && content.isNotBlank() && !path.startsWith("/") && !path.contains("..")) {
                    val args = JsonObject().apply {
                        addProperty("path", path)
                        addProperty("content", content)
                    }
                    calls += ToolCall("fallback_fence_${++idx}", "write_file", args, "structured-fallback")
                }
            }
        }

        return ParsedActions(calls, stripActionBlocks(rawReply), malformed)
    }

    /** Removes complete and unclosed action blocks so raw action JSON can never leak into chat. */
    fun stripActionBlocks(text: String): String {
        var out = text.replace(actionTagRegex, "")
        val open = out.indexOf("<jarvis_action>")
        if (open >= 0) out = out.substring(0, open)
        return out.trim()
    }

    suspend fun execute(
        rawReply: String,
        backend: ToolBackend,
        onStep: suspend (LiveToolStep) -> Unit = {}
    ): ExecutionReport {
        val allowed = backend.specs().map { it.name }.toSet()
        val parsed = parseActions(rawReply, allowed)
        val calls = parsed.calls
        val cleaned = parsed.cleanedResponseText
        if (calls.isEmpty()) {
            return ExecutionReport(
                parsedCalls = parsed.malformedMessages.size,
                succeeded = 0,
                failedMessages = parsed.malformedMessages,
                touchedFiles = emptyList(),
                artifacts = emptyList(),
                summaryLines = emptyList(),
                cleanedResponseText = cleaned,
                malformedMessages = parsed.malformedMessages
            )
        }

        val failed = mutableListOf<String>()
        val touched = mutableListOf<String>()
        val artifacts = mutableListOf<ToolArtifact>()
        val summaries = mutableListOf<String>()
        var okCount = 0

        for ((index, call) in calls.withIndex()) {
            val res = try {
                backend.execute(call)
            } catch (t: kotlinx.coroutines.CancellationException) {
                // Stop must stop: never swallow cancellation and carry on with the next action.
                throw t
            } catch (t: Throwable) {
                ToolResult.Error(t.message ?: "Action execution failed")
            }
            // Wrong-typed args (path as an object, content as an array) must not crash here;
            // the executor's validation already reported them, this is only for the step label.
            fun stringArg(key: String): String? =
                call.args.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            val target = stringArg("path") ?: stringArg("name") ?: call.name
            val codeOrContent = stringArg("content")

            when (res) {
                is ToolResult.Ok -> {
                    okCount++
                    if (call.name in setOf("write_file", "edit_file", "append_file", "create_document")) {
                        touched += target
                    }
                    artifacts.addAll(res.artifacts)
                    summaries += "${call.name}($target): ${res.output.take(180)}"
                    onStep(
                        LiveToolStep(
                            toolName = call.name,
                            target = target,
                            language = target.substringAfterLast('.', ""),
                            codeOrOutput = codeOrContent ?: res.output,
                            isWriting = false,
                            round = index + 1,
                            maxRounds = calls.size,
                            failed = false
                        )
                    )
                }
                is ToolResult.Error -> {
                    failed += "${call.name}($target): ${res.message}"
                    onStep(
                        LiveToolStep(
                            toolName = call.name,
                            target = target,
                            language = target.substringAfterLast('.', ""),
                            codeOrOutput = res.message,
                            isWriting = false,
                            round = index + 1,
                            maxRounds = calls.size,
                            failed = true
                        )
                    )
                }
                is ToolResult.Denied -> {
                    failed += "${call.name}($target): ${res.reason}"
                    onStep(
                        LiveToolStep(
                            toolName = call.name,
                            target = target,
                            language = target.substringAfterLast('.', ""),
                            codeOrOutput = res.reason,
                            isWriting = false,
                            round = index + 1,
                            maxRounds = calls.size,
                            failed = true
                        )
                    )
                }
            }
        }

        return ExecutionReport(
            parsedCalls = calls.size + parsed.malformedMessages.size,
            succeeded = okCount,
            failedMessages = parsed.malformedMessages + failed,
            touchedFiles = touched.distinct(),
            artifacts = artifacts,
            summaryLines = summaries,
            cleanedResponseText = cleaned,
            malformedMessages = parsed.malformedMessages
        )
    }
}
