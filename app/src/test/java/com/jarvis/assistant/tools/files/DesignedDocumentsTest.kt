package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DesignedDocumentsTest {
    private val ex = DocumentExtractor()
    private val gen = DocumentGenerator(ex)

    private val report = buildString {
        append("# Solar Rooftop Plan\n> A practical guide for a family home\n\n## Overview\n")
        append("Rooftop solar lowers the monthly bill and keeps working for many years. ".repeat(6))
        append("\n\n- Check the roof for shade\n- Compare three installers\n1. Survey\n2. Install\n\n> Keep every invoice for the warranty.\n\n")
        append("## Costs\n\n| Item | Size | Note |\n|---|---|---|\n")
        repeat(45) { append("| Panel $it | 540 W | Tier one module with a long warranty |\n") }
        append("\n```\nunits = size * 4\n```\n")
    }

    private fun make(name: String, content: String): ByteArray {
        val bytes = gen.create(name, content).bytes
        // Samples are kept as a build output so the design can be looked at.
        File("build/samples").apply { mkdirs() }.resolve(name).writeBytes(bytes)
        return bytes
    }

    @Test fun pdfIsDesignedPaginatedAndReadable() {
        val d = ex.extract(FileSource("plan.pdf", null, make("plan.pdf", report)))
        assertTrue(d.text.contains("Solar Rooftop Plan"))
        assertTrue(d.text.contains("Panel 44"))
        assertTrue(d.pageCount >= 2)
    }

    @Test fun officeFilesKeepTheirContent() {
        assertTrue(ex.extract(FileSource("plan.docx", null, make("plan.docx", report))).text.contains("Compare three installers"))
        val deck = ex.extract(FileSource("deck.pptx", null, make("deck.pptx", "# Solar Plan\nFor a family home\n---\n## Why\n- Lower bills\n- Clean power\n---\n## Next\n- Survey the roof")))
        assertEquals(3, deck.pageCount)
        assertTrue(deck.text.contains("Clean power"))
        assertTrue(ex.extract(FileSource("cost.xlsx", null, make("cost.xlsx", "Item,Qty\nPanel,8\nInverter,1"))).text.contains("Inverter"))
    }

    @Test fun picturesThemesSheetsAndAnimationsAreWritten() {
        val jpg = File("src/test/resources/sample.jpg").readBytes()
        val size = DocImages.jpegSize(jpg)!!
        val images = mapOf("image: roof" to DocImage(jpg, size.first, size.second))
        fun save(name: String, content: String) = gen.create(name, content, images).bytes.also { File("build/samples").apply { mkdirs() }.resolve(name).writeBytes(it) }
        for (theme in listOf("emerald", "sunset", "graphite")) {
            assertTrue(ex.extract(FileSource("a.pdf", null, save("$theme.pdf", "theme: $theme\n" + report + "\n![A roof](image: roof)"))).text.contains("Overview"))
        }
        save("rich.docx", "theme: ocean\n# Roof\n![A roof](image: roof)\nText")
        val deck = save("rich.pptx", "theme: plum\nSolar Plan\nFor a family home\n---\nNumbers\n- 40% | lower bills\n- 25 yrs | panel life\n- 6 kW | system\n---\nThe roof\n![r](image: roof)\n- South facing\n- No shade\n---\nSteps\n- Survey\n- Quote\n- Install\n---\nThank you\nQuestions welcome")
        assertEquals(5, ex.extract(FileSource("d.pptx", null, deck)).pageCount)
        val book = save("rich.xlsx", "theme: emerald\n=== Costs\nItem,Qty,Cost,Status\nPanel,8,96000,Done\nInverter,1,45000,Pending\nWiring,2,8000,Overdue\n=== Plan\nStep,Year\nSurvey,2026\nInstall,2027")
        assertTrue(ex.extract(FileSource("b.xlsx", null, book)).text.contains("Inverter"))
    }
}
