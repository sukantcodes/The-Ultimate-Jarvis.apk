package com.jarvis.assistant.pdfintel

/** What was actually found in the rendered PDF file. Produced by an inspector (PDFBox on device, a fake in tests). */
data class PdfInspection(
    val pageCount: Int,
    /** Extracted text of each page, in order. Empty strings mean the page has no extractable text. */
    val pageTexts: List<String>,
    val metadataTitle: String?,
    val fileBytes: Long,
)

/** Result of the pre-print DOM probe that runs inside the WebView (supplied `jarvis_qc_probe.js`, normalised by the engine). */
data class PdfDomProbe(val issues: List<PdfQcIssue>, val tableCount: Int, val headingCount: Int)

enum class PdfSeverity { CRITICAL, WARNING }

data class PdfQcIssue(val code: String, val severity: PdfSeverity, val page: Int?, val description: String, val repairHint: String, val repairable: Boolean = true)

data class PdfQcReport(
    val verified: Boolean,
    val pageCount: Int,
    val searchable: Boolean,
    val expectedQuestions: Int,
    val foundQuestions: Int,
    val issues: List<PdfQcIssue>,
    /** Checks this validator cannot make from text alone; reported so nothing is claimed that was not checked. */
    val notChecked: List<String>,
) {
    val critical: List<PdfQcIssue> get() = issues.filter { it.severity == PdfSeverity.CRITICAL }
}

data class PdfRequirements(
    val questions: List<String> = emptyList(),
    val disclaimer: String? = null,
    val fidelity: PdfFidelity = PdfFidelity.NEW_DOCUMENT,
    val expectTextSelectable: Boolean = true,
    /** Quality floor for newly written documents (0 = not enforced, e.g. verbatim conversions). */
    val minWords: Int = 0,
    val minComponents: Int = 0,
    val minHeadings: Int = 0,
)

/**
 * Checks a rendered PDF against what was asked for. Text-based checks use the extracted PDF text; layout checks (overflow, broken or
 * distorted images, missing table headers) come from the DOM probe that ran before printing. Visual overlap and clipping of drawn
 * content cannot be proven from text, so they are listed in [PdfQcReport.notChecked] unless a probe issue reports them.
 */
class PdfQualityValidator {

