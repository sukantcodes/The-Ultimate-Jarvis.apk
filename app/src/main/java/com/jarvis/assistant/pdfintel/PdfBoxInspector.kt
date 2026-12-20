package com.jarvis.assistant.pdfintel

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.jarvis.assistant.tools.files.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/** Reads the finished PDF with PDFBox: page count, text per page and the metadata title. Runs on a background thread. */
class PdfBoxInspector(context: Context) : PdfInspector {
    private val app = context.applicationContext

    override suspend fun inspect(file: File): PdfInspection = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(app)
        if (!file.isFile || file.length() == 0L) return@withContext PdfInspection(0, emptyList(), null, 0)
        PDDocument.load(file).use { doc ->
            val pages = doc.numberOfPages
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            val texts = ArrayList<String>(pages)
            for (p in 1..pages) {
                coroutineContext.ensureActive()
                stripper.startPage = p; stripper.endPage = p
                texts += stripper.getText(doc).orEmpty()
            }
            PdfInspection(pages, texts, doc.documentInformation?.title, file.length())
        }
    }
}

/** Writes the title, author, subject and keywords into the PDF's information dictionary. WebView printing leaves them empty. */
object PdfMetadataWriter {
    fun write(context: Context, file: File, plan: PdfDocumentPlan) {
        PDFBoxResourceLoader.init(context.applicationContext)
        // Unique temp per write (parallel finalizers must not share one), renamed over the
        // PDF only after the document is closed; on any failure the original is untouched.
        val tmp = AtomicFiles.uniqueTempSibling(file, ".meta.tmp.pdf")
        try {
            PDDocument.load(file).use { doc ->
                doc.documentInformation = doc.documentInformation.apply {
                    title = plan.metadata.title; author = plan.metadata.author; subject = plan.metadata.subject
                    keywords = plan.metadata.keywords.joinToString(", "); creator = "JARVIS"; producer = "JARVIS PDF Intelligence"
                }
                doc.save(tmp)
            }
            AtomicFiles.moveReplace(tmp, file)
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }
}
