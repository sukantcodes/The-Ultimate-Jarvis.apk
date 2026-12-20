package com.jarvis.assistant.tools.files

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.*
import com.jarvis.assistant.tools.builtin.int
import com.jarvis.assistant.tools.builtin.str
import com.jarvis.assistant.tools.builtin.bool
import java.io.File

/** Document tools shared by every provider (Custom API, Gemini). They only touch the workspace. */
object DocumentTools {
    /** Archives are assembled in memory; these caps keep a huge folder from exhausting it. */
    private const val MAX_ARCHIVE_BYTES = 128L * 1024 * 1024
    private const val MAX_ARCHIVE_FILES = 2_000
    private val extractor = DocumentExtractor()
    private val generator = DocumentGenerator(extractor)

    /** Supplies pictures named inside a document. Set by the app; without it documents are made without pictures. */
    @Volatile var imageSource: DocImageSource? = null

    fun all(): List<Tool> = listOf(ReadDocument, SearchDocument, CompareDocuments, InspectArchive, CreateDocument, EditDocument, ReviewDocument, CreateArchive, DeliverFile)

    object DeliverFile : Tool {
        override val spec = ToolSpec("deliver_file", "Show a file that already exists (in the workspace or on the phone, such as /sdcard/Download/x.pdf) in the chat as a download card. Instant; use it instead of recreating or hosting the file.",
            listOf(ToolParam("path", required = true)), Risk.READ, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val f = ctx.workspace.resolve(args.str("path") ?: throw IllegalArgumentException("path is required"))
            if (!f.isFile) return@guard ToolResult.Error("No such file: ${args.str("path")}")
            ToolResult.Ok("${f.name} is now shown in the chat.", listOf(ToolArtifact(f.path, f.name, Mimes.guess(f.name))))
        }
    }

    private fun load(args: JsonObject, ctx: ToolContext, key: String = "path"): Pair<File, ExtractedDocument> {
        val f = ctx.workspace.resolve(args.str(key) ?: throw IllegalArgumentException("$key is required"))
        return f to extractor.extract(f, ExtractOptions(extractArchiveText = true))
    }
    private fun header(d: ExtractedDocument) = buildString {
        append("${d.name} (${d.kind.name.lowercase()}, ${d.sizeBytes} bytes")
        if (d.pageCount > 0) append(", ${d.pageCount} pages/slides"); append(")\n")
        d.meta.forEach { (k, v) -> append("$k: $v\n") }
        d.warnings.forEach { append("Note: $it\n") }
        if (d.needsOcr) append("Note: some content needs OCR and is not included.\n")
    }
    private inline fun guardSuspend(block: () -> ToolResult): ToolResult = guard(block)
    private inline fun guard(block: () -> ToolResult): ToolResult = try { block() }
        catch (e: UnsupportedFileException) { ToolResult.Error(e.message ?: "Unsupported file") }
        catch (e: ExtractionFailedException) { ToolResult.Error(e.message ?: "Could not read the file") }
        catch (e: GenerationException) { ToolResult.Error(e.message ?: "Could not create the file") }
        catch (e: IllegalArgumentException) { ToolResult.Error(e.message ?: "Invalid arguments") }
        catch (e: java.io.IOException) { ToolResult.Error(e.message ?: "File error") }
        catch (e: SecurityException) { ToolResult.Error(e.message ?: "Not allowed") }

    object ReadDocument : Tool {
        override val spec = ToolSpec("read_document", "Read a document (PDF, DOCX, XLSX, PPTX, ODT, ODS, ODP, ODG, CSV, JSON, HTML, ZIP, code, text) as text. If it is too long, pass a query to get the most relevant parts; the result always says what was left out.",
            listOf(ToolParam("path", required = true), ToolParam("query", description = "Topic to focus on when the document is long."), ToolParam("max_chars", "integer", "Size budget (default 30000).")), Risk.READ, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val (file, d) = load(args, ctx)
            DocumentSource.load(file)?.let { source ->
                if (args.str("query").isNullOrBlank() && source.length <= 60_000)
                    return@guard ToolResult.Ok(header(d) + "This file was made by Jarvis from the source text below. To change anything, call edit_document with exact pieces of this text; never recreate the file.\n\n" + source)
            }
            val packed = ContextPacker.pack(d, args.str("query"), (args.int("max_chars") ?: 30_000).coerceIn(1_000, 400_000))
            ToolResult.Ok(header(d) + packed.note + "\n\n" + packed.text)
        }
    }

