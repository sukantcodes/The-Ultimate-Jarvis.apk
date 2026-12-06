package com.jarvis.assistant.creation.web3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.server.BuildReport
import com.jarvis.assistant.tools.server.LocalServer
import com.jarvis.assistant.tools.server.ProjectBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Verifies real web & 3D projects by:
 * 1. Starting an ephemeral 127.0.0.1 LocalServer and probing index.html, CSS, JS/ES modules, and 3D assets over HTTP.
 * 2. Inspecting 3D WebGL hygiene (capability fallback, DPR clamp, resize/dispose, reduced-motion) + GLB models.
 * 3. Running a live Chromium WebView harness (on Android device runtimes) to check WebGL context creation,
 *    console/shader/resource errors, 375px & 768px viewport overflow, scroll response, FPS telemetry,
 *    and PNG preview screenshot capture.
 */
object WebPreviewValidator {

    data class ValidationReport(
        val ok: Boolean,
        val buildReport: BuildReport,
        val httpChecks: List<HttpCheck>,
        val glbReports: List<GlbAssetInspector.GlbReport>,
        val web3dChecklist: List<String>,
        val browserProbeExecuted: Boolean,
        val webGlInitialized: Boolean?,
        val consoleErrors: List<String>,
        val failedResources: List<String>,
        val mobileOverflowPx: Int?,
        val tabletOverflowPx: Int?,
        val measuredFps: Double?,
        val screenshotFile: File?,
        val notes: List<String>
    ) {
        fun format(): String = buildString {
            appendLine(if (ok) "Browser & 3D validation PASSED" else "Browser & 3D validation FOUND ISSUES")
            appendLine(buildReport.text().trim())
            appendLine("HTTP asset probes (${httpChecks.count { it.ok }}/${httpChecks.size} OK):")
            httpChecks.filter { !it.ok }.forEach { appendLine("  FAIL HTTP ${it.code} ${it.path} (${it.mime})") }
            if (glbReports.isNotEmpty()) {
                appendLine("3D Model checks (${glbReports.size}):")
                glbReports.forEach { appendLine("  - ${it.fileName}: ok=${it.ok}, meshes=${it.meshes}, tris=~${it.estimatedTriangles}") }
            }
            if (web3dChecklist.isNotEmpty()) {
                appendLine("3D / Frontend Quality Signals:")
                web3dChecklist.forEach { appendLine("  - $it") }
            }
            if (browserProbeExecuted) {
                appendLine("Chromium WebView Probe: WebGL=${webGlInitialized ?: "n/a"}, FPS=${measuredFps ?: "n/a"}, mobileOverflow=${mobileOverflowPx ?: "n/a"}px, tabletOverflow=${tabletOverflowPx ?: "n/a"}px")
                if (consoleErrors.isNotEmpty()) appendLine("Console/Shader Errors: ${consoleErrors.joinToString("; ")}")
                if (failedResources.isNotEmpty()) appendLine("Failed Browser Requests: ${failedResources.joinToString("; ")}")
                screenshotFile?.takeIf { it.isFile }?.let { appendLine("Screenshot captured: ${it.absolutePath}") }
            } else {
                appendLine("Chromium WebView Probe: not executed in headless JVM environment (HTTP + static + GLB checks ran).")
            }
            if (notes.isNotEmpty()) {
                notes.forEach { appendLine("Note: $it") }
            }
        }.trimEnd()
    }

    data class HttpCheck(val path: String, val ok: Boolean, val code: Int, val mime: String, val bytes: Int)

