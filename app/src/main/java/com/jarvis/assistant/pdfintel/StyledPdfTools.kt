package com.jarvis.assistant.pdfintel

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.builtin.bool
import com.jarvis.assistant.tools.builtin.str
import com.jarvis.assistant.tools.files.AtomicFiles
import com.jarvis.assistant.tools.files.DocumentExtractor
import com.jarvis.assistant.tools.files.ExtractOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Chat tools for the PDF Style Intelligence system. Registered next to the other document tools. */
class StyledPdfTools(private val app: Context) {
    fun all(): List<Tool> = listOf(CreateStyledPdf(app), RestylePdf(app))

    internal companion object {
        /** Runs [block] and cancels it when the user presses Stop (the tool context reports it by flag, not by cancelling the coroutine). */
        suspend fun <T> cancellable(ctx: ToolContext, block: suspend () -> T): T = coroutineScope {
            val work = async { block() }
            val watcher = launch { while (isActive && !work.isCompleted) { if (ctx.cancelled) work.cancel(CancellationException("Stopped by the user")); delay(250) } }
            try { work.await() } finally { watcher.cancel() }
        }

        fun size(bytes: Long): String = if (bytes >= 1_048_576) String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0) else "${maxOf(1, bytes / 1024)} KB"

        fun summary(o: PdfOutcome.Done, rel: String): String = buildString {
            append("Created $rel: \"${o.title}\", ${o.pageCount} page(s), ${size(o.bytes)}, style ${o.styleName}, ${o.fidelity.mode.label}")
            if (!o.fidelity.explicit && o.fidelity.mode == PdfFidelity.VERBATIM) append(" (chosen by default because a source document was attached; tell me if you want it summarised or reformatted instead)")
            append(".\n")
            if (o.verified) append("Validation: passed (")
            else append("Validation: NOT passed. The file was delivered but is not verified. Problems: ${o.report.critical.joinToString("; ") { it.description }}. (")
            append("${o.report.foundQuestions}/${o.report.expectedQuestions} expected questions found, text ${if (o.report.searchable) "is" else "is NOT"} selectable, ${o.repairsUsed} repair attempt(s)).\n")
            o.selection.notes.forEach { append("Note: $it\n") }
            o.selection.disclaimer?.let { append("An informational-use disclaimer is printed on the first page; the document is not official or certified.\n") }
            o.warnings.take(6).forEach { append("Note: $it\n") }
            append("Not checked automatically: ${o.report.notChecked.first()}.")
        }

        fun failure(f: PdfOutcome.Failed) = ToolResult.Error("${f.stage.label} failed: ${f.message}" + if (f.retryable) " You can try again." else "")
    }
}

class CreateStyledPdf(private val app: Context) : Tool {
    override val spec = ToolSpec(
        "create_styled_pdf",
        "Create a professionally designed, validated PDF using the PDF Style Intelligence system (60 visual styles, subject and question-type layouts, math, chemistry, code, tables, diagrams, charts, multilingual text). " +
            "This is the ONLY way to make a PDF: use it for every PDF request, never create_document or write_file. Call it directly with the request; do not ask which style, the app picks the best-fitting and a fresh design for each document (it avoids repeating recent styles). To change a PDF's content call it again with overwrite=true; to change only its look use restyle_pdf. 'request' is the user's request in their words. For a conversion of an uploaded file pass 'source_path' (never retype the file). " +
            "The app chooses the style from the user's PDF settings (Auto, Recommend or Manual); pass 'style_id' only when the user named a style. " +
            "'fidelity' only when the user said: verbatim, light_reformat, summarize or new. The result states honestly whether validation passed.",
        listOf(
            ToolParam("request", description = "What the user asked for, in their words.", required = true),
            ToolParam("path", description = "Output file, for example documents/notes.pdf (default derived from the title)."),
            ToolParam("title", description = "Document title if the user gave one."),
            ToolParam("source_path", description = "Workspace path of an uploaded document to convert; its full text is used."),
            ToolParam("source_text", description = "Text to convert when there is no file."),
            ToolParam("questions", "array", "Exact questions that must all appear in the PDF."),
            ToolParam("style_id", description = "A style id when the user named one."),
            ToolParam("fidelity", description = "verbatim | light_reformat | summarize | new", enumValues = listOf("verbatim", "light_reformat", "summarize", "new")),
            ToolParam("page_size", description = "A4, A3, A5 or Letter."),
            ToolParam("landscape", "boolean"),
            ToolParam("overwrite", "boolean"),
        ),
        Risk.WRITE, "documents",
    )

