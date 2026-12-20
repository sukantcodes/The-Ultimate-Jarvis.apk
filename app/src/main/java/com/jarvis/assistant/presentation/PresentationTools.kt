package com.jarvis.assistant.presentation

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.files.AtomicFiles
import com.jarvis.assistant.tools.files.DocumentTools
import com.jarvis.assistant.ui.presentation.PresentationStudioActivity
import java.io.File
import java.util.Locale

private fun JsonObject.str(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

/**
 * JARVIS AI Presentation Studio tools (`presentation` tool group).
 */
class PresentationTools(private val appContext: Context) {

    fun all(): List<Tool> = listOf(
        CreatePresentationTool(),
        OpenPresentationStudioTool(),
        ExportPresentationTool()
    )

    private fun aiEngine(ctx: ToolContext? = null): PresentationAiEngine {
        val dir = if (ctx != null) File(ctx.workspace.root, ".jarvis_presentations")
        else File(appContext.filesDir, "workspace/.jarvis_presentations")
        return PresentationAiEngine(dir)
    }

    inner class CreatePresentationTool : Tool {
        override val spec = ToolSpec(
            name = "create_presentation",
            description = "Make a designed, editable .pptx slide deck across 140+ structures/palettes with 3D transitions, staggered animations, 3D visuals and speaker notes. YOU write only real slide text in 'content' (never invent figures or filler); the app handles design, colour, 3D and motion. Optional top lines: 'design: auto' (or family/style name, unknown falls back cleanly), 'motion: calm|cinematic|dynamic|minimal|no animation', 'palette: blue and gold'. Separate slides with '---'; first line of each slide is its title; slide 1 is the cover; at most 6 short bullets per slide; end with 'Thank You' or 'Next Steps'. Content layouts: 'value | label' = number cards, 'year | event' = timeline, '| table |' = table, '> text' = quote/takeaway, one picture = split, 2-4 pictures = gallery; tags on own line: [AGENDA] [SECTION] [TIMELINE] [COMPARE] with '## Side', [CHART name] with 'label: number', [STEPS] [QUOTE] [FULL] [3D globe|cubes|rings|spheres|ribbons|particles|podiums] [CLOSING]. 'Notes: ...' = speaker notes. Pictures: ![caption](image: words) or ![caption](ai: description).",
            params = listOf(
                ToolParam("topic", required = true, description = "Short topic; used as the file name."),
                ToolParam("content", required = true, description = "All slides, written out in full in the format above."),
                ToolParam("design", description = "'auto' (recommended — varies designs by topic and avoids repeating recent decks), a family/style (luxury, glass, neon, editorial, isometric, aurora, swiss, retro, nature, tech, academic, heritage), or any preset name."),
                ToolParam("motion", description = "Optional motion mood: calm, cinematic, dynamic, minimal, or no animation."),
                ToolParam("palette", description = "Optional colour harmony such as 'blue and gold' or 'teal and obsidian'."),
                ToolParam("open_studio", type = "boolean", description = "Also open the Presentation Studio screen (default false; the studio uses your topic rather than editing this file).")
            ),
            risk = Risk.WRITE,
            group = "presentation"
        )

        override fun describe(args: JsonObject) = "Create presentation: ${args.str("topic") ?: "Deck"}"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val topic = args.str("topic").orEmpty()
            if (topic.isBlank()) return ToolResult.Error("topic is required (it names the presentation file).")
            var content = args.str("content").orEmpty()
            if (content.split(Regex("(?m)^\\s*---+\\s*$")).count { it.isNotBlank() } < 2) {
                return ToolResult.Error("Write the slides yourself in 'content': real text about the topic, slides separated by a line '---', the first line of each slide as its title. Then call create_presentation again.")
            }
            val topHeaders = content.lineSequence().take(5).toList()
            val palette = args.str("palette")
            if (palette != null && topHeaders.none { it.trim().startsWith("palette:", ignoreCase = true) || it.trim().startsWith("colors:", ignoreCase = true) }) {
                content = "palette: $palette\n$content"
            }
            val motion = args.str("motion")?.lowercase(Locale.ROOT)
            if (motion != null && topHeaders.none { it.trim().startsWith("motion:", ignoreCase = true) || it.trim().startsWith("mood:", ignoreCase = true) }) {
                content = "motion: $motion\n$content"
            }
            val design = args.str("design")?.lowercase(Locale.ROOT)
            if (design != null && topHeaders.none { it.trim().startsWith("design:", ignoreCase = true) }) {
                content = "design: $design\n$content"
            }

            val slug = topic.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), "_").trim('_').take(36).ifBlank { "jarvis_deck" }
            var name = "presentations/$slug.pptx"
            var n = 2
            while (ctx.workspace.resolve(name).exists()) name = "presentations/${slug}_${n++}.pptx"
            ctx.progress("Designing the slides…")
            val result = runCatching { DocumentTools.build(name, ctx.workspace.resolve(name), content, ctx, "Created") }
                .getOrElse { ToolResult.Error("Could not make the presentation: ${it.message}") }
            if (result is ToolResult.Ok && args.get("open_studio")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) {
                runCatching { PresentationStudioActivity.launch(appContext, null, topic) }
            }
            return result
        }
    }

    inner class OpenPresentationStudioTool : Tool {
        override val spec = ToolSpec(
            name = "open_presentation_studio",
            description = "Open JARVIS Premium AI Presentation Studio to edit slides, 3D Three.js models, animation timelines, and exports interactively.",
            params = listOf(
                ToolParam("deck_id", description = "Optional saved deck ID to resume."),
                ToolParam("topic", description = "Optional topic to auto-create if no deck_id specified.")
            ),
            risk = Risk.READ,
            group = "presentation"
        )

        override fun describe(args: JsonObject) = "Open JARVIS Presentation Studio"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val deckId = args.str("deck_id")?.trim()
            val topic = args.str("topic")?.trim()
            val engine = aiEngine(ctx)
            val resolvedId = when {
                !deckId.isNullOrBlank() -> deckId
                !topic.isNullOrBlank() -> engine.generateDeck(topic) { sys, usr ->
                    PresentationAiEngine.defaultAiComplete(appContext, sys, usr)
                }.id
                else -> engine.listDrafts().firstOrNull()?.id
            }
            PresentationStudioActivity.launch(appContext, resolvedId, topic)
            return ToolResult.Ok("Opened JARVIS Premium AI Presentation Studio${resolvedId?.let { " (deck=$it)" } ?: ""}.")
        }
    }

    inner class ExportPresentationTool : Tool {
        override val spec = ToolSpec(
            name = "export_presentation",
            description = "Export a saved Presentation Studio deck to editable .pptx or multi-page .pdf.",
            params = listOf(
                ToolParam("deck_id", required = true, description = "Deck ID to export."),
                ToolParam("format", description = "pptx (default), pdf, or both.")
            ),
            risk = Risk.WRITE,
            group = "presentation"
        )

        override fun describe(args: JsonObject) = "Export presentation (${args.str("format") ?: "pptx"})"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val id = args.str("deck_id")?.trim().orEmpty()
            val deck = aiEngine(ctx).loadDraft(id) ?: return ToolResult.Error("Presentation draft '$id' not found.")
            val fmt = args.str("format")?.lowercase(Locale.ROOT) ?: "pptx"
            // An unknown format must fail loudly, not "export" nothing and report success.
            if (fmt !in setOf("pptx", "pdf", "both"))
                return ToolResult.Error("Unknown format \"$fmt\". Use pptx, pdf, or both.")
            val outDir = File(ctx.workspace.root, "presentations").apply { mkdirs() }
            val artifacts = mutableListOf<ToolArtifact>()
            val notes = mutableListOf<String>()

            // Each export is written to a unique temp file and renamed into place only when
            // complete and non-empty, so a failed export keeps the previous file intact.
            fun exportAtomically(target: File, write: (File) -> Unit): String? {
                val tmp = AtomicFiles.uniqueTempSibling(target, "." + target.extension + ".tmp")
                return try {
                    write(tmp)
                    if (!tmp.isFile || tmp.length() == 0L) { tmp.delete(); "the exporter produced no file" }
                    else { AtomicFiles.moveReplace(tmp, target); null }
                } catch (e: Exception) {
                    tmp.delete()
                    e.message ?: e.javaClass.simpleName
                }
            }

            if (fmt == "pptx" || fmt == "both") {
                val f = File(outDir, "${deck.id}.pptx")
                var report: PptxExportReport? = null
                val error = exportAtomically(f) { tmp -> report = PresentationPptxExporter.exportToFile(deck, tmp) }
                if (error != null) return ToolResult.Error("PPTX export failed: $error. Any previous ${f.name} is unchanged.")
                artifacts += ToolArtifact(ctx.workspace.relative(f), f.name, MIME_PPTX)
                notes += report?.compatibilityNotes.orEmpty()
            }
            if (fmt == "pdf" || fmt == "both") {
                val f = File(outDir, "${deck.id}.pdf")
                val error = exportAtomically(f) { tmp -> PresentationPdfExporter.exportToFile(deck, tmp) }
                if (error != null) return ToolResult.Error(
                    "PDF export failed: $error. Any previous ${f.name} is unchanged." +
                        if (artifacts.isNotEmpty()) " The PPTX was exported." else ""
                )
                artifacts += ToolArtifact(ctx.workspace.relative(f), f.name, MIME_PDF)
            }
            if (artifacts.isEmpty()) return ToolResult.Error("Nothing was exported.")
            return ToolResult.Ok(
                "Exported '${deck.title}' (${artifacts.joinToString { it.name }}).\n" + notes.joinToString("\n"),
                artifacts
            )
        }
    }

    companion object {
        private const val MIME_PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        private const val MIME_PDF = "application/pdf"
    }
}