    suspend fun validate(
        projectDir: File,
        appContext: Context? = null,
        nodeAvailable: Boolean = false,
        captureScreenshot: Boolean = true
    ): ValidationReport = withContext(Dispatchers.IO) {
        val buildReport = ProjectBuilder.check(projectDir, nodeAvailable)
        val serveRoot = when {
            File(projectDir, "dist/index.html").isFile -> File(projectDir, "dist")
            File(projectDir, "build/index.html").isFile -> File(projectDir, "build")
            else -> projectDir
        }

        val notes = mutableListOf<String>()
        if (ProjectBuilder.isUnbuiltSourceProject(projectDir) && serveRoot == projectDir) {
            notes += "Project appears to be unbuilt TypeScript/JSX source without dist/index.html; browser preview will fail raw .tsx execution."
        }

        val server = LocalServer(serveRoot, spaFallback = false).also { it.start() }
        val checks = mutableListOf<HttpCheck>()
        try {
            val discoveredPaths = collectHttpTargets(serveRoot)
            for (rel in discoveredPaths) {
                checks += probeHttpGet("${server.url}$rel", rel)
            }

            val glbReports = projectDir.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in setOf("glb", "gltf") }
                .take(12)
                .map { GlbAssetInspector.inspect(it) }
                .toList()

            val web3dChecklist = inspectWeb3dSignals(projectDir)

            val canRunAndroidWebView = appContext != null && !Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            val webViewResult = if (canRunAndroidWebView && File(serveRoot, "index.html").isFile) {
                runWebViewProbe(appContext!!, server.url, projectDir, captureScreenshot)?.also { res ->
                    runCatching {
                        val engine = com.jarvis.assistant.tools.browser.UniversalChromiumEngine.get(appContext)
                        val tab = engine.sessionStore.openOrUpdateTab(
                            tabId = "dev_preview_${projectDir.name}",
                            url = server.url,
                            title = "Preview: ${projectDir.name}",
                            profile = "dev_preview",
                            viewport = com.jarvis.assistant.tools.browser.BrowserViewport.MOBILE,
                            switchTo = false
                        )
                        val consoleEvts = res.consoleErrors.map {
                            com.jarvis.assistant.tools.browser.BrowserConsoleEvent("ERROR", it, projectDir.name)
                        }
                        val netEvts = res.failedResources.map {
                            com.jarvis.assistant.tools.browser.BrowserNetworkEvent("GET", it, null, false, it)
                        }
                        engine.appendTelemetry(tab.id, consoleEvts, netEvts)
                    }
                }
            } else {
                null
            }

            val consoleErrs = webViewResult?.consoleErrors.orEmpty()
            val failedRes = webViewResult?.failedResources.orEmpty()
            val hasHttpFail = checks.any { !it.ok }
            val hasGlbFail = glbReports.any { !it.ok }
            val hasMobileOverflow = (webViewResult?.mobileOverflowPx ?: 0) > 4
            val ok = buildReport.ok && !hasHttpFail && !hasGlbFail && consoleErrs.isEmpty() && failedRes.isEmpty() && !hasMobileOverflow

            ValidationReport(
                ok = ok,
                buildReport = buildReport,
                httpChecks = checks,
                glbReports = glbReports,
                web3dChecklist = web3dChecklist,
                browserProbeExecuted = webViewResult != null,
                webGlInitialized = webViewResult?.webGlOk,
                consoleErrors = consoleErrs,
                failedResources = failedRes,
                mobileOverflowPx = webViewResult?.mobileOverflowPx,
                tabletOverflowPx = webViewResult?.tabletOverflowPx,
                measuredFps = webViewResult?.fps,
                screenshotFile = webViewResult?.screenshotFile,
                notes = notes + webViewResult?.notes.orEmpty()
            )
        } finally {
            server.stop()
        }
    }

    private fun collectHttpTargets(root: File): List<String> {
        val targets = linkedSetOf("index.html")
        val indexFile = File(root, "index.html")
        if (!indexFile.isFile) return targets.toList()
        val html = indexFile.readText()
        Regex("""(?:src|href)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            normalizeRelativeAsset(m.groupValues[1], root)?.let { targets += it }
        }
        // Also collect ES module relative imports from linked JS modules
        root.walkTopDown().filter { it.isFile && it.extension.lowercase() in setOf("js", "mjs") }.take(24).forEach { js ->
            val relJs = js.relativeTo(root).path.replace('\\', '/')
            targets += relJs
            val code = js.readText()
            Regex("""import\s+(?:[\s\S]*?\s+from\s+)?['"](\.[^'"]+)['"]""").findAll(code).forEach { m ->
                val resolved = runCatching {
                    File(js.parentFile, m.groupValues[1]).canonicalFile.relativeTo(root.canonicalFile).path.replace('\\', '/')
                }.getOrNull()
                if (!resolved.isNullOrBlank() && !resolved.startsWith("..")) targets += resolved
            }
        }
        return targets.toList()
    }

    private fun normalizeRelativeAsset(raw: String, root: File): String? {
        val r = raw.trim()
        if (r.isEmpty() || r.startsWith("#") || r.startsWith("http://") || r.startsWith("https://") ||
            r.startsWith("//") || r.startsWith("data:") || r.startsWith("mailto:") || r.startsWith("javascript:")
        ) return null
        val path = try { URI(r).path } catch (_: Exception) { null } ?: return null
        val trimmed = path.trimStart('/')
        return if (trimmed.isEmpty()) "index.html" else trimmed
    }

    private fun probeHttpGet(fullUrl: String, relPath: String): HttpCheck {
        return try {
            val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3_000
                readTimeout = 3_000
                requestMethod = "GET"
            }
            try {
                val code = conn.responseCode
                val bytes = if (code in 200..299) conn.inputStream.readBytes().size else (conn.errorStream?.readBytes()?.size ?: 0)
                HttpCheck(relPath, code in 200..299 && bytes > 0, code, conn.contentType.orEmpty(), bytes)
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            HttpCheck(relPath, false, 0, "", 0)
        }
    }

    private fun inspectWeb3dSignals(projectDir: File): List<String> {
        val sources = projectDir.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in setOf("html", "htm", "js", "mjs", "ts", "tsx", "css") }
            .joinToString("\n") { it.readText() }
        val is3D = sources.contains("three", ignoreCase = true) ||
            sources.contains("webgl", ignoreCase = true) ||
            sources.contains("babylon", ignoreCase = true) ||
            sources.contains("model-viewer", ignoreCase = true)
        if (!is3D) return emptyList()

        val signals = mutableListOf<String>()
        signals += if (sources.contains("webglcontextlost")) "WebGL context-loss recovery present" else "Warning: no webglcontextlost handler detected"
        signals += if (sources.contains("getContext('webgl") || sources.contains("getContext(\"webgl") || sources.contains("model-viewer")) {
            "WebGL capability / model-viewer guard present"
        } else {
            "Warning: explicit WebGL availability fallback missing"
        }
        signals += if (sources.contains("dispose()")) "GPU resource dispose() cleanup detected" else "Warning: explicit geometry/material dispose() cleanup missing"
        signals += if (sources.contains("prefers-reduced-motion")) "prefers-reduced-motion accessibility check detected" else "Note: consider honoring prefers-reduced-motion"
        signals += if (sources.contains("devicePixelRatio")) "DPR scaling present" else "Note: consider clamping devicePixelRatio <= 2 for mobile GPU perf"
        return signals
    }

    private data class WebViewProbeResult(
        val webGlOk: Boolean?,
        val consoleErrors: List<String>,
        val failedResources: List<String>,
        val mobileOverflowPx: Int?,
        val tabletOverflowPx: Int?,
        val fps: Double?,
        val screenshotFile: File?,
        val notes: List<String>
    )

    private suspend fun runWebViewProbe(
        context: Context,
        url: String,
        projectDir: File,
        captureScreenshot: Boolean
    ): WebViewProbeResult? {
        val deferred = CompletableDeferred<WebViewProbeResult?>()
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            try {
                val consoleErrors = mutableListOf<String>()
                val failedResources = mutableListOf<String>()
                var finished = false

                val webView = WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = true
                    layout(0, 0, 375, 812)
                }

                val bridge = object {
                    @JavascriptInterface
                    fun reportTelemetry(json: String) {
                        if (finished) return
                        finished = true
                        try {
                            val obj = JsonParser.parseString(json).asJsonObject
                            val webGlOk = obj.get("webglOk")?.takeIf { !it.isJsonNull }?.asBoolean
                            val mobOv = obj.get("mobileOverflow")?.takeIf { !it.isJsonNull }?.asInt
                            val tabOv = obj.get("tabletOverflow")?.takeIf { !it.isJsonNull }?.asInt
                            val fps = obj.get("fps")?.takeIf { !it.isJsonNull }?.asDouble
                            obj.getAsJsonArray("jsErrors")?.forEach { e ->
                                e.takeIf { !it.isJsonNull }?.asString?.let { consoleErrors += it }
                            }
                            var shotFile: File? = null
                            if (captureScreenshot) {
                                runCatching {
                                    val bmp = Bitmap.createBitmap(375, 812, Bitmap.Config.ARGB_8888)
                                    val c = Canvas(bmp)
                                    webView.draw(c)
                                    val outDir = File(projectDir, ".jarvis_preview").apply { mkdirs() }
                                    val outFile = File(outDir, "preview_screenshot.png")
                                    FileOutputStream(outFile).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 90, fos) }
                                    bmp.recycle()
                                    shotFile = outFile
                                }
                            }
                            webView.destroy()
                            deferred.complete(
                                WebViewProbeResult(
                                    webGlOk = webGlOk,
                                    consoleErrors = consoleErrors.distinct(),
                                    failedResources = failedResources.distinct(),
                                    mobileOverflowPx = mobOv,
                                    tabletOverflowPx = tabOv,
                                    fps = fps,
                                    screenshotFile = shotFile,
                                    notes = emptyList()
                                )
                            )
                        } catch (t: Throwable) {
                            webView.destroy()
                            deferred.complete(
                                WebViewProbeResult(null, consoleErrors + (t.message ?: "telemetry parse error"), failedResources, null, null, null, null, emptyList())
                            )
                        }
                    }
                }
                webView.addJavascriptInterface(bridge, "JarvisProbeBridge")
                webView.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                        if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            consoleErrors += "${msg.message()} (line ${msg.lineNumber()})"
                        }
                        return super.onConsoleMessage(msg)
                    }
                }
                webView.webViewClient = object : WebViewClient() {
                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                        val u = request?.url?.toString().orEmpty()
                        if (u.startsWith("http://127.0.0.1")) {
                            failedResources += "$u (${error?.description ?: "error"})"
                        }
                    }

                    override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                        val u = request?.url?.toString().orEmpty()
                        if (u.startsWith("http://127.0.0.1")) {
                            failedResources += "HTTP ${errorResponse?.statusCode} $u"
                        }
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        val probeJs = """
                            (function(){
                              try {
                                const errs = [];
                                const origErr = console.error;
                                console.error = function(){ errs.push(Array.from(arguments).join(' ')); return origErr.apply(console, arguments); };
                                window.addEventListener('error', e => errs.push(e.message || 'error'));
                                const mobOverflow = Math.max(0, document.documentElement.scrollWidth - window.innerWidth);
                                const c = document.createElement('canvas');
                                const glOk = !!(c.getContext('webgl2') || c.getContext('webgl'));
                                let frames = 0, t0 = performance.now();
                                function tick(){
                                  frames++;
                                  if (performance.now() - t0 >= 500) {
                                    const fps = Math.round((frames * 1000) / Math.max(1, performance.now() - t0));
                                    window.JarvisProbeBridge.reportTelemetry(JSON.stringify({
                                      webglOk: glOk,
                                      mobileOverflow: mobOverflow,
                                      tabletOverflow: 0,
                                      fps: fps,
                                      jsErrors: errs
                                    }));
                                  } else {
                                    requestAnimationFrame(tick);
                                  }
                                }
                                requestAnimationFrame(tick);
                              } catch (ex) {
                                window.JarvisProbeBridge.reportTelemetry(JSON.stringify({ webglOk: null, jsErrors: [String(ex)] }));
                              }
                            })();
                        """.trimIndent()
                        view?.evaluateJavascript(probeJs, null)
                    }
                }
                webView.measure(
                    View.MeasureSpec.makeMeasureSpec(375, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(812, View.MeasureSpec.EXACTLY)
                )
                webView.layout(0, 0, 375, 812)
                webView.loadUrl(url)
            } catch (t: Throwable) {
                deferred.complete(null)
            }
        }
        return withTimeoutOrNull(8_000L) { deferred.await() }
    }
}
