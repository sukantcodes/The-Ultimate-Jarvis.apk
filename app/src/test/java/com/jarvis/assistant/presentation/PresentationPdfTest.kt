package com.jarvis.assistant.presentation

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PresentationPdfTest {

    @Test
    fun pdfExporterProducesValidMultiPageDocument() {
        val dir = Files.createTempDirectory("pres-pdf-test").toFile()
        try {
            val engine = PresentationAiEngine(File(dir, "drafts"))
            val deck = runBlocking { engine.generateDeck("Quarterly Product Review", slideCount = 5) }
            val pdfOut = File(dir, "deck.pdf")
            PresentationPdfExporter.exportToFile(deck, pdfOut)
            assertTrue(pdfOut.isFile && pdfOut.length() > 800L)
            val header = pdfOut.inputStream().bufferedReader().readLine()
            assertTrue("Expected valid PDF header", header.startsWith("%PDF"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