    override val timeoutMs: Long get() = 600_000L
    override fun describe(args: JsonObject) = "Create a designed PDF"

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val request = args.str("request")?.trim().orEmpty()
        if (request.isEmpty()) return ToolResult.Error("request is required")
        val settings = PdfCreationSettings(app)
        val runtime = PdfIntelRuntime
        val catalog = try { runtime.catalog(app) } catch (e: IllegalStateException) { return ToolResult.Error("The PDF style library could not be loaded: ${e.message}") }

        val styleArg = args.str("style_id")?.takeIf { catalog.style(it) != null }
        if (args.str("style_id") != null && styleArg == null) return ToolResult.Error("Unknown style_id \"${args.str("style_id")}\". Leave it out and the app will choose.")
        val mode = if (styleArg != null) PdfSelectionMode.MANUAL else settings.mode
        val manualStyle = styleArg ?: if (mode == PdfSelectionMode.MANUAL) settings.manualStyleId else null

        // Source document: read fully; a partial read of a document that must be preserved is reported, not hidden.
        var sourceText = args.str("source_text")
        var hasSource = !sourceText.isNullOrBlank()
        val srcPath = args.str("source_path")
        if (!srcPath.isNullOrBlank()) {
            hasSource = true
            val f = try { ctx.workspace.resolve(srcPath) } catch (e: Exception) { return ToolResult.Error("Cannot open source: ${e.message}") }
            if (!f.isFile) return ToolResult.Error("No such source file: $srcPath")
            ctx.progress("${PdfStage.READING_SOURCE.label}…")
            val doc = try { withContext(Dispatchers.IO) { DocumentExtractor().extract(f, ExtractOptions(extractArchiveText = true)) } }
                catch (e: Exception) { return ToolResult.Error("The uploaded document could not be read: ${e.message}") }
            if (doc.needsOcr && doc.text.isBlank()) return ToolResult.Error("The uploaded document is scanned (no text layer), so its text cannot be read exactly. Send a photo of each page or a text version.")
            if (doc.truncated) return ToolResult.Error("The uploaded document is too long to convert in one piece without dropping content. Convert it in parts (for example by chapter).")
            sourceText = doc.text
        }

