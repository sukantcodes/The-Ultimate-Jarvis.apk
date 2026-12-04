package com.jarvis.assistant.tools.files

/** Designed Excel workbooks: themed header, banded rows, number formats, totals, data bars, status colours, sheets. */
internal object SheetDesigner {
    private const val S = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val sheetLine = Regex("(?m)^===\\s*(.+?)\\s*$")
    private val noTotal = Regex("(?i)\\b(year|id|no|sr|rank|phone|price|rate|age|code|pin|zip|date|month|average|avg|score|rating)\\b|%|#")
    private val totalName = Regex("(?i)^(grand )?total")

    /* Cell style numbers: 1 header, then for each band (plain, tinted): text, integer, decimal, percent; 10.. totals and status. */
    private const val HEADER = 1
    private const val TOTAL_TEXT = 10
    private const val TOTAL_INT = 11
    private const val TOTAL_DEC = 12
    private const val GOOD = 13
    private const val WAIT = 14
    private const val BAD = 15

    private class Sheet(val name: String, val rows: List<List<String>>)

    private fun colName(i: Int): String { var n = i; val s = StringBuilder(); do { s.insert(0, 'A' + n % 26); n = n / 26 - 1 } while (n >= 0); return s.toString() }

    private fun number(v: String): Double? {
        if (v.length > 15 || (v.length > 1 && v.startsWith("0") && !v.startsWith("0."))) return null
        return v.toDoubleOrNull()?.takeIf { it.isFinite() && v.all { c -> c.isDigit() || c == '.' || c == '-' } }
    }

    private fun percent(v: String): Double? = if (v.endsWith("%")) v.dropLast(1).trim().toDoubleOrNull()?.div(100) else null

    private fun status(v: String): Int? = when (v.trim().lowercase()) {
        "done", "paid", "complete", "completed", "yes", "passed", "approved", "on track", "active" -> GOOD
        "pending", "in progress", "ongoing", "waiting", "at risk", "partial", "review" -> WAIT
        "overdue", "failed", "late", "no", "unpaid", "rejected", "cancelled", "blocked" -> BAD
        else -> null
    }

    private fun split(content: String): List<Sheet> {
        val (_, body) = DocTheme.of(content)
        val marks = sheetLine.findAll(body).toList()
        val chunks = ArrayList<Pair<String, String>>()
        if (marks.isEmpty()) chunks += "Sheet1" to body
        else {
            body.substring(0, marks.first().range.first).takeIf { it.isNotBlank() }?.let { chunks += "Sheet1" to it }
            marks.forEachIndexed { i, m ->
                chunks += m.groupValues[1] to body.substring(m.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: body.length)
            }
        }
        val used = HashSet<String>()
        return chunks.mapIndexed { i, (name, csv) ->
            val text = csv.trim('\n', '\r')
            val rows = SpreadsheetFormulaEvaluator.parseSpreadsheetRows(text)
            var clean = name.replace(Regex("[\\[\\]:*?/\\\\]"), " ").trim().take(31).ifBlank { "Sheet${i + 1}" }
            if (!used.add(clean.lowercase())) { clean = clean.take(27) + " ${i + 1}"; used.add(clean.lowercase()) }
            Sheet(clean, rows)
        }
    }