    object SearchDocument : Tool {
        override val spec = ToolSpec("search_document", "Find the passages of a document that best match a query (keyword ranking).",
            listOf(ToolParam("path", required = true), ToolParam("query", required = true), ToolParam("limit", "integer", "Number of passages (default 5).")), Risk.READ, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val (_, d) = load(args, ctx)
            val hits = ChunkIndex(Chunker.chunk(d)).search(args.str("query") ?: "", (args.int("limit") ?: 5).coerceIn(1, 20))
            if (hits.isEmpty()) ToolResult.Ok(header(d) + "No passage matches that query.")
            else ToolResult.Ok(header(d) + hits.joinToString("\n\n") { "— ${it.chunk.label.ifBlank { "part ${it.chunk.id + 1}" }} (score ${"%.2f".format(it.score)})\n${it.chunk.text}" })
        }
    }

    object CompareDocuments : Tool {
        override val spec = ToolSpec("compare_documents", "Compare the text of two files and list the differing lines.",
            listOf(ToolParam("path_a", required = true), ToolParam("path_b", required = true)), Risk.READ, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val (_, a) = load(args, ctx, "path_a"); val (_, b) = load(args, ctx, "path_b")
            ToolResult.Ok(FileComparer.compare(a, b))
        }
    }

    object InspectArchive : Tool {
        override val spec = ToolSpec("inspect_archive", "List what is inside a ZIP file without unpacking it, flagging unsafe entries.",
            listOf(ToolParam("path", required = true)), Risk.READ, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val f = ctx.workspace.resolve(args.str("path") ?: throw IllegalArgumentException("path is required"))
            if (!f.isFile) return@guard ToolResult.Error("No such file")
            if (f.length() > MAX_ARCHIVE_BYTES) return@guard ToolResult.Error("The archive is ${f.length() / (1024 * 1024)} MB, too large to inspect in memory (limit ${MAX_ARCHIVE_BYTES / (1024 * 1024)} MB).")
            val idx = SafeZip.index(f.readBytes(), ExtractionLimits())
            idx.refusal?.let { return@guard ToolResult.Error(it) }
            ToolResult.Ok(idx.warnings.joinToString("") { "Note: $it\n" } + idx.entries.joinToString("\n") { "${it.name} (${it.size} bytes)" + (it.problem?.let { p -> " [unsafe: $p]" } ?: "") })
        }
    }

    object CreateDocument : Tool {
        override val spec = ToolSpec("create_document", "Create a file in the workspace: txt, md, csv, json, xml, svg, html, css, js, code, odt, ods, odp, odg, docx, xlsx (content is CSV; a line '=== Name' starts another sheet; formulas like =B2*C2 work), pptx (optional first lines 'design: auto' or family/name, 'motion: calm|cinematic|dynamic|minimal|no animation', 'palette: blue and gold'; slides separated by a line '---', first line of each is its title, slide 1 is the cover, at most 6 short bullets; layouts follow content: 'value | label' = number cards, 'year | event' = timeline, '| table |' = table, '> text' = quote/takeaway, one picture = split, 2-4 pictures = gallery; tags on own line: [AGENDA] [SECTION] [TIMELINE] [COMPARE] with '## Side', [CHART name] with 'label: number', [STEPS] [QUOTE] [FULL] [3D globe|cubes|rings|spheres|ribbons|particles|podiums] [CLOSING]; 'Notes:' = speaker notes; never invent numbers), or pdf. For pdf and docx write structured markdown: '# Title', a '> subtitle' line, ## sections, bullets, '| tables |', '> callouts'. Optional first line 'theme: midnight|emerald|sunset|ocean|plum|graphite|crimson'. PDF only, all optional: first line 'design: heritage|academic|elegant|executive|vibrant|modern|corporate|royal|noir|magazine|minimal|aurora|blueprint|nature|voyage|coral' (pick the one that suits the topic, or the one the user asks for); before the first ## section 'badge: ...', one picture for the cover, 'strip: key • facts', 'motto: quote | meaning', '[DETAILS Heading]' followed by 'Label: value' lines (empty value = blank line to fill in); in the body '> **Box title** text', '[PHOTOS heading]' or '[CUTOUTS heading]' (print and paste) or '[FINALE heading]' followed by '![Title | one line](ai: description)' lines, '[PAGEBREAK]', '[text](url)' links. Contents page and page numbers are automatic. Pictures: ![caption](image: search words) or ![caption](ai: description) or ![caption](workspace/path.jpg) on its own line. The app applies design, animation and pictures. Always use this tool (never write_file or a script) for pdf, docx, xlsx and pptx. Websites use write_file instead.",
            listOf(ToolParam("path", required = true), ToolParam("content", required = true), ToolParam("overwrite", "boolean")), Risk.WRITE, "documents")
        override fun describe(args: JsonObject) = "Create ${args.str("path")}"
        override fun isDestructive(args: JsonObject, ctx: ToolContext) = runCatching { ctx.workspace.resolve(args.str("path") ?: "").exists() }.getOrDefault(false)
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult = guardSuspend {
            val rel = args.str("path") ?: throw IllegalArgumentException("path is required")
            if (rel.endsWith(".pdf", ignoreCase = true)) return@guardSuspend ToolResult.Error("PDFs are made with create_styled_pdf (designed, validated, varied styles). Call create_styled_pdf with request set to what the user asked for.")
            val f = ctx.workspace.resolve(rel)
            if (f.exists() && args.bool("overwrite") != true) return@guardSuspend ToolResult.Error("$rel already exists. Pass overwrite=true to replace it.")
            val content = args.str("content") ?: ""
            return@guardSuspend build(rel, f, content, ctx, "Created")
        }
    }

