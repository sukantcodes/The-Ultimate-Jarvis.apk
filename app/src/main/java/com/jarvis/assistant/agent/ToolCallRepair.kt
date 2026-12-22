package com.jarvis.assistant.agent

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolSpec

/**
 * Weaker models mangle tool calls: a wrong tool name ("bash", "ReadFile"), a wrong argument name ("file" for "path"),
 * numbers sent as text, lists sent as a string. A strong agent does not fail on that, it fixes the call and goes on.
 * Everything here is deterministic and only ever changes a call toward what the registered tool declares.
 */
object ToolCallRepair {

    private val ALIASES = mapOf(
        "bash" to "terminal_run", "shell" to "terminal_run", "sh" to "terminal_run", "run_command" to "terminal_run",
        "run_terminal" to "terminal_run", "execute_command" to "terminal_run", "exec" to "terminal_run", "terminal" to "terminal_run",
        "read" to "read_file", "cat" to "read_file", "view_file" to "read_file", "open_file" to "read_file", "file_read" to "read_file",
        "write" to "write_file", "create_file" to "write_file", "file_write" to "write_file", "save_file" to "write_file",
        "edit" to "edit_file", "str_replace" to "edit_file", "replace_in_file" to "edit_file", "update_file" to "edit_file",
        "ls" to "list_files", "list_dir" to "list_files", "list_directory" to "list_files", "dir" to "list_files",
        "grep" to "search_files", "search" to "search_files", "find_in_files" to "search_files", "glob" to "search_files", "find_files" to "search_files",
        "todo" to "todo_write", "todowrite" to "todo_write", "todo_list" to "todo_write", "update_todos" to "todo_write",
        "websearch" to "web_search", "search_web" to "web_search", "google" to "web_search",
        "fetch" to "web_fetch", "fetch_url" to "web_fetch", "webfetch" to "web_fetch", "http_get" to "web_fetch",
        "delete_file" to "delete_path", "remove_file" to "delete_path", "rm" to "delete_path",
        "mkdir" to "make_directory", "create_directory" to "make_directory", "create_folder" to "make_directory",
        "mv" to "move_path", "rename_file" to "move_path", "move_file" to "move_path",
        "task" to "agent_explore", "agent" to "agent_explore", "subagent" to "agent_explore", "explore" to "agent_explore",
        "review" to "agent_review", "reviewer" to "agent_review", "verify" to "agent_review", "worker" to "agent_worker", "delegate" to "agent_worker",
        // Skills and voice call the phone tools by their voice names; typed chat registers them with a phone_ prefix.
        // An alias only applies when its target is registered, so voice (which has the plain names) is unaffected.
        "open_app" to "phone_open_app", "open_website" to "phone_open_website", "search_in_app" to "phone_search_in_app",
        "inspect_screen" to "phone_inspect_screen", "device_status" to "phone_device_status",
        "media_playback_control" to "phone_media_control", "call_contact" to "phone_call",
        "send_whatsapp_message" to "phone_send_whatsapp", "set_volume" to "phone_set_volume", "set_brightness" to "phone_set_brightness"
    )

    private val PREFIXES = listOf("functions.", "function.", "default_api.", "tools.", "tool.", "api.", "mcp__")

    private val PARAM_ALIASES = mapOf(
        "path" to listOf("file", "filepath", "file_path", "filename", "file_name", "filepath", "directory", "dir", "folder", "location"),
        "content" to listOf("text", "contents", "code", "body", "data", "file_content", "file_text"),
        "command" to listOf("cmd", "script", "shell_command", "bash_command", "commandline"),
        "query" to listOf("q", "search", "search_query", "keywords", "term", "text"),
        "url" to listOf("link", "uri", "address", "href"),
        "target" to listOf("old_string", "old_text", "old", "find", "search_text", "original"),
        "replacement" to listOf("new_string", "new_text", "new", "replace", "replace_with"),
        "todos" to listOf("items", "tasks", "steps", "list", "todo_list"),
        "files" to listOf("paths", "file_list", "file_paths", "targets", "owned_files", "write_paths"),
        "task" to listOf("prompt", "question", "instruction", "goal", "description"),
        "app_name" to listOf("name", "app", "application", "app_title"),
        "contact_or_number" to listOf("contact", "contact_name", "name", "number", "phone", "phone_number", "recipient_name"),
        "recipient_name" to listOf("contact", "contact_name", "name", "recipient", "to")
    )

    private fun norm(s: String): String =
        s.trim().replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase().replace(Regex("[\\s\\-.]+"), "_")

