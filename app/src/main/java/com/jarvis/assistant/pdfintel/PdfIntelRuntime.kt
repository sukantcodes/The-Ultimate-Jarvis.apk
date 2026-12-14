package com.jarvis.assistant.pdfintel

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.provider.ChatResolution
import com.jarvis.assistant.provider.ProviderRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Process-wide wiring of the PDF intelligence system to the app's providers, WebView renderer and storage. */
object PdfIntelRuntime {
    @Volatile private var catalogInstance: PdfCatalog? = null
    @Volatile private var pipelineInstance: PdfPipeline? = null

    fun source(context: Context): PdfAssetSource = AndroidPdfAssetSource(context.applicationContext.assets)

    /** The routing index (about 100 KB of JSON). Prompt modules are not read here. */
    fun catalog(context: Context): PdfCatalog = catalogInstance ?: synchronized(this) {
        catalogInstance ?: PdfCatalog.load(source(context)).also { catalogInstance = it }
    }

    fun store(context: Context) = PdfDocumentStore(context, catalog(context))

    fun pipeline(context: Context): PdfPipeline = pipelineInstance ?: synchronized(this) {
        pipelineInstance ?: run {
            val app = context.applicationContext
            PdfPipeline(
                catalog = catalog(app), source = source(app),
                generator = ProviderPdfContentGenerator({
                    when (val r = ProviderRuntime.manager(app).resolveChat()) {
                        ChatResolution.NotActive -> ProviderRuntime.resolveBuiltinGemini(app, JarvisApp.instance.preferences)
                        else -> r
                    }
                }),
                renderer = WebViewPdfRenderer(app), inspector = PdfBoxInspector(app),
                finalizer = { file, plan -> withContext(Dispatchers.IO) { PdfMetadataWriter.write(app, file, plan) } },
            )
        }.also { pipelineInstance = it }
    }

    /**
     * Change Style for a finished PDF: finds the stored content, lays it out in [styleId] without calling the model, and replaces the file
     * only when the new version rendered. Returns the outcome; the old file is untouched on failure.
     */
    suspend fun restyle(context: Context, pdf: File, styleId: String, onStage: (PdfStageEvent) -> Unit = {}): PdfOutcome {
        val store = store(context)
        val saved = withContext(Dispatchers.IO) { store.find(pdf) }
            ?: return PdfOutcome.Failed(PdfStage.SELECTING_DESIGN, "This PDF's content was not saved, so its style can't be changed. Ask Jarvis to create it again.", false)
        val tmp = File(pdf.parentFile, pdf.nameWithoutExtension + ".restyle.tmp.pdf")
        val outcome = pipeline(context).restyle(saved, styleId, tmp, onStage)
        if (outcome is PdfOutcome.Done) {
            withContext(Dispatchers.IO) {
                if (!tmp.renameTo(pdf)) { pdf.writeBytes(tmp.readBytes()); tmp.delete() }
                store.save(pdf, outcome.saved)
            }
            return outcome.copy(file = pdf)
        }
        tmp.delete()
        return outcome
    }
}
