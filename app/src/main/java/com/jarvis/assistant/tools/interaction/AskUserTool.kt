package com.jarvis.assistant.tools.interaction

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.builtin.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One-tap Options Widget (Section F #1): lets the model offer 2–4 crisp tappable choices
 * directly inside the chatbox. Tapping a chip sends that answer as the user's message;
 * typing a custom answer always remains possible.
 */
data class AskUserPrompt(
    val id: String,
    val question: String,
    val choices: List<String>,
    val createdAtMs: Long = System.currentTimeMillis()
)

object AskUserPromptBus {
    private val _activePrompt = MutableStateFlow<AskUserPrompt?>(null)
    val activePrompt: StateFlow<AskUserPrompt?> = _activePrompt.asStateFlow()

    fun show(question: String, choices: List<String>): AskUserPrompt? {
        val cleanQ = question.trim()
        val cleanChoices = choices.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(4)
        if (cleanQ.isEmpty() || cleanChoices.size < 2) return null
        val prompt = AskUserPrompt(
            id = "ask_${System.currentTimeMillis()}",
            question = cleanQ,
            choices = cleanChoices
        )
        _activePrompt.value = prompt
        return prompt
    }

    fun consume(promptId: String? = null) {
        val current = _activePrompt.value ?: return
        if (promptId == null || current.id == promptId) {
            _activePrompt.value = null
        }
    }
}

object AskUserTool : Tool {
    override val spec = ToolSpec(
        name = "ask_user",
        description = "Ask the user a short question with 2 to 4 one-tap choices rendered as chips in chat. Never use for long prose; typing remains available.",
        params = listOf(
            ToolParam("question", "string", required = true, description = "Short clear question to show above the chips."),
            ToolParam("choices", "array", required = true, description = "2 to 4 concise answer strings (also accepts comma-separated string).")
        ),
        risk = Risk.READ,
        group = "agent"
    )

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val question = args.str("question").orEmpty()
        val parsedChoices = parseChoices(args)
        if (question.isBlank() || parsedChoices.size < 2) {
            return ToolResult.Error("ask_user needs a question and 2-4 non-empty choices.")
        }
        val prompt = AskUserPromptBus.show(question, parsedChoices)
            ?: return ToolResult.Error("Invalid ask_user payload.")
        return ToolResult.Ok(
            "Displayed options widget (${prompt.choices.size} chips): ${prompt.choices.joinToString(" | ")}. Wait for the user's tap or typed reply."
        )
    }

    /** Parses choices from either a JSON array or a fallback comma/pipe-delimited string. */
    fun parseChoices(args: JsonObject): List<String> {
        val el = args.get("choices") ?: return emptyList()
        return when {
            el.isJsonArray -> {
                val arr: JsonArray = el.asJsonArray
                arr.mapNotNull { runCatching { it.asString.trim() }.getOrNull() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(4)
            }
            el.isJsonPrimitive -> {
                el.asString.split("|", ",", ";")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(4)
            }
            else -> emptyList()
        }
    }
}
