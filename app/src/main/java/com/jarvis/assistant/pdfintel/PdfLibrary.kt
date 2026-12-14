package com.jarvis.assistant.pdfintel

import org.json.JSONObject
import java.net.URLEncoder

/** Colours a chart is drawn in, from the style's own chart kit. */
data class PdfChartTheme(val series: List<String>, val text: String, val grid: String) {
    companion object { val DEFAULT = PdfChartTheme(listOf("#2563EB", "#0D9488", "#F59E0B", "#DC2626", "#7C3AED", "#0284C7"), "#111111", "#CBD5E1") }
}

/** Template examples for the prompt and the CSS those templates rely on. */
data class PdfTemplateExamples(val promptText: String, val css: String, val used: List<String>)

/**
 * Everything bundled besides prompts and CSS themes, looked up by convention: per-style dividers, banners, cover art, patterns and frames,
 * palette-matched icons, step markers and badges, ready-made subject diagrams, per-style chart themes and the HTML templates. Every
 * lookup is by file name, loads one small file, and returns null when it is missing so a document is never blocked by a missing ornament.
 */
class PdfLibrary(private val source: PdfAssetSource, private val catalog: PdfCatalog) {

    private val palettes: Map<String, String> by lazy {
        val o = runCatching { JSONObject(source.readText("catalog/style_palettes.json").orEmpty()).getJSONObject("palettes") }.getOrNull()
        o?.keys()?.asSequence()?.associateWith { o.getString(it) }.orEmpty()
    }

    fun palette(styleId: String): String = palettes[styleId] ?: "slate_minimal"

    // ---- decorations ------------------------------------------------------------------------------------------------------------

    enum class Decoration(val dir: String, val prefix: String) {
        DIVIDER("dividers", "divider_"), BANNER("headers_and_banners", "banner_"), COVER_ART("cover_artworks", "cover_style_"),
        PATTERN("patterns", "pattern_"), FRAME("frames_and_borders", "frame_"),
    }

    /** The style's own decoration as a safe, size-free SVG, or null. */
    fun decoration(kind: Decoration, styleId: String): String? = svg("svg_assets/${kind.dir}/${kind.prefix}$styleId.svg")

    fun icon(palette: String, name: String): String? = if (isToken(name)) svg("svg_assets/icons/$palette/icon_$name.svg") else null
    fun badge(palette: String, name: String): String? = if (isToken(name)) svg("svg_assets/badges_and_stamps/$palette/badge_$name.svg") else null

    /** `circle-3` -> step_circle_03. */
    fun step(palette: String, token: String): String? {
        val m = Regex("([a-z]+)-(\\d{1,2})").matchEntire(token) ?: return null
        return svg("svg_assets/step_markers/$palette/step_${m.groupValues[1]}_${m.groupValues[2].padStart(2, '0')}.svg")
    }

    fun iconNames(palette: String) = names("svg_assets/icons/$palette", "icon_")
    fun badgeNames(palette: String) = names("svg_assets/badges_and_stamps/$palette", "badge_")
    fun stepShapes(palette: String): List<String> = source.list("svg_assets/step_markers/$palette").mapNotNull { Regex("step_([a-z]+)_\\d+\\.svg").matchEntire(it)?.groupValues?.get(1) }.distinct()

    // ---- named ornaments, patterns and cover artworks (not tied to one style) --------------------------------------------------

    /** Free-standing pieces such as a signature block, CAD title block, ceremonial border or section divider. */
    fun ornamentNames() = source.list("svg_assets/frames_and_borders").filter { !it.startsWith("frame_") && it.endsWith(".svg") }.map { it.removeSuffix(".svg") }
    fun ornament(name: String): String? = if (isToken(name) && name in ornamentNames()) svg("svg_assets/frames_and_borders/$name.svg", keepSize = true) else null

    /** Background patterns such as graph paper or lined notebook (the per-style patterns are applied automatically). */
    fun patternNames(): List<String> {
        val styles = catalog.styles.map { it.id }.toSet()
        return source.list("svg_assets/patterns").filter { it.endsWith(".svg") }.map { it.removePrefix("pattern_").removeSuffix(".svg") }.filter { it !in styles }
    }
    fun pattern(name: String): String? = if (isToken(name) && name in patternNames()) svg("svg_assets/patterns/pattern_$name.svg", keepSize = true) else null

