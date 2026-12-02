package com.jarvis.assistant.ui.weather

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.InputType
import android.text.format.DateUtils
import android.transition.TransitionManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.util.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Jarvis Weather: the full forecast screen, opened by long-pressing the Home weather card. */
class WeatherActivity : AppCompatActivity(), JarvisHandlesInsets {

    private lateinit var cfg: WeatherSettings
    private lateinit var scene: WeatherSceneView
    private lateinit var header: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var starIcon: IconView
    private lateinit var refreshIcon: IconView
    private lateinit var navScroll: HorizontalScrollView
    private lateinit var navRow: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout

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

    private var radarWeb: android.webkit.WebView? = null
    private var radarKey = ""

    private var tts: TextToSpeech? = null
    private var speaking = false
    private var speakIcon: IconView? = null
    private var speakLabel: TextView? = null

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { load(useDevice = true) }

    private val accent get() = cfg.accent

    // =============================================================== lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = WeatherSettings(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false

        val root = FrameLayout(this)
        scene = WeatherSceneView(this).also { it.animationsEnabled = cfg.animated; root.addView(it, MATCH_PARENT, MATCH_PARENT) }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header = buildHeader()
        column.addView(header, MATCH_PARENT, WRAP_CONTENT)

        navRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), dp(2), dp(12), dp(8)) }
        navScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; visibility = View.GONE; addView(navRow) }
        column.addView(navScroll, MATCH_PARENT, WRAP_CONTENT)

        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(32)) }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        column.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(column, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val bars = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            header.setPadding(dp(12), bars.top + dp(6), dp(12), dp(6))
            scroll.setPadding(0, 0, 0, bars.bottom)
            ins
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> onScrolled(y) }

        showStatus("Reading the sky\u2026", retry = false)
        load(useDevice = cfg.placeName == null)
    }

    override fun onResume() { super.onResume(); scene.setRunning(true); radarWeb?.onResume(); updateSubtitle() }
    override fun onPause() { scene.setRunning(false); radarWeb?.onPause(); super.onPause() }
    override fun onDestroy() {
        tts?.stop(); tts?.shutdown(); tts = null
        spinAnim?.cancel(); radarWeb?.destroy(); radarWeb = null
        super.onDestroy()
    }

    // =============================================================== header
    private fun iconButton(g: Glyph, desc: String, onClick: () -> Unit) = IconView(this, g).apply {
        contentDescription = desc; background = round(0x59000000, 20f, 0x55FFFFFF)
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).also { it.marginStart = dp(8) }
        setOnClickListener { haptic(it); onClick() }; pressFx()
    }

    private fun buildHeader(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(iconButton(Glyph.BACK, "Back") { finish() }.also { (it.layoutParams as LinearLayout.LayoutParams).marginStart = 0 })
        val titles = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { haptic(it); showLocationSheet() }; contentDescription = "Change location"
        }
        titleView = TextView(context).apply {
            text = "Jarvis Weather"; textSize = 19f; setTextColor(Color.WHITE); typeface = WFonts.bold(context)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; shade()
        }
        subtitleView = TextView(context).apply { text = ""; textSize = 12f; setTextColor(0xB3FFFFFF.toInt()); typeface = WFonts.regular(context); maxLines = 1; shade() }
        titles.addView(titleView); titles.addView(subtitleView)
        addView(titles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        starIcon = iconButton(Glyph.STAR, "Save this location") { toggleSaved() }
        refreshIcon = iconButton(Glyph.REFRESH, "Refresh") { load(useDevice = cfg.placeName == null) }
        addView(starIcon); addView(refreshIcon)
        addView(iconButton(Glyph.SLIDERS, "Customize") { showCustomizeSheet() })
    }

    private fun toggleSaved() {
        val r = report ?: return
        val name = r.city.ifBlank { "My location" }
        val nowSaved = cfg.toggleSaved(name, r.lat, r.lon)
        starIcon.set(if (nowSaved) Glyph.STAR_FILLED else Glyph.STAR)
        Toast.makeText(this, if (nowSaved) "Saved $name" else "Removed $name", Toast.LENGTH_SHORT).show()
    }

    private fun updateSubtitle() {
        if (!::subtitleView.isInitialized) return
        val r = report
        subtitleView.text = if (r == null) "" else if (collapsed) "${cfg.tempStr(r.temp)}  \u2022  ${WeatherText.describe(r.code)}"
        else "Updated " + DateUtils.getRelativeTimeSpanString(loadedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
    }

    private fun setSpinning(on: Boolean) {
        spinAnim?.cancel()
        if (on) {
            spinAnim = ObjectAnimator.ofFloat(refreshIcon, View.ROTATION, 0f, 360f).apply { duration = 900; repeatCount = ValueAnimator.INFINITE; interpolator = android.view.animation.LinearInterpolator(); start() }
        } else refreshIcon.rotation = 0f
    }

    // =============================================================== loading
    private fun showStatus(msg: String, retry: Boolean) {
        content.removeAllViews(); navScroll.visibility = View.GONE; heroView = null; sectionViews.clear()
        val tv = TextView(this).apply {
            text = msg; setTextColor(0xE6FFFFFF.toInt()); textSize = 16f; gravity = Gravity.CENTER; typeface = WFonts.medium(context)
            setPadding(dp(24), dp(140), dp(24), 0); setLineSpacing(0f, 1.2f)
        }
        content.addView(tv, MATCH_PARENT, WRAP_CONTENT)
        if (!retry) ObjectAnimator.ofFloat(tv, View.ALPHA, 0.35f, 1f).apply { duration = 900; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start() }
        else content.addView(pill("Try again", null) { load(useDevice = cfg.placeName == null) }.also { (it.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL; (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(20) })
    }

    private fun load(useDevice: Boolean) {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            setSpinning(true)
            try {
                val lat: Double; val lon: Double; val name: String
                if (useDevice) {
                    if (!PermissionHelper.hasLocationPermission(this@WeatherActivity)) {
                        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        if (report == null) showStatus("Location permission is needed for local weather.\nOr tap the city name to search.", retry = false)
                        return@launch
                    }
                    val here = LocationWeatherHelper.currentPlace(this@WeatherActivity)
                    if (here == null) { if (report == null) showStatus("Couldn't get your location.\nTap the city name to search instead.", retry = true); return@launch }
                    lat = here.first; lon = here.second; name = here.third
                    cfg.useDevicePlace()
                } else { lat = cfg.placeLat; lon = cfg.placeLon; name = cfg.placeName ?: "" }
                val r = WeatherRepository.fetch(lat, lon, name)
                if (r == null) {
                    if (report == null) showStatus("Couldn't reach the weather service.\nCheck your connection.", retry = true)
                    else Toast.makeText(this@WeatherActivity, "Couldn't refresh. Showing last data.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                report = r; loadedAt = System.currentTimeMillis()
                alerts = null; pollen = null; pollenLoaded = false
                render(animate = true)
                loadExtras(r)
            } finally { setSpinning(false) }
        }
    }

    private fun loadExtras(r: WeatherReport) {
        extrasJob?.cancel()
        extrasJob = lifecycleScope.launch {
            val smart = WeatherExtras.smartAlerts(r)
            alerts = smart; alertsHolder?.let { fillAlerts(it) }
            val official = WeatherExtras.officialAlerts(this@WeatherActivity, r.lat, r.lon)
            alerts = (official + smart).sortedByDescending { it.severity }; alertsHolder?.let { fillAlerts(it) }
            pollen = WeatherExtras.pollen(this@WeatherActivity, r.lat, r.lon); pollenLoaded = true
            pollenHolder?.let { fillPollen(it) }
        }
    }

    // =============================================================== scroll effects
    private fun onScrolled(y: Int) {
        scene.setScroll(y.toFloat())
        val hero = heroView
        if (hero != null && hero.height > 0) {
            val f = (y / (hero.height * 0.75f)).coerceIn(0f, 1f)
            hero.alpha = 1f - f; hero.translationY = y * 0.45f; hero.scaleX = 1f - 0.1f * f; hero.scaleY = 1f - 0.1f * f
            val c = y > hero.height * 0.62f
            if (c != collapsed) { collapsed = c; updateSubtitle() }
        }
        // highlight the nav chip for the section in view
        var cur: Section? = null
        for ((s, v) in sectionViews) if (v.top <= y + dp(80)) cur = s
        if (pendingReveal.isNotEmpty()) revealVisible(false)
        if (cur != activeSection) {
            activeSection = cur; styleNav()
            cur?.let { navChips[it] }?.let { ch -> ch.animate().scaleX(1.12f).scaleY(1.12f).setDuration(110).withEndAction { ch.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(3f)).start() }.start() }
        }
    }

    private fun styleNav() {
        for ((s, tv) in navChips) {
            val on = s == activeSection
            tv.background = round(if (on) withAlpha(accent, 105) else 0x4D000000, 18f, if (on) withAlpha(accent, 230) else 0x44FFFFFF)
            tv.setTextColor(Color.WHITE)
            tv.typeface = if (on) WFonts.bold(this) else WFonts.medium(this)
        }
        activeSection?.let { navChips[it] }?.let { chip -> navScroll.post { navScroll.smoothScrollTo((chip.left - dp(40)).coerceAtLeast(0), 0) } }
    }

    private fun scrollTo(s: Section) { sectionViews[s]?.let { scroll.smoothScrollTo(0, (it.top - dp(8)).coerceAtLeast(0)) } }
    private fun scrollToTop() = scroll.smoothScrollTo(0, 0)

    // =============================================================== render
    private fun phaseOf(r: WeatherReport): WeatherSceneView.Phase {
        val rise = r.sunrise; val set = r.sunset; val now = r.updated
        if (rise != null && set != null) {
            if (!now.isBefore(rise.minusMinutes(40)) && now.isBefore(rise.plusMinutes(40))) return WeatherSceneView.Phase.DAWN
            if (!now.isBefore(set.minusMinutes(40)) && now.isBefore(set.plusMinutes(40))) return WeatherSceneView.Phase.DUSK
        }
        return if (r.isDay) WeatherSceneView.Phase.DAY else WeatherSceneView.Phase.NIGHT
    }

    private fun render(animate: Boolean) {
        val r = report ?: return
        val keepY = scroll.scrollY
        scene.animationsEnabled = cfg.animated
        scene.set(r.sky, phaseOf(r), WeatherText.moonPhase(r.updated.toLocalDate()), r.temp)
        titleView.text = r.city.ifBlank { "My location" }
        starIcon.set(if (cfg.isSaved(r.city.ifBlank { "My location" })) Glyph.STAR_FILLED else Glyph.STAR)
        collapsed = false; updateSubtitle()

        pendingReveal.clear()
        content.removeAllViews(); sectionViews.clear(); alertsHolder = null; pollenHolder = null
        val hero = buildHero(r); heroView = hero; content.addView(hero)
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
            if (v != null) { content.addView(v); sectionViews[s] = v }
        }
        val foot = footer(); footerView = foot; content.addView(foot)
        buildNav()
        if (animate) {
            scroll.scrollTo(0, 0)
            val list = ArrayList<View>(sectionViews.values); list += foot
            prepareReveal(list)
        } else scroll.post { scroll.scrollTo(0, keepY); playTree(content) }
    }

    private fun buildNav() {
        navRow.removeAllViews(); navChips.clear()
        val home = pill("Now", null) { scrollToTop() }; styleHomeChip(home); navRow.addView(home)
        for (s in sectionViews.keys) {
            val tv = TextView(this).apply {
                text = s.chip; textSize = 13f; setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.marginStart = dp(6) }
                shade(); pressFx(); setOnClickListener { haptic(it); scrollTo(s) }
            }
            navChips[s] = tv; navRow.addView(tv)
        }
        navScroll.visibility = View.VISIBLE
        activeSection = null; styleNav()
    }

    private fun styleHomeChip(p: LinearLayout) { p.layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT) }

    private val pendingReveal = ArrayList<View>()
    private var footerView: View? = null

    /** Cards fade, rise and settle with a soft overshoot as they scroll into view; list rows cascade in one by one. */
    private fun prepareReveal(views: List<View>) {
        pendingReveal.clear()
        views.forEach { v ->
            v.alpha = 0f; v.translationY = dp(46).toFloat(); v.scaleX = 0.95f; v.scaleY = 0.95f
            if (v.tag == "cascade" && v is ViewGroup) for (i in 1 until v.childCount) v.getChildAt(i).alpha = 0f
            pendingReveal += v
        }
        scroll.post { revealVisible(initial = true) }
    }

    private fun revealVisible(initial: Boolean) {
        val limit = scroll.scrollY + scroll.height - dp(30)
        var n = 0
        val it = pendingReveal.iterator()
        while (it.hasNext()) {
            val v = it.next()
            if (v.top > limit) continue
            it.remove()
            val delay = if (initial) (n * 90L).coerceAtMost(720L) else 0L; n++
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(delay).setDuration(650).setInterpolator(OvershootInterpolator(0.9f)).start()
            v.postDelayed({ playTree(v) }, delay + 260)
            if (v.tag == "cascade" && v is ViewGroup) for (i in 1 until v.childCount) {
                val row = v.getChildAt(i)
                row.translationX = -dp(26).toFloat()
                row.animate().alpha(1f).translationX(0f).setStartDelay(delay + 240 + (i - 1) * 55L).setDuration(520).setInterpolator(DecelerateInterpolator(1.6f)).start()
            }
        }
    }

    // =============================================================== hero
    private fun buildHero(r: WeatherReport): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(6), 0, dp(20))
        val icon = WeatherIconView(context).apply { set(r.sky, r.isDay); animated = true }
        addView(icon, dp(96), dp(96))
        icon.scaleX = 0f; icon.scaleY = 0f; icon.rotation = -30f
        icon.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(1000).setInterpolator(OvershootInterpolator(1.7f)).start()
        ObjectAnimator.ofFloat(icon, View.TRANSLATION_Y, -dp(5).toFloat(), dp(5).toFloat()).apply { duration = 2600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; interpolator = android.view.animation.AccelerateDecelerateInterpolator(); start() }
        val tempTv = TextView(context).apply {
            textSize = 100f; setTextColor(Color.WHITE); typeface = WFonts.thin(); includeFontPadding = false; gravity = Gravity.CENTER
            setShadowLayer(dp(12).toFloat(), 0f, dp(2).toFloat(), 0x55000000)
        }
        addView(tempTv)
        tempTv.alpha = 0f; tempTv.scaleX = 0.8f; tempTv.scaleY = 0.8f
        tempTv.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(150).setDuration(800).setInterpolator(DecelerateInterpolator(1.5f)).start()
        val target = cfg.temp(r.temp); val from = lastHeroTemp ?: (target - 10)
        ValueAnimator.ofInt(from, target).apply { duration = 900; interpolator = DecelerateInterpolator(); addUpdateListener { tempTv.text = "${it.animatedValue}\u00B0" }; start() }
        lastHeroTemp = target
        addView(label(WeatherText.describe(r.code), 22f, Color.WHITE, bold = true).also { slideUp(it, 350) })
        r.today?.let { addView(label("H ${cfg.tempStr(it.max)}   L ${cfg.tempStr(it.min)}   \u2022   Feels like ${cfg.tempStr(r.feels)}", 14f, 0xF2FFFFFF.toInt()).apply { setPadding(0, dp(4), 0, 0) }.also { v -> slideUp(v, 450) }) }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
            var n = 0
            fun add(v: View) { popIn(v, 600L + n * 90L); n++; addView(v) }
            r.air?.let { a -> add(chip("AQI ${a.aqi} \u2022 ${WeatherText.aqiLabel(a.aqi)}", WeatherText.aqiColor(a.aqi)) { scrollTo(Section.AIR) }) }
            add(chip("\uD83D\uDCA7 ${r.humidity}%", Color.WHITE) { scrollTo(Section.DETAILS) })
            add(chip("\uD83D\uDCA8 ${cfg.speed(r.windKmh)}", Color.WHITE) { scrollTo(Section.DETAILS) })
            add(chip("UV ${r.uv.roundToInt()}", WeatherText.uvColor(r.uv)) { scrollTo(Section.DETAILS) })
        })
    }

    // =============================================================== sections
    private fun alertsSection(): View { val h = holder(); alertsHolder = h; fillAlerts(h); return h }

    private fun fillAlerts(h: LinearLayout) {
        h.removeAllViews()
        val list = alerts
        if (list == null) { h.addView(banner("Checking for weather alerts\u2026", 0xFF94A3B8.toInt(), "\u23F3")); return }
        if (list.isEmpty()) { h.addView(banner("No active weather alerts", 0xFF4ADE80.toInt(), "\u2705")); return }
        val names = arrayOf("Minor", "Moderate", "Severe", "Extreme")
        val cols = intArrayOf(0xFF38BDF8.toInt(), 0xFFFACC15.toInt(), 0xFFFB923C.toInt(), 0xFFF87171.toInt())
        list.forEach { a ->
            val col = cols[a.severity.coerceIn(0, 3)]
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(13), dp(16), dp(13))
                background = round(withAlpha(col, 46), 22f, withAlpha(col, 150))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(10) }
            }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val warn = label("\u26A0", 18f, col)
            head.addView(warn, LinearLayout.LayoutParams(dp(28), WRAP_CONTENT))
            if (a.severity >= 2) ObjectAnimator.ofFloat(warn, View.ALPHA, 1f, 0.3f).apply { duration = 650; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start() }
            head.addView(label(a.title, 16f, Color.WHITE, bold = true).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            head.addView(label(names[a.severity.coerceIn(0, 3)].uppercase(), 10f, col, bold = true).apply { setPadding(dp(8), dp(3), dp(8), dp(3)); background = round(withAlpha(col, 50), 10f, 0) })
            box.addView(head)
            val detail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (a.severity >= 2) View.VISIBLE else View.GONE }
            detail.addView(label(a.body, 14f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.1f) })
            if (a.advice.isNotBlank()) detail.addView(label("\u279C  ${a.advice}", 13f, 0xFFE2E8F0.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) })
            detail.addView(label(listOf(a.source, a.period).filter { it.isNotBlank() }.joinToString("  \u2022  "), 11f, 0x99FFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0) })
            box.addView(detail)
            box.setOnClickListener { haptic(it); TransitionManager.beginDelayedTransition(h); detail.visibility = if (detail.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
            box.pressFx(0.985f); h.addView(box)
        }
    }

    private fun nowcastSection(r: WeatherReport): View? {
        if (r.nowcast.isEmpty()) return null
        val d = r.nowcast; val wet = 0.1
        val head = when {
            d.all { it < wet } -> "No rain expected in the next 6 hours"
            d[0] >= wet -> { val end = d.indexOfFirst { it < wet }; if (end < 0) "Rain continues for the next 6 hours" else "Raining now, easing in about ${end * 15} min" }
            else -> { val i = d.indexOfFirst { it >= wet }; "Rain expected in about ${i * 15} min" }
        }
        return card("Rain next 6 hours") { b ->
            b.addView(label(head, 17f, Color.WHITE, bold = true).apply { gravity = Gravity.START; setPadding(0, 0, 0, dp(10)) })
            b.addView(NowcastView(this).apply { data = d }, MATCH_PARENT, dp(96))
        }
    }

    private fun briefingSection(r: WeatherReport) = card("\u2728 Jarvis briefing") { b ->
        b.addView(label(WeatherText.briefing(r), 16f, Color.WHITE).apply { gravity = Gravity.START; setLineSpacing(0f, 1.18f) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        val speak = pill(if (speaking) "Stop" else "Read aloud", if (speaking) Glyph.STOP else Glyph.SPEAKER) { toggleSpeak(r) }
        speakIcon = speak.getChildAt(0) as? IconView; speakLabel = speak.getChildAt(1) as? TextView
        row.addView(speak)
        row.addView(pill("Share", null) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${WeatherText.briefing(r)}\n\u2014 Jarvis Weather"), "Share forecast"))
        }.also { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) })
        b.addView(row)
    }

    private fun toggleSpeak(r: WeatherReport) {
        if (speaking) { tts?.stop(); speaking = false; updateSpeakUi(); return }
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
            speaking = true; updateSpeakUi()
        }
        val existing = tts
        if (existing != null) start(existing) else {
            var created: TextToSpeech? = null
            created = TextToSpeech(this) { status -> if (status == TextToSpeech.SUCCESS) created?.let { start(it) } else Toast.makeText(this, "Speech isn't available on this device", Toast.LENGTH_SHORT).show() }
            tts = created
        }
    }

    private fun updateSpeakUi() { speakIcon?.set(if (speaking) Glyph.STOP else Glyph.SPEAKER); speakLabel?.text = if (speaking) "Stop" else "Read aloud" }

    // ---- hourly ----
    private fun hourlySection(r: WeatherReport) = card("Hourly forecast") { b ->
        val items = r.hourly.take(48).map { HourlyChartView.Item(it.time, it.temp, it.feels, it.precipProb, it.precipMm, it.windKmh, WeatherText.sky(it.code), it.isDay) }
        val chart = HourlyChartView(this).apply {
            this.items = items; accent = this@WeatherActivity.accent
            fmtTemp = { cfg.tempStr(it) }; fmtWind = { "${cfg.speedNum(it).roundToInt()}" }; fmtHour = { cfg.hour(it) }
        }
        val detail = label("", 13f, Color.WHITE).apply { gravity = Gravity.START; setPadding(dp(2), dp(10), 0, 0); setLineSpacing(0f, 1.15f) }
        fun showDetail(i: Int) {
            val it = r.hourly.getOrNull(i) ?: return
            val day = it.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            detail.text = "$day ${cfg.hour(it.time)}  \u2022  ${WeatherText.describe(it.code)}\n" +
                "\uD83C\uDF21 ${cfg.tempStr(it.temp)} (feels ${cfg.tempStr(it.feels)})   \u2614 ${it.precipProb}%${if (it.precipMm > 0) " (${"%.1f".format(Locale.US, it.precipMm)} mm)" else ""}   \uD83D\uDCA8 ${cfg.speed(it.windKmh)}"
        }
        chart.onSelect = { showDetail(it) }; showDetail(0)
        val modes = listOf("Temp" to HourlyChartView.Mode.TEMP, "Feels" to HourlyChartView.Mode.FEELS, "Rain" to HourlyChartView.Mode.RAIN, "Wind" to HourlyChartView.Mode.WIND)
        b.addView(chipRow(modes.map { it.first }, 0) { chart.mode = modes[it].second })
        b.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(chart); setPadding(0, dp(8), 0, 0) })
        b.addView(detail)
    }

    // ---- daily (expandable rows) ----
    private fun dailySection(r: WeatherReport) = card("10-day forecast", cascade = true) { b ->
        val gMin = r.daily.minOf { it.min }.toFloat(); val gMax = r.daily.maxOf { it.max }.toFloat()
        r.daily.forEachIndexed { i, d ->
            val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(9), 0, dp(9)) }
            row.addView(label(if (i == 0) "Today" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 15f, Color.WHITE, bold = i == 0).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(52), WRAP_CONTENT))
            row.addView(WeatherIconView(this).apply { set(WeatherText.sky(d.code), true) }, dp(30), dp(30))
            row.addView(label(if (d.precipProb >= 20) "${d.precipProb}%" else "", 11f, 0xFF8CCBFF.toInt()), LinearLayout.LayoutParams(dp(38), WRAP_CONTENT))
            row.addView(label(cfg.tempStr(d.min), 14f, 0xAAFFFFFF.toInt()), LinearLayout.LayoutParams(dp(38), WRAP_CONTENT))
            row.addView(RangeBarView(this).apply { set(d.min.toFloat(), d.max.toFloat(), gMin, gMax, 250L + i * 60L) }, LinearLayout.LayoutParams(0, dp(14), 1f))
            row.addView(label(cfg.tempStr(d.max), 15f, Color.WHITE, bold = true), LinearLayout.LayoutParams(dp(42), WRAP_CONTENT))
            val detail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(6), 0, dp(6), dp(10)) }
            detail.addView(label("${WeatherText.describe(d.code)}  \u2022  ${d.date.dayOfMonth} ${d.date.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}", 13f, Color.WHITE, bold = true).apply { gravity = Gravity.START })
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
            fun mini(t: String) = TextView(this).apply { text = t; textSize = 12f; setTextColor(Color.WHITE); shade(); setPadding(dp(10), dp(5), dp(10), dp(5)); background = round(0x4D000000, 12f, 0x33FFFFFF); layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.marginEnd = dp(6) } }
            chips.addView(mini("\u2614 ${d.precipProb}%  ${"%.1f".format(Locale.US, d.precipMm)} mm"))
            chips.addView(mini("\uD83D\uDCA8 ${cfg.speed(d.windMaxKmh)}"))
            chips.addView(mini("UV ${d.uvMax.roundToInt()}"))
            detail.addView(chips)
            if (d.sunrise != null && d.sunset != null) detail.addView(label("\u2191 ${cfg.time(d.sunrise)}   \u2193 ${cfg.time(d.sunset)}", 12f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0) })
            wrap.addView(row); wrap.addView(detail)
            wrap.setOnClickListener { haptic(it); TransitionManager.beginDelayedTransition(b); detail.visibility = if (detail.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
            wrap.pressFx(0.985f); b.addView(wrap)
            if (i < r.daily.lastIndex) b.addView(View(this).apply { setBackgroundColor(0x1FFFFFFF) }, MATCH_PARENT, 1)
        }
    }

    // ---- radar ----
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun radarSection(r: WeatherReport) = card("Live rain radar") { b ->
        val key = "${r.lat},${r.lon}"
        if (radarWeb == null || radarKey != key) { radarWeb?.destroy(); radarWeb = newRadarWebView(this, r.lat, r.lon, 6); radarKey = key }
        val web = radarWeb!!
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.setOnTouchListener { v, e -> v.parent.requestDisallowInterceptTouchEvent(true); if (e.action == MotionEvent.ACTION_UP) v.performClick(); false }
        val frame = FrameLayout(this).apply { clipToOutline = true; background = round(0xFF0B1220.toInt(), 18f, 0x33FFFFFF); addView(web, MATCH_PARENT, MATCH_PARENT) }
        b.addView(frame, MATCH_PARENT, dp(300))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
        row.addView(label("Past 2 hours \u2022 pinch to zoom", 12f, 0xB3FFFFFF.toInt()).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(pill("Full screen", null) { startActivity(Intent(this, RadarActivity::class.java).putExtra("lat", r.lat).putExtra("lon", r.lon)) })
        b.addView(row)
    }

    // ---- air quality ----
    private fun airSection(r: WeatherReport) = card("Air quality") { b ->
        val a = r.air
        if (a == null) { b.addView(label("Air quality data is unavailable for this location.", 14f, Color.WHITE).apply { gravity = Gravity.START }); return@card }
        val col = WeatherText.aqiColor(a.aqi)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply { text = "${a.aqi}"; textSize = 54f; setTextColor(col); typeface = WFonts.bold(context); includeFontPadding = false })
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        side.addView(label(WeatherText.aqiLabel(a.aqi), 18f, Color.WHITE, bold = true).apply { gravity = Gravity.START })
        val ratios = listOf("PM2.5" to a.pm25 / 60.0, "PM10" to a.pm10 / 150.0, "Ozone" to a.o3 / 180.0, "NO\u2082" to a.no2 / 200.0, "SO\u2082" to a.so2 / 350.0, "CO" to a.co / 10000.0)
        side.addView(label("Main pollutant: ${ratios.maxByOrNull { it.second }?.first ?: "-"}", 13f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.START })
        top.addView(side)
        b.addView(top)
        b.addView(SpectrumBarView(this).also { it.set(a.aqi) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(30)).also { it.topMargin = dp(10) })
        val (general, sensitive) = WeatherText.aqiAdvice(a.aqi)
        b.addView(label(general, 14f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.1f) })
        b.addView(label("Sensitive groups: $sensitive", 13f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(4), 0, 0) })
        if (a.trend.size > 3) {
            b.addView(sectionLabel("NEXT 24 HOURS"))
            b.addView(SparkAreaView(this).also { it.set(a.trend, col) }, MATCH_PARENT, dp(88))
        }
        b.addView(sectionLabel("POLLUTANTS (\u00B5g/m\u00B3)"))
        fun row(name: String, v: Double, limit: Double) {
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            l.addView(label(name, 13f, Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(56), WRAP_CONTENT))
            val f = (v / limit).coerceIn(0.0, 1.0).toFloat()
            l.addView(PillBar(this, f, if (f < 0.5f) 0xFF4ADE80.toInt() else if (f < 0.8f) 0xFFFACC15.toInt() else 0xFFF87171.toInt()), LinearLayout.LayoutParams(0, dp(8), 1f))
            l.addView(label("%.1f".format(Locale.US, v), 13f, Color.WHITE, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(62), WRAP_CONTENT))
            b.addView(l)
        }
        row("PM2.5", a.pm25, 60.0); row("PM10", a.pm10, 150.0); row("Ozone", a.o3, 180.0); row("NO\u2082", a.no2, 200.0); row("SO\u2082", a.so2, 350.0); row("CO", a.co, 10000.0)
    }

    // ---- pollen ----
    private fun pollenSection(): View { val h = holder(); pollenHolder = h; fillPollen(h); return h }

    private fun fillPollen(h: LinearLayout) {
        h.removeAllViews()
        h.addView(card("Pollen") { b ->
            val p = pollen
            if (!pollenLoaded) { b.addView(label("Checking pollen levels\u2026", 14f, 0xCCFFFFFF.toInt())); return@card }
            if (p == null) {
                b.addView(label("No pollen data for this location yet.", 15f, Color.WHITE).apply { gravity = Gravity.START })
                if (WeatherKeys.pollen(this).isEmpty()) {
                    b.addView(label("Add a Google Pollen API key to get pollen worldwide, including India.", 13f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, dp(10)) })
                    b.addView(pill("Add API key", null) { showKeysDialog() }.also { (it.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.START })
                }
                return@card
            }
            val cols = intArrayOf(0xFF4ADE80.toInt(), 0xFF4ADE80.toInt(), 0xFFA3E635.toInt(), 0xFFFACC15.toInt(), 0xFFFB923C.toInt(), 0xFFF87171.toInt())
            fun bar(it: PollenItem) = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
                addView(label(it.name, 14f, Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(92), WRAP_CONTENT))
                addView(PillBar(context, (it.level / 5f).coerceAtLeast(0.04f), cols[it.level.coerceIn(0, 5)]), LinearLayout.LayoutParams(0, dp(8), 1f))
                addView(label(it.category.ifBlank { "-" }, 12f, Color.WHITE, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(82), WRAP_CONTENT))
            }
            p.types.forEach { b.addView(bar(it)) }
            if (p.plants.isNotEmpty()) { b.addView(sectionLabel("TOP PLANTS")); p.plants.forEach { b.addView(bar(it)) } }
            if (p.forecast.size > 1) {
                b.addView(sectionLabel("NEXT DAYS"))
                b.addView(LinearLayout(this).apply {
                    p.forecast.take(5).forEach { d ->
                        addView(LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                            addView(label(d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 12f, 0xCCFFFFFF.toInt()))
                            addView(TextView(context).apply { text = "\u25CF"; textSize = 22f; setTextColor(cols[d.topLevel.coerceIn(0, 5)]); gravity = Gravity.CENTER })
                            addView(label("${d.topLevel}/5", 11f, Color.WHITE))
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    }
                })
            }
            p.tips.forEach { b.addView(label("\u2022  $it", 13f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) }) }
            b.addView(label("Source: ${p.source}", 11f, 0x88FFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(10), 0, 0) })
        })
    }

    // ---- details grid ----
    private fun gaugeTile(title: String, frac: Float, col: Int, center: String, sub: String, note: String, info: String): LinearLayout = tile(title) { b ->
        b.addView(RingGaugeView(this).also { it.set(frac, col, center, sub) }, MATCH_PARENT, dp(108))
        b.addView(label(note, 13f, Color.WHITE, bold = true))
    }.also { t -> t.pressFx(0.97f); t.setOnClickListener { haptic(it); showInfo(title, "$center ${sub}".trim() + "  \u2022  $note", info) } }

    private fun detailsSection(r: WeatherReport): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(sectionHeader("WEATHER DETAILS"))
        val uv = gaugeTile("UV index", (r.uv / 11.0).toFloat(), WeatherText.uvColor(r.uv), "${r.uv.roundToInt()}", "of 11+", "${WeatherText.uvLabel(r.uv)} \u2022 peak ${r.today?.uvMax?.roundToInt() ?: 0}",
            "UV index measures sunburn-causing radiation. 3+ needs sunscreen; 8+ means unprotected skin burns in under 20 minutes. It peaks around solar noon.")
        val wind = tile("Wind") { b ->
            b.addView(CompassView(this).also { it.set(r.windDeg, cfg.speed(r.windKmh)) }, MATCH_PARENT, dp(108))
            b.addView(label("${WeatherText.compass(r.windDeg)} \u2022 gusts ${cfg.speed(r.windGustKmh)}", 12f, Color.WHITE, bold = true))
        }.also { it.pressFx(0.97f); it.setOnClickListener { v -> haptic(v); showInfo("Wind", "${cfg.speed(r.windKmh)} from ${WeatherText.compass(r.windDeg)}", "${WeatherText.windLabel(r.windKmh)}. Gusts reach ${cfg.speed(r.windGustKmh)}. The arrow shows the direction the wind is blowing towards.") } }
        wrap.addView(tileRow(uv, wind))
        val hum = gaugeTile("Humidity", r.humidity / 100f, 0xFF5AB4FF.toInt(), "${r.humidity}%", "RH", WeatherText.humidityLabel(r.humidity),
            "Relative humidity is how saturated the air is. Above 70% sweat evaporates slowly, so it feels hotter and stickier. Below 30% skin and throat dry out.")
        val d = r.feels - r.temp
        val feels = gaugeTile("Feels like", ((r.feels + 10) / 55.0).toFloat(), 0xFFFB923C.toInt(), cfg.tempStr(r.feels), "", if (d > 1.5) "Warmer than actual" else if (d < -1.5) "Colder than actual" else "Close to actual",
            "Feels-like combines temperature, humidity and wind. High humidity makes it feel hotter; wind makes it feel colder.")
        wrap.addView(tileRow(hum, feels))
        val pr = gaugeTile("Pressure", ((r.pressure - 980) / 70.0).toFloat(), 0xFFA78BFA.toInt(), cfg.pressure(r.pressure).substringBefore(' '), cfg.pressure(r.pressure).substringAfter(' ', ""), WeatherText.pressureLabel(r.pressure),
            "Sea-level pressure. Falling pressure usually means unsettled weather is coming; rising pressure points to clearer skies.")
        val vis = gaugeTile("Visibility", (r.visibilityKm / 10.0).toFloat(), 0xFF38BDF8.toInt(), cfg.dist(r.visibilityKm).substringBefore(' '), cfg.dist(r.visibilityKm).substringAfter(' ', ""), WeatherText.visibilityLabel(r.visibilityKm),
            "How far you can see clearly. Under 1 km is fog; under 5 km is hazy. Low visibility makes driving riskier.")
        wrap.addView(tileRow(pr, vis))
        val dew = gaugeTile("Dew point", ((r.dewPoint + 5) / 30.0).toFloat(), 0xFF2DD4BF.toInt(), cfg.tempStr(r.dewPoint), "", if (r.dewPoint > 20) "Sticky" else if (r.dewPoint > 12) "Comfortable" else "Dry air",
            "The temperature at which air becomes saturated. Above 20\u00B0C feels muggy; below 10\u00B0C feels dry and crisp.")
        val cl = gaugeTile("Cloud cover", r.cloudCover / 100f, 0xFFCBD5E1.toInt(), "${r.cloudCover}%", "", if (r.cloudCover < 20) "Clear" else if (r.cloudCover < 60) "Partly cloudy" else "Overcast",
            "Share of the sky covered by cloud. It affects sunshine, UV and how well you can see stars tonight.")
        wrap.addView(tileRow(dew, cl))
        return wrap
    }

    // ---- sun & moon ----
    private fun sunMoonSection(r: WeatherReport): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(sectionHeader("SUN & MOON"))
        val rise = r.sunrise; val set = r.sunset
        wrap.addView(card("Sunrise & sunset") { b ->
            var p = -1f
            if (rise != null && set != null && !r.updated.isBefore(rise) && !r.updated.isAfter(set))
                p = Duration.between(rise, r.updated).seconds.toFloat() / Duration.between(rise, set).seconds.coerceAtLeast(1)
            b.addView(SunArcView(this).also { it.set(p, rise?.let { t -> cfg.time(t) } ?: "--", set?.let { t -> cfg.time(t) } ?: "--") }, MATCH_PARENT, dp(124))
            if (rise != null && set != null) {
                val status = when {
                    r.updated.isBefore(rise) -> "Sun rises in ${fmtDur(Duration.between(r.updated, rise))}"
                    r.updated.isBefore(set) -> "Sun sets in ${fmtDur(Duration.between(r.updated, set))}"
                    else -> "Sun has set"
                }
                b.addView(label(status, 16f, Color.WHITE, bold = true).apply { setPadding(0, dp(6), 0, dp(10)) })
                val len = Duration.between(rise, set)
                val noon = rise.plusSeconds(len.seconds / 2)
                val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                fun mini(a: String, v: String) = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    addView(label(a, 10f, 0x99FFFFFF.toInt(), bold = true)); addView(label(v, 13f, Color.WHITE, bold = true))
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                }
                chips.addView(mini("DAYLIGHT", "${len.toHours()}h ${len.toMinutes() % 60}m"))
                chips.addView(mini("SOLAR NOON", cfg.time(noon)))
                chips.addView(mini("GOLDEN HOUR", cfg.time(set.minusHours(1))))
                b.addView(chips)
            }
        })
        val ph = WeatherText.moonPhase(r.updated.toLocalDate())
        val (full, newM) = WeatherText.nextPhaseDates(r.updated.toLocalDate())
        val moon = tile("Moon") { b ->
            b.addView(MoonView(this).also { it.set(ph) }, MATCH_PARENT, dp(108))
            b.addView(label("${WeatherText.moonName(ph)}", 13f, Color.WHITE, bold = true))
            b.addView(label("${WeatherText.moonIllumination(ph)}% lit", 12f, 0xCCFFFFFF.toInt()))
        }.also { it.pressFx(0.97f); it.setOnClickListener { v -> haptic(v); showInfo("Moon", WeatherText.moonName(ph), "${WeatherText.moonIllumination(ph)}% illuminated.\nNext full moon: ${fmtDate(full)}\nNext new moon: ${fmtDate(newM)}") } }
        val dayLen = if (rise != null && set != null) Duration.between(rise, set) else null
        val next = r.daily.getOrNull(1)
        val delta = if (dayLen != null && next?.sunrise != null && next.sunset != null) Duration.between(next.sunrise, next.sunset).seconds - dayLen.seconds else 0L
        val daylight = gaugeTile("Daylight", ((dayLen?.seconds ?: 0L) / 86400f), 0xFFFBBF24.toInt(), "${dayLen?.toHours() ?: 0}h", "${(dayLen?.toMinutes() ?: 0L) % 60}m",
            if (delta >= 0) "+${delta / 60}m tomorrow" else "${delta / 60}m tomorrow", "Length of today's daylight and how much it changes by tomorrow. Days lengthen towards summer and shorten towards winter.")
        wrap.addView(tileRow(moon, daylight))
        return wrap
    }

    private fun fmtDur(d: Duration) = if (d.toHours() > 0) "${d.toHours()}h ${d.toMinutes() % 60}m" else "${d.toMinutes()}m"
    private fun fmtDate(d: java.time.LocalDate) = "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}"

    // ---- insights / advice ----
    private fun insightsSection(r: WeatherReport) = card("\u2728 Jarvis insights", cascade = true) { b ->
        WeatherText.insights(r).forEach { ins ->
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(7), 0, dp(7)) }
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            l.addView(label(ins.emoji, 20f, Color.WHITE), LinearLayout.LayoutParams(dp(34), WRAP_CONTENT))
            l.addView(label(ins.title, 14f, Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(102), WRAP_CONTENT))
            val col = if (ins.score >= 75) 0xFF4ADE80.toInt() else if (ins.score >= 50) 0xFFFACC15.toInt() else 0xFFF87171.toInt()
            l.addView(PillBar(this, ins.score / 100f, col), LinearLayout.LayoutParams(0, dp(8), 1f))
            l.addView(label(ins.verdict, 13f, col, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(78), WRAP_CONTENT))
            val note = label(ins.note, 12f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(dp(34), dp(6), 0, 0); visibility = View.GONE }
            box.addView(l); box.addView(note)
            box.setOnClickListener { haptic(it); TransitionManager.beginDelayedTransition(b); note.visibility = if (note.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
            box.pressFx(0.985f); b.addView(box)
        }
        b.addView(label("Tap an item to see why", 11f, 0x88FFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) })
    }

    private fun adviceSection(r: WeatherReport) = card("What to wear & carry", cascade = true) { b ->
        WeatherText.advice(r).forEach { b.addView(label("\u2022  $it", 14f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(4), 0, dp(4)); setLineSpacing(0f, 1.1f) }) }
    }

    private fun footer(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(18), 0, 0)
        addView(pill("API keys", null) { showKeysDialog() })
        addView(label("Weather, air quality & pollen: Open-Meteo, Google Pollen API \u2022 Radar: RainViewer", 11f, 0x88FFFFFF.toInt()).apply { setPadding(dp(12), dp(14), dp(12), 0) })
        report?.let { addView(label("Updated ${cfg.time(it.updated)}", 11f, 0x88FFFFFF.toInt()).apply { setPadding(0, dp(4), 0, 0) }) }
    }

    // =============================================================== sheets & dialogs
    private fun sheet(build: (LinearLayout, BottomSheetDialog) -> Unit): BottomSheetDialog {
        val dlg = BottomSheetDialog(this)
        val r = dp(28).toFloat()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(28))
            background = GradientDrawable().apply { setColor(0xF2111A2E.toInt()); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        }
        col.addView(View(this).apply { background = round(0x44FFFFFF, 3f, 0) }, LinearLayout.LayoutParams(dp(40), dp(4)).also { it.gravity = Gravity.CENTER_HORIZONTAL; it.bottomMargin = dp(14) })
        build(col, dlg)
        for (i in 1 until col.childCount) col.getChildAt(i).alpha = 0f
        dlg.setContentView(ScrollView(this).apply { addView(col) })
        dlg.setOnShowListener {
            val sh = dlg.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            sh?.setBackgroundColor(Color.TRANSPARENT)
            sh?.let { BottomSheetBehavior.from(it).apply { state = BottomSheetBehavior.STATE_EXPANDED; skipCollapsed = true } }
            for (i in 1 until col.childCount) {
                val ch = col.getChildAt(i); ch.translationY = dp(26).toFloat()
                ch.animate().alpha(1f).translationY(0f).setStartDelay(120L + i * 45L).setDuration(460).setInterpolator(DecelerateInterpolator(1.6f)).start()
            }
        }
        dlg.show(); return dlg
    }

    private fun showInfo(title: String, value: String, body: String) {
        sheet { col, _ ->
            col.addView(label(title, 20f, Color.WHITE, bold = true).apply { gravity = Gravity.START })
            col.addView(label(value, 15f, accent, bold = true).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, dp(10)) })
            col.addView(label(body, 15f, 0xE6FFFFFF.toInt()).apply { gravity = Gravity.START; setLineSpacing(0f, 1.2f) })
        }
    }

    private fun showLocationSheet() {
        sheet { col, dlg ->
            col.addView(label("Location", 20f, Color.WHITE, bold = true).apply { gravity = Gravity.START; setPadding(0, 0, 0, dp(12)) })
            val input = EditText(this).apply {
                hint = "Search city or place"; setHintTextColor(0x88FFFFFF.toInt()); setTextColor(Color.WHITE); textSize = 16f
                inputType = InputType.TYPE_TEXT_FLAG_CAP_WORDS; setSingleLine(); setPadding(dp(16), dp(12), dp(16), dp(12)); background = round(0x4D000000, 16f, 0x44FFFFFF)
            }
            col.addView(input, MATCH_PARENT, WRAP_CONTENT)
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
            col.addView(list)
            fun rowView(title: String, sub: String?, glyph: Glyph, onClick: () -> Unit, onLong: (() -> Unit)? = null): View = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(12), dp(8), dp(12))
                addView(IconView(context, glyph, accent), dp(26), dp(26))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                    addView(label(title, 16f, Color.WHITE, bold = true).apply { gravity = Gravity.START })
                    if (sub != null) addView(label(sub, 12f, 0xB3FFFFFF.toInt()).apply { gravity = Gravity.START })
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                setOnClickListener { haptic(it); onClick() }; pressFx(0.98f)
                if (onLong != null) setOnLongClickListener { onLong(); true }
            }
            fun showDefault() {
                list.removeAllViews()
                list.addView(rowView("Use my location", "GPS", Glyph.PIN, { dlg.dismiss(); report = null; load(useDevice = true) }))
                val saved = cfg.saved()
                if (saved.isNotEmpty()) list.addView(sectionLabel("SAVED PLACES  \u2022  HOLD TO REMOVE"))
                saved.forEach { s ->
                    list.addView(rowView(s.name, null, Glyph.STAR_FILLED,
                        { cfg.usePlace(s.name, s.lat, s.lon); dlg.dismiss(); report = null; load(useDevice = false) },
                        { cfg.removeSaved(s.name); showDefault(); starIcon.set(if (report?.let { r -> cfg.isSaved(r.city.ifBlank { "My location" }) } == true) Glyph.STAR_FILLED else Glyph.STAR) }))
                }
            }
            showDefault()
            var job: Job? = null
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    job?.cancel(); val q = s?.toString().orEmpty().trim()
                    if (q.length < 2) { showDefault(); return }
                    job = lifecycleScope.launch {
                        delay(350)
                        val res = WeatherRepository.search(q)
                        list.removeAllViews()
                        if (res.isEmpty()) list.addView(label("No places found", 14f, 0xB3FFFFFF.toInt()).apply { setPadding(0, dp(16), 0, 0) })
                        res.forEach { p -> list.addView(rowView(p.name, listOf(p.admin, p.country).filter { it.isNotBlank() }.joinToString(", "), Glyph.SEARCH,
                            { cfg.usePlace(p.name, p.lat, p.lon); dlg.dismiss(); report = null; load(useDevice = false) })) }
                    }
                }
            })
        }
    }

    private fun showCustomizeSheet() {
        sheet { col, dlg ->
            col.addView(label("Customize", 22f, Color.WHITE, bold = true).apply { gravity = Gravity.START })
            fun apply(rebuild: Boolean = true) { if (rebuild) render(animate = false) else updateSubtitle() }

            col.addView(sectionLabel("UNITS"))
            col.addView(optionRow("Temperature", listOf("\u00B0C", "\u00B0F"), if (cfg.fahrenheit) 1 else 0) { cfg.fahrenheit = it == 1; apply() })
            col.addView(optionRow("Wind", WeatherSettings.WIND_UNITS.toList(), cfg.windUnit) { cfg.windUnit = it; apply() })
            col.addView(optionRow("Pressure", WeatherSettings.PRESSURE_UNITS.toList(), cfg.pressureUnit) { cfg.pressureUnit = it; apply() })
            col.addView(optionRow("Time", listOf("12-hour", "24-hour"), if (cfg.clock24) 1 else 0) { cfg.clock24 = it == 1; apply() })

            col.addView(sectionLabel("APPEARANCE"))
            val sw = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
            WeatherSettings.ACCENTS.forEachIndexed { i, c ->
                sw.addView(View(this).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); if (i == cfg.accentIndex) setStroke(dp(3), Color.WHITE) }
                    contentDescription = WeatherSettings.ACCENT_NAMES[i]
                    setOnClickListener { cfg.accentIndex = i; dlg.dismiss(); render(animate = false); showCustomizeSheet() }
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).also { it.marginEnd = dp(12) }
                })
            }
            col.addView(label("Accent colour", 14f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, dp(4)) })
            col.addView(sw)
            col.addView(switchRow("Animated weather background", cfg.animated) { cfg.animated = it; scene.animationsEnabled = it })
            col.addView(label("Card background (0 = fully transparent)", 14f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(10), 0, 0) })
            col.addView(SeekBar(this).apply {
                max = 100; progress = cfg.panel
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {}
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) { cfg.panel = progress; apply() }
                })
            })

            col.addView(sectionLabel("CARDS  \u2022  SHOW, HIDE & REORDER"))
            val cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(cards)
            fun buildCards() {
                cards.removeAllViews()
                val hidden = cfg.hidden()
                cfg.order().forEach { s ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
                    row.addView(label(s.title, 15f, if (s.id in hidden) 0x66FFFFFF else Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    row.addView(IconView(this, Glyph.UP).apply { setOnClickListener { cfg.move(s, -1); buildCards(); apply() } }, dp(36), dp(36))
                    row.addView(IconView(this, Glyph.DOWN).apply { setOnClickListener { cfg.move(s, 1); buildCards(); apply() } }, dp(36), dp(36))
                    row.addView(Switch(this).apply { isChecked = s.id !in hidden; setOnCheckedChangeListener { _, on -> cfg.setVisible(s, on); buildCards(); apply() } })
                    cards.addView(row)
                }
            }
            buildCards()
            col.addView(pill("Reset layout & settings", null) {
                cfg.resetLayout(); cfg.accentIndex = 0; cfg.panel = 8; cfg.animated = true; scene.animationsEnabled = true
                dlg.dismiss(); render(animate = false); showCustomizeSheet()
            }.also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(16) })
        }
    }

    private fun optionRow(title: String, options: List<String>, selected: Int, onSel: (Int) -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(6))
        addView(label(title, 14f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, 0, 0, dp(6)) })
        addView(chipRow(options, selected, onSel))
    }

    private fun switchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(4))
        addView(label(title, 15f, Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(Switch(context).apply { isChecked = on; setOnCheckedChangeListener { _, v -> onChange(v) } })
    }

    private fun showKeysDialog() {
        fun field(hint: String, value: String) = EditText(this).apply { this.hint = hint; setText(value); setSingleLine(); setPadding(dp(8), dp(12), dp(8), dp(12)) }
        val pollenKey = field("Google Pollen API key", getSharedPreferences("jarvis_weather", MODE_PRIVATE).getString("key_pollen", "") ?: "")
        val wapi = field("WeatherAPI.com key (official alerts)", getSharedPreferences("jarvis_weather", MODE_PRIVATE).getString("key_weatherapi", "") ?: "")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0)
            addView(TextView(context).apply { text = "Both are optional. Radar, forecast, air quality, US alerts and smart alerts already work without any key."; textSize = 12f; setPadding(0, 0, 0, dp(8)) })
            addView(pollenKey); addView(wapi)
        }
        AlertDialog.Builder(this).setTitle("API keys").setView(box)
            .setPositiveButton("Save") { _, _ -> WeatherKeys.save(this, pollenKey.text.toString(), wapi.text.toString()); report?.let { loadExtras(it) } }
            .setNegativeButton("Cancel", null).show()
    }

    // =============================================================== small UI toolkit
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)
    private fun haptic(v: View) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    private fun round(fill: Int, radius: Float, stroke: Int) = GradientDrawable().apply {
        setColor(fill); cornerRadius = radius * resources.displayMetrics.density; if (stroke != 0) setStroke(dp(1), stroke)
    }

    /** Near-transparent panel: only a faint tint and a hairline outline, so the animated sky stays visible. */
    private fun panel(): GradientDrawable {
        val a = (cfg.panel * 1.3f).toInt().coerceIn(0, 140)
        return GradientDrawable().apply { setColor(Color.argb(a, 6, 12, 28)); cornerRadius = dp(22).toFloat(); setStroke(dp(1), 0x30FFFFFF) }
    }

    /** Dark soft shadow behind text keeps it 100% legible on any sky. */
    private fun <T : TextView> T.shade(): T = apply { setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt()) }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun View.pressFx(scale: Float = 0.94f) {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(scale).scaleY(scale).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(340).setInterpolator(OvershootInterpolator(3f)).start()
            }
            false
        }
    }

    private fun popIn(v: View, delay: Long) {
        v.alpha = 0f; v.scaleX = 0.5f; v.scaleY = 0.5f
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(delay).setDuration(520).setInterpolator(OvershootInterpolator(2.2f)).start()
    }

    private fun slideUp(v: View, delay: Long) {
        v.alpha = 0f; v.translationY = dp(18).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(600).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        typeface = if (bold) WFonts.bold(context) else WFonts.regular(context)
        shade()
    }

    private fun sectionLabel(t: String) = label(t, 10f, 0x99FFFFFF.toInt(), bold = true).apply { gravity = Gravity.START; letterSpacing = 0.1f; setPadding(0, dp(14), 0, dp(4)) }
    private fun sectionHeader(t: String) = label(t, 11f, 0xB3FFFFFF.toInt(), bold = true).apply { gravity = Gravity.START; letterSpacing = 0.12f; setPadding(dp(6), dp(4), 0, dp(10)) }

    private fun chip(text: String, color: Int, onClick: (() -> Unit)? = null) = TextView(this).apply {
        this.text = text; textSize = 12f; setTextColor(color); typeface = WFonts.medium(context); setPadding(dp(11), dp(6), dp(11), dp(6))
        background = round(0x55000000, 16f, 0x55FFFFFF); shade()
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.marginStart = dp(3); it.marginEnd = dp(3) }
        if (onClick != null) { setOnClickListener { haptic(it); onClick() }; pressFx() }
    }

    /** Rounded action pill with an optional icon; child 0 is the icon (when present), then the label. */
    private fun pill(text: String, glyph: Glyph?, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(9), dp(16), dp(9))
        background = round(0x59000000, 20f, withAlpha(accent, 220))
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        if (glyph != null) addView(IconView(context, glyph, accent), dp(18), dp(18))
        addView(TextView(context).apply { this.text = text; textSize = 14f; setTextColor(Color.WHITE); typeface = WFonts.medium(context); shade(); if (glyph != null) setPadding(dp(8), 0, 0, 0) })
        setOnClickListener { haptic(it); onClick() }; pressFx()
    }

    private fun chipRow(options: List<String>, selected: Int, onSel: (Int) -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        val tvs = ArrayList<TextView>()
        fun style(sel: Int) = tvs.forEachIndexed { i, tv ->
            val on = i == sel
            tv.background = round(if (on) withAlpha(accent, 105) else 0x4D000000, 16f, if (on) withAlpha(accent, 230) else 0x44FFFFFF)
            tv.setTextColor(Color.WHITE); tv.typeface = if (on) WFonts.bold(context) else WFonts.medium(context)
        }
        options.forEachIndexed { i, o ->
            val tv = TextView(context).apply {
                text = o; textSize = 13f; setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.marginEnd = dp(6) }
                shade(); pressFx()
                setOnClickListener { haptic(it); style(i); onSel(i) }
            }
            tvs += tv; addView(tv)
        }
        style(selected)
    }

    private fun banner(text: String, color: Int, emoji: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(11), dp(16), dp(11))
        background = round(withAlpha(color, 38), 20f, withAlpha(color, 110))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(12) }
        addView(label(emoji, 16f, color), LinearLayout.LayoutParams(dp(30), WRAP_CONTENT))
        addView(label(text, 14f, Color.WHITE, bold = true).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private fun holder() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card(title: String, cascade: Boolean = false, fill: (LinearLayout) -> Unit): LinearLayout = LinearLayout(this).apply {
        if (cascade) tag = "cascade"
        orientation = LinearLayout.VERTICAL; background = panel(); setPadding(dp(18), dp(16), dp(18), dp(18))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(12) }
        addView(label(title.uppercase(), 11f, 0xB3FFFFFF.toInt(), bold = true).apply { gravity = Gravity.START; letterSpacing = 0.1f; setPadding(0, 0, 0, dp(10)) })
        fill(this)
    }

    private fun tile(title: String, fill: (LinearLayout) -> Unit): LinearLayout = card(title, false, fill).also {
        (it.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f; bottomMargin = 0 }
        it.setPadding(dp(14), dp(14), dp(14), dp(14))
    }

    private fun tileRow(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(12) }
        (a.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
        (b.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        addView(a); addView(b)
    }
}
