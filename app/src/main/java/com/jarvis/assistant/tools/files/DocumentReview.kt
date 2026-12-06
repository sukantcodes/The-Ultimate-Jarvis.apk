package com.jarvis.assistant.tools.files

/** Looks for every concrete problem in the text a document was built from, so each one can be fixed before delivery. */
internal object DocumentReview {
    class Issue(val where: String, val problem: String, val fix: String)

    private val placeholder = Regex("(?i)\\b(lorem ipsum|todo|tbd|xxx+|insert (name|text|date|here)|your (name|company|text) here|\\[(insert|name|date|company)[^\\]]*\\]|coming soon)\\b")
    private val brokenPicture = Regex("(?m)^\\s*!\\[[^\\]]*\\]\\((image|ai):")

    fun check(extension: String, source: String): List<Issue> {
        val (unmarked, _) = JarvisMark.split(source)
        val (_, body) = DocTheme.of(unmarked)
        val issues = when (extension.lowercase()) {
            "xlsx" -> sheet(body)
            "pptx" -> slides(body)
            else -> text(body)
        }.toMutableList()
        body.lines().forEachIndexed { i, line ->
            placeholder.find(line)?.let { issues += Issue("line ${i + 1}", "Placeholder text left in: \"${it.value}\".", "Replace it with the real content, or remove the line.") }
        }
        if (Regex("[ \\t]{3,}\\S").containsMatchIn(body) && extension != "xlsx") issues += Issue("whole file", "Runs of spaces are used for layout.", "Remove them; spacing comes from the design.")
        return issues
    }

