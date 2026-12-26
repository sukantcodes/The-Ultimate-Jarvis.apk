package com.jarvis.assistant.ui.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.databinding.FragmentHomeBinding
import com.jarvis.assistant.ui.memory.MemoryActivity
import com.jarvis.assistant.util.LocationWeatherHelper
import com.jarvis.assistant.util.PermissionHelper
import android.content.res.ColorStateList
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel get() = (requireActivity() as MainActivity).viewModel
    private val preferences by lazy { JarvisApp.instance.preferences }

    private var isPageLoaded = false
    private var loadedAuroraOrb = false
    private var loadedCrystalOrb = false
    private var loadedUltronOrb = false
    private var loadedElepticalOrb = false
    private var loadedAlphaOrb = false
    private var pendingOrbState: String? = null
    private var pendingThemeKey: String? = null
    private var pendingCustomHex: String? = null
    private var pendingOrbStyle: String? = null
    private var lastAudioPushTime = 0L
    private var taskFallbackPanel: android.widget.LinearLayout? = null
    private var taskFallbackText: android.widget.TextView? = null
    private var identityHudView: com.jarvis.assistant.identity.hud.IdentityHudView? = null
    private var showingIdentityHud: Boolean = false

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            fetchLiveWeather()
        } else {
            binding.tvWeatherCondition.text = "Location Permission Needed"
            binding.tvWeatherDetails.text = "Tap to grant location • Hold for full forecast"
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    private var appliedLandscapeLayout: Boolean? = null
    private var landscapeGuideId: Int = View.NO_ID

    /**
     * Reflows the Home dashboard when the available app window changes shape.
     * Landscape uses a true two-pane composition: the live orb owns the left
     * stage while every Home option remains visible in a dedicated right rail.
     * Portrait restores the original XML constraints without accumulating edits.
     */
    private fun applyResponsiveHomeLayout(width: Int, height: Int) {
        val root = binding.root as? androidx.constraintlayout.widget.ConstraintLayout ?: return
        val landscape = width > height && width >= dp(600)
        if (appliedLandscapeLayout == landscape) return
        appliedLandscapeLayout = landscape

        // ConstraintSet.clone()/applyTo() require an id on every child. Views added in code (progress panels, overlays,
        // the full-screen orb stage) must never be able to crash the layout switch.
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child.id == View.NO_ID) child.id = View.generateViewId()
        }

        if (!landscape) {
            androidx.constraintlayout.widget.ConstraintSet().apply {
                clone(requireContext(), R.layout.fragment_home)
                applyTo(root)
            }
            return
        }

        val guideId = View.generateViewId().also { landscapeGuideId = it }
        val landscapeConstraints = androidx.constraintlayout.widget.ConstraintSet().apply {
            clone(root)
            create(guideId, androidx.constraintlayout.widget.ConstraintSet.VERTICAL_GUIDELINE)
            setGuidelinePercent(guideId, 0.585f)

            // Remove the portrait-only horizontal split and build a full-height orb stage.
            setVisibility(R.id.orbAreaEnd, View.GONE)
            clear(R.id.orbContainer)
            constrainWidth(R.id.orbContainer, 0)
            constrainHeight(R.id.orbContainer, 0)
            connect(R.id.orbContainer, androidx.constraintlayout.widget.ConstraintSet.START,
                androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.START)
            connect(R.id.orbContainer, androidx.constraintlayout.widget.ConstraintSet.END,
                guideId, androidx.constraintlayout.widget.ConstraintSet.START)
            connect(R.id.orbContainer, androidx.constraintlayout.widget.ConstraintSet.TOP,
                androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.TOP)
            connect(R.id.orbContainer, androidx.constraintlayout.widget.ConstraintSet.BOTTOM,
                androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.BOTTOM)

            // Keep the header in the orb pane; the menu remains reachable at the far right.
            clear(R.id.layoutTitle)
            constrainWidth(R.id.layoutTitle, 0)
            connect(R.id.layoutTitle, androidx.constraintlayout.widget.ConstraintSet.START,
                R.id.btnTopChat, androidx.constraintlayout.widget.ConstraintSet.END, dp(8))
            connect(R.id.layoutTitle, androidx.constraintlayout.widget.ConstraintSet.END,
                guideId, androidx.constraintlayout.widget.ConstraintSet.START)
            connect(R.id.layoutTitle, androidx.constraintlayout.widget.ConstraintSet.TOP,
                androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.TOP, dp(8))

            clear(R.id.btnTopSettings)
            connect(R.id.btnTopSettings, androidx.constraintlayout.widget.ConstraintSet.START,
                guideId, androidx.constraintlayout.widget.ConstraintSet.START, dp(8))
            connect(R.id.btnTopSettings, androidx.constraintlayout.widget.ConstraintSet.TOP,
                androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.TOP, dp(8))

            // Right-side dashboard rail: status, weather, shortcuts, then quick actions.
            val railViews = intArrayOf(R.id.layoutStatusIndicator, R.id.cardWeather, R.id.homeLaunchpad, R.id.layoutActionGrid)
            railViews.forEach { id ->
                clear(id)
                constrainWidth(id, 0)
                connect(id, androidx.constraintlayout.widget.ConstraintSet.START,
                    guideId, androidx.constraintlayout.widget.ConstraintSet.START, dp(12))
                connect(id, androidx.constraintlayout.widget.ConstraintSet.END,
                    androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.END, dp(12))
            }

            connect(R.id.layoutStatusIndicator, androidx.constraintlayout.widget.ConstraintSet.TOP,
                androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.TOP, dp(12))
            connect(R.id.cardWeather, androidx.constraintlayout.widget.ConstraintSet.TOP,
                R.id.layoutStatusIndicator, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, dp(8))
            connect(R.id.homeLaunchpad, androidx.constraintlayout.widget.ConstraintSet.TOP,
                R.id.cardWeather, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, dp(8))
            connect(R.id.layoutActionGrid, androidx.constraintlayout.widget.ConstraintSet.TOP,
                R.id.homeLaunchpad, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, dp(8))
            connect(R.id.layoutActionGrid, androidx.constraintlayout.widget.ConstraintSet.BOTTOM,
                androidx.constraintlayout.widget.ConstraintSet.PARENT_ID, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, dp(8))

            // Fit the rail to the real height. Short phones hide the weather chips and
            // shrink the two fixed rows, so no card sits behind the dock.
            val railSpace = (height - dp(36)).coerceAtLeast(dp(240))
            constrainHeight(R.id.homeLaunchpad, (railSpace * 0.20f).toInt().coerceIn(dp(44), dp(64)))
            constrainHeight(R.id.layoutActionGrid, (railSpace * 0.24f).toInt().coerceIn(dp(56), dp(84)))
            binding.layoutWeatherChips.visibility =
                if (height < dp(400)) View.GONE else View.VISIBLE
            constrainHeight(R.id.cardWeather, androidx.constraintlayout.widget.ConstraintSet.WRAP_CONTENT)
            constrainHeight(R.id.layoutStatusIndicator, androidx.constraintlayout.widget.ConstraintSet.WRAP_CONTENT)

            // Landscape is intentionally edge-to-edge within the app window, not a clipped portrait canvas.
            applyTo(root)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.jarvis.assistant.util.ThemeManager.applyFragmentBackground(binding.root)
        binding.root.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            applyResponsiveHomeLayout(right - left, bottom - top)
        }
        createTaskFallbackPanel()
        HomeDeck.apply(binding)
        bindNetworkTile()

        // Top Navigation
        binding.btnTopChat.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_CHAT)
        }

        binding.btnTopSettings.setOnClickListener {
            (activity as? MainActivity)?.openNavigationDrawer()
        }

        binding.btnDismissLiveError.setOnClickListener {
            hideLiveErrorOverlay {
                viewModel.clearLiveError()
            }
        }

        setupOrbWebView()
        if (savedInstanceState == null) playHomeEntrance()
        startStatusPulse()

        // Action Buttons
        binding.btnScreenShareQuick.setOnClickListener {
            (activity as? MainActivity)?.toggleScreenShare()
        }

        binding.btnSavedMemories.setOnClickListener {
            startActivity(Intent(requireContext(), MemoryActivity::class.java))
        }

        binding.btnConversationLanguageQuick.setOnClickListener {
            showLanguageDialog()
        }

        // Home launchpad shortcuts for frequently used JARVIS modules.
        binding.btnHomeAutomation.setOnClickListener {
            startActivity(Intent(requireContext(), com.jarvis.assistant.studio.ui.AutomationStudioActivity::class.java))
        }

        binding.btnHomeNetwork.setOnClickListener {
            startActivity(Intent(requireContext(), com.jarvis.assistant.ui.udn.UdnActivity::class.java))
        }

        binding.btnHomeStudyBoard.setOnClickListener {
            startActivity(Intent(requireContext(), com.jarvis.assistant.ui.studyboard.StudyBoardActivity::class.java))
        }

        binding.btnHomeMindFresh.setOnClickListener {
            startActivity(com.jarvis.assistant.mindfresh.play.ui.MindFreshPlayActivity.intentForLauncher(requireContext()))
        }

        // Single unified Modes launchpad replacing scattered identity tiles (0 duplicate Settings system)
        binding.btnHomeModes.setOnClickListener {
            com.jarvis.assistant.identity.ui.ModesActivity.open(requireContext())
        }

        // Long-press status pill opens the unified 10-mode hub directly
        binding.layoutStatusIndicator.setOnLongClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            com.jarvis.assistant.identity.ui.ModesActivity.open(requireContext())
            true
        }
        ensureIdentityHudStage()

        // Weather Card: tap refreshes (or asks for location), long-press opens the full Jarvis Weather screen.
        binding.cardWeather.setOnClickListener {
            if (!PermissionHelper.hasLocationPermission(requireContext())) {
                requestWeatherLocation()
            } else {
                fetchLiveWeather()
            }
        }
        binding.cardWeather.setOnLongClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            com.jarvis.assistant.ui.glass.ViewSprings.pop(it, 0.94f, 1f)
            val intent = Intent(requireContext(), com.jarvis.assistant.ui.weather.WeatherActivity::class.java).apply {
                lastWeatherData?.let { w ->
                    putExtra(com.jarvis.assistant.util.WeatherCache.EXTRA_PREVIEW_TEMP, w.tempC)
                    putExtra(com.jarvis.assistant.util.WeatherCache.EXTRA_PREVIEW_CONDITION, w.condition.substringBefore(" \u2022 ").trim())
                    putExtra(com.jarvis.assistant.util.WeatherCache.EXTRA_PREVIEW_CITY, w.cityName)
                    putExtra(com.jarvis.assistant.util.WeatherCache.EXTRA_PREVIEW_SKY, w.sky.name)
                    if (w.lat != null && w.lon != null) {
                        putExtra("preview_lat", w.lat)
                        putExtra("preview_lon", w.lon)
                    }
                }
            }
            val opts = androidx.core.app.ActivityOptionsCompat.makeClipRevealAnimation(it, 0, 0, it.width, it.height)
            startActivity(intent, opts.toBundle())
            true
        }

        updateHomeHeaderAndVoiceStatus()
        observeViewModel()
        // Weather never asks for location on its own. The card asks only when the user taps it.
        if (PermissionHelper.hasLocationPermission(requireContext())) fetchLiveWeather()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupOrbWebView() {
        binding.orbWebView.apply {
            setBackgroundColor(Color.TRANSPARENT)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = true
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = true
                cacheMode = WebSettings.LOAD_DEFAULT
            }

            // Captured now: shouldInterceptRequest runs on a WebView thread where requireContext() could throw.
            val orbAppContext = requireContext().applicationContext
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                    OrbPerformanceGovernor.intercept(orbAppContext, request) ?: super.shouldInterceptRequest(view, request)

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    isPageLoaded = true
                    if (loadedUltronOrb) { pushOrbStageOffset(); applyOrbLook("ultron_orb") }
                    if (!loadedAuroraOrb) {
                        val working = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null
                        view?.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setWorking($working);", null)
                    }

                    // Sync Theme
                    val currentTheme = pendingThemeKey ?: com.jarvis.assistant.util.ThemeManager.liveThemeKey()
                    val customHex = pendingCustomHex ?: preferences.customThemeColor
                    setOrbTheme(currentTheme, customHex)
                    setOrbStyle(pendingOrbStyle ?: preferences.orbAnimation)
                    applyOrbLook()

                    // Sync State
                    val taskActive = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null
                    val state = pendingOrbState ?: when (viewModel.conversationState.value) {
                        ConversationState.LISTENING -> "listening"
                        ConversationState.SPEAKING -> "speaking"
                        ConversationState.THINKING -> if ((loadedElepticalOrb || loadedAlphaOrb || loadedUltronOrb) && taskActive) "working" else "thinking"
                        ConversationState.IDLE -> if ((loadedElepticalOrb || loadedAlphaOrb || loadedUltronOrb) && taskActive) "working" else "idle"
                    }
                    setOrbState(state)
                    maybePlayOrbGreeting()
                }
            }

            // Single tap detection triggers mic/conversation without interrupting 3D rotation drag.
            // onSingleTapUp fires on finger-up (never after a long press or a drag), so the orb responds
            // instantly instead of waiting out the ~300 ms double-tap window of onSingleTapConfirmed.
            val gestureDetector = GestureDetector(requireContext(), object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    (activity as? MainActivity)?.handleMicOrOrbClick()
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    (activity as? MainActivity)?.handleHoldMicOrOrb()
                }
            })

            setOnTouchListener { v, event ->
                gestureDetector.onTouchEvent(event)
                v.onTouchEvent(event)
            }

            // Load the orb the user actually selected straight away. Previously the default orb was
            // loaded first and then replaced, which flashed the wrong orb and built two WebGL contexts.
            loadOrbPage(preferences.orbAnimation)
        }
    }

    /**
     * Loads the page for [style] into the shared orb WebView and records which page family is active.
     * Every page uses the same hardware-accelerated renderer; relative three.min.js paths resolve
     * because all pages live next to it in assets.
     */
    private fun loadOrbPage(style: String) {
        // Settings can retain a HomeFragment instance after its view has been destroyed.
        // Keep the requested style in pendingOrbStyle; setupOrbWebView() will load the
        // persisted selection when a fresh Home view is created.
        if (!isAdded || _binding == null) {
            pendingOrbStyle = style
            isPageLoaded = false
            return
        }

        val wantsAurora = style == "aurora_orb"
        val wantsEleptical = style == "eleptical_orb"
        val wantsAlpha = style == "alpha_orb"
        val wantsCrystal = style == "crystal_orb"
        val wantsUltron = style == "ultron_orb"
        loadedUltronOrb = wantsUltron
        placeOrbStage(fullBleed = wantsUltron)
        loadedAuroraOrb = wantsAurora
        loadedElepticalOrb = wantsEleptical
        loadedAlphaOrb = wantsAlpha
        loadedCrystalOrb = wantsCrystal
        isPageLoaded = false
        binding.orbWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        binding.orbWebView.loadUrl(
            when {
                wantsAurora -> "file:///android_asset/aurora_orb.html?hud=0&state=idle"
                wantsCrystal -> "file:///android_asset/crystal_orb.html"
                wantsUltron -> {
                    val themeKey = pendingThemeKey ?: com.jarvis.assistant.util.ThemeManager.liveThemeKey()
                    val (uc1, uc2) = ultronColors(themeKey)
                    val isLight = com.jarvis.assistant.util.ThemeManager.getOrbThemeSpec(themeKey).first
                    "file:///android_asset/ultron_orb.html?webview=1&transparent=1&hud=0&light=${if (isLight) 1 else 0}&c1=" + android.net.Uri.encode(uc1) + "&c2=" + android.net.Uri.encode(uc2)
                }
                wantsAlpha -> "file:///android_asset/alpha_orb.html?webview=1&transparent=1&skipIntro=1"
                // "first=1" starts on the amoeba so the greeting can be played the moment Home is really on screen.
                wantsEleptical -> "file:///android_asset/eleptical_orb.html" + (if (preferences.orbGreetingShown) "" else "?first=1")
                else -> "file:///android_asset/orb.html?embedded=1"
            }
        )
    }

    fun setOrbState(state: String) {
        pendingOrbState = state
        if (!isPageLoaded) return
        activity?.runOnUiThread {
            _binding?.orbWebView?.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setState('$state');", null)
        }
    }

    /**
     * Applies the glow and size chosen in Settings > Theme & 3D Orb Colors for the selected orb.
     * Size scales the whole orb stage; glow drives the halo behind it and the orb page's own glow.
     */
    fun applyOrbLook(style: String = preferences.orbAnimation) {
        if (_binding == null) return
        val size = preferences.getOrbSize(style)
        val glow = preferences.getOrbGlow(style)
        if (style == "ultron_orb") {
            binding.orbWebView.scaleX = 1f
            binding.orbWebView.scaleY = 1f
            binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setOrbScale && window.JarvisOrb.setOrbScale($size);", null)
        } else {
            binding.orbWebView.scaleX = size
            binding.orbWebView.scaleY = size
        }
        binding.orbHaloRing.scaleX = size
        binding.orbHaloRing.scaleY = size
        // The Elliptical Orb paints its own elliptical halo inside the page; the round native halo
        // behind it would double the glow and not match its shape.
        binding.orbHaloRing.alpha = if (style == "eleptical_orb" || style == "alpha_orb" || style == "crystal_orb" || style == "ultron_orb") 0f else (glow / 1.5f).coerceIn(0f, 1f)
        if (isPageLoaded) {
            val speed = preferences.orbSpeed.takeIf { it.isFinite() }?.coerceIn(0.25f, 3f) ?: 1f
            val hue = preferences.orbHue.takeIf { it.isFinite() }?.coerceIn(-1f, 360f) ?: -1f
            activity?.runOnUiThread {
                if (_binding != null) {
                    binding.orbWebView.evaluateJavascript(
                        "if(window.JarvisOrb){window.JarvisOrb.setGlow&&window.JarvisOrb.setGlow($glow);window.JarvisOrb.setSpeed&&window.JarvisOrb.setSpeed($speed);window.JarvisOrb.setHue&&window.JarvisOrb.setHue($hue);}",
                        null
                    )
                }
            }
        }
    }

    fun setOrbStyle(style: String) {
        // The settings sheet may find a stale HomeFragment whose view lifecycle has ended.
        // Persisting the preference is handled by the caller; defer all view work until
        // setupOrbWebView() runs for the next valid Home view.
        pendingOrbStyle = style
        if (!isAdded || _binding == null) {
            isPageLoaded = false
            return
        }

        applyOrbLook(style)
        val wantsAurora = style == "aurora_orb"
        val wantsEleptical = style == "eleptical_orb"
        val wantsAlpha = style == "alpha_orb"
        val wantsCrystal = style == "crystal_orb"
        val wantsUltron = style == "ultron_orb"
        if (wantsUltron != loadedUltronOrb || wantsAurora != loadedAuroraOrb || wantsEleptical != loadedElepticalOrb || wantsAlpha != loadedAlphaOrb || wantsCrystal != loadedCrystalOrb) {
            loadOrbPage(style)
            return
        }
        if (!isPageLoaded || wantsAurora || wantsEleptical || wantsAlpha || wantsCrystal || wantsUltron) return
        val safeStyle = style.filter { it.isLetterOrDigit() || it == '_' }
        activity?.runOnUiThread {
            if (_binding == null || !isAdded) return@runOnUiThread
            binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setStyle('$safeStyle');", null)
        }
    }

    private var orbFullBleed = false
    private val orbStageLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> pushOrbStageOffset() }

    /**
     * Ultron renders on a full-screen WebView (behind every other view) so zooming never reveals the edges of
     * a box. The other orbs stay inside the normal orb container exactly as before.
     */
    private fun placeOrbStage(fullBleed: Boolean) {
        val b = _binding ?: return
        if (fullBleed == orbFullBleed) { pushOrbStageOffset(); return }
        orbFullBleed = fullBleed
        val wv = b.orbWebView
        (wv.parent as? android.view.ViewGroup)?.removeView(wv)
        val root = b.root
        if (fullBleed) {
            val lp = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(0, 0).apply {
                startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                topToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                marginStart = -root.paddingStart
                marginEnd = -root.paddingEnd
                topMargin = -root.paddingTop
                bottomMargin = -root.paddingBottom
            }
            root.addView(wv, 0, lp)
            b.orbContainer.addOnLayoutChangeListener(orbStageLayoutListener)
            wv.addOnLayoutChangeListener(orbStageLayoutListener)
        } else {
            b.orbContainer.removeOnLayoutChangeListener(orbStageLayoutListener)
            wv.removeOnLayoutChangeListener(orbStageLayoutListener)
            b.orbContainer.addView(
                wv,
                android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.Gravity.CENTER
                )
            )
        }
        pushOrbStageOffset()
    }

    /** Keeps the orb centred where the old orb box was, while the canvas itself covers the whole screen. */
    private fun pushOrbStageOffset() {
        val b = _binding ?: return
        var dxDp = 0f
        var dyDp = 0f
        if (orbFullBleed && b.orbWebView.height > 0 && b.orbWebView.width > 0) {
            val density = resources.displayMetrics.density
            dxDp = ((b.orbContainer.left + b.orbContainer.width / 2f) - (b.orbWebView.left + b.orbWebView.width / 2f)) / density
            dyDp = ((b.orbContainer.top + b.orbContainer.height / 2f) - (b.orbWebView.top + b.orbWebView.height / 2f)) / density
        }
        b.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setStageOffset && window.JarvisOrb.setStageOffset($dxDp, $dyDp);", null)
    }

    /** The soft halo behind the orb follows the theme colour instead of staying fixed blue. */
    private fun tintOrbHalo() {
        if (_binding == null) return
        // Pitch Venom Black has no glow: the halo ring around the orb is hidden.
        if (com.jarvis.assistant.util.VenomMode.active()) {
            binding.orbHaloRing.visibility = View.GONE
            return
        }
        binding.orbHaloRing.backgroundTintList =
            android.content.res.ColorStateList.valueOf(com.jarvis.assistant.util.ThemeManager.getThemeAccentColor())
    }

    private fun cleanHex(v: String): String? {
        val t = v.trim().let { if (it.startsWith("#")) it else "#$it" }
        return if (Regex("^#[0-9a-fA-F]{6}$").matches(t)) t.uppercase() else null
    }

    /** Ultron orb colours: manual override from the orb picker, else the app theme's two accent colours. */
    private fun ultronColors(themeKey: String): Pair<String, String> {
        val manual1 = cleanHex(preferences.ultronOrbColor1)
        if (manual1 != null) return manual1 to (cleanHex(preferences.ultronOrbColor2) ?: manual1)
        val (_, first, second) = com.jarvis.assistant.util.ThemeManager.getOrbThemeSpec(themeKey)
        return first to second
    }

    /** Re-push colours after the manual Ultron colours changed (or were reset to follow the app). */
    fun refreshUltronColors() {
        setOrbTheme(pendingThemeKey ?: com.jarvis.assistant.util.ThemeManager.liveThemeKey(), pendingCustomHex ?: preferences.customThemeColor)
    }

    fun setOrbTheme(themeKey: String, customHex: String?) {
        pendingThemeKey = themeKey
        pendingCustomHex = customHex
        tintOrbHalo()
        if (!isPageLoaded || loadedAuroraOrb) return
        activity?.runOnUiThread {
            if (_binding == null) return@runOnUiThread
            if (loadedElepticalOrb || loadedAlphaOrb || loadedCrystalOrb || loadedUltronOrb) {
                // Exact light/dark flag + the app's two accent colours (custom themes included).
                val (isLight, first0, second0) = com.jarvis.assistant.util.ThemeManager.getOrbThemeSpec(themeKey)
                // Ultron: the manual colours from the orb picker win; otherwise it follows the app theme.
                val (first, second) = if (loadedUltronOrb) ultronColors(themeKey) else (first0 to second0)
                binding.orbWebView.evaluateJavascript(
                    "window.JarvisOrb && window.JarvisOrb.setAppTheme && window.JarvisOrb.setAppTheme($isLight,'$first','$second');",
                    null
                )
                return@runOnUiThread
            }
            if (themeKey == "venom") {
                // Pitch Venom Black: a white and grey orb, no colour.
                binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setAppTheme && window.JarvisOrb.setAppTheme(false,'#FFFFFF','#8C8C8C');", null)
            } else if (themeKey == "custom" && !customHex.isNullOrBlank()) {
                val second = preferences.customThemeColor2.takeIf { it.isNotBlank() } ?: customHex
                val safeFirst = customHex.filter { it.isLetterOrDigit() || it == '#' }
                val safeSecond = second.filter { it.isLetterOrDigit() || it == '#' }
                binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setBackground('$safeFirst','$safeSecond');", null)
            } else {
                val mapped = when (themeKey) {
                    "dark", "clean_dark" -> "dark"
                    "red" -> "red"
                    "sunset" -> "sunset"
                    "crystal" -> "dark"
                    else -> "light"
                }
                binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setTheme('$mapped');", null)
            }
        }
    }

    private fun pushExternalAudio(amp: Float, bass: Float, high: Float) {
        if (!isPageLoaded) return
        val now = System.currentTimeMillis()
        if (now - lastAudioPushTime < 33L) return // ~30 calls per second throttle
        lastAudioPushTime = now
        // NaN/Infinity would be pasted into the JS call as bare identifiers; keep values finite and in range.
        val a = amp.takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 0f
        val b = bass.takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 0f
        val h = high.takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 0f
        activity?.runOnUiThread {
            if (_binding == null) return@runOnUiThread
            if (loadedAuroraOrb) binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setAudioLevel($a);", null) else binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setExternalAudio($a, $b, $h);", null)
        }
    }

    override fun onResume() {
        super.onResume()
        val b = _binding ?: return
        com.jarvis.assistant.util.ThemeManager.applyFragmentBackground(b.root)
        b.orbWebView.onResume()
        b.orbWebView.resumeTimers()
        statusPulse?.let { if (it.isPaused) it.resume() }
        renderTaskFallback(com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value)

        // Sync theme with settings
        setOrbTheme(com.jarvis.assistant.util.ThemeManager.liveThemeKey(), preferences.customThemeColor)
        setOrbStyle(preferences.orbAnimation)
        applyOrbLook()
        updateHomeHeaderAndVoiceStatus()
        maybePlayOrbGreeting()

        lastWeatherData?.let { applyWeatherToCard(LocationWeatherHelper.formatForSettings(requireContext(), it)) }
        if (PermissionHelper.hasLocationPermission(requireContext())) {
            fetchLiveWeather(force = false) // Home is resumed often; only refresh when the data is stale
        }
    }

    private var greetingJob: kotlinx.coroutines.Job? = null

    /**
     * Plays the particle greeting "WELCOME TO J.A.R.V.I.S BY SUKANT" once, the first time the Elliptical Orb is
     * really on screen (page loaded, Home resumed and focused). It waits instead of firing blindly, so it is not
     * spent while a tutorial or intro is still covering Home.
     */
    private fun maybePlayOrbGreeting() {
        if ((!loadedElepticalOrb && !loadedAlphaOrb) || _binding == null) return
        if (loadedAlphaOrb && preferences.alphaOrbIntroShown) return
        if (loadedElepticalOrb && preferences.orbGreetingShown) return
        if (greetingJob?.isActive == true) return
        greetingJob = viewLifecycleOwner.lifecycleScope.launch {
            repeat(60) {
                kotlinx.coroutines.delay(700)
                val b = _binding ?: return@launch
                if (loadedAlphaOrb && preferences.alphaOrbIntroShown) return@launch
                if (loadedElepticalOrb && preferences.orbGreetingShown) return@launch
                if (isPageLoaded && isResumed && !isHidden && b.root.hasWindowFocus() && b.orbWebView.isShown) {
                    if (loadedAlphaOrb) preferences.alphaOrbIntroShown = true else preferences.orbGreetingShown = true
                    b.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.showGreeting && window.JarvisOrb.showGreeting(8);", null)
                    return@launch
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        statusPulse?.pause() // an endless animation must not keep ticking behind another screen
        _binding?.let {
            it.orbWebView.onPause()
            it.orbWebView.pauseTimers()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            binding.root.visibility = View.VISIBLE
            binding.orbWebView.visibility = View.VISIBLE
            binding.orbWebView.onResume()
            binding.orbWebView.resumeTimers()
            statusPulse?.let { if (it.isPaused) it.resume() }
            com.jarvis.assistant.util.ThemeManager.applyFragmentBackground(binding.root)
            setOrbTheme(com.jarvis.assistant.util.ThemeManager.liveThemeKey(), preferences.customThemeColor)
            updateHomeHeaderAndVoiceStatus()
        } else if (hidden && _binding != null) {
            statusPulse?.pause()
            binding.orbWebView.onPause()
            binding.orbWebView.pauseTimers()
            binding.orbWebView.visibility = View.GONE
            binding.root.visibility = View.GONE
        }
    }

    /**
     * Location is asked from a user tap only. After a permanent denial Android hides its
     * prompt, so the card sends the user to App settings instead of doing nothing.
     */
    private fun requestWeatherLocation() {
        val host = activity ?: return
        val fine = Manifest.permission.ACCESS_FINE_LOCATION
        if (!weatherPermissionAsked ||
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(host, fine)
        ) {
            weatherPermissionAsked = true
            locationPermissionLauncher.launch(
                arrayOf(fine, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        } else {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(
                host, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog
            )
                .setTitle("Location is off")
                .setMessage("Jarvis needs location for live weather. Allow it in Settings › Permissions › Location.")
                .setPositiveButton("Open settings") { _, _ -> PermissionHelper.openAppSettings(host) }
                .setNegativeButton("Not now", null)
                .show()
        }
    }

    private var weatherPermissionAsked = false

    /** Keeps a status colour readable on the active background and keeps its hue where it can. */
    private fun statusTone(color: Int): Int {
        val bg = com.jarvis.assistant.ui.chat.ChatThemeColors.opaqueThemeBase(requireContext())
        val light = com.jarvis.assistant.ui.chat.ChatThemeColors.isLight(requireContext())
        var ink = androidx.core.graphics.ColorUtils.setAlphaComponent(color, 255)
        repeat(10) {
            if (androidx.core.graphics.ColorUtils.calculateContrast(ink, bg) >= 4.5f) return ink
            ink = androidx.core.graphics.ColorUtils.blendARGB(
                ink,
                if (light) android.graphics.Color.BLACK else android.graphics.Color.WHITE,
                0.16f
            )
        }
        return com.jarvis.assistant.ui.chat.ChatThemeColors.onColor(bg)
    }

    private fun toneSuccess() = statusTone(com.jarvis.assistant.ui.chat.ChatThemeColors.success(requireContext()))
    private fun toneWarning() = statusTone(com.jarvis.assistant.ui.chat.ChatThemeColors.warning(requireContext()))
    private fun toneError() = statusTone(com.jarvis.assistant.ui.chat.ChatThemeColors.error(requireContext()))
    private fun toneAccent() = statusTone(com.jarvis.assistant.ui.chat.ChatThemeColors.accent(requireContext()))
    private fun toneSecondary() = statusTone(com.jarvis.assistant.ui.chat.ChatThemeColors.secondary(requireContext()))
    private fun toneMuted() = statusTone(com.jarvis.assistant.ui.chat.ChatThemeColors.textSecondary(requireContext()))

    /** A stat cell: the value on top (larger, bold) and a quiet label under it, both in the chip's colour. */
    private fun statText(value: String, label: String, color: Int): CharSequence {
        val sb = android.text.SpannableStringBuilder()
        sb.append(value)
        sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(android.text.style.RelativeSizeSpan(1.3f), 0, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val labelStart = sb.length + 1
        sb.append('\n').append(label)
        sb.setSpan(
            android.text.style.ForegroundColorSpan(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 165)),
            labelStart, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return sb
    }

    private fun bindWeatherChips(w: com.jarvis.assistant.util.WeatherData) {
        val b = _binding ?: return
        val base = b.chipHumidity.currentTextColor
        b.layoutWeatherChips.visibility = View.VISIBLE
        b.chipAqi.visibility = if (w.aqi != null) View.VISIBLE else View.GONE
        w.aqi?.let {
            val c = com.jarvis.assistant.util.WeatherText.aqiColor(it)
            b.chipAqi.setTextColor(c)
            b.chipAqi.text = statText("$it", "AQI", c)
        }
        b.chipHumidity.text = statText("${w.humidityPct}%", "Humidity", base)
        b.chipWind.text = statText(w.windValue, w.windLabel, base)
        val uvColor = com.jarvis.assistant.util.WeatherText.uvColor(w.uv.toDouble())
        b.chipUv.setTextColor(uvColor)
        b.chipUv.text = statText("${w.uv}", "UV index", uvColor)
        b.chipHumidity.visibility = View.VISIBLE
        b.chipWind.visibility = View.VISIBLE
        b.chipUv.visibility = View.VISIBLE
        b.cardWeather.contentDescription = "Weather ${w.temperature}, ${w.condition}. Long press for full forecast."
    }

    private var lastWeatherData: com.jarvis.assistant.util.WeatherData? = null
    private var lastWeatherAtMs = 0L
    private var weatherInFlight = false

    private fun applyWeatherToCard(weather: com.jarvis.assistant.util.WeatherData) {
        val b = _binding ?: return
        lastWeatherData = weather
        b.tvTemperature.text = weather.temperature
        b.tvWeatherCondition.text = weather.condition
        b.tvWeatherDetails.text = weather.details
        b.ivWeatherIcon.setImageResource(weather.iconResId)
        bindWeatherChips(weather)
        preferences.userLocation = weather.cityName
    }

    /**
     * [force] = false (a plain resume) skips the request while the shown weather is under 10 minutes old, so Home no longer
     * blanks the card and hits the network every time you come back to it.
     */
    private fun fetchLiveWeather(force: Boolean = true) {
        val b = _binding ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (weatherInFlight) return
        if (!force && lastWeatherAtMs != 0L && now - lastWeatherAtMs < WEATHER_FRESH_MS) return
        weatherInFlight = true
        if (force || b.tvTemperature.text.toString().startsWith("--")) {
            b.tvWeatherCondition.text = "Locating • Fetching weather..."
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val weather = try {
                LocationWeatherHelper.fetchWeather(requireContext())
            } finally {
                weatherInFlight = false
            }
            if (_binding != null && weather != null) {
                lastWeatherAtMs = now
                applyWeatherToCard(weather)
            } else if (_binding != null) {
                binding.tvWeatherCondition.text = "Live Weather • Tap to retry"
            }
        }
    }

    /** The Network tile shows the real state of the device network: devices online, or what's needed to join. */
    private fun bindNetworkTile() {
        val mgr = com.jarvis.assistant.udn.UdnManager.get(requireContext().applicationContext)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                mgr.state.collect { st ->
                    if (_binding == null) return@collect
                    val online = st.devices.count { it.isAuthorized && it.online }
                    binding.tvHomeNetworkStatus.text = when {
                        !st.configured || !com.jarvis.assistant.auth.AuthManager.isSignedIn -> "Sign in"
                        !st.enrolled -> "Join"
                        !st.authorized -> "Joining"
                        else -> "$online online"
                    }
                }
            }
        }
    }

    private var statusPulse: android.animation.ObjectAnimator? = null
    private var liveErrorGen = 0

    /** Cards rise in one after another from the bottom, so Home feels alive when it opens. */
    private fun playHomeEntrance() {
        val motionScale = com.jarvis.assistant.util.ResponsiveMotionMetrics.scaleFactor(requireContext())
        val rise = dp((26f * motionScale).toInt()).toFloat()
        val entranceDuration = (460f * (0.9f + motionScale * 0.1f)).toLong().coerceIn(420L, 560L)
        val ordered = listOf(
            binding.layoutTitle, binding.layoutStatusIndicator, binding.cardWeather,
            binding.homeLaunchpad, binding.layoutActionGrid
        )
        ordered.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = rise
            view.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay((120f * motionScale + index * 90f * motionScale).toLong())
                .setDuration(entranceDuration)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .start()
        }
    }

    /** A slow breathing glow on the status dot. Stopped with the view so nothing keeps running behind it. */
    private fun startStatusPulse() {
        statusPulse?.cancel()
        statusPulse = android.animation.ObjectAnimator.ofFloat(binding.dotStatusGlow, View.ALPHA, 1f, 0.35f).apply {
            duration = 1100L
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun updateHomeHeaderAndVoiceStatus() {
        if (_binding == null) return
        val userName = preferences.userName.ifBlank { "Operator" }
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val timeGreeting = when (hour) {
            in 4..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..21 -> "Good evening"
            else -> "Welcome back"
        }
        binding.tvGreeting.text = "$timeGreeting, $userName"

        val currentLang = preferences.language.ifBlank { "Auto" }
        binding.tvQuickLanguageStatus.text = if (currentLang.contains("Auto", ignoreCase = true)) "Auto" else currentLang
    }

    private fun showLanguageDialog() {
        val languages = com.jarvis.assistant.data.model.GeminiConstants.SUPPORTED_LANGUAGES.toTypedArray()
        val currentLang = preferences.language
        val currentIndex = languages.indexOfFirst { it.equals(currentLang, ignoreCase = true) }.let { if (it >= 0) it else 0 }

        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Select Conversation Language")
            .setSingleChoiceItems(languages, currentIndex) { dialog, which ->
                val chosen = languages[which]
                preferences.language = chosen
                binding.tvQuickLanguageStatus.text = chosen
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.collect { snapshot ->
                        renderTaskFallback(snapshot)
                        if (isPageLoaded && !loadedAuroraOrb) {
                            binding.orbWebView.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setWorking(${snapshot != null});", null)
                        }
                    }
                }
                launch {
                    val screenCapture = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance()
                    combine(screenCapture.isSharing, screenCapture.hasReceivedFrame) { sharing, hasFrame -> sharing to hasFrame }
                        .collect { (sharing, hasFrame) ->
                        binding.tvQuickScreenShareStatus.text = when {
                            !sharing -> "Share screen"
                            !hasFrame -> "Starting…"
                            else -> "Stop sharing"
                        }
                        binding.tvQuickScreenShareStatus.setTextColor(
                            if (sharing && hasFrame) toneSuccess()
                            else toneMuted()
                        )
                    }
                }

                launch {
                    combine(
                        viewModel.isSessionOn,
                        viewModel.isMicMuted,
                        viewModel.conversationState,
                        com.jarvis.assistant.background.JarvisConversationService.isStandby
                    ) { isOn, isMuted, state, isStandby ->
                        HomeStatusState(isOn, isMuted, state, isStandby)
                    }.collect { status ->
                        if (!status.isOn) {
                            setOrbState("idle")
                            val activeIdentity = com.jarvis.assistant.identity.AIIdentityManager.currentId(requireContext())
                            val accent = com.jarvis.assistant.util.ThemeManager.getThemeAccentColor()
                            binding.tvListeningStatus.text = "${activeIdentity.displayName} OFF • TAP TO START"
                            binding.tvListeningStatus.setTextColor(toneMuted())
                            binding.tvHoldHint.text = "Tap orb to start • Hold pill for 10 AI Identities"
                            binding.tvHoldHint.visibility = View.VISIBLE
                            binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                if (activeIdentity.isBuiltInLegacy) toneMuted() else accent
                            )
                        } else if (status.isMuted) {
                            setOrbState("idle")
                            binding.tvListeningStatus.text = "MIC MUTED (OFF) • TAP TO TALK"
                            binding.tvListeningStatus.setTextColor(toneError())
                            binding.tvHoldHint.text = "Microphone is muted • Tap mic to unmute"
                            binding.tvHoldHint.visibility = View.VISIBLE
                            binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                toneError()
                            )
                        } else if (status.isStandby) {
                            setOrbState("idle")
                            val activeIdentity = com.jarvis.assistant.identity.AIIdentityManager.currentId(requireContext())
                            binding.tvListeningStatus.text = "STANDBY • SAY 'HEY ${activeIdentity.displayName}'"
                            binding.tvListeningStatus.setTextColor(toneSecondary())
                            binding.tvHoldHint.text = "Listening for wake word • Hold mic to power off"
                            binding.tvHoldHint.visibility = View.VISIBLE
                            binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                toneSecondary()
                            )
                        } else {
                            binding.tvHoldHint.visibility = View.VISIBLE
                            val activeIdentity = com.jarvis.assistant.identity.AIIdentityManager.currentId(requireContext())
                            when (status.state) {
                                ConversationState.LISTENING -> {
                                    setOrbState("listening")
                                    binding.tvListeningStatus.text = "${activeIdentity.displayName} • LISTENING..."
                                    binding.tvListeningStatus.setTextColor(toneSuccess())
                                    binding.tvHoldHint.text = "Speak now • Tap to mute • Hold to power off"
                                    binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                        toneSuccess()
                                    )
                                }
                                ConversationState.SPEAKING -> {
                                    setOrbState("speaking")
                                    binding.tvListeningStatus.text = "${activeIdentity.displayName} SPEAKING..."
                                    binding.tvListeningStatus.setTextColor(toneAccent())
                                    binding.tvHoldHint.text = "Tap mic to interrupt"
                                    binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                        toneAccent()
                                    )
                                }
                                ConversationState.THINKING -> {
                                    val taskActive = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null
                                    setOrbState(if ((loadedElepticalOrb || loadedAlphaOrb || loadedUltronOrb) && taskActive) "working" else "thinking")
                                    binding.tvListeningStatus.text = if ((loadedElepticalOrb || loadedAlphaOrb || loadedUltronOrb) && taskActive) "WORKING..." else "${activeIdentity.displayName} THINKING..."
                                    binding.tvListeningStatus.setTextColor(toneWarning())
                                    binding.tvHoldHint.text = "Processing request..."
                                    binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                        toneWarning()
                                    )
                                }
                                ConversationState.IDLE -> {
                                    val taskActive = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null
                                    setOrbState(if ((loadedElepticalOrb || loadedAlphaOrb || loadedUltronOrb) && taskActive) "working" else "idle")
                                    binding.tvListeningStatus.text = if ((loadedElepticalOrb || loadedAlphaOrb || loadedUltronOrb) && taskActive) "WORKING..." else "${activeIdentity.displayName} • READY"
                                    binding.tvListeningStatus.setTextColor(toneSuccess())
                                    binding.tvHoldHint.text = "Tap to mute • Hold to power off"
                                    binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                        toneSuccess()
                                    )
                                }
                            }
                        }
                    }
                }

                launch {
                    com.jarvis.assistant.identity.AIIdentityManager.activeIdentity.collect { id ->
                        syncActiveIdentityHud(id)
                    }
                }
                launch {
                    com.jarvis.assistant.identity.AIIdentityManager.stateMachine.snapshot.collect { snap ->
                        if (showingIdentityHud) identityHudView?.setIdentityState(snap.state)
                    }
                }
                launch {
                    com.jarvis.assistant.identity.AIIdentityManager.audioSignal.collect { frame ->
                        if (showingIdentityHud) identityHudView?.submitAudioSignal(frame)
                    }
                }
                launch {
                    com.jarvis.assistant.identity.AIIdentityManager.hudSettings.collect { cfg ->
                        identityHudView?.configure(
                            quality = cfg.quality,
                            intensity = cfg.intensity,
                            audioReactiveEnabled = cfg.audioReactiveEnabled,
                            preview = false
                        )
                    }
                }

                launch {
                    viewModel.audioFrequency.collect { freq ->
                        val amp = freq.amplitude
                        val bass = freq.bass
                        val high = freq.high
                        pushExternalAudio(amp, bass, high)
                    }
                }

                launch {
                    viewModel.liveError.collect { error ->
                        if (error == null) {
                            hideLiveErrorOverlay()
                        } else {
                            showLiveErrorOverlay()
                            binding.tvLiveErrorTitle.text = error.title
                            binding.tvLiveErrorMessage.text = error.message
                            binding.btnFixLiveError.text = error.actionText
                            val fixFill = com.jarvis.assistant.ui.chat.ChatThemeColors.attr(
                                requireContext(),
                                R.attr.themeAccent1,
                                com.jarvis.assistant.ui.chat.ChatThemeColors.accent(requireContext())
                            )
                            binding.btnFixLiveError.setTextColor(
                                com.jarvis.assistant.ui.chat.ChatThemeColors.onColor(fixFill)
                            )

                            when (error.errorCode) {
                                "API_KEY_INVALID", "API_KEY_MISSING", "CUSTOM_PROVIDER_BLOCKED" -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_warning)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(toneError())
                                    binding.tvLiveErrorTitle.setTextColor(toneError())
                                    binding.btnFixLiveError.setOnClickListener {
                                        startActivity(Intent(requireContext(), com.jarvis.assistant.ui.settings.ApiConnectionActivity::class.java))
                                    }
                                }
                                "ACCESSIBILITY_DISABLED" -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_settings_shield)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(toneWarning())
                                    binding.tvLiveErrorTitle.setTextColor(toneWarning())
                                    binding.btnFixLiveError.setOnClickListener {
                                        PermissionHelper.openAccessibilitySettings(requireContext())
                                    }
                                }
                                "PERMISSIONS_MISSING" -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_settings_shield)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(toneWarning())
                                    binding.tvLiveErrorTitle.setTextColor(toneWarning())
                                    binding.btnFixLiveError.setOnClickListener {
                                        startActivity(Intent(requireContext(), com.jarvis.assistant.ui.permission.PermissionActivity::class.java))
                                    }
                                }
                                else -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_warning)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(toneError())
                                    binding.tvLiveErrorTitle.setTextColor(toneError())
                                    binding.btnFixLiveError.setOnClickListener {
                                        (activity as? MainActivity)?.handleMicOrOrbClick()
                                    }
                                }
                            }
                        }
                    }
                }

                launch {
                    viewModel.connectionStatus.collect { status ->
                        if (status.startsWith("ERROR")) {
                            binding.tvListeningStatus.text = status
                            binding.dotStatusGlow.backgroundTintList = ColorStateList.valueOf(
                                toneError()
                            )
                        }
                    }
                }
            }
        }
    }

    private fun showLiveErrorOverlay() {
        if (_binding == null) return
        val card = binding.cardLiveError
        if (card.visibility == View.VISIBLE && card.alpha == 1f) return
        liveErrorGen++ // cancels the end action of a hide that is still running, so it cannot hide the card we are showing
        card.alpha = 0f
        card.scaleX = 0.85f
        card.scaleY = 0.85f
        card.visibility = View.VISIBLE
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.15f))
            .start()
    }

    private fun hideLiveErrorOverlay(onEnd: (() -> Unit)? = null) {
        if (_binding == null) {
            onEnd?.invoke()
            return
        }
        val card = binding.cardLiveError
        if (card.visibility != View.VISIBLE) {
            onEnd?.invoke()
            return
        }
        val gen = ++liveErrorGen
        card.animate()
            .alpha(0f)
            .scaleX(0.85f)
            .scaleY(0.85f)
            .setDuration(180)
            .withEndAction {
                if (_binding != null && gen == liveErrorGen) {
                    card.visibility = View.GONE
                }
                if (gen == liveErrorGen) onEnd?.invoke()
            }
            .start()
    }

    private fun createTaskFallbackPanel() {
        val root = binding.root as? androidx.constraintlayout.widget.ConstraintLayout ?: return
        val ctx = requireContext()
        val accent = com.jarvis.assistant.ui.chat.ModeMotionKind.DEVELOP.accent(ctx)
        val panel = android.widget.LinearLayout(ctx).apply {
            id = View.generateViewId()          // ConstraintSet.clone(root) throws for any child without an id
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            // One calm hairline card in live theme colours (zero static hex).
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(
                        com.jarvis.assistant.ui.chat.ChatThemeColors.sheetSurfaceColor(ctx), 248
                    )
                )
                setStroke(dp(1), com.jarvis.assistant.ui.chat.ChatThemeColors.cardBorder(ctx))
            }
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }
        panel.addView(android.widget.TextView(ctx).apply {
            text = "JARVIS  ·  AGENT"
            textSize = 9.5f
            letterSpacing = 0.16f
            typeface = com.jarvis.assistant.util.JarvisFonts.semibold
            setTextColor(accent)
        })
        // Goal + percent only, kept in taskFallbackText. Written steps live
        // only under the top pet in chat — never duplicated here.
        val details = android.widget.TextView(ctx).apply {
            textSize = 13f
            setTextColor(com.jarvis.assistant.ui.chat.ChatThemeColors.textPrimary(ctx))
            maxLines = 5
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(dp(2).toFloat(), 1.08f)
        }
        panel.addView(details, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Thin progress line, kept in the panel tag.
        val flow = com.jarvis.assistant.ui.chat.ModeFlowStripView(ctx)
        panel.tag = arrayOf(flow)
        panel.addView(flow, android.widget.LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(12) })
        panel.addView(android.widget.Button(ctx).apply {
            text = "Enable floating overlay"
            isAllCaps = false
            textSize = 13f
            setTextColor(accent)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 22))
                setStroke(dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 80))
            }
            setOnClickListener {
                try {
                    startActivity(android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:${requireContext().packageName}")
                    ))
                } catch (_: Exception) {
                    android.widget.Toast.makeText(requireContext(), "Open Android Settings → Apps → JARVIS → Display over other apps.", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }, android.widget.LinearLayout.LayoutParams(-2, dp(44)).apply { topMargin = dp(12) })
        val params = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(0, -2).apply {
            startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            topMargin = dp(70)
            marginStart = dp(16)
            marginEnd = dp(16)
        }
        root.addView(panel, params)
        taskFallbackPanel = panel
        taskFallbackText = details
    }

    private fun renderTaskFallback(snapshot: com.jarvis.assistant.automation.agent.AgentTaskSnapshot?) {
        val panel = taskFallbackPanel ?: return
        val show = snapshot != null && !android.provider.Settings.canDrawOverlays(requireContext())
        val wasShown = panel.visibility == View.VISIBLE
        panel.visibility = if (show) View.VISIBLE else View.GONE
        if (!show || snapshot == null) return
        if (!wasShown && com.jarvis.assistant.ui.chat.GlassMotion.animationsOn(panel)) {
            panel.alpha = 0f
            panel.translationY = -dp(8).toFloat()
            panel.animate().alpha(1f).translationY(0f)
                .setDuration(320L)
                .setInterpolator(com.jarvis.assistant.ui.chat.ModeMotion.emphasizedInterpolator())
                .start()
        }
        val ctx = requireContext()
        val kind = com.jarvis.assistant.ui.chat.ModeMotionKind.DEVELOP
        val accent = kind.accent(ctx)
        val completed = snapshot.steps.count {
            it.status == com.jarvis.assistant.automation.agent.TaskStepStatus.COMPLETED
        }
        val currentStatus = snapshot.steps.firstOrNull { it.stepId == snapshot.currentStepId }?.status
        val phase = when {
            snapshot.steps.isNotEmpty() && completed == snapshot.steps.size ->
                com.jarvis.assistant.ui.chat.ChecklistPhase.DONE
            currentStatus in setOf(
                com.jarvis.assistant.automation.agent.TaskStepStatus.BLOCKED,
                com.jarvis.assistant.automation.agent.TaskStepStatus.FAILED,
                com.jarvis.assistant.automation.agent.TaskStepStatus.CANCELLED
            ) -> com.jarvis.assistant.ui.chat.ChecklistPhase.FAILED
            currentStatus == com.jarvis.assistant.automation.agent.TaskStepStatus.WAITING_FOR_UI ->
                com.jarvis.assistant.ui.chat.ChecklistPhase.INTERRUPTED
            else -> com.jarvis.assistant.ui.chat.ChecklistPhase.RUNNING
        }
        val views = panel.tag as? Array<*>
        (views?.getOrNull(0) as? com.jarvis.assistant.ui.chat.ModeFlowStripView)?.bind(
            kind,
            com.jarvis.assistant.ui.chat.ModeMotion.phaseColor(ctx, phase, accent),
            phase == com.jarvis.assistant.ui.chat.ChecklistPhase.RUNNING,
            snapshot.progressPercentage.coerceIn(0, 100)
        )
        // Goal + percent only: no step titles, rows or counts outside the pet.
        taskFallbackText?.text = buildString {
            append(snapshot.originalGoal.ifBlank { "Working on your task" })
            append("\n${snapshot.progressPercentage.coerceIn(0, 100)}%")
        }
    }

    private fun ensureIdentityHudStage() {
        val b = _binding ?: return
        if (identityHudView != null) return
        val hud = com.jarvis.assistant.identity.hud.IdentityHudView(requireContext()).apply {
            id = View.generateViewId()
            visibility = View.GONE
            isClickable = true
            contentDescription = "Active AI Identity HUD — tap to talk, long press to open Modes"
            setOnClickListener {
                if (viewModel.isSessionOn.value) viewModel.toggleMicMute() else viewModel.toggleSession()
            }
            setOnLongClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                com.jarvis.assistant.identity.ui.ModesActivity.open(requireContext())
                true
            }
        }
        val cfg = com.jarvis.assistant.identity.AIIdentityManager.hudSettings(requireContext())
        hud.configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
        hud.setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = true)
        b.orbContainer.addView(
            hud,
            android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.Gravity.CENTER
            )
        )
        identityHudView = hud
        syncActiveIdentityHud(com.jarvis.assistant.identity.AIIdentityManager.currentId(requireContext()))
    }

    private fun syncActiveIdentityHud(id: com.jarvis.assistant.identity.AIIdentityId) {
        val b = _binding ?: return
        b.tvHomeModesStatus.text = "Active: ${id.displayName}"
        val hud = identityHudView ?: return
        val useNativeHud = !AIIdentityRegistrySafe.preservesOrb(id)
        showingIdentityHud = useNativeHud
        if (useNativeHud) {
            // Pause & hide WebView orb so GPU never double-renders on mid-range hardware
            b.orbWebView.visibility = View.GONE
            b.orbWebView.onPause()
            b.orbHaloRing.visibility = View.GONE
            val cfg = com.jarvis.assistant.identity.AIIdentityManager.hudSettings(requireContext())
            if (hud.visibility == View.VISIBLE) {
                hud.transitionToIdentity(id, playDeactivation = cfg.deactivationEffectsEnabled, playActivation = cfg.activationEffectsEnabled)
            } else {
                hud.setIdentity(id, playActivation = cfg.activationEffectsEnabled)
            }
            hud.visibility = View.VISIBLE
            hud.resumeRendering()
        } else {
            hud.pauseRendering()
            hud.visibility = View.GONE
            b.orbWebView.visibility = View.VISIBLE
            b.orbWebView.onResume()
            tintOrbHalo()
        }
    }

    private object AIIdentityRegistrySafe {
        fun preservesOrb(id: com.jarvis.assistant.identity.AIIdentityId): Boolean =
            com.jarvis.assistant.identity.AIIdentityRegistry.get(id).preservesExistingOrbOnHome
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val WEATHER_FRESH_MS = 10 * 60_000L
    }

    override fun onDestroyView() {
        super.onDestroyView()
        identityHudView?.pauseRendering()
        identityHudView = null
        showingIdentityHud = false
        statusPulse?.cancel()
        statusPulse = null
        lastWeatherAtMs = 0L
        weatherInFlight = false
        liveErrorGen++
        // The orb is a full WebGL page. Left attached it keeps its GPU context and memory alive after Home is gone
        // (it leaked on every rotation or theme change), so it is stopped, detached and destroyed with the view.
        _binding?.orbWebView?.let { wv ->
            wv.stopLoading()
            wv.setOnTouchListener(null)
            wv.loadUrl("about:blank")
            (wv.parent as? android.view.ViewGroup)?.removeView(wv)
            wv.removeAllViews()
            wv.destroy()
        }
        // A newly-created WebView starts on the built-in page; force the selected
        // optional orb to be loaded again when Home is recreated.
        isPageLoaded = false
        loadedAuroraOrb = false
        loadedCrystalOrb = false
        loadedUltronOrb = false
        loadedElepticalOrb = false
        _binding = null
    }
}

private data class HomeStatusState(
    val isOn: Boolean,
    val isMuted: Boolean,
    val state: ConversationState,
    val isStandby: Boolean
)