    fun validate(plan: PdfDocumentPlan, inspection: PdfInspection, req: PdfRequirements, probe: PdfDomProbe? = null): PdfQcReport {
        val issues = mutableListOf<PdfQcIssue>()
        val allText = inspection.pageTexts.joinToString("\n")

        if (inspection.pageCount <= 0) issues += crit("PAGE_COUNT_UNAVAILABLE", null, "The PDF reports no pages.", "Re-render the document.")
        if (inspection.pageTexts.size != inspection.pageCount && inspection.pageCount > 0)
            issues += warn("PAGE_TEXT_MISMATCH", null, "Text was extracted for ${inspection.pageTexts.size} of ${inspection.pageCount} pages.", "Inspect the PDF with another reader.")
        if (inspection.fileBytes <= 0) issues += crit("EMPTY_FILE", null, "The PDF file is empty.", "Re-render the document.")

        // 6. selectable / searchable text
        val searchable = allText.isNotBlank()
        if (req.expectTextSelectable && !searchable) issues += crit("NO_SELECTABLE_TEXT", null, "No selectable text was found; the pages may be images.", "Render text as HTML text, not as images.")

        // 4/5. empty trailing page(s) and replacement characters
        val last = inspection.pageTexts.lastOrNull()
        if (inspection.pageCount > 1 && last != null && isBlankPage(last)) issues += crit("EMPTY_TRAILING_PAGE", inspection.pageCount, "The last page has no content.", "Remove trailing page breaks and margins that overflow.")
        inspection.pageTexts.forEachIndexed { i, t -> if (t.contains('\uFFFD')) issues += crit("REPLACEMENT_CHARACTER", i + 1, "Page ${i + 1} contains unreadable (U+FFFD) characters.", "Use a font that covers this script.") }

        // 3. raw LaTeX / unrendered math or chemistry
        val raw = RAW_MARKUP.firstOrNull { it.containsMatchIn(allText) }
        if (raw != null) {
            val page = inspection.pageTexts.indexOfFirst { raw.containsMatchIn(it) } + 1
            issues += crit("RAW_LATEX_LEAK", page.takeIf { it > 0 }, "Unrendered math markup appears in the text.", "Run KaTeX/mhchem before printing and fix invalid formulas.")
        }

        // 1/2. expected questions present, no silent omission
        val squashed = squash(allText)
        val missing = req.questions.filter { q -> q.isNotBlank() && !squashed.contains(fingerprint(q)) }
        if (missing.isNotEmpty()) issues += crit("CONTENT_OMISSION", null,
            "${missing.size} of ${req.questions.size} questions are missing from the PDF (first: \"${missing.first().take(60)}\").", "Regenerate with every question included verbatim.")
        if (plan.selfCheck.questions > 0 && req.questions.isNotEmpty() && plan.selfCheck.questions < req.questions.size)
            issues += crit("MANIFEST_UNDERCOUNT", null, "The model declared ${plan.selfCheck.questions} questions but ${req.questions.size} were provided.", "Regenerate with every question included.")
        val headings = probe?.headingCount
        if (headings != null && plan.selfCheck.sections > 0 && headings < plan.selfCheck.sections)
            issues += warn("SECTION_COUNT_LOW", null, "Found $headings headings but ${plan.selfCheck.sections} sections were declared.", "Check that every declared section is present.")
        if (req.fidelity == PdfFidelity.VERBATIM && plan.selfCheck.sections == 0) issues += warn("MANIFEST_EMPTY", null, "No section count was declared for a verbatim conversion.", "Ask the model for a complete self-check manifest.")

        // Quality floor: a newly written document must have real depth and visual structure, not a thin wall of text.
        if (req.minWords > 0) {
            val words = allText.split(Regex("\\s+")).count { it.isNotBlank() }
            if (words < req.minWords) issues += crit("THIN_CONTENT", null, "The document has only $words words; at least ${req.minWords} are expected for this kind of document.", "Expand every section with explanations, examples and details.")
        }
        if (req.minComponents > 0 || req.minHeadings > 0) {
            val kinds = richComponents(plan.documentHtml)
            if (kinds.size < req.minComponents) issues += crit("FLAT_LAYOUT", null, "Only ${kinds.size} kind(s) of visual structure were used (${kinds.joinToString().ifEmpty { "none" }}); at least ${req.minComponents} are expected.", "Add tables, callout boxes, figures, formula boxes or step cards where they help the reader.")
            val headings = Regex("(?i)<h[1-3]\\b").findAll(plan.documentHtml).count()
            if (headings < req.minHeadings) issues += crit("FLAT_LAYOUT", null, "Only $headings headings were found; at least ${req.minHeadings} are expected.", "Organise the content into clearly headed sections.")
        }

        // 7. metadata
        val title = inspection.metadataTitle
        if (title.isNullOrBlank()) issues += warn("METADATA_TITLE_MISSING", null, "The PDF has no title in its metadata.", "Set the document title before saving.")
        else if (title.contains('\uFFFD')) issues += warn("METADATA_TITLE_INVALID", null, "The PDF title contains invalid characters.", "Set a clean document title.")

        // 9. disclaimer
        req.disclaimer?.let { d ->
            if (!squashed.contains(squash(PdfSafety.DISCLAIMER_MARKER)) || !squashed.contains(fingerprint(d.substringAfter(':').trim())))
                issues += crit("DISCLAIMER_MISSING", 1, "The required informational disclaimer is not in the PDF.", "Add the disclaimer banner on the first page.")
        }
        for (rx in FABRICATION) if (rx.containsMatchIn(allText)) issues += warn("OFFICIAL_CLAIM", null, "The text may claim official certification (${rx.pattern}).", "Remove claims of official status.", repairable = true)

        // 8/10/11/12. layout findings from the DOM probe
        probe?.issues?.let { issues += it }
        if (probe != null && plan.selfCheck.tables > 0 && probe.tableCount < plan.selfCheck.tables)
            issues += warn("TABLE_COUNT_LOW", null, "Found ${probe.tableCount} tables but ${plan.selfCheck.tables} were declared.", "Check that every table was kept.")

        val critical = issues.any { it.severity == PdfSeverity.CRITICAL }
        val notChecked = buildList {
            add("visual overlap and clipping of drawn content (only reported when the pre-print layout probe finds it)")
            if (probe == null) { add("image aspect ratios"); add("table header repetition") }
        }
        return PdfQcReport(!critical, inspection.pageCount, searchable, req.questions.size, req.questions.size - missing.size, issues, notChecked)
    }

