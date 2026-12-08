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
            description = "Make a designed, editable .pptx slide deck in one of 16 premium designs, with transitions, animations and speaker notes. YOU write every slide in 'content'; the app does the layout and never invents text or figures. Format: slides separated by a line '---'; the first line of each slide is its title; slide 1 is the cover (title, subtitle, presenter); at most 6 short bullets per slide; end with a 'Thank You' or 'Next Steps' slide. Layouts follow the content: 'value | label' lines = number cards, 'year | event' = timeline, '| table |' rows = table, '> text' = takeaway or quote, one picture = split, 2-4 pictures = gallery; tags on their own line: [AGENDA] (filled from the titles) [SECTION] [TIMELINE] [COMPARE] with two '## Side' headings, [CHART name] with 'label: number', [STEPS] [QUOTE] [FULL] (full-screen picture) [CLOSING]. 'Notes: ...' = speaker notes. Pictures: ![caption](image: search words) or ![caption](ai: description) on its own line.",
            params = listOf(
                ToolParam("topic", required = true, description = "Short topic; used as the file name."),
                ToolParam("content", required = true, description = "All slides, written out in full in the format above."),
                ToolParam("design", description = "heritage, academic, elegant, executive, vibrant, modern, corporate, royal, noir, magazine, minimal, aurora, blueprint, nature, voyage or coral. Pick one that suits the topic."),
                ToolParam("open_studio", type = "boolean", description = "Also open the Presentation Studio screen (default false; the studio starts its own template draft and does not edit this file).")
            ),
            risk = Risk.WRITE,
            group = "presentation"
        )

        override fun describe(args: JsonObject) = "Create presentation: ${args.str("topic") ?: "Deck"}"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val topic = args.str("topic").orEmpty()
            var content = args.str("content").orEmpty()
            if (content.split(Regex("(?m)^\\s*---+\\s*$")).count { it.isNotBlank() } < 2) {
                return ToolResult.Error("Write the slides yourself in 'content': real text about the topic, slides separated by a line '---', the first line of each slide as its title. Then call create_presentation again.")
            }
            val design = args.str("design")?.lowercase(Locale.ROOT)
            if (design != null && !content.lineSequence().take(3).any { it.trim().startsWith("design:", ignoreCase = true) }) content = "design: $design\n$content"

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
                !topic.isNullOrBlank() -> engine.generateDeck(topic).id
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
            val outDir = File(ctx.workspace.root, "presentations").apply { mkdirs() }
            val artifacts = mutableListOf<ToolArtifact>()
            val notes = mutableListOf<String>()

            if (fmt == "pptx" || fmt == "both") {
                val f = File(outDir, "${deck.id}.pptx")
                val rpt = PresentationPptxExporter.exportToFile(deck, f)
                artifacts += ToolArtifact(ctx.workspace.relative(f), f.name, MIME_PPTX)
                notes += rpt.compatibilityNotes
            }
            if (fmt == "pdf" || fmt == "both") {
                val f = File(outDir, "${deck.id}.pdf")
                PresentationPdfExporter.exportToFile(deck, f)
                artifacts += ToolArtifact(ctx.workspace.relative(f), f.name, MIME_PDF)
            }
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
