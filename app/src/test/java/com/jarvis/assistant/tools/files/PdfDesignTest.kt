package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PdfDesignTest {
    private val ex = DocumentExtractor()
    private val gen = DocumentGenerator(ex)

    private val jpg = File("src/test/resources/sample.jpg").readBytes()
    private val size = DocImages.jpegSize(jpg)!!
    private val images = (1..6).associate { "image: p$it" to DocImage(jpg, size.first, size.second) }

    private val project = """
        |badge: College Project
        |# Shantiniketan
        |> A university founded by Tagore
        |![](image: p1)
        |strip: 1901 • 1921 • 2023
        |motto: “Where the world makes a nest” | Motto
        |[DETAILS Submission Details]
        |Student Name:
        |Roll Number: 54
        |
        |## Origins
        |The **ashram** began in *1863* ([UNESCO](https://whc.unesco.org/en/list/1375/)).
        |> **Key Summary** A retreat that became a university.
        |## Timeline
        || Year | Event |
        ||---|---|
        || 1901 | School opens |
        |## Pictures
        |[PHOTOS Landmarks]
        |![Griha | The old house](image: p2)
        |![Grove | Two trees](image: p3)
        |[CUTOUTS Paste these]
        |![Hall | Glass prayer hall](image: p4)
        |[FINALE Closing]
        |![Living Heritage | Inscribed in 2023](image: p5)
        |## Sources
        |1. https://www.visvabharati.ac.in/history.html
    """.trimMargin()

    private fun pdf(content: String, name: String = "design.pdf"): ByteArray {
        val bytes = gen.create(name, content, images).bytes
        File("build/samples").apply { mkdirs() }.resolve(name).writeBytes(bytes)
        return bytes
    }

    private fun read(bytes: ByteArray) = ex.extract(FileSource("a.pdf", null, bytes))

    @Test fun everyDesignKeepsTheContent() {
        for (style in PdfStyle.designs) {
            val bytes = pdf("design: ${style.name}\n$project", "design-${style.name}.pdf")
            val d = read(bytes)
            for (word in listOf("Shantiniketan", "Roll Number", "Contents", "School opens", "Living Heritage", "Created By Jarvis")) {
                assertTrue("${style.name} lost $word", d.text.contains(word))
            }
            assertTrue(d.pageCount >= 5)
        }
        assertEquals(16, PdfStyle.designs.map { it.name }.distinct().size)
    }

    @Test fun marksAreStyledAndLinksAreClickable() {
        val bytes = pdf(project)
        val raw = String(bytes, Charsets.ISO_8859_1)
        assertTrue(raw.contains("/URI (https://whc.unesco.org/en/list/1375/)"))
        assertTrue(raw.contains("/Dest ["))
        val text = read(bytes).text
        assertTrue(text.contains("ashram"))
        assertFalse(text.contains("**"))
        assertFalse(text.contains("[PHOTOS"))
    }

    @Test fun aShortNoteStaysOnOnePageAndSlipsAreForgiven() {
        val d = read(pdf("```markdown\n**design:** minimal\n# Leave Letter\nPlease grant me leave on Monday.<br>Thank you.\n```", "letter.pdf"))
        assertEquals(1, d.pageCount)
        assertTrue(d.text.contains("Thank you."))
        assertFalse(d.text.contains("design"))
        assertFalse(d.text.contains("```"))
    }

    @Test fun missingPicturesAndHugeContentDoNotBreakTheLayout() {
        val long = "word".repeat(200)
        val d = read(pdf("# " + "A very long title ".repeat(12) + "\n[DETAILS Form]\n" + "Field: $long\n".repeat(14) +
            "\n## One\n$long\n[PHOTOS Gone]\n![a](image: missing)\n[FINALE End]\n![b | still here](image: missing)\n", "hard.pdf"))
        assertTrue(d.text.contains("still here"))
        assertFalse(d.text.contains("Gone"))
    }

    @Test fun theDesignFollowsTheRequestThenTheSubject() {
        assertEquals("noir", PdfStyle.of("noir", null, "History of India").name)
        assertEquals("heritage", PdfStyle.of(null, null, "History of India").name)
        assertEquals("ocean", PdfStyle.of(null, "ocean", "History of India").name)
        assertEquals("nature", PdfStyle.of("unknown", null, "Save our forest").name)
    }

    @Test fun pdfRequestsTeachTheFormat() {
        val craft = com.jarvis.assistant.provider.CraftLibrary.forRequest("make my English assignment on Tagore")
        assertTrue(craft.contains("PREMIUM PDF"))
        for (style in PdfStyle.designs) assertTrue(style.name, craft.contains(style.name))
        // The worked example in the instructions must itself render.
        val example = craft.substringAfter("drop any line you have no real content for):\n").substringBefore("\nDESIGNS,")
        assertTrue(read(pdf(example, "example.pdf")).text.contains("Main Title"))
    }
}