    private fun squash(s: String): String = norm(s).replace("_", "")

    /** The registered tool the model most probably meant, or null when nothing is close enough. */
    fun resolveName(raw: String, known: Collection<String>): String? {
        if (raw.isBlank() || known.isEmpty()) return null
        if (raw in known) return raw
        var n = norm(raw)
        for (p in PREFIXES) if (raw.lowercase().startsWith(p)) { n = norm(raw.substring(p.length)); break }
        if (n in known) return n
        known.firstOrNull { squash(it) == squash(n) }?.let { return it }
        ALIASES[n]?.takeIf { it in known }?.let { return it }
        ALIASES[squash(n)]?.takeIf { it in known }?.let { return it }
        val limit = if (n.length <= 5) 1 else 2
        val scored = known.map { it to distance(squash(n), squash(it)) }.sortedBy { it.second }
        val best = scored.firstOrNull() ?: return null
        val second = scored.getOrNull(1)
        return if (best.second <= limit && (second == null || second.second > best.second)) best.first else null
    }

    /** Names worth showing the model when it asked for a tool that does not exist. */
    fun suggestions(raw: String, known: Collection<String>, max: Int = 5): List<String> {
        val n = squash(raw)
        return known.sortedBy { distance(n, squash(it)) }.take(max)
    }

    fun repair(call: ToolCall, specs: List<ToolSpec>): ToolCall {
        val byName = specs.associateBy { it.name }
        val name = if (call.name in byName) call.name else resolveName(call.name, byName.keys) ?: return call
        val spec = byName[name] ?: return call
        val args = normalizeArgs(spec, call.args)
        return if (name == call.name && args == call.args) call else call.copy(name = name, args = args)
    }

    fun normalizeArgs(spec: ToolSpec, args: JsonObject): JsonObject {
        val out = args.deepCopy()
        // An explicit null for an optional argument means "not supplied"; for a required one it is
        // left in place so validation can report it instead of treating it as a real value.
        for (param in spec.params) {
            if (!param.required && out.get(param.name)?.isJsonNull == true) out.remove(param.name)
        }
        for (p in spec.params) {
            if (!out.has(p.name)) {
                val keys = out.keySet().toList()
                val hit = keys.firstOrNull { squash(it) == squash(p.name) && it != p.name }
                    ?: PARAM_ALIASES[p.name].orEmpty().firstOrNull { a -> keys.any { it.equals(a, true) } && spec.params.none { q -> q.name.equals(a, true) } }
                        ?.let { a -> keys.first { it.equals(a, true) } }
                if (hit != null) { out.add(p.name, out.remove(hit)) }
            }
            val v = out.get(p.name) ?: continue
            coerce(p.type, v)?.let { out.add(p.name, it) }
            // Enum values are canonicalised only on an unambiguous case-insensitive match.
            val ev = out.get(p.name)
            if (p.enumValues.isNotEmpty() && ev != null && ev.isJsonPrimitive && ev.asJsonPrimitive.isString) {
                val hits = p.enumValues.filter { it.equals(ev.asString.trim(), ignoreCase = true) }
                if (hits.size == 1) out.addProperty(p.name, hits[0])
            }
        }
        return out
    }

    private fun coerce(type: String, v: JsonElement): JsonElement? {
        if (v.isJsonNull) return null
        val text = if (v.isJsonPrimitive) v.asString.trim() else null
        return when (type) {
            // Only a whole number written as text is coerced. "3.9" must NOT silently become 3:
            // it stays as-is and validation reports it to the model.
            "integer" -> if (text != null && v.asJsonPrimitive.isString) text.toLongOrNull()?.let { com.google.gson.JsonPrimitive(it) } else null
            "number" -> if (text != null && v.asJsonPrimitive.isString) text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { com.google.gson.JsonPrimitive(it) } else null
            "boolean" -> if (text != null && v.asJsonPrimitive.isString) when (text.lowercase()) {
                "true", "yes", "1" -> com.google.gson.JsonPrimitive(true)
                "false", "no", "0" -> com.google.gson.JsonPrimitive(false)
                else -> null
            } else null
            "array" -> when {
                v.isJsonArray -> null
                text != null && text.startsWith("[") -> runCatching { JsonParser.parseString(text) }.getOrNull()?.takeIf { it.isJsonArray }
                text != null && text.isNotEmpty() -> JsonArray().apply {
                    val parts = if (text.contains('\n')) text.lines() else listOf(text)
                    parts.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
                }
                // Wrapping an object into a one-item array would invent a value the model never sent.
                else -> null
            }
            "object" -> if (text != null && text.startsWith("{")) runCatching { JsonParser.parseString(text) }.getOrNull()?.takeIf { it.isJsonObject } else null
            // string: a number/boolean is unambiguous, but an object/array must never be silently
            // stringified into e.g. file content; validation reports the type mismatch instead.
            else -> if (!v.isJsonPrimitive) null else if (v.asJsonPrimitive.isString) null else com.google.gson.JsonPrimitive(v.asString)
        }
    }

