package com.jarvis.assistant.ui.chat.dynamic

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Versioned, allowlisted dynamic-response protocol. Model output is data only: never HTML/JS/code execution. */
data class DynamicBlock(
    val id: String,
    val type: String,
    val data: JsonObject,
    val actions: List<JsonObject> = emptyList(),
    val citations: List<JsonObject> = emptyList(),
    val stateKey: String? = null,
    val accessibilityLabel: String? = null,
    val fallbackText: String? = null
)

data class DynamicResponse(
    val schemaVersion: String,
    val responseId: String,
    val language: String,
    val mode: String?,
    val status: String,
    val blocks: List<DynamicBlock>,
    val citations: List<JsonObject> = emptyList(),
    val metadata: JsonObject? = null
)

/** The 89 allowlisted types from the spec catalogue (schemas/component-catalogue.json). */
object ComponentRegistry {
    val TYPES: List<String> = listOf(
        "rich_text","step_by_step","faq","definition_card","callout","pros_cons","comparison_table","timeline",
        "formula_card","equation_reaction","flowchart","mind_map","flashcards","quiz","worked_example",
        "labeled_diagram","code_block","terminal_output","code_diff","architecture_diagram","bar_chart",
        "line_chart","pie_donut_chart","statistics_card","map_card","image_gallery","file_card","audio_card",
        "video_card","checklist","document_card","direct_answer","conversational_reply","key_takeaway",
        "clarification","uncertainty_note","citation_source","search_results","news_update","explanation_level",
        "article_summary","document_summary","research_brief","fact_check","source_comparison","glossary",
        "translation_view","transcript","study_guide","product_card","product_comparison","business_card",
        "price_breakdown","recommendation_shortlist","reservation_summary","delivery_status","weather_card",
        "sports_card","conversion_card","travel_itinerary","route_directions","place_map_detail","event_schedule",
        "task_plan","agent_activity","approval_confirmation","reminder_calendar","message_draft","meeting_minutes",
        "poll","budget_breakdown","image_analysis","image_generation_result","ocr_text","spreadsheet_preview",
        "slide_preview","artifact_workspace","creative_moodboard","voice_session","multimodal_input","loading_state",
        "tool_status","error_retry","offline_notice","permission_explanation","safety_boundary","privacy_control",
        "empty_state","unsupported_fallback"
    )
    private val set = TYPES.toSet()
    fun isAllowed(type: String): Boolean = type in set
    val ALLOWED_ACTIONS = setOf("copy","open_url","open_file","open_map","share","download","expand","submit_answer","toggle_check","flip","retry","confirm","cancel","play_media","zoom","navigate")
}

object DynamicResponseParser {
    const val FENCE = "jarvis-ui"
    private val fenced = Regex("(?s)```\\s*jarvis-ui\\s*\\n(.*?)\\n?```")

    data class Extracted(val response: DynamicResponse?, val remainder: String, val partial: Boolean)

    /** Extract a fenced ```jarvis-ui block, a bare JSON envelope, or nothing. Streaming: an open fence yields scaled-back parse attempts. */
    fun extract(raw: String): Extracted {
        if (raw.isBlank()) return Extracted(null, raw, false)
        val m = fenced.find(raw)
        if (m != null) {
            val resp = parseEnvelope(m.groupValues[1].trim())
            val rest = (raw.substring(0, m.range.first) + raw.substring(m.range.last + 1)).trim()
            return Extracted(resp, rest, resp == null)
        }
        val open = raw.indexOf("```" + "jarvis-ui")
        if (open >= 0) return Extracted(tryParsePartial(raw.substring(open)), raw.substring(0, open).trim(), true)
        val t = raw.trimStart()
        if (t.startsWith("{")) {
            val resp = parseEnvelope(t)
            if (resp != null) return Extracted(resp, "", false)
            // Possibly an incomplete envelope while streaming.
            if (looksLikeEnvelope(t)) return Extracted(null, "", true)
        }
        return Extracted(null, raw, false)
    }

    private fun looksLikeEnvelope(t: String) = Regex("\"(blocks|response_id|schema_version)\"\\s*:").containsMatchIn(t)

    fun parseEnvelope(jsonText: String): DynamicResponse? = try {
        val el = JsonParser.parseString(jsonText)
        if (!el.isJsonObject) null else validate(el.asJsonObject)
    } catch (_: Throwable) { null }

    /** Best-effort partial parse while streaming: salvages complete blocks from incomplete JSON. */
    fun tryParsePartial(fragment: String): DynamicResponse? {
        val jsonStart = fragment.indexOf('{'); if (jsonStart < 0) return null
        val body = fragment.substring(jsonStart)
        parseEnvelope(closeJson(body))?.let { return it }
        // Salvage complete "blocks" entries.
        val blocks = salvageBlocks(body)
        if (blocks.isEmpty()) return null
        return DynamicResponse("1.0", "streaming", "en", null, "streaming", blocks)
    }

