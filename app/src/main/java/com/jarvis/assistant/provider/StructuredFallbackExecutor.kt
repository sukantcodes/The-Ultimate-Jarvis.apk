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

    private val actionTagRegex = Regex("""<jarvis_action>\s*(\{[\s\S]*?\})\s*</jarvis_action>""")
    private val safeFallbackTools = setOf(
        "project_create", "write_file", "edit_file", "append_file", "make_directory",
        "create_document", "generate_pdf_report", "create_archive",
        "project_check", "project_validate_browser", "preview_start",
        "inspect_3d_model", "asset_search", "asset_import", "creation_skill_select"
    )

    fun buildPromptInstruction(specs: List<ToolSpec>): String {
        val offered = specs.filter { it.name in safeFallbackTools }.take(12)
        return buildString {
            appendLine("[CAPABILITY-AWARE STRUCTURED ACTION MODE]")
            appendLine("The currently selected model does not expose native function-calling tools. Do NOT stop at plain advice if files or documents were requested.")
            appendLine("Emit executable actions using exact <jarvis_action>{\"tool\":\"...\",\"args\":{...}}</jarvis_action> XML tags containing valid JSON (no comments), OR path-tagged code blocks like ```html:projects/my-site/index.html .")
            appendLine("Available structured actions:")
            offered.forEach { s ->
                val req = s.params.filter { it.required }.joinToString(", ") { it.name }
                appendLine("- ${s.name}(required: ${req.ifBlank { "none" }}): ${s.description.take(120)}")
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
        val cleanedResponseText: String
    )

    fun extractCalls(rawReply: String, allowedNames: Set<String>): Pair<List<ToolCall>, String> {
        val calls = mutableListOf<ToolCall>()
        var idx = 0

        for (match in actionTagRegex.findAll(rawReply)) {
            val jsonText = match.groupValues[1].trim()
            val obj = runCatching { JsonParser.parseString(jsonText).asJsonObject }.getOrNull() ?: continue
            val toolName = obj.get("tool")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (toolName.isEmpty() || toolName !in safeFallbackTools || toolName !in allowedNames) continue
            val args = obj.getAsJsonObject("args") ?: JsonObject()
            calls += ToolCall("fallback_${++idx}", toolName, args, "structured-fallback")
        }

        if (calls.isEmpty() && "write_file" in allowedNames) {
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

        val cleaned = rawReply.replace(actionTagRegex, "").trim()
        return calls to cleaned
    }

    suspend fun execute(
        rawReply: String,
        backend: ToolBackend,
        onStep: suspend (LiveToolStep) -> Unit = {}
    ): ExecutionReport {
        val allowed = backend.specs().map { it.name }.toSet()
        val (calls, cleaned) = extractCalls(rawReply, allowed)
        if (calls.isEmpty()) {
            return ExecutionReport(0, 0, emptyList(), emptyList(), emptyList(), emptyList(), cleaned)
        }

        val failed = mutableListOf<String>()
        val touched = mutableListOf<String>()
        val artifacts = mutableListOf<ToolArtifact>()
        val summaries = mutableListOf<String>()
        var okCount = 0

        for ((index, call) in calls.withIndex()) {
            val res = try {
                backend.execute(call)
            } catch (t: Throwable) {
                ToolResult.Error(t.message ?: "Action execution failed")
            }
            val target = call.args.get("path")?.takeIf { !it.isJsonNull }?.asString
                ?: call.args.get("name")?.takeIf { !it.isJsonNull }?.asString
                ?: call.name
            val codeOrContent = call.args.get("content")?.takeIf { !it.isJsonNull }?.asString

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
            parsedCalls = calls.size,
            succeeded = okCount,
            failedMessages = failed,
            touchedFiles = touched.distinct(),
            artifacts = artifacts,
            summaryLines = summaries,
            cleanedResponseText = cleaned
        )
    }
}