    private fun styles(t: DocTheme): String {
        fun fill(c: String) = "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF$c\"/><bgColor indexed=\"64\"/></patternFill></fill>"
        fun font(color: String, bold: Boolean, size: Int = 11) = "<font>" + (if (bold) "<b/>" else "") + "<sz val=\"$size\"/><color rgb=\"FF$color\"/><name val=\"Calibri\"/></font>"
        val fonts = listOf(font("212633", false), font("FFFFFF", true, 12), font(t.night, true), font("0B6B45", true), font("8A5A00", true), font("A11226", true))
        val fills = listOf("<fill><patternFill patternType=\"none\"/></fill>", "<fill><patternFill patternType=\"gray125\"/></fill>",
            fill(t.night), fill("FFFFFF"), fill(t.tint), fill(t.soft), fill("DDF6E9"), fill("FFF0CC"), fill("FDE0E3"))
        fun side(n: String) = "<$n style=\"thin\"><color rgb=\"FF${t.line}\"/></$n>"
        val borders = "<borders count=\"3\"><border/><border>${side("left")}${side("right")}${side("top")}${side("bottom")}</border>" +
            "<border>${side("left")}${side("right")}<top style=\"medium\"><color rgb=\"FF${t.accent}\"/></top><bottom style=\"medium\"><color rgb=\"FF${t.accent}\"/></bottom></border></borders>"
        fun xf(font: Int, fill: Int, border: Int, format: Int, align: String = "", wrap: Boolean = true) =
            "<xf numFmtId=\"$format\" fontId=\"$font\" fillId=\"$fill\" borderId=\"$border\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\">" +
                "<alignment vertical=\"center\"" + (if (align.isEmpty()) "" else " horizontal=\"$align\"") + (if (wrap) " wrapText=\"1\"" else "") + "/></xf>"
        val xfs = ArrayList<String>()
        xfs += "<xf/>"
        xfs += xf(1, 2, 1, 0, "center")
        for (band in listOf(3, 4)) { xfs += xf(0, band, 1, 0); xfs += xf(0, band, 1, 3, wrap = false); xfs += xf(0, band, 1, 4, wrap = false); xfs += xf(0, band, 1, 10, wrap = false) }
        xfs += xf(2, 5, 2, 0); xfs += xf(2, 5, 2, 3, wrap = false); xfs += xf(2, 5, 2, 4, wrap = false)
        xfs += xf(3, 6, 1, 0, "center"); xfs += xf(4, 7, 1, 0, "center"); xfs += xf(5, 8, 1, 0, "center")
        return OfficeDesigner.XML + "<styleSheet xmlns=\"$S\"><fonts count=\"${fonts.size}\">${fonts.joinToString("")}</fonts><fills count=\"${fills.size}\">${fills.joinToString("")}</fills>" +
            borders + "<cellStyleXfs count=\"1\"><xf/></cellStyleXfs><cellXfs count=\"${xfs.size}\">${xfs.joinToString("")}</cellXfs></styleSheet>"
    }

    private fun worksheet(t: DocTheme, sheet: Sheet, first: Boolean, marked: Boolean): String {
        val rows = sheet.rows
        val cols = rows.maxOfOrNull { it.size } ?: 0
        val data = rows.drop(1)
        val numeric = (0 until cols).map { c ->
            val values = data.mapNotNull { it.getOrNull(c)?.trim()?.takeIf { v -> v.isNotEmpty() } }
            values.isNotEmpty() && values.all { number(it) != null || it.startsWith("=") } && values.any { number(it) != null || it.startsWith("=") }
        }
        val evaluated = SpreadsheetFormulaEvaluator.evaluateAll(rows)
        val xml = StringBuilder()
        fun text(ref: String, style: Int, v: String) = "<c r=\"$ref\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${OfficeDesigner.esc(v)}</t></is></c>"
        rows.forEachIndexed { r, row ->
            xml.append("<row r=\"${r + 1}\"").append(if (r == 0) " ht=\"28\" customHeight=\"1\"" else "").append(">")
            val base = if (r % 2 == 0) 6 else 2
            for (c in 0 until cols) {
                val v = row.getOrNull(c).orEmpty()
                val ref = colName(c) + (r + 1)
                val trimmed = v.trim()
                val n = number(trimmed)
                val p = percent(trimmed)
                xml.append(
                    when {
                        r == 0 -> text(ref, HEADER, v)
                        trimmed.startsWith("=") && trimmed.length > 1 -> {
                            // The formula stays live; its calculated value is cached for viewers that do not recalculate.
                            val ev = evaluated.getOrNull(r)?.getOrNull(c)
                            val kind = if (ev?.isNumeric == true && ev.value != null) "" else " t=\"str\""
                            "<c r=\"$ref\" s=\"${base + 2}\"$kind><f>${OfficeDesigner.esc(trimmed.drop(1))}</f><v>${OfficeDesigner.esc(ev?.textValue.orEmpty())}</v></c>"
                        }
                        n != null -> "<c r=\"$ref\" s=\"${base + if (n == Math.floor(n) && !(numericYear(rows, c))) 1 else if (n == Math.floor(n)) 0 else 2}\"><v>$trimmed</v></c>"
                        p != null -> "<c r=\"$ref\" s=\"${base + 3}\"><v>$p</v></c>"
                        v.isEmpty() -> "<c r=\"$ref\" s=\"$base\"/>"
                        else -> text(ref, status(v) ?: base, v)
                    }
                )
            }
            xml.append("</row>")
        }
        // A totals row for columns where adding up makes sense.
        val sums = (0 until cols).filter { numeric[it] && it > 0 && !noTotal.containsMatchIn(rows[0].getOrNull(it).orEmpty()) }
        val hasTotal = data.size >= 2 && sums.isNotEmpty() && data.none { row ->
            // The sheet already adds itself up.
            totalName.containsMatchIn(row.firstOrNull().orEmpty().trim()) || row.any { Regex("(?i)^=\\s*(sum|average|subtotal)\\(").containsMatchIn(it.trim()) } ||
                row.firstOrNull().orEmpty().trim().lowercase() in setOf("net", "sum", "average", "avg", "balance")
        }
        if (hasTotal) {
            val r = rows.size + 1
            xml.append("<row r=\"$r\" ht=\"22\" customHeight=\"1\">")
            for (c in 0 until cols) {
                val ref = colName(c) + r
                if (c == 0) xml.append(text(ref, TOTAL_TEXT, "Total"))
                else if (c in sums) {
                    val whole = data.all { row -> number(row.getOrNull(c).orEmpty().trim()).let { it == null || it == Math.floor(it) } }
                    xml.append("<c r=\"$ref\" s=\"${if (whole) TOTAL_INT else TOTAL_DEC}\"><f>SUM(${colName(c)}2:${colName(c)}${rows.size})</f></c>")
                } else xml.append("<c r=\"$ref\" s=\"$TOTAL_TEXT\"/>")
            }
            xml.append("</row>")
        }
        if (marked) {
            val r = rows.size + if (hasTotal) 3 else 2
            xml.append("<row r=\"$r\">").append(text("A$r", 0, JarvisMark.TEXT)).append("</row>")
        }
        val widths = if (cols == 0) "" else "<cols>" + (0 until cols).joinToString("") { i ->
            val w = (rows.maxOf { it.getOrNull(i)?.length ?: 0 } + 6).coerceIn(13, 48)
            "<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$w\" customWidth=\"1\"/>"
        } + "</cols>"
        val filter = if (rows.size > 1 && cols > 0) "<autoFilter ref=\"A1:${colName(cols - 1)}${rows.size}\"/>" else ""
        var priority = 0
        val bars = if (data.size < 2) "" else sums.take(3).joinToString("") { c ->
            priority++
            "<conditionalFormatting sqref=\"${colName(c)}2:${colName(c)}${rows.size}\"><cfRule type=\"dataBar\" priority=\"$priority\"><dataBar><cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FF${t.accent2}\"/></dataBar></cfRule></conditionalFormatting>"
        }
        return OfficeDesigner.XML + "<worksheet xmlns=\"$S\"><sheetPr><tabColor rgb=\"FF${t.accent}\"/><pageSetUpPr fitToPage=\"1\"/></sheetPr>" +
            "<sheetViews><sheetView workbookViewId=\"0\" showGridLines=\"0\"" + (if (first) " tabSelected=\"1\"" else "") + "><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>" +
            "<sheetFormatPr defaultRowHeight=\"19\"/>$widths<sheetData>$xml</sheetData>$filter$bars" +
            "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.6\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/><pageSetup paperSize=\"9\" orientation=\"landscape\" fitToHeight=\"0\"/></worksheet>"
    }

