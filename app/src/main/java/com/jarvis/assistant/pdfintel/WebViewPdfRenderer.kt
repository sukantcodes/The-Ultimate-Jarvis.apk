package com.jarvis.assistant.pdfintel

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.print.JarvisPdfPrint
import android.print.PrintAttributes
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device renderer: loads the composed HTML in an off-screen WebView with the bundled offline runtime (KaTeX, mhchem, Prism), waits for
 * the math and code to finish rendering, runs the layout probe, then prints the WebView to a PDF file. No network is used: remote loads are
 * blocked and the model's own scripts were already removed by [PdfHtmlSanitizer]. One WebView exists per render and is always destroyed.
 */
class WebViewPdfRenderer(context: Context) : PdfRenderer {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    override val engineName = "Android WebView"

    private val probeJs: String by lazy { app.assets.open("pdf_styles/pdf_runtime/jarvis_qc_probe.js").bufferedReader(Charsets.UTF_8).use { it.readText() } }

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun render(html: String, options: PdfLayoutOptions, title: String, out: File): PdfRenderOutput =
        suspendCancellableCoroutine { cont ->
            var web: WebView? = null
            var finished = false
            // Per-render token: finishing one render must only cancel ITS callbacks.
            // removeCallbacksAndMessages(null) on the shared main handler used to cancel a
            // parallel render's timeout and readiness polls, hanging it forever.
            val token = Any()
            fun finish(block: () -> Unit) {
                if (finished) return
                finished = true
                main.removeCallbacksAndMessages(token)
                web?.let { w -> runCatching { w.stopLoading(); w.loadUrl("about:blank"); w.destroy() } }
                web = null
                if (cont.isActive) block()
            }
            cont.invokeOnCancellation { main.postAtTime({ finish { } }, token, android.os.SystemClock.uptimeMillis()) }
            main.postAtTime({
                try {
                    val (pxW, pxH) = pagePixels(options)
                    val w = WebView(app)
                    web = w
                    w.settings.apply {
                        javaScriptEnabled = true
                        allowFileAccess = false; allowContentAccess = false
                        @Suppress("DEPRECATION") run { allowFileAccessFromFileURLs = false; allowUniversalAccessFromFileURLs = false }
                        blockNetworkLoads = true; blockNetworkImage = true
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        domStorageEnabled = false
                        textZoom = 100
                    }
                    w.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                    w.measure(android.view.View.MeasureSpec.makeMeasureSpec(pxW, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(pxH, android.view.View.MeasureSpec.EXACTLY))
                    w.layout(0, 0, pxW, pxH)
                    w.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) { if (!finished) waitUntilReady(view, token, { finished }, System.currentTimeMillis() + READY_TIMEOUT_MS) { ready -> if (!finished) afterReady(view, ready, options, title, out, ::finish, cont) } }
                    }
                    w.loadDataWithBaseURL("file:///android_asset/pdf_styles/", html, "text/html", "UTF-8", null)
                } catch (e: Throwable) { finish { cont.resumeWithException(e) } }
            }, token, android.os.SystemClock.uptimeMillis())
            main.postDelayed({ finish { cont.resumeWithException(IllegalStateException("The page did not finish loading in time.")) } }, token, TOTAL_TIMEOUT_MS)
        }

    private fun waitUntilReady(view: WebView, token: Any, isFinished: () -> Boolean, deadline: Long, done: (Boolean) -> Unit) {
        if (isFinished()) return
        view.evaluateJavascript("window.__jarvisReady === true") { r ->
            if (isFinished()) return@evaluateJavascript
            if (r == "true") done(true)
            else if (System.currentTimeMillis() > deadline) done(false)
            else main.postDelayed({ waitUntilReady(view, token, isFinished, deadline, done) }, token, 100)
        }
    }

    private fun afterReady(view: WebView, ready: Boolean, options: PdfLayoutOptions, title: String, out: File, finish: (() -> Unit) -> Unit, cont: kotlinx.coroutines.CancellableContinuation<PdfRenderOutput>) {
        view.evaluateJavascript(probeJs) { raw ->
            val probe = parseProbe(raw).let { p -> if (ready) p else p?.copy(issues = p.issues + PdfQcIssue("RUNTIME_NOT_READY", PdfSeverity.WARNING, null, "Math and code rendering did not finish before printing.", "Simplify formulas.", false)) }
            val (mediaW, mediaH) = mediaSize(options)
            val attrs = PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize("jarvis", "JARVIS", mediaW, mediaH))
                .setResolution(PrintAttributes.Resolution("jarvis", "PDF", 300, 300))
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                .build()
            JarvisPdfPrint.write(view.createPrintDocumentAdapter(title.take(60).ifBlank { "JARVIS" }), attrs, out) { error ->
                finish { if (error == null) cont.resume(PdfRenderOutput(probe)) else cont.resumeWithException(error) }
            }
        }
    }

    internal companion object {
        const val READY_TIMEOUT_MS = 15_000L
        const val TOTAL_TIMEOUT_MS = 100_000L

        /** Page size in thousandths of an inch, rotated for landscape. */
        fun mediaSize(o: PdfLayoutOptions): Pair<Int, Int> {
            val (w, h) = when (o.pageSize.uppercase()) { "A3" -> 11693 to 16535; "A5" -> 5827 to 8268; "LETTER" -> 8500 to 11000; else -> 8268 to 11693 }
            return if (o.landscape) h to w else w to h
        }

        /** CSS pixel size of the page (96 per inch): the width the probe must lay out at. */
        fun pagePixels(o: PdfLayoutOptions): Pair<Int, Int> = mediaSize(o).let { (w, h) -> (w * 96 / 1000) to (h * 96 / 1000) }

        /** `evaluateJavascript` returns the probe's JSON string as a quoted, escaped JSON string literal. */
        fun parseProbe(raw: String?): PdfDomProbe? = try {
            if (raw.isNullOrBlank() || raw == "null") null else {
                val text = org.json.JSONTokener(raw).nextValue() as? String ?: return null
                val o = JSONObject(text)
                val arr = o.optJSONArray("issues")
                val issues = (0 until (arr?.length() ?: 0)).map { i ->
                    val it = arr!!.getJSONObject(i)
                    PdfQcIssue(it.optString("code"), if (it.optString("severity") == "CRITICAL") PdfSeverity.CRITICAL else PdfSeverity.WARNING, null,
                        it.optString("detail"), it.optString("autoFixHint"))
                }
                // Raw-LaTeX and replacement-character findings are re-checked on the real PDF text; keep layout findings from the DOM only.
                PdfDomProbe(issues.filter { it.code !in setOf("RAW_LATEX_LEAK", "UNICODE_CORRUPTION") }, o.optInt("tableCount"), o.optInt("headingCount"))
            }
        } catch (e: Exception) { null }
    }
}
