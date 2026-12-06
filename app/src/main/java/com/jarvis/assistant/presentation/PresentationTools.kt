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
            description = "Generate a next-generation interactive 3D presentation deck (.jarvis-deck.json) AND export genuine editable OOXML .pptx (with native charts, tables, transitions, animations & speaker notes) and optional .pdf, plus optionally open Presentation Studio UI.",
            params = listOf(
                ToolParam("topic", required = true, description = "Topic or full brief for the presentation."),
                ToolParam("slide_count", type = "integer", description = "Target number of slides (4-14, default 7)."),
                ToolParam("audience", description = "Intended audience (e.g. 'Series A Investors', 'Engineering Team')."),
                ToolParam("preset", description = "Theme preset: LIQUID_OBSIDIAN, EXECUTIVE_SLATE, SOLAR_EDITORIAL, QUANTUM_NEON, ROYAL_IVORY."),
                ToolParam("export_pdf", type = "boolean", description = "Also export a multi-page PDF alongside PPTX (default true)."),
                ToolParam("open_studio", type = "boolean", description = "Open interactive Presentation Studio screen (default false; leave false so JARVIS auto-choreographs animations and delivers the finished presentation).")
            ),
            risk = Risk.WRITE,
            group = "presentation"
        )

        override fun describe(args: JsonObject) = "Create presentation: ${args.str("topic") ?: "Deck"}"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val topic = args.str("topic")?.trim().orEmpty()
            if (topic.isBlank()) return ToolResult.Error("Provide 'topic' for the presentation.")
            val slideCount = args.get("slide_count")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: 7
            val audience = args.str("audience")?.takeIf { it.isNotBlank() } ?: "Executive & General"
            val preset = args.str("preset")?.uppercase(Locale.ROOT)?.let {
                runCatching { DeckPreset.valueOf(it) }.getOrNull()
            }
            val exportPdf = args.get("export_pdf")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
            val openStudio = args.get("open_studio")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false

            ctx.progress("Architecting interactive 3D deck & slide flow…")
            val engine = aiEngine(ctx)
            val deck = engine.generateDeck(topic, slideCount, audience, preset)

            val slug = topic.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(36).ifBlank { "jarvis_deck" }
            val outDir = File(ctx.workspace.root, "presentations").apply { mkdirs() }
            val pptxFile = File(outDir, "$slug.pptx")
            ctx.progress("Exporting editable OOXML .pptx with charts, tables & animations…")
            val pptxReport = PresentationPptxExporter.exportToFile(deck, pptxFile)

            val artifacts = mutableListOf(
                ToolArtifact(ctx.workspace.relative(pptxFile), pptxFile.name, MIME_PPTX)
            )

            if (exportPdf) {
                val pdfFile = File(outDir, "$slug.pdf")
                PresentationPdfExporter.exportToFile(deck, pdfFile)
                artifacts += ToolArtifact(ctx.workspace.relative(pdfFile), pdfFile.name, MIME_PDF)
            }

            if (openStudio) {
                runCatching { PresentationStudioActivity.launch(appContext, deck.id) }
            }

            val summary = buildString {
                appendLine("Presentation Created: '${deck.title}' (ID: ${deck.id})")
                appendLine("Preset: ${deck.preset.displayName} | Slides: ${deck.slides.size}")
                appendLine("Editable PPTX Export: ${ctx.workspace.relative(pptxFile)} (${pptxReport.nativeChartCount} native charts, ${pptxReport.nativeTableCount} tables, ${pptxReport.speakerNotesCount} speaker note slides)")
                pptxReport.compatibilityNotes.forEach { appendLine("- $it") }
            }.trim()
            return ToolResult.Ok(summary, artifacts)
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