    private fun salvageBlocks(body: String): List<DynamicBlock> {
        val out = mutableListOf<DynamicBlock>()
        val bi = body.indexOf("\"blocks\""); if (bi < 0) return out
        var i = body.indexOf('[', bi); if (i < 0) return out
        i++
        while (i < body.length && out.size < 89) {
            while (i < body.length && (body[i].isWhitespace() || body[i]==',')) i++
            if (i >= body.length || body[i]==']') break
            if (body[i] != '{') break
            val end = matchingBrace(body, i) ?: break
            try {
                val obj = JsonParser.parseString(body.substring(i, end + 1)).asJsonObject
                toBlock(obj)?.let { if (out.none { b -> b.id == it.id }) out += it }
            } catch (_: Throwable) { }
            i = end + 1
        }
        return out
    }

    private fun matchingBrace(s: String, start: Int): Int? {
        var depth = 0; var inStr = false; var esc = false
        for (j in start until s.length) {
            val c = s[j]
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) { '"' -> inStr = true; '{' -> depth++; '}' -> { depth--; if (depth == 0) return j } }
        }
        return null
    }

    fun closeJson(s: String): String {
        val stack = ArrayDeque<Char>(); var inStr = false; var esc = false
        for (c in s) {
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) { '"' -> inStr = true; '{','[' -> stack.addLast(c); '}',']' -> if (stack.isNotEmpty()) stack.removeLast() }
        }
        val sb = StringBuilder(s)
        if (inStr) sb.append('"')
        while (stack.isNotEmpty()) sb.append(if (stack.removeLast() == '{') '}' else ']')
        return sb.toString()
    }

    fun validate(root: JsonObject): DynamicResponse? {
        val version = root.str("schema_version") ?: return null
        if (version != "1.0") return null
        val rid = root.str("response_id")?.takeIf { it.isNotBlank() } ?: return null
        val lang = root.str("language")?.takeIf { it.length >= 2 } ?: "en"
        val blocksEl = root.getAsJsonArray("blocks") ?: return null
        val blocks = mutableListOf<DynamicBlock>(); val seenIds = mutableSetOf<String>()
        for (el in blocksEl) {
            if (!el.isJsonObject) continue
            val b = toBlock(el.asJsonObject) ?: continue
            if (!seenIds.add(b.id)) continue // duplicate-block prevention
            blocks += b
            if (blocks.size >= 200) break // hard cap: one answer never needs more cards than this
        }
        if (blocks.isEmpty()) return null
        return DynamicResponse(version, rid, lang, root.str("mode"), root.str("status") ?: "complete", blocks,
            root.arrObjs("citations").take(50), if (root.has("metadata") && root.get("metadata").isJsonObject) root.getAsJsonObject("metadata") else null)
    }

    private fun toBlock(o: JsonObject): DynamicBlock? {
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val type = o.str("type") ?: return null
        if (!ComponentRegistry.isAllowed(type)) return null
        val data = if (o.has("data") && o.get("data").isJsonObject) o.getAsJsonObject("data") else JsonObject()
        val actions = o.arrObjs("actions").filter { a ->
            val k = a.str("kind") ?: a.str("type") ?: a.str("action")
            k != null && k in ComponentRegistry.ALLOWED_ACTIONS
        }
        val acc = if (o.has("accessibility") && o.get("accessibility").isJsonObject) o.getAsJsonObject("accessibility").str("label") else null
        return DynamicBlock(id, type, data, actions, o.arrObjs("citations").take(20), o.str("state_key"), acc, o.str("fallback") ?: o.str("fallback_text"))
    }

    fun JsonObject.str(k: String): String? = if (has(k) && get(k).isJsonPrimitive && getAsJsonPrimitive(k).isString) get(k).asString else null
    fun JsonObject.num(k: String): Double? = if (has(k) && get(k).isJsonPrimitive && getAsJsonPrimitive(k).isNumber) get(k).asDouble else null
    fun JsonObject.bool(k: String): Boolean? = if (has(k) && get(k).isJsonPrimitive && getAsJsonPrimitive(k).isBoolean) get(k).asBoolean else null
    fun JsonObject.arrObjs(k: String): List<JsonObject> {
        val a = getAsJsonArray(k) ?: return emptyList()
        return a.filter { it.isJsonObject }.map { it.asJsonObject }
    }
    fun JsonObject.strArr(k: String): List<String> {
        val a = getAsJsonArray(k) ?: return emptyList()
        return a.filter { it.isJsonPrimitive && it.asJsonPrimitive.isString }.map { it.asString }
    }
    fun JsonObject.obj(k: String): JsonObject? = if (has(k) && get(k).isJsonObject) getAsJsonObject(k) else null
    fun JsonObject.text(vararg keys: String): String? = keys.firstNotNullOfOrNull { str(it) }
    fun JsonElement.asText(): String = when {
        isJsonPrimitive -> { val p = asJsonPrimitive; when { p.isString -> p.asString; p.isBoolean -> p.asBoolean.toString(); p.isNumber -> p.asString; else -> "" } }
        isJsonObject -> asJsonObject.text("text","content","value","label","title","name") ?: ""
        else -> ""
    }
    fun JsonArray.strings(): List<String> = filter { it.isJsonPrimitive || it.isJsonObject }.map { it.asText() }.filter { it.isNotBlank() }

    /** Code-family types Ask mode must never render: the guard strips them from the envelope before display/storage. */
    val ASK_FORBIDDEN_TYPES: Set<String> = setOf("code_block", "terminal_output", "code_diff", "architecture_diagram")

    /** Ask-mode enforcement: remove code-family blocks from any envelope in [raw]; surrounding prose is kept. */
    fun filterCodeFamilyFromRaw(raw: String): String {
        if (!raw.contains(FENCE)) return raw
        val ex = extract(raw)
        val resp = ex.response ?: return raw
        if (resp.blocks.none { it.type in ASK_FORBIDDEN_TYPES }) return raw
        val kept = resp.copy(blocks = resp.blocks.filterNot { it.type in ASK_FORBIDDEN_TYPES })
        if (kept.blocks.isEmpty()) return ex.remainder
        val fence = "```" + FENCE + "\n" + kept.toEnvelopeJson() + "\n```"
        val closed = fenced.find(raw)
        return if (closed != null) {
            raw.substring(0, closed.range.first) + fence + raw.substring(closed.range.last + 1)
        } else {
            listOf(ex.remainder, fence).filter { it.isNotBlank() }.joinToString("\n\n")
        }
    }
}

