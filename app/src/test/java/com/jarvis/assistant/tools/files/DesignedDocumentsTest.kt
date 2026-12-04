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
}
