package com.jarvis.assistant.ui.weather

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.TextUtils
import android.text.format.DateUtils
import android.transition.TransitionManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisAtmosphericScreen
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.LocationWeatherHelper
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.PollenItem
import com.jarvis.assistant.util.PollenReport
import com.jarvis.assistant.util.Sky
import com.jarvis.assistant.util.ThemeManager
import com.jarvis.assistant.util.WeatherAlert
import com.jarvis.assistant.util.WeatherCache
import com.jarvis.assistant.util.WeatherExtras
import com.jarvis.assistant.util.WeatherKeys
import com.jarvis.assistant.util.WeatherReport
import com.jarvis.assistant.util.WeatherRepository
import com.jarvis.assistant.util.WeatherText
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Jarvis Weather: 120fps atmospheric forecast screen opened by long-pressing the Home weather card.
 * Fully synchronised with [ThemeManager] and [WeatherTheme], featuring responsive 320dp..600dp+ layouts,
 * scrubbable charts, AI meteorological analysis, gyroscope tilt parallax, and offline-first caching.
 */
class WeatherActivity : AppCompatActivity(), JarvisHandlesInsets, JarvisAtmosphericScreen, SensorEventListener {

    private lateinit var cfg: WeatherSettings
    private lateinit var pal: WeatherTheme.Palette
    private lateinit var sheets: WeatherSheets
    private var themeSig = ""

    private lateinit var scene: WeatherSceneView
    private lateinit var header: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var starIcon: IconView
    private lateinit var aiIcon: IconView
    private lateinit var refreshIcon: IconView
    private lateinit var slidersIcon: IconView
    private lateinit var placesScroll: HorizontalScrollView
    private lateinit var placesRow: LinearLayout
    private lateinit var navScroll: HorizontalScrollView
    private lateinit var navRow: LinearLayout
    private lateinit var pullOrb: PullRefreshOrbView
    private lateinit var scroll: WeatherScrollView
    private lateinit var content: LinearLayout

