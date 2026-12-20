package com.jarvis.assistant.tools

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Describes the same tools to different providers and reads their tool requests back, so all share one executor. */
object ToolSchemas {

    private fun parameters(spec: ToolSpec, geminiTypes: Boolean) = JsonObject().apply {
        addProperty("type", if (geminiTypes) "OBJECT" else "object")
        add("properties", JsonObject().apply {
            spec.params.forEach { p ->
                add(p.name, JsonObject().apply {
                    addProperty("type", if (geminiTypes) p.type.uppercase() else p.type)
                    if (p.description.isNotBlank()) addProperty("description", p.description)
                    if (p.enumValues.isNotEmpty()) add("enum", JsonArray().apply { p.enumValues.forEach { add(it) } })
                    if (p.type == "array") add("items", JsonObject().apply { addProperty("type", if (geminiTypes) "STRING" else "string") })
                })
            }
        })
        val required = spec.params.filter { it.required }
        if (required.isNotEmpty() || !geminiTypes) add("required", JsonArray().apply { required.forEach { add(it.name) } })
    }

    /** OpenAI-compatible `tools` array. */
    fun toOpenAi(specs: List<ToolSpec>): JsonArray = JsonArray().apply {
        specs.forEach { s ->
            add(JsonObject().apply {
                addProperty("type", "function")
                add("function", JsonObject().apply {
                    addProperty("name", s.name); addProperty("description", s.description)
                    add("parameters", parameters(s, false))
                })
            })
        }
    }

    /** Gemini `functionDeclarations` array (used by generateContent and the Live API). */
    fun toGemini(specs: List<ToolSpec>): JsonArray = JsonArray().apply {
        specs.forEach { s ->
            add(JsonObject().apply {
                addProperty("name", s.name); addProperty("description", s.description)
                if (s.params.isNotEmpty()) add("parameters", parameters(s, true))
            })
        }
    }

    /** Reads `tool_calls` (or legacy `function_call`) from an OpenAI-compatible assistant message. */
    fun parseOpenAiCalls(message: JsonObject, source: String): List<ToolCall> {
        val arr = message.get("tool_calls")?.takeIf { it.isJsonArray }?.asJsonArray
        if (arr != null) {
            // A malformed entry is kept as a synthetic call so the model gets an error result for
            // that tool_call_id; dropping it would make the next request invalid (unanswered call).
            val list = arr.map { e ->
                val o = e.takeIf { it.isJsonObject }?.asJsonObject
                val fn = o?.get("function")?.takeIf { it.isJsonObject }?.asJsonObject
                val name = fn?.get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ToolCall(
                    o?.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: "call_${System.nanoTime()}",
                    name ?: MALFORMED_CALL_NAME,
                    if (name == null) malformedArgs() else argsOf(fn?.get("arguments")),
                    source
                )
            }
            if (list.isNotEmpty()) return list
        }
        val fn = message.get("function_call")?.takeIf { it.isJsonObject }?.asJsonObject
        if (fn != null) {
            val name = fn.get("name")?.takeIf { it.isJsonPrimitive }?.asString
            if (name != null) {
                return listOf(ToolCall("fcall_${System.nanoTime()}", name, argsOf(fn.get("arguments")), source))
            }
        }
        return emptyList()
    }

    /** Reads `functionCall` parts (generateContent) or a Live API `toolCall.functionCalls` list. */
    fun parseGeminiCalls(functionCalls: JsonArray, source: String): List<ToolCall> = functionCalls.map { e ->
        val o = e.takeIf { it.isJsonObject }?.asJsonObject
        val name = o?.get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        val sig = o?.get("thoughtSignature")?.takeIf { it.isJsonPrimitive }?.asString
        ToolCall(
            id = o?.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: "gcall_${System.nanoTime()}",
            name = name ?: MALFORMED_CALL_NAME,
            args = if (name == null) malformedArgs() else argsOf(o?.get("args")),
            source = source,
            thoughtSignature = sig
        )
    }

    const val MALFORMED_CALL_NAME = "__malformed_tool_call__"

    private fun malformedArgs(): JsonObject = JsonObject().apply {
        addProperty(com.jarvis.assistant.agent.ToolCallRepair.MALFORMED_ARGS_KEY, true)
    }

    /**
     * Arguments that are present but not a JSON object are marked malformed instead of becoming
     * empty args: executing with invented empty arguments can do the wrong thing silently, while
     * the marker makes validation return a correctable error to the model.
     */
    private fun argsOf(e: JsonElement?): JsonObject = try {
        when {
            e == null || e.isJsonNull -> JsonObject()
            e.isJsonObject -> e.asJsonObject
            e.isJsonPrimitive && e.asJsonPrimitive.isString && e.asString.isBlank() -> JsonObject()
            e.isJsonPrimitive && e.asJsonPrimitive.isString ->
                JsonParser.parseString(e.asString).takeIf { it.isJsonObject }?.asJsonObject ?: malformedArgs()
            else -> malformedArgs()
        }
    } catch (ex: Exception) { malformedArgs() }
}