    internal suspend fun build(rel: String, f: File, content: String, ctx: ToolContext, verb: String): ToolResult {
            val source = imageSource
            val images = if (source != null && f.extension.lowercase() in setOf("pdf", "docx", "pptx") && DocImages.references(content).isNotEmpty()) {
                ctx.progress("Collecting pictures…")
                DocImages.collect(content, source, ctx.workspace)
            } else emptyMap()
            val missing = DocImages.references(content).size - images.size
            val g = generator.create(f.name, content, images)
            // Atomic: a crash/timeout mid-write keeps the previous document, never half a file.
            AtomicFiles.writeBytesAtomically(f, g.bytes)
            DocumentSource.save(f, content)
            val pictureNote = if (missing > 0 && f.extension.lowercase() in setOf("pdf", "docx", "pptx")) " $missing picture(s) could not be fetched and were left out; do not retry." else ""
            return ToolResult.Ok("$verb $rel (${g.bytes.size} bytes). " + g.notes.joinToString(" ") + pictureNote, listOf(ToolArtifact(f.path, f.name, g.mime)))
    }

    object EditDocument : Tool {
        override val spec = ToolSpec("edit_document", "Change a document Jarvis made (pdf, docx, xlsx, pptx) without recreating it: the file keeps its name and design and only the parts you name change. Use it for every change request (fix a number, reword a slide, add a row, rename a heading, add a section). 'edits' is a list of {find, replace} using exact text from read_document; 'append' adds text at the end (a new section, slide after '---', or CSV rows). Pictures that were already fetched are reused.",
            listOf(ToolParam("path", required = true), ToolParam("edits", "array", "List of objects {find, replace, all?}."), ToolParam("append", description = "Text to add at the end.")), Risk.WRITE, "documents")
        override fun describe(args: JsonObject) = "Edit ${args.str("path")}"
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult = guardSuspend {
            val rel = args.str("path") ?: throw IllegalArgumentException("path is required")
            val f = ctx.workspace.resolve(rel)
            if (!f.isFile) return@guardSuspend ToolResult.Error("No such file: $rel")
            val source = DocumentSource.load(f) ?: return@guardSuspend ToolResult.Error("$rel has no saved source (it was not made by Jarvis, or was changed since). Call read_document, then create_document with overwrite=true and the full corrected content.")
            val edits = args.getAsJsonArray("edits")?.mapNotNull { e ->
                val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                DocumentSource.Edit(o.str("find") ?: "", o.str("replace") ?: "", o.get("all")?.takeIf { it.isJsonPrimitive }?.asBoolean == true)
            }.orEmpty()
            if (edits.isEmpty() && args.str("append").isNullOrEmpty()) return@guardSuspend ToolResult.Error("Nothing to change: give edits or append.")
            val result = DocumentSource.apply(source, edits, args.str("append"))
            if (result.content == null) return@guardSuspend ToolResult.Error("No change was made.\n" + result.problems.joinToString("\n"))
            build(rel, f, result.content, ctx, "Updated")
        }
    }