    /** Cover artworks by theme (educational, technical, luxury gold atelier...). Without a choice the style's own artwork is used. */
    fun coverArtNames() = source.list("svg_assets/cover_artworks").filter { it.startsWith("cover_") && !it.startsWith("cover_style_") && it.endsWith(".svg") }.map { it.removePrefix("cover_").removeSuffix(".svg") }
    fun coverArt(name: String): String? = if (isToken(name) && name in coverArtNames()) svg("svg_assets/cover_artworks/cover_$name.svg") else null

    // ---- ready-made subject diagrams ---------------------------------------------------------------------------------------------

    /** Diagram template ids that suit [subjectId] plus the generic ones (frameworks, flow and concept diagrams). */
    fun diagramIds(subjectId: String?): List<String> {
        val prefixes = setOfNotNull(SUBJECT_PREFIX[subjectId], "fw", "diagram")
        return source.list("svg_assets/diagram_templates").map { it.removeSuffix(".svg") }.filter { it.substringBefore('_') in prefixes }
    }

    fun diagram(id: String): String? = if (isToken(id)) svg("svg_assets/diagram_templates/$id.svg", keepSize = true) else null

    // ---- chart themes ------------------------------------------------------------------------------------------------------------

    fun chartTheme(styleId: String): PdfChartTheme {
        // Accessible styles use the colour-blind-safe kit; a style without its own kit falls back to the theme of its palette.
        val candidates = buildList {
            if (styleId.startsWith("accessible")) add("chart_theme_okabe_ito_colorblind_safe")
            add("chart_style_$styleId")
            add(PALETTE_CHART_THEME[palette(styleId)] ?: "chart_theme_swiss_minimal")
        }
        val o = candidates.firstNotNullOfOrNull { name -> runCatching { JSONObject(source.readText("chart_kits/$name.json").orEmpty()).getJSONObject("chartjs") }.getOrNull() } ?: return PdfChartTheme.DEFAULT
        val colors = o.optJSONArray("backgroundColor").strings().filter { HEX.matches(it) }
        return PdfChartTheme(colors.ifEmpty { PdfChartTheme.DEFAULT.series }, o.optString("color").takeIf { HEX.matches(it) } ?: PdfChartTheme.DEFAULT.text,
            o.optString("borderColor").takeIf { HEX.matches(it) } ?: PdfChartTheme.DEFAULT.grid)
    }

    // ---- templates ---------------------------------------------------------------------------------------------------------------

    /** CSS used by every template of this style and document, so classes copied from the examples render. Bundled, so trusted but still cleaned. */
    fun templateCss(docTypeId: String?, styleId: String, subjectId: String?, questionTypeId: String?): String =
        templatePaths(docTypeId, styleId, subjectId, questionTypeId).mapNotNull { source.readText(it) }.flatMap { html -> STYLE.findAll(html).map { it.groupValues[1] }.toList() }
            .joinToString("\n") { PdfHtmlSanitizer.cleanCss(it) }.trim()

    /** Short structure examples for the prompt: cover, document type, question type, subject and style showcase. */
    fun examples(docTypeId: String?, styleId: String, subjectId: String?, questionTypeId: String?): PdfTemplateExamples {
        val sb = StringBuilder()
        val used = ArrayList<String>()
        for (path in templatePaths(docTypeId, styleId, subjectId, questionTypeId)) {
            val html = source.readText(path) ?: continue
            val body = bodyOf(html).take(MAX_EXAMPLE).let { cut -> cut.substring(0, (cut.lastIndexOf('>') + 1).coerceAtLeast(0)) }
            if (body.isBlank() || sb.length + body.length > MAX_TOTAL) continue
            sb.appendLine("--- ${path.substringAfter("templates/")} ---").appendLine(body)
            used += path
        }
        val css = templateCss(docTypeId, styleId, subjectId, questionTypeId)
        val text = if (used.isEmpty()) "" else "=== STRUCTURE EXAMPLES (copy their structure and class names; replace ALL placeholder text with real content) ===\n$sb"
        return PdfTemplateExamples(text, css, used)
    }

    private fun templatePaths(docTypeId: String?, styleId: String, subjectId: String?, questionTypeId: String?): List<String> {
        val family = catalog.documentType(docTypeId)?.familyId
        return listOfNotNull(
            "templates/covers/${styleId}_cover.html", family?.let { "templates/covers/cover_$it.html" },
            docTypeId?.let { "templates/starters/template_${STARTER_BY_DOC[it]}.html" }, "templates/starters/template_$styleId.html",
            docTypeId?.let { "templates/document_types/$it.html" }, questionTypeId?.let { "templates/questions/$it.html" },
            subjectId?.let { "templates/subjects/$it.html" }, "templates/styles/${styleId}_showcase.html",
        ).filter { source.exists(it) }.distinct()
    }

