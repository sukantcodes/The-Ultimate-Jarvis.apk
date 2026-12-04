package com.jarvis.assistant.tools.files

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.*
import com.jarvis.assistant.tools.builtin.int
import com.jarvis.assistant.tools.builtin.str
import com.jarvis.assistant.tools.builtin.bool
import java.io.File

/** Document tools shared by every provider (Custom API, Gemini). They only touch the workspace. */
object DocumentTools {
    private val extractor = DocumentExtractor()
    private val generator = DocumentGenerator(extractor)

    /** Supplies pictures named inside a document. Set by the app; without it documents are made without pictures. */
    @Volatile var imageSource: DocImageSource? = null

    fun all(): List<Tool> = listOf(ReadDocument, SearchDocument, CompareDocuments, InspectArchive, CreateDocument, CreateArchive, DeliverFile)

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

    object ReadDocument : Tool {
        override val spec = ToolSpec("read_document", "Read a document (PDF, DOCX, XLSX, PPTX, ODT, ODS, ODP, ODG, CSV, JSON, HTML, ZIP, code, text) as text. If it is too long, pass a query to get the most relevant parts; the result always says what was left out.",
            listOf(ToolParam("path", required = true), ToolParam("query", description = "Topic to focus on when the document is long."), ToolParam("max_chars", "integer", "Size budget (default 30000).")), Risk.READ, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val (_, d) = load(args, ctx)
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
            val idx = SafeZip.index(f.readBytes(), ExtractionLimits())
            idx.refusal?.let { return@guard ToolResult.Error(it) }
            ToolResult.Ok(idx.warnings.joinToString("") { "Note: $it\n" } + idx.entries.joinToString("\n") { "${it.name} (${it.size} bytes)" + (it.problem?.let { p -> " [unsafe: $p]" } ?: "") })
        }
    }

    object CreateDocument : Tool {
        override val spec = ToolSpec("create_document", "Create a file in the workspace: txt, md, csv, json, xml, svg, html, css, js, code, odt, ods, odp, odg, docx, xlsx (content is CSV; a line '=== Name' starts another sheet; formulas like =B2*C2 work), pptx (slides separated by a line '---', first line of each is its title, the first slide is the cover, at most 6 short bullets; 'value | label' bullets become number cards), or pdf. For pdf and docx write structured markdown: '# Title', a '> subtitle' line, ## sections, bullets, '| tables |', '> callouts'. Optional first line 'theme: midnight|emerald|sunset|ocean|plum|graphite|crimson'. Pictures: ![caption](image: search words) or ![caption](ai: description) or ![caption](workspace/path.jpg) on its own line. The app applies design, animation and pictures. Always use this tool (never write_file or a script) for pdf, docx, xlsx and pptx. Websites use write_file instead.",
            listOf(ToolParam("path", required = true), ToolParam("content", required = true), ToolParam("overwrite", "boolean")), Risk.WRITE, "documents")
        override fun describe(args: JsonObject) = "Create ${args.str("path")}"
        override fun isDestructive(args: JsonObject, ctx: ToolContext) = runCatching { ctx.workspace.resolve(args.str("path") ?: "").exists() }.getOrDefault(false)
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult = guardSuspend {
            val rel = args.str("path") ?: throw IllegalArgumentException("path is required")
            val f = ctx.workspace.resolve(rel)
            if (f.exists() && args.bool("overwrite") != true) return@guardSuspend ToolResult.Error("$rel already exists. Pass overwrite=true to replace it.")
            val content = args.str("content") ?: ""
            val source = imageSource
            val images = if (source != null && f.extension.lowercase() in setOf("pdf", "docx", "pptx") && DocImages.references(content).isNotEmpty()) {
                ctx.progress("Collecting pictures…")
                DocImages.collect(content, source, ctx.workspace)
            } else emptyMap()
            val missing = DocImages.references(content).size - images.size
            val g = generator.create(f.name, content, images)
            f.parentFile?.mkdirs(); f.writeBytes(g.bytes)
            val pictureNote = if (missing > 0 && f.extension.lowercase() in setOf("pdf", "docx", "pptx")) " $missing picture(s) could not be fetched and were left out; do not retry." else ""
            ToolResult.Ok("Created $rel (${g.bytes.size} bytes). " + g.notes.joinToString(" ") + pictureNote, listOf(ToolArtifact(f.path, f.name, g.mime)))
        }
    }

    object CreateArchive : Tool {
        override val spec = ToolSpec("create_archive", "Zip workspace files into a new .zip. Secret-looking files (.env, keys) are refused.",
            listOf(ToolParam("output", required = true), ToolParam("paths", "array", "Workspace files to include.", required = true)), Risk.WRITE, "documents")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val out = ctx.workspace.resolve(args.str("output") ?: throw IllegalArgumentException("output is required"))
            if (out.exists()) return@guard ToolResult.Error("${args.str("output")} already exists.")
            val paths = args.getAsJsonArray("paths")?.map { it.asString } ?: throw IllegalArgumentException("paths is required")
            val files = LinkedHashMap<String, ByteArray>()
            for (p in paths) { val f = ctx.workspace.resolve(p); if (f.isDirectory) f.walkTopDown().filter { it.isFile }.forEach { files[ctx.workspace.relative(it)] = it.readBytes() } else if (f.isFile) files[ctx.workspace.relative(f)] = f.readBytes() else return@guard ToolResult.Error("No such file: $p") }
            val g = generator.zip(out.name, files)
            out.writeBytes(g.bytes)
            ToolResult.Ok("Created ${args.str("output")} with ${files.size} files.", listOf(ToolArtifact(out.path, out.name, g.mime)))
        }
    }
}