    /**
     * Type/enum/null/range validation against the declared spec, run after [normalizeArgs].
     * Returns human-readable errors for the model; empty means the call may execute. Unknown extra
     * arguments are not rejected here: some handlers legitimately read undeclared optional args,
     * and rejecting them would break working calls (documented limit).
     */
    fun validate(spec: ToolSpec, args: JsonObject): List<String> {
        val errors = ArrayList<String>()
        if (args.has(MALFORMED_ARGS_KEY)) {
            errors += "the tool arguments were not valid JSON, so nothing was executed; re-send the call with a valid JSON object of arguments"
            return errors
        }
        for (p in spec.params) {
            val v = args.get(p.name)
            if (v == null || v.isJsonNull) {
                if (p.required) errors += "missing required argument \"${p.name}\" (${p.type})"
                continue
            }
            val prim = if (v.isJsonPrimitive) v.asJsonPrimitive else null
            when (p.type) {
                "string" -> if (prim == null || !prim.isString) errors += "argument \"${p.name}\" must be a string, got ${kindOf(v)}"
                "boolean" -> if (prim == null || !prim.isBoolean) errors += "argument \"${p.name}\" must be true or false, got ${kindOf(v)}"
                "integer" -> {
                    val n = prim?.takeIf { it.isNumber }?.let { runCatching { it.asBigDecimal }.getOrNull() }
                    if (n == null || n.stripTrailingZeros().scale() > 0) {
                        errors += "argument \"${p.name}\" must be a whole number, got ${kindOf(v)}"
                    } else {
                        val value = runCatching { n.longValueExact() }.getOrNull()
                        if (value == null) errors += "argument \"${p.name}\" is out of range"
                        else rangeError(p.name, value)?.let { errors += it }
                    }
                }
                "number" -> if (prim == null || !prim.isNumber || !prim.asDouble.isFinite()) errors += "argument \"${p.name}\" must be a number, got ${kindOf(v)}"
                "array" -> if (!v.isJsonArray) errors += "argument \"${p.name}\" must be an array, got ${kindOf(v)}"
                "object" -> if (!v.isJsonObject) errors += "argument \"${p.name}\" must be an object, got ${kindOf(v)}"
                else -> Unit // Unknown declared type: do not invent a rule that could block a working tool.
            }
            if (p.enumValues.isNotEmpty() && prim != null && prim.isString && prim.asString !in p.enumValues) {
                errors += "argument \"${p.name}\" must be one of ${p.enumValues.joinToString(", ")}, got \"${prim.asString.take(60)}\""
            }
        }
        return errors
    }

    private fun kindOf(v: JsonElement): String = when {
        v.isJsonNull -> "null"
        v.isJsonArray -> "an array"
        v.isJsonObject -> "an object"
        v.asJsonPrimitive.isString -> "the string \"${v.asString.take(60)}\""
        v.asJsonPrimitive.isBoolean -> "a boolean"
        else -> "the number ${v.asString.take(60)}"
    }

    private fun rangeError(name: String, value: Long): String? = when {
        name == "port" && value !in 1..65535 -> "argument \"port\" must be between 1 and 65535, got $value"
        name == "timeout_seconds" && value !in 1..3600 -> "argument \"timeout_seconds\" must be between 1 and 3600, got $value"
        name in setOf("page", "per_page", "limit", "count", "max_results", "max_messages", "max_threads") && value !in 1..100_000 ->
            "argument \"$name\" must be between 1 and 100000, got $value"
        name.startsWith("max_") && value !in 1..10_000_000 -> "argument \"$name\" must be between 1 and 10000000, got $value"
        name in setOf("minutes", "last_minutes") && value !in 0..10_080 -> "argument \"$name\" must be between 0 and 10080, got $value"
        // Counts/sizes/ids are never negative; seed/step may legitimately be.
        value < 0 && name !in setOf("seed", "step", "offset") -> "argument \"$name\" must not be negative, got $value"
        else -> null
    }

    /** Sentinel arg set by the parsers when the provider sent arguments that were not a JSON object. */
    const val MALFORMED_ARGS_KEY = "__jarvis_malformed_args"

    internal fun distance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
