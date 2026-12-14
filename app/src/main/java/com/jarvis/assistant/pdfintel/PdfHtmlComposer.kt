package com.jarvis.assistant.pdfintel

/** Page and output settings that decide how the same document is laid out. */
data class PdfLayoutOptions(
    val pageSize: String = "A4",
    val landscape: Boolean = false,
    val print: Boolean = false,
    val watermark: Boolean = false,
    val language: String = "English",
    val extraCss: String = "",
    /** Which templates' CSS applies (set from the routing result; kept so Change Style can reuse them). */
    val documentTypeId: String? = null,
    val subjectId: String? = null,
    val questionTypeId: String? = null,
)

/**
 * Wraps the model's semantic HTML body in the bundled design: base stylesheet, one theme, the print variant when needed, offline
 * KaTeX/mhchem/Prism and the app's own render script. The model never supplies CSS or scripts, so changing the style later only swaps
 * the theme and the already-generated content is reused.
 */
class PdfHtmlComposer(private val source: PdfAssetSource, private val catalog: PdfCatalog, private val library: PdfLibrary = PdfLibrary(source, catalog)) {

    data class Composed(val html: String, val styleId: String, val warnings: List<String>)

    fun compose(plan: PdfDocumentPlan, styleId: String, options: PdfLayoutOptions, disclaimer: String?, assets: Map<String, String> = emptyMap()): Composed {
        val warnings = mutableListOf<String>()
        var style = styleId
        if (catalog.style(style) == null) { warnings += "style $style unknown; ${PdfCatalog.DEFAULT_STYLE} used"; style = PdfCatalog.DEFAULT_STYLE }
        if (options.print) catalog.printSafeSubstitute(style)?.let { warnings += "$style is screen-first; $it used for print"; style = it }

        val cleaned = PdfHtmlSanitizer.clean(plan.documentHtml)
        if (cleaned.removed.isNotEmpty()) warnings += "removed unsafe content: ${cleaned.removed.joinToString()}"
        // Model-written <style> blocks are dropped so every document is themed by the bundled stylesheets only.
        var body = STYLE_BLOCK.replace(extractBody(cleaned.html), "")
        body = fillAssetSlots(body, plan, assets, warnings)
        val decorated = library.decorate(body, style, warnings)
        body = decorated.first

        val css = StringBuilder()
        fun add(path: String) { source.readText(path)?.let { css.appendLine(it) } ?: run { warnings += "missing stylesheet $path" } }
        add("pdf_runtime/jarvis_pdf_base.css")
        for (c in COMPONENTS) add("pdf_runtime/components/$c.css")
        add("pdf_runtime/themes/$style.css")
        if (options.print) source.readText("pdf_runtime/print_variants/${style}_print.css")?.let { css.appendLine(it) }
        css.appendLine(decorated.second)
        // CSS of the templates for this style, unless the carried CSS from generation time already includes it.
        library.templateCss(options.documentTypeId, style, options.subjectId, options.questionTypeId).let { t -> if (t.isNotBlank() && !options.extraCss.contains(t)) css.appendLine(t) }
        css.appendLine(pageRule(options))
        if (options.extraCss.isNotBlank()) css.appendLine(options.extraCss)

        val lang = LANG_CODE[options.language] ?: "en"
        val dir = if (options.language in RTL) "rtl" else "ltr"
        val title = escape(plan.metadata.title)
        val banner = disclaimer?.let { "<div class=\"disclaimer-banner\" role=\"note\">${escape(it)}</div>" }.orEmpty()
        val watermark = if (options.watermark) "<div class=\"jarvis-watermark running-footer\">Created By Jarvis</div>" else ""
        val html = """<!DOCTYPE html>
<html lang="$lang" dir="$dir"><head><meta charset="utf-8"><title>$title</title>
<meta name="author" content="${escape(plan.metadata.author)}"><meta name="subject" content="${escape(plan.metadata.subject)}">
<meta name="keywords" content="${escape(plan.metadata.keywords.joinToString(", "))}">
<link rel="stylesheet" href="pdf_runtime/vendor/katex/katex.min.css">
<link rel="stylesheet" href="pdf_runtime/vendor/prism/${if (catalog.style(style)?.darkMode == true) "prism-tomorrow" else "prism-light"}.min.css">
<style>
$css</style></head>
<body class="scale-standard">
$banner
$body
$watermark
${scripts()}
</body></html>"""
        return Composed(html, style, warnings)
    }

