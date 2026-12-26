package com.jarvis.assistant.provider

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Wraps the full [ToolBackend] so only a compact core + prompt-matched subset of tool schemas
 * is sent up front (target <= 4k tokens). Any remaining tool can be discovered via [TOOL_SEARCH]
 * and unlocked for subsequent rounds via [TOOL_LOAD], avoiding sending ~185 schemas (~19k tokens)
 * on every request — especially for non-Latin scripts such as Devanagari.
 */
class LazyToolBackend(
    private val inner: ToolBackend,
    initialAllowed: Set<String>
) : ToolBackend {

    private val activeNames = ConcurrentHashMap.newKeySet<String>().apply {
        addAll(initialAllowed)
        add(TOOL_SEARCH)
        add(TOOL_LOAD)
    }

    private val searchSpec = ToolSpec(
        name = TOOL_SEARCH,
        description = "Search all available JARVIS tools by keyword (e.g. gmail, maps, github, alarm, pdf, phone) to discover tool names not yet loaded.",
        params = listOf(
            ToolParam("query", "string", "Keywords describing the capability you need.", required = true),
            ToolParam("limit", "integer", "Max results (default 15, max 30).")
        ),
        risk = Risk.READ,
        group = "meta"
    )

    private val loadSpec = ToolSpec(
        name = TOOL_LOAD,
        description = "Load one or more discovered tools by exact name (comma-separated) so you can call them in the next round.",
        params = listOf(
            ToolParam("names", "string", "Comma-separated tool names returned by tool_search.", required = true)
        ),
        risk = Risk.READ,
        group = "meta"
    )

    /** Returns only currently active specs plus [TOOL_SEARCH] and [TOOL_LOAD] when hidden tools exist. */
    override fun specs(): List<ToolSpec> {
        val all = inner.specs()
        val hasHidden = all.any { it.name !in activeNames }
        val active = all.filter { it.name in activeNames }
        return if (hasHidden) active + searchSpec + loadSpec else active
    }

    /** Full catalog size (for diagnostics and debug token logs). */
    fun totalRegisteredCount(): Int = inner.specs().size

    override suspend fun execute(call: ToolCall): ToolResult = when (call.name) {
        TOOL_SEARCH -> handleSearch(call.args)
        TOOL_LOAD -> handleLoad(call.args)
        else -> {
            if (call.name !in activeNames) {
                // If the model already knows the exact registered name, surface a clear hint to load or allow safe read?
                val exists = inner.specs().any { it.name == call.name }
                if (exists) {
                    activeNames += call.name
                    inner.execute(call)
                } else {
                    ToolResult.Error("Tool '${call.name}' is not available. Call $TOOL_SEARCH first to find valid tool names.")
                }
            } else {
                inner.execute(call)
            }
        }
    }

    private fun handleSearch(args: JsonObject): ToolResult {
        val query = args.get("query")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().trim().lowercase(Locale.ROOT)
        val limit = (args.get("limit")?.takeIf { it.isJsonPrimitive }?.asInt ?: 15).coerceIn(1, 30)
        val tokens = query.split(Regex("[^a-z0-9_\\u0900-\\u097F]+")).filter { it.length >= 2 }
        val all = inner.specs()
        val scored = all.mapNotNull { spec ->
            val hayName = spec.name.lowercase(Locale.ROOT)
            val hayGroup = spec.group.lowercase(Locale.ROOT)
            val hayDesc = spec.description.lowercase(Locale.ROOT)
            val score = if (tokens.isEmpty()) 1 else tokens.sumOf { t ->
                var s = 0
                if (hayName.contains(t)) s += 5
                if (hayGroup.contains(t)) s += 4
                if (hayDesc.contains(t)) s += 2
                s
            }
            if (score > 0) score to spec else null
        }.sortedWith(compareByDescending<Pair<Int, ToolSpec>> { it.first }.thenBy { it.second.name })
            .take(limit)

        if (scored.isEmpty()) {
            val groups = all.map { it.group }.distinct().sorted().joinToString(", ")
            return ToolResult.Ok("No tools matched '$query'. Available groups: $groups")
        }
        val lines = scored.joinToString("\n") { (_, spec) ->
            val state = if (spec.name in activeNames) "[loaded]" else "[hidden]"
            "- ${spec.name} ($state, group=${spec.group}): ${spec.description.take(110)}"
        }
        return ToolResult.Ok(
            "Matching tools (${scored.size}):\n$lines\nCall $TOOL_LOAD with names=\"tool1,tool2\" to activate hidden tools."
        )
    }

    private fun handleLoad(args: JsonObject): ToolResult {
        val raw = args.get("names")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val requested = raw.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (requested.isEmpty()) return ToolResult.Error("Provide at least one tool name in 'names'.")
        val availableByName = inner.specs().associateBy { it.name }
        val loaded = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for (name in requested) {
            if (availableByName.containsKey(name)) {
                activeNames += name
                loaded += name
            } else {
                missing += name
            }
        }
        return buildString {
            if (loaded.isNotEmpty()) append("Loaded tools: ${loaded.joinToString(", ")}. They are now available to call in the next round.")
            if (missing.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("Unknown tools: ${missing.joinToString(", ")}.")
            }
        }.let { if (loaded.isNotEmpty()) ToolResult.Ok(it) else ToolResult.Error(it) }
    }

    companion object {
        const val TOOL_SEARCH = "tool_search"
        const val TOOL_LOAD = "tool_load"
    }
}
