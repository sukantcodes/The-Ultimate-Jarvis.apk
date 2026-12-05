package com.jarvis.assistant.ui.chat.pptx

import com.jarvis.assistant.tools.files.SlideDesigner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PptxHtmlRendererTest {
    @get:Rule val folder = TemporaryFolder()

    private fun deck(content: String): File {
        val parts = SlideDesigner.pptx(content)
        val file = folder.newFile("deck.pptx")
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, xml) in parts.parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun render(file: File) =
        PptxHtmlRenderer.render(file, PptxViewerColors("black", "white", "blue", "white"), "", "") { it }

    @Test fun drawsEverySlideWithTextShapesAndBackgrounds() {
        val result = render(deck("Solar Plan\nFor a <family> home\n---\nNumbers\n40% | lower bills\n6 kW | system\n---\nThank you\nQuestions"))
        assertEquals(3, result.slideCount)
        assertEquals(3, Regex("class=\"slide\"").findAll(result.html).count())
        assertTrue(result.html.contains("Solar Plan"))
        assertTrue(result.html.contains("For a &lt;family&gt; home"))
        assertTrue(result.html.contains("linear-gradient"))
        assertTrue(result.html.contains("border-radius:50%"))
    }

    @Test fun carriesTransitionsAndEntranceAnimations() {
        val html = render(deck("Cover\nSub\n---\nPoints\nOne\nTwo")).html
        assertTrue(html.contains("\"type\":\"fade\""))
        assertTrue(html.contains("\"auto\":true"))
        assertTrue(html.contains("\"c\":\"entr\",\"p\":42"))
    }
}
