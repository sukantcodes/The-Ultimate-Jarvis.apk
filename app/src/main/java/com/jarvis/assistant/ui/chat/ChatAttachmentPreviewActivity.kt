package com.jarvis.assistant.ui.chat

import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.creation.web3d.GlbAssetInspector
import com.jarvis.assistant.tools.files.DocumentExtractor
import com.jarvis.assistant.ui.chat.pptx.PptxHtmlRenderer
import com.jarvis.assistant.ui.chat.xlsx.XlsxGridRenderer
import com.jarvis.assistant.ui.chat.pptx.PptxViewerColors
import com.jarvis.assistant.ui.chat.liquid.LiquidPane
import com.jarvis.assistant.util.ThemeManager
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object PreviewMimeHelper {
    fun mimeFor(file: File): String = com.jarvis.assistant.tools.files.Mimes.guess(file.name)
}

/**
 * Private, in-app attachment viewer. Synchronizes completely with the active JARVIS theme,
 * handles edge-to-edge system insets cleanly, and never exposes the selected file via public URIs.
 */
class ChatAttachmentPreviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "chat_preview_path"
        const val EXTRA_NAME = "chat_preview_name"
        const val EXTRA_MIME = "chat_preview_mime"
        /** Set when the preview opens by itself after finished work: show over the lock screen and wake the display. */
        const val EXTRA_WAKE = "chat_preview_wake"
        private const val MAX_PREVIEW_FILE_BYTES = 256L * 1024L * 1024L
        private const val MAX_RENDER_WIDTH = 1600
        private const val PPTX_ORIGIN = "https://appassets.jarvis.local/"
        private val IMAGE_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif", "ico"
        )

        fun isAllowedPreviewFile(context: android.content.Context, file: File): Boolean {
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
            val allowedRoots = listOf(
                File(context.filesDir, "chat_attachments"),
                File(context.filesDir, "artifacts"),
                File(context.filesDir, "workspace"),
                File(context.filesDir, "generated_images"),
                File(context.filesDir, "found_images"),
                context.cacheDir
            ).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
            return allowedRoots.any { root ->
                canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)
            }
        }
    }

    private lateinit var content: FrameLayout
    private lateinit var pageControls: View
    private lateinit var pageLabel: TextView
    private lateinit var previousButton: Button
    private lateinit var nextButton: Button
    private var pdfDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var pdfPageIndex = 0
    private var pdfZoomScale = 1.0f
    private var videoView: VideoView? = null
    private var mediaPlayer: MediaPlayer? = null
    private var webView: WebView? = null
    private var currentPdfBitmap: Bitmap? = null
    private var deckMedia: ZipFile? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_WAKE, false)) {
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
            }
        }
        ThemeManager.applyTheme(this)
        setContentView(R.layout.activity_chat_attachment_preview)

        val root = findViewById<View>(R.id.previewRoot)
        ThemeManager.applyDynamicBackground(root)
        val basePad = dp(14)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left + basePad, bars.top + basePad, bars.right + basePad, bars.bottom + basePad)
            insets
        }

        val header = findViewById<View>(R.id.previewHeader)
        LiquidPane.ensure(header, LiquidPane.Kind.ASSISTANT, 22f)
        content = findViewById(R.id.previewContent)
        LiquidPane.ensure(content, LiquidPane.Kind.INSET, 20f)
        pageControls = findViewById(R.id.pdfControls)
        LiquidPane.ensure(pageControls, LiquidPane.Kind.PILL, 20f)

        pageLabel = findViewById(R.id.tvPdfPage)
        previousButton = findViewById(R.id.btnPdfPrevious)
        nextButton = findViewById(R.id.btnPdfNext)
        val accent = ChatThemeColors.accent(this)
        val onAccent = ChatThemeColors.onColor(accent)
        for (btn in listOf(previousButton, nextButton)) {
            btn.backgroundTintList = ColorStateList.valueOf(accent)
            btn.setTextColor(onAccent)
        }

        findViewById<ImageButton>(R.id.btnPreviewClose).apply {
            imageTintList = ColorStateList.valueOf(ChatThemeColors.textPrimary(this@ChatAttachmentPreviewActivity))
            setOnClickListener { finish() }
        }

        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Attachment" }
        val mime = intent.getStringExtra(EXTRA_MIME).orEmpty()
        findViewById<TextView>(R.id.tvPreviewTitle).text = name
        val file = try { File(path).canonicalFile } catch (_: Exception) { null }
        val inAllowedRoot = file != null && isAllowedPreviewFile(this, file)
        val typeLabel = when {
            file != null && file.extension.isNotBlank() -> file.extension.uppercase()
            mime.contains('/') -> mime.substringAfter('/').uppercase()
            else -> "FILE"
        }
        val sizeText = if (file != null && file.isFile) android.text.format.Formatter.formatShortFileSize(this, file.length()) else ""
        // #31: Clean subtitle ("PDF · 2.4 MB") instead of raw MIME.
        findViewById<TextView>(R.id.tvPreviewSubtitle).text = if (sizeText.isNotEmpty()) "$typeLabel · $sizeText" else typeLabel
        // #32: Distinct honest error messages for missing / blocked / oversized files.
        when {
            file == null || !file.isFile -> {
                showMessage("Ye file ab device par nahi mili (ho sakta hai delete ya move ho gayi ho).")
                return
            }
            !inAllowedRoot -> {
                showMessage("Security wajah se is folder ki file preview nahi ho sakti.")
                return
            }
            file.length() > MAX_PREVIEW_FILE_BYTES -> {
                val limitMb = MAX_PREVIEW_FILE_BYTES / (1024 * 1024)
                showMessage("File bahut badi hai ($sizeText). Preview limit ${limitMb} MB hai.")
                return
            }
        }

        previousButton.setOnClickListener { renderPdfPage(pdfPageIndex - 1) }
        nextButton.setOnClickListener { renderPdfPage(pdfPageIndex + 1) }
        val ext = file.extension.lowercase()
        val svgContent = looksLikeSvgFile(file)
        when {
            ext == "svg" || mime == "image/svg+xml" || svgContent ->
                showHtmlOrSvgPreview(file, true)
            mime.startsWith("image/") || ext in IMAGE_EXTENSIONS || looksLikeRasterImage(file) ->
                showImage(file)
            mime.startsWith("video/") || ext in listOf("mp4", "m4v", "3gp", "webm", "mov") ->
                showVideo(file)
            mime.startsWith("audio/") || ext in listOf("mp3", "wav", "ogg", "m4a", "aac") ->
                showAudio(file)
            mime == "application/pdf" || ext == "pdf" ->
                openPdf(file)
            ext in listOf("html", "htm") ->
                showHtmlOrSvgPreview(file, false)
            ext in listOf("glb", "gltf") ->
                show3DModelReport(file)
            ext in listOf("xlsx", "xls") ->
                showSheets(file, ext, name, mime)
            ext in listOf("ods", "csv", "tsv") ->
                showSpreadsheetGrid(file, name, mime)
            ext in listOf("txt", "md", "markdown", "json", "log", "xml", "yaml", "yml", "py", "kt", "java", "js", "mjs", "ts", "tsx", "jsx", "css", "sh", "sql") ->
                showCodeOrMarkdownPreview(file)
            ext == "pptx" ->
                showDeck(file, name, mime)
            ext == "ppt" ->
                showSlides(file, ext, name, mime)
            ext in listOf("docx", "odp", "odt", "odg") ->
                showOfficeText(file, name, mime)
            else -> showOfficeText(file, name, mime)
        }
    }

    private fun showImage(file: File) {
        val bitmap = decodePreviewBitmap(file)
        if (bitmap == null) {
            showMessage("This image format isn't supported by the device image decoder.")
            return
        }
        val image = ZoomImageView(this).apply {
            setImageBitmap(bitmap)
            contentDescription = "Preview of ${file.name} (pinch or double-tap to zoom)"
        }
        content.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun decodePreviewBitmap(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val src = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    var sample = 1
                    while (w / sample > MAX_RENDER_WIDTH * 2 || h / sample > MAX_RENDER_WIDTH * 2) {
                        sample *= 2
                    }
                    if (sample > 1) decoder.setTargetSampleSize(sample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            var sample = 1
            while (bounds.outWidth / sample > MAX_RENDER_WIDTH * 2 ||
                bounds.outHeight / sample > MAX_RENDER_WIDTH * 2
            ) sample *= 2
            val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
            if (bmp != null) return bmp
        }
        return null
    }

    private fun looksLikeSvgFile(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(256)
            val n = input.read(buf)
            if (n <= 0) return false
            val head = String(buf, 0, n, Charsets.UTF_8).trimStart().lowercase()
            head.startsWith("<svg") || (head.startsWith("<?xml") && "<svg" in head)
        }
    }.getOrDefault(false)

    private fun looksLikeRasterImage(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val b = ByteArray(16)
            val n = input.read(b)
            if (n < 4) return false
            val isPng = n >= 8 && b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte()
            val isJpg = b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()
            val isGif = String(b, 0, 3, Charsets.US_ASCII) == "GIF"
            val isBmp = b[0] == 0x42.toByte() && b[1] == 0x4D.toByte()
            val isWebp = n >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP"
            val isIsoBmff = n >= 12 && String(b, 4, 4, Charsets.US_ASCII) == "ftyp"
            isPng || isJpg || isGif || isBmp || isWebp || isIsoBmff
        }
    }.getOrDefault(false)

    private fun showVideo(file: File) {
        val player = VideoView(this)
        videoView = player
        val controller = MediaController(this)
        controller.setAnchorView(player)
        player.setMediaController(controller)
        player.setVideoURI(Uri.fromFile(file))
        player.setOnErrorListener { _, what, extra ->
            showMessage("This video format or codec isn't supported on this device (error $what/$extra).")
            true
        }
        content.addView(player, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER
        ))
        player.setOnPreparedListener { media ->
            media.isLooping = false
            player.start()
        }
    }

    private fun openPdf(file: File) {
        try {
            pdfDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pdfRenderer = PdfRenderer(pdfDescriptor!!)
            if (pdfRenderer!!.pageCount <= 0) throw IllegalStateException("The PDF has no pages.")
            pdfPageIndex = 0
            pdfZoomScale = 1.0f
            ensurePdfZoomControls()
            pageControls.visibility = View.VISIBLE
            renderPdfPage(0)
        } catch (error: Exception) {
            showMessage("JARVIS couldn't render this PDF: ${error.message ?: "unsupported or damaged PDF"}.")
        }
    }

    private fun ensurePdfZoomControls() {
        val bar = pageControls as? LinearLayout ?: return
        if (bar.findViewWithTag<View>("pdf_zoom_out") != null) return
        val accent = ChatThemeColors.accent(this)
        val onAccent = ChatThemeColors.onColor(accent)
        fun zoomBtn(label: String, tag: String, delta: Float) = Button(this).apply {
            this.tag = tag
            text = label
            minWidth = dp(48)
            minHeight = dp(48)
            isAllCaps = false
            backgroundTintList = ColorStateList.valueOf(accent)
            setTextColor(onAccent)
            setOnClickListener {
                (content.getChildAt(0) as? ZoomImageView)?.zoomBy(if (delta > 0f) 1.35f else 1f / 1.35f)
            }
        }
        bar.addView(zoomBtn("−", "pdf_zoom_out", -0.35f), 0)
        bar.addView(zoomBtn("+", "pdf_zoom_in", 0.35f))
    }

    private fun renderPdfPage(index: Int) {
        val renderer = pdfRenderer ?: return
        if (index !in 0 until renderer.pageCount) return
        pdfPageIndex = index
        content.removeAllViews()
        try {
            renderer.openPage(index).use { page ->
                val availableWidth = (resources.displayMetrics.widthPixels * 2).coerceIn(640, 2400)
                val widthScale = availableWidth.toFloat() / page.width.toFloat()
                val pixelBudgetScale = kotlin.math.sqrt(10_000_000.0 / (page.width.toDouble() * page.height.toDouble())).toFloat()
                val scale = minOf(widthScale, pixelBudgetScale).coerceAtLeast(0.01f)
                val targetWidth = (page.width * scale).toInt().coerceAtLeast(1)
                val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                currentPdfBitmap?.recycle()
                val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                currentPdfBitmap = bitmap
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val image = ZoomImageView(this).apply {
                    setImageBitmap(bitmap)
                    contentDescription = "PDF page ${index + 1} (pinch or double-tap to zoom)"
                }
                content.addView(image, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ))
            }
            pageLabel.text = "${index + 1}/${renderer.pageCount}"
            previousButton.isEnabled = index > 0
            nextButton.isEnabled = index < renderer.pageCount - 1
        } catch (error: Exception) {
            showMessage("Couldn't render PDF page ${index + 1}: ${error.message.orEmpty()}")
        }
    }

    private fun showAudio(file: File) {
        val accent = ChatThemeColors.accent(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        val title = TextView(this).apply {
            text = file.name
            textSize = 18f
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            setTextColor(resolveThemeTextColor())
            gravity = Gravity.CENTER
        }
        val status = TextView(this).apply {
            text = "Ready to play audio clip"
            textSize = 13f
            setTextColor(ChatThemeColors.textSecondary(this@ChatAttachmentPreviewActivity))
            setPadding(0, dp(8), 0, dp(18))
            gravity = Gravity.CENTER
        }
        val playBtn = Button(this).apply {
            text = "Play Audio"
            minWidth = dp(120)
            minHeight = dp(48)
            isAllCaps = false
            backgroundTintList = ColorStateList.valueOf(accent)
            setTextColor(ChatThemeColors.onColor(accent))
        }
        container.addView(title)
        container.addView(status)
        container.addView(playBtn)
        content.addView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
            }
            mediaPlayer = mp
            mp.setOnCompletionListener {
                playBtn.text = "Play Again"
                status.text = "Playback finished (${mp.duration / 1000}s)"
            }
            playBtn.setOnClickListener {
                if (mp.isPlaying) {
                    mp.pause()
                    playBtn.text = "Resume Audio"
                    status.text = "Paused at ${mp.currentPosition / 1000}s / ${mp.duration / 1000}s"
                } else {
                    mp.start()
                    playBtn.text = "Pause Audio"
                    status.text = "Playing (${mp.duration / 1000}s)…"
                }
            }
        } catch (e: Exception) {
            showMessage("Audio codec or file could not be decoded: ${e.message}")
        }
    }

    private fun showHtmlOrSvgPreview(file: File, isSvg: Boolean) {
        val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val accent = ChatThemeColors.accent(this)
        var showingSource = false
        val toggleBtn = Button(this).apply {
            text = if (isSvg) "View SVG Source" else "View Source Code"
            minHeight = dp(48)
            isAllCaps = false
            backgroundTintList = ColorStateList.valueOf(accent)
            setTextColor(ChatThemeColors.onColor(accent))
        }
        val stage = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        wrapper.addView(toggleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        wrapper.addView(stage)
        content.addView(wrapper, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        fun renderWeb() {
            stage.removeAllViews()
            val baseRoot = (file.parentFile ?: filesDir).canonicalFile
            val wv = WebView(this).apply {
                settings.javaScriptEnabled = !isSvg
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.allowFileAccessFromFileURLs = false
                settings.allowUniversalAccessFromFileURLs = false
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.domStorageEnabled = false
                webViewClient = object : WebViewClient() {
                    private val safeStaticExts = setOf("css", "js", "mjs", "png", "jpg", "jpeg", "webp", "gif", "svg", "woff", "woff2", "ttf", "ico", "html", "htm")
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        val u = request?.url ?: return null
                        if (u.host == "appassets.jarvis.local" && u.scheme == "https") {
                            val rel = u.path?.trimStart('/') ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())
                            val target = runCatching { File(baseRoot, rel).canonicalFile }.getOrNull()
                            val ext = target?.extension?.lowercase().orEmpty()
                            val allowedTarget = target != null && target.isFile &&
                                (target == file.canonicalFile || ext in safeStaticExts) &&
                                target.path.startsWith(baseRoot.path + File.separator)
                            if (allowedTarget && target != null) {
                                return WebResourceResponse(
                                    PreviewMimeHelper.mimeFor(target),
                                    "utf-8",
                                    200,
                                    "OK",
                                    mapOf("Content-Security-Policy" to "default-src 'self' 'unsafe-inline' data: blob:; connect-src 'none'; form-action 'none';"),
                                    FileInputStream(target)
                                )
                            }
                            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())
                        }
                        // Block all external network fetches from HTML/SVG previews (D17).
                        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
                    }
                }
            }
            webView = wv
            if (isSvg) {
                val svgText = file.readText(Charsets.UTF_8)
                val htmlWrap = "<!doctype html><html><head><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data: blob:; style-src 'unsafe-inline';\"></head><body style='margin:0;display:flex;justify-content:center;align-items:center;min-height:100vh;'>$svgText</body></html>"
                wv.loadDataWithBaseURL("https://appassets.jarvis.local/", htmlWrap, "text/html", "utf-8", null)
            } else {
                wv.loadUrl("https://appassets.jarvis.local/${file.name}")
            }
            stage.addView(wv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        fun renderSource() {
            stage.removeAllViews()
            webView?.destroy()
            webView = null
            val raw = file.readText(Charsets.UTF_8).take(120_000)
            val tv = TextView(this).apply {
                text = highlightCode(raw, file.extension.lowercase())
                setTextIsSelectable(true)
                setTextColor(resolveThemeTextColor())
                textSize = 13f
                typeface = Typeface.MONOSPACE
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            stage.addView(ScrollView(this).apply { addView(tv) })
        }

        renderWeb()
        toggleBtn.setOnClickListener {
            showingSource = !showingSource
            if (showingSource) {
                toggleBtn.text = "Live Preview"
                renderSource()
            } else {
                toggleBtn.text = if (isSvg) "View SVG Source" else "View Source Code"
                renderWeb()
            }
        }
    }

    private fun show3DModelReport(file: File) {
        showMessage("Inspecting 3D model geometry & animations…")
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { GlbAssetInspector.inspect(file).format() }
            content.removeAllViews()
            val body = TextView(this@ChatAttachmentPreviewActivity).apply {
                this.text = text
                setTextIsSelectable(true)
                setTextColor(resolveThemeTextColor())
                textSize = 13.5f
                typeface = Typeface.MONOSPACE
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            content.addView(ScrollView(this@ChatAttachmentPreviewActivity).apply { addView(body) })
        }
    }

    private fun showSpreadsheetGrid(file: File, name: String, mime: String) {
        showMessage("Rendering table preview…")
        lifecycleScope.launch {
            val rowsResult = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = file.readBytes()
                    val doc = DocumentExtractor().extract(com.jarvis.assistant.tools.files.FileSource(name, mime, bytes))
                    doc.tables.firstOrNull()?.rows ?: emptyList()
                }
            }
            val rows = rowsResult.getOrDefault(emptyList())
            if (rows.isNotEmpty()) {
                val book = withContext(Dispatchers.IO) {
                    runCatching {
                        XlsxGridRenderer.renderPlain(
                            listOf(PreviewSheet(name.substringBeforeLast('.').ifBlank { "Sheet1" }, rows)),
                            gridAsset("xlsx_grid/grid.js"), gridAsset("xlsx_grid/grid.css")
                        )
                    }.getOrNull()
                }
                if (book != null && !isDestroyed) {
                    presentGrid(book)
                    return@launch
                }
            }
            if (rows.isEmpty()) {
                showCodeOrMarkdownPreview(file)
                return@launch
            }
            content.removeAllViews()
            val accent = ChatThemeColors.accent(this@ChatAttachmentPreviewActivity)
            val primaryText = resolveThemeTextColor()
            val headerBg = ColorUtils.setAlphaComponent(accent, 44)
            val zebraBg = ColorUtils.setAlphaComponent(accent, 14)

            val table = TableLayout(this@ChatAttachmentPreviewActivity).apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            rows.take(250).forEachIndexed { rIdx, rCells ->
                val tr = TableRow(this@ChatAttachmentPreviewActivity)
                if (rIdx == 0) tr.setBackgroundColor(headerBg) else if (rIdx % 2 == 0) tr.setBackgroundColor(zebraBg)
                rCells.take(20).forEach { cell ->
                    tr.addView(TextView(this@ChatAttachmentPreviewActivity).apply {
                        text = cell
                        setTextColor(if (rIdx == 0) accent else primaryText)
                        textSize = 13f
                        typeface = if (rIdx == 0) com.jarvis.assistant.util.JarvisFonts.bold else Typeface.DEFAULT
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        setTextIsSelectable(true)
                    })
                }
                table.addView(tr)
            }
            val hScroll = HorizontalScrollView(this@ChatAttachmentPreviewActivity).apply { addView(table) }
            val vScroll = ScrollView(this@ChatAttachmentPreviewActivity).apply { addView(hScroll) }
            content.addView(vScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    private fun showCodeOrMarkdownPreview(file: File) {
        showMessage("Loading file preview…")
        lifecycleScope.launch {
            val preview = runCatching {
                withContext(Dispatchers.IO) {
                    val limitBytes = 256 * 1024
                    val bytes = file.inputStream().use { input ->
                        val buf = ByteArray(limitBytes)
                        val read = input.read(buf)
                        if (read <= 0) ByteArray(0) else buf.copyOf(read)
                    }
                    val text = String(bytes, Charsets.UTF_8)
                    if (file.length() > limitBytes) {
                        text + "\n\n— Preview truncated at 256 KB (${com.jarvis.assistant.artifacts.ChatFileArtifact.formatByteCount(file.length())} total). Tap Download to open full file. —"
                    } else text
                }
            }
            preview.onSuccess { raw ->
                content.removeAllViews()
                val ext = file.extension.lowercase()
                val highlighted = if (raw.isBlank()) "(Empty file)" else highlightCode(raw, ext)
                val body = TextView(this@ChatAttachmentPreviewActivity).apply {
                    text = highlighted
                    setTextIsSelectable(true)
                    setTextColor(resolveThemeTextColor())
                    textSize = 13.5f
                    typeface = if (ext in listOf("md", "markdown", "txt")) Typeface.DEFAULT else Typeface.MONOSPACE
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                }
                val scroll = ScrollView(this@ChatAttachmentPreviewActivity).apply { addView(body) }
                content.addView(scroll, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ))
            }.onFailure { error ->
                showMessage(error.message ?: "JARVIS couldn't read this file.")
            }
        }
    }

    private fun highlightCode(source: String, ext: String): CharSequence {
        val sb = SpannableStringBuilder(source)
        val accent = ChatThemeColors.accent(this)
        val success = ThemeManager.getThemeSuccessColor()
        val muted = ChatThemeColors.textSecondary(this)

        if (ext in listOf("md", "markdown")) {
            Regex("""(?m)^#{1,4}\s+.+$""").findAll(source).forEach { m ->
                sb.setSpan(ForegroundColorSpan(accent), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return sb
        }

        // Comments
        Regex("""(?m)(//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/)""").findAll(source).forEach { m ->
            sb.setSpan(ForegroundColorSpan(muted), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.ITALIC), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // Quoted strings / keys
        Regex("""("([^"\\]|\\.)*"|'([^'\\]|\\.)*')""").findAll(source).forEach { m ->
            sb.setSpan(ForegroundColorSpan(success), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // Language keywords
        Regex("""\b(fun|val|var|class|object|interface|enum|return|if|else|when|for|while|import|package|const|let|export|async|await|function|def|true|false|null|public|private|override|suspend|data)\b""").findAll(source).forEach { m ->
            sb.setSpan(ForegroundColorSpan(accent), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun showOfficeText(file: File, name: String, mime: String) {
        showMessage("Preparing preview…")
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    DocumentAnalysisClient.previewOfficeText(file.absolutePath, name, mime)
                }
            }
            result.onSuccess { text ->
                content.removeAllViews()
                val body = TextView(this@ChatAttachmentPreviewActivity).apply {
                    setText(text)
                    setTextIsSelectable(true)
                    setTextColor(resolveThemeTextColor())
                    textSize = 14f
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                }
                val scroll = ScrollView(this@ChatAttachmentPreviewActivity).apply { addView(body) }
                content.addView(scroll, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ))
            }.onFailure { error ->
                showMessage(error.message ?: "JARVIS couldn't preview this document.")
            }
        }
    }

    private fun buildTable(rows: List<List<String>>): View {
        val accent = ChatThemeColors.accent(this)
        val primaryText = resolveThemeTextColor()
        val headerBg = ColorUtils.setAlphaComponent(accent, 44)
        val zebraBg = ColorUtils.setAlphaComponent(accent, 14)
        val table = TableLayout(this).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        rows.forEachIndexed { rIdx, rCells ->
            val tr = TableRow(this)
            if (rIdx == 0) tr.setBackgroundColor(headerBg) else if (rIdx % 2 == 0) tr.setBackgroundColor(zebraBg)
            rCells.forEach { cell ->
                tr.addView(TextView(this).apply {
                    text = cell
                    setTextColor(if (rIdx == 0) accent else primaryText)
                    textSize = 13f
                    typeface = if (rIdx == 0) com.jarvis.assistant.util.JarvisFonts.bold else Typeface.DEFAULT
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    setTextIsSelectable(true)
                })
            }
            table.addView(tr)
        }
        val hScroll = HorizontalScrollView(this).apply { addView(table) }
        return ScrollView(this).apply { addView(hScroll) }
    }

    /** Shows a workbook page built by [XlsxGridRenderer]: a real Excel-style sheet with tabs, formula bar and zoom. */
    private fun presentGrid(book: XlsxGridRenderer.Book) {
        content.removeAllViews()
        pageControls.visibility = View.GONE
        val tail = if (book.truncated) " • FIRST ${XlsxGridRenderer.MAX_ROWS} ROWS" else ""
        findViewById<TextView>(R.id.tvPreviewSubtitle).text = (if (book.sheetCount == 1) "1 SHEET" else "${book.sheetCount} SHEETS") + tail
        val view = WebView(this).apply {
            setBackgroundColor(android.graphics.Color.WHITE)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.textZoom = 100
            // D114: Enable pinch-to-zoom for readability on small screens.
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val url = request?.url ?: return null
                    if (url.scheme == "data") return null
                    return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())
                }
            }
        }
        webView?.destroy()
        webView = view
        content.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.loadDataWithBaseURL(PPTX_ORIGIN, book.html, "text/html", "utf-8", null)
    }

    private fun gridAsset(path: String): String = assets.open(path).bufferedReader().use { it.readText() }

    /** .xlsx and .xls: every sheet, with tabs along the top. */
    private fun showSheets(file: File, ext: String, name: String, mime: String) {
        showMessage("Rendering spreadsheet preview…")
        lifecycleScope.launch {
            val book = withContext(Dispatchers.IO) {
                runCatching {
                    val script = gridAsset("xlsx_grid/grid.js")
                    val style = gridAsset("xlsx_grid/grid.css")
                    if (ext == "xls") XlsxGridRenderer.renderPlain(OfficePreviewKit.readXls(file), script, style)
                    else XlsxGridRenderer.render(file, script, style)
                }.getOrNull()
            }
            if (book != null && !isDestroyed) {
                presentGrid(book)
                return@launch
            }
            val sheets = withContext(Dispatchers.IO) {
                runCatching {
                    if (ext == "xls") OfficePreviewKit.readXls(file) else OfficePreviewKit.readXlsx(file)
                }.getOrNull().orEmpty().filter { sh -> sh.rows.any { r -> r.any { c -> c.isNotBlank() } } }
            }
            if (sheets.isEmpty()) {
                if (ext == "xlsx") showSpreadsheetGrid(file, name, mime)
                else showMessage("JARVIS couldn't read this .xls spreadsheet. It may be password protected or damaged.")
                return@launch
            }
            content.removeAllViews()
            pageControls.visibility = View.GONE
            val accent = ChatThemeColors.accent(this@ChatAttachmentPreviewActivity)
            val root = LinearLayout(this@ChatAttachmentPreviewActivity).apply { orientation = LinearLayout.VERTICAL }
            val tabs = LinearLayout(this@ChatAttachmentPreviewActivity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
            val tableHolder = FrameLayout(this@ChatAttachmentPreviewActivity)
            val tabViews = ArrayList<TextView>()
            fun select(i: Int) {
                tabViews.forEachIndexed { idx, tv ->
                    tv.setTextColor(if (idx == i) ChatThemeColors.onColor(accent) else resolveThemeTextColor())
                    tv.background = ChatThemeColors.pillDrawable(this@ChatAttachmentPreviewActivity, if (idx == i) accent else ColorUtils.setAlphaComponent(accent, 30), if (idx == i) accent else ColorUtils.setAlphaComponent(accent, 30), 18f)
                }
                tableHolder.removeAllViews()
                tableHolder.addView(buildTable(sheets[i].rows.take(600).map { it.take(40) }), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            sheets.forEachIndexed { i, sh ->
                val tv = TextView(this@ChatAttachmentPreviewActivity).apply {
                    text = sh.name
                    textSize = 13f
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    setOnClickListener { select(i) }
                }
                tabViews += tv
                tabs.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            if (sheets.size > 1) root.addView(HorizontalScrollView(this@ChatAttachmentPreviewActivity).apply { addView(tabs) })
            root.addView(tableHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            content.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            select(0)
        }
    }

    /** .pptx: every slide drawn as designed, with its transitions and animations. */
    private fun showDeck(file: File, name: String, mime: String) {
        showMessage("Rendering slides…")
        val background = ChatThemeColors.opaqueThemeBase(this)
        val accent = ChatThemeColors.accent(this)
        val colors = PptxViewerColors(
            cssColor(background), cssColor(resolveThemeTextColor()), cssColor(accent), cssColor(ChatThemeColors.onColor(accent))
        )
        lifecycleScope.launch {
            val deck = withContext(Dispatchers.IO) {
                runCatching {
                    fun asset(path: String) = assets.open(path).bufferedReader().use { it.readText() }
                    PptxHtmlRenderer.render(file, colors, asset("pptx_player/player.js"), asset("pptx_player/player.css")) { part ->
                        PPTX_ORIGIN + "media/" + Uri.encode(part, "/")
                    }
                }
            }.getOrNull()
            if (deck == null) {
                showSlides(file, "pptx", name, mime)
                return@launch
            }
            val media = withContext(Dispatchers.IO) { runCatching { ZipFile(file) }.getOrNull() }
            if (media == null || isDestroyed) {
                media?.close()
                return@launch
            }
            deckMedia = media
            content.removeAllViews()
            pageControls.visibility = View.GONE
            findViewById<TextView>(R.id.tvPreviewSubtitle).text = "${deck.slideCount} SLIDES"
            val view = WebView(this@ChatAttachmentPreviewActivity).apply {
                setBackgroundColor(background)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.textZoom = 100
                // D114: Enable pinch-to-zoom on slide decks.
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.minimumFontSize = 1
                settings.minimumLogicalFontSize = 1
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        if (request?.url?.path == "/__rotate") toggleOrientation()
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        val url = request?.url ?: return null
                        if (url.scheme == "data") return null
                        val path = url.path.orEmpty()
                        if (url.host == "appassets.jarvis.local" && path == "/assets/three.min.js") {
                            val stream = runCatching { assets.open("three.min.js") }.getOrNull()
                            if (stream != null) return WebResourceResponse("application/javascript", "utf-8", stream)
                        }
                        val part = path.removePrefix("/media/")
                        val entry = if (url.host == "appassets.jarvis.local" && part.startsWith("ppt/media/")) media.getEntry(part) else null
                        // The deck is self-contained, so every other request is refused.
                        return if (entry == null) WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())
                        else WebResourceResponse(PreviewMimeHelper.mimeFor(File(part)), null, media.getInputStream(entry))
                    }
                }
            }
            webView = view
            content.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.loadDataWithBaseURL(PPTX_ORIGIN, deck.html, "text/html", "utf-8", null)
        }
    }

    private fun toggleOrientation() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun cssColor(color: Int): String = String.format(java.util.Locale.US, "#%06x", color and 0xFFFFFF)

    /** Legacy .ppt, and any .pptx that cannot be drawn: one card per slide with its text and pictures. */
    private fun showSlides(file: File, ext: String, name: String, mime: String) {
        showMessage("Rendering slides…")
        lifecycleScope.launch {
            val slides = withContext(Dispatchers.IO) {
                runCatching { if (ext == "ppt") OfficePreviewKit.readPpt(file) else OfficePreviewKit.readPptx(file) }.getOrNull().orEmpty()
                    .filter { it.title.isNotBlank() || it.lines.isNotEmpty() || it.images.isNotEmpty() }
            }
            if (slides.isEmpty()) {
                if (ext == "pptx") showOfficeText(file, name, mime)
                else showMessage("JARVIS couldn't read any slides in this .ppt file. It may be password protected or damaged.")
                return@launch
            }
            var index = 0
            val activeBitmaps = ArrayList<android.graphics.Bitmap>()
            fun render() {
                // D65: Recycle previous slide bitmaps before allocating new ones to prevent OOM.
                content.removeAllViews()
                activeBitmaps.forEach { if (!it.isRecycled) it.recycle() }
                activeBitmaps.clear()
                val s = slides[index]
                val accent = ChatThemeColors.accent(this@ChatAttachmentPreviewActivity)
                val card = LinearLayout(this@ChatAttachmentPreviewActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(22), dp(20), dp(22))
                    background = ChatThemeColors.cardDrawable(this@ChatAttachmentPreviewActivity, ColorUtils.setAlphaComponent(accent, 20), ColorUtils.setAlphaComponent(accent, 90), 18f)
                }
                if (s.title.isNotBlank()) card.addView(TextView(this@ChatAttachmentPreviewActivity).apply {
                    text = s.title
                    textSize = 22f
                    typeface = com.jarvis.assistant.util.JarvisFonts.bold
                    setTextColor(resolveThemeTextColor())
                    setTextIsSelectable(true)
                    setPadding(0, 0, 0, dp(12))
                })
                s.lines.forEach { line ->
                    card.addView(TextView(this@ChatAttachmentPreviewActivity).apply {
                        text = "•  $line"
                        textSize = 15f
                        setTextColor(resolveThemeTextColor())
                        setTextIsSelectable(true)
                        setPadding(0, dp(3), 0, dp(3))
                    })
                }
                s.images.forEach { data ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 1600) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    if (bmp != null) {
                        activeBitmaps.add(bmp)
                        card.addView(ImageView(this@ChatAttachmentPreviewActivity).apply {
                            setImageBitmap(bmp)
                            adjustViewBounds = true
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setPadding(0, dp(12), 0, 0)
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    }
                }
                val scroll = ScrollView(this@ChatAttachmentPreviewActivity).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); addView(card) }
                content.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                pageLabel.text = "Slide ${index + 1}/${slides.size}"
                previousButton.isEnabled = index > 0
                nextButton.isEnabled = index < slides.size - 1
            }
            pageControls.visibility = View.VISIBLE
            previousButton.setOnClickListener { if (index > 0) { index--; render() } }
            nextButton.setOnClickListener { if (index < slides.size - 1) { index++; render() } }
            render()
        }
    }

    private fun showMessage(message: String) {
        content.removeAllViews()
        pageControls.visibility = View.GONE
        val label = TextView(this).apply {
            text = message
            setTextColor(resolveThemeTextColor())
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        content.addView(label, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun resolveThemeTextColor(): Int {
        val value = TypedValue()
        theme.resolveAttribute(R.attr.themeTextPrimary, value, true)
        return if (value.resourceId != 0) getColor(value.resourceId) else value.data
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onPause() {
        videoView?.pause()
        if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        videoView?.stopPlayback()
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        webView?.destroy()
        webView = null
        deckMedia?.close()
        deckMedia = null
        pdfRenderer?.close()
        pdfDescriptor?.close()
        currentPdfBitmap?.recycle()
        currentPdfBitmap = null
        super.onDestroy()
    }
}
