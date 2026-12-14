package com.jarvis.assistant.pdfintel

/** The values behind the placeholder contract used by every prompt module. */
data class PdfRuntimeParams(
    val documentTitle: String,
    val subject: String,
    val topic: String,
    val content: String,
    val questions: String,
    val targetAudience: String,
    val pageSize: String,
    val selectedStyle: String,
    val language: String,
)

/** One loaded prompt module: the text of its single fenced prompt block, with its placeholders still unresolved. */
data class PdfPromptModule(val path: String, val body: String)

data class PdfPromptBundle(
    val prompt: String,
    val styleId: String,
    val subjectId: String?,
    val questionTypeId: String?,
    /** Module files actually read for this request (never more than style + subject + question + assembler). */
    val loadedModules: List<String>,
    /** Non-fatal problems: a module was unavailable and a fallback was used, a placeholder was blank, and so on. */
    val warnings: List<String>,
)

class PdfPromptException(message: String) : Exception(message)

/**
 * Builds the generation prompt from a routing result by lazily loading only the needed modules, as the assembler template defines:
 * routing index (already in memory) + one style + one subject + one question type + safety and fidelity overrides.
 * Long [PdfRuntimeParams.content] and [PdfRuntimeParams.questions] are included once in the runtime block, not pasted into every
 * `[CONTENT]` reference of a module.
 */
