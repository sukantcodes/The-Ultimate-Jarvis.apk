package com.jarvis.assistant.ui.chat.xlsx

import android.util.Xml
import com.jarvis.assistant.ui.chat.OfficePreviewKit
import com.jarvis.assistant.ui.chat.PreviewSheet
import com.jarvis.assistant.ui.chat.pptx.PptxChart
import com.jarvis.assistant.ui.chat.pptx.PptxPackage
import com.jarvis.assistant.ui.chat.pptx.PptxTheme
import com.jarvis.assistant.ui.chat.pptx.first
import com.jarvis.assistant.ui.chat.pptx.at
import com.jarvis.assistant.ui.chat.pptx.child
import com.jarvis.assistant.ui.chat.pptx.children
import com.jarvis.assistant.ui.chat.pptx.kids
import com.jarvis.assistant.ui.chat.pptx.path
import com.jarvis.assistant.ui.chat.pptx.tag
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

/**
 * Draws a workbook the way Excel does: column letters, row numbers, gridlines, cell fills, fonts, borders,
 * number formats, merged cells, frozen panes, a formula bar and sheet tabs along the bottom.
 * The page is one self-contained HTML document; rows are drawn on demand by grid.js so big sheets stay fast.
 */
object XlsxGridRenderer {
    const val MAX_ROWS = 5000
    const val MAX_COLS = 200
    private const val MAX_CELLS = 220_000
    private const val DEFAULT_COL_PX = 64
    private const val DEFAULT_ROW_PX = 20.0

    class Book(val html: String, val sheetCount: Int, val truncated: Boolean)

    // ------------------------------------------------------------------ public entry points

    fun render(file: File, script: String, style: String): Book =
        ZipFile(file).use { zip -> renderPackage(PptxPackage(zip), zip, script, style) }

    /** Legacy .xls, .csv, .ods and similar: values only, same viewer. */
    fun renderPlain(sheets: List<PreviewSheet>, script: String, style: String): Book {
        var truncated = false
        val json = StringBuilder("{\"styles\":[\"\"],\"sheets\":[")
        sheets.forEachIndexed { index, sheet ->
            if (index > 0) json.append(',')
            val rows = sheet.rows.take(MAX_ROWS)
            if (sheet.rows.size > MAX_ROWS) truncated = true
            json.append("{\"name\":").append(q(sheet.name)).append(",\"cols\":[],\"merges\":[],\"fr\":0,\"fc\":0,\"rows\":[")
            var first = true
            rows.forEachIndexed { r, cells ->
                val trimmed = cells.take(MAX_COLS)
                if (trimmed.all { it.isBlank() }) return@forEachIndexed
                if (!first) json.append(',')
                first = false
                json.append('[').append(r).append(",0,[")
                var firstCell = true
                trimmed.forEachIndexed { c, text ->
                    if (text.isBlank()) return@forEachIndexed
                    if (!firstCell) json.append(',')
                    firstCell = false
                    val numeric = text.trim().toDoubleOrNull() != null
                    json.append('[').append(c).append(',').append(q(text)).append(",0,").append(if (numeric) 1 else 0).append(']')
                }
                json.append("]]")
            }
            json.append("],\"maxR\":").append(rows.size).append(",\"maxC\":")
                .append(rows.maxOfOrNull { it.size.coerceAtMost(MAX_COLS) } ?: 0).append('}')
        }
        json.append("]}")
        return Book(page(json.toString(), script, style), sheets.size, truncated)
    }

    // ------------------------------------------------------------------ workbook

    private class Sheet(val name: String, val path: String, val hidden: Boolean)

