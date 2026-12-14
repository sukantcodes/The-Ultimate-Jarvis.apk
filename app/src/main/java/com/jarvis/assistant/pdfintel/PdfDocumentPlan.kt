package com.jarvis.assistant.pdfintel

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class PdfAssetKind { SVG_DIAGRAM, DATA_CHART, LIBRARY_DIAGRAM }

/** A figure the document wants. The model describes it; the app draws it (inline SVG / Chart config), no image model is assumed. */
data class PdfAssetRequest(val slotId: String, val kind: PdfAssetKind, val spec: String, val caption: String, val aspectRatio: String)

/** Counts the model promises it put into the HTML. The validator checks them against the rendered PDF, so omissions cannot be silent. */
data class PdfSelfCheck(val sections: Int, val questions: Int, val equations: Int, val tables: Int)

data class PdfPlanMetadata(
    val title: String,
    val author: String,
    val subject: String,
    val keywords: List<String>,
    val pageSize: String,
    val landscape: Boolean,
    val language: String,
)

/** The validated structured answer of the content-generation step. Rendering and checking depend only on this object. */
data class PdfDocumentPlan(
    val metadata: PdfPlanMetadata,
    val assetRequests: List<PdfAssetRequest>,
    val documentHtml: String,
    val selfCheck: PdfSelfCheck,
)

sealed class PdfPlanResult {
    data class Ok(val plan: PdfDocumentPlan, val warnings: List<String>) : PdfPlanResult()
    data class Invalid(val problems: List<String>) : PdfPlanResult()
}

/** Parses and validates the model's structured response. Never throws; a bad response becomes [PdfPlanResult.Invalid] so it can be retried. */
object PdfDocumentPlanParser {
    const val MAX_HTML_CHARS = 1_500_000
    private val PAGE_SIZES = setOf("A3", "A4", "A5", "LETTER")
    private val SLOT_ID = Regex("[A-Za-z0-9_-]{1,64}")

    fun parse(raw: String): PdfPlanResult {
        val json = extractJson(raw) ?: return PdfPlanResult.Invalid(listOf("the response is not a JSON object"))
        val problems = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val meta = json.optJSONObject("metadata")
        if (meta == null) problems += "missing metadata"
        val html = json.optString("document_html", "")
        if (html.isBlank()) problems += "missing document_html"
        if (html.length > MAX_HTML_CHARS) problems += "document_html is larger than $MAX_HTML_CHARS characters"
        val check = json.optJSONObject("self_check_manifest")
        if (check == null) problems += "missing self_check_manifest"
        if (problems.isNotEmpty() || meta == null || check == null) return PdfPlanResult.Invalid(problems)

        val title = meta.optString("title").trim()
        if (title.isEmpty()) problems += "metadata.title is empty"
        val size = meta.optString("page_size", "A4").trim().uppercase().ifEmpty { "A4" }
        if (size !in PAGE_SIZES) { warnings += "page_size \"$size\" is not supported; A4 is used"; }
        val orientation = meta.optString("orientation", "portrait").lowercase()
        if (orientation != "portrait" && orientation != "landscape") warnings += "orientation \"$orientation\" is not valid; portrait is used"

        val counts = listOf("total_sections", "total_questions", "equations_count", "tables_count")
        for (k in counts) if (!check.has(k) || check.optInt(k, -1) < 0) problems += "self_check_manifest.$k must be a non-negative integer"

        val assets = mutableListOf<PdfAssetRequest>()
        val arr = json.optJSONArray("asset_requests") ?: JSONArray()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: run { problems += "asset_requests[$i] is not an object"; null } ?: continue
            val slot = o.optString("slot_id")
            if (!SLOT_ID.matches(slot)) { problems += "asset_requests[$i].slot_id is invalid"; continue }
            if (!seen.add(slot)) { problems += "asset_requests[$i].slot_id $slot is duplicated"; continue }
            val kind = when (o.optString("type").uppercase()) {
                "SVG_DIAGRAM", "DIAGRAM", "SVG" -> PdfAssetKind.SVG_DIAGRAM
                "DATA_CHART", "CHART" -> PdfAssetKind.DATA_CHART
                "LIBRARY_DIAGRAM", "TEMPLATE_DIAGRAM" -> PdfAssetKind.LIBRARY_DIAGRAM
                else -> { warnings += "asset $slot has an unsupported type and is skipped"; continue }
            }
            assets += PdfAssetRequest(slot, kind, o.optString("spec"), o.optString("caption"), o.optString("aspect_ratio", "16:9"))
        }
        for (a in assets) if (!html.contains("data-slot=\"${a.slotId}\"") && !html.contains("id=\"${a.slotId}\"")) warnings += "no <figure> slot for asset ${a.slotId}"