    // ---- applying decorations to a document body --------------------------------------------------------------------------------

    /** Returns the body with this style's dividers, banner, cover art and tokens applied, and the CSS those need. */
    fun decorate(body: String, styleId: String, warnings: MutableList<String>): Pair<String, String> {
        var out = body
        val pal = palette(styleId)
        val css = StringBuilder(DECOR_CSS)
        decoration(Decoration.DIVIDER, styleId)?.let { d -> out = HR.replace(out) { "<div class=\"jv-divider\" aria-hidden=\"true\">$d</div>" } }
        out = ORNAMENT.replace(out) { m -> ornament(m.groupValues[2])?.let { "<div class=\"jv-ornament\" aria-hidden=\"true\">$it</div>" } ?: run { warnings += "unknown ornament \"${m.groupValues[2]}\" was left out"; "" } }
        out = PATTERN_ATTR.replace(out) { m ->
            val uri = pattern(m.groupValues[2])?.let { dataUri(it) }
            if (uri == null) { warnings += "unknown pattern \"${m.groupValues[2]}\" was left out"; m.groupValues[1] + m.groupValues[3] }
            else "${m.groupValues[1]} style=\"background-image:url('$uri');background-size:auto\"${m.groupValues[3]}"
        }
        val hasCover = COVER.containsMatchIn(out)
        if (hasCover) {
            val slot = COVER_ART_SLOT.find(out)
            val named = slot?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { coverArt(it) }
            val art = named ?: decoration(Decoration.COVER_ART, styleId)
            if (art != null) out = if (slot != null) out.replaceFirst(slot.value, "<div class=\"jv-cover-art\" aria-hidden=\"true\">$art</div>")
                                   else COVER.find(out)!!.let { m -> out.substring(0, m.range.last + 1) + "<div class=\"jv-cover-art\" aria-hidden=\"true\">$art</div>" + out.substring(m.range.last + 1) }
            val layers = listOfNotNull(Decoration.FRAME, Decoration.PATTERN).mapNotNull { k -> decoration(k, styleId)?.let { dataUri(it) } }
            if (layers.isNotEmpty()) css.appendLine(".cover-page{background-image:${layers.joinToString(",") { "url(\"$it\")" }};background-repeat:no-repeat,repeat;background-size:100% 100%,auto;}")
        } else decoration(Decoration.BANNER, styleId)?.let { out = "<div class=\"jv-banner\" aria-hidden=\"true\">$it</div>\n$out" }
        out = TOKEN.replace(out) { m ->
            val (kind, name) = m.groupValues[2] to m.groupValues[3]
            // Items on a dark background ask for the white set with data-tone="light".
            val p = if (m.value.contains("data-tone=\"light\"")) LIGHT_PALETTE else pal
            val svg = when (kind) { "icon" -> icon(p, name); "step" -> step(p, name); else -> badge(p, name) }
            if (svg == null) { warnings += "unknown $kind \"$name\" was left out"; "" } else "<span class=\"jv-$kind\" role=\"img\" aria-label=\"${PdfHtmlComposer.escape(name)}\">$svg</span>"
        }
        return out to css.toString()
    }

    // ---- helpers -----------------------------------------------------------------------------------------------------------------

    private fun svg(path: String, keepSize: Boolean = false): String? {
        val raw = source.readText(path) ?: return null
        val clean = PdfAssetResolver.cleanSvg(raw) ?: return null
        return if (keepSize) PdfAssetResolver.responsive(clean) else clean.replaceFirst(Regex("(<svg\\b[^>]*?)\\s(width|height)=\"[^\"]*\"", RegexOption.IGNORE_CASE), "$1").replaceFirst(Regex("(<svg\\b[^>]*?)\\s(width|height)=\"[^\"]*\"", RegexOption.IGNORE_CASE), "$1")
    }

    private fun names(dir: String, prefix: String) = source.list(dir).filter { it.startsWith(prefix) && it.endsWith(".svg") }.map { it.removePrefix(prefix).removeSuffix(".svg") }
    private fun isToken(s: String) = TOKEN_NAME.matches(s)
    private fun bodyOf(html: String): String {
        val body = BODY.find(html)?.groupValues?.get(1) ?: html
        return body.replace(STYLE, "").replace(Regex("(?is)<script\\b.*?</script\\s*>|<link\\b[^>]*>|<!--.*?-->"), "").trim()
    }
    private fun dataUri(svg: String) = "data:image/svg+xml;utf8," + URLEncoder.encode(svg, "UTF-8").replace("+", "%20")

    companion object {
        const val MAX_EXAMPLE = 2600
        const val MAX_TOTAL = 9000
        /** Icon, step and badge set drawn in white for use on dark backgrounds. */
        const val LIGHT_PALETTE = "white_inverted"
        private val TOKEN_NAME = Regex("[a-z0-9_]{1,40}")
        private val HEX = Regex("#[0-9A-Fa-f]{3,8}")
        private val STYLE = Regex("(?is)<style\\b[^>]*>(.*?)</style\\s*>")
        private val BODY = Regex("(?is)<body\\b[^>]*>(.*)</body\\s*>")
        private val HR = Regex("(?i)<hr\\b[^>]*>")
        private val COVER = Regex("(?i)<(div|section|header)\\b[^>]*class=\"[^\"]*\\bcover-page\\b[^\"]*\"[^>]*>")
        private val COVER_ART_SLOT = Regex("(?is)<div\\b[^>]*class=\"[^\"]*\\bcover-art\\b[^\"]*\"(?:[^>]*\\sdata-art=\"([a-z0-9_]*)\")?[^>]*>\\s*</div>")
        private val ORNAMENT = Regex("(?is)<(div|span)\\b[^>]*\\sdata-ornament=\"([a-z0-9_]{1,40})\"[^>]*>\\s*</\\1>")
        private val PATTERN_ATTR = Regex("(?is)(<[a-z0-9]+\\b[^>]*?)\\sdata-pattern=\"([a-z0-9_]{1,40})\"((?:(?!style=)[^>])*>)")
        private val TOKEN = Regex("(?is)<(span|i)\\b[^>]*\\sdata-(icon|step|badge)=\"([a-z0-9_-]{1,40})\"[^>]*>\\s*</\\1>")
        private const val DECOR_CSS = ".jv-divider{margin:10pt 0;line-height:0}.jv-divider svg{width:100%;height:auto;max-height:12mm;display:block}" +
            ".jv-banner{margin:0 0 10pt;line-height:0}.jv-banner svg{width:100%;height:auto;max-height:24mm;display:block}" +
            ".jv-cover-art{line-height:0;margin:0 0 12pt}.jv-cover-art svg{width:100%;height:auto;max-height:90mm;display:block}" +
            ".jv-icon{display:inline-block;width:1.15em;height:1.15em;vertical-align:-0.2em}.jv-icon svg,.jv-step svg,.jv-badge svg{width:100%;height:100%;display:block}" +
            ".jv-ornament{line-height:0;margin:8pt 0;break-inside:avoid}.jv-ornament svg{max-width:100%;height:auto;max-height:70mm}" +
            ".jv-step{display:inline-block;width:1.7em;height:1.7em;vertical-align:-0.45em}.jv-badge{display:inline-block;height:1.5em;width:auto;vertical-align:-0.35em}.jv-badge svg{width:auto}"

        private val PALETTE_CHART_THEME = mapOf(
            "navy_corporate" to "chart_theme_corporate_navy", "obsidian_dark" to "chart_theme_dark_premium", "white_inverted" to "chart_theme_dark_premium",
            "cyan_hud" to "chart_theme_jarvis_hud", "emerald_bio" to "chart_theme_biophilic_nature", "crimson_editorial" to "chart_theme_editorial_warm",
            "terracotta_retro" to "chart_theme_editorial_warm", "gold_luxury" to "chart_theme_editorial_warm", "indigo_dev" to "chart_theme_academic_ieee",
            "slate_minimal" to "chart_theme_swiss_minimal", "mono_black" to "chart_theme_swiss_minimal", "amber_study" to "chart_theme_editorial_warm",
        )

        /** Ready-made page starters by document type (the others are found by style id). */
        private val STARTER_BY_DOC = mapOf("mcq_collection" to "mcq_question_bank", "question_bank" to "mcq_question_bank", "business_proposal" to "corporate_proposal",
            "project_proposal" to "corporate_proposal", "ncert_notes" to "textbook_ncert", "developer_handbook" to "code_developer_docs", "api_documentation" to "code_developer_docs")

        /** Prefix of ready-made diagram ids per subject. */
        val SUBJECT_PREFIX = mapOf(
            "biology" to "bio", "business" to "biz", "chemistry" to "chem", "computer_science" to "cs", "programming" to "cs", "data_science_statistics" to "ds",
            "economics" to "econ", "engineering_architecture" to "eng", "geography" to "geo", "history" to "hist", "law_civics" to "law", "literature" to "lit",
            "mathematics" to "math", "medicine_healthcare" to "med", "physics" to "phys",
        )
    }
}