    object ReviewDocument : Tool {
        override val spec = ToolSpec("review_document", "Check a document Jarvis made for every problem (placeholder text, empty sections, overlong slides and paragraphs, broken or inconsistent spreadsheet cells, wrong formulas, duplicates) and list each with where it is and how to fix it. Use it when the user asks to find or fix mistakes, and after creating an important document. Fix all listed problems with edit_document, then run it again until it reports 0.",
            listOf(ToolParam("path", required = true)), Risk.READ, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val f = ctx.workspace.resolve(args.str("path") ?: throw IllegalArgumentException("path is required"))
            if (!f.isFile) return@guard ToolResult.Error("No such file: ${args.str("path")}")
            val source = DocumentSource.load(f)
            val issues = ArrayList<DocumentReview.Issue>()
            // The file itself must open and hold what the source says.
            val opened = runCatching { extractor.extract(f, ExtractOptions(extractArchiveText = true)) }
            if (opened.isFailure) issues += DocumentReview.Issue("file", "The file does not open: ${opened.exceptionOrNull()?.message}.", "Rebuild it with create_document overwrite=true.")
            else if (opened.getOrNull()?.text.isNullOrBlank() && f.extension.lowercase() in DocumentSource.designed) issues += DocumentReview.Issue("file", "The file opens but holds no text.", "Rebuild it with create_document overwrite=true.")
            if (source != null) issues += DocumentReview.check(f.extension, source)
            else if (opened.isSuccess) issues += DocumentReview.check(f.extension, opened.getOrNull()?.text.orEmpty())
            ToolResult.Ok(DocumentReview.report(f.name, issues))
        }
    }

    object CreateArchive : Tool {
        override val spec = ToolSpec("create_archive", "Zip workspace files into a new .zip. Secret-looking files (.env, keys) are refused.",
            listOf(ToolParam("output", required = true), ToolParam("paths", "array", "Workspace files to include.", required = true)), Risk.WRITE, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val out = ctx.workspace.resolve(args.str("output") ?: throw IllegalArgumentException("output is required"))
            if (out.exists()) return@guard ToolResult.Error("${args.str("output")} already exists.")
            val paths = args.getAsJsonArray("paths")?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString }
                ?: throw IllegalArgumentException("paths is required")
            if (paths.isEmpty()) return@guard ToolResult.Error("paths is empty; nothing to archive.")
            // The archive is built in memory, so cap it before reading: total size and file
            // count are checked from file lengths first, never after loading everything.
            val sources = ArrayList<File>()
            for (p in paths) {
                val f = ctx.workspace.resolve(p)
                when {
                    f.isDirectory -> f.walkTopDown().onEnter { it.name !in setOf(".git", ".jarvis") }.filter { it.isFile }.forEach { sources += it }
                    f.isFile -> sources += f
                    else -> return@guard ToolResult.Error("No such file: $p")
                }
                if (sources.size > MAX_ARCHIVE_FILES) return@guard ToolResult.Error("Too many files to archive at once (limit $MAX_ARCHIVE_FILES). Archive a smaller set.")
            }
            val totalBytes = sources.sumOf { it.length() }
            if (totalBytes > MAX_ARCHIVE_BYTES) return@guard ToolResult.Error("Those files total ${totalBytes / (1024 * 1024)} MB, too large to archive in memory (limit ${MAX_ARCHIVE_BYTES / (1024 * 1024)} MB). Archive them in parts.")
            val files = LinkedHashMap<String, ByteArray>()
            for (f in sources) files[ctx.workspace.relative(f)] = f.readBytes()
            val g = generator.zip(out.name, files)
            AtomicFiles.writeBytesAtomically(out, g.bytes)
            ToolResult.Ok("Created ${args.str("output")} with ${files.size} files.", listOf(ToolArtifact(out.path, out.name, g.mime)))
        }
    }
}
