package com.jarvis.assistant.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.tools.browser.BrowserConsoleEvent
import com.jarvis.assistant.tools.browser.BrowserNetworkEvent
import com.jarvis.assistant.tools.browser.BrowserPolicy
import com.jarvis.assistant.tools.browser.BrowserViewport
import com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser
import com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider
import com.jarvis.assistant.tools.browser.UniversalChromiumEngine
import com.jarvis.assistant.tools.browser.WorkspaceBrowserRules
import com.jarvis.assistant.tools.web.InjectionScanner
import com.jarvis.assistant.tools.web.UntrustedContent
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.StudioUiTheme
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * JARVIS In-App Browser enforcing exact JARVIS WorkSpace browser rules & security parity
 * (`WorkspaceBrowserRules`) layered cleanly with [UniversalChromiumEngine] and [BrowserPolicy].
 *
 * Preserved WorkSpace rules:
 * - Chrome-reduced User-Agent + Sec-CH-UA client hints + empty X-Requested-With allowlist
 * - Strict `isGoogleSignInUrl` guard (no JS injection / automation on Google sign-in pages)
 * - Exact loopback-only dev-preview TLS handling + per-host+cert user-confirmed LAN TLS errors
 * - Strict cancel for public SSL errors (never bypasses TLS checks)
 * - Gesture-only user-confirmed external app launches (`tel:`, `market:`, etc.)
 * - Desktop subdomain rewrites (`m.youtube.com`, `m.facebook.com`, `mobile.twitter.com`, `m.wikipedia.org`)
 * - Subresource tracker/media/font/image blocking (`ResourceBlocker` parity)
 * - Safe `onRenderProcessGone` crash recovery, `onShowFileChooser`, `onCreateWindow` gesture guard,
 *   safe JS alert/confirm/prompt/beforeUnload dialogs, and user-confirmed downloads
 * - Prompt-injection defense wrapping extracted page text via [UntrustedContent]
 * - 100% theme-synchronized via [ThemeManager] and [ChatThemeColors] (zero static hex colors)
 */
class ChromiumBrowserActivity : AppCompatActivity(), UniversalBrowserContextProvider.BrowserHost {

    private lateinit var engine: UniversalChromiumEngine
    private lateinit var backdrop: GlassBackdropView
    private lateinit var rootFrame: FrameLayout
    private lateinit var webCard: FrameLayout
    private lateinit var webView: WebView
    private lateinit var etUrl: EditText
    private lateinit var btnBack: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var btnReloadStop: ImageButton
    private lateinit var progressBar: ProgressBar
    private lateinit var errorBanner: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var tvProfileChip: TextView
    private lateinit var tvTabCount: TextView
    private lateinit var tvViewportChip: TextView
    private lateinit var tvBlockChip: TextView
    private lateinit var inspectorContainer: LinearLayout
    private lateinit var tvInspectorOutput: TextView
    private lateinit var etQuickJs: EditText

    private var activeTabId: String? = null
    private var activeProfile: String = "default"
    private var activeViewport: BrowserViewport = BrowserViewport.MOBILE
    private var blockMask: Int = 0
    private var isPageLoading: Boolean = false
    private var inspectorTab = 0 // 0=Console, 1=Network, 2=DOM/PageText
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private val acceptedLanCerts = HashSet<String>()

