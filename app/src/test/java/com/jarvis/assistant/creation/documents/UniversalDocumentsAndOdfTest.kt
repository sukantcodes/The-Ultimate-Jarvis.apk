package com.jarvis.assistant.creation.documents

import com.jarvis.assistant.tools.files.DocumentExtractor
import com.jarvis.assistant.tools.files.DocumentGenerator
import com.jarvis.assistant.tools.files.FileSource
import com.jarvis.assistant.tools.files.OpenDocumentCodec
import com.jarvis.assistant.tools.files.SafeZip
import com.jarvis.assistant.tools.files.ExtractionLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

class UniversalDocumentsAndOdfTest {

    private val extractor = DocumentExtractor()
    private val generator = DocumentGenerator(extractor)

    @Test
    fun opendocument_odt_ods_odp_odg_generate_compliant_zips_and_roundtrip() {
        // 1. ODT with heading, bullet list, and pipe table
        val odt = generator.create(
            "brief.odt",
            "# Executive Brief\n\n- Verified architecture\n- Mobile performance budget\n\n| Component | Status |\n|---|---|\n| 3D Engine | Ready |\n| Skills | Active |"
        )
        assertTrue(odt.validated)
        // Verify OASIS rule: 'mimetype' must be entry #1 and uncompressed STORED
        ZipInputStream(odt.bytes.inputStream()).use { zis ->
            val first = zis.nextEntry!!
            assertEquals("mimetype", first.name)
            assertEquals(ZipEntry.STORED, first.method)
            assertEquals(OpenDocumentCodec.MIME_ODT, zis.readBytes().toString(Charsets.US_ASCII))
        }
        val odtDoc = extractor.extract(FileSource("brief.odt", null, odt.bytes))
        assertTrue(odtDoc.text.contains("Executive Brief"))
        assertTrue(odtDoc.text.contains("3D Engine"))

        // 2. ODS with live OpenFormula =SUM and =AVERAGE
        val ods = generator.create(
            "budget.ods",
            "Item,Cost\nCloud,120\nDomain,30\nCDN,50\nTotal,=SUM(B2:B4)\nAvg,=AVERAGE(B2:B4)\n"
        )
        assertTrue(ods.validated)
        val odsParts = SafeZip.read(ods.bytes, ExtractionLimits()) { it == "content.xml" }
        val odsXml = odsParts.getValue("content.xml").toString(Charsets.UTF_8)
        assertTrue("Expected OpenFormula expression in ODS XML", odsXml.contains("of:=SUM([.B2:.B4])"))
        val odsDoc = extractor.extract(FileSource("budget.ods", null, ods.bytes))
        assertEquals("200", odsDoc.tables[0].rows[4][1])

        // 3. ODP multi-slide deck
        val odp = generator.create("deck.odp", "Launch Vision\n- 60 FPS WebGL2\n---\nArchitecture\n- Native Skills Engine")
        val odpDoc = extractor.extract(FileSource("deck.odp", null, odp.bytes))
        assertEquals(2, odpDoc.pageCount)
        assertTrue(odpDoc.text.contains("Launch Vision"))
        assertTrue(odpDoc.text.contains("Native Skills Engine"))

        // 4. ODG vector drawing
        val odg = generator.create("diagram.odg", "rect Model Input\nellipse Skills Engine\nline Connector\nrect Verified Output")
        val odgDoc = extractor.extract(FileSource("diagram.odg", null, odg.bytes))
        assertEquals("4", odgDoc.meta["shapes"])
        assertTrue(odgDoc.text.contains("Skills Engine"))
    }

    @Test
    fun xlsx_evaluates_formulas_writes_styles_and_extracts_cached_totals() {
        val csv = """
            Metric,Q1,Q2,Growth,Flag
            Revenue,100,150,=C2-B2,=IF(C2>B2,1,0)
            Costs,40,45,=C3-B3,=IF(C3>50,1,0)
            Net,=SUM(B2:B3),=AVERAGE(C2:C3),=MAX(B2:C2),=ROUND(3.14159,2)
        """.trimIndent()
        val gen = generator.create("financials.xlsx", csv)
        assertTrue(gen.validated)
        val parts = SafeZip.read(gen.bytes, ExtractionLimits()) { it.endsWith(".xml") }
        val sheetXml = parts.getValue("xl/worksheets/sheet1.xml").toString(Charsets.UTF_8)
        val stylesXml = parts.getValue("xl/styles.xml").toString(Charsets.UTF_8)
        assertTrue(stylesXml.contains("styleSheet"))
        assertTrue(sheetXml.contains("frozen"))
        assertTrue(sheetXml.contains("autoFilter"))
        assertTrue(sheetXml.contains("<f>SUM(B2:B3)</f>"))

        val extracted = extractor.extract(FileSource("financials.xlsx", null, gen.bytes))
        val rows = extracted.tables[0].rows
        assertEquals("50", rows[1][3])      // C2-B2 = 150-100 = 50
        assertEquals("1", rows[1][4])       // IF(C2>B2,1,0) = 1
        assertEquals("140", rows[3][1])     // SUM(B2:B3) = 100+40 = 140
        assertEquals("97.5", rows[3][2])    // AVERAGE(C2:C3) = (150+45)/2 = 97.5
        assertEquals("150", rows[3][3])     // MAX(B2:C2) = 150
        assertEquals("3.14", rows[3][4])    // ROUND(3.14159,2) = 3.14
    }

    @Test
    fun docx_pptx_and_rich_pdf_tables_and_charts_roundtrip() {
        val docx = generator.create(
            "report.docx",
            "# System Audit\n\nSummary with **bold highlight**.\n- First milestone\n\n| Module | Result |\n|---|---|\n| Web3D | Pass |"
        )
        val docxParts = SafeZip.read(docx.bytes, ExtractionLimits()) { it.startsWith("word/") }
        assertTrue(docxParts.containsKey("word/styles.xml"))
        assertTrue(docxParts.containsKey("word/footer1.xml"))
        assertTrue(docxParts.getValue("word/document.xml").toString(Charsets.UTF_8).contains("<w:tbl>"))
        val docxDoc = extractor.extract(FileSource("report.docx", null, docx.bytes))
        assertTrue(docxDoc.text.contains("bold highlight"))
        assertTrue(docxDoc.text.contains("Web3D"))

        val pptx = generator.create(
            "pitch.pptx",
            "Title Slide\n- Real interactive 3D\nNotes: Emphasize GPU performance.\n---\nSecond Slide\n- Enterprise documents"
        )
        val pptxParts = SafeZip.read(pptx.bytes, ExtractionLimits()) { it.endsWith(".xml") }
        assertTrue(pptxParts.containsKey("ppt/notesSlides/notesSlide1.xml"))
        val pptxDoc = extractor.extract(FileSource("pitch.pptx", null, pptx.bytes))
        assertEquals(2, pptxDoc.pageCount)
        assertTrue(pptxDoc.text.contains("Title Slide"))

        val pdf = generator.create(
            "metrics.pdf",
            "# Quarterly Metrics\n\nOverview paragraph for stakeholders.\n\n| Region | Sales |\n|---|---|\n| APAC | 420 |\n\n[CHART Regional Share]\nNorth: 65\nAPAC: 420"
        )
        val pdfText = extractor.extract(FileSource("metrics.pdf", null, pdf.bytes)).text
        assertTrue(pdfText.contains("Quarterly Metrics"))
        assertTrue(pdfText.contains("APAC"))
        assertTrue(pdfText.contains("Page 1 of"))
    }
}
