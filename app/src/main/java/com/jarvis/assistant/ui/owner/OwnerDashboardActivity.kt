package com.jarvis.assistant.ui.owner

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.ActivityOwnerDashboardBinding
import com.jarvis.assistant.owner.OverviewData
import com.jarvis.assistant.owner.OwnerDashboardClient
import com.jarvis.assistant.owner.OwnerPage
import com.jarvis.assistant.owner.OwnerResult
import com.jarvis.assistant.owner.OwnerRow
import com.jarvis.assistant.owner.OwnerSession
import com.jarvis.assistant.owner.TrendsData
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.LiquidGlass
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.PremiumOptionList
import com.jarvis.assistant.ui.premium.PremiumPalette
import com.jarvis.assistant.util.ImmersiveStatusBar
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OwnerDashboardActivity : AppCompatActivity(), JarvisHandlesInsets {

    private lateinit var binding: ActivityOwnerDashboardBinding
    private val adapter = OwnerRowAdapter { showDetail(it) }
    private var tab = Tab.OVERVIEW
    private var page = 0
    private var search = ""
    private var deviceWindowDays = 0
    private var trendDays = 14
    private var eventType = ""
    private var definitionsExpanded = false
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var expiryJob: Job? = null
    private var countdownJob: Job? = null

    private enum class Tab { OVERVIEW, INSIGHTS, DEVICES, IPS, ACTIVITY, USER_CONTROL, USERS, COMM_INTEL }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (!OwnerSession.hasSession) {
            returnToPassword()
            return
        }
        binding = ActivityOwnerDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ImmersiveStatusBar.apply(window)
        GlassBackdropView.refreshAll()
        applyWindowInsets()
        applyChromeStyling()

        binding.btnBack.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            finish()
        }
        binding.btnRefresh.setOnClickListener { btn ->
            ViewSprings.pop(btn, 0.94f, 1f)
            btn.animate().rotationBy(360f).setDuration(460L)
                .setInterpolator(DecelerateInterpolator()).start()
            load()
        }
        binding.btnRetry.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            load()
        }
        binding.btnPrev.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            if (page > 0) {
                page--
                load()
            }
        }
        binding.btnNext.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            page++
            load()
        }
        binding.btnAddBlock.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            showAddBlockDialog()
        }
        binding.btnToggleDefinitions.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            definitionsExpanded = !definitionsExpanded
            binding.tvDefinitions.visibility = if (definitionsExpanded) View.VISIBLE else View.GONE
            binding.btnToggleDefinitions.text =
                if (definitionsExpanded) "METRIC DEFINITIONS ▴" else "METRIC DEFINITIONS ▾"
        }

        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        setupSearch()
        buildTabs()
        selectTab(Tab.OVERVIEW)
        scheduleExpiry()
        startSessionCountdown()
    }

    override fun onResume() {
        super.onResume()
        GlassBackdropView.refreshAll()
    }

    private fun onColorInk(bg: Int): Int =
        if (ThemeManager.isLight(bg)) Color.rgb(11, 16, 32) else Color.WHITE

    private fun cardSurface(tone: Int? = null, cornerDp: Float = 18f, strokeDp: Float = 1.15f) =
        ThemeManager.createDynamicCardDrawable(
            strokeColor = ColorUtils.setAlphaComponent(tone ?: ThemeManager.getThemeAccentColor(), if (tone != null) 145 else 72),
            fillColor = resolveAttrColor(
                R.attr.themeCardBg,
                if (ThemeManager.isCurrentThemeLight()) Color.argb(215, 255, 255, 255) else Color.argb(46, 20, 30, 52)
            ),
            cornerRadiusDp = cornerDp,
            strokeWidthDp = strokeDp,
            context = this
        )

    private fun badgeSurface(tone: Int) = GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        setColor(ColorUtils.setAlphaComponent(tone, 36))
        setStroke(dp(1), ColorUtils.setAlphaComponent(tone, 130))
    }

    private fun applyWindowInsets() {
        val baseTop = dp(10)
        val baseBottom = dp(10)
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainColumn) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = sys.top + baseTop, bottom = sys.bottom + baseBottom)
            insets
        }
    }

    private fun applyChromeStyling() {
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()

        binding.headerCard.background = cardSurface(accent, 20f, 1.2f)
        LiquidGlass.applySoft(binding.headerCard, radiusDp = 20f)

        binding.btnBack.background = cardSurface(null, 14f, 1f)
        binding.btnRefresh.background = cardSurface(accent, 14f, 1f)
        binding.tvSessionTimer.background = badgeSurface(accent)
        binding.tvSessionTimer.setTextColor(accent)

        binding.etSearch.background = cardSurface(secondary, 14f, 1f)
        binding.btnAddBlock.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(ColorUtils.setAlphaComponent(accent, 238))
        }
        binding.btnAddBlock.setTextColor(onColorInk(accent))

        binding.btnToggleDefinitions.background = cardSurface(null, 14f, 1f)
        binding.tvDefinitions.background = cardSurface(null, 16f, 1f)
        binding.tvProNote.background = cardSurface(secondary, 16f, 1f)
        binding.tvRetention.background = cardSurface(null, 14f, 1f)

        binding.stateBox.background = cardSurface(null, 20f, 1.1f)
        binding.btnRetry.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(ColorUtils.setAlphaComponent(accent, 238))
        }
        binding.btnRetry.setTextColor(onColorInk(accent))

        binding.pager.background = cardSurface(null, 18f, 1f)
        LiquidGlass.applySoft(binding.pager, radiusDp = 18f)
    }

    private fun startSessionCountdown() {
        countdownJob?.cancel()
        countdownJob = lifecycleScope.launch {
            while (isActive) {
                val remMs = (OwnerSession.expiresAtMs() - System.currentTimeMillis()).coerceAtLeast(0L)
                val totalSec = (remMs / 1000L).toInt()
                val mins = totalSec / 60
                val secs = totalSec % 60
                binding.tvSessionTimer.text = String.format(Locale.US, "LOCK %02d:%02d", mins, secs)
                val warnColor = if (totalSec <= 120) {
                    ThemeManager.getThemeWarningColor()
                } else {
                    ThemeManager.getThemeAccentColor()
                }
                binding.tvSessionTimer.setTextColor(warnColor)
                delay(1000L)
            }
        }
    }

    // ── Tabs & Filters ───────────────────────────────────────────────────────────────────────────

    private fun buildTabs() {
        binding.tabs.removeAllViews()
        Tab.values().forEach { t ->
            val tv = TextView(this).apply {
                tag = t
                text = getString(tabTitle(t))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = JarvisFonts.semibold
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setOnClickListener {
                    ViewSprings.pop(it, 0.94f, 1f)
                    selectTab(t)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            }
            binding.tabs.addView(tv)
        }
    }

    private fun tabTitle(t: Tab) = when (t) {
        Tab.OVERVIEW -> R.string.owner_tab_overview
        Tab.INSIGHTS -> R.string.owner_tab_insights
        Tab.DEVICES -> R.string.owner_tab_devices
        Tab.IPS -> R.string.owner_tab_ips
        Tab.ACTIVITY -> R.string.owner_tab_activity
        Tab.USER_CONTROL -> R.string.owner_tab_user_control
        Tab.USERS -> R.string.owner_tab_users
        Tab.COMM_INTEL -> R.string.owner_tab_comm_intel
    }

    private fun selectTab(t: Tab) {
        tab = t
        page = 0
        search = ""
        binding.etSearch.setText("")
        updateTabStyles()

        val hasSearch = t == Tab.DEVICES || t == Tab.IPS || t == Tab.USERS
        val chips = chipsFor(t)
        binding.filterBar.visibility = if (hasSearch || chips.isNotEmpty()) View.VISIBLE else View.GONE
        binding.etSearch.visibility = if (hasSearch) View.VISIBLE else View.GONE
        binding.etSearch.hint = when (t) {
            Tab.IPS -> getString(R.string.owner_search_ips)
            Tab.USERS -> "Search email or user ID"
            else -> getString(R.string.owner_search_devices)
        }
        renderChips(chips)
        binding.btnAddBlock.visibility = if (t == Tab.USER_CONTROL) View.VISIBLE else View.GONE
        load()
    }

    private fun updateTabStyles() {
        val accent = ThemeManager.getThemeAccentColor()
        val inkOnAccent = onColorInk(accent)
        val muted = resolveAttrColor(R.attr.themeTextSecondary, accent)
        for (i in 0 until binding.tabs.childCount) {
            val tv = binding.tabs.getChildAt(i) as? TextView ?: continue
            val selected = tv.tag == tab
            tv.background = if (selected) {
                GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accent, 238))
                }
            } else {
                cardSurface(null, 16f, 1f)
            }
            tv.setTextColor(if (selected) inkOnAccent else muted)
            tv.typeface = if (selected) JarvisFonts.bold else JarvisFonts.medium
        }
    }

    private fun chipsFor(t: Tab): List<Pair<Int, () -> Unit>> = when (t) {
        Tab.DEVICES -> listOf(
            R.string.owner_filter_any to { deviceWindowDays = 0 },
            R.string.owner_filter_24h to { deviceWindowDays = 1 },
            R.string.owner_filter_7d to { deviceWindowDays = 7 },
            R.string.owner_filter_30d to { deviceWindowDays = 30 }
        )
        Tab.INSIGHTS -> listOf(
            R.string.owner_range_14 to { trendDays = 14 },
            R.string.owner_range_7 to { trendDays = 7 },
            R.string.owner_range_30 to { trendDays = 30 }
        )
        Tab.ACTIVITY -> listOf(
            R.string.owner_filter_all to { eventType = "" },
            R.string.owner_filter_signins to { eventType = "sign_in" },
            R.string.owner_filter_opens to { eventType = "app_open" }
        )
        else -> emptyList()
    }

    private fun renderChips(items: List<Pair<Int, () -> Unit>>) {
        binding.chipFilters.removeAllViews()
        if (items.isEmpty()) return
        val accent = ThemeManager.getThemeAccentColor()
        val inkOnAccent = onColorInk(accent)
        val muted = resolveAttrColor(R.attr.themeTextSecondary, accent)

        var selectedIdx = when (tab) {
            Tab.DEVICES -> when (deviceWindowDays) {
                1 -> 1; 7 -> 2; 30 -> 3; else -> 0
            }
            Tab.INSIGHTS -> when (trendDays) {
                7 -> 1; 30 -> 2; else -> 0
            }
            Tab.ACTIVITY -> when (eventType) {
                "sign_in" -> 1; "app_open" -> 2; else -> 0
            }
            else -> 0
        }

        fun paintChips() {
            for (i in 0 until binding.chipFilters.childCount) {
                val tv = binding.chipFilters.getChildAt(i) as? TextView ?: continue
                val sel = i == selectedIdx
                tv.background = if (sel) {
                    GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(ColorUtils.setAlphaComponent(accent, 232))
                    }
                } else {
                    cardSurface(null, 14f, 1f)
                }
                tv.setTextColor(if (sel) inkOnAccent else muted)
                tv.typeface = if (sel) JarvisFonts.bold else JarvisFonts.medium
            }
        }

        items.forEachIndexed { idx, (labelRes, action) ->
            val tv = TextView(this).apply {
                text = getString(labelRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    ViewSprings.pop(it, 0.94f, 1f)
                    selectedIdx = idx
                    paintChips()
                    action()
                    page = 0
                    load()
                }
            }
            binding.chipFilters.addView(tv)
        }
        paintChips()
    }

    private fun setupSearch() {
        binding.etSearch.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) {
                search = binding.etSearch.text?.toString().orEmpty().trim()
                page = 0
                load()
                true
            } else false
        }
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val next = s?.toString().orEmpty().trim()
                if (next == search) return
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(420)
                    search = next
                    page = 0
                    load()
                }
            }
        })
    }

    // ── Loading & Routing ────────────────────────────────────────────────────────────────────────

    private fun load() {
        if (!OwnerSession.hasSession) {
            returnToPassword()
            return
        }
        loadJob?.cancel()
        showLoading()
        loadJob = lifecycleScope.launch {
            val res: OwnerResult<*> = when (tab) {
                Tab.OVERVIEW -> OwnerDashboardClient.overview().also { if (it is OwnerResult.Ok) renderOverview(it.value) }
                Tab.INSIGHTS -> OwnerDashboardClient.trends(trendDays).also { if (it is OwnerResult.Ok) renderInsights(it.value) }
                Tab.DEVICES -> OwnerDashboardClient.devices(page, search, deviceWindowDays).also { if (it is OwnerResult.Ok) renderPage(it.value) }
                Tab.IPS -> OwnerDashboardClient.ips(page, search).also { if (it is OwnerResult.Ok) renderPage(it.value) }
                Tab.ACTIVITY -> OwnerDashboardClient.events(page, eventType).also { if (it is OwnerResult.Ok) renderPage(it.value) }
                Tab.USER_CONTROL -> OwnerDashboardClient.blocks().also { if (it is OwnerResult.Ok) renderPage(it.value) }
                Tab.USERS -> OwnerDashboardClient.users(page, search).also { if (it is OwnerResult.Ok) renderPage(it.value) }
                Tab.COMM_INTEL -> OwnerDashboardClient.commIntelligence(applicationContext).also { if (it is OwnerResult.Ok) renderPage(it.value) }
            }
            if (res !is OwnerResult.Ok) handleFailure(res)
        }
    }

    private fun handleFailure(res: OwnerResult<*>) {
        when (res) {
            OwnerResult.SessionExpired, OwnerResult.NotSignedIn -> {
                Toast.makeText(this, R.string.owner_session_expired, Toast.LENGTH_LONG).show()
                returnToPassword()
            }
            OwnerResult.Network -> showState(getString(R.string.owner_pw_network), retry = true)
            else -> showState(getString(R.string.owner_error), retry = true)
        }
    }

    private fun showLoading() {
        binding.progress.visibility = View.VISIBLE
        binding.stateBox.visibility = View.GONE
        binding.overviewScroll.visibility = View.GONE
        binding.insightsScroll.visibility = View.GONE
        binding.list.visibility = View.GONE
        binding.pager.visibility = View.GONE
    }

    private fun showState(msg: String, retry: Boolean) {
        binding.progress.visibility = View.GONE
        binding.overviewScroll.visibility = View.GONE
        binding.insightsScroll.visibility = View.GONE
        binding.list.visibility = View.GONE
        binding.pager.visibility = View.GONE
        binding.stateBox.visibility = View.VISIBLE
        binding.tvState.text = msg
        binding.btnRetry.visibility = if (retry) View.VISIBLE else View.GONE
    }

    private fun stampUpdated() {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        binding.tvDashSubtitle.text = getString(R.string.owner_updated_fmt, time)
    }

    private fun renderPage(p: OwnerPage) {
        stampUpdated()
        binding.progress.visibility = View.GONE
        binding.overviewScroll.visibility = View.GONE
        binding.insightsScroll.visibility = View.GONE
        if (p.rows.isEmpty()) {
            showState(getString(R.string.owner_empty), retry = false)
            return
        }
        binding.stateBox.visibility = View.GONE
        binding.list.visibility = View.VISIBLE
        adapter.submit(p.rows)
        val totalPages = p.pageCount
        val hasMore = p.page + 1 < totalPages
        binding.pager.visibility = if (totalPages > 1) View.VISIBLE else View.GONE
        binding.tvPage.text = getString(R.string.owner_page_fmt, p.page + 1, totalPages, p.total)
        binding.btnPrev.isEnabled = p.page > 0
        binding.btnPrev.alpha = if (p.page > 0) 1f else 0.38f
        binding.btnNext.isEnabled = hasMore
        binding.btnNext.alpha = if (hasMore) 1f else 0.38f
    }

    // ── Overview Bento & Animated KPIs ───────────────────────────────────────────────────────────

    private fun renderOverview(o: OverviewData) {
        stampUpdated()
        binding.progress.visibility = View.GONE
        binding.stateBox.visibility = View.GONE
        binding.overviewScroll.visibility = View.VISIBLE
        binding.overviewScroll.scrollTo(0, 0)

        val nf = NumberFormat.getIntegerInstance()
        val notTracked = getString(R.string.owner_not_tracked)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()

        data class Kpi(val labelRes: Int, val rawNum: Long?, val display: String, val tone: Int, val note: String)
        val stats = listOf(
            Kpi(R.string.owner_stat_accounts, o.totalAccounts, nf.format(o.totalAccounts), accent, "Total verified user identities provisioned."),
            Kpi(R.string.owner_stat_mau, o.accountsActive30d, nf.format(o.accountsActive30d), secondary, "Unique accounts authenticating within the last 30 days."),
            Kpi(R.string.owner_stat_devices, o.totalDevices, nf.format(o.totalDevices), accent, "Registered installation IDs linked to JARVIS."),
            Kpi(R.string.owner_stat_recent_devices, o.devicesActive24h, nf.format(o.devicesActive24h), success, "Unique devices pinging telemetry in the last 24h (${o.devicesActive7d} in 7d)."),
            Kpi(R.string.owner_stat_free, o.freeUsers, nf.format(o.freeUsers), warning, "Standard tier identities currently active."),
            Kpi(R.string.owner_stat_pro, o.proUsers, o.proUsers?.let { nf.format(it) } ?: notTracked, secondary, o.proNote),
            Kpi(R.string.owner_stat_signins, o.signins24h, nf.format(o.signins24h), accent, "Authentication events in the past 24h (${o.signins7d} over 7d)."),
            Kpi(R.string.owner_stat_ips, o.distinctIps30d, nf.format(o.distinctIps30d), warning, "Distinct client IP addresses recorded within the retention window.")
        )

        binding.statGrid.removeAllViews()
        val inf = LayoutInflater.from(this)
        stats.forEachIndexed { idx, kpi ->
            val card = inf.inflate(R.layout.item_owner_stat, binding.statGrid, false)
            card.background = cardSurface(kpi.tone, 18f, 1.1f)
            val tvVal = card.findViewById<TextView>(R.id.tvStatValue)
            val tvLabel = card.findViewById<TextView>(R.id.tvStatLabel)
            val dot = card.findViewById<View>(R.id.vStatAccent)
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(kpi.tone)
            }
            tvLabel.text = getString(kpi.labelRes)
            tvVal.setTextColor(kpi.tone)

            val num = kpi.rawNum
            if (num != null && num > 0L) {
                ValueAnimator.ofInt(0, num.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).apply {
                    duration = 580L
                    startDelay = (idx * 35L).coerceAtMost(240L)
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        val v = (anim.animatedValue as Int).toLong()
                        tvVal.text = nf.format(if (anim.animatedFraction >= 1f) num else v)
                    }
                    start()
                }
            } else {
                tvVal.text = kpi.display
            }

            card.setOnClickListener {
                ViewSprings.pop(it, 0.94f, 1f)
                PremiumDialog.info(
                    this,
                    "KPI TELEMETRY",
                    getString(kpi.labelRes) + " · " + kpi.display,
                    kpi.note
                )
            }

            card.layoutParams = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            binding.statGrid.addView(card)
        }

        binding.tvDefinitions.text = getString(R.string.owner_overview_definitions)
        binding.tvProNote.text = listOf(o.proNote, o.presenceNote)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        binding.tvProNote.visibility = if (binding.tvProNote.text.isBlank()) View.GONE else View.VISIBLE
        binding.tvRetention.text = getString(R.string.owner_retention_fmt, o.ipRetentionDays)

        fillInlineRows(binding.recentSignins, o.recentSignins)
        fillInlineRows(binding.recentActivity, o.recentActivity)
    }

    // ── Insights & Interactive Analytics ─────────────────────────────────────────────────────────

    private fun renderInsights(t: TrendsData) {
        stampUpdated()
        binding.progress.visibility = View.GONE
        binding.stateBox.visibility = View.GONE
        binding.insightsScroll.visibility = View.VISIBLE
        binding.insightsScroll.scrollTo(0, 0)

        val box = binding.insightsContainer
        box.removeAllViews()

        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val errorColor = resolveAttrColor(R.attr.themeError, warning)

        val seriesList = listOf(
            TrendChartView.Series(getString(R.string.owner_legend_signins), secondary, t.daily.map { it.signIns }),
            TrendChartView.Series(getString(R.string.owner_legend_opens), accent, t.daily.map { it.appOpens }),
            TrendChartView.Series(getString(R.string.owner_legend_devices), success, t.daily.map { it.newDevices })
        )
        val chart = TrendChartView(this).apply {
            setData(t.daily.map { it.day }, seriesList)
        }

        val legendHint = TextView(this).apply {
            text = "Drag chart to scrub daily telemetry • Tap legend to toggle"
            setTextColor(resolveAttrColor(R.attr.themeTextMuted, accent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = JarvisFonts.mono
            setPadding(0, 0, 0, dp(8))
        }

        val legendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        seriesList.forEach { s ->
            val pill = TextView(this).apply {
                text = "● ${s.name}"
                setTextColor(s.color)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = JarvisFonts.semibold
                gravity = Gravity.CENTER
                minHeight = dp(48)
                background = badgeSurface(s.color)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginEnd = dp(6) }
                setOnClickListener { btn ->
                    ViewSprings.pop(btn, 0.94f, 1f)
                    val next = !chart.isSeriesVisible(s.name)
                    chart.setSeriesVisible(s.name, next)
                    btn.alpha = if (next) 1f else 0.42f
                }
            }
            legendRow.addView(pill)
        }

        val chartBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(legendHint)
            addView(chart)
            addView(legendRow)
        }
        box.addView(insightCard("${getString(R.string.owner_ins_daily)} · ${t.days}d", accent, chartBox))

        fun distribution(titleRes: Int, tone: Int, items: List<com.jarvis.assistant.owner.LabelCount>, palette: IntArray) {
            val content: View = if (items.isEmpty()) {
                TextView(this).apply {
                    text = getString(R.string.owner_no_data_yet)
                    setTextColor(resolveAttrColor(R.attr.themeTextMuted, tone))
                    textSize = 13f
                    typeface = JarvisFonts.regular
                }
            } else {
                DistributionView(this).apply { setData(items.map { it.label to it.count }, palette) }
            }
            box.addView(insightCard(getString(titleRes), tone, content))
        }

        distribution(R.string.owner_ins_models, accent, t.models, intArrayOf(accent, secondary, success, warning))
        distribution(R.string.owner_ins_android, success, t.androidVersions, intArrayOf(success, accent, warning, secondary))
        distribution(R.string.owner_ins_app, warning, t.appVersions, intArrayOf(warning, accent, secondary, errorColor))
        distribution(R.string.owner_ins_providers, secondary, t.providers, intArrayOf(secondary, accent, success))

        val nf = NumberFormat.getIntegerInstance()
        val sec = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf(
            Triple(R.string.owner_sec_locked, t.lockedNow, if (t.lockedNow > 0) errorColor else success),
            Triple(R.string.owner_sec_failed, t.failedAttempts24h, if (t.failedAttempts24h > 0) warning else success),
            Triple(R.string.owner_sec_sessions, t.activeDashboardSessions, accent)
        ).forEach { (labelRes, num, col) ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            r.addView(TextView(this).apply {
                text = getString(labelRes)
                setTextColor(resolveAttrColor(R.attr.themeTextPrimary, col))
                textSize = 13.5f
                typeface = JarvisFonts.medium
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            r.addView(TextView(this).apply {
                text = nf.format(num)
                textSize = 14f
                typeface = JarvisFonts.hudBold
                setTextColor(col)
                background = badgeSurface(col)
                setPadding(dp(12), dp(4), dp(12), dp(4))
            })
            sec.addView(r)
        }
        box.addView(insightCard(getString(R.string.owner_ins_security), errorColor, sec))
    }

    private fun insightCard(heading: String, tone: Int, content: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = cardSurface(tone, 20f, 1.15f)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }

        val titleTv = TextView(this@OwnerDashboardActivity).apply {
            text = heading.uppercase(Locale.US)
            textSize = 10.5f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.08f
            setTextColor(tone)
            setPadding(0, 0, 0, dp(10))
        }
        addView(titleTv)
        addView(content)
    }

    // ── Row Details & Floating Crystal Dialogs ───────────────────────────────────────────────────

    private fun showDetail(row: OwnerRow) {
        if (tab == Tab.USER_CONTROL && row.detail.startsWith("BLOCK|")) {
            val parts = row.detail.split("|", limit = 3)
            if (parts.size == 3) {
                PremiumDialog.confirm(
                    ctx = this,
                    eyebrow = "ACCESS CONTROL",
                    title = "Unblock Access?",
                    message = "Allow this ${parts[1]} identifier to reconnect to JARVIS?\n\n${parts[2]}",
                    confirmLabel = "UNBLOCK ACCESS"
                ) {
                    lifecycleScope.launch {
                        when (OwnerDashboardClient.setBlock(parts[1], parts[2], blocked = false)) {
                            is OwnerResult.Ok -> {
                                Toast.makeText(this@OwnerDashboardActivity, "Access unblocked ✓", Toast.LENGTH_SHORT).show()
                                load()
                            }
                            else -> Toast.makeText(this@OwnerDashboardActivity, R.string.owner_error, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                return
            }
        }
        when (row.actionKind) {
            "jcie_pause" -> {
                val targetPaused = row.actionFlag
                PremiumDialog.create(this)
                    .eyebrow("COMMUNICATION INTELLIGENCE")
                    .title(if (targetPaused) "Pause All Automation?" else "Clear Owner Global Pause?")
                    .message(
                        if (targetPaused) {
                            "Immediately pauses autonomous WhatsApp replies across all JCIE accounts. Incoming events remain queued for human review."
                        } else {
                            "Clears owner-initiated global pauses only. Accounts paused individually by users or still in initial setup stay paused."
                        }
                    )
                    .negative(getString(R.string.owner_close))
                    .positive(if (targetPaused) "Pause Globally" else "Clear Owner Pause") {
                        lifecycleScope.launch {
                            when (
                                val r = OwnerDashboardClient.jcieSetPaused(
                                    paused = targetPaused,
                                    reason = if (targetPaused) "owner_dashboard_pause" else "owner_dashboard_resume",
                                    scope = "global",
                                    confirmGlobal = true
                                )
                            ) {
                                is OwnerResult.Ok -> {
                                    Toast.makeText(
                                        this@OwnerDashboardActivity,
                                        if (targetPaused) "Global automation pause active." else "Owner global pause cleared.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    load()
                                }
                                else -> handleFailure(r)
                            }
                        }
                        true
                    }
                    .show()
                return
            }
            "jcie_revoke" -> {
                val connId = row.actionTargetId
                val connName = row.actionTargetLabel.ifBlank { row.title }
                if (connId.isNotBlank()) {
                    PremiumDialog.create(this)
                        .eyebrow("SECURITY REVOCATION")
                        .title("Revoke $connName?")
                        .message("Deletes encrypted provider credentials from the backend, cancels pending queued events, and immediately marks this connector revoked.")
                        .negative(getString(R.string.owner_close))
                        .positive("Revoke") {
                            lifecycleScope.launch {
                                when (val r = OwnerDashboardClient.jcieDisconnectConnector(connId)) {
                                    is OwnerResult.Ok -> {
                                        Toast.makeText(this@OwnerDashboardActivity, "Connector revoked.", Toast.LENGTH_SHORT).show()
                                        load()
                                    }
                                    else -> handleFailure(r)
                                }
                            }
                            true
                        }
                        .show()
                    return
                }
            }
        }

        val body = row.detail.ifBlank { listOf(row.line2, row.line3).filter { it.isNotBlank() }.joinToString("\n\n") }
        val tone = OwnerRowAdapter.resolveTone(this, row.tone)
        val light = ThemeManager.isCurrentThemeLight()
        val ink = resolveAttrColor(R.attr.themeTextPrimary, if (light) Color.rgb(15, 23, 42) else Color.WHITE)

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (row.badge.isNotBlank()) {
            content.addView(TextView(this).apply {
                text = row.badge
                setTextColor(tone)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = JarvisFonts.hudBold
                letterSpacing = 0.08f
                background = badgeSurface(tone)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            })
        }
        content.addView(TextView(this).apply {
            text = body
            setTextColor(ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.mono
            setLineSpacing(dp(2).toFloat(), 1f)
            background = cardSurface(tone, 14f, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        })

        PremiumDialog.create(this)
            .eyebrow("RECORD INSPECTOR")
            .title(row.title)
            .add(PremiumDialog.scrollOf(this, content, 0.52f))
            .negative(getString(R.string.owner_copy)) {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("jarvis_owner", row.title + "\n" + body))
                Toast.makeText(this, R.string.owner_copied, Toast.LENGTH_SHORT).show()
            }
            .positive(getString(R.string.owner_close))
            .show()
    }

    private fun fillInlineRows(container: LinearLayout, rows: List<OwnerRow>) {
        container.removeAllViews()
        if (rows.isEmpty()) {
            container.addView(TextView(this).apply {
                text = getString(R.string.owner_empty)
                setTextColor(resolveAttrColor(R.attr.themeTextMuted, ThemeManager.getThemeAccentColor()))
                textSize = 13f
                setPadding(dp(4), dp(6), dp(4), dp(6))
            })
            return
        }
        val inf = LayoutInflater.from(this)
        rows.forEach { row ->
            val v = inf.inflate(R.layout.item_owner_row, container, false)
            OwnerRowAdapter.bindRow(v, row)
            v.setOnClickListener {
                ViewSprings.pop(it, 0.94f, 1f)
                showDetail(row)
            }
            container.addView(v)
        }
    }

    private fun showAddBlockDialog() {
        val types = listOf("IP address", "Device install ID", "User account ID")
        val keys = listOf("ip", "device", "user")
        var selected = 0

        val palette = PremiumPalette.from(this)
        val accent = ThemeManager.getThemeAccentColor()
        val optionList = PremiumOptionList(this, palette, types, selected) { idx ->
            selected = idx
        }
        val input = PremiumDialog.styledField(
            this,
            accent,
            "Exact IP / device ID / user ID",
            "",
            password = false
        )
        val reason = PremiumDialog.styledField(
            this,
            accent,
            "Reason (optional)",
            "",
            password = false
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(PremiumDialog.fieldLabel(this@OwnerDashboardActivity, "IDENTIFIER TYPE", accent))
            addView(optionList.view)
            addView(PremiumDialog.spacer(this@OwnerDashboardActivity, 10f))
            addView(PremiumDialog.fieldLabel(this@OwnerDashboardActivity, "TARGET IDENTIFIER", accent))
            addView(input)
            addView(PremiumDialog.spacer(this@OwnerDashboardActivity, 10f))
            addView(PremiumDialog.fieldLabel(this@OwnerDashboardActivity, "REASON", accent))
            addView(reason)
        }

        PremiumDialog.create(this)
            .eyebrow("ACCESS ENFORCEMENT")
            .title("Block user, IP or device")
            .destructive(true)
            .add(PremiumDialog.scrollOf(this, content, 0.56f))
            .focus(input)
            .negative("Cancel")
            .positive("Block Target") {
                val target = input.text?.toString()?.trim().orEmpty()
                if (target.isBlank()) {
                    Toast.makeText(this, "Enter an identifier", Toast.LENGTH_SHORT).show()
                    return@positive false
                }
                lifecycleScope.launch {
                    when (OwnerDashboardClient.setBlock(keys[selected], target, reason.text?.toString().orEmpty(), true)) {
                        is OwnerResult.Ok -> {
                            Toast.makeText(this@OwnerDashboardActivity, "Access block saved ✓", Toast.LENGTH_SHORT).show()
                            load()
                        }
                        else -> Toast.makeText(this@OwnerDashboardActivity, "Could not save block. Check identifier.", Toast.LENGTH_SHORT).show()
                    }
                }
                true
            }
            .show()
    }

    // ── Session Lifetime & Security ──────────────────────────────────────────────────────────────

    private fun scheduleExpiry() {
        expiryJob?.cancel()
        expiryJob = lifecycleScope.launch {
            val wait = OwnerSession.expiresAtMs() - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            Toast.makeText(this@OwnerDashboardActivity, R.string.owner_session_expired, Toast.LENGTH_LONG).show()
            returnToPassword()
        }
    }

    private fun returnToPassword() {
        expiryJob?.cancel()
        countdownJob?.cancel()
        OwnerSession.clear()
        startActivity(Intent(this, OwnerPasswordActivity::class.java))
        finish()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isFinishing) finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        countdownJob?.cancel()
        if (!isChangingConfigurations) {
            CoroutineScope(Dispatchers.IO).launch { OwnerDashboardClient.endSession() }
        }
    }

    private fun resolveAttrColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
