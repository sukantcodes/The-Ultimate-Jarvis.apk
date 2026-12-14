package com.jarvis.assistant.pdfintel

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** Progress stages shown in the chat, in the order they happen. */
enum class PdfStage(val label: String) {
    READING_SOURCE("Reading uploaded document"),
    UNDERSTANDING("Understanding document requirements"),
    SELECTING_DESIGN("Selecting PDF design"),
    PREPARING_CONTENT("Preparing content"),
    GENERATING_VISUALS("Generating diagrams and charts"),
    RENDERING("Rendering PDF"),
    VALIDATING("Validating PDF"),
    REPAIRING("Fixing detected issues"),
    READY("PDF ready"),
}

data class PdfStageEvent(val stage: PdfStage, val detail: String = "")

/** Content step. Implemented on top of the app's provider architecture; returns the model's raw text. Throws [PdfGenerationException]. */
interface PdfContentGenerator { suspend fun generate(prompt: String): String }

class PdfGenerationException(message: String, val retryable: Boolean = true, cause: Throwable? = null) : Exception(message, cause)

data class PdfRenderOutput(val probe: PdfDomProbe?)

/** Rendering step: HTML in, PDF file out. The on-device implementation uses WebView printing; others (remote Chromium, LaTeX) can plug in. */
interface PdfRenderer {
    val engineName: String
    suspend fun render(html: String, options: PdfLayoutOptions, title: String, out: File): PdfRenderOutput
}

/** Opens the rendered PDF and reports page count and text per page. */
interface PdfInspector { suspend fun inspect(file: File): PdfInspection }

data class PdfJob(
    val request: String,
    val sourceText: String? = null,
    /** True when the user attached a document, even if its text could not be read (then extraction failure is reported). */
    val hasSource: Boolean = sourceText != null,
    val questions: List<String> = emptyList(),
    val mode: PdfSelectionMode = PdfSelectionMode.AUTO,
    val manualStyleId: String? = null,
    val pageSize: String? = null,
    val landscape: Boolean? = null,
    val medium: PdfMedium? = null,
    val fidelity: PdfFidelity? = null,
    val watermark: Boolean = false,
    val title: String? = null,
    val output: File,
    /** When true a low-confidence request returns [PdfOutcome.NeedsClarification] instead of using the default style. */
    val askClarification: Boolean = false,
    /** The user's recent style ids, newest first (see [PdfStyleHistory]). */
    val recentStyles: List<String> = emptyList(),
)

/** Everything needed to re-lay-out a finished document in another style without asking the model again. Stored next to the PDF. */
data class PdfSavedDocument(
    val plan: PdfDocumentPlan,
    val styleId: String,
    val selection: PdfSelection,
    val fidelity: PdfFidelity,
    val fidelityExplicit: Boolean,
    val layout: PdfLayoutOptions,
    val questions: List<String>,
    val disclaimer: String?,
)

sealed class PdfOutcome {
    data class Done(
        val file: File, val title: String, val styleId: String, val styleName: String, val pageCount: Int, val bytes: Long,
        val verified: Boolean, val report: PdfQcReport, val selection: PdfSelection, val fidelity: PdfFidelityChoice,
        val warnings: List<String>, val saved: PdfSavedDocument, val repairsUsed: Int, val modelCalls: Int,
    ) : PdfOutcome()
    data class NeedsClarification(val question: String) : PdfOutcome()
    data class Failed(val stage: PdfStage, val message: String, val retryable: Boolean) : PdfOutcome()
    object Cancelled : PdfOutcome()
}