    /** Years are numbers that must not get a thousands separator. */
    private fun numericYear(rows: List<List<String>>, column: Int): Boolean =
        Regex("(?i)\\b(year|id|code|phone|pin|zip|no)\\b").containsMatchIn(rows.firstOrNull()?.getOrNull(column).orEmpty())

    fun xlsx(content: String): List<Pair<String, String>> {
        val (unmarked, marked) = JarvisMark.split(content)
        val (theme, _) = DocTheme.of(unmarked)
        val sheets = split(unmarked)
        val overrides = arrayListOf("xl/workbook.xml" to "spreadsheetml.sheet.main", "xl/styles.xml" to "spreadsheetml.styles")
        sheets.indices.forEach { overrides += "xl/worksheets/sheet${it + 1}.xml" to "spreadsheetml.worksheet" }
        val names = sheets.mapIndexed { i, s -> "<sheet name=\"${OfficeDesigner.esc(s.name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>" }.joinToString("")
        val rels = sheets.indices.map { "worksheet" to "worksheets/sheet${it + 1}.xml" } + ("styles" to "styles.xml")
        return listOf(
            "[Content_Types].xml" to OfficeDesigner.types(overrides),
            "_rels/.rels" to OfficeDesigner.rels("officeDocument" to "xl/workbook.xml"),
            "xl/workbook.xml" to OfficeDesigner.XML + "<workbook xmlns=\"$S\" xmlns:r=\"${OfficeDesigner.DOC_REL}\"><sheets>$names</sheets><calcPr fullCalcOnLoad=\"1\"/></workbook>",
            "xl/_rels/workbook.xml.rels" to OfficeDesigner.rels(*rels.toTypedArray()),
            "xl/styles.xml" to styles(theme)
        ) + sheets.mapIndexed { i, s -> "xl/worksheets/sheet${i + 1}.xml" to worksheet(theme, s, i == 0, marked) }
    }
}