    private class WeatherScrollView(ctx: Context) : ScrollView(ctx) {
        var downX = 0f
        var downY = 0f
        var startedAtTop = false
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = ev.x
                downY = ev.y
                startedAtTop = scrollY <= 0
            }
            return super.onInterceptTouchEvent(ev)
        }
    }

    private var report: WeatherReport? = null
    private var loadedAt = 0L
    private var loadJob: Job? = null
    private var extrasJob: Job? = null
    private var alerts: List<WeatherAlert>? = null
    private var pollen: PollenReport? = null
    private var pollenLoaded = false
    private var alertsHolder: LinearLayout? = null
    private var pollenHolder: LinearLayout? = null

    private var heroView: View? = null
    private val sectionViews = LinkedHashMap<Section, View>()
    private val navChips = LinkedHashMap<Section, TextView>()
    private var activeSection: Section? = null
    private var collapsed = false
    private var lastHeroTemp: Int? = null
    private var spinAnim: ObjectAnimator? = null
    private var statusPulseAnim: ObjectAnimator? = null
    private var heroTempAnim: ValueAnimator? = null
    private var isRefreshing = false

    private var hourlyMode = HourlyChartView.Mode.TEMP
    private var hourlySelectedIdx = 0

    private var previewSky: Sky? = null
    private var previewPhase: WeatherSceneView.Phase? = null

    private var radarWeb: WebView? = null
    private var radarKey = ""

    private var tts: TextToSpeech? = null
    private var speaking = false
    private var speakWave: VoiceWaveView? = null
    private var speakLabel: TextView? = null

    private var sensorMgr: SensorManager? = null
    private var accelSensor: Sensor? = null
    private var tiltBaseY: Float? = null

    private val pendingReveal = ArrayList<View>()
    private var footerView: View? = null

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        load(useDevice = true)
    }

    // =============================================================== lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ThemeManager.applyTheme(this)
        cfg = WeatherSettings(this)
        pal = WeatherTheme.palette(this, cfg)
        themeSig = WeatherTheme.signature()
        sheets = WeatherSheets(this, cfg, lifecycleScope, { pal }, ::haptic)

        sensorMgr = getSystemService(SENSOR_SERVICE) as? SensorManager
        accelSensor = sensorMgr?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val root = FrameLayout(this)
        scene = WeatherSceneView(this).also {
            it.animationsEnabled = cfg.animated
            root.addView(it, MATCH_PARENT, MATCH_PARENT)
        }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header = buildHeader()
        column.addView(header, MATCH_PARENT, WRAP_CONTENT)

        placesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(4))
        }
        placesScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.GONE
            addView(placesRow)
        }
        column.addView(placesScroll, MATCH_PARENT, WRAP_CONTENT)

        navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(8))
        }
        navScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.GONE
            addView(navRow)
        }
        column.addView(navScroll, MATCH_PARENT, WRAP_CONTENT)

        val bodyHost = FrameLayout(this)
        pullOrb = PullRefreshOrbView(this).apply {
            accent = pal.accent
            visibility = View.GONE
        }
        scroll = WeatherScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val compact = resources.configuration.screenWidthDp < 360
        val sidePad = if (compact) dp(10) else dp(14)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sidePad, dp(4), sidePad, dp(36))
        }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        bodyHost.addView(scroll, MATCH_PARENT, MATCH_PARENT)
        bodyHost.addView(
            pullOrb,
            FrameLayout.LayoutParams(dp(40), dp(40)).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        )
        column.addView(bodyHost, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(column, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val bars = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            val hPad = if (resources.configuration.screenWidthDp < 380) dp(8) else dp(12)
            header.setPadding(hPad, bars.top + dp(6), hPad, dp(6))
            scroll.setPadding(bars.left, 0, bars.right, bars.bottom)
            ins
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> onScrolled(y) }
        installPullToRefresh()

        seedInitialState()
        load(useDevice = cfg.placeName == null, silent = report != null)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && ::scene.isInitialized && cfg.animated) {
            scene.triggerTouchPulse(ev.x, ev.y)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        val sigNow = WeatherTheme.signature()
        if (sigNow != themeSig) {
            themeSig = sigNow
            ThemeManager.applyTheme(this)
            pal = WeatherTheme.palette(this, cfg)
            restyleChrome()
            if (report != null) render(animate = false)
        }
        scene.setRunning(true)
        radarWeb?.onResume()
        registerTiltSensor()
        updateSubtitle()
    }

    override fun onPause() {
        scene.setRunning(false)
        radarWeb?.onPause()
        sensorMgr?.unregisterListener(this)
        super.onPause()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        extrasJob?.cancel()
        tts?.stop()
        tts?.shutdown()
        tts = null
        spinAnim?.cancel()
        statusPulseAnim?.cancel()
        heroTempAnim?.cancel()
        radarWeb?.destroy()
        radarWeb = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::content.isInitialized) {
            val compact = newConfig.screenWidthDp < 360
            val sidePad = if (compact) dp(10) else dp(14)
            content.setPadding(sidePad, dp(4), sidePad, dp(36))
        }
        if (::aiIcon.isInitialized) {
            applyResponsiveHeaderLayout(newConfig.screenWidthDp)
        }
        if (report != null) render(animate = false)
    }

    // =============================================================== sensor tilt parallax
    private fun registerTiltSensor() {
        sensorMgr?.unregisterListener(this)
        tiltBaseY = null
        if (cfg.tiltParallax && cfg.animated) {
            accelSensor?.let { sensorMgr?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        } else if (::scene.isInitialized) {
            scene.setTilt(0f, 0f)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!cfg.tiltParallax || !cfg.animated || !::scene.isInitialized) return
        val ax = event.values[0]
        val ay = event.values[1]
        val base = tiltBaseY ?: ay.also { tiltBaseY = it }
        // Slowly adapt baseline pitch so any holding angle feels natural
        tiltBaseY = base + (ay - base) * 0.015f
        val dx = (-ax / 5.5f).coerceIn(-1f, 1f)
        val dy = ((ay - base) / 4.5f).coerceIn(-1f, 1f)
        scene.setTilt(dx, dy)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // =============================================================== pull to refresh
    @SuppressLint("ClickableViewAccessibility")
    private fun installPullToRefresh() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        var pulling = false
        scroll.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    scroll.downX = e.x
                    scroll.downY = e.y
                    scroll.startedAtTop = scroll.scrollY <= 0
                    pulling = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.y - scroll.downY
                    val dx = e.x - scroll.downX
                    if (!pulling && scroll.startedAtTop && scroll.scrollY <= 0 && dy > slop && abs(dy) > abs(dx) * 1.4f && !isRefreshing) {
                        pulling = true
                        pullOrb.visibility = View.VISIBLE
                    }
                    if (pulling) {
                        val frac = ((dy - slop) / dp(110).toFloat()).coerceIn(0f, 1.25f)
                        val prevReady = pullOrb.pullFrac >= 1f
                        pullOrb.pullFrac = frac
                        pullOrb.translationY = (frac * dp(18)).coerceAtMost(dp(22).toFloat())
                        if (!prevReady && frac >= 1f) haptic(v)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (pulling) {
                        val trigger = pullOrb.pullFrac >= 1f
                        pulling = false
                        pullOrb.animate().translationY(0f).setDuration(220L).start()
                        if (trigger) {
                            haptic(v, HapticFeedbackConstants.LONG_PRESS)
                            load(useDevice = cfg.placeName == null)
                        } else {
                            pullOrb.pullFrac = 0f
                            pullOrb.visibility = View.GONE
                        }
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    // =============================================================== initial cache / preview
    private fun seedInitialState() {
        val cached = WeatherCache.load(this)
        val wantPlace = cfg.placeName
        val pCity = intent.getStringExtra(WeatherCache.EXTRA_PREVIEW_CITY)
        val cacheMatchesPreview = wantPlace != null || pCity.isNullOrBlank() ||
            cached?.first?.city.equals(pCity, ignoreCase = true)
        if (cached != null && cacheMatchesPreview && (wantPlace == null || cached.first.city.equals(wantPlace, ignoreCase = true))) {
            report = cached.first
            loadedAt = cached.second
            render(animate = true)
            loadExtras(cached.first)
            return
        }

        val pTemp = intent.getDoubleExtra(WeatherCache.EXTRA_PREVIEW_TEMP, Double.NaN)
        val pCond = intent.getStringExtra(WeatherCache.EXTRA_PREVIEW_CONDITION)
        val pSky = intent.getStringExtra(WeatherCache.EXTRA_PREVIEW_SKY)?.let { name ->
            runCatching { Sky.valueOf(name) }.getOrNull()
        }
        if (!pTemp.isNaN() && !pCity.isNullOrBlank()) {
            val sky = pSky ?: Sky.CLEAR
            scene.set(sky, WeatherSceneView.Phase.DAY, WeatherText.moonPhase(LocalDate.now()), pTemp, accent = pal.accent)
            titleView.text = pCity
            subtitleView.text = "Syncing live forecast\u2026"
            showStatus("${cfg.tempStr(pTemp)}  \u2022  ${pCond ?: WeatherText.describe(0)}\nLoading full 10-day radar & forecast\u2026", retry = false)
        } else {
            showStatus("Reading the live sky\u2026", retry = false)
        }
    }

    // =============================================================== header & quick places
    private fun headerIconSizeDp(widthDp: Int): Int = if (widthDp >= 420) 48 else 44
    private fun headerGapDp(widthDp: Int): Int = if (widthDp >= 420) 6 else 4

    private fun iconButton(g: Glyph, desc: String, onClick: () -> Unit) = IconView(this, g, pal.skyInk).apply {
        val wDp = resources.configuration.screenWidthDp
        val sz = dp(headerIconSizeDp(wDp))
        contentDescription = desc
        background = WeatherTheme.pillDrawable(this@WeatherActivity, pal.controlFill, pal.controlBorder, 24f)
        layoutParams = LinearLayout.LayoutParams(sz, sz).also { it.marginStart = dp(headerGapDp(wDp)) }
        setOnClickListener { haptic(it); onClick() }
        springFx()
    }

    private fun applyResponsiveHeaderLayout(widthDp: Int) {
        val sz = dp(headerIconSizeDp(widthDp))
        val gap = dp(headerGapDp(widthDp))
        val backBtn = header.getChildAt(0)
        (backBtn.layoutParams as LinearLayout.LayoutParams).apply {
            width = sz; height = sz; marginStart = 0
        }
        listOf(starIcon, aiIcon, refreshIcon, slidersIcon).forEach { btn ->
            (btn.layoutParams as LinearLayout.LayoutParams).apply {
                width = sz; height = sz; marginStart = gap
            }
        }
        aiIcon.visibility = if (widthDp < 380) View.GONE else View.VISIBLE
        titleView.textSize = if (widthDp < 360) 17f else 19f
        header.requestLayout()
    }

    private fun buildHeader(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val wDp = resources.configuration.screenWidthDp
        addView(iconButton(Glyph.BACK, "Back") { finish() }.also {
            (it.layoutParams as LinearLayout.LayoutParams).marginStart = 0
        })
        val titles = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            contentDescription = "Change location"
            setOnClickListener { haptic(it); openLocationSheet() }
            springFx(0.97f)
        }
        titleView = TextView(context).apply {
            text = "Jarvis Weather"
            textSize = if (wDp < 360) 17f else 19f
            setTextColor(pal.skyInk)
            typeface = WFonts.bold(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            shade()
        }
        subtitleView = TextView(context).apply {
            text = ""
            textSize = 12f
            setTextColor(pal.skyInkSecondary)
            typeface = WFonts.regular(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            shade()
        }
        titles.addView(titleView)
        titles.addView(subtitleView)
        addView(titles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        starIcon = iconButton(Glyph.STAR, "Save this location") { toggleSaved() }
        aiIcon = iconButton(Glyph.SPARKLE, "Ask Jarvis Weather") {
            val r = report
            if (r != null) sheets.showAskJarvisSheet(r, alerts.orEmpty(), pollen)
            else Toast.makeText(this@WeatherActivity, "Forecast is still loading", Toast.LENGTH_SHORT).show()
        }
        aiIcon.visibility = if (wDp < 380) View.GONE else View.VISIBLE
        refreshIcon = iconButton(Glyph.REFRESH, "Refresh forecast") { load(useDevice = cfg.placeName == null) }
        slidersIcon = iconButton(Glyph.SLIDERS, "Customize Weather") { openCustomizeSheet() }
        addView(starIcon)
        addView(aiIcon)
        addView(refreshIcon)
        addView(slidersIcon)
    }

    private fun restyleChrome() {
        val bg = { WeatherTheme.pillDrawable(this, pal.controlFill, pal.controlBorder, 24f) }
        listOf(starIcon, aiIcon, refreshIcon, slidersIcon).forEach {
            it.tint = pal.skyInk
            it.background = bg()
        }
        (header.getChildAt(0) as? IconView)?.let {
            it.tint = pal.skyInk
            it.background = bg()
        }
        pullOrb.accent = pal.accent
        buildSavedPlacesBar()
        styleNav()
    }

    private fun buildSavedPlacesBar() {
        val saved = cfg.saved()
        placesRow.removeAllViews()
        if (saved.isEmpty()) {
            placesScroll.visibility = View.GONE
            return
        }
        placesScroll.visibility = View.VISIBLE

        fun placeChip(labelText: String, active: Boolean, glyph: Glyph? = null, onClick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(12), dp(6), dp(14), dp(6))
            background = WeatherTheme.pillDrawable(
                this@WeatherActivity,
                if (active) WeatherTheme.alpha(pal.accent, 0.36f) else pal.controlFill,
                if (active) pal.accent else pal.controlBorder,
                22f
            )
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) }
            if (glyph != null) {
                addView(IconView(context, glyph, if (active) pal.skyInk else pal.accent), dp(16), dp(16))
            }
            addView(TextView(context).apply {
                text = labelText
                textSize = 12.5f
                setTextColor(pal.skyInk)
                typeface = if (active) WFonts.bold(context) else WFonts.medium(context)
                shade()
                if (glyph != null) setPadding(dp(6), 0, 0, 0)
            })
            setOnClickListener { haptic(it); onClick() }
            springFx()
        }

        val usingDevice = cfg.placeName == null
        placesRow.addView(placeChip("My location", usingDevice, Glyph.PIN) {
            if (!usingDevice) load(useDevice = true)
        })
        saved.forEach { s ->
            val isActive = cfg.placeName.equals(s.name, ignoreCase = true)
            placesRow.addView(placeChip(s.name, isActive) {
                if (!isActive) {
                    cfg.usePlace(s.name, s.lat, s.lon)
                    load(useDevice = false)
                }
            })
        }
        placesRow.addView(placeChip("Search", false, Glyph.SEARCH) { openLocationSheet() })
    }

    private fun openLocationSheet() {
        sheets.showLocationSheet(
            currentCity = report?.city,
            onSelectDevice = { report = null; load(useDevice = true) },
            onSelectPlace = { _, _, _ -> report = null; load(useDevice = false) },
            onSavedChanged = {
                buildSavedPlacesBar()
                val city = report?.city?.ifBlank { "My location" } ?: ""
                starIcon.set(if (city.isNotEmpty() && cfg.isSaved(city)) Glyph.STAR_FILLED else Glyph.STAR)
            }
        )
    }

    private fun openCustomizeSheet() {
        sheets.showCustomizeSheet(
            previewSky = previewSky,
            previewPhase = previewPhase,
            onPreviewChange = { s, ph ->
                previewSky = s
                previewPhase = ph
                render(animate = false)
            },
            onReRender = { anim ->
                pal = WeatherTheme.palette(this, cfg)
                restyleChrome()
                render(animate = anim)
            },
            onAnimationSettingChanged = { on ->
                scene.animationsEnabled = on
                registerTiltSensor()
            }
        )
    }

    private fun toggleSaved() {
        val r = report ?: return
        val name = r.city.ifBlank { "My location" }
        val nowSaved = cfg.toggleSaved(name, r.lat, r.lon)
        starIcon.set(if (nowSaved) Glyph.STAR_FILLED else Glyph.STAR)
        ViewSprings.pop(starIcon, 1.32f, 1f, stiffness = 360f, ratio = 0.45f)
        buildSavedPlacesBar()
        Toast.makeText(this, if (nowSaved) "Saved $name" else "Removed $name", Toast.LENGTH_SHORT).show()
    }

    private fun updateSubtitle() {
        if (!::subtitleView.isInitialized) return
        val r = report
        subtitleView.text = when {
            r == null -> subtitleView.text
            collapsed -> "${cfg.tempStr(r.temp)}  \u2022  ${WeatherText.describe(r.code)}"
            loadedAt > 0L -> "Updated " + DateUtils.getRelativeTimeSpanString(loadedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            else -> "Live atmosphere"
        }
    }

    private fun setRefreshing(on: Boolean) {
        isRefreshing = on
        spinAnim?.cancel()
        if (on) {
            spinAnim = ObjectAnimator.ofFloat(refreshIcon, View.ROTATION, 0f, 360f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        } else {
            refreshIcon.rotation = 0f
            pullOrb.refreshing = false
            pullOrb.pullFrac = 0f
            pullOrb.visibility = View.GONE
        }
    }

    // =============================================================== data loading
    private fun showStatus(msg: String, retry: Boolean) {
        statusPulseAnim?.cancel()
        content.removeAllViews()
        navScroll.visibility = View.GONE
        heroView = null
        sectionViews.clear()
        val tv = TextView(this).apply {
            text = msg
            setTextColor(pal.skyInk)
            textSize = 16f
            gravity = Gravity.CENTER
            typeface = WFonts.medium(context)
            setPadding(dp(24), dp(120), dp(24), 0)
            setLineSpacing(0f, 1.25f)
            shade()
        }
        content.addView(tv, MATCH_PARENT, WRAP_CONTENT)
        if (!retry) {
            statusPulseAnim = ObjectAnimator.ofFloat(tv, View.ALPHA, 0.45f, 1f).apply {
                duration = 950L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        } else {
            content.addView(
                pill("Try again", Glyph.REFRESH) { load(useDevice = cfg.placeName == null) }.also {
                    (it.layoutParams as LinearLayout.LayoutParams).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = dp(20)
                    }
                }
            )
            content.addView(
                pill("Pick a city", Glyph.SEARCH) { openLocationSheet() }.also {
                    (it.layoutParams as LinearLayout.LayoutParams).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = dp(10)
                    }
                }
            )
        }
    }

    private fun load(useDevice: Boolean, silent: Boolean = false) {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            setRefreshing(true)
            if (pullOrb.visibility == View.VISIBLE) pullOrb.refreshing = true
            try {
                val lat: Double
                val lon: Double
                val name: String
                if (useDevice) {
                    if (!PermissionHelper.hasLocationPermission(this@WeatherActivity)) {
                        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        if (report == null) {
                            showStatus("Location permission is needed for local weather.\nOr tap the city title to search any city.", retry = false)
                        }
                        return@launch
                    }
                    val here = LocationWeatherHelper.currentPlace(this@WeatherActivity)
                    if (here != null) {
                        lat = here.first; lon = here.second; name = here.third
                    } else {
                        val pLat = intent.getDoubleExtra("preview_lat", Double.NaN)
                        val pLon = intent.getDoubleExtra("preview_lon", Double.NaN)
                        val pCity = intent.getStringExtra(WeatherCache.EXTRA_PREVIEW_CITY)
                        if (!pLat.isNaN() && !pLon.isNaN() && !pCity.isNullOrBlank()) {
                            lat = pLat; lon = pLon; name = pCity
                        } else {
                            if (report == null) showStatus("Couldn't get your location.\nTap below to search any city instead.", retry = true)
                            return@launch
                        }
                    }
                    cfg.useDevicePlace()
                } else {
                    lat = cfg.placeLat
                    lon = cfg.placeLon
                    name = cfg.placeName ?: ""
                }

                val r = WeatherRepository.fetch(lat, lon, name)
                if (r == null) {
                    if (report == null) showStatus("Couldn't reach the weather service.\nCheck your connection and retry.", retry = true)
                    else if (!silent) Toast.makeText(this@WeatherActivity, "Couldn't refresh. Showing cached data.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                report = r
                loadedAt = System.currentTimeMillis()
                WeatherCache.save(this@WeatherActivity, r)
                alerts = null
                pollen = null
                pollenLoaded = false
                render(animate = !silent)
                loadExtras(r)
            } finally {
                setRefreshing(false)
            }
        }
    }

    private fun loadExtras(r: WeatherReport) {
        extrasJob?.cancel()
        extrasJob = lifecycleScope.launch {
            val smart = WeatherExtras.smartAlerts(r)
            alerts = smart
            alertsHolder?.let { fillAlerts(it) }

            val (official, pol) = WeatherExtras.fetchAll(this@WeatherActivity, r.lat, r.lon)
            alerts = (official + smart).distinctBy { it.title.lowercase(Locale.ROOT) }.sortedByDescending { it.severity }
            alertsHolder?.let { fillAlerts(it) }
            pollen = pol
            pollenLoaded = true
            pollenHolder?.let { fillPollen(it) }
        }
    }

    // =============================================================== scroll effects
    private fun onScrolled(y: Int) {
        scene.setScroll(y.toFloat())
        val hero = heroView
        if (hero != null && hero.height > 0) {
            val f = (y / (hero.height * 0.78f)).coerceIn(0f, 1f)
            hero.alpha = 1f - f
            hero.translationY = y * 0.42f
            hero.scaleX = 1f - 0.1f * f
            hero.scaleY = 1f - 0.1f * f
            val c = y > hero.height * 0.58f
            if (c != collapsed) {
                collapsed = c
                updateSubtitle()
            }
        }
        var cur: Section? = null
        for ((s, v) in sectionViews) {
            if (v.top <= y + dp(90)) cur = s
        }
        if (pendingReveal.isNotEmpty()) revealVisible(initial = false)
        if (cur != activeSection) {
            activeSection = cur
            styleNav()
            cur?.let { navChips[it] }?.let { ch -> ViewSprings.pop(ch, 1.12f, 1f, stiffness = 420f, ratio = 0.45f) }
        }
    }

    private fun styleNav() {
        for ((s, tv) in navChips) {
            val on = s == activeSection
            tv.background = WeatherTheme.pillDrawable(
                this,
                if (on) WeatherTheme.alpha(pal.accent, 0.42f) else pal.controlFill,
                if (on) pal.accent else pal.controlBorder,
                22f
            )
            tv.setTextColor(pal.skyInk)
            tv.typeface = if (on) WFonts.bold(this) else WFonts.medium(this)
        }
        activeSection?.let { navChips[it] }?.let { chip ->
            navScroll.post { navScroll.smoothScrollTo((chip.left - dp(40)).coerceAtLeast(0), 0) }
        }
    }

    private fun scrollTo(s: Section) {
        sectionViews[s]?.let { scroll.smoothScrollTo(0, (it.top - dp(8)).coerceAtLeast(0)) }
    }

    private fun scrollToTop() = scroll.smoothScrollTo(0, 0)

    // =============================================================== render
    private fun phaseOf(r: WeatherReport): WeatherSceneView.Phase {
        val rise = r.sunrise
        val set = r.sunset
        val now = r.updated
        if (rise != null && set != null) {
            if (!now.isBefore(rise.minusMinutes(40)) && now.isBefore(rise.plusMinutes(40))) return WeatherSceneView.Phase.DAWN
            if (!now.isBefore(set.minusMinutes(40)) && now.isBefore(set.plusMinutes(40))) return WeatherSceneView.Phase.DUSK
        }
        return if (r.isDay) WeatherSceneView.Phase.DAY else WeatherSceneView.Phase.NIGHT
    }

    private fun dayFractionOf(r: WeatherReport): Float {
        val rise = r.sunrise ?: return 0.5f
        val set = r.sunset ?: return 0.5f
        val total = Duration.between(rise, set).seconds.coerceAtLeast(1L).toFloat()
        val elapsed = Duration.between(rise, r.updated).seconds.toFloat()
        return (elapsed / total).coerceIn(0f, 1f)
    }

    private fun render(animate: Boolean) {
        val r = report ?: return
        val keepY = scroll.scrollY
        pal = WeatherTheme.palette(this, cfg)
        scene.animationsEnabled = cfg.animated
        val activeSky = previewSky ?: r.sky
        val activePhase = previewPhase ?: phaseOf(r)
        scene.set(
            newSky = activeSky,
            newPhase = activePhase,
            moon = WeatherText.moonPhase(r.updated.toLocalDate()),
            tempC = r.temp,
            windSpeedKmh = r.windKmh,
            dayFraction = dayFractionOf(r),
            accent = pal.accent
        )

        val city = r.city.ifBlank { "My location" }
        titleView.text = city
        starIcon.set(if (cfg.isSaved(city)) Glyph.STAR_FILLED else Glyph.STAR)
        buildSavedPlacesBar()
        collapsed = false
        updateSubtitle()

        statusPulseAnim?.cancel()
        pendingReveal.clear()
        content.removeAllViews()
        sectionViews.clear()
        alertsHolder = null
        pollenHolder = null

        if (previewSky != null || previewPhase != null) {
            content.addView(buildSkyLabBanner(activeSky, activePhase))
        }

        val hero = buildHero(r, activeSky, activePhase)
        heroView = hero
        content.addView(hero)

        for (s in cfg.visibleSections()) {
            val v: View? = when (s) {
                Section.ALERTS -> alertsSection()
                Section.NOWCAST -> nowcastSection(r)
                Section.BRIEFING -> briefingSection(r)
                Section.HOURLY -> hourlySection(r)
                Section.DAILY -> dailySection(r)
                Section.RADAR -> radarSection(r)
                Section.AIR -> airSection(r)
                Section.POLLEN -> pollenSection()
                Section.DETAILS -> detailsSection(r)
                Section.SUNMOON -> sunMoonSection(r)
                Section.INSIGHTS -> insightsSection(r)
                Section.ADVICE -> adviceSection(r)
            }
            if (v != null) {
                content.addView(v)
                sectionViews[s] = v
            }
        }

        val foot = footer()
        footerView = foot
        content.addView(foot)
        buildNav()

        if (animate) {
            scroll.scrollTo(0, 0)
            val list = ArrayList<View>(sectionViews.values)
            list += foot
            prepareReveal(list)
        } else {
            scroll.post {
                scroll.scrollTo(0, keepY)
                playTree(content)
            }
        }
    }

    private fun buildSkyLabBanner(sky: Sky, phase: WeatherSceneView.Phase): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(pal.accent, 0.28f), pal.accent, 18f)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) }
        addView(IconView(context, Glyph.SPARKLE, pal.accent), dp(18), dp(18))
        addView(
            label("Sky Lab: ${sky.name.lowercase().replaceFirstChar { it.uppercase() }} \u2022 ${phase.name.lowercase().replaceFirstChar { it.uppercase() }}", 13f, pal.skyInk, bold = true).apply {
                gravity = Gravity.START
                setPadding(dp(8), 0, dp(8), 0)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        )
        addView(label("Exit", 12f, pal.accent, bold = true))
        setOnClickListener {
            haptic(it)
            previewSky = null
            previewPhase = null
            render(animate = false)
        }
        springFx()
    }

    private fun buildNav() {
        navRow.removeAllViews()
        navChips.clear()
        if (resources.configuration.screenWidthDp < 380) {
            val askChip = pill("Ask Jarvis", Glyph.SPARKLE) {
                val r = report
                if (r != null) sheets.showAskJarvisSheet(r, alerts.orEmpty(), pollen)
                else Toast.makeText(this@WeatherActivity, "Forecast is still loading", Toast.LENGTH_SHORT).show()
            }
            askChip.layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) }
            navRow.addView(askChip)
        }
        val home = pill("Now", null) { scrollToTop() }
        home.layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        navRow.addView(home)

        for (s in sectionViews.keys) {
            val tv = TextView(this).apply {
                text = s.chip
                textSize = 13f
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                minimumWidth = dp(44)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) }
                shade()
                springFx()
                setOnClickListener { haptic(it); scrollTo(s) }
            }
            navChips[s] = tv
            navRow.addView(tv)
        }
        navScroll.visibility = View.VISIBLE
        activeSection = null
        styleNav()
    }

    private fun prepareReveal(views: List<View>) {
        pendingReveal.clear()
        views.forEach { v ->
            v.alpha = 0f
            v.translationY = dp(42).toFloat()
            v.scaleX = 0.96f
            v.scaleY = 0.96f
            if (v.tag == "cascade" && v is ViewGroup) {
                for (i in 1 until v.childCount) v.getChildAt(i).alpha = 0f
            }
            pendingReveal += v
        }
        scroll.post { revealVisible(initial = true) }
    }

    private fun revealVisible(initial: Boolean) {
        val limit = scroll.scrollY + scroll.height - dp(24)
        val atBottom = scroll.height > 0 && (scroll.scrollY + scroll.height >= content.height - dp(4))
        var n = 0
        val it = pendingReveal.iterator()
        while (it.hasNext()) {
            val v = it.next()
            if (!atBottom && v.top > limit) continue
            it.remove()
            val delay = if (initial) (n * 75L).coerceAtMost(600L) else 0L
            n++
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(delay)
                .setDuration(580L)
                .setInterpolator(OvershootInterpolator(0.85f))
                .start()
            v.postDelayed({ playTree(v) }, delay + 220L)
            if (v.tag == "cascade" && v is ViewGroup) {
                for (i in 1 until v.childCount) {
                    val row = v.getChildAt(i)
                    row.translationX = -dp(24).toFloat()
                    row.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setStartDelay(delay + 180L + (i - 1) * 45L)
                        .setDuration(460L)
                        .setInterpolator(DecelerateInterpolator(1.6f))
                        .start()
                }
            }
        }
    }

    // =============================================================== hero
    private fun buildHero(r: WeatherReport, sky: Sky, phase: WeatherSceneView.Phase): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(4), 0, dp(18))

        val icon = WeatherIconView(context).apply {
            set(sky, phase != WeatherSceneView.Phase.NIGHT)
            animated = cfg.animated
            contentDescription = "Weather illustration. Tap for effect."
            setOnClickListener {
                haptic(it)
                bounceBurst()
                ViewSprings.pop(it, 1.18f, 1f, stiffness = 360f, ratio = 0.42f)
                val loc = IntArray(2)
                it.getLocationInWindow(loc)
                scene.triggerTouchPulse(loc[0] + it.width / 2f, loc[1] + it.height / 2f)
            }
        }
        addView(icon, dp(96), dp(96))
        icon.scaleX = 0f; icon.scaleY = 0f; icon.rotation = -26f
        icon.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(850L).setInterpolator(OvershootInterpolator(1.5f)).start()
        if (cfg.animated) {
            val bob = ObjectAnimator.ofFloat(icon, View.TRANSLATION_Y, -dp(5).toFloat(), dp(5).toFloat()).apply {
                duration = 2600L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            icon.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) { bob.cancel() }
            })
        }

        val screenW = resources.configuration.screenWidthDp
        val tempSp = when {
            screenW < 360 -> 74f
            screenW < 420 -> 92f
            else -> 106f
        }
        val tempTv = TextView(context).apply {
            textSize = tempSp
            setTextColor(pal.skyInk)
            typeface = WFonts.thin()
            includeFontPadding = false
            gravity = Gravity.CENTER
            contentDescription = "Temperature. Tap to switch Celsius and Fahrenheit."
            setShadowLayer(dp(12).toFloat(), 0f, dp(2).toFloat(), WeatherTheme.alpha(Color.BLACK, 0.34f))
            setOnClickListener {
                haptic(it)
                cfg.fahrenheit = !cfg.fahrenheit
                ViewSprings.pop(it, 1.08f, 1f, stiffness = 400f, ratio = 0.5f)
                render(animate = false)
            }
        }
        addView(tempTv)
        tempTv.alpha = 0f; tempTv.scaleX = 0.84f; tempTv.scaleY = 0.84f
        tempTv.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(120L).setDuration(720L).setInterpolator(DecelerateInterpolator(1.5f)).start()

        val target = cfg.temp(r.temp)
        val from = lastHeroTemp ?: (target - 8)
        heroTempAnim?.cancel()
        if (cfg.animated) {
            heroTempAnim = ValueAnimator.ofInt(from, target).apply {
                duration = 820L
                interpolator = DecelerateInterpolator()
                addUpdateListener { tempTv.text = "${it.animatedValue}\u00B0" }
                start()
            }
        } else {
            tempTv.text = "$target\u00B0"
        }
        lastHeroTemp = target

        addView(label(WeatherText.describe(r.code), 22f, pal.skyInk, bold = true).also { slideUp(it, 280L) })

        r.today?.let { today ->
            val hiLo = "H ${cfg.tempStr(today.max)}   L ${cfg.tempStr(today.min)}   \u2022   Feels like ${cfg.tempStr(r.feels)}"
            addView(label(hiLo, 14f, pal.skyInkSecondary).apply { setPadding(0, dp(4), 0, dp(8)) }.also { slideUp(it, 360L) })
        }

        val summary = WeatherText.smartSummaryLine(r) { "${cfg.tempDelta(it)}\u00B0" }
        val summaryPill = TextView(context).apply {
            text = summary
            textSize = 12.5f
            setTextColor(pal.skyInk)
            typeface = WFonts.medium(context)
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(pal.accent, 0.22f), pal.panelBorder, 22f)
            shade()
            setOnClickListener {
                haptic(it)
                if (sectionViews.containsKey(Section.BRIEFING)) scrollTo(Section.BRIEFING)
            }
            springFx()
        }
        addView(summaryPill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        popIn(summaryPill, 440L)

        val chipsWrap = FlowWrapLayout(context, hGapDp = 6f, vGapDp = 6f).apply {
            setPadding(0, dp(12), 0, 0)
            var n = 0
            fun addChip(v: View) {
                popIn(v, 500L + n * 70L)
                n++
                addView(v)
            }
            r.air?.let { a ->
                addChip(chip("AQI ${a.aqi} \u2022 ${WeatherText.aqiLabel(a.aqi)}", WeatherText.aqiColor(a.aqi)) {
                    scrollTo(Section.AIR)
                })
            }
            addChip(chip("\uD83D\uDCA7 ${r.humidity}%", pal.skyInk) { scrollTo(Section.DETAILS) })
            addChip(chip("\uD83D\uDCA8 ${cfg.speed(r.windKmh)}", pal.skyInk) { scrollTo(Section.DETAILS) })
            addChip(chip("UV ${r.uv.roundToInt()}", WeatherText.uvColor(r.uv)) { scrollTo(Section.DETAILS) })
            val pTrend = WeatherText.pressureTrend(r)
            addChip(chip("${pTrend.arrow} ${pTrend.label}", pal.accent) { scrollTo(Section.DETAILS) })
        }
        addView(chipsWrap, MATCH_PARENT, WRAP_CONTENT)
    }

    // =============================================================== sections
    private fun alertsSection(): View {
        val h = holder()
        alertsHolder = h
        fillAlerts(h)
        return h
    }

    private fun fillAlerts(h: LinearLayout) {
        h.removeAllViews()
        val list = alerts
        if (list == null) {
            h.addView(banner("Checking live weather alerts\u2026", pal.info, "\u23F3"))
            return
        }
        if (list.isEmpty()) {
            h.addView(banner("No active weather alerts", pal.success, "\u2705"))
            return
        }
        val names = arrayOf("Minor", "Moderate", "Severe", "Extreme")
        val cols = intArrayOf(pal.info, pal.warning, Color.HSVToColor(floatArrayOf(27f, 0.78f, 0.98f)), pal.danger)
        list.forEach { a ->
            val col = cols[a.severity.coerceIn(0, 3)]
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(col, 0.19f), WeatherTheme.alpha(col, 0.62f), 22f)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) }
            }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val warn = label("\u26A0", 18f, col)
            head.addView(warn, LinearLayout.LayoutParams(dp(28), WRAP_CONTENT))
            if (a.severity >= 2 && cfg.animated) {
                val warnAnim = ObjectAnimator.ofFloat(warn, View.ALPHA, 1f, 0.3f).apply {
                    duration = 650L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }
                warn.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) { warnAnim.cancel() }
                })
            }
            head.addView(label(a.title, 16f, pal.skyInk, bold = true).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            head.addView(label(names[a.severity.coerceIn(0, 3)].uppercase(), 10f, col, bold = true).apply {
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(col, 0.22f), Color.TRANSPARENT, 10f)
            })
            box.addView(head)

            val detail = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (a.severity >= 2) View.VISIBLE else View.GONE
            }
            detail.addView(label(a.body, 14f, pal.skyInk).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.15f) })
            if (a.advice.isNotBlank()) {
                detail.addView(label("\u279C  ${a.advice}", 13f, pal.skyInkSecondary).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) })
            }
            detail.addView(label(listOf(a.source, a.period).filter { it.isNotBlank() }.joinToString("  \u2022  "), 11f, pal.skyInkMuted).apply {
                gravity = Gravity.START
                setPadding(0, dp(8), 0, 0)
            })
            box.addView(detail)
            box.setOnClickListener {
                haptic(it)
                TransitionManager.beginDelayedTransition(h)
                detail.visibility = if (detail.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
            box.springFx(0.985f)
            h.addView(box)
        }
        if (h !in pendingReveal) h.post { playTree(h) }
    }

    private fun nowcastSection(r: WeatherReport): View? {
        if (r.nowcast.isEmpty()) return null
        val d = r.nowcast
        val wet = 0.1
        val summaryHead = when {
            d.all { it < wet } -> "No rain expected in the next 6 hours"
            d[0] >= wet -> {
                val end = d.indexOfFirst { it < wet }
                if (end < 0) "Rain continues for the next 6 hours" else "Raining now, easing in about ${end * 15} min"
            }
            else -> {
                val i = d.indexOfFirst { it >= wet }
                "Rain expected in about ${i * 15} min"
            }
        }
        return card("Rain next 6 hours") { b ->
            val headLbl = label(summaryHead, 16f, pal.skyInk, bold = true).apply {
                gravity = Gravity.START
                setPadding(0, 0, 0, dp(4))
            }
            val scrubLbl = label("Touch & slide across bars to inspect 15-min rainfall", 12f, pal.skyInkMuted).apply {
                gravity = Gravity.START
                setPadding(0, 0, 0, dp(8))
            }
            val chart = NowcastView(this).apply {
                data = d
                accent = pal.accent
                onInspect = { idx, mm ->
                    if (idx < 0) {
                        headLbl.text = summaryHead
                        scrubLbl.text = "Touch & slide across bars to inspect 15-min rainfall"
                    } else {
                        val mins = idx * 15
                        val tStr = if (mins == 0) "Now" else "+${mins / 60}h ${mins % 60}m".replace("0h ", "")
                        val level = when {
                            mm < 0.05 -> "Dry"
                            mm < 0.5 -> "Light drizzle"
                            mm < 2.0 -> "Moderate rain"
                            mm < 5.0 -> "Heavy rain"
                            else -> "Downpour"
                        }
                        headLbl.text = "$tStr  \u2022  $level"
                        scrubLbl.text = "Rate: ${cfg.precip(mm)}/hr"
                    }
                }
            }
            b.addView(headLbl)
            b.addView(scrubLbl)
            b.addView(chart, MATCH_PARENT, dp(100))
        }
    }

    private fun briefingSection(r: WeatherReport) = card("\u2728 Jarvis briefing") { b ->
        b.addView(label(WeatherText.briefing(r), 15.5f, pal.skyInk).apply {
            gravity = Gravity.START
            setLineSpacing(0f, 1.2f)
        })

        val bestWin = WeatherText.bestOutdoorWindow(r)
        val uvWin = WeatherText.uvWindow(r)
        if (bestWin != null || uvWin != null) {
            val tags = FlowWrapLayout(this, 6f, 6f).apply { setPadding(0, dp(10), 0, 0) }
            bestWin?.let { w ->
                tags.addView(
                    label(
                        "Best outdoor ${cfg.hour(w.start)}\u2013${cfg.hour(w.end)} (${w.score}/100)",
                        12f,
                        pal.skyInk,
                        bold = true
                    ).apply {
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(pal.success, 0.22f), WeatherTheme.alpha(pal.success, 0.55f), 14f)
                    }
                )
            }
            uvWin?.let { (s, e) ->
                tags.addView(
                    label(
                        "Sunscreen ${cfg.hour(s)}\u2013${cfg.hour(e)}",
                        12f,
                        pal.skyInk,
                        bold = true
                    ).apply {
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(pal.warning, 0.22f), WeatherTheme.alpha(pal.warning, 0.55f), 14f)
                    }
                )
            }
            b.addView(tags)
        }

        val actions = FlowWrapLayout(this, 8f, 8f).apply { setPadding(0, dp(14), 0, 0) }

        val speakBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(14), dp(8), dp(16), dp(8))
            background = WeatherTheme.pillDrawable(this@WeatherActivity, pal.controlFill, pal.accent, 22f)
            val wave = VoiceWaveView(context).apply {
                tint = pal.accent
                active = speaking
            }
            speakWave = wave
            val lbl = TextView(context).apply {
                text = if (speaking) "Stop" else "Read aloud"
                textSize = 13.5f
                setTextColor(pal.skyInk)
                typeface = WFonts.medium(context)
                shade()
                setPadding(dp(8), 0, 0, 0)
            }
            speakLabel = lbl
            addView(wave, dp(22), dp(18))
            addView(lbl)
            setOnClickListener { haptic(it); toggleSpeak(r) }
            springFx()
        }
        actions.addView(speakBtn)

        val askBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = WeatherTheme.badgeDrawable(this@WeatherActivity, pal, 22f)
            addView(IconView(context, Glyph.SPARKLE, pal.onAccent), dp(18), dp(18))
            addView(TextView(context).apply {
                text = "Ask Jarvis"
                textSize = 13.5f
                setTextColor(pal.onAccent)
                typeface = WFonts.bold(context)
                setPadding(dp(8), 0, 0, 0)
            })
            setOnClickListener {
                haptic(it)
                sheets.showAskJarvisSheet(r, alerts.orEmpty(), pollen)
            }
            springFx()
        }
        actions.addView(askBtn)

        actions.addView(pill("Share", Glyph.SHARE) {
            val txt = "${WeatherText.briefing(r)}\n\u2014 Jarvis Weather"
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, txt), "Share forecast"))
        })
        b.addView(actions)
    }

    private fun toggleSpeak(r: WeatherReport) {
        if (speaking) {
            tts?.stop()
            speaking = false
            updateSpeakUi()
            return
        }
        val text = buildString {
            append(WeatherText.briefing(r)); append(" ")
            alerts?.firstOrNull { it.severity >= 1 }?.let { append("Alert: ${it.title}. ${it.advice} ") }
            WeatherText.advice(r).firstOrNull()?.let { append(it) }
        }
        val start = { t: TextToSpeech ->
            t.language = Locale.getDefault()
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onError(id: String?) { runOnUiThread { speaking = false; updateSpeakUi() } }
                override fun onDone(id: String?) { runOnUiThread { speaking = false; updateSpeakUi() } }
            })
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_weather")
            speaking = true
            updateSpeakUi()
        }
        val existing = tts
        if (existing != null) start(existing) else {
            var created: TextToSpeech? = null
            created = TextToSpeech(this) { status ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (status == TextToSpeech.SUCCESS) created?.let { start(it) }
                    else Toast.makeText(this, "Speech synthesis unavailable on this device", Toast.LENGTH_SHORT).show()
                }
            }
            tts = created
        }
    }

    private fun updateSpeakUi() {
        speakWave?.active = speaking
        speakLabel?.text = if (speaking) "Stop" else "Read aloud"
    }

    private fun hourlySection(r: WeatherReport) = card("Hourly forecast") { b ->
        val items = r.hourly.take(48).map {
            HourlyChartView.Item(
                time = it.time,
                temp = it.temp,
                feels = it.feels,
                precip = it.precipProb,
                mm = it.precipMm,
                wind = it.windKmh,
                sky = WeatherText.sky(it.code),
                day = it.isDay,
                windDeg = it.windDeg,
                uv = it.uv
            )
        }
        val chart = HourlyChartView(this).apply {
            this.items = items
            this.mode = hourlyMode
            this.selected = hourlySelectedIdx.coerceIn(0, (items.size - 1).coerceAtLeast(0))
            this.accent = pal.accent
            this.secondary = pal.secondary
            fmtTemp = { cfg.tempStr(it) }
            fmtWind = { "${cfg.speedNum(it).roundToInt()}" }
            fmtHour = { cfg.hour(it) }
        }
        val detail = label("", 13f, pal.skyInk).apply {
            gravity = Gravity.START
            setPadding(dp(4), dp(10), dp(4), 0)
            setLineSpacing(0f, 1.22f)
        }
        fun showDetail(i: Int) {
            hourlySelectedIdx = i
            val it = r.hourly.getOrNull(i) ?: return
            val day = it.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            val rainExtra = if (it.precipMm > 0.0) " (${cfg.precip(it.precipMm)})" else ""
            detail.text = "$day ${cfg.hour(it.time)}  \u2022  ${WeatherText.describe(it.code)}\n" +
                "\uD83C\uDF21 ${cfg.tempStr(it.temp)} (feels ${cfg.tempStr(it.feels)})   \u2614 ${it.precipProb}%$rainExtra   \uD83D\uDCA8 ${cfg.speed(it.windKmh)} ${WeatherText.compass(it.windDeg)}\n" +
                "UV ${it.uv.roundToInt()}   \u2022   Humidity ${it.humidity}%   \u2022   Cloud ${it.cloudCover}%   \u2022   ${cfg.pressure(it.pressure)}"
        }
        chart.onSelect = { showDetail(it) }
        showDetail(chart.selected)

        val modes = listOf(
            "Temp" to HourlyChartView.Mode.TEMP,
            "Feels" to HourlyChartView.Mode.FEELS,
            "Rain" to HourlyChartView.Mode.RAIN,
            "Wind" to HourlyChartView.Mode.WIND,
            "UV" to HourlyChartView.Mode.UV
        )
        val selModeIdx = modes.indexOfFirst { it.second == hourlyMode }.coerceAtLeast(0)
        b.addView(chipRow(modes.map { it.first }, selModeIdx) { idx ->
            hourlyMode = modes[idx].second
            chart.mode = hourlyMode
        })
        b.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(8), 0, 0)
            addView(chart)
        })
        b.addView(detail)
        b.addView(label("Tap or press-and-hold on graph to scrub 48 hours", 11f, pal.skyInkMuted).apply {
            gravity = Gravity.START
            setPadding(dp(4), dp(6), 0, 0)
        })
    }

    private fun dailySection(r: WeatherReport) = card("10-day forecast", cascade = true) { b ->
        val gMin = r.daily.minOf { it.min }.toFloat()
        val gMax = r.daily.maxOf { it.max }.toFloat()
        r.daily.forEachIndexed { i, d ->
            val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(0, dp(8), 0, dp(8))
            }
            val dayName = if (i == 0) "Today" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            row.addView(label(dayName, 14.5f, pal.skyInk, bold = i == 0).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(48), WRAP_CONTENT))
            row.addView(WeatherIconView(this).apply { set(WeatherText.sky(d.code), true) }, dp(28), dp(28))
            row.addView(label(if (d.precipProb >= 15) "${d.precipProb}%" else "", 11f, pal.info, bold = true), LinearLayout.LayoutParams(dp(36), WRAP_CONTENT))
            row.addView(label(cfg.tempStr(d.min), 13.5f, pal.skyInkMuted), LinearLayout.LayoutParams(dp(36), WRAP_CONTENT))
            row.addView(
                RangeBarView(this).apply {
                    set(d.min.toFloat(), d.max.toFloat(), gMin, gMax, 220L + i * 50L, currentVal = if (i == 0) r.temp.toFloat() else null)
                },
                LinearLayout.LayoutParams(0, dp(14), 1f)
            )
            row.addView(label(cfg.tempStr(d.max), 14.5f, pal.skyInk, bold = true), LinearLayout.LayoutParams(dp(40), WRAP_CONTENT))

            val detail = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(dp(4), 0, dp(4), dp(12))
            }
            val dateLabel = "${d.date.dayOfMonth} ${d.date.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}"
            detail.addView(label("${WeatherText.describe(d.code)}  \u2022  $dateLabel  \u2022  Feels ${cfg.tempStr(d.feelsMin)}..${cfg.tempStr(d.feelsMax)}", 13f, pal.skyInk, bold = true).apply {
                gravity = Gravity.START
            })
            val chips = FlowWrapLayout(this, 6f, 6f).apply { setPadding(0, dp(8), 0, 0) }
            fun mini(t: String) = TextView(this).apply {
                text = t
                textSize = 12f
                setTextColor(pal.skyInk)
                shade()
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = WeatherTheme.pillDrawable(this@WeatherActivity, pal.controlFill, pal.panelBorder, 12f)
            }
            chips.addView(mini("\u2614 ${d.precipProb}% (${cfg.precip(d.precipMm)})"))
            chips.addView(mini("\uD83D\uDCA8 ${cfg.speed(d.windMaxKmh)} \u2022 gusts ${cfg.speed(d.windGustMaxKmh)}"))
            chips.addView(mini("UV ${d.uvMax.roundToInt()}"))
            if (d.sunshineSec > 0L) {
                chips.addView(mini("\u2600 ${(d.sunshineSec / 3600L)}h ${(d.sunshineSec % 3600L) / 60L}m sun"))
            }
            detail.addView(chips)
            if (d.sunrise != null && d.sunset != null) {
                detail.addView(label("\u2191 ${cfg.time(d.sunrise)}   \u2193 ${cfg.time(d.sunset)}", 12f, pal.skyInkSecondary).apply {
                    gravity = Gravity.START
                    setPadding(0, dp(8), 0, 0)
                })
            }

            wrap.addView(row)
            wrap.addView(detail)
            wrap.setOnClickListener {
                haptic(it)
                TransitionManager.beginDelayedTransition(b)
                detail.visibility = if (detail.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
            wrap.springFx(0.985f)
            b.addView(wrap)
            if (i < r.daily.lastIndex) {
                b.addView(View(this).apply { setBackgroundColor(WeatherTheme.alpha(pal.skyInk, 0.14f)) }, MATCH_PARENT, 1)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun radarSection(r: WeatherReport) = card("Live rain & cloud radar") { b ->
        val key = "${r.lat},${r.lon},${pal.accent}"
        if (radarWeb == null || radarKey != key) {
            radarWeb?.destroy()
            radarWeb = newRadarWebView(this, r.lat, r.lon, 6, pal.accent)
            radarKey = key
        }
        val web = radarWeb!!
        (web.parent as? ViewGroup)?.removeView(web)
        web.setOnTouchListener { v, e ->
            v.parent?.requestDisallowInterceptTouchEvent(true)
            if (e.action == MotionEvent.ACTION_UP) v.performClick()
            false
        }
        val mapBg = Color.HSVToColor(floatArrayOf(220f, 0.65f, 0.12f))
        val frame = FrameLayout(this).apply {
            clipToOutline = true
            background = WeatherTheme.pillDrawable(this@WeatherActivity, mapBg, pal.panelBorder, 18f)
            addView(web, MATCH_PARENT, MATCH_PARENT)
        }
        b.addView(frame, MATCH_PARENT, dp(310))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        row.addView(label("Radar + IR clouds \u2022 pinch to zoom", 12f, pal.skyInkSecondary).apply {
            gravity = Gravity.START
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(pill("Full screen", Glyph.EXPAND) {
            startActivity(Intent(this, RadarActivity::class.java).putExtra("lat", r.lat).putExtra("lon", r.lon))
        })
        b.addView(row)
    }

    private fun airSection(r: WeatherReport) = card("Air quality") { b ->
        val a = r.air
        if (a == null) {
            b.addView(label("Air quality data is unavailable for this location.", 14f, pal.skyInk).apply { gravity = Gravity.START })
            return@card
        }
        val col = WeatherText.aqiColor(a.aqi)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "${a.aqi}"
            textSize = 54f
            setTextColor(col)
            typeface = WFonts.bold(context)
            includeFontPadding = false
            shade()
        })
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        side.addView(label(WeatherText.aqiLabel(a.aqi), 18f, pal.skyInk, bold = true).apply { gravity = Gravity.START })
        val ratios = listOf("PM2.5" to a.pm25 / 60.0, "PM10" to a.pm10 / 150.0, "Ozone" to a.o3 / 180.0, "NO\u2082" to a.no2 / 200.0, "SO\u2082" to a.so2 / 350.0, "CO" to a.co / 10000.0)
        side.addView(label("Main pollutant: ${ratios.maxByOrNull { it.second }?.first ?: "-"}", 13f, pal.skyInkSecondary).apply { gravity = Gravity.START })
        top.addView(side)
        b.addView(top)

        b.addView(
            SpectrumBarView(this).also { it.set(a.aqi, WeatherTheme.aqiSpectrumStops(pal)) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(30)).apply { topMargin = dp(10) }
        )
        val (general, sensitive) = WeatherText.aqiAdvice(a.aqi)
        b.addView(label(general, 14f, pal.skyInk).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.15f) })
        b.addView(label("Sensitive groups: $sensitive", 13f, pal.skyInkSecondary).apply { gravity = Gravity.START; setPadding(0, dp(4), 0, 0) })

        if (a.trend.size > 3) {
            val trendTitle = sectionLabel("NEXT 24 HOURS  \u2022  TOUCH TO SCRUB")
            b.addView(trendTitle)
            b.addView(SparkAreaView(this).also { sv ->
                sv.set(a.trend, col)
                sv.onInspect = { idx, v ->
                    trendTitle.text = if (idx < 0) {
                        "NEXT 24 HOURS  \u2022  TOUCH TO SCRUB"
                    } else {
                        val tStr = if (idx == 0) "Now" else "+${idx}h"
                        "$tStr  \u2022  AQI $v (${WeatherText.aqiLabel(v)})"
                    }
                }
            }, MATCH_PARENT, dp(94))
        }

        b.addView(sectionLabel("POLLUTANTS (\u00B5g/m\u00B3)"))
        fun row(name: String, v: Double, limit: Double) {
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            l.addView(label(name, 13f, pal.skyInk).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(56), WRAP_CONTENT))
            val f = (v / limit).coerceIn(0.0, 1.0).toFloat()
            val barCol = when {
                f < 0.5f -> pal.success
                f < 0.8f -> pal.warning
                else -> pal.danger
            }
            l.addView(PillBar(this, f, barCol), LinearLayout.LayoutParams(0, dp(8), 1f))
            l.addView(label("%.1f".format(Locale.US, v), 13f, pal.skyInk, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(64), WRAP_CONTENT))
            b.addView(l)
        }
        row("PM2.5", a.pm25, 60.0)
        row("PM10", a.pm10, 150.0)
        row("Ozone", a.o3, 180.0)
        row("NO\u2082", a.no2, 200.0)
        row("SO\u2082", a.so2, 350.0)
        row("CO", a.co, 10000.0)
    }

    private fun pollenSection(): View {
        val h = holder()
        pollenHolder = h
        fillPollen(h)
        return h
    }

    private fun fillPollen(h: LinearLayout) {
        h.removeAllViews()
        h.addView(card("Pollen") { b ->
            val p = pollen
            if (!pollenLoaded) {
                b.addView(label("Checking pollen levels\u2026", 14f, pal.skyInkSecondary).apply { gravity = Gravity.START })
                return@card
            }
            if (p == null) {
                b.addView(label("No pollen data for this location yet.", 15f, pal.skyInk).apply { gravity = Gravity.START })
                if (WeatherKeys.pollen(this).isEmpty()) {
                    b.addView(label("Add a Google Pollen API key for worldwide pollen telemetry.", 13f, pal.skyInkSecondary).apply {
                        gravity = Gravity.START
                        setPadding(0, dp(6), 0, dp(10))
                    })
                    b.addView(pill("Add API key", null) {
                        sheets.showKeysDialog { report?.let { loadExtras(it) } }
                    }.also { (it.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.START })
                }
                return@card
            }
            val cols = intArrayOf(
                pal.success,
                pal.success,
                Color.HSVToColor(floatArrayOf(82f, 0.78f, 0.90f)),
                pal.warning,
                Color.HSVToColor(floatArrayOf(27f, 0.78f, 0.98f)),
                pal.danger
            )
            fun bar(it: PollenItem) = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
                addView(label(it.name, 14f, pal.skyInk).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(92), WRAP_CONTENT))
                addView(PillBar(context, (it.level / 5f).coerceAtLeast(0.04f), cols[it.level.coerceIn(0, 5)]), LinearLayout.LayoutParams(0, dp(8), 1f))
                addView(label(it.category.ifBlank { "-" }, 12f, pal.skyInk, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(84), WRAP_CONTENT))
            }
            p.types.forEach { b.addView(bar(it)) }
            if (p.plants.isNotEmpty()) {
                b.addView(sectionLabel("TOP PLANTS"))
                p.plants.forEach { b.addView(bar(it)) }
            }
            if (p.forecast.size > 1) {
                b.addView(sectionLabel("NEXT DAYS"))
                b.addView(LinearLayout(this).apply {
                    p.forecast.take(5).forEach { d ->
                        addView(LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                            addView(label(d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 12f, pal.skyInkSecondary))
                            addView(TextView(context).apply { text = "\u25CF"; textSize = 22f; setTextColor(cols[d.topLevel.coerceIn(0, 5)]); gravity = Gravity.CENTER })
                            addView(label("${d.topLevel}/5", 11f, pal.skyInk))
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    }
                })
            }
            p.tips.forEach {
                b.addView(label("\u2022  $it", 13f, pal.skyInk).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) })
            }
            b.addView(label("Source: ${p.source}", 11f, pal.skyInkMuted).apply { gravity = Gravity.START; setPadding(0, dp(10), 0, 0) })
        })
        if (h !in pendingReveal) h.post { playTree(h) }
    }

    // ---- responsive bento details grid ----
    private fun gaugeTile(title: String, frac: Float, col: Int, center: String, sub: String, note: String, info: String): LinearLayout =
        tile(title) { b ->
            b.addView(RingGaugeView(this).also { it.set(frac, col, center, sub) }, MATCH_PARENT, dp(108))
            b.addView(label(note, 13f, pal.skyInk, bold = true).apply { maxLines = 2 })
        }.also { t ->
            t.springFx(0.97f)
            t.setOnClickListener {
                haptic(it)
                sheets.showInfo(title, "$center $sub".trim() + "  \u2022  $note", info)
            }
        }

    private fun detailsSection(r: WeatherReport): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(sectionHeader("WEATHER DETAILS"))

        val uvWin = WeatherText.uvWindow(r)
        val uvWinText = uvWin?.let { "\nSun protection advised ${cfg.hour(it.first)}\u2013${cfg.hour(it.second)}." } ?: ""
        val uv = gaugeTile(
            "UV index", (r.uv / 11.0).toFloat(), WeatherText.uvColor(r.uv),
            "${r.uv.roundToInt()}", "of 11+",
            "${WeatherText.uvLabel(r.uv)} \u2022 peak ${r.today?.uvMax?.roundToInt() ?: 0}",
            "UV index measures sunburn-causing radiation. 3+ needs sunscreen; 8+ means unprotected skin burns in under 20 minutes.$uvWinText"
        )

        val wind = tile("Wind") { b ->
            b.addView(CompassView(this).also { it.set(r.windDeg, cfg.speed(r.windKmh), pal.accent, r.windKmh) }, MATCH_PARENT, dp(108))
            b.addView(label("${WeatherText.compass(r.windDeg)} \u2022 gusts ${cfg.speed(r.windGustKmh)}", 12f, pal.skyInk, bold = true).apply { maxLines = 2 })
        }.also {
            it.springFx(0.97f)
            it.setOnClickListener { v ->
                haptic(v)
                sheets.showInfo(
                    "Wind",
                    "${cfg.speed(r.windKmh)} from ${WeatherText.compass(r.windDeg)}",
                    "${WeatherText.windLabel(r.windKmh)}. Peak gusts reach ${cfg.speed(r.windGustKmh)}. Arrow shows airflow direction."
                )
            }
        }

        val hum = gaugeTile(
            "Humidity", r.humidity / 100f, pal.info,
            "${r.humidity}%", "RH", WeatherText.humidityLabel(r.humidity),
            "Relative humidity measures air saturation. Above 70% slows sweat evaporation; below 30% feels dry."
        )

        val d = r.feels - r.temp
        val feelsCol = if (d > 1.5) pal.warning else if (d < -1.5) pal.info else pal.accent
        val feels = gaugeTile(
            "Feels like", ((r.feels + 10) / 55.0).toFloat(), feelsCol,
            cfg.tempStr(r.feels), "",
            if (d > 1.5) "Warmer than actual" else if (d < -1.5) "Colder than actual" else "Close to actual",
            "Combines air temperature, humidity and wind chill into perceived warmth."
        )

        val pTrend = WeatherText.pressureTrend(r)
        val prStr = cfg.pressure(r.pressure)
        val pr = gaugeTile(
            "Pressure", ((r.pressure - 980) / 70.0).toFloat(), pal.secondary,
            prStr.substringBefore(' '), prStr.substringAfter(' ', ""),
            "${pTrend.arrow} ${pTrend.label}",
            "Barometric sea-level pressure (${WeatherText.pressureLabel(r.pressure)}). ${pTrend.hint}"
        )

        val visStr = cfg.dist(r.visibilityKm)
        val vis = gaugeTile(
            "Visibility", (r.visibilityKm / 10.0).toFloat(), pal.info,
            visStr.substringBefore(' '), visStr.substringAfter(' ', ""),
            WeatherText.visibilityLabel(r.visibilityKm),
            "Horizontal sight distance. Under 1 km indicates fog; under 5 km reduces driving clarity."
        )

        val dew = gaugeTile(
            "Dew point", ((r.dewPoint + 5) / 30.0).toFloat(), pal.accent,
            cfg.tempStr(r.dewPoint), "",
            if (r.dewPoint > 20) "Sticky" else if (r.dewPoint > 12) "Comfortable" else "Dry air",
            "Temperature where air reaches 100% saturation. Above 20\u00B0C feels muggy; under 10\u00B0C feels crisp."
        )

        val cl = gaugeTile(
            "Cloud cover", r.cloudCover / 100f, ColorUtils.blendARGB(pal.skyInk, pal.secondary, 0.25f),
            "${r.cloudCover}%", "",
            if (r.cloudCover < 20) "Clear" else if (r.cloudCover < 60) "Partly cloudy" else "Overcast",
            "Fraction of sky covered by clouds. Impacts UV exposure, cooling and stargazing tonight."
        )

        val tiles = listOf(uv, wind, hum, feels, pr, vis, dew, cl)
        val cols = if (resources.configuration.screenWidthDp >= 600) 4 else 2
        tiles.chunked(cols).forEach { chunk ->
            wrap.addView(bentoRow(chunk))
        }
        return wrap
    }

    private fun bentoRow(rowTiles: List<View>): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) }
        rowTiles.forEachIndexed { idx, v ->
            val lp = v.layoutParams as LinearLayout.LayoutParams
            lp.marginStart = if (idx == 0) 0 else dp(5)
            lp.marginEnd = if (idx == rowTiles.lastIndex) 0 else dp(5)
            addView(v)
        }
    }

    // ---- sun & moon ----
    private fun sunMoonSection(r: WeatherReport): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(sectionHeader("SUN & MOON"))
        val rise = r.sunrise
        val set = r.sunset
        wrap.addView(card("Sunrise & sunset") { b ->
            var p = -1f
            if (rise != null && set != null && !r.updated.isBefore(rise) && !r.updated.isAfter(set)) {
                p = Duration.between(rise, r.updated).seconds.toFloat() / Duration.between(rise, set).seconds.coerceAtLeast(1)
            }
            val defaultStatus = when {
                rise == null || set == null -> "Solar timings unavailable"
                r.updated.isBefore(rise) -> "Sun rises in ${fmtDur(Duration.between(r.updated, rise))}"
                r.updated.isBefore(set) -> "Sun sets in ${fmtDur(Duration.between(r.updated, set))}"
                else -> "Sun has set for today"
            }
            val statusView = label(defaultStatus, 16f, pal.skyInk, bold = true).apply { setPadding(0, dp(6), 0, dp(10)) }
            val arc = SunArcView(this).apply {
                set(p, rise?.let { cfg.time(it) } ?: "--", set?.let { cfg.time(it) } ?: "--")
                onScrub = { frac ->
                    if (frac == null || rise == null || set == null) {
                        statusView.text = defaultStatus
                    } else {
                        val totalSec = Duration.between(rise, set).seconds.coerceAtLeast(1L)
                        val at = rise.plusSeconds((totalSec * frac).toLong())
                        val tag = when {
                            frac < 0.12f -> "Morning golden hour"
                            frac > 0.88f -> "Evening golden hour"
                            frac in 0.44f..0.56f -> "Solar peak"
                            else -> "Daylight arc"
                        }
                        statusView.text = "${cfg.time(at)}  \u2022  $tag"
                    }
                }
            }
            b.addView(arc, MATCH_PARENT, dp(126))
            b.addView(statusView)
            if (rise != null && set != null) {
                val len = Duration.between(rise, set)
                val noon = rise.plusSeconds(len.seconds / 2)
                val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                fun mini(a: String, v: String) = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    addView(label(a, 10f, pal.skyInkMuted, bold = true))
                    addView(label(v, 13f, pal.skyInk, bold = true))
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                }
                chips.addView(mini("DAYLIGHT", "${len.toHours()}h ${len.toMinutes() % 60}m"))
                chips.addView(mini("SOLAR NOON", cfg.time(noon)))
                chips.addView(mini("GOLDEN HOUR", cfg.time(set.minusHours(1))))
                b.addView(chips)
            }
            b.addView(label("Drag along the sun arc to scrub daylight hours", 11f, pal.skyInkMuted).apply {
                setPadding(0, dp(8), 0, 0)
            })
        })

        val ph = WeatherText.moonPhase(r.updated.toLocalDate())
        val (full, newM) = WeatherText.nextPhaseDates(r.updated.toLocalDate())
        val moon = tile("Moon") { b ->
            b.addView(MoonView(this).also { it.set(ph) }, MATCH_PARENT, dp(108))
            b.addView(label(WeatherText.moonName(ph), 13f, pal.skyInk, bold = true))
            b.addView(label("${WeatherText.moonIllumination(ph)}% lit", 12f, pal.skyInkSecondary))
        }.also {
            it.springFx(0.97f)
            it.setOnClickListener { v ->
                haptic(v)
                sheets.showInfo(
                    "Moon",
                    WeatherText.moonName(ph),
                    "${WeatherText.moonIllumination(ph)}% illuminated.\nNext full moon: ${fmtDate(full)}\nNext new moon: ${fmtDate(newM)}"
                )
            }
        }

        val dayLen = if (rise != null && set != null) Duration.between(rise, set) else null
        val next = r.daily.getOrNull(1)
        val delta = if (dayLen != null && next?.sunrise != null && next.sunset != null) {
            Duration.between(next.sunrise, next.sunset).seconds - dayLen.seconds
        } else 0L
        val daylight = gaugeTile(
            "Daylight",
            ((dayLen?.seconds ?: 0L) / 86400f),
            pal.warning,
            "${dayLen?.toHours() ?: 0}h",
            "${(dayLen?.toMinutes() ?: 0L) % 60}m",
            if (delta >= 0) "+${delta / 60}m tomorrow" else "${delta / 60}m tomorrow",
            "Length of today's daylight and how much it shifts by tomorrow."
        )
        wrap.addView(bentoRow(listOf(moon, daylight)))
        return wrap
    }

    private fun fmtDur(d: Duration) = if (d.toHours() > 0) "${d.toHours()}h ${d.toMinutes() % 60}m" else "${d.toMinutes()}m"
    private fun fmtDate(d: LocalDate) = "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}"

    // ---- insights / advice ----
    private fun insightsSection(r: WeatherReport) = card("\u2728 Jarvis insights", cascade = true) { b ->
        WeatherText.insights(r).forEach { ins ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(48)
                setPadding(0, dp(8), 0, dp(8))
            }
            val compact = resources.configuration.screenWidthDp < 360
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            l.addView(label(ins.emoji, 20f, pal.skyInk), LinearLayout.LayoutParams(dp(32), WRAP_CONTENT))
            l.addView(label(ins.title, if (compact) 13f else 14f, pal.skyInk).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(if (compact) 92 else 102), WRAP_CONTENT))
            val col = when {
                ins.score >= 75 -> pal.success
                ins.score >= 50 -> pal.warning
                else -> pal.danger
            }
            l.addView(PillBar(this, ins.score / 100f, col), LinearLayout.LayoutParams(0, dp(8), 1f))
            l.addView(label(ins.verdict, if (compact) 11.5f else 12.5f, col, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(if (compact) 74 else 82), WRAP_CONTENT))

            val note = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(dp(34), dp(6), 0, 0)
            }
            note.addView(label(ins.note, 12f, pal.skyInkSecondary).apply { gravity = Gravity.START })
            if (ins.bestTime.isNotBlank()) {
                note.addView(label("Best time: ${ins.bestTime}", 11.5f, pal.accent, bold = true).apply {
                    gravity = Gravity.START
                    setPadding(0, dp(4), 0, 0)
                })
            }
            box.addView(l)
            box.addView(note)
            box.setOnClickListener {
                haptic(it)
                TransitionManager.beginDelayedTransition(b)
                note.visibility = if (note.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
            box.springFx(0.985f)
            b.addView(box)
        }
        b.addView(label("Tap an activity for detailed reasoning & best hours", 11f, pal.skyInkMuted).apply {
            gravity = Gravity.START
            setPadding(0, dp(6), 0, 0)
        })
    }

    private fun adviceSection(r: WeatherReport) = card("What to wear & carry", cascade = true) { b ->
        WeatherText.structuredAdvice(r).forEach { item ->
            val col = when (item.priority) {
                3 -> pal.danger
                2 -> pal.warning
                1 -> pal.accent
                else -> pal.success
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(col, 0.14f), WeatherTheme.alpha(col, 0.38f), 16f)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) }
            }
            row.addView(label(item.iconKey, 20f, pal.skyInk), LinearLayout.LayoutParams(dp(32), WRAP_CONTENT))
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), 0, 0, 0)
                addView(label(item.title, 14f, pal.skyInk, bold = true).apply { gravity = Gravity.START })
                addView(label(item.detail, 12.5f, pal.skyInkSecondary).apply { gravity = Gravity.START; setPadding(0, dp(2), 0, 0) })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            b.addView(row)
        }
    }

    private fun footer(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(16), 0, 0)
        addView(pill("API keys", null) { sheets.showKeysDialog { report?.let { loadExtras(it) } } })
        addView(label("Weather, AQI & pollen: Open-Meteo, NWS, Google Pollen API \u2022 Radar: RainViewer", 11f, pal.skyInkMuted).apply {
            setPadding(dp(12), dp(14), dp(12), 0)
        })
        report?.let {
            addView(label("Updated ${cfg.time(it.updated)}", 11f, pal.skyInkMuted).apply { setPadding(0, dp(4), 0, 0) })
        }
    }

    // =============================================================== UI primitives (100% theme-synced)
    private fun dp(v: Int): Int = WeatherTheme.px(this, v.toFloat())

    private fun haptic(v: View, type: Int = HapticFeedbackConstants.CLOCK_TICK) {
        if (cfg.haptics) v.performHapticFeedback(type)
    }

    private fun <T : TextView> T.shade(): T = apply {
        setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), WeatherTheme.alpha(Color.BLACK, 0.56f))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun View.springFx(downScale: Float = 0.94f) {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> ViewSprings.pop(v, 1f, downScale, stiffness = 520f, ratio = 0.7f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> ViewSprings.pop(v, v.scaleX, 1f)
            }
            false
        }
    }

    private fun popIn(v: View, delay: Long) {
        v.alpha = 0f; v.scaleX = 0.55f; v.scaleY = 0.55f
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(delay).setDuration(480L).setInterpolator(OvershootInterpolator(2.0f)).start()
    }

    private fun slideUp(v: View, delay: Long) {
        v.alpha = 0f; v.translationY = dp(16).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(540L).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        typeface = if (bold) WFonts.bold(context) else WFonts.regular(context)
        shade()
    }

    private fun sectionLabel(t: String) = label(t, 10.5f, pal.skyInkMuted, bold = true).apply {
        gravity = Gravity.START
        letterSpacing = 0.1f
        setPadding(0, dp(14), 0, dp(4))
    }

    private fun sectionHeader(t: String) = label(t, 11f, pal.skyInkSecondary, bold = true).apply {
        gravity = Gravity.START
        letterSpacing = 0.12f
        setPadding(dp(6), dp(4), 0, dp(10))
    }

    private fun chip(text: String, color: Int, onClick: (() -> Unit)? = null) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(color)
        typeface = WFonts.medium(context)
        gravity = Gravity.CENTER
        minimumHeight = dp(44)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = WeatherTheme.pillDrawable(this@WeatherActivity, pal.controlFill, pal.controlBorder, 22f)
        shade()
        if (onClick != null) {
            setOnClickListener { haptic(it); onClick() }
            springFx()
        }
    }

    private fun pill(text: String, glyph: Glyph?, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        background = WeatherTheme.pillDrawable(this@WeatherActivity, pal.controlFill, pal.accent, 22f)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        if (glyph != null) addView(IconView(context, glyph, pal.accent), dp(18), dp(18))
        addView(TextView(context).apply {
            this.text = text
            textSize = 14f
            setTextColor(pal.skyInk)
            typeface = WFonts.medium(context)
            shade()
            if (glyph != null) setPadding(dp(8), 0, 0, 0)
        })
        setOnClickListener { haptic(it); onClick() }
        springFx()
    }

    private fun chipRow(options: List<String>, selected: Int, onSel: (Int) -> Unit): FlowWrapLayout =
        FlowWrapLayout(this, 6f, 6f).apply {
            val tvs = ArrayList<TextView>(options.size)
            fun style(sel: Int) = tvs.forEachIndexed { i, tv ->
                val on = i == sel
                tv.background = WeatherTheme.pillDrawable(
                    this@WeatherActivity,
                    if (on) WeatherTheme.alpha(pal.accent, 0.42f) else pal.controlFill,
                    if (on) pal.accent else pal.controlBorder,
                    18f
                )
                tv.setTextColor(pal.skyInk)
                tv.typeface = if (on) WFonts.bold(context) else WFonts.medium(context)
            }
            options.forEachIndexed { i, o ->
                val tv = TextView(context).apply {
                    text = o
                    textSize = 13f
                    gravity = Gravity.CENTER
                    minimumHeight = dp(44)
                    minimumWidth = dp(44)
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    shade()
                    springFx()
                    setOnClickListener {
                        haptic(it)
                        style(i)
                        onSel(i)
                    }
                }
                tvs += tv
                addView(tv)
            }
            style(selected)
        }

    private fun banner(text: String, color: Int, emoji: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(16), dp(11), dp(16), dp(11))
        background = WeatherTheme.pillDrawable(this@WeatherActivity, WeatherTheme.alpha(color, 0.17f), WeatherTheme.alpha(color, 0.48f), 20f)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) }
        addView(label(emoji, 16f, color), LinearLayout.LayoutParams(dp(30), WRAP_CONTENT))
        addView(label(text, 14f, pal.skyInk, bold = true).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private fun holder() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card(title: String, cascade: Boolean = false, fill: (LinearLayout) -> Unit): LinearLayout = LinearLayout(this).apply {
        if (cascade) tag = "cascade"
        orientation = LinearLayout.VERTICAL
        background = WeatherTheme.cardDrawable(this@WeatherActivity, pal, cornerDp = 22f)
        val pad = if (resources.configuration.screenWidthDp < 360) dp(14) else dp(18)
        setPadding(pad, dp(16), pad, dp(18))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) }
        addView(label(title.uppercase(), 11f, pal.skyInkSecondary, bold = true).apply {
            gravity = Gravity.START
            letterSpacing = 0.1f
            setPadding(0, 0, 0, dp(10))
        })
        fill(this)
    }

    private fun tile(title: String, fill: (LinearLayout) -> Unit): LinearLayout = card(title, false, fill).also {
        (it.layoutParams as LinearLayout.LayoutParams).apply {
            width = 0
            weight = 1f
            bottomMargin = 0
        }
        val pad = if (resources.configuration.screenWidthDp < 360) dp(10) else dp(14)
        it.setPadding(pad, dp(14), pad, dp(14))
    }
}
