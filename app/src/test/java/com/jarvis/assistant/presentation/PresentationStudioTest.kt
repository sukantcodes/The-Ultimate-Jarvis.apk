package com.jarvis.assistant.presentation

import com.jarvis.assistant.ui.chat.pptx.PptxHtmlRenderer
import com.jarvis.assistant.ui.chat.pptx.PptxViewerColors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class PresentationStudioTest {

    @Test
    fun buildsAllFiveArchetypesAndExportsValidEditablePptxWithChartsTablesNotesAndTransitions() {
        val dir = Files.createTempDirectory("pres-studio-test").toFile()
        try {
            val engine = PresentationAiEngine(File(dir, "drafts"))
            val prompts = listOf(
                "Create a Series A startup pitch deck for AI robotics",
                "Quantum computing college seminar presentation",
                "Q4 financial revenue & margin executive review",
                "Flagship hardware keynote product launch",
                "Educational infographic timeline on photosynthesis"
            )
            prompts.forEach { p ->
                val deck = runBlocking { engine.generateDeck(p, slideCount = 6) }
                assertEquals(6, deck.slides.size)
                assertTrue(deck.slides.all { it.speakerNotes.isNotBlank() })
            }

            // Generate flagship deck with 3D scenes, chart, table, and export to OOXML .pptx
            val deck = runBlocking { engine.generateDeck("Series A Pitch Deck for Autonomous Edge AI", slideCount = 7) }
            val pptxFile = File(dir, "pitch_deck.pptx")
            val report = PresentationPptxExporter.exportToFile(deck, pptxFile)

            assertTrue(pptxFile.isFile && pptxFile.length() > 2_000L)
            assertEquals(7, report.slideCount)
            assertTrue(report.nativeChartCount >= 1)
            assertTrue(report.nativeTableCount >= 1)
            assertEquals(7, report.speakerNotesCount)

            // Verify ZIP archive structure directly
            ZipFile(pptxFile).use { zip ->
                assertNotNull(zip.getEntry("[Content_Types].xml"))
                assertNotNull(zip.getEntry("ppt/presentation.xml"))
                assertNotNull(zip.getEntry("ppt/charts/chart1.xml"))
                assertNotNull(zip.getEntry("ppt/notesSlides/notesSlide1.xml"))

                val slide1Xml = zip.getInputStream(zip.getEntry("ppt/slides/slide1.xml")).bufferedReader().readText()
                assertTrue(slide1Xml.contains("<p:transition"))
                assertTrue(slide1Xml.contains("<p:timing>"))

                // Also verify table slide contains genuine OOXML table <a:tbl>
                val hasTbl = (1..7).any { idx ->
                    val sXml = zip.getInputStream(zip.getEntry("ppt/slides/slide$idx.xml")).bufferedReader().readText()
                    sXml.contains("<a:tbl>")
                }
                assertTrue("Expected at least one native OOXML <a:tbl> table", hasTbl)
            }

            // Verify JARVIS's own PPTX reader parses our exported file cleanly
            val rendered = PptxHtmlRenderer.render(
                pptxFile,
                PptxViewerColors("#090B12", "#F5F7FF", "#00E5FF", "#090B12"),
                script = "",
                style = ""
            ) { it }
            assertEquals(7, rendered.slideCount)
            assertTrue(rendered.html.isNotBlank())

            // Verify WebGL stage HTML contains bundled offline three.min.js + all slide titles
            val html = PresentationWebRenderer.buildStageHtml(deck)
            assertTrue(html.contains("three.min.js"))
            assertTrue(html.contains(deck.slides.first().title))

            // Verify Undo/Redo stack
            val stack = DeckUndoStack(deck)
            val edited = deck.copy(title = "Edited Title", preset = DeckPreset.QUANTUM_NEON)
            stack.push(edited)
            assertEquals("Edited Title", stack.current.title)
            assertTrue(stack.canUndo)
            assertEquals(deck.title, stack.undo().title)
            assertTrue(stack.canRedo)
            assertEquals("Edited Title", stack.redo().title)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun offlineDeckNeverInventsMetricsAndUsesSuppliedNotes() {
        val dir = Files.createTempDirectory("pres-studio-truth-test").toFile()
        try {
            val engine = PresentationAiEngine(File(dir, "drafts"))
            val deck = runBlocking { engine.generateDeck("Series A Pitch Deck for Autonomous Edge AI", slideCount = 7) }
            val dump = buildString {
                deck.slides.forEach { s ->
                    appendLine(s.title)
                    appendLine(s.subtitle)
                    appendLine(s.speakerNotes)
                    s.elements.forEach { el ->
                        appendLine(el.text)
                        appendLine(el.metricValue)
                        appendLine(el.metricDelta)
                        el.bullets.forEach { appendLine(it) }
                        el.table?.rows?.flatten()?.forEach { appendLine(it) }
                    }
                }
            }
            val forbidden = listOf("$42.8M", "99.4%", "42%", "540 ops/s", "120 Hz", "+Verified", "48ms", "3.9x", "100k Active")
            forbidden.forEach { fake ->
                assertFalse("Deterministic offline deck must not invent '$fake'", dump.contains(fake))
            }

            val withNotes = runBlocking {
                engine.generateDeck("Solar Survey\n- South-facing roof confirmed\nPanels: 12\nInverters: 2", slideCount = 5)
            }
            val bullets = withNotes.slides.flatMap { it.elements }.flatMap { it.bullets }
            assertTrue("Expected user bullet in deck", bullets.any { it.contains("South-facing roof confirmed") })
            val chartEl = withNotes.slides.flatMap { it.elements }.firstOrNull { it.chart != null }
            assertNotNull("Expected user chart from supplied numeric pairs", chartEl)
            val vals = chartEl!!.chart!!.series.first().values
            assertEquals(listOf(12.0, 2.0), vals)
        } finally {
            dir.deleteRecursively()
        }
    }
}