    private fun renderPackage(pkg: PptxPackage, zip: ZipFile, script: String, style: String): Book {
        val workbook = pkg.xml("xl/workbook.xml") ?: error("This workbook has no readable sheets.")
        val rels = pkg.rels("xl/workbook.xml")
        val date1904 = workbook.child("workbookPr")?.at("date1904").let { it == "1" || it == "true" }
        val sheets = ArrayList<Sheet>()
        for (s in workbook.child("sheets")?.children("sheet").orEmpty()) {
            val rid = relId(s) ?: continue
            val target = rels[rid]?.target?.takeIf { it.isNotEmpty() } ?: continue
            val state = s.at("state")
            sheets += Sheet(s.at("name").orEmpty().ifBlank { "Sheet${sheets.size + 1}" }, target, state == "hidden" || state == "veryHidden")
        }
        val visible = sheets.filter { !it.hidden }
        require(visible.isNotEmpty()) { "This workbook has no readable sheets." }

        val themeColors = themePalette(pkg, rels.values.firstOrNull { it.type == "theme" }?.target ?: "xl/theme/theme1.xml")
        val styles = Styles(pkg.xml("xl/styles.xml"), themeColors, date1904)
        val shared = pkg.bytes("xl/sharedStrings.xml")?.let { OfficePreviewKit.parseSharedStrings(it) } ?: emptyList()

        var truncated = false
        val json = StringBuilder()
        val sheetJson = ArrayList<String>()
        for (sheet in visible) {
            val data = pkg.bytes(sheet.path) ?: continue
            val parsed = SheetData(sheet.name)
            val root = runCatching { sheetMeta(data) }.getOrNull()
            parsed.readMeta(root)
            parseCells(data, shared, styles, parsed)
            runCatching { parsed.charts = sheetCharts(pkg, sheet.path, parsed, themeColors) }
            if (parsed.truncated) truncated = true
            sheetJson += parsed.json()
        }
        require(sheetJson.isNotEmpty()) { "This workbook has no readable sheets." }
        json.append("{\"styles\":").append(styles.json()).append(",\"sheets\":[").append(sheetJson.joinToString(",")).append("]}")
        return Book(page(json.toString(), script, style), sheetJson.size, truncated)
    }

    /** The charts placed on a sheet, as [row0, col0, row1, col1, svg] with the picture drawn from the chart's own cached values. */
    private fun sheetCharts(pkg: PptxPackage, sheetPath: String, sheet: SheetData, palette: List<String>): List<String> {
        val drawing = pkg.rels(sheetPath).values.firstOrNull { it.type == "drawing" }?.target ?: return emptyList()
        val root = pkg.xml(drawing) ?: return emptyList()
        val rels = pkg.rels(drawing)
        val theme = PptxTheme(null, null)
        fun width(from: Int, to: Int): Double {
            var total = 0.0
            for (c in from until to) total += sheet.meta.colWidths.firstOrNull { c in it[0]..it[1] }?.get(2)?.toDouble() ?: sheet.meta.defaultColPx.toDouble()
            return total
        }
        fun height(from: Int, to: Int): Double {
            var total = 0.0
            for (r in from until to) total += sheet.rowHeights[r] ?: sheet.meta.defaultRowPx
            return total
        }
        val out = ArrayList<String>()
        for (anchor in root.kids().filter { it.tag == "twoCellAnchor" || it.tag == "oneCellAnchor" }.take(12)) {
            val from = anchor.child("from") ?: continue
            val to = anchor.child("to") ?: continue
            fun n(e: Element, name: String) = e.child(name)?.textContent?.trim()?.toIntOrNull() ?: 0
            val r0 = n(from, "row"); val c0 = n(from, "col"); val r1 = n(to, "row"); val c1 = n(to, "col")
            val id = anchor.first("chart")?.let { c -> c.attributes.let { a -> (0 until a.length).map { a.item(it) }.firstOrNull { it.nodeName.endsWith(":id") }?.nodeValue } } ?: continue
            val chart = rels[id]?.target?.let { pkg.xml(it) } ?: continue
            val w = width(c0, c1).coerceAtLeast(120.0)
            val h = height(r0, r1).coerceAtLeast(90.0)
            val svg = PptxChart.svg(chart, theme, w, h, "#212633") ?: continue
            out += "[$r0,$c0,$r1,$c1,${q(svg)}]"
        }
        return out
    }

    private fun relId(sheet: Element): String? {
        val all = sheet.attributes
        for (i in 0 until all.length) {
            val a = all.item(i)
            if (a.nodeName.endsWith(":id") && !a.nodeName.startsWith("xmlns")) return a.nodeValue
        }
        return null
    }