        val fidelity = when (args.str("fidelity")) {
            "verbatim" -> PdfFidelity.VERBATIM; "light_reformat" -> PdfFidelity.LIGHTLY_REFORMATTED
            "summarize" -> PdfFidelity.SUMMARIZED; "new" -> PdfFidelity.NEW_DOCUMENT; else -> null
        }
        val questions = args.getAsJsonArray("questions")?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() } }.orEmpty()
        val title = args.str("title")?.takeIf { it.isNotBlank() }
        val rel = args.str("path")?.takeIf { it.endsWith(".pdf", true) } ?: ("documents/" + (title ?: request).lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "document" } + ".pdf")
        val out = ctx.workspace.resolve(rel)
        if (out.exists() && args.bool("overwrite") != true) return ToolResult.Error("$rel already exists. Pass overwrite=true to replace it.")
        out.parentFile?.mkdirs()
        // Render into a unique temp beside the target. The previous PDF (when overwriting)
        // is replaced only after a successful render; failure/cancel deletes only the temp.
        val tmpOut = AtomicFiles.uniqueTempSibling(out, ".render.tmp.pdf")

        val job = PdfJob(
            request = request, sourceText = sourceText, hasSource = hasSource, questions = questions, mode = mode, manualStyleId = manualStyle,
            pageSize = args.str("page_size")?.takeIf { it.isNotBlank() } ?: settings.pageSize,
            landscape = args.bool("landscape") ?: settings.landscape, medium = settings.medium.takeIf { it != PdfMedium.HYBRID },
            fidelity = fidelity, watermark = true, title = title, output = tmpOut, recentStyles = PdfStyleHistory(app).recent(),
            // Only a request too vague to classify at all (no source, no style named) gets one short question.
            askClarification = !hasSource && styleArg == null,
        )
        val pipeline = runtime.pipeline(app)

        val outcome = try {
            StyledPdfTools.cancellable(ctx) { pipeline.run(job) { ctx.progress("${it.stage.label}…") } }
        } catch (e: CancellationException) {
            tmpOut.delete()
            return ToolResult.Error("Stopped. No PDF was delivered" + if (out.exists()) "; the previous $rel is unchanged." else ".")
        }
        return when (outcome) {
            is PdfOutcome.Done -> {
                val moved = withContext(Dispatchers.IO) {
                    runCatching {
                        check(tmpOut.isFile && tmpOut.length() > 0L) { "the renderer produced no PDF" }
                        AtomicFiles.moveReplace(tmpOut, out)
                        runtime.store(app).save(out, outcome.saved)
                    }
                }
                if (moved.isFailure) {
                    tmpOut.delete()
                    ToolResult.Error("The PDF rendered but saving it to $rel failed: ${moved.exceptionOrNull()?.message}.")
                } else {
                    PdfStyleHistory(app).record(outcome.styleId)
                    ToolResult.Ok(StyledPdfTools.summary(outcome, rel), listOf(ToolArtifact(out.path, out.name, "application/pdf")))
                }
            }
            is PdfOutcome.NeedsClarification -> { tmpOut.delete(); ToolResult.Ok(outcome.question) }
            is PdfOutcome.Failed -> { tmpOut.delete(); StyledPdfTools.failure(outcome) }
            PdfOutcome.Cancelled -> { tmpOut.delete(); ToolResult.Error("Stopped. No PDF was delivered" + if (out.exists()) "; the previous $rel is unchanged." else ".") }
        }
    }
}

class RestylePdf(private val app: Context) : Tool {
    override val spec = ToolSpec(
        "restyle_pdf",
        "Change the visual style of a PDF made by create_styled_pdf, reusing its content (no new writing, no new AI content call). 'style_id' is a style id from the Change Style list.",
        listOf(ToolParam("path", required = true), ToolParam("style_id", required = true)),
        Risk.WRITE, "documents",
    )
    override fun describe(args: JsonObject) = "Change the style of ${args.str("path")}"
    override fun isDestructive(args: JsonObject, ctx: ToolContext) = false

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val f: File = try { ctx.workspace.resolve(args.str("path") ?: return ToolResult.Error("path is required")) } catch (e: Exception) { return ToolResult.Error(e.message ?: "bad path") }
        if (!f.isFile) return ToolResult.Error("No such file: ${args.str("path")}")
        val styleId = args.str("style_id").orEmpty()
        if (PdfIntelRuntime.catalog(app).style(styleId) == null) return ToolResult.Error("Unknown style_id \"$styleId\".")
        val outcome = try { StyledPdfTools.cancellable(ctx) { PdfIntelRuntime.restyle(app, f, styleId) { ctx.progress("${it.stage.label}…") } } }
            catch (e: CancellationException) { return ToolResult.Error("Stopped. The original PDF is unchanged.") }
        return when (outcome) {
            is PdfOutcome.Done -> ToolResult.Ok(StyledPdfTools.summary(outcome, args.str("path").orEmpty()), listOf(ToolArtifact(f.path, f.name, "application/pdf")))
            is PdfOutcome.Failed -> StyledPdfTools.failure(outcome)
            else -> ToolResult.Error("The style was not changed.")
        }
    }
}
