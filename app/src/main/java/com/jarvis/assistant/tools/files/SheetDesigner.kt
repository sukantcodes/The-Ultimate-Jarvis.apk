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
    private const val CURRENCY = 16      // 16..19 plain, 20..23 tinted, one per symbol
    private const val DATE = 24          // 24 plain, 25 tinted
    private const val TOTAL_CURRENCY = 26 // 26..29
    private const val TITLE = 30
    private const val SUBTITLE = 31
    private const val KPI_LABEL = 32
    private const val KPI_INT = 33
    private const val KPI_DEC = 34
    private const val KPI_CURRENCY = 35  // 35..38

    internal class Sheet(val name: String, val rows: List<List<String>>)

    private fun colName(i: Int): String { var n = i; val s = StringBuilder(); do { s.insert(0, 'A' + n % 26); n = n / 26 - 1 } while (n >= 0); return s.toString() }

    private fun number(v: String): Double? {
        if (v.length > 15 || (v.length > 1 && v.startsWith("0") && !v.startsWith("0."))) return null
        return v.toDoubleOrNull()?.takeIf { it.isFinite() && v.all { c -> c.isDigit() || c == '.' || c == '-' } }
    }

    /** A number as written by people: "₹1,200", "$45.50", "1,250,000", "Rs. 500". The symbol index is into [SYMBOLS]. */
    private class Num(val text: String, val value: Double, val symbol: Int)

    private val SYMBOLS = listOf("₹", "$", "€", "£")
    private val money = Regex("^(?:(₹|Rs\\.?|INR)|(\\$|USD)|(€|EUR)|(£|GBP))\\s*(-?\\d[\\d,]*(?:\\.\\d+)?)$", RegexOption.IGNORE_CASE)
    private val grouped = Regex("^-?\\d{1,3}(,\\d{3})+(\\.\\d+)?$")

    private fun parseNum(v: String): Num? {
        number(v)?.let { return Num(v, it, -1) }
        val t = v.trim()
        money.find(t)?.let { m ->
            val sym = (1..4).first { m.groups[it] != null } - 1
            val clean = m.groupValues[5].replace(",", "")
            return clean.toDoubleOrNull()?.let { Num(clean, it, sym) }
        }
        if (grouped.matches(t)) return t.replace(",", "").let { c -> c.toDoubleOrNull()?.let { Num(c, it, -1) } }
        return null
    }

    private val isoDate = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$")
    private val dayFirst = Regex("^(\\d{1,2})[/.](\\d{1,2})[/.](\\d{4})$")

    /** The Excel serial number of a date written as 2026-12-05 or 05/12/2026 (day first), or null. */
    private fun serial(v: String): Long? {
        val t = v.trim()
        val (y, m, d) = isoDate.find(t)?.destructured?.let { (a, b, c) -> Triple(a.toInt(), b.toInt(), c.toInt()) }
            ?: dayFirst.find(t)?.destructured?.let { (a, b, c) -> Triple(c.toInt(), b.toInt(), a.toInt()) } ?: return null
        return runCatching { java.time.LocalDate.of(y, m, d).toEpochDay() + 25569 }.getOrNull()
    }

    private fun percent(v: String): Double? = if (v.endsWith("%")) v.dropLast(1).trim().toDoubleOrNull()?.div(100) else null

    private fun status(v: String): Int? = when (v.trim().lowercase()) {
        "done", "paid", "complete", "completed", "yes", "passed", "approved", "on track", "active" -> GOOD
        "pending", "in progress", "ongoing", "waiting", "at risk", "partial", "review" -> WAIT
        "overdue", "failed", "late", "no", "unpaid", "rejected", "cancelled", "blocked" -> BAD
        else -> null
    }

    internal fun split(content: String): List<Sheet> {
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
        val fonts = listOf(font("1F2430", false), font("FFFFFF", true, 11), font(t.night, true, 11), font("0B6B45", true, 10), font("8A5A00", true, 10), font("A11226", true, 10),
            font("FFFFFF", true, 20), font(t.soft, false, 11), font("4B5565", true, 10), font(t.night, true, 20))
        val fills = listOf("<fill><patternFill patternType=\"none\"/></fill>", "<fill><patternFill patternType=\"gray125\"/></fill>",
            fill(t.night), fill("FFFFFF"), fill(t.tint), fill(t.soft), fill("DDF6E9"), fill("FFF0CC"), fill("FDE0E3"))
        fun side(n: String, color: String = t.line) = "<$n style=\"thin\"><color rgb=\"FF$color\"/></$n>"
        val borders = "<borders count=\"3\"><border/><border>${side("left")}${side("right")}${side("top")}${side("bottom")}</border>" +
            "<border>${side("left")}${side("right")}<top style=\"thin\"><color rgb=\"FF${t.accent}\"/></top><bottom style=\"double\"><color rgb=\"FF${t.night}\"/></bottom></border></borders>"
        fun xf(font: Int, fill: Int, border: Int, format: Int, align: String = "", wrap: Boolean = true, indent: Int = 0) =
            "<xf numFmtId=\"$format\" fontId=\"$font\" fillId=\"$fill\" borderId=\"$border\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\">" +
                "<alignment vertical=\"center\"" +
                (if (align.isEmpty()) "" else " horizontal=\"$align\"") +
                (if (indent > 0) " indent=\"$indent\"" else "") +
                (if (wrap) " wrapText=\"1\"" else "") +
                "/></xf>"
        val xfs = ArrayList<String>()
        xfs += "<xf/>"
        xfs += xf(1, 2, 1, 0, "center", wrap = true)
        for (band in listOf(3, 4)) {
            xfs += xf(0, band, 1, 0, "left", wrap = true, indent = 1)
            xfs += xf(0, band, 1, 3, "right", wrap = false)
            xfs += xf(0, band, 1, 4, "right", wrap = false)
            xfs += xf(0, band, 1, 10, "right", wrap = false)
        }
        xfs += xf(2, 5, 2, 0, "left", wrap = true, indent = 1)
        xfs += xf(2, 5, 2, 3, "right", wrap = false)
        xfs += xf(2, 5, 2, 4, "right", wrap = false)
        xfs += xf(3, 6, 1, 0, "center", wrap = true)
        xfs += xf(4, 7, 1, 0, "center", wrap = true)
        xfs += xf(5, 8, 1, 0, "center", wrap = true)
        for (band in listOf(3, 4)) for (i in SYMBOLS.indices) xfs += xf(0, band, 1, 164 + i, "right", wrap = false)
        for (band in listOf(3, 4)) xfs += xf(0, band, 1, 168, "center", wrap = false)
        for (i in SYMBOLS.indices) xfs += xf(2, 5, 2, 164 + i, "right", wrap = false)
        xfs += xf(6, 2, 0, 0, "left", wrap = true, indent = 1)
        xfs += xf(7, 2, 0, 0, "left", wrap = true, indent = 1)
        xfs += xf(8, 4, 1, 0, "center", wrap = true)
        xfs += xf(9, 4, 1, 3, "center", wrap = false); xfs += xf(9, 4, 1, 4, "center", wrap = false)
        for (i in SYMBOLS.indices) xfs += xf(9, 4, 1, 164 + i, "center", wrap = false)
        val formats = SYMBOLS.mapIndexed { i, sym -> "<numFmt numFmtId=\"${164 + i}\" formatCode=\"&quot;$sym&quot;#,##0.00\"/>" }.joinToString("") +
            "<numFmt numFmtId=\"168\" formatCode=\"dd\\ mmm\\ yyyy\"/>"
        return OfficeDesigner.XML + "<styleSheet xmlns=\"$S\"><numFmts count=\"${SYMBOLS.size + 1}\">$formats</numFmts><fonts count=\"${fonts.size}\">${fonts.joinToString("")}</fonts><fills count=\"${fills.size}\">${fills.joinToString("")}</fills>" +
            borders + "<cellStyleXfs count=\"1\"><xf/></cellStyleXfs><cellXfs count=\"${xfs.size}\">${xfs.joinToString("")}</cellXfs></styleSheet>"
    }

    /** What one column holds: numbers (with the currency symbol people wrote), dates, or text. */
    private class Column(val numeric: Boolean, val symbol: Int, val date: Boolean, val whole: Boolean)

    private fun analyse(rows: List<List<String>>, c: Int, evaluated: Array<Array<SpreadsheetFormulaEvaluator.EvalResult>>): Column {
        val values = rows.drop(1).mapIndexedNotNull { i, row -> row.getOrNull(c)?.trim()?.takeIf { it.isNotEmpty() }?.let { i + 1 to it } }
        if (values.isEmpty()) return Column(false, -1, false, false)
        val dates = values.count { serial(it.second) != null }
        if (dates == values.size) return Column(false, -1, true, false)
        fun value(entry: Pair<Int, String>): Double? =
            if (entry.second.startsWith("=")) evaluated.getOrNull(entry.first)?.getOrNull(c)?.takeIf { it.isNumeric }?.value else parseNum(entry.second)?.value
        val numbers = values.mapNotNull { value(it) }
        val numeric = numbers.isNotEmpty() && values.all { it.second.startsWith("=") || parseNum(it.second) != null }
        val symbol = values.firstNotNullOfOrNull { parseNum(it.second)?.symbol?.takeIf { s -> s >= 0 } } ?: -1
        return Column(numeric, symbol, false, numbers.all { it == Math.floor(it) })
    }

    private fun quote(name: String) = "'" + name.replace("'", "''") + "'"

    private class Built(val xml: String, val columns: List<Column>, val sums: List<Int>, val evaluated: Array<Array<SpreadsheetFormulaEvaluator.EvalResult>>)

    private fun wrappedLineCount(text: String, colWidthChars: Int, bold: Boolean = false): Int {
        if (text.isEmpty()) return 1
        val capacity = ((colWidthChars - 2.5) * (if (bold) 0.78 else 0.88)).toInt().coerceAtLeast(8)
        var total = 0
        for (para in text.split('\n')) {
            val trimmed = para.trimEnd()
            if (trimmed.isEmpty()) { total += 1; continue }
            var current = 0
            for (word in trimmed.split(Regex("\\s+"))) {
                if (word.isEmpty()) continue
                if (word.length > capacity) {
                    if (current > 0) { total++; current = 0 }
                    val chunks = (word.length + capacity - 1) / capacity
                    total += (chunks - 1).coerceAtLeast(0)
                    current = word.length % capacity
                    if (current == 0) current = capacity
                } else if (current == 0) {
                    current = word.length
                } else if (current + 1 + word.length <= capacity) {
                    current += 1 + word.length
                } else {
                    total++
                    current = word.length
                }
            }
            if (current > 0) total++
        }
        return total.coerceAtLeast(1)
    }

    private fun displayWidthForCell(rows: List<List<String>>, r: Int, c: Int, col: Column, evaluated: Array<Array<SpreadsheetFormulaEvaluator.EvalResult>>): Int {
        val raw = rows.getOrNull(r)?.getOrNull(c).orEmpty()
        if (r == 0) {
            return (raw.trim().split('\n').maxOfOrNull { it.length } ?: 0) + 6
        }
        val t = raw.trim()
        val sample = when {
            t.startsWith("=") && t.length > 1 -> {
                val ev = evaluated.getOrNull(r)?.getOrNull(c)
                if (ev?.isNumeric == true && ev.value != null) {
                    val formatted = String.format(java.util.Locale.US, "%,.2f", ev.value)
                    if (col.symbol >= 0) "${SYMBOLS[col.symbol]}$formatted" else formatted
                } else ev?.textValue.orEmpty().ifEmpty { t }
            }
            col.date && serial(t) != null -> "05 Dec 2026"
            col.numeric -> {
                val n = parseNum(t)
                if (n != null) {
                    val formatted = if (col.symbol >= 0) {
                        "${SYMBOLS[col.symbol]}" + String.format(java.util.Locale.US, "%,.2f", n.value)
                    } else if (col.whole && !numericYear(rows, c)) {
                        String.format(java.util.Locale.US, "%,d", n.value.toLong())
                    } else {
                        String.format(java.util.Locale.US, "%,.2f", n.value)
                    }
                    formatted
                } else t
            }
            else -> raw
        }
        val maxLine = sample.split('\n').maxOfOrNull { it.trimEnd().length } ?: 0
        // Keep long narrative columns reasonable (up to 44 chars) so they wrap cleanly inside print/mobile pages
        val limit = if (col.numeric || col.date) 32 else 44
        return minOf(maxLine, limit) + if (col.numeric) 5 else 6
    }

    private fun worksheet(t: DocTheme, sheet: Sheet, first: Boolean, marked: Boolean): Built {
        val rows = sheet.rows
        val cols = rows.maxOfOrNull { it.size } ?: 0
        val data = rows.drop(1)
        val evaluated = SpreadsheetFormulaEvaluator.evaluateAll(rows)
        val info = (0 until cols).map { analyse(rows, it, evaluated) }
        val sums = (0 until cols).filter { info[it].numeric && it > 0 && !noTotal.containsMatchIn(rows.firstOrNull()?.getOrNull(it).orEmpty()) }
        val hasTotal = data.size >= 2 && sums.isNotEmpty() && data.none { row ->
            totalName.containsMatchIn(row.firstOrNull().orEmpty().trim()) || row.any { Regex("(?i)^=\\s*(sum|average|subtotal)\\(").containsMatchIn(it.trim()) } ||
                row.firstOrNull().orEmpty().trim().lowercase() in setOf("net", "sum", "average", "avg", "balance")
        }
        val colWidths = IntArray(cols) { c ->
            var maxW = 14
            for (r in rows.indices) {
                maxW = maxOf(maxW, displayWidthForCell(rows, r, c, info[c], evaluated))
            }
            if (hasTotal && c in sums) {
                val sumVal = data.indices.sumOf { i ->
                    val cell = data[i].getOrNull(c).orEmpty().trim()
                    if (cell.startsWith("=")) evaluated.getOrNull(i + 1)?.getOrNull(c)?.value ?: 0.0 else parseNum(cell)?.value ?: 0.0
                }
                val fmt = (if (info[c].symbol >= 0) "${SYMBOLS[info[c].symbol]}" else "") +
                    if (info[c].whole) String.format(java.util.Locale.US, "%,d", sumVal.toLong())
                    else String.format(java.util.Locale.US, "%,.2f", sumVal)
                maxW = maxOf(maxW, fmt.length + 5)
            }
            val cap = if (info[c].numeric || info[c].date) 34 else 48
            maxW.coerceIn(14, cap)
        }

        val xml = StringBuilder()
        fun text(ref: String, style: Int, v: String) = "<c r=\"$ref\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${OfficeDesigner.esc(v)}</t></is></c>"
        rows.forEachIndexed { r, row ->
            var maxLines = 1
            for (c in 0 until cols) {
                val raw = row.getOrNull(c).orEmpty()
                val col = info[c]
                val wraps = r == 0 || (!col.numeric && !col.date && percent(raw.trim()) == null && !(raw.trim().startsWith("=") && raw.trim().length > 1))
                if (wraps && raw.isNotEmpty()) {
                    val lines = wrappedLineCount(raw, colWidths[c], bold = r == 0)
                    if (lines > maxLines) maxLines = lines
                }
            }
            val rowHt = if (r == 0) {
                maxOf(30.0, maxLines * 15.5 + 14.0).coerceAtMost(96.0)
            } else {
                maxOf(22.0, maxLines * 15.0 + 9.0).coerceAtMost(240.0)
            }
            val htStr = String.format(java.util.Locale.US, "%.1f", rowHt)
            xml.append("<row r=\"${r + 1}\" ht=\"$htStr\" customHeight=\"1\">")
            val tinted = r % 2 == 0
            val base = if (tinted) 6 else 2
            for (c in 0 until cols) {
                val v = row.getOrNull(c).orEmpty()
                val ref = colName(c) + (r + 1)
                val trimmed = v.trim()
                val col = info[c]
                val n = if (col.numeric) parseNum(trimmed) else null
                val p = percent(trimmed)
                val d = if (col.date) serial(trimmed) else null
                val numberStyle = { whole: Boolean ->
                    if (col.symbol >= 0) (if (tinted) 20 else 16) + col.symbol
                    else base + if (whole && !numericYear(rows, c)) 1 else if (whole) 0 else 2
                }
                xml.append(
                    when {
                        r == 0 -> text(ref, HEADER, v)
                        trimmed.startsWith("=") && trimmed.length > 1 -> {
                            // The formula stays live; its calculated value is cached for viewers that do not recalculate.
                            val ev = evaluated.getOrNull(r)?.getOrNull(c)
                            val kind = if (ev?.isNumeric == true && ev.value != null) "" else " t=\"str\""
                            val style = if (col.symbol >= 0) numberStyle(false) else base + 2
                            "<c r=\"$ref\" s=\"$style\"$kind><f>${OfficeDesigner.esc(trimmed.drop(1))}</f><v>${OfficeDesigner.esc(ev?.textValue.orEmpty())}</v></c>"
                        }
                        d != null -> "<c r=\"$ref\" s=\"${DATE + if (tinted) 1 else 0}\"><v>$d</v></c>"
                        n != null -> "<c r=\"$ref\" s=\"${numberStyle(n.value == Math.floor(n.value) && col.whole)}\"><v>${n.text}</v></c>"
                        p != null -> "<c r=\"$ref\" s=\"${base + 3}\"><v>$p</v></c>"
                        v.isEmpty() -> "<c r=\"$ref\" s=\"$base\"/>"
                        else -> text(ref, status(v) ?: base, v)
                    }
                )
            }
            xml.append("</row>")
        }
        // A totals row for columns where adding up makes sense.
        if (hasTotal) {
            val r = rows.size + 1
            xml.append("<row r=\"$r\" ht=\"26\" customHeight=\"1\">")
            for (c in 0 until cols) {
                val ref = colName(c) + r
                if (c == 0) xml.append(text(ref, TOTAL_TEXT, "Total"))
                else if (c in sums) {
                    val style = if (info[c].symbol >= 0) TOTAL_CURRENCY + info[c].symbol else if (info[c].whole) TOTAL_INT else TOTAL_DEC
                    val sum = data.indices.sumOf { i ->
                        val cell = data[i].getOrNull(c).orEmpty().trim()
                        if (cell.startsWith("=")) evaluated.getOrNull(i + 1)?.getOrNull(c)?.value ?: 0.0 else parseNum(cell)?.value ?: 0.0
                    }
                    val cached = if (sum == Math.floor(sum) && Math.abs(sum) < 1e15) sum.toLong().toString() else sum.toString()
                    xml.append("<c r=\"$ref\" s=\"$style\"><f>SUM(${colName(c)}2:${colName(c)}${rows.size})</f><v>$cached</v></c>")
                } else xml.append("<c r=\"$ref\" s=\"$TOTAL_TEXT\"/>")
            }
            xml.append("</row>")
        }
        if (marked) {
            val r = rows.size + if (hasTotal) 3 else 2
            xml.append("<row r=\"$r\" ht=\"20\" customHeight=\"1\">").append(text("A$r", 0, JarvisMark.TEXT)).append("</row>")
        }
        val widths = if (cols == 0) "" else "<cols>" + (0 until cols).joinToString("") { i ->
            "<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"${colWidths[i]}\" customWidth=\"1\"/>"
        } + "</cols>"
        val filter = if (rows.size > 1 && cols > 0) "<autoFilter ref=\"A1:${colName(cols - 1)}${rows.size}\"/>" else ""
        var priority = 0
        val bars = if (data.size < 2) "" else sums.take(3).joinToString("") { c ->
            priority++
            "<conditionalFormatting sqref=\"${colName(c)}2:${colName(c)}${rows.size}\"><cfRule type=\"dataBar\" priority=\"$priority\"><dataBar><cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FF${t.accent2}\"/></dataBar></cfRule></conditionalFormatting>"
        }
        // Status columns become drop-down lists of the values they already use.
        val lists = (0 until cols).mapNotNull { c ->
            val seen = data.mapNotNull { it.getOrNull(c)?.trim()?.takeIf { v -> v.isNotEmpty() } }
            val distinct = seen.distinct()
            if (seen.size < 2 || distinct.size < 2 || distinct.size > 8 || !seen.all { status(it) != null }) null
            else {
                val list = distinct.joinToString(",").take(250)
                "<dataValidation type=\"list\" allowBlank=\"1\" showErrorMessage=\"0\" sqref=\"${colName(c)}2:${colName(c)}${rows.size}\"><formula1>\"${OfficeDesigner.esc(list)}\"</formula1></dataValidation>"
            }
        }
        val validation = if (lists.isEmpty()) "" else "<dataValidations count=\"${lists.size}\">${lists.joinToString("")}</dataValidations>"
        val body = OfficeDesigner.XML + "<worksheet xmlns=\"$S\"><sheetPr><tabColor rgb=\"FF${t.accent}\"/><pageSetUpPr fitToPage=\"1\"/></sheetPr>" +
            "<sheetViews><sheetView workbookViewId=\"0\" showGridLines=\"0\"" + (if (first) " tabSelected=\"1\"" else "") + "><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>" +
            "<sheetFormatPr defaultRowHeight=\"19\"/>$widths<sheetData>$xml</sheetData>$filter$bars$validation" +
            "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.6\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/><pageSetup paperSize=\"9\" orientation=\"landscape\" fitToHeight=\"0\"/></worksheet>"
        return Built(body, info, sums, evaluated)
    }

    /** Years are numbers that must not get a thousands separator. */
    private fun numericYear(rows: List<List<String>>, column: Int): Boolean =
        Regex("(?i)\\b(year|id|code|phone|pin|zip|no)\\b").containsMatchIn(rows.firstOrNull()?.getOrNull(column).orEmpty())

    private class Overview(val xml: String, val drawing: String?, val charts: List<String>)

    /** A first sheet with the headline numbers as cards and charts of the data, all driven by formulas on the data sheet. */
    private fun overview(t: DocTheme, sheet: Sheet, built: Built): Overview? {
        val rows = sheet.rows
        val data = rows.drop(1)
        if (data.size < 3 || built.sums.isEmpty() || rows[0].isEmpty()) return null
        // A sheet that already holds formulas is a model the person built, not a list to summarise; keep it first.
        if (data.any { row -> row.any { it.trim().startsWith("=") } }) return null
        val ref = quote(sheet.name)
        val last = rows.size
        fun values(c: Int): List<Double> {
            val ev = built.evaluated
            return data.mapIndexed { i, row ->
                val v = row.getOrNull(c).orEmpty().trim()
                if (v.startsWith("=")) ev.getOrNull(i + 1)?.getOrNull(c)?.value ?: 0.0 else parseNum(v)?.value ?: 0.0
            }
        }
        class Kpi(val label: String, val formula: String, val value: Double, val style: Int)
        val kpis = ArrayList<Kpi>()
        kpis += Kpi("Records", "COUNTA($ref!A2:A$last)", data.count { it.firstOrNull().orEmpty().isNotBlank() }.toDouble(), KPI_INT)
        for (c in built.sums.take(3)) {
            val v = values(c)
            val column = built.columns[c]
            val style = if (column.symbol >= 0) KPI_CURRENCY + column.symbol else if (column.whole) KPI_INT else KPI_DEC
            kpis += Kpi("Total " + rows[0][c].trim().take(22), "SUM($ref!${colName(c)}2:${colName(c)}$last)", v.sum(), style)
        }
        if (kpis.size < 4) {
            val c = built.sums.first()
            val v = values(c)
            val column = built.columns[c]
            kpis += Kpi("Average " + rows[0][c].trim().take(18), "AVERAGE($ref!${colName(c)}2:${colName(c)}$last)", v.average(), if (column.symbol >= 0) KPI_CURRENCY + column.symbol else KPI_DEC)
        }
        val cards = kpis.take(4)
        val span = 8
        val cells = StringBuilder()
        val merges = ArrayList<String>()
        fun fillRow(r: Int, style: Int, until: Int) = (1 until until).joinToString("") { "<c r=\"${colName(it)}$r\" s=\"$style\"/>" }
        val title = sheet.name.takeIf { !it.matches(Regex("(?i)sheet\\d*")) } ?: "Overview"
        cells.append("<row r=\"1\" ht=\"44\" customHeight=\"1\">").append("<c r=\"A1\" s=\"$TITLE\" t=\"inlineStr\"><is><t>${OfficeDesigner.esc(title)}</t></is></c>").append(fillRow(1, TITLE, span)).append("</row>")
        cells.append("<row r=\"2\" ht=\"24\" customHeight=\"1\">").append("<c r=\"A2\" s=\"$SUBTITLE\" t=\"inlineStr\"><is><t>${OfficeDesigner.esc("${data.size} records across ${rows[0].size} columns")}</t></is></c>").append(fillRow(2, SUBTITLE, span)).append("</row>")
        merges += "A1:H1"; merges += "A2:H2"
        val width = span / cards.size
        cells.append("<row r=\"4\" ht=\"30\" customHeight=\"1\">")
        cards.forEachIndexed { i, k ->
            val from = i * width
            cells.append("<c r=\"${colName(from)}4\" s=\"$KPI_LABEL\" t=\"inlineStr\"><is><t>${OfficeDesigner.esc(k.label)}</t></is></c>")
            for (x in from + 1 until from + width) cells.append("<c r=\"${colName(x)}4\" s=\"$KPI_LABEL\"/>")
            merges += "${colName(from)}4:${colName(from + width - 1)}4"
        }
        cells.append("</row><row r=\"5\" ht=\"48\" customHeight=\"1\">")
        cards.forEachIndexed { i, k ->
            val from = i * width
            val cached = if (k.value == Math.floor(k.value)) k.value.toLong().toString() else k.value.toString()
            cells.append("<c r=\"${colName(from)}5\" s=\"${k.style}\"><f>${OfficeDesigner.esc(k.formula)}</f><v>$cached</v></c>")
            for (x in from + 1 until from + width) cells.append("<c r=\"${colName(x)}5\" s=\"${k.style}\"/>")
            merges += "${colName(from)}5:${colName(from + width - 1)}5"
        }
        cells.append("</row>")
        val shown = minOf(data.size, 12)
        val labels = data.take(shown).map { it.firstOrNull().orEmpty().trim().ifBlank { "-" } }
        val numericColumns = built.sums.take(2)
        val specs = numericColumns.mapIndexed { i, c ->
            val half = numericColumns.size > 1
            SheetCharts.Spec(
                rows[0][c].trim() + " by " + rows[0][0].trim() + (if (data.size > shown) " (first $shown)" else ""), i == 1 && data.size >= 4,
                rows[0][c].trim(), "$ref!\$A\$2:\$A\$${shown + 1}", "$ref!\$${colName(c)}\$2:\$${colName(c)}\$${shown + 1}",
                labels, values(c).take(shown), if (i == 0) t.accent else t.accent2,
                if (half && i == 1) 4 else 0, 6, if (half && i == 0) 4 else span, 24
            )
        }
        val ovColW = maxOf(19, ((cards.maxOfOrNull { it.label.length } ?: 16) + 6) / width.coerceAtLeast(1)).coerceAtMost(28)
        val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val xml = OfficeDesigner.XML + "<worksheet xmlns=\"$S\" xmlns:r=\"$rel\"><sheetPr><tabColor rgb=\"FF${t.accent2}\"/><pageSetUpPr fitToPage=\"1\"/></sheetPr>" +
            "<sheetViews><sheetView workbookViewId=\"0\" showGridLines=\"0\" tabSelected=\"1\"/></sheetViews><sheetFormatPr defaultRowHeight=\"22\"/>" +
            "<cols><col min=\"1\" max=\"8\" width=\"$ovColW\" customWidth=\"1\"/></cols><sheetData>$cells</sheetData>" +
            "<mergeCells count=\"${merges.size}\">${merges.joinToString("") { "<mergeCell ref=\"$it\"/>" }}</mergeCells>" +
            "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.6\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/><pageSetup paperSize=\"9\" orientation=\"landscape\" fitToHeight=\"0\"/><drawing r:id=\"rId1\"/></worksheet>"
        return Overview(xml, SheetCharts.drawing(specs), specs.map { SheetCharts.chart(it, "212633", t.line) })
    }

    fun xlsx(content: String): List<Pair<String, String>> {
        val (unmarked, marked) = JarvisMark.split(content)
        val (theme, _) = DocTheme.of(unmarked)
        val sheets = split(unmarked)
        val built = sheets.mapIndexed { i, s -> worksheet(theme, s, false, marked && i == sheets.lastIndex) }
        val extra = if (sheets.none { it.name.lowercase() in setOf("overview", "summary", "dashboard") }) overview(theme, sheets.first(), built.first()) else null
        val names = ArrayList<String>()
        val pages = ArrayList<Pair<String, String>>()
        val parts = ArrayList<Pair<String, String>>()
        val overrides = arrayListOf("xl/workbook.xml" to "spreadsheetml.sheet.main", "xl/styles.xml" to "spreadsheetml.styles")
        var index = 0
        if (extra != null) {
            index++
            names += "Overview"
            pages += "xl/worksheets/sheet$index.xml" to extra.xml
            overrides += "xl/worksheets/sheet$index.xml" to "spreadsheetml.worksheet"
            overrides += "xl/drawings/drawing1.xml" to "drawing"
            parts += "xl/worksheets/_rels/sheet$index.xml.rels" to OfficeDesigner.rels("drawing" to "../drawings/drawing1.xml")
            parts += "xl/drawings/drawing1.xml" to extra.drawing.orEmpty()
            parts += "xl/drawings/_rels/drawing1.xml.rels" to OfficeDesigner.rels(*extra.charts.indices.map { "chart" to "../charts/chart${it + 1}.xml" }.toTypedArray())
            extra.charts.forEachIndexed { i, c -> parts += "xl/charts/chart${i + 1}.xml" to c; overrides += "xl/charts/chart${i + 1}.xml" to "drawingml.chart" }
        }
        sheets.forEachIndexed { i, s ->
            index++
            names += s.name
            val xml = if (extra == null && i == 0) built[i].xml.replace("<sheetView workbookViewId=\"0\" showGridLines=\"0\">", "<sheetView workbookViewId=\"0\" showGridLines=\"0\" tabSelected=\"1\">") else built[i].xml
            pages += "xl/worksheets/sheet$index.xml" to xml
            overrides += "xl/worksheets/sheet$index.xml" to "spreadsheetml.worksheet"
        }
        val entries = names.mapIndexed { i, n -> "<sheet name=\"${OfficeDesigner.esc(n)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>" }.joinToString("")
        // Header rows repeat on every printed page.
        val firstData = if (extra != null) 1 else 0
        val titles = sheets.indices.joinToString("") { i -> "<definedName name=\"_xlnm.Print_Titles\" localSheetId=\"${i + firstData}\">${OfficeDesigner.esc(quote(sheets[i].name))}!\$1:\$1</definedName>" }
        val rels = names.indices.map { "worksheet" to "worksheets/sheet${it + 1}.xml" } + ("styles" to "styles.xml")
        return listOf(
            "[Content_Types].xml" to OfficeDesigner.types(overrides),
            "_rels/.rels" to OfficeDesigner.rels("officeDocument" to "xl/workbook.xml"),
            "xl/workbook.xml" to OfficeDesigner.XML + "<workbook xmlns=\"$S\" xmlns:r=\"${OfficeDesigner.DOC_REL}\"><sheets>$entries</sheets><definedNames>$titles</definedNames><calcPr fullCalcOnLoad=\"1\"/></workbook>",
            "xl/_rels/workbook.xml.rels" to OfficeDesigner.rels(*rels.toTypedArray()),
            "xl/styles.xml" to styles(theme)
        ) + pages + parts
    }
}
