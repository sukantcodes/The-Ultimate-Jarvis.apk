package com.jarvis.assistant.website.engine

enum class WebsiteInspectionSeverity {
    ERROR,
    WARNING,
    INFO
}

data class WebsiteInspectionFinding(
    val code: String,
    val severity: WebsiteInspectionSeverity,
    val message: String,
    val evidence: String = ""
)

data class WebsiteInspectionReport(
    val findings: List<WebsiteInspectionFinding>
) {
    val errors: List<WebsiteInspectionFinding>
        get() = findings.filter { it.severity == WebsiteInspectionSeverity.ERROR }

    val warnings: List<WebsiteInspectionFinding>
        get() = findings.filter { it.severity == WebsiteInspectionSeverity.WARNING }

    val passed: Boolean
        get() = errors.isEmpty()

    fun toMarkdown(): String {
        val rows = findings.joinToString(separator = "\n") { finding ->
            val evidence = finding.evidence.replace("|", "\\|").ifBlank { "None" }
            "| ${finding.severity.name} | ${finding.code} | ${finding.message} | $evidence |"
        }.ifBlank { "| INFO | CLEAN | No static defects detected. | None |" }
        return """
# Website Static Inspection

Status: ${if (passed) "PASS" else "FAIL"}

- Errors: ${errors.size}
- Warnings: ${warnings.size}
- Total findings: ${findings.size}

| Severity | Code | Finding | Evidence |
| --- | --- | --- | --- |
$rows
        """.trimIndent()
    }
}

class WebsiteStaticInspector {
    fun inspect(bundle: WebsiteBundle): WebsiteInspectionReport = inspect(bundle.html())