/** Rebuilds the wire envelope (used when Ask mode removes code-family blocks). */
fun DynamicResponse.toEnvelopeJson(): String {
    val root = JsonObject()
    root.addProperty("schema_version", schemaVersion)
    root.addProperty("response_id", responseId)
    root.addProperty("language", language)
    mode?.let { root.addProperty("mode", it) }
    root.addProperty("status", status)
    val arr = JsonArray()
    for (b in blocks) {
        val o = JsonObject()
        o.addProperty("id", b.id); o.addProperty("type", b.type)
        o.add("data", b.data.deepCopy())
        if (b.actions.isNotEmpty()) { val a = JsonArray(); b.actions.forEach { a.add(it.deepCopy()) }; o.add("actions", a) }
        if (b.citations.isNotEmpty()) { val c = JsonArray(); b.citations.forEach { c.add(it.deepCopy()) }; o.add("citations", c) }
        b.stateKey?.let { o.addProperty("state_key", it) }
        b.accessibilityLabel?.let { acc -> val o2 = JsonObject(); o2.addProperty("label", acc); o.add("accessibility", o2) }
        b.fallbackText?.let { o.addProperty("fallback", it) }
        arr.add(o)
    }
    root.add("blocks", arr)
    if (citations.isNotEmpty()) { val c = JsonArray(); citations.forEach { c.add(it.deepCopy()) }; root.add("citations", c) }
    metadata?.let { root.add("metadata", it.deepCopy()) }
    return com.google.gson.Gson().toJson(root)
}

private fun JsonObject.firstString(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { k ->
        if (has(k) && get(k).isJsonPrimitive && get(k).asJsonPrimitive.isString) get(k).asString else null
    }

/** Plain-language rendering for copy/save/speech: titles and prose only, never code or raw JSON. */
fun DynamicResponse.spokenText(): String {
    val parts = mutableListOf<String>()
    for (b in blocks) {
        val d = b.data
        d.firstString("title", "heading", "term")?.let { parts += it }
        d.firstString("text", "content", "body", "answer", "definition", "summary", "message", "description")?.let { parts += it }
        b.fallbackText?.let { parts += it }
    }
    return parts.joinToString(". ").replace(Regex("\\s+"), " ").trim()
}


/**
 * The words of an envelope that holds only plain-text blocks (a greeting, a one-line answer, a prose
 * explanation), or null when it carries real cards. Such a reply is shown as ordinary chat text inside the
 * bubble: no card, no icon, no copy chip.
 */
fun DynamicResponse.plainTextIfSimple(): String? {
    if (blocks.isEmpty()) return null
    val parts = ArrayList<String>()
    for (block in blocks) {
        val keys = when (block.type) {
            "conversational_reply", "rich_text" -> listOf("content", "text", "body")
            "direct_answer" -> listOf("answer", "text", "content")
            else -> return null
        }
        var text: String? = null
        for (key in keys) {
            val el = block.data.get(key)
            if (el != null && el.isJsonPrimitive && el.asJsonPrimitive.isString && el.asString.isNotBlank()) {
                text = el.asString
                break
            }
        }
        if (text == null) text = block.fallbackText?.takeIf { it.isNotBlank() }
        if (text == null) return null
        parts += text.trim()
    }
    return parts.joinToString("\n\n")
}