/** Instruction block appended after the style layers so the model returns structured, renderable, themeable output. */
object PdfOutputContract {
    const val TEXT = """=== OUTPUT CONTRACT (the app renders the PDF; you only write the content) ===
Return ONE JSON object and nothing else:
{"metadata":{"title":"","author":"JARVIS","subject":"","keywords":[],"page_size":"A4|A3|A5|Letter","orientation":"portrait|landscape","language":""},
 "asset_requests":[{"slot_id":"fig1","type":"svg_diagram|data_chart|library_diagram","spec":"<svg viewBox=...> markup, or chart JSON {\"type\":\"bar|line\",\"title\":\"\",\"labels\":[],\"series\":[{\"name\":\"\",\"values\":[]}]}, or the id of a ready-made diagram","caption":"","aspect_ratio":"16:9"}],
 "document_html":"semantic HTML body content only",
 "self_check_manifest":{"total_sections":0,"total_questions":0,"equations_count":0,"tables_count":0}}
RULES for document_html: body content only (no <html>, <head>, <style>, <script>, <link>, inline event handlers or remote URLs). The app supplies the stylesheet,
so use its class names (cover-page, cover-title, callout, card, formula-box, theorem-box, step-card, final-answer-box, kpi-card, grid-2, grid-3, timeline,
toc-list, pull-quote, keep-together, page-break) and semantic tags (h1-h3, p, ul, ol, table with <thead>, figure, blockquote, pre><code class="language-x">).
Mathematics: use $...$ and $$...$$ (KaTeX); chemistry: $\ce{H2O}$. Each figure is <figure data-slot="SLOT_ID"></figure> and needs a matching asset_requests entry.
Include every section and every question exactly as required by the fidelity mode. self_check_manifest must state the true counts of what you wrote.
QUALITY BAR (a newly written document is never a plain wall of text): open with a cover or title block; give every section a clear heading, real depth (explanations, worked examples, definitions, not one-line bullets);
use at least three different visual structures that suit the content (table, callout box, formula or theorem box, step cards, KPI cards, timeline, figure with caption); add a diagram or chart whenever it explains something better than words;
end with a summary or key-points section. Never pad, never invent facts, figures, quotations or credentials."""
}

/** Tells the model which bundled items it may use, listed from the library so the names are always real. */
internal fun PdfOutputContract.libraryNote(library: PdfLibrary, styleId: String, subjectId: String?): String {
    val pal = library.palette(styleId)
    val diagrams = library.diagramIds(subjectId)
    return buildString {
        appendLine("=== LIBRARY ITEMS (optional, drawn by the app in this design's colours; use only these names) ===")
        library.iconNames(pal).takeIf { it.isNotEmpty() }?.let { appendLine("Icons: <span data-icon=\"NAME\"></span> NAME in: ${it.joinToString(", ")}") }
        library.stepShapes(pal).takeIf { it.isNotEmpty() }?.let { appendLine("Step markers: <span data-step=\"SHAPE-N\"></span> SHAPE in: ${it.joinToString(", ")}; N = 1 to 10") }
        library.badgeNames(pal).takeIf { it.isNotEmpty() }?.let { appendLine("Badges: <span data-badge=\"NAME\"></span> NAME in: ${it.joinToString(", ")}") }
        if (diagrams.isNotEmpty()) appendLine("Ready-made diagrams: asset_requests type \"library_diagram\" with spec = one id from: ${diagrams.joinToString(", ")}. Use one only when it truly matches the content; otherwise draw your own svg_diagram.")
        library.ornamentNames().takeIf { it.isNotEmpty() }?.let { appendLine("Ornaments: <div data-ornament=\"NAME\"></div> NAME in: ${it.joinToString(", ")}") }
        library.patternNames().takeIf { it.isNotEmpty() }?.let { appendLine("Background patterns: add data-pattern=\"NAME\" to an element that has no style attribute; NAME in: ${it.joinToString(", ")}") }
        library.coverArtNames().takeIf { it.isNotEmpty() }?.let { appendLine("Optional themed cover art: <div class=\"cover-art\" data-art=\"NAME\"></div> NAME in: ${it.joinToString(", ")} (leave data-art out to use this design's own artwork)") }
        appendLine("On a dark background add data-tone=\"light\" to an icon, step or badge span to get its white version.")
        appendLine("Cover: put <div class=\"cover-art\"></div> as the first child of the cover-page element. Use <hr> between major parts; the app draws this design's divider.")
    }.trimEnd()
}

/**
 * The eleven-step PDF flow. Each step is a separate, replaceable piece: understanding/classification and routing are offline, the model
 * is only used for content, drawing figures and rendering are local, validation inspects the real file, and at most [maxRepairs]
 * targeted repairs are attempted. A document that still fails validation is delivered flagged as unverified, never as verified.
 */