        if (problems.isNotEmpty()) return PdfPlanResult.Invalid(problems)
        val keywords = meta.optJSONArray("keywords").strings()
        val plan = PdfDocumentPlan(
            PdfPlanMetadata(title, meta.optString("author", "JARVIS").ifBlank { "JARVIS" }, meta.optString("subject"), keywords,
                if (size in PAGE_SIZES) size else "A4", orientation == "landscape", meta.optString("language", "English")),
            assets, html,
            PdfSelfCheck(check.getInt("total_sections"), check.getInt("total_questions"), check.getInt("equations_count"), check.getInt("tables_count")),
        )
        return PdfPlanResult.Ok(plan, warnings)
    }

    /** Models sometimes wrap JSON in prose or a code fence; take the outermost object. */
    fun extractJson(raw: String): JSONObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try { JSONObject(raw.substring(start, end + 1)) } catch (e: JSONException) { null }
    }
}

/**
 * Makes model-written HTML safe and offline-only before it is loaded into a WebView that has JavaScript enabled for the app's own
 * runtime scripts. Scripts, event handlers, remote loads and javascript: URLs are removed.
 */
object PdfHtmlSanitizer {
    data class Result(val html: String, val removed: List<String>)

    private val SCRIPT = Regex("<script\\b[^>]*>.*?</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IFRAME = Regex("<(iframe|object|embed|link|meta http-equiv)\\b[^>]*>(.*?</\\1\\s*>)?", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HANDLER = Regex("\\s+on[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)", RegexOption.IGNORE_CASE)
    private val JS_URL = Regex("(href|src)\\s*=\\s*([\"'])\\s*javascript:[^\"']*\\2", RegexOption.IGNORE_CASE)
    private val REMOTE_SRC = Regex("(src|poster)\\s*=\\s*([\"'])\\s*(https?:)?//[^\"']*\\2", RegexOption.IGNORE_CASE)
    private val CSS_DANGER = Regex("@import\\s+[^;]+;|url\\(\\s*[\"']?\\s*(https?:)?//[^)]*\\)|expression\\s*\\(|behavior\\s*:|javascript:", RegexOption.IGNORE_CASE)
    private val REMOTE_CSS = Regex("@import\\s+[^;]+;|url\\(\\s*[\"']?\\s*(https?:)?//[^)]*\\)", RegexOption.IGNORE_CASE)

    /** Removes remote loads and script hooks from a stylesheet. */
    fun cleanCss(css: String): String = CSS_DANGER.replace(css, "")

    fun clean(html: String): Result {
        val removed = mutableListOf<String>()
        var h = html
        fun strip(rx: Regex, what: String, repl: String = "") { if (rx.containsMatchIn(h)) { removed += what; h = rx.replace(h, repl) } }
        strip(SCRIPT, "script blocks")
        strip(IFRAME, "iframe/object/embed/link tags")
        strip(HANDLER, "inline event handlers")
        strip(JS_URL, "javascript: links")
        strip(REMOTE_SRC, "remote images", "$1=\"\"")
        strip(REMOTE_CSS, "remote CSS loads")
        return Result(h, removed)
    }
}