    /** Distinct kinds of visual structure present in the document HTML. */
    fun richComponents(html: String): Set<String> = buildSet {
        if (Regex("(?i)<table\\b").containsMatchIn(html)) add("table")
        if (Regex("(?i)<figure\\b|<svg\\b|<img\\b").containsMatchIn(html)) add("figure")
        if (Regex("(?i)class=\"[^\"]*\\b(callout|pull-quote|disclaimer-banner)\\b").containsMatchIn(html)) add("callout")
        if (Regex("(?i)class=\"[^\"]*\\b(card|kpi-card|step-card|grid-2|grid-3|timeline|flashcard)\\b").containsMatchIn(html)) add("cards")
        if (Regex("(?i)class=\"[^\"]*\\b(formula-box|theorem-box|final-answer-box)\\b|\\$\\$|\\\\ce\\{|<pre\\b").containsMatchIn(html)) add("formula/code")
        if (Regex("(?i)<(ul|ol)\\b").containsMatchIn(html)) add("list")
    }

    private fun isBlankPage(t: String): Boolean {
        val body = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // A page holding only a page number or a one-line running footer is still an empty page.
        return body.isEmpty() || (body.size == 1 && body[0].length <= 40) || body.all { it.matches(Regex("(page\\s*)?\\d+(\\s*(of|/)\\s*\\d+)?", RegexOption.IGNORE_CASE)) }
    }

    private fun crit(code: String, page: Int?, d: String, hint: String) = PdfQcIssue(code, PdfSeverity.CRITICAL, page, d, hint)
    private fun warn(code: String, page: Int?, d: String, hint: String, repairable: Boolean = true) = PdfQcIssue(code, PdfSeverity.WARNING, page, d, hint, repairable)

    companion object {
        private val RAW_MARKUP = listOf(
            Regex("\\\\(frac|sqrt|begin|end|ce|mathrm|alpha|beta|sum|int|text)\\b\\s*[{\\\\a-zA-Z]"),
            Regex("\\$\\$[^$]{2,}\\$\\$"),
            Regex("(?<![\\w\\\\])\\$[^$\\s][^$]{1,80}[^$\\s]\\$(?!\\d)"),
        )
        private val FABRICATION = listOf(
            Regex("\\b(officially certified|certified true copy|government of [a-z ]+ seal|issued by the (ministry|government))\\b", RegexOption.IGNORE_CASE),
        )

        /** Lower-case, collapsed whitespace and punctuation: robust to line wrapping, hyphenation marks and ligatures in extracted text. */
        fun normalize(s: String): String = s.lowercase().replace('\u00A0', ' ').replace(Regex("[\\u00AD\\uFB00-\\uFB06]"), "").replace(Regex("\\s+"), " ").trim()

        /** Letters, digits and single spaces only: robust to punctuation, wrapping and markup differences between source and PDF text. */
        fun squash(s: String): String = normalize(s.replace(Regex("<[^>]+>"), " ")).replace(Regex("[^\\p{L}\\p{N} ]"), "").replace(Regex(" +"), " ").trim()

        /** Comparison key of a question: its first 80 squashed characters. */
        fun fingerprint(q: String): String = squash(q).take(80).trim()
    }
}