class PdfPromptAssembler(private val source: PdfAssetSource, private val catalog: PdfCatalog, cacheSize: Int = 24) {
    private val cache = object : LinkedHashMap<String, PdfPromptModule>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PdfPromptModule>?) = size > cacheSize
    }

    @Volatile var readCount: Int = 0
        private set

    /** Loads a module (cached). Returns null when the file is missing, unsafe or does not contain exactly one prompt block. */
    @Synchronized
    fun module(path: String): PdfPromptModule? {
        cache[path]?.let { return it }
        if (!PdfAssetSource.isSafePath(path) || !path.startsWith("prompts/") || !path.endsWith(".md")) return null
        val raw = source.readText(path) ?: return null
        readCount++
        val body = extractPromptBlock(raw) ?: return null
        return PdfPromptModule(path, body).also { cache[path] = it }
    }

    /** Issues in a module's placeholders: unknown `[UPPER_CASE]` tokens are malformed references. */
    fun moduleProblems(m: PdfPromptModule): List<String> =
        PLACEHOLDER.findAll(m.body).map { it.groupValues[1] }.filter { it !in PLACEHOLDERS }.distinct().map { "unknown placeholder [$it] in ${m.path}" }.toList()

    fun assemble(
        selection: PdfSelection,
        params: PdfRuntimeParams,
        fidelity: PdfFidelity,
        watermark: Boolean = false,
    ): PdfPromptBundle {
        val warnings = mutableListOf<String>()
        val loaded = mutableListOf<String>()
        val missing = paramProblems(params)
        if (missing.any { it.startsWith("blank [CONTENT]") && fidelity != PdfFidelity.NEW_DOCUMENT }) {
            throw PdfPromptException("Source content is empty but the fidelity mode is ${fidelity.label}")
        }
        warnings += missing

        val assembler = module(catalog.assemblerPath)?.also { loaded += it.path }
        if (assembler == null) warnings += "assembler template unavailable; using the built-in layout"

        var styleId = selection.styleId
        var styleModule = catalog.style(styleId)?.let { module(it.promptPath) }
        if (styleModule == null) {
            warnings += "style module for $styleId unavailable; falling back to ${PdfCatalog.DEFAULT_STYLE}"
            styleId = PdfCatalog.DEFAULT_STYLE
            styleModule = catalog.style(styleId)?.let { module(it.promptPath) }
                ?: throw PdfPromptException("No style module could be loaded, not even the default style")
        }
        loaded += styleModule.path
        val subjectModule = selection.subjectId?.let { id -> catalog.subject(id)?.let { module(it.promptPath) } }
        if (selection.subjectId != null && subjectModule == null) warnings += "subject module ${selection.subjectId} unavailable; continuing without it"
        subjectModule?.let { loaded += it.path }
        val questionModule = selection.questionTypeId?.let { id -> catalog.questionType(id)?.let { module(it.promptPath) } }
        if (selection.questionTypeId != null && questionModule == null) warnings += "question module ${selection.questionTypeId} unavailable; continuing without it"
        questionModule?.let { loaded += it.path }
        for (m in listOfNotNull(styleModule, subjectModule, questionModule)) warnings += moduleProblems(m)

        val resolved = params.copy(selectedStyle = styleId)
        fun fill(m: PdfPromptModule?) = m?.let { substituteShort(it.body, resolved) }.orEmpty()

        val sb = StringBuilder()
        sb.appendLine("[SYSTEM: JARVIS PDF DOCUMENT ARCHITECT]")
        sb.appendLine("Generate a complete, print-ready semantic HTML5 + CSS3 Paged Media document for deterministic PDF rendering by the app. You do not render the PDF yourself; the app does.")
        sb.appendLine()
        sb.appendLine("=== LAYER 1: VISUAL STYLE SPECIFICATION ===")
        sb.appendLine(fill(styleModule))
        if (subjectModule != null) {
            sb.appendLine().appendLine("=== LAYER 2: SUBJECT-AWARE ARCHITECTURE ===").appendLine(fill(subjectModule))
        }
        if (questionModule != null) {
            sb.appendLine().appendLine("=== LAYER 3: QUESTION-TYPE BLUEPRINT ===").appendLine(fill(questionModule))
        }
        sb.appendLine().appendLine("=== LAYER 4: DOMAIN SAFETY & FIDELITY OVERRIDES ===")
        sb.appendLine("- Source Fidelity Mode: ${fidelity.directive}")
        selection.disclaimer?.let {
            sb.appendLine("- Sensitive Domain Disclaimer (mandatory, show prominently on the first page and keep it in the footer): \"$it\"")
            sb.appendLine("- ${PdfSafety.NEVER_FABRICATE}")
        }
        if (selection.questionLocked) sb.appendLine("- Question template lock: follow the question-type blueprint exactly and keep every question from [QUESTIONS] verbatim, in order.")
        sb.appendLine("- Watermark Policy: " + if (watermark) "add a subtle \"Created By Jarvis\" footer line" else "NONE")
        sb.appendLine().appendLine("=== LAYER 5: RUNTIME PARAMETERS ===")
        sb.appendLine("- [DOCUMENT_TITLE]: ${resolved.documentTitle}")
        sb.appendLine("- [SUBJECT]: ${resolved.subject}")
        sb.appendLine("- [TOPIC]: ${resolved.topic}")
        sb.appendLine("- [TARGET_AUDIENCE]: ${resolved.targetAudience}")
        sb.appendLine("- [PAGE_SIZE]: ${resolved.pageSize}")
        sb.appendLine("- [SELECTED_STYLE]: ${resolved.selectedStyle}")
        sb.appendLine("- [LANGUAGE]: ${resolved.language}")
        sb.appendLine("- [CONTENT]:").appendLine(resolved.content.ifBlank { "(none)" })
        sb.appendLine("- [QUESTIONS]:").appendLine(resolved.questions.ifBlank { "(none)" })
        return PdfPromptBundle(sb.toString().trimEnd(), styleId, subjectModule?.let { selection.subjectId }, questionModule?.let { selection.questionTypeId }, loaded, warnings.distinct())
    }

    /** Placeholders whose value would make the prompt useless or misleading. */
    fun paramProblems(p: PdfRuntimeParams): List<String> = buildList {
        if (p.documentTitle.isBlank()) add("blank [DOCUMENT_TITLE]")
        if (p.content.isBlank()) add("blank [CONTENT]")
        if (p.pageSize.isBlank()) add("blank [PAGE_SIZE]")
        if (p.language.isBlank()) add("blank [LANGUAGE]")
        if (p.selectedStyle.isBlank()) add("blank [SELECTED_STYLE]")
    }

    /** Short values are substituted inline; [CONTENT] and [QUESTIONS] stay as references to the runtime block. */
    private fun substituteShort(text: String, p: PdfRuntimeParams): String {
        val values = mapOf(
            "DOCUMENT_TITLE" to p.documentTitle, "SUBJECT" to p.subject, "TOPIC" to p.topic, "TARGET_AUDIENCE" to p.targetAudience,
            "PAGE_SIZE" to p.pageSize, "SELECTED_STYLE" to p.selectedStyle, "LANGUAGE" to p.language,
        )
        return PLACEHOLDER.replace(text) { m -> values[m.groupValues[1]]?.takeIf { it.isNotBlank() } ?: m.value }
    }

    companion object {
        val PLACEHOLDERS = setOf("DOCUMENT_TITLE", "SUBJECT", "TOPIC", "CONTENT", "QUESTIONS", "TARGET_AUDIENCE", "PAGE_SIZE", "SELECTED_STYLE", "LANGUAGE")
        private val PLACEHOLDER = Regex("\\[([A-Z][A-Z_]{3,})]")
        private val FENCE = Regex("```text\\r?\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)

        fun extractPromptBlock(markdown: String): String? {
            val blocks = FENCE.findAll(markdown).toList()
            if (blocks.size != 1) return null
            return blocks[0].groupValues[1].trim().ifEmpty { null }
        }
    }
}