    private val localConsole = ArrayList<BrowserConsoleEvent>()
    private val localNetwork = ArrayList<BrowserNetworkEvent>()

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFileCallback
        pendingFileCallback = null
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        callback?.onReceiveValue(uris)
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        engine = UniversalChromiumEngine.get(this)
        activeTabId = savedInstanceState?.getString(STATE_TAB_ID) ?: intent.getStringExtra(EXTRA_TAB_ID)
        activeProfile = savedInstanceState?.getString(STATE_PROFILE)
            ?: intent.getStringExtra(EXTRA_PROFILE)?.takeIf { it.isNotBlank() }
            ?: "default"
        blockMask = savedInstanceState?.getInt(STATE_BLOCK_MASK, 0) ?: 0
        val initialUrl = savedInstanceState?.getString(STATE_URL)?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }
            ?: engine.sessionStore.getTab(activeTabId)?.url
            ?: "https://www.google.com"

        val c = StudioUiTheme.colors(this)
        val accent = c.accent
        val secondary = c.secondary
        val border = ChatThemeColors.cardBorder(this)

        rootFrame = FrameLayout(this)
        backdrop = GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(backdrop)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(column) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(sys.bottom, ime.bottom)
            v.setPadding(dp(8f), sys.top + dp(6f), dp(8f), bottom + dp(6f))
            insets
        }

        // Top Navigation & Address Bar (Back, Forward, URL, Reload/Stop, Close)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ChatThemeColors.cardDrawable(this@ChromiumBrowserActivity, c.cardBg, border, 18f, 1f)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }

        btnBack = navIcon(R.drawable.ic_kyraa_back, "Back", c.textPrimary) {
            if (::webView.isInitialized && webView.canGoBack()) {
                hideError()
                webView.goBack()
            } else finish()
        }
        btnForward = navIcon(R.drawable.ic_arrow_right, "Forward", c.textPrimary) {
            if (::webView.isInitialized && webView.canGoForward()) {
                hideError()
                webView.goForward()
            }
        }
        btnForward.alpha = 0.4f
        btnForward.isEnabled = false

        etUrl = EditText(this).apply {
            setText(initialUrl)
            hint = "Search or enter URL"
            setHintTextColor(c.textSecondary)
            setTextColor(c.textPrimary)
            textSize = 13.5f
            isSingleLine = true
            typeface = JarvisFonts.regular
            imeOptions = EditorInfo.IME_ACTION_GO
            background = null
            setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH) {
                    navigateTo(text.toString())
                    true
                } else false
            }
        }

        btnReloadStop = navIcon(R.drawable.ic_dyn_refresh, "Reload", accent) {
            if (isPageLoading) {
                webView.stopLoading()
                isPageLoading = false
                syncNavControls()
            } else {
                hideError()
                val cur = webView.url
                if (!cur.isNullOrBlank()) webView.reload() else navigateTo(etUrl.text.toString())
            }
        }

        val btnClose = navIcon(R.drawable.ic_close, "Close browser", c.textSecondary) { finish() }

        topBar.addView(btnBack, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        topBar.addView(btnForward, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        topBar.addView(etUrl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(btnReloadStop, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        topBar.addView(btnClose, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        column.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Loading Progress Bar
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(border, 80))
        }
        column.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3f)).apply {
            topMargin = dp(2f)
        })

        // Connection / Error Banner
        errorBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            val errCol = ChatThemeColors.error(this@ChromiumBrowserActivity)
            background = ChatThemeColors.cardDrawable(
                this@ChromiumBrowserActivity,
                ColorUtils.setAlphaComponent(errCol, 30),
                errCol,
                14f,
                1f
            )
            setPadding(dp(12f), dp(8f), dp(10f), dp(8f))
        }
        errorText = TextView(this).apply {
            textSize = 12f
            setTextColor(c.textPrimary)
            typeface = JarvisFonts.medium
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val btnRetry = TextView(this).apply {
            text = "Retry"
            textSize = 12f
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            minHeight = dp(38f)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setTextColor(ChatThemeColors.onColor(accent))
            background = ChatThemeColors.pillDrawable(this@ChromiumBrowserActivity, accent, accent, 16f)
            setOnClickListener {
                hideError()
                navigateTo(etUrl.text.toString())
            }
        }
        errorBanner.addView(errorText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8f)
        })
        errorBanner.addView(btnRetry)
        column.addView(errorBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
        })

        // Compact Scrollable Utility Strip
        val stripScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }
        tvTabCount = pillChip("Tabs (1)", secondary, c.cardBg) { openTabSwitcher() }
        tvProfileChip = pillChip("Profile: $activeProfile", accent, c.cardBg) { pickProfile() }
        tvViewportChip = pillChip("Mobile", c.textPrimary, c.cardBg) { cycleViewport() }
        tvBlockChip = pillChip(blockChipLabel(), c.textSecondary, c.cardBg) { toggleTrackerBlock() }
        val btnShot = pillChip("Capture", secondary, c.cardBg) { captureViewportPng() }
        val btnInspector = pillChip("Inspector", accent, ColorUtils.setAlphaComponent(accent, 34)) {
            inspectorContainer.visibility =
                if (inspectorContainer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            refreshInspectorText()
        }
        listOf(tvTabCount, tvProfileChip, tvViewportChip, tvBlockChip, btnShot, btnInspector).forEach { chip ->
            strip.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)).apply {
                marginEnd = dp(6f)
            })
        }
        stripScroll.addView(strip)
        column.addView(stripScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Main Chromium WebView Card
        webCard = FrameLayout(this).apply {
            background = ChatThemeColors.cardDrawable(this@ChromiumBrowserActivity, c.bg, border, 16f, 1f)
            setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
        }
        column.addView(webCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Collapsible Bottom Inspector Drawer (Console / Network / DOM + Untrusted AI Text Read)
        inspectorContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = ChatThemeColors.cardDrawable(this@ChromiumBrowserActivity, c.cardBg, border, 16f, 1f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabsRow.addView(pillChip("Console", accent, c.bg) { inspectorTab = 0; refreshInspectorText() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)).apply { marginEnd = dp(6f) })
        tabsRow.addView(pillChip("Network", secondary, c.bg) { inspectorTab = 1; refreshInspectorText() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)).apply { marginEnd = dp(6f) })
        tabsRow.addView(pillChip("Read Page", c.textPrimary, c.bg) { inspectorTab = 2; inspectLiveDom() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)))
        inspectorContainer.addView(tabsRow)

        val jsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }
        etQuickJs = EditText(this).apply {
            hint = "Eval JS (blocked on sign-in pages)"
            setHintTextColor(c.textSecondary)
            setTextColor(c.textPrimary)
            textSize = 12f
            isSingleLine = true
            background = ChatThemeColors.cardDrawable(this@ChromiumBrowserActivity, c.bg, border, 10f, 1f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }
        jsRow.addView(etQuickJs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) })
        jsRow.addView(pillChip("Run JS", accent, c.bg) { runQuickJs() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)))
        inspectorContainer.addView(jsRow)

        val scroll = ScrollView(this)
        tvInspectorOutput = TextView(this).apply {
            textSize = 11.5f
            typeface = JarvisFonts.mono
            setTextColor(c.textPrimary)
            setTextIsSelectable(true)
        }
        scroll.addView(tvInspectorOutput)
        inspectorContainer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160f)))

        column.addView(inspectorContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
        })

        rootFrame.addView(column)
        setContentView(rootFrame)

        attachNewWebView()
        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
            syncNavControls()
        } else {
            navigateTo(initialUrl)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun attachNewWebView() {
        webCard.removeAllViews()
        webView = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_DEFAULT
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = false
                blockNetworkImage = (blockMask and WorkspaceBrowserRules.BLOCK_IMAGES) != 0
                WorkspaceBrowserRules.applyIdentity(this, this@ChromiumBrowserActivity, activeViewport == BrowserViewport.DESKTOP)
            }
            CookieManager.getInstance().setAcceptCookie(engine.sessionStore.getOrCreateProfile(activeProfile).persistCookies)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            setDownloadListener(DownloadListener { url, _, contentDisposition, mimeType, _ ->
                if (url.isNullOrBlank()) return@DownloadListener
                StudioUiTheme.confirm(
                    this@ChromiumBrowserActivity,
                    "DOWNLOAD",
                    "Open Download Externally?",
                    "The page wants to download a file (${mimeType ?: "unknown"}).\n\n${contentDisposition?.take(120) ?: url.take(200)}",
                    "Open",
                    destructive = false
                ) {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }.onFailure {
                        Toast.makeText(this@ChromiumBrowserActivity, "No app available to handle download.", Toast.LENGTH_SHORT).show()
                    }
                }
            })

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    isPageLoading = newProgress < 100
                    progressBar.visibility = if (isPageLoading) View.VISIBLE else View.GONE
                    progressBar.progress = newProgress.coerceIn(0, 100)
                    syncNavControls()
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        activeTabId?.let { id ->
                            engine.sessionStore.openOrUpdateTab(id, view?.url ?: etUrl.text.toString(), title, activeProfile, activeViewport)
                        }
                    }
                }

                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                    // WorkSpace parity: popups without explicit user gesture are blocked.
                    if (!isUserGesture) return false
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val popupUrl = view?.hitTestResult?.extra ?: return false
                    if (popupUrl.startsWith("http://", true) || popupUrl.startsWith("https://", true)) {
                        navigateTo(popupUrl)
                        transport.webView = null
                        return false
                    }
                    return false
                }

                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    if (result == null || isFinishing) return false
                    StudioUiTheme.confirm(
                        this@ChromiumBrowserActivity,
                        url?.let { Uri.parse(it).host } ?: "PAGE ALERT",
                        "Page Message",
                        message.orEmpty().take(500),
                        "OK",
                        destructive = false
                    ) { result.confirm() }
                    return true
                }

                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    if (result == null || isFinishing) return false
                    androidx.appcompat.app.AlertDialog.Builder(this@ChromiumBrowserActivity)
                        .setTitle(url?.let { Uri.parse(it).host } ?: "Confirm")
                        .setMessage(message.orEmpty().take(500))
                        .setPositiveButton("OK") { _, _ -> result.confirm() }
                        .setNegativeButton("Cancel") { _, _ -> result.cancel() }
                        .setOnCancelListener { result.cancel() }
                        .show()
                    return true
                }

                override fun onJsPrompt(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    defaultValue: String?,
                    result: JsPromptResult?
                ): Boolean {
                    if (result == null || isFinishing) return false
                    val input = EditText(this@ChromiumBrowserActivity).apply { setText(defaultValue.orEmpty()) }
                    androidx.appcompat.app.AlertDialog.Builder(this@ChromiumBrowserActivity)
                        .setTitle(url?.let { Uri.parse(it).host } ?: "Prompt")
                        .setMessage(message.orEmpty().take(500))
                        .setView(input)
                        .setPositiveButton("OK") { _, _ -> result.confirm(input.text?.toString().orEmpty()) }
                        .setNegativeButton("Cancel") { _, _ -> result.cancel() }
                        .setOnCancelListener { result.cancel() }
                        .show()
                    return true
                }

                override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    if (result == null || isFinishing) return false
                    androidx.appcompat.app.AlertDialog.Builder(this@ChromiumBrowserActivity)
                        .setTitle("Leave Page?")
                        .setMessage(message?.ifBlank { "Changes you made may not be saved." } ?: "Leave this page?")
                        .setPositiveButton("Leave") { _, _ -> result.confirm() }
                        .setNegativeButton("Stay") { _, _ -> result.cancel() }
                        .setOnCancelListener { result.cancel() }
                        .show()
                    return true
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    if (filePathCallback == null) return false
                    pendingFileCallback?.onReceiveValue(null)
                    pendingFileCallback = filePathCallback
                    return runCatching {
                        val chooserIntent = fileChooserParams?.createIntent()
                            ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "*/*"
                            }
                        fileChooserLauncher.launch(chooserIntent)
                        true
                    }.getOrElse {
                        pendingFileCallback = null
                        filePathCallback.onReceiveValue(null)
                        false
                    }
                }

                override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                    localConsole += BrowserConsoleEvent(
                        msg.messageLevel().name,
                        msg.message(),
                        msg.sourceId().orEmpty(),
                        msg.lineNumber()
                    )
                    if (localConsole.size > 100) localConsole.removeAt(0)
                    refreshInspectorText()
                    return super.onConsoleMessage(msg)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    if (blockMask == 0 || request == null) return null
                    return WorkspaceBrowserRules.interceptSubresource(blockMask, request)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    val target = uri.toString()

                    if (scheme == "http" || scheme == "https") {
                        return try {
                            BrowserPolicy.validateUrl(target, allowLocalPreview = true)
                            if (activeViewport == BrowserViewport.DESKTOP) {
                                WorkspaceBrowserRules.desktopHostRewrite(target)?.let { rewritten ->
                                    etUrl.setText(rewritten)
                                    view?.loadUrl(rewritten)
                                    return true
                                }
                            }
                            val sensitive = BrowserPolicy.sensitiveActionReason(target)
                            if (sensitive != null) {
                                Toast.makeText(this@ChromiumBrowserActivity, "Sensitive workflow detected: review carefully", Toast.LENGTH_LONG).show()
                            }
                            false
                        } catch (ex: Exception) {
                            localConsole += BrowserConsoleEvent("WARNING", "Blocked unsafe URL: $target (${ex.message})")
                            refreshInspectorText()
                            showError("Blocked unsafe URL: ${ex.message}")
                            true
                        }
                    }

                    // WorkSpace exact rule: file:// blocked; external apps only on main frame + user gesture + confirmation.
                    if (scheme == "file" || scheme == "javascript" || scheme == "content") {
                        localConsole += BrowserConsoleEvent("WARNING", "Blocked restricted scheme: $scheme")
                        return true
                    }
                    if (!WorkspaceBrowserRules.isAllowedExternalAppLaunch(
                            isMainFrame = request.isForMainFrame,
                            hasGesture = request.hasGesture(),
                            isRedirect = request.isRedirect
                        )
                    ) {
                        return true
                    }
                    StudioUiTheme.confirm(
                        this@ChromiumBrowserActivity,
                        "EXTERNAL APP",
                        "Open in Another App?",
                        "This page wants to open:\n${target.take(260)}",
                        "Open",
                        destructive = false
                    ) {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure {
                            Toast.makeText(this@ChromiumBrowserActivity, "No app available for this link.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return true
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    hideError()
                    isPageLoading = true
                    if (!url.isNullOrBlank() && url != "about:blank") {
                        etUrl.setText(url)
                        UniversalBrowserContextProvider.updateNavigation(
                            url = url,
                            title = view?.title.orEmpty(),
                            isLoading = true,
                            tabId = activeTabId,
                            profile = activeProfile,
                            canGoBack = view?.canGoBack() ?: false,
                            canGoForward = view?.canGoForward() ?: false
                        )
                    }
                    syncNavControls()
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    val reqUrl = request?.url?.toString().orEmpty()
                    val desc = error?.description?.toString()?.ifBlank { "Network error" } ?: "Network error"
                    localNetwork += BrowserNetworkEvent(request?.method ?: "GET", reqUrl, error?.errorCode, false, desc)
                    if (request?.isForMainFrame == true) {
                        isPageLoading = false
                        showError(desc)
                        syncNavControls()
                    }
                    refreshInspectorText()
                }

                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    val status = errorResponse?.statusCode ?: 0
                    val reason = errorResponse?.reasonPhrase.orEmpty()
                    localNetwork += BrowserNetworkEvent(
                        request?.method ?: "GET",
                        request?.url?.toString().orEmpty(),
                        status,
                        false,
                        reason
                    )
                    if (request?.isForMainFrame == true && status >= 400) {
                        isPageLoading = false
                        showError("HTTP $status ${reason.ifBlank { "error" }}")
                        syncNavControls()
                    }
                    refreshInspectorText()
                }

                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    val reqUrl = error?.url ?: etUrl.text.toString()
                    // WorkSpace exact SSL rules:
                    // 1. Loopback only (exact host match, never URL substring) -> local dev previews allowed
                    if (WorkspaceBrowserRules.isLoopbackHost(reqUrl)) {
                        handler?.proceed()
                        return
                    }
                    // 2. Private LAN IPv4 -> ask user once per host + certificate fingerprint
                    if (WorkspaceBrowserRules.isLanIpv4Host(reqUrl) && handler != null) {
                        val host = WorkspaceBrowserRules.extractHost(reqUrl).orEmpty()
                        val certKey = "$host|${sslFingerprint(error)}"
                        if (certKey in acceptedLanCerts) {
                            handler.proceed()
                            return
                        }
                        androidx.appcompat.app.AlertDialog.Builder(this@ChromiumBrowserActivity)
                            .setTitle("Certificate Problem on $host")
                            .setMessage("This local network device presented an untrusted or expired certificate. Continue only if you trust it.")
                            .setPositiveButton("Continue") { _, _ ->
                                acceptedLanCerts.add(certKey)
                                handler.proceed()
                            }
                            .setNegativeButton("Cancel") { _, _ ->
                                handler.cancel()
                                showError("SSL certificate rejected for $host")
                            }
                            .setOnCancelListener { handler.cancel() }
                            .show()
                        return
                    }
                    // 3. Public hosts -> ALWAYS cancel strictly
                    handler?.cancel()
                    showError("SSL security error: untrusted certificate rejected.")
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    val msg = if (detail?.didCrash() == true) {
                        "Browser page crashed unexpectedly. Tap Retry to reload."
                    } else {
                        "Browser page was stopped to free memory. Tap Retry to reload."
                    }
                    isPageLoading = false
                    pendingFileCallback?.onReceiveValue(null)
                    pendingFileCallback = null
                    runCatching { view?.destroy() }
                    attachNewWebView()
                    showError(msg)
                    return true
                }

                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    isPageLoading = false
                    if (!finishedUrl.isNullOrBlank() && finishedUrl != "about:blank") {
                        etUrl.setText(finishedUrl)
                    }
                    val tab = engine.sessionStore.openOrUpdateTab(
                        tabId = activeTabId,
                        url = finishedUrl ?: etUrl.text.toString(),
                        title = view?.title.orEmpty(),
                        profile = activeProfile,
                        viewport = activeViewport
                    )
                    activeTabId = tab.id
                    tvTabCount.text = "Tabs (${engine.sessionStore.listTabs().size})"
                    localNetwork += BrowserNetworkEvent("GET", finishedUrl.orEmpty(), 200, true, "Loaded")
                    syncNavControls()
                    refreshInspectorText()
                    publishSharedBrowserContext(view, finishedUrl.orEmpty())
                }
            }
        }
        applyProfileToWebView()
        webCard.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun navigateTo(raw: String) {
        val formatted = WorkspaceBrowserRules.formatBrowserUrl(raw)
        if (formatted.isBlank()) return
        try {
            val checked = BrowserPolicy.validateUrl(formatted, allowLocalPreview = true).toString()
            val finalUrl = if (activeViewport == BrowserViewport.DESKTOP) {
                WorkspaceBrowserRules.desktopHostRewrite(checked) ?: checked
            } else checked

            val sensitive = BrowserPolicy.sensitiveActionReason(finalUrl)
            if (sensitive != null) {
                StudioUiTheme.confirm(
                    this,
                    "BROWSER GUARD",
                    "Confirm Sensitive Navigation",
                    "$sensitive\n\nTarget: $finalUrl",
                    "Open Page",
                    destructive = true
                ) {
                    hideError()
                    etUrl.setText(finalUrl)
                    webView.loadUrl(finalUrl)
                }
                return
            }
            hideError()
            etUrl.setText(finalUrl)
            webView.loadUrl(finalUrl)
        } catch (ex: Exception) {
            showError(ex.message ?: "Blocked or invalid URL")
            Toast.makeText(this, ex.message ?: "Blocked/invalid URL", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyProfileToWebView() {
        if (!::webView.isInitialized) return
        val prof = engine.sessionStore.getOrCreateProfile(activeProfile)
        tvProfileChip.text = "Profile: ${prof.name}"
        runCatching { CookieManager.getInstance().setAcceptCookie(prof.persistCookies) }
        webView.settings.javaScriptEnabled = prof.javascriptEnabled
        webView.settings.domStorageEnabled = prof.domStorageEnabled
        webView.settings.blockNetworkImage = (blockMask and WorkspaceBrowserRules.BLOCK_IMAGES) != 0
    }

    private fun syncNavControls() {
        if (!::webView.isInitialized) return
        val canFwd = webView.canGoForward()
        btnForward.isEnabled = canFwd
        btnForward.alpha = if (canFwd) 1f else 0.4f
        btnReloadStop.setImageResource(if (isPageLoading) R.drawable.ic_close else R.drawable.ic_dyn_refresh)
        btnReloadStop.contentDescription = if (isPageLoading) "Stop loading" else "Reload"
    }

    private fun showError(message: String) {
        errorText.text = message
        errorBanner.visibility = View.VISIBLE
    }

    private fun hideError() {
        errorBanner.visibility = View.GONE
    }

    private fun blockChipLabel(): String =
        if (blockMask and WorkspaceBrowserRules.BLOCK_TRACKERS != 0) "Shield: ON" else "Shield: OFF"

    private fun toggleTrackerBlock() {
        blockMask = if (blockMask and WorkspaceBrowserRules.BLOCK_TRACKERS != 0) {
            0
        } else {
            WorkspaceBrowserRules.BLOCK_TRACKERS
        }
        tvBlockChip.text = blockChipLabel()
        webView.settings.blockNetworkImage = (blockMask and WorkspaceBrowserRules.BLOCK_IMAGES) != 0
        Toast.makeText(
            this,
            if (blockMask != 0) "Tracker blocker enabled (WorkSpace rules)" else "Tracker blocker disabled",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun pickProfile() {
        val profiles = engine.sessionStore.listProfiles().map { it.name }.ifEmpty { listOf("default", "dev_preview", "research") }
        val sel = profiles.indexOf(activeProfile).coerceAtLeast(0)
        StudioUiTheme.choice(this, "BROWSER PROFILE", "Select Chromium Profile", profiles, sel) { idx ->
            activeProfile = profiles[idx]
            applyProfileToWebView()
            Toast.makeText(this, "Switched to profile '$activeProfile'", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openTabSwitcher() {
        val tabs = engine.sessionStore.listTabs()
        val labels = tabs.map { "${it.title.ifBlank { it.url }.take(28)} (${it.profile})" } + "+ New Tab"
        val sel = tabs.indexOfFirst { it.id == activeTabId }.coerceAtLeast(0)
        StudioUiTheme.choice(this, "TABS (${tabs.size})", "Switch or Open Tab", labels, sel) { idx ->
            if (idx == tabs.size) {
                val created = engine.sessionStore.openOrUpdateTab(null, "https://www.google.com", profile = activeProfile)
                activeTabId = created.id
                navigateTo(created.url)
            } else {
                val switched = engine.sessionStore.switchTab(tabs[idx].id) ?: return@choice
                activeTabId = switched.id
                activeProfile = switched.profile
                applyProfileToWebView()
                navigateTo(switched.url)
            }
        }
    }

    private fun cycleViewport() {
        activeViewport = when (activeViewport) {
            BrowserViewport.MOBILE -> BrowserViewport.TABLET
            BrowserViewport.TABLET -> BrowserViewport.DESKTOP
            BrowserViewport.DESKTOP -> BrowserViewport.MOBILE
        }
        tvViewportChip.text = activeViewport.label.replaceFirstChar { it.uppercase() }
        WorkspaceBrowserRules.applyIdentity(webView.settings, this, activeViewport == BrowserViewport.DESKTOP)
        val current = webView.url.orEmpty()
        if (activeViewport == BrowserViewport.DESKTOP) {
            val rewritten = WorkspaceBrowserRules.desktopHostRewrite(current)
            if (rewritten != null) {
                navigateTo(rewritten)
                return
            }
        }
        webView.reload()
    }

    private fun captureViewportPng() {
        val w = webView.width.coerceAtLeast(375)
        val h = webView.height.coerceAtLeast(640)
        runCatching {
            val dir = File(filesDir, "workspace/.jarvis_browser/screenshots").apply { mkdirs() }
            val out = File(dir, "manual_${System.currentTimeMillis()}.png")
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            webView.draw(canvas)
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
            bmp.recycle()
            Toast.makeText(this, "Screenshot saved: ${out.name}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Screenshot failed: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun inspectLiveDom() {
        val current = webView.url.orEmpty()
        if (WorkspaceBrowserRules.isGoogleSignInUrl(current)) {
            tvInspectorOutput.text = "Protected Google Sign-In page: script inspection disabled by WorkSpace browser security rules."
            return
        }
        webView.evaluateJavascript(
            "(function(){ return JSON.stringify({title: document.title, links: document.links.length, forms: document.forms.length, buttons: document.querySelectorAll('button').length, overflowPx: Math.max(0, document.documentElement.scrollWidth - window.innerWidth), excerpt: (document.body && document.body.innerText ? document.body.innerText.slice(0, 800) : '')}); })();"
        ) { res ->
            val raw = res.orEmpty()
            val warnings = InjectionScanner.scan(raw)
            tvInspectorOutput.text = UntrustedContent.wrap(current.ifBlank { "page" }, raw, warnings)
        }
    }

    private fun runQuickJs() {
        val current = webView.url.orEmpty()
        if (WorkspaceBrowserRules.isGoogleSignInUrl(current)) {
            Toast.makeText(this, "JavaScript injection is blocked on Google Sign-In pages.", Toast.LENGTH_SHORT).show()
            return
        }
        val js = etQuickJs.text?.toString()?.trim().orEmpty()
        if (js.isBlank()) return
        val sensitive = BrowserPolicy.sensitiveActionReason(current, "js_eval", js)
        if (sensitive != null) {
            StudioUiTheme.confirm(this, "BROWSER GUARD", "Confirm Sensitive Script", sensitive, "Run JS", destructive = true) {
                webView.evaluateJavascript(js) { res -> tvInspectorOutput.text = "JS Result:\n$res" }
            }
            return
        }
        webView.evaluateJavascript(js) { res -> tvInspectorOutput.text = "JS Result:\n$res" }
    }

    private fun refreshInspectorText() {
        if (!::tvInspectorOutput.isInitialized) return
        tvInspectorOutput.text = when (inspectorTab) {
            0 -> if (localConsole.isEmpty()) "No console messages captured yet." else localConsole.joinToString("\n") { "[${it.level}] ${it.message}" }
            1 -> if (localNetwork.isEmpty()) "No network events captured yet." else localNetwork.joinToString("\n") { "${if (it.ok) "OK" else "ERR"} ${it.statusCode ?: "-"} ${it.method} ${it.url}" }
            else -> tvInspectorOutput.text
        }
    }

    private fun sslFingerprint(error: SslError?): String = runCatching {
        val cert = error?.certificate
        val raw = cert?.toString().orEmpty()
        MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }.getOrDefault("unknown")

    private fun navIcon(resId: Int, desc: String, tint: Int, onClick: () -> Unit): ImageButton =
        ImageButton(this).apply {
            setImageResource(resId)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = null
            setColorFilter(tint)
            contentDescription = desc
            setOnClickListener {
                ViewSprings.pop(it, 0.90f, 1f)
                onClick()
            }
        }

    private fun pillChip(label: String, textColor: Int, fillColor: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            minWidth = dp(44f)
            minHeight = dp(44f)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setTextColor(textColor)
            typeface = JarvisFonts.medium
            background = ChatThemeColors.cardDrawable(
                this@ChromiumBrowserActivity,
                fillColor,
                ColorUtils.setAlphaComponent(textColor, 85),
                14f,
                1f
            )
            setOnClickListener {
                ViewSprings.pop(it, 0.94f, 1f)
                onClick()
            }
        }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB_ID, activeTabId)
        outState.putString(STATE_PROFILE, activeProfile)
        outState.putInt(STATE_BLOCK_MASK, blockMask)
        if (::webView.isInitialized) {
            outState.putString(STATE_URL, webView.url)
            webView.saveState(outState)
        }
    }

    private fun publishSharedBrowserContext(view: WebView?, finishedUrl: String) {
        if (view == null || finishedUrl.isBlank() || finishedUrl == "about:blank") return
        val title = view.title.orEmpty()
        UniversalBrowserContextProvider.updateNavigation(
            url = finishedUrl,
            title = title,
            isLoading = false,
            tabId = activeTabId,
            profile = activeProfile,
            canGoBack = view.canGoBack(),
            canGoForward = view.canGoForward()
        )
        if (WorkspaceBrowserRules.isGoogleSignInUrl(finishedUrl)) return
        if (!UniversalBrowserContextProvider.needsRefresh(finishedUrl)) return
        extractSafePageSnapshot(view, finishedUrl, title) { }
    }

    private fun extractSafePageSnapshot(view: WebView, pageUrl: String, fallbackTitle: String, onDone: (String) -> Unit) {
        if (WorkspaceBrowserRules.isGoogleSignInUrl(pageUrl)) {
            onDone("")
            return
        }
        // Strictly excludes password inputs, hidden inputs, cookies, and storage.
        val js = """
            (function(){
              try {
                const metaEl = document.querySelector('meta[name="description"]');
                const meta = metaEl ? (metaEl.getAttribute('content') || '') : '';
                const text = ((document.body && document.body.innerText) || '').slice(0, 4000);
                return JSON.stringify({ title: document.title || '', meta: meta, text: text });
              } catch (e) { return JSON.stringify({ title: '', meta: '', text: '' }); }
            })();
        """.trimIndent()
        view.evaluateJavascript(js) { rawJson ->
            runCatching {
                // WebView.evaluateJavascript wraps returned strings as a JSON string literal.
                val inner = com.google.gson.JsonParser.parseString(rawJson ?: "\"\"").asString
                val obj = com.google.gson.JsonParser.parseString(inner).asJsonObject
                val title = obj.get("title")?.asString?.ifBlank { fallbackTitle } ?: fallbackTitle
                val meta = obj.get("meta")?.asString.orEmpty()
                val text = obj.get("text")?.asString.orEmpty()
                UniversalBrowserContextProvider.updatePageContent(
                    url = pageUrl,
                    title = title,
                    rawText = text,
                    metaDescription = meta,
                    tabId = activeTabId,
                    profile = activeProfile,
                    canGoBack = view.canGoBack(),
                    canGoForward = view.canGoForward()
                )
                onDone(UniversalBrowserContextProvider.current()?.pageText.orEmpty())
            }.onFailure { onDone("") }
        }
    }

    // ---- UniversalBrowserContextProvider.BrowserHost implementation ----

    override fun browserGoBack(): Boolean {
        if (!::webView.isInitialized) return false
        val isMain = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        if (isMain) {
            return if (webView.canGoBack()) {
                hideError()
                webView.goBack()
                true
            } else false
        }
        val canBack = UniversalBrowserContextProvider.current()?.canGoBack == true
        if (canBack) {
            runOnUiThread {
                if (::webView.isInitialized && webView.canGoBack()) {
                    hideError()
                    webView.goBack()
                }
            }
        }
        return canBack
    }

    override fun browserGoForward(): Boolean {
        if (!::webView.isInitialized) return false
        val isMain = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        if (isMain) {
            return if (webView.canGoForward()) {
                hideError()
                webView.goForward()
                true
            } else false
        }
        val canFwd = UniversalBrowserContextProvider.current()?.canGoForward == true
        if (canFwd) {
            runOnUiThread {
                if (::webView.isInitialized && webView.canGoForward()) {
                    hideError()
                    webView.goForward()
                }
            }
        }
        return canFwd
    }

    override fun browserReload(): Boolean {
        if (!::webView.isInitialized) return false
        runOnUiThread {
            if (::webView.isInitialized) {
                hideError()
                webView.reload()
            }
        }
        return true
    }

    override fun browserNavigate(url: String): Boolean {
        if (!::webView.isInitialized) return false
        runOnUiThread {
            if (::webView.isInitialized) navigateTo(url)
        }
        return true
    }

    override fun browserSearchCurrentSite(query: String): Boolean {
        if (!::webView.isInitialized) return false
        val current = UniversalBrowserContextProvider.current()?.url.orEmpty()
        val searchUrl = BrowserVoiceCommandParser.buildSiteSearchUrl(current, query)
        runOnUiThread {
            if (::webView.isInitialized) navigateTo(searchUrl)
        }
        return true
    }

    override fun browserRequestPageText(onResult: (String) -> Unit) {
        if (!::webView.isInitialized) {
            onResult("")
            return
        }
        runOnUiThread {
            val url = webView.url.orEmpty()
            extractSafePageSnapshot(webView, url, webView.title.orEmpty(), onResult)
        }
    }

    override fun onPause() {
        UniversalBrowserContextProvider.detachHost(this)
        if (::webView.isInitialized) {
            webView.onPause()
            webView.pauseTimers()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        UniversalBrowserContextProvider.attachHost(this)
        if (::webView.isInitialized) {
            webView.onResume()
            webView.resumeTimers()
        }
    }

    override fun onDestroy() {
        UniversalBrowserContextProvider.detachHost(this)
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        if (::webView.isInitialized) {
            runCatching { webView.destroy() }
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TAB_ID = "tab_id"
        const val EXTRA_PROFILE = "profile"

        private const val STATE_URL = "state_url"
        private const val STATE_TAB_ID = "state_tab_id"
        private const val STATE_PROFILE = "state_profile"
        private const val STATE_BLOCK_MASK = "state_block_mask"

        fun launch(context: Context, url: String? = null, tabId: String? = null, profile: String? = null) {
            val i = Intent(context, ChromiumBrowserActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                url?.let { putExtra(EXTRA_URL, it) }
                tabId?.let { putExtra(EXTRA_TAB_ID, it) }
                profile?.let { putExtra(EXTRA_PROFILE, it) }
            }
            context.startActivity(i)
        }
    }
}