    fun inspect(html: String): WebsiteInspectionReport {
        val findings = mutableListOf<WebsiteInspectionFinding>()
        fun finding(code: String, severity: WebsiteInspectionSeverity, message: String, evidence: String = "") {
            findings += WebsiteInspectionFinding(code, severity, message, evidence.take(160))
        }

        if (html.isBlank()) {
            finding("EMPTY_DOCUMENT", WebsiteInspectionSeverity.ERROR, "The HTML document is empty.")
            return WebsiteInspectionReport(findings)
        }
        if (!html.trimStart().startsWith("<!doctype html>", ignoreCase = true)) {
            finding("DOCTYPE_MISSING", WebsiteInspectionSeverity.ERROR, "The HTML5 doctype is missing.")
        }

        val tags = TAG.findAll(html).toList()
        val htmlTag = tags.firstOrNull { it.groupValues[1].equals("html", true) }?.value.orEmpty()
        if (attribute(htmlTag, "lang").isNullOrBlank()) {
            finding("LANG_MISSING", WebsiteInspectionSeverity.ERROR, "The root html element needs a language.")
        }
        if (tags.none { it.groupValues[1].equals("meta", true) && attribute(it.value, "name").equals("viewport", true) }) {
            finding("VIEWPORT_MISSING", WebsiteInspectionSeverity.ERROR, "The viewport metadata is missing.")
        }
        if (elementText(html, "title").isBlank()) {
            finding("TITLE_MISSING", WebsiteInspectionSeverity.ERROR, "The page title is missing or empty.")
        }
        val description = tags.firstOrNull {
            it.groupValues[1].equals("meta", true) && attribute(it.value, "name").equals("description", true)
        }?.let { attribute(it.value, "content") }.orEmpty()
        if (description.isBlank()) {
            finding("DESCRIPTION_MISSING", WebsiteInspectionSeverity.WARNING, "The meta description is missing or empty.")
        }

        val ids = tags.mapNotNull { tag -> attribute(tag.value, "id")?.takeIf(String::isNotBlank) }
        ids.groupingBy { it }.eachCount().filterValues { it > 1 }.forEach { (id, count) ->
            finding("DUPLICATE_ID", WebsiteInspectionSeverity.ERROR, "An id is used $count times.", id)
        }
        val idSet = ids.toSet()
        val fragmentReferences = tags.flatMap { tag ->
            listOf("href", "aria-controls", "aria-labelledby", "aria-describedby").mapNotNull { name ->
                attribute(tag.value, name)?.takeIf { it.startsWith("#") || name.startsWith("aria-") }
            }
        }.flatMap { value -> value.removePrefix("#").split(Regex("\\s+")).filter(String::isNotBlank) }
        fragmentReferences.distinct().filterNot(idSet::contains).forEach { reference ->
            finding("BROKEN_REFERENCE", WebsiteInspectionSeverity.ERROR, "A fragment or ARIA reference has no target.", reference)
        }

        val mainCount = tags.count { it.groupValues[1].equals("main", true) }
        if (mainCount != 1) {
            finding("MAIN_COUNT", WebsiteInspectionSeverity.ERROR, "The document must contain exactly one main landmark.", mainCount.toString())
        }
        val h1Count = Regex("<h1\\b", RegexOption.IGNORE_CASE).findAll(html).count()
        if (h1Count != 1) {
            finding("H1_COUNT", WebsiteInspectionSeverity.WARNING, "The document should contain exactly one h1.", h1Count.toString())
        }
        if (!html.contains("Skip to content", ignoreCase = true)) {
            finding("SKIP_LINK_MISSING", WebsiteInspectionSeverity.WARNING, "A keyboard skip link was not found.")
        }

        tags.filter { it.groupValues[1].equals("img", true) }.forEach { image ->
            if (attribute(image.value, "alt") == null) {
                finding("IMAGE_ALT_MISSING", WebsiteInspectionSeverity.ERROR, "An image has no alt attribute.", image.value)
            }
            if (attribute(image.value, "loading") == null) {
                finding("IMAGE_LOADING_UNSET", WebsiteInspectionSeverity.WARNING, "An image has no loading policy.", image.value)
            }
        }
        tags.filter { it.groupValues[1].lowercase() in FORM_CONTROLS }.forEach { control ->
            val type = attribute(control.value, "type").orEmpty().lowercase()
            if (type !in NON_LABELLED_INPUT_TYPES && !hasAccessibleLabel(html, control.range.first, control.value)) {
                finding("CONTROL_LABEL_MISSING", WebsiteInspectionSeverity.ERROR, "A form control has no accessible label.", control.value)
            }
        }

        if (Regex("href\\s*=\\s*[\"']#[\"']", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            finding("PLACEHOLDER_LINK", WebsiteInspectionSeverity.ERROR, "A placeholder href was found.")
        }
        if (Regex("(?:href|src)\\s*=\\s*[\"']javascript:", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            finding("JAVASCRIPT_URL", WebsiteInspectionSeverity.ERROR, "A javascript URL was found.")
        }
        if (Regex("\\son[a-z]+\\s*=", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            finding("INLINE_HANDLER", WebsiteInspectionSeverity.WARNING, "Inline event handlers reduce policy compatibility.")
        }
        if (html.contains("console.error", ignoreCase = true)) {
            finding("CONSOLE_ERROR", WebsiteInspectionSeverity.ERROR, "The runtime contains console.error.")
        }
        if (!html.contains("prefers-reduced-motion", ignoreCase = true)) {
            finding("REDUCED_MOTION_MISSING", WebsiteInspectionSeverity.ERROR, "A reduced-motion fallback was not found.")
        }
        if (!html.contains("min-height: 44px", ignoreCase = true)) {
            finding("TOUCH_TARGET_UNVERIFIED", WebsiteInspectionSeverity.WARNING, "A 44px minimum touch target rule was not found.")
        }
        if (!html.contains("min-width: 320px", ignoreCase = true)) {
            finding("MIN_WIDTH_UNVERIFIED", WebsiteInspectionSeverity.WARNING, "The 320px responsive floor was not found.")
        }
        if (!html.contains("overflow-x: hidden", ignoreCase = true)) {
            finding("OVERFLOW_GUARD_MISSING", WebsiteInspectionSeverity.WARNING, "A horizontal overflow guard was not found.")
        }
        if (!Regex("@media\\s*\\(", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            finding("RESPONSIVE_RULES_MISSING", WebsiteInspectionSeverity.ERROR, "No responsive media query was found.")
        }
        if (Regex("<form\\b", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            if (!html.contains("checkValidity()")) {
                finding("FORM_VALIDATION_MISSING", WebsiteInspectionSeverity.ERROR, "A form has no visible client-side validation path.")
            }
            if (!Regex("aria-live\\s*=|role\\s*=\\s*[\"']status", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
                finding("FORM_STATUS_MISSING", WebsiteInspectionSeverity.ERROR, "A form has no accessible status region.")
            }
        }
        return WebsiteInspectionReport(findings.distinctBy { Triple(it.code, it.message, it.evidence) })
    }

    private fun hasAccessibleLabel(html: String, offset: Int, tag: String): Boolean {
        if (!attribute(tag, "aria-label").isNullOrBlank() || !attribute(tag, "aria-labelledby").isNullOrBlank()) return true
        val id = attribute(tag, "id")
        if (!id.isNullOrBlank() && Regex("<label\\b[^>]*\\bfor\\s*=\\s*[\"']${Regex.escape(id)}[\"']", RegexOption.IGNORE_CASE).containsMatchIn(html)) return true
        val before = html.substring(0, offset)
        return before.lastIndexOf("<label", ignoreCase = true) > before.lastIndexOf("</label", ignoreCase = true)
    }

    private fun attribute(tag: String, name: String): String? =
        Regex("""\b${Regex.escape(name)}\s*=\s*(["'])(.*?)\1""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(tag)?.groupValues?.get(2)

    private fun elementText(html: String, name: String): String =
        Regex("<$name\\b[^>]*>(.*?)</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()

    private companion object {
        val TAG = Regex("<([a-z][a-z0-9-]*)\\b[^>]*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val FORM_CONTROLS = setOf("input", "textarea", "select")
        val NON_LABELLED_INPUT_TYPES = setOf("hidden", "submit", "button", "reset", "image")
    }
}