    private fun extractBody(html: String): String {
        val m = BODY.find(html)
        return m?.groupValues?.get(1) ?: html.replace(Regex("(?is)<!doctype[^>]*>|</?html[^>]*>|<head>.*?</head>"), "")
    }

    private fun fillAssetSlots(body: String, plan: PdfDocumentPlan, assets: Map<String, String>, warnings: MutableList<String>): String {
        var out = body
        for (a in plan.assetRequests) {
            val svg = assets[a.slotId]
            val slot = Regex("(?is)(<figure\\b[^>]*data-slot=\"${Regex.escape(a.slotId)}\"[^>]*>)(.*?)(</figure>)")
            if (!slot.containsMatchIn(out)) continue
            if (svg == null) {
                warnings += "asset ${a.slotId} could not be produced; its slot shows a placeholder"
                out = slot.replace(out) { "${it.groupValues[1]}<div class=\"callout\">Figure unavailable: ${escape(a.caption)}</div>${it.groupValues[3]}" }
            } else {
                val cap = if (a.caption.isNotBlank()) "<figcaption>${escape(a.caption)}</figcaption>" else ""
                out = slot.replace(out) { "${it.groupValues[1]}$svg$cap${it.groupValues[3]}" }
            }
        }
        return out
    }

    private fun scripts(): String = """
<script src="pdf_runtime/vendor/katex/katex.min.js"></script>
<script src="pdf_runtime/vendor/katex/auto-render.min.js"></script>
<script src="pdf_runtime/vendor/katex/mhchem.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-core.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-markup.min.js"></script><script src="pdf_runtime/vendor/prism/prism-css.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-clike.min.js"></script><script src="pdf_runtime/vendor/prism/prism-javascript.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-python.min.js"></script><script src="pdf_runtime/vendor/prism/prism-kotlin.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-java.min.js"></script><script src="pdf_runtime/vendor/prism/prism-c.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-cpp.min.js"></script><script src="pdf_runtime/vendor/prism/prism-bash.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-json.min.js"></script><script src="pdf_runtime/vendor/prism/prism-sql.min.js"></script>
<script src="pdf_runtime/vendor/prism/prism-typescript.min.js"></script>
<script>
window.__jarvisReady = false;
(function () {
  try {
    if (window.renderMathInElement) renderMathInElement(document.body, {
      delimiters: [{left: '$$', right: '$$', display: true}, {left: '\\[', right: '\\]', display: true},
                   {left: '\\(', right: '\\)', display: false}, {left: '$', right: '$', display: false}],
      throwOnError: false, strict: 'ignore'
    });
    if (window.Prism) Prism.highlightAll();
  } catch (e) { window.__jarvisError = String(e); }
  var done = function () { window.__jarvisReady = true; };
  if (document.fonts && document.fonts.ready) document.fonts.ready.then(done, done); else done();
})();
</script>"""

    companion object {
        val COMPONENTS = listOf("callout_admonitions", "tables_pro", "math_and_code", "charts_and_kpis", "covers_and_toc", "headers_footers", "print_pagination", "badges_and_pills", "flashcards_and_planners", "rtl_and_indic_scripts")
        private val STYLE_BLOCK = Regex("<style\\b[^>]*>.*?</style\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val BODY = Regex("<body\\b[^>]*>(.*)</body\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val RTL = setOf("Arabic", "Urdu", "Hebrew", "Persian")
        private val LANG_CODE = mapOf("English" to "en", "Hindi" to "hi", "Bengali" to "bn", "Tamil" to "ta", "Telugu" to "te", "Kannada" to "kn",
            "Malayalam" to "ml", "Gujarati" to "gu", "Punjabi" to "pa", "Arabic" to "ar", "Urdu" to "ur", "Russian" to "ru", "Chinese" to "zh", "Japanese" to "ja", "Korean" to "ko")

        /** CSS page size keyword for [PdfLayoutOptions.pageSize]. */
        fun cssPageSize(size: String): String = when (size.uppercase()) { "A3" -> "A3"; "A5" -> "A5"; "LETTER" -> "letter"; else -> "A4" }

        fun pageRule(o: PdfLayoutOptions): String = "@page { size: ${cssPageSize(o.pageSize)} ${if (o.landscape) "landscape" else "portrait"}; }"

        fun escape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }
}