    private fun page(json: String, script: String, style: String): String =
        "<!doctype html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no\">" +
            "<style>$style</style></head><body>" +
            "<div id=\"bar\"><div id=\"name\"></div><div id=\"fx\">fx</div><div id=\"formula\"></div></div>" +
            "<div id=\"sheet\"><div id=\"corner\"></div><div id=\"cols\"></div><div id=\"rows\"></div>" +
            "<div id=\"body\"><div id=\"sizer\"><div id=\"layer\"></div></div></div></div>" +
            "<div id=\"foot\"><div id=\"tabs\"></div><div id=\"zoom\"><button id=\"zout\" aria-label=\"Zoom out\">&minus;</button>" +
            "<span id=\"zval\">100%</span><button id=\"zin\" aria-label=\"Zoom in\">+</button></div></div>" +
            "<script>var BOOK=$json;</script><script>$script</script></body></html>"

    // ------------------------------------------------------------------ JSON helpers

    internal fun q(text: String): String {
        val sb = StringBuilder(text.length + 2).append('"')
        for (c in text) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c == '<' || c == '>' || c == '&' || c == '\u2028' || c == '\u2029' || c < ' ' -> sb.append(String.format("\\u%04x", c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    // ------------------------------------------------------------------ colours

    private val DEFAULT_THEME = listOf("#ffffff", "#000000", "#e7e6e6", "#44546a", "#4472c4", "#ed7d31", "#a5a5a5", "#ffc000", "#5b9bd5", "#70ad47", "#0563c1", "#954f72")

    private val INDEXED = listOf(
        "000000", "FFFFFF", "FF0000", "00FF00", "0000FF", "FFFF00", "FF00FF", "00FFFF", "000000", "FFFFFF", "FF0000", "00FF00", "0000FF", "FFFF00", "FF00FF", "00FFFF",
        "800000", "008000", "000080", "808000", "800080", "008080", "C0C0C0", "808080", "9999FF", "993366", "FFFFCC", "CCFFFF", "660066", "FF8080", "0066CC", "CCCCFF",
        "000080", "FF00FF", "FFFF00", "00FFFF", "800080", "800000", "008080", "0000FF", "00CCFF", "CCFFFF", "CCFFCC", "FFFF99", "99CCFF", "FF99CC", "CC99FF", "FFCC99",
        "3366FF", "33CCCC", "99CC00", "FFCC00", "FF9900", "FF6600", "666699", "969696", "003366", "339966", "003300", "333300", "993300", "993366", "333399", "333333"
    )

    /** Excel's theme order: light1, dark1, light2, dark2, accents 1-6, hyperlink, followed hyperlink. */
    private fun themePalette(pkg: PptxPackage, path: String): List<String> {
        val scheme = pkg.xml(path)?.let { root ->
            root.child("themeElements")?.child("clrScheme")
        } ?: return DEFAULT_THEME
        val byName = HashMap<String, String>()
        for (c in scheme.kids()) {
            val inner = c.kids().firstOrNull() ?: continue
            val value = inner.at("val")?.takeIf { inner.tag == "srgbClr" } ?: inner.at("lastClr") ?: continue
            byName[c.tag] = "#" + value.takeLast(6).lowercase()
        }
        fun pick(name: String, fallback: Int) = byName[name] ?: DEFAULT_THEME[fallback]
        return listOf(
            pick("lt1", 0), pick("dk1", 1), pick("lt2", 2), pick("dk2", 3),
            pick("accent1", 4), pick("accent2", 5), pick("accent3", 6), pick("accent4", 7), pick("accent5", 8), pick("accent6", 9),
            pick("hlink", 10), pick("folHlink", 11)
        )
    }

    private fun tint(hex: String, tint: Double): String {
        if (tint == 0.0) return hex
        val r = hex.substring(1, 3).toInt(16) / 255.0
        val g = hex.substring(3, 5).toInt(16) / 255.0
        val b = hex.substring(5, 7).toInt(16) / 255.0
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        var l = (max + min) / 2
        var h = 0.0
        var s = 0.0
        if (max != min) {
            val d = max - min
            s = if (l > 0.5) d / (2 - max - min) else d / (max + min)
            h = when (max) {
                r -> (g - b) / d + (if (g < b) 6 else 0)
                g -> (b - r) / d + 2
                else -> (r - g) / d + 4
            } / 6
        }
        l = if (tint < 0) l * (1 + tint) else l * (1 - tint) + tint
        fun hue(p: Double, q: Double, tt: Double): Double {
            var t = tt
            if (t < 0) t += 1
            if (t > 1) t -= 1
            return when {
                t < 1.0 / 6 -> p + (q - p) * 6 * t
                t < 1.0 / 2 -> q
                t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                else -> p
            }
        }
        val (nr, ng, nb) = if (s == 0.0) Triple(l, l, l) else {
            val q = if (l < 0.5) l * (1 + s) else l + s - l * s
            val p = 2 * l - q
            Triple(hue(p, q, h + 1.0 / 3), hue(p, q, h), hue(p, q, h - 1.0 / 3))
        }
        fun c(v: Double) = Math.round(v.coerceIn(0.0, 1.0) * 255).toInt()
        return String.format("#%02x%02x%02x", c(nr), c(ng), c(nb))
    }

    // ------------------------------------------------------------------ styles

    private class Styles(root: Element?, private val theme: List<String>, val date1904: Boolean) {
        private val customFormats = HashMap<Int, String>()
        private val css = ArrayList<String>()
        private val formatCode = ArrayList<String>()
        private val alignment = ArrayList<String>()
        private val decorated = ArrayList<Boolean>()

        init {
            val fonts = ArrayList<String>()
            val fills = ArrayList<String?>()
            val borders = ArrayList<String>()
            if (root != null) {
                root.child("numFmts")?.children("numFmt")?.forEach { f ->
                    val id = f.at("numFmtId")?.toIntOrNull()
                    val code = f.at("formatCode")
                    if (id != null && code != null) customFormats[id] = code
                }
                root.child("fonts")?.children("font")?.forEach { fonts += fontCss(it) }
                root.child("fills")?.children("fill")?.forEach { fills += fillCss(it) }
                root.child("borders")?.children("border")?.forEach { borders += borderCss(it) }
                root.child("cellXfs")?.children("xf")?.forEach { xf ->
                    val font = fonts.getOrNull(xf.at("fontId")?.toIntOrNull() ?: 0).orEmpty()
                    val fill = fills.getOrNull(xf.at("fillId")?.toIntOrNull() ?: 0)
                    val border = borders.getOrNull(xf.at("borderId")?.toIntOrNull() ?: 0).orEmpty()
                    val align = xf.child("alignment")
                    val sb = StringBuilder(font)
                    if (fill != null) sb.append("background:").append(fill).append(';')
                    sb.append(border)
                    var ha = ""
                    if (align != null) {
                        ha = align.at("horizontal").orEmpty()
                        when (ha) {
                            "center", "centerContinuous" -> sb.append("text-align:center;justify-content:center;")
                            "right" -> sb.append("text-align:right;justify-content:flex-end;")
                            "left" -> sb.append("text-align:left;")
                            "fill", "justify", "distributed" -> sb.append("text-align:left;")
                        }
                        when (align.at("vertical")) {
                            "top" -> sb.append("align-items:flex-start;")
                            "center" -> sb.append("align-items:center;")
                            else -> sb.append("align-items:flex-end;")
                        }
                        if (align.at("wrapText") == "1" || align.at("wrapText") == "true") sb.append("white-space:normal;word-break:break-word;")
                        align.at("indent")?.toIntOrNull()?.takeIf { it > 0 }?.let { sb.append("padding-left:").append(it * 9 + 3).append("px;") }
                    }
                    css += sb.toString()
                    alignment += ha
                    formatCode += XlsxNumberFormat.codeFor(xf.at("numFmtId")?.toIntOrNull() ?: 0, customFormats)
                    decorated += (fill != null || border.isNotEmpty())
                }
            }
            if (css.isEmpty()) { css += ""; alignment += ""; formatCode += "General"; decorated += false }
        }

        fun code(style: Int): String = formatCode.getOrElse(style) { "General" }
        fun isDecorated(style: Int): Boolean = decorated.getOrElse(style) { false }
        fun json(): String = css.joinToString(",", "[", "]") { q(it) }

        private fun color(e: Element?): String? {
            if (e == null) return null
            e.at("rgb")?.let { return if (it.length >= 6) "#" + it.takeLast(6).lowercase() else null }
            e.at("theme")?.toIntOrNull()?.let { i -> return theme.getOrNull(i)?.let { tint(it, e.at("tint")?.toDoubleOrNull() ?: 0.0) } }
            e.at("indexed")?.toIntOrNull()?.let { i ->
                return when {
                    i == 64 -> "#000000"
                    i == 65 -> "#ffffff"
                    else -> INDEXED.getOrNull(i)?.let { "#" + it.lowercase() }
                }
            }
            return null
        }

        private fun fontCss(font: Element): String {
            val sb = StringBuilder()
            if (font.child("b")?.let { it.at("val") != "0" && it.at("val") != "false" } == true) sb.append("font-weight:700;")
            if (font.child("i")?.let { it.at("val") != "0" && it.at("val") != "false" } == true) sb.append("font-style:italic;")
            val deco = ArrayList<String>()
            if (font.child("u")?.let { it.at("val") != "none" } == true) deco += "underline"
            if (font.child("strike")?.let { it.at("val") != "0" && it.at("val") != "false" } == true) deco += "line-through"
            if (deco.isNotEmpty()) sb.append("text-decoration:").append(deco.joinToString(" ")).append(';')
            font.child("sz")?.at("val")?.toDoubleOrNull()?.let { sb.append("font-size:").append(String.format(java.util.Locale.US, "%.2f", it * 96 / 72)).append("px;") }
            color(font.child("color"))?.let { sb.append("color:").append(it).append(';') }
            font.child("name")?.at("val")?.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }?.takeIf { it.isNotBlank() }
                ?.let { sb.append("font-family:'").append(it).append("',Roboto,sans-serif;") }
            return sb.toString()
        }

        private fun fillCss(fill: Element): String? {
            val pattern = fill.child("patternFill")
            if (pattern != null) {
                val type = pattern.at("patternType")
                if (type == null || type == "none") return null
                if (type == "solid") return color(pattern.child("fgColor"))
                // Other patterns are approximated by their foreground colour at reduced strength.
                return color(pattern.child("fgColor"))?.let { tint(it, 0.6) }
            }
            return fill.child("gradientFill")?.children("stop")?.firstOrNull()?.let { color(it.child("color")) }
        }

        private fun borderCss(border: Element): String {
            val sb = StringBuilder()
            for ((side, prop) in listOf("top" to "border-top", "right" to "border-right", "bottom" to "border-bottom", "left" to "border-left")) {
                val e = border.child(side) ?: continue
                val style = e.at("style") ?: continue
                val (width, kind) = when (style) {
                    "thin" -> 1 to "solid"; "medium" -> 2 to "solid"; "thick" -> 3 to "solid"
                    "dashed", "mediumDashed", "dashDot", "mediumDashDot", "dashDotDot", "slantDashDot" -> 1 to "dashed"
                    "dotted", "hair" -> 1 to "dotted"; "double" -> 3 to "double"
                    else -> 1 to "solid"
                }
                sb.append(prop).append(':').append(width).append("px ").append(kind).append(' ').append(color(e.child("color")) ?: "#000000").append(';')
            }
            return sb.toString()
        }
    }

    // ------------------------------------------------------------------ sheets

    private class Meta {
        val colWidths = ArrayList<IntArray>() // from, to, px
        val merges = ArrayList<IntArray>()
        var frozenRows = 0
        var frozenCols = 0
        var defaultRowPx = DEFAULT_ROW_PX
        var defaultColPx = DEFAULT_COL_PX
        val hiddenCols = HashSet<Int>()
        val formats = ArrayList<String>() // JSON arrays: [r0,c0,r1,c1,"bar"|"scale",colour...]
    }

    private fun sheetMeta(data: ByteArray): Meta {
        val meta = Meta()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(ByteArrayInputStream(data), null)
        var cfRange: IntArray? = null
        var cfType = ""
        val cfColors = ArrayList<String>()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.END_TAG && p.name == "cfRule") {
                val range = cfRange
                if (range != null && cfColors.isNotEmpty() && (cfType == "dataBar" || cfType == "colorScale")) {
                    meta.formats += "[" + range.joinToString(",") + "," + (if (cfType == "dataBar") "\"bar\"" else "\"scale\"") + "," + cfColors.joinToString(",") { "\"$it\"" } + "]"
                }
                cfType = ""
            }
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "sheetFormatPr" -> {
                        p.getAttributeValue(null, "defaultRowHeight")?.toDoubleOrNull()?.let { meta.defaultRowPx = it * 96 / 72 }
                        val defaultWidth = p.getAttributeValue(null, "defaultColWidth")?.toDoubleOrNull()
                        val baseWidth = p.getAttributeValue(null, "baseColWidth")?.toDoubleOrNull()
                        if (defaultWidth != null) meta.defaultColPx = Math.round(defaultWidth * 7).toInt()
                        else if (baseWidth != null) meta.defaultColPx = Math.round((baseWidth + 0.71) * 7).toInt()
                    }
                    "col" -> {
                        val min = p.getAttributeValue(null, "min")?.toIntOrNull()
                        val max = p.getAttributeValue(null, "max")?.toIntOrNull()
                        val w = p.getAttributeValue(null, "width")?.toDoubleOrNull()
                        val hidden = p.getAttributeValue(null, "hidden").let { it == "1" || it == "true" }
                        if (min != null && max != null) {
                            val from = min - 1
                            val to = minOf(max - 1, MAX_COLS - 1)
                            if (from in 0 until MAX_COLS) {
                                if (hidden) for (c in from..to) meta.hiddenCols += c
                                else if (w != null) meta.colWidths += intArrayOf(from, to, Math.round(w * 7).toInt().coerceIn(8, 600))
                            }
                        }
                    }
                    "conditionalFormatting" -> cfRange = p.getAttributeValue(null, "sqref")?.substringBefore(' ')?.let { parseRange(it) ?: parseRange("$it:$it") }
                    "cfRule" -> { cfType = p.getAttributeValue(null, "type").orEmpty(); cfColors.clear() }
                    "color" -> if (cfType == "dataBar" || cfType == "colorScale") p.getAttributeValue(null, "rgb")?.let { cfColors += "#" + it.takeLast(6).lowercase() }
                    "mergeCell" -> p.getAttributeValue(null, "ref")?.let { parseRange(it) }?.let { meta.merges += it }
                    "pane" -> {
                        if (p.getAttributeValue(null, "state") == "frozen" || p.getAttributeValue(null, "state") == "frozenSplit") {
                            meta.frozenCols = p.getAttributeValue(null, "xSplit")?.toDoubleOrNull()?.toInt() ?: 0
                            meta.frozenRows = p.getAttributeValue(null, "ySplit")?.toDoubleOrNull()?.toInt() ?: 0
                        }
                    }
                }
            }
            ev = p.next()
        }
        return meta
    }

    private fun parseRange(ref: String): IntArray? {
        val parts = ref.split(':')
        if (parts.size != 2) return null
        fun cell(s: String): Pair<Int, Int>? {
            val letters = s.takeWhile { it.isLetter() }
            val digits = s.drop(letters.length).toIntOrNull() ?: return null
            if (letters.isEmpty()) return null
            return (digits - 1) to OfficePreviewKit.colIndex(letters)
        }
        val a = cell(parts[0]) ?: return null
        val b = cell(parts[1]) ?: return null
        return intArrayOf(a.first, a.second, b.first, b.second)
    }

    private class SheetData(val name: String) {
        var meta = Meta()
        val rows = ArrayList<String>()
        val rowHeights = HashMap<Int, Double>()
        var charts: List<String> = emptyList()
        var maxRow = 0
        var maxCol = 0
        var cells = 0
        var truncated = false

        fun readMeta(m: Meta?) { if (m != null) meta = m }

        fun json(): String {
            val cols = meta.colWidths.joinToString(",", "[", "]") { "[${it[0]},${it[1]},${it[2]}]" }
            val hidden = meta.hiddenCols.sorted().joinToString(",", "[", "]")
            val merges = meta.merges.filter { it[0] in 0 until MAX_ROWS && it[1] in 0 until MAX_COLS }
                .joinToString(",", "[", "]") { "[${it[0]},${it[1]},${minOf(it[2], MAX_ROWS - 1)},${minOf(it[3], MAX_COLS - 1)}]" }
            return "{\"name\":" + q(name) + ",\"cols\":" + cols + ",\"hc\":" + hidden + ",\"merges\":" + merges +
                ",\"fr\":" + meta.frozenRows + ",\"fc\":" + meta.frozenCols +
                ",\"dw\":" + meta.defaultColPx + ",\"dh\":" + String.format(java.util.Locale.US, "%.2f", meta.defaultRowPx) +
                ",\"maxR\":" + maxRow + ",\"maxC\":" + maxCol + ",\"cf\":[" + meta.formats.joinToString(",") + "],\"charts\":[" + charts.joinToString(",") + "],\"rows\":[" + rows.joinToString(",") + "]}"
        }
    }

    private fun parseCells(data: ByteArray, shared: List<String>, styles: Styles, out: SheetData) {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(ByteArrayInputStream(data), null)
        var rowIdx = -1
        var rowHeight = 0.0
        var rowHidden = false
        var col = 0
        var type = ""
        var style = 0
        val value = StringBuilder()
        val formula = StringBuilder()
        var inV = false
        var inF = false
        var inIs = false
        var inCell = false
        var rowCells = ArrayList<String>()
        var skipRow = false
        var done = false

        fun flushRow() {
            if (rowIdx < 0 || skipRow) { rowCells = ArrayList(); return }
            if (rowCells.isNotEmpty() || rowHeight > 0.0 || rowHidden) {
                val h = if (rowHidden) 0.01 else rowHeight
                if (h > 0) out.rowHeights[rowIdx] = h
                out.rows += "[" + rowIdx + "," + String.format(java.util.Locale.US, "%.2f", h) + ",[" + rowCells.joinToString(",") + "]]"
            }
            rowCells = ArrayList()
        }

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && !done) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> {
                        val rn = p.getAttributeValue(null, "r")?.toIntOrNull()
                        rowIdx = if (rn != null) rn - 1 else rowIdx + 1
                        rowHeight = p.getAttributeValue(null, "ht")?.toDoubleOrNull()?.let { it * 96 / 72 } ?: 0.0
                        rowHidden = p.getAttributeValue(null, "hidden").let { it == "1" || it == "true" }
                        skipRow = rowIdx >= MAX_ROWS
                        if (skipRow) { out.truncated = true; done = true }
                        col = 0
                    }
                    "c" -> {
                        inCell = true
                        val ref = p.getAttributeValue(null, "r")
                        col = if (ref != null) OfficePreviewKit.colIndex(ref) else col
                        type = p.getAttributeValue(null, "t").orEmpty()
                        style = p.getAttributeValue(null, "s")?.toIntOrNull() ?: 0
                        value.setLength(0)
                        formula.setLength(0)
                    }
                    "v" -> if (inCell) inV = true
                    "f" -> if (inCell) inF = true
                    "is" -> if (inCell) inIs = true
                    "t" -> if (inCell && inIs) inV = true
                }
                XmlPullParser.TEXT -> {
                    if (inV) value.append(p.text)
                    else if (inF) formula.append(p.text)
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "v" -> inV = false
                    "t" -> if (inIs) inV = false
                    "is" -> inIs = false
                    "f" -> inF = false
                    "c" -> {
                        inCell = false
                        if (!skipRow && rowIdx >= 0 && col < MAX_COLS) {
                            val raw = value.toString()
                            var kind = 0
                            val text: String = when (type) {
                                "s" -> raw.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                                "b" -> { kind = 2; if (raw == "1") "TRUE" else "FALSE" }
                                "e" -> { kind = 2; raw }
                                "str", "inlineStr" -> raw
                                "d" -> raw
                                else -> {
                                    val number = raw.toDoubleOrNull()
                                    if (number != null) { kind = 1; XlsxNumberFormat.format(number, styles.code(style), styles.date1904) } else raw
                                }
                            }
                            val keep = text.isNotEmpty() || styles.isDecorated(style)
                            if (keep && out.cells < MAX_CELLS) {
                                out.cells++
                                val f = formula.toString().trim()
                                val sb = StringBuilder("[").append(col).append(',').append(q(text.take(4000))).append(',').append(style).append(',').append(kind)
                                if (f.isNotEmpty()) sb.append(',').append(q("=$f"))
                                rowCells += sb.append(']').toString()
                                if (text.isNotEmpty() || styles.isDecorated(style)) {
                                    if (rowIdx + 1 > out.maxRow) out.maxRow = rowIdx + 1
                                    if (col + 1 > out.maxCol) out.maxCol = col + 1
                                }
                            } else if (out.cells >= MAX_CELLS) out.truncated = true
                        }
                        col++
                    }
                    "row" -> flushRow()
                }
            }
            ev = p.next()
        }
        for (m in out.meta.merges) {
            if (m[2] + 1 > out.maxRow && m[2] < MAX_ROWS) out.maxRow = m[2] + 1
            if (m[3] + 1 > out.maxCol && m[3] < MAX_COLS) out.maxCol = m[3] + 1
        }
    }
}