    private fun text(body: String): List<Issue> {
        val out = ArrayList<Issue>()
        val lines = body.lines()
        if (lines.none { it.startsWith("# ") }) out += Issue("top", "No title line.", "Start with '# Title'.")
        lines.forEachIndexed { i, line ->
            if (line.startsWith("#")) {
                val next = lines.drop(i + 1).firstOrNull { it.isNotBlank() }
                if (next == null || next.startsWith("#") && !line.startsWith("# ")) out += Issue("line ${i + 1}", "The section \"${line.trim('#', ' ')}\" has no content.", "Add content under it or remove the heading.")
            }
            if (line.length > 900 && !line.startsWith("|")) out += Issue("line ${i + 1}", "A paragraph of ${line.length} characters is too long to read comfortably.", "Split it into short paragraphs or bullets.")
            if (brokenPicture.containsMatchIn(line)) out += Issue("line ${i + 1}", "A picture request is still written as text: ${line.trim().take(70)}.", "Keep it only if the picture was fetched; otherwise remove the line.")
        }
        val table = lines.filter { it.trim().startsWith("|") && !it.contains("---") }
        table.groupBy { 1 }.values.firstOrNull()?.let { rows ->
            val widths = rows.map { it.count { c -> c == '|' } }.distinct()
            if (widths.size > 1) out += Issue("table", "Table rows have different numbers of columns.", "Give every row the same number of cells.")
        }
        val repeated = lines.map { it.trim() }.filter { it.length > 25 && !it.startsWith("|") }.groupBy { it }.filter { it.value.size > 1 }.keys
        repeated.forEach { out += Issue("repeated", "This line appears more than once: \"${it.take(60)}\".", "Remove the duplicate.") }
        val headings = lines.filter { it.startsWith("#") }.map { it.trim().lowercase() }
        headings.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += Issue("headings", "Two sections are both called \"${it.trim('#', ' ')}\".", "Rename or merge them.") }
        return out
    }

    private fun slides(body: String): List<Issue> {
        val out = ArrayList<Issue>()
        val pages = body.split(Regex("(?m)^---\\s*$")).map { it.trim() }.filter { it.isNotEmpty() }
        if (pages.size < 3) out += Issue("deck", "Only ${pages.size} slide(s).", "A presentation needs at least a cover, content and a closing slide.")
        val titles = pages.map { it.lines().first().trim() }
        pages.forEachIndexed { i, page ->
            val n = i + 1
            val lines = page.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("Notes:", true) }
            val bullets = lines.drop(1).filter { !it.startsWith("![") }
            if (lines.first().length > 60) out += Issue("slide $n", "The title is ${lines.first().length} characters; it will wrap to several lines.", "Shorten it to under 60.")
            if (bullets.size > 6) out += Issue("slide $n", "${bullets.size} bullets on one slide.", "Keep at most 6, or split the slide.")
            bullets.filter { it.length > 110 }.forEach { out += Issue("slide $n", "A bullet of ${it.length} characters is a sentence, not a slide point: \"${it.take(50)}…\".", "Cut it to under 100 characters.") }
            if (i > 0 && bullets.isEmpty() && lines.none { it.startsWith("![") } && i < pages.lastIndex) out += Issue("slide $n", "The slide \"${lines.first()}\" has no content.", "Add points or a picture, or remove it.")
        }
        titles.groupBy { it.lowercase() }.filter { it.value.size > 1 }.keys.forEach { out += Issue("deck", "Two slides share the title \"$it\".", "Give each slide its own title.") }
        return out
    }

    private fun sheet(body: String): List<Issue> {
        val out = ArrayList<Issue>()
        for (sheet in SheetDesigner.split(body)) {
            val rows = sheet.rows
            val tag = "sheet \"${sheet.name}\""
            if (rows.isEmpty()) { out += Issue(tag, "The sheet is empty.", "Add data or remove it."); continue }
            val widths = rows.map { it.size }
            val cols = widths.max()
            rows.forEachIndexed { i, r -> if (r.size != cols && r.any { it.isNotBlank() }) out += Issue("$tag row ${i + 1}", "Has ${r.size} cells but the sheet has $cols columns.", "Add or remove cells so every row has $cols (watch for commas inside text; wrap such text in quotes).") }
            rows[0].forEachIndexed { c, h -> if (h.isBlank()) out += Issue("$tag column ${colName(c)}", "The header is empty.", "Name the column.") }
            rows[0].filter { it.isNotBlank() }.groupBy { it.trim().lowercase() }.filter { it.value.size > 1 }.keys.forEach { out += Issue(tag, "Two columns are both called \"$it\".", "Rename one.") }
            val evaluated = SpreadsheetFormulaEvaluator.evaluateAll(rows)
            rows.forEachIndexed { r, row ->
                row.forEachIndexed { c, cell ->
                    val t = cell.trim()
                    if (t.startsWith("=")) {
                        val shown = evaluated.getOrNull(r)?.getOrNull(c)?.textValue.orEmpty()
                        if (shown.startsWith("#") || shown.startsWith("Err")) out += Issue("$tag ${colName(c)}${r + 1}", "The formula $t gives $shown.", "Fix the references or the arithmetic.")
                        Regex("\\b[A-Z]{1,2}(\\d+)\\b").findAll(t).forEach { m -> if (m.groupValues[1].toInt() > rows.size + 1) out += Issue("$tag ${colName(c)}${r + 1}", "The formula $t points at row ${m.groupValues[1]}, below the last row.", "Point it at an existing row.") }
                    }
                }
            }
            for (c in 0 until cols) {
                val cells = rows.drop(1).mapNotNull { it.getOrNull(c)?.trim()?.takeIf { v -> v.isNotEmpty() && !v.startsWith("=") } }
                if (cells.size < 3) continue
                val numeric = cells.count { Regex("^[₹$€£]?\\s?-?[\\d,]+(\\.\\d+)?%?$").matches(it) }
                if (numeric in 1 until cells.size && numeric >= cells.size / 2) out += Issue("$tag column ${colName(c)}", "Mostly numbers, but ${cells.size - numeric} cell(s) hold text such as \"${cells.first { !Regex("^[₹$€£]?\\s?-?[\\d,]+(\\.\\d+)?%?$").matches(it) }.take(30)}\", so totals and charts skip them.", "Keep only the number in the cell and move units into the header.")
                val blanks = rows.drop(1).count { it.getOrNull(c).isNullOrBlank() }
                if (blanks > 0 && blanks <= rows.size / 3 && rows[0].getOrNull(c).orEmpty().isNotBlank() && numeric > 0) out += Issue("$tag column ${colName(c)}", "$blanks empty cell(s) in a numeric column.", "Fill them or enter 0.")
            }
            rows.drop(1).map { it.joinToString("\u0001") }.filter { it.isNotBlank() }.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += Issue(tag, "Duplicate row: ${it.replace('\u0001', ',').take(60)}.", "Remove the repeated row.") }
        }
        return out
    }

    private fun colName(i: Int): String {
        var n = i; val sb = StringBuilder()
        do { sb.insert(0, 'A' + n % 26); n = n / 26 - 1 } while (n >= 0)
        return sb.toString()
    }

    fun report(name: String, issues: List<Issue>): String =
        if (issues.isEmpty()) "Review of $name: 0 problems found in the content. Tell the user it is clean."
        else "Review of $name: ${issues.size} problem(s). Fix every one with a single edit_document call, then call review_document again until it reports 0.\n" +
            issues.mapIndexed { i, it -> "${i + 1}. [${it.where}] ${it.problem} Fix: ${it.fix}" }.joinToString("\n")
}