class PdfPipeline(
    private val catalog: PdfCatalog,
    private val source: PdfAssetSource,
    private val generator: PdfContentGenerator,
    private val renderer: PdfRenderer,
    private val inspector: PdfInspector,
    private val validator: PdfQualityValidator = PdfQualityValidator(),
    private val generationTimeoutMs: Long = 180_000,
    private val renderTimeoutMs: Long = 120_000,
    private val maxRepairs: Int = 2,
    private val maxGenerationAttempts: Int = 3,
    /** Runs after rendering and before inspection, for example to write the PDF's metadata (the WebView leaves it empty). */
    private val finalizer: suspend (File, PdfDocumentPlan) -> Unit = { _, _ -> },
) {
    private val classifier = PdfRequestClassifier(catalog)
    private val router = PdfStyleRouter(catalog)
    private val assembler = PdfPromptAssembler(source, catalog)
    private val library = PdfLibrary(source, catalog)
    private val composer = PdfHtmlComposer(source, catalog, library)

    suspend fun run(job: PdfJob, onStage: (PdfStageEvent) -> Unit = {}): PdfOutcome {
        try {
            val warnings = mutableListOf<String>()
            // 1-2. source and understanding
            if (job.hasSource) {
                onStage(PdfStageEvent(PdfStage.READING_SOURCE))
                val text = job.sourceText.orEmpty()
                if (text.isBlank()) return PdfOutcome.Failed(PdfStage.READING_SOURCE, "I couldn't read any text from the uploaded document. It may be a scan or a protected file; try a clearer copy or a photo of each page.", false)
                val bad = text.count { it == '\uFFFD' }
                if (bad > 20 && bad * 50 > text.length) return PdfOutcome.Failed(PdfStage.READING_SOURCE, "The text of the uploaded document came out garbled, so converting it would change its content. Please upload a clearer copy.", false)
                if (bad > 0) warnings += "$bad unreadable characters were found in the source"
            }
            onStage(PdfStageEvent(PdfStage.UNDERSTANDING))
            currentCoroutineContext().ensureActive()
            val cls = classifier.classify(job.request, job.hasSource, job.pageSize, job.medium)
            val fidelity = job.fidelity?.let { PdfFidelityChoice(it, true) } ?: cls.fidelity
            var profile = cls.profile.copy(
                preserveVerbatim = fidelity.mode == PdfFidelity.VERBATIM,
                landscape = job.landscape ?: cls.profile.landscape,
                explicitStyleId = if (job.mode == PdfSelectionMode.MANUAL) job.manualStyleId else cls.profile.explicitStyleId,
                recentStyleIds = job.recentStyles,
            )
            val questions = job.questions.ifEmpty { PdfQuestionExtractor.extract(job.sourceText.orEmpty()) }

            // 3. design
            onStage(PdfStageEvent(PdfStage.SELECTING_DESIGN))
            val selection = router.select(profile, job.mode)
            if (job.askClarification && selection.clarification != null) return PdfOutcome.NeedsClarification(selection.clarification)
            val style = catalog.style(selection.styleId)!!
            val examples = library.examples(selection.documentTypeId, style.id, selection.subjectId, selection.questionTypeId)
            val layout = PdfLayoutOptions(profile.pageSize, profile.landscape, profile.medium == PdfMedium.PRINT, job.watermark, profile.language,
                extraCss = examples.css, documentTypeId = selection.documentTypeId, subjectId = selection.subjectId, questionTypeId = selection.questionTypeId)

            // 4. content
            onStage(PdfStageEvent(PdfStage.PREPARING_CONTENT))
            val params = PdfRuntimeParams(
                documentTitle = job.title ?: titleOf(job.request), subject = catalog.subject(selection.subjectId)?.name ?: "General",
                topic = job.request.take(200), content = job.sourceText ?: job.request, questions = questions.joinToString("\n") { "- $it" },
                targetAudience = "General readers", pageSize = layout.pageSize, selectedStyle = style.id, language = profile.language,
            )
            val bundle = try { assembler.assemble(selection, params, fidelity.mode, job.watermark) }
                catch (e: PdfPromptException) { return PdfOutcome.Failed(PdfStage.PREPARING_CONTENT, e.message ?: "The prompt could not be prepared.", false) }
            warnings += bundle.warnings
            val basePrompt = bundle.prompt + "\n\n" + examples.promptText + "\n\n" + PdfOutputContract.TEXT + "\n" + PdfOutputContract.libraryNote(library, bundle.styleId, selection.subjectId)
            var modelCalls = 0
            suspend fun generate(extra: String?): PdfPlanResult.Ok? {
                var feedback = extra
                repeat(maxGenerationAttempts) { attempt ->
                    currentCoroutineContext().ensureActive()
                    val prompt = if (feedback == null) basePrompt else "$basePrompt\n\n=== CORRECTIONS REQUIRED ===\n$feedback\nReturn the complete corrected JSON object."
                    modelCalls++
                    val raw = try { withTimeout(generationTimeoutMs) { generator.generate(prompt) } }
                        catch (e: TimeoutCancellationException) { throw PdfGenerationException("The AI model took too long to answer.", true, e) }
                    when (val r = PdfDocumentPlanParser.parse(raw)) {
                        is PdfPlanResult.Ok -> return r
                        is PdfPlanResult.Invalid -> feedback = "Your previous reply was not valid: ${r.problems.joinToString("; ")}."
                    }
                    if (attempt == maxGenerationAttempts - 1) throw PdfGenerationException("The AI model kept returning an invalid document structure (${feedback}).", true)
                }
                return null
            }
            var ok = try { generate(null) } catch (e: PdfGenerationException) { return PdfOutcome.Failed(PdfStage.PREPARING_CONTENT, e.message ?: "Content generation failed.", e.retryable) } ?: return PdfOutcome.Failed(PdfStage.PREPARING_CONTENT, "No content was produced.", true)
            warnings += ok.warnings
            val requirements = PdfRequirements(questions, selection.disclaimer, fidelity.mode).withQualityFloor(catalog.documentType(selection.documentTypeId), fidelity.mode)
            return finish(job.output, ok.plan, selection, fidelity, layout, questions, requirements, warnings, onStage, modelCalls, ::generate)
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) return PdfOutcome.Failed(PdfStage.RENDERING, "The step timed out.", true)
            return PdfOutcome.Cancelled
        } catch (e: Exception) {
            return PdfOutcome.Failed(PdfStage.RENDERING, e.message ?: e.javaClass.simpleName, true)
        }
    }

    /** Change Style: new theme, same content. No model call is made. */
    suspend fun restyle(saved: PdfSavedDocument, newStyleId: String, out: File, onStage: (PdfStageEvent) -> Unit = {}): PdfOutcome {
        try {
            if (catalog.style(newStyleId) == null) return PdfOutcome.Failed(PdfStage.SELECTING_DESIGN, "That style is not available.", false)
            onStage(PdfStageEvent(PdfStage.SELECTING_DESIGN))
            val selection = saved.selection.copy(styleId = newStyleId, mode = PdfSelectionMode.MANUAL, notes = emptyList())
            val req = PdfRequirements(saved.questions, saved.disclaimer, saved.fidelity)
            return finish(out, saved.plan, selection, PdfFidelityChoice(saved.fidelity, saved.fidelityExplicit), saved.layout, saved.questions, req, mutableListOf(), onStage, 0) { null }
        } catch (e: CancellationException) { return PdfOutcome.Cancelled }
        catch (e: Exception) { return PdfOutcome.Failed(PdfStage.RENDERING, e.message ?: e.javaClass.simpleName, true) }
    }

    private suspend fun finish(
        out: File, startPlan: PdfDocumentPlan, selection: PdfSelection, fidelity: PdfFidelityChoice, layout: PdfLayoutOptions, questions: List<String>,
        req: PdfRequirements, warnings: MutableList<String>, onStage: (PdfStageEvent) -> Unit, startCalls: Int,
        regenerate: suspend (String?) -> PdfPlanResult.Ok?,
    ): PdfOutcome {
        var plan = startPlan
        var extraCss = layout.extraCss
        var repairs = 0
        var calls = startCalls
        var report: PdfQcReport
        var composed: PdfHtmlComposer.Composed
        var inspection: PdfInspection
        while (true) {
            currentCoroutineContext().ensureActive()
            onStage(PdfStageEvent(PdfStage.GENERATING_VISUALS))
            val resolved = PdfAssetResolver.resolve(plan.assetRequests, library, selection.styleId)
            for ((slot, why) in resolved.failures) warnings += "figure $slot skipped: $why"
            val opts = layout.copy(extraCss = extraCss)
            composed = composer.compose(plan, selection.styleId, opts, selection.disclaimer, resolved.svgBySlot)

            onStage(PdfStageEvent(PdfStage.RENDERING, renderer.engineName))
            val rendered = try { withTimeout(renderTimeoutMs) { renderer.render(composed.html, opts, plan.metadata.title, out) } }
                catch (e: TimeoutCancellationException) { return PdfOutcome.Failed(PdfStage.RENDERING, "Rendering took too long. Try a shorter document or a lighter style.", true) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { return PdfOutcome.Failed(PdfStage.RENDERING, "The PDF could not be rendered: ${e.message ?: e.javaClass.simpleName}", true) }

            onStage(PdfStageEvent(PdfStage.VALIDATING))
            try { finalizer(out, plan) } catch (e: CancellationException) { throw e } catch (e: Exception) { warnings += "PDF metadata could not be written: ${e.message}" }
            inspection = try { inspector.inspect(out) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { return PdfOutcome.Failed(PdfStage.VALIDATING, "The PDF could not be opened for checking: ${e.message ?: e.javaClass.simpleName}", true) }
            report = validator.validate(plan, inspection, req, rendered.probe)
            if (report.verified || repairs >= maxRepairs) break

            // Targeted repair: cheap deterministic fixes first, model regeneration only for content problems.
            repairs++
            onStage(PdfStageEvent(PdfStage.REPAIRING, report.critical.joinToString { it.code }))
            val codes = report.critical.map { it.code }.toSet()
            val fix = PdfRepairs.apply(plan, extraCss, codes)
            plan = fix.plan; extraCss = fix.css
            val contentCodes = codes intersect PdfRepairs.MODEL_CODES
            if (contentCodes.isNotEmpty()) {
                val notes = report.critical.filter { it.code in PdfRepairs.MODEL_CODES }.joinToString("\n") { "- ${it.description} Fix: ${it.repairHint}" }
                val again = try { calls++; regenerate(notes) } catch (e: PdfGenerationException) { null }
                if (again != null) plan = again.plan else warnings += "The model could not repair: ${contentCodes.joinToString()}"
            } else if (!fix.changed) break
        }
        onStage(PdfStageEvent(PdfStage.READY))
        warnings += composed.warnings
        val saved = PdfSavedDocument(plan, composed.styleId, selection.copy(styleId = composed.styleId), fidelity.mode, fidelity.explicit, layout.copy(extraCss = extraCss), questions, selection.disclaimer)
        val style = catalog.style(composed.styleId)
        return PdfOutcome.Done(out, plan.metadata.title, composed.styleId, style?.name ?: composed.styleId, inspection.pageCount, inspection.fileBytes, report.verified, report,
            selection.copy(styleId = composed.styleId), fidelity, warnings.distinct(), saved, repairs, calls)
    }

    private fun titleOf(request: String): String =
        request.trim().lines().first().replace(Regex("(?i)^(please |can you |could you )?(create|make|generate|build|prepare|write)( me)?( a| an| the)? ?"), "").trim().trim('.', '!', '?').take(80).replaceFirstChar { it.uppercase() }.ifBlank { "Document" }
}

/** Cheap, deterministic fixes for layout problems. They only add CSS or tidy HTML, never change wording. */
object PdfRepairs {
    /** Problems that need the model: content is missing or markup is invalid. */
    val MODEL_CODES = setOf("CONTENT_OMISSION", "MANIFEST_UNDERCOUNT", "RAW_LATEX_LEAK", "KATEX_PARSE_ERROR", "THIN_CONTENT", "FLAT_LAYOUT")

    data class Fixed(val plan: PdfDocumentPlan, val css: String, val changed: Boolean)

    private val TRAILING_BREAK = Regex("(?is)(<div[^>]*class=\"[^\"]*page-break[^\"]*\"[^>]*>\\s*</div>\\s*)+$")

    fun apply(plan: PdfDocumentPlan, css: String, codes: Set<String>): Fixed {
        var html = plan.documentHtml
        var out = css
        fun addCss(rule: String) { if (!out.contains(rule)) out += "\n$rule" }
        if ("HORIZONTAL_OVERFLOW" in codes) addCss("table{table-layout:fixed;width:100%;font-size:9pt} td,th{overflow-wrap:anywhere} pre,code{white-space:pre-wrap;word-break:break-word} svg,img,figure{max-width:100%}")
        if ("IMAGE_DISTORTION" in codes) addCss("img,svg{height:auto;object-fit:contain}")
        if ("EMPTY_TRAILING_PAGE" in codes) {
            html = TRAILING_BREAK.replace(html.trimEnd(), "")
            addCss("body>*:last-child{break-after:avoid!important;page-break-after:avoid!important;margin-bottom:0!important}")
        }
        if ("MISSING_THEAD" in codes) html = addMissingThead(html)
        if ("REPLACEMENT_CHARACTER" in codes) addCss("body{font-family:'Noto Sans','Noto Sans Devanagari','Noto Sans Bengali','Noto Sans Kannada','Noto Sans Arabic','Noto Sans CJK SC',sans-serif}")
        return Fixed(plan.copy(documentHtml = html), out, html != plan.documentHtml || out != css)
    }

    /** Wraps the first row of each table that has no <thead> so the header repeats on every page. */
    fun addMissingThead(html: String): String = Regex("(?is)<table\\b([^>]*)>(?!\\s*(<caption|<colgroup)?[^<]*<thead)(.*?)</table>").replace(html) { m ->
        val inner = m.groupValues[3]
        if (inner.contains("<thead", true)) return@replace m.value
        val first = Regex("(?is)\\s*(<tbody>\\s*)?(<tr\\b.*?</tr>)").find(inner) ?: return@replace m.value
        val row = first.groupValues[2]
        val rest = inner.removeRange(first.range)
        "<table${m.groupValues[1]}><thead>$row</thead><tbody>${rest.replace(Regex("(?i)</?tbody>"), "")}</tbody></table>"
    }
}

/** Finds question-like items in a source document so the validator can prove none was dropped. */
object PdfQuestionExtractor {
    private val NUMBERED = Regex("^\\s*(?:q(?:uestion)?\\.?\\s*)?(\\d{1,3})\\s*[.):]\\s+(\\S.{8,})$", RegexOption.IGNORE_CASE)

    fun extract(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val found = text.lines().mapNotNull { NUMBERED.matchEntire(it)?.groupValues?.get(2)?.trim() }
            .filter { it.endsWith("?") || it.length > 20 || Regex("(?i)^(what|why|how|state|define|explain|derive|differentiate|calculate|find|prove|write|describe|list|compare|solve)\\b").containsMatchIn(it) }
        return found.take(300)
    }
}

/** JSON form of [PdfSavedDocument] so Change Style survives restarts. The plan uses the same schema the model returns. */
object PdfSavedDocumentCodec {
    fun toJson(s: PdfSavedDocument): String = JSONObject().apply {
        put("style_id", s.styleId); put("fidelity", s.fidelity.name); put("fidelity_explicit", s.fidelityExplicit)
        put("disclaimer", s.disclaimer ?: JSONObject.NULL)
        put("questions", JSONArray(s.questions))
        put("layout", JSONObject().put("page_size", s.layout.pageSize).put("landscape", s.layout.landscape).put("print", s.layout.print)
            .put("watermark", s.layout.watermark).put("language", s.layout.language).put("extra_css", s.layout.extraCss)
            .put("document_type", s.layout.documentTypeId ?: JSONObject.NULL).put("subject", s.layout.subjectId ?: JSONObject.NULL).put("question_type", s.layout.questionTypeId ?: JSONObject.NULL))
        put("selection", JSONObject().put("subject", s.selection.subjectId ?: JSONObject.NULL).put("question_type", s.selection.questionTypeId ?: JSONObject.NULL)
            .put("document_type", s.selection.documentTypeId ?: JSONObject.NULL).put("question_locked", s.selection.questionLocked).put("verbatim_locked", s.selection.verbatimLocked))
        val m = s.plan.metadata
        put("plan", JSONObject().apply {
            put("metadata", JSONObject().put("title", m.title).put("author", m.author).put("subject", m.subject).put("keywords", JSONArray(m.keywords))
                .put("page_size", m.pageSize).put("orientation", if (m.landscape) "landscape" else "portrait").put("language", m.language))
            put("asset_requests", JSONArray(s.plan.assetRequests.map { JSONObject().put("slot_id", it.slotId).put("type", it.kind.name).put("spec", it.spec).put("caption", it.caption).put("aspect_ratio", it.aspectRatio) }))
            put("document_html", s.plan.documentHtml)
            put("self_check_manifest", JSONObject().put("total_sections", s.plan.selfCheck.sections).put("total_questions", s.plan.selfCheck.questions)
                .put("equations_count", s.plan.selfCheck.equations).put("tables_count", s.plan.selfCheck.tables))
        })
    }.toString()

    fun fromJson(text: String, catalog: PdfCatalog): PdfSavedDocument? = try {
        val o = JSONObject(text)
        val plan = (PdfDocumentPlanParser.parse(o.getJSONObject("plan").toString()) as? PdfPlanResult.Ok)?.plan ?: return null
        val l = o.getJSONObject("layout"); val sel = o.getJSONObject("selection")
        val styleId = o.getString("style_id")
        PdfSavedDocument(plan, styleId,
            PdfSelection(styleId, PdfSelectionMode.MANUAL, emptyList(), sel.optString("subject").takeIf { it.isNotEmpty() && it != "null" }, sel.optString("question_type").takeIf { it.isNotEmpty() && it != "null" },
                sel.optString("document_type").takeIf { it.isNotEmpty() && it != "null" }, o.optString("disclaimer").takeIf { it.isNotEmpty() && it != "null" },
                sel.optBoolean("question_locked"), sel.optBoolean("verbatim_locked"), emptyList(), null),
            PdfFidelity.valueOf(o.getString("fidelity")), o.optBoolean("fidelity_explicit"),
            PdfLayoutOptions(l.optString("page_size", "A4"), l.optBoolean("landscape"), l.optBoolean("print"), l.optBoolean("watermark"), l.optString("language", "English"), l.optString("extra_css"),
                l.optString("document_type").takeIf { it.isNotEmpty() && it != "null" }, l.optString("subject").takeIf { it.isNotEmpty() && it != "null" }, l.optString("question_type").takeIf { it.isNotEmpty() && it != "null" }),
            o.optJSONArray("questions").strings(), o.optString("disclaimer").takeIf { it.isNotEmpty() && it != "null" })
            .takeIf { catalog.style(styleId) != null }
    } catch (e: Exception) { null }

    /** Sidecar file next to a PDF. */
    fun sidecar(pdf: File): File = File(pdf.parentFile, pdf.nameWithoutExtension + ".jarvis-pdf.json")
}

/** Quality floor for newly written documents. Conversions of the user's own source are never padded, so they get none. */
internal fun PdfRequirements.withQualityFloor(docType: PdfDocType?, fidelity: PdfFidelity): PdfRequirements {
    if (fidelity != PdfFidelity.NEW_DOCUMENT) return this
    val lowPages = Regex("^(\\d+)").find(docType?.typicalPages.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 2
    val highPages = Regex("-(\\d+)").find(docType?.typicalPages.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: lowPages
    val pages = maxOf(lowPages, (lowPages + highPages) / 4).coerceAtLeast(1)
    return copy(minWords = (pages * 200).coerceIn(300, 1800), minComponents = 3, minHeadings = 3)
}
