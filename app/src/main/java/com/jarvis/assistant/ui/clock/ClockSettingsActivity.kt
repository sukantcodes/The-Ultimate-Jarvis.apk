package com.jarvis.assistant.ui.clock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.clock.AlarmDraft
import com.jarvis.assistant.clock.ClockFormat
import com.jarvis.assistant.clock.ClockResult
import com.jarvis.assistant.clock.ClockSettings
import com.jarvis.assistant.clock.ClockTimerManager
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.theme.ChatThemeColors
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import java.time.Instant
import java.time.ZonedDateTime
import java.util.Locale

/**
 * Full-Featured Jarvis Clock Suite:
 * 1) Clock & World Zones (Live orbital chronometer dial + World Time + Settings shortcuts)
 * 2) Alarms Hub (Live Next Alarm ticker + Quick Nap Presets + Instant Alarm toggles)
 * 3) Countdown Timer (Animated orbital progress ring + Presets + Real OS AlarmManager alerts)
 * 4) Precision Stopwatch (Monotonic 10ms chronometer + Fastest/Slowest Lap analyzer)
 */
class ClockSettingsActivity : ClockPageActivity() {

    override val titleRes = R.string.clock_title
    override val subtitleRes = R.string.clock_subtitle

    private enum class SuiteTab(val label: String) {
        CLOCK("Clock"),
        ALARMS("Alarms"),
        TIMER("Timer"),
        STOPWATCH("Stopwatch")
    }

    private var activeTab = SuiteTab.CLOCK
    private val uiHandler = Handler(Looper.getMainLooper())

    private var timerRingView: TimerProgressRingView? = null
    private var timerStatusText: TextView? = null
    private var swReadoutView: TextView? = null
    private var worldClockRows: List<Triple<String, TextView, TextView>> = emptyList()

    private val liveTicker = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            updateLiveViews()
            val delayMs = when (activeTab) {
                SuiteTab.STOPWATCH -> if (ClockTimerManager.isStopwatchRunning(this@ClockSettingsActivity)) 50L else 500L
                SuiteTab.TIMER -> if (ClockTimerManager.isTimerRunning(this@ClockSettingsActivity)) 100L else 1000L
                else -> 1000L
            }
            uiHandler.postDelayed(this, delayMs)
        }
    }

    override fun onStart() {
        super.onStart()
        ClockTimerManager.ensureTimerChannel(this)
        uiHandler.removeCallbacks(liveTicker)
        uiHandler.post(liveTicker)
    }

    override fun onStop() {
        uiHandler.removeCallbacks(liveTicker)
        super.onStop()
    }

    override fun buildContent(container: LinearLayout) {
        timerRingView = null
        timerStatusText = null
        swReadoutView = null
        worldClockRows = emptyList()

        addNotices(container)
        addSuiteTabs(container)

        when (activeTab) {
            SuiteTab.CLOCK -> buildClockTab(container)
            SuiteTab.ALARMS -> buildAlarmsTab(container)
            SuiteTab.TIMER -> buildTimerTab(container)
            SuiteTab.STOPWATCH -> buildStopwatchTab(container)
        }
    }

    private fun addSuiteTabs(container: LinearLayout) {
        val accent = ThemeManager.getThemeAccentColor(this)
        val inkOnAccent = ChatThemeColors.onColor(accent)
        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        SuiteTab.values().forEachIndexed { idx, tab ->
            val selected = activeTab == tab
            row.addView(TextView(this).apply {
                text = tab.label
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = if (selected) JarvisFonts.bold else JarvisFonts.medium
                setTextColor(if (selected) inkOnAccent else secondaryInk())
                setPadding(dp(15), dp(10), dp(15), dp(10))
                background = if (selected) {
                    GradientDrawable().apply {
                        cornerRadius = dp(16).toFloat()
                        setColor(ColorUtils.setAlphaComponent(accent, 238))
                    }
                } else {
                    ThemeManager.createDynamicCardDrawable(this@ClockSettingsActivity, radiusDp = 16f, strokeWidthDp = 1f)
                }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx < SuiteTab.values().lastIndex) dp(8) else 0
                }
                setOnClickListener {
                    ViewSprings.pop(it)
                    if (activeTab != tab) {
                        activeTab = tab
                        render()
                    }
                }
            })
        }
        scroller.addView(row)
        container.addView(scroller)
    }

    // ── Tab 1: Clock & World Time ────────────────────────────────────────────────────────────────

    private fun buildClockTab(container: LinearLayout) {
        val settings = engine.settings()
        val accent = ThemeManager.getThemeAccentColor(this)

        val dialCard = card(accentTone = accent)
        val dial = JarvisChronometerView(this).apply {
            updateSettings(settings)
            setOnClickListener { ViewSprings.pop(it) }
        }
        dialCard.addView(dial)

        val next = engine.nextAlarm()
        val nextPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeManager.createDynamicBadgeDrawable(this@ClockSettingsActivity, accent)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                ViewSprings.pop(it)
                startActivity(Intent(this@ClockSettingsActivity, AlarmsActivity::class.java))
            }
        }
        nextPill.addView(text(
            if (next != null) {
                "${getString(R.string.clock_next_alarm)}: ${ClockFormat.time(this, next.first.hour, next.first.minute, settings)} (${ClockFormat.timeUntil(this, next.second)})"
            } else {
                "${getString(R.string.clock_next_alarm)}: ${getString(R.string.clock_next_alarm_none)}"
            },
            12.5f,
            primary = true,
            bold = true
        ).apply {
            setTextColor(accent)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        nextPill.addView(text("›", 18f, primary = false).apply { setTextColor(accent) })
        dialCard.addView(nextPill)
        container.addView(dialCard)

        // World clocks card
        val worldCard = card()
        val worldHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        worldHead.addView(text("World Clocks", 16f, primary = true, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        worldHead.addView(button("+ Add Zone") { showAddWorldZoneDialog() })
        worldCard.addView(worldHead)

        val zones = ClockTimerManager.selectedWorldZones(this)
        val builtRows = ArrayList<Triple<String, TextView, TextView>>()
        if (zones.isEmpty()) {
            worldCard.addView(text("Tap + Add Zone to track global city times.", 13f, primary = false).apply {
                setPadding(0, dp(6), 0, dp(4))
            })
        } else {
            val now = Instant.now()
            zones.forEachIndexed { idx, zid ->
                if (idx > 0) worldCard.addView(divider())
                val (timeTxt, relTxt) = ClockTimerManager.formatWorldRow(this, zid, settings, now)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(52)
                    setPadding(0, dp(8), 0, dp(8))
                    setOnLongClickListener {
                        PremiumDialog.confirm(
                            this@ClockSettingsActivity,
                            "WORLD CLOCK",
                            "Remove ${ClockTimerManager.cityNameFor(zid)}?",
                            "Remove this city from your World Clock panel?",
                            confirmLabel = "Remove",
                            destructive = true
                        ) {
                            ClockTimerManager.removeWorldZone(this@ClockSettingsActivity, zid)
                            render()
                        }
                        true
                    }
                }
                val metaCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                metaCol.addView(text(ClockTimerManager.cityNameFor(zid), 15f, primary = true, bold = true))
                val relTv = text(relTxt, 12f, primary = false)
                metaCol.addView(relTv)

                val timeTv = TextView(this).apply {
                    text = timeTxt
                    setTextColor(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                    typeface = JarvisFonts.hudBold
                }
                row.addView(metaCol)
                row.addView(timeTv)
                worldCard.addView(row)
                builtRows += Triple(zid, timeTv, relTv)
            }
        }
        worldClockRows = builtRows
        container.addView(worldCard)

        // Original Clock Settings Pages Card (100% preserved navigation)
        val pagesCard = card()
        val pages = listOf(
            Triple(R.string.clock_alarms_title, R.string.clock_alarms_subtitle, AlarmsActivity::class.java),
            Triple(R.string.clock_tones_title, R.string.clock_tones_subtitle, AlarmTonesActivity::class.java),
            Triple(R.string.clock_display_title, R.string.clock_display_subtitle, ClockDisplayActivity::class.java),
            Triple(R.string.clock_behaviour_title, R.string.clock_behaviour_subtitle, AlarmBehaviourActivity::class.java)
        )
        pages.forEachIndexed { index, (tRes, sRes, target) ->
            if (index > 0) pagesCard.addView(divider())
            pagesCard.addView(actionRow(getString(tRes), getString(sRes)) {
                startActivity(Intent(this, target))
            })
        }
        container.addView(pagesCard)
    }

    private fun showAddWorldZoneDialog() {
        val current = ClockTimerManager.selectedWorldZones(this).toSet()
        val choices = ClockTimerManager.AVAILABLE_ZONES.filter { it.zoneId !in current }
        if (choices.isEmpty()) {
            Toast.makeText(this, "All major cities are already added (long-press a city to remove)", Toast.LENGTH_LONG).show()
            return
        }
        PremiumDialog.choice(
            ctx = this,
            eyebrow = "GLOBAL TIMEZONES",
            title = "Add World Clock",
            options = choices.map { "${it.city} (${it.offsetBadge})" },
            selectedIndex = 0
        ) { which ->
            ClockTimerManager.addWorldZone(this, choices[which].zoneId)
            render()
        }
    }

    // ── Tab 2: Quick Alarms Hub ──────────────────────────────────────────────────────────────────

    private fun buildAlarmsTab(container: LinearLayout) {
        val settings = engine.settings()
        val accent = ThemeManager.getThemeAccentColor(this)
        val next = engine.nextAlarm()

        val summary = card(accentTone = accent)
        summary.addView(text(getString(R.string.clock_next_alarm), 13f, primary = false))
        if (next == null) {
            summary.addView(text(getString(R.string.clock_next_alarm_none), 20f, primary = true, bold = true).apply {
                setPadding(0, dp(4), 0, dp(2))
            })
            summary.addView(text(getString(R.string.clock_next_alarm_hint), 12.5f, primary = false))
        } else {
            val (alarm, at) = next
            summary.addView(TextView(this).apply {
                text = ClockFormat.time(this@ClockSettingsActivity, alarm.hour, alarm.minute, settings)
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                typeface = JarvisFonts.hudBold
                setPadding(0, dp(4), 0, 0)
            })
            summary.addView(text(ClockFormat.whenText(this, at, settings) + " · " + ClockFormat.timeUntil(this, at), 13f, primary = true))
            summary.addView(text(ClockFormat.title(this, alarm) + " · " + ClockFormat.repeatSummary(this, alarm, settings), 12f, primary = false).apply {
                setPadding(0, dp(3), 0, 0)
            })
        }
        summary.addView(button(getString(R.string.clock_alarms_title), filled = true) {
            startActivity(Intent(this, AlarmsActivity::class.java))
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = 0
                topMargin = dp(12)
                width = ViewGroup.LayoutParams.MATCH_PARENT
            }
        })
        container.addView(summary)

        // One-tap quick alarms
        val quickCard = card()
        quickCard.addView(sectionTitle("One-Tap Quick Alarms", "Schedule an instant wake alert from now"))
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(15 to "+15 min", 30 to "+30 min", 60 to "+1 hour").forEachIndexed { idx, (mins, label) ->
            val btn = button(label) {
                val target = ZonedDateTime.now().plusMinutes(mins.toLong())
                when (val res = engine.create(AlarmDraft(hour = target.hour, minute = target.minute, label = "Quick $label"))) {
                    is ClockResult.Ok -> toastScheduled(res.nextRingMillis)
                    is ClockResult.Failed -> showFailure(res)
                }
            }
            presetRow.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (idx < 2) dp(8) else 0
            })
        }
        quickCard.addView(presetRow)
        container.addView(quickCard)

        // Saved alarms quick toggle card
        val alarms = engine.alarms().sortedWith(compareBy({ it.hour }, { it.minute }))
        if (alarms.isNotEmpty()) {
            val listCard = card()
            listCard.addView(sectionTitle("Saved Alarms (${alarms.size})"))
            alarms.take(6).forEachIndexed { idx, alarm ->
                if (idx > 0) listCard.addView(divider())
                val title = ClockFormat.time(this, alarm.hour, alarm.minute, settings)
                val sub = ClockFormat.title(this, alarm) + " · " + ClockFormat.repeatSummary(this, alarm, settings)
                listCard.addView(switchRow(title, sub, alarm.enabled) { on ->
                    when (val r = engine.setEnabled(alarm.id, on)) {
                        is ClockResult.Ok -> toastScheduled(if (on) r.nextRingMillis else null)
                        is ClockResult.Failed -> {
                            showFailure(r)
                            render()
                        }
                    }
                })
            }
            container.addView(listCard)
        }
    }

    // ── Tab 3: Countdown Timer ───────────────────────────────────────────────────────────────────

    private fun buildTimerTab(container: LinearLayout) {
        val accent = ThemeManager.getThemeAccentColor(this)
        val running = ClockTimerManager.isTimerRunning(this)
        val rem = ClockTimerManager.timerRemainingMs(this)
        val total = ClockTimerManager.timerTotalMs(this)

        val dialCard = card(accentTone = accent)
        val ring = TimerProgressRingView(this).apply {
            updateState(rem, total, running, ClockTimerManager.timerLabel(this@ClockSettingsActivity))
        }
        timerRingView = ring
        dialCard.addView(ring)

        timerStatusText = text(
            if (running) "Running • Background OS alert armed" else if (rem == 0L) "Complete" else "Ready",
            12.5f,
            primary = false
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        }
        dialCard.addView(timerStatusText)

        val ctrlRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val primaryBtn = button(if (running) "PAUSE" else if (rem < total && rem > 0L) "RESUME" else "START", filled = true) {
            if (ClockTimerManager.isTimerRunning(this)) ClockTimerManager.pauseTimer(this)
            else ClockTimerManager.startOrResumeTimer(this)
            render()
        }
        val plusOneBtn = button("+1 Min") {
            ClockTimerManager.addMinuteToTimer(this)
            render()
        }
        val resetBtn = button("Reset") {
            ClockTimerManager.resetTimer(this)
            render()
        }
        ctrlRow.addView(primaryBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginEnd = dp(8) })
        ctrlRow.addView(plusOneBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        ctrlRow.addView(resetBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dialCard.addView(ctrlRow)
        container.addView(dialCard)

        val presetCard = card()
        presetCard.addView(sectionTitle("Quick Timer Presets", "Tap any duration or set a custom countdown"))
        val presets = listOf(
            60L to "1m",
            180L to "3m",
            300L to "5m",
            600L to "10m",
            900L to "15m",
            1500L to "25m"
        )
        presets.chunked(3).forEachIndexed { rIdx, rowList ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = if (rIdx > 0) dp(8) else 0 }
            }
            rowList.forEachIndexed { cIdx, (sec, lbl) ->
                r.addView(button(lbl) {
                    ClockTimerManager.setTimerPreset(this, sec, "$lbl Timer")
                    render()
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (cIdx < 2) dp(8) else 0
                })
            }
            presetCard.addView(r)
        }
        presetCard.addView(button("Custom Duration…") { showCustomTimerDialog() }.apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = 0
                topMargin = dp(10)
                width = ViewGroup.LayoutParams.MATCH_PARENT
            }
        })
        container.addView(presetCard)
    }

    private fun showCustomTimerDialog() {
        PremiumDialog.input(
            ctx = this,
            eyebrow = "CUSTOM COUNTDOWN",
            title = "Set Timer Duration",
            hint = "Minutes (e.g., 12 or 45)",
            initial = "15",
            confirmLabel = "Set Timer"
        ) { raw ->
            val mins = raw.trim().toLongOrNull()
            if (mins != null && mins in 1L..720L) {
                ClockTimerManager.setTimerPreset(this, mins * 60L, "${mins}m Focus Timer")
                render()
            } else {
                Toast.makeText(this, "Enter minutes between 1 and 720", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ── Tab 4: Precision Stopwatch ───────────────────────────────────────────────────────────────

    private fun buildStopwatchTab(container: LinearLayout) {
        val accent = ThemeManager.getThemeAccentColor(this)
        val success = ThemeManager.getThemeSuccessColor(this)
        val warning = ThemeManager.getThemeWarningColor(this)
        val swRunning = ClockTimerManager.isStopwatchRunning(this)
        val elapsed = ClockTimerManager.stopwatchElapsedMs(this)
        val laps = ClockTimerManager.stopwatchLaps(this)

        val swCard = card(accentTone = accent)
        swCard.addView(text("PRECISION CHRONOMETER", 10.5f, primary = false, bold = true).apply {
            gravity = Gravity.CENTER
            setTextColor(accent)
        })
        val readout = TextView(this).apply {
            text = ClockTimerManager.formatStopwatch(elapsed)
            gravity = Gravity.CENTER
            setTextColor(primaryInk())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f)
            typeface = JarvisFonts.hudBold
            setPadding(0, dp(14), 0, dp(18))
        }
        swReadoutView = readout
        swCard.addView(readout)

        val ctrl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val startPause = button(if (swRunning) "PAUSE" else if (elapsed > 0L) "RESUME" else "START", filled = true) {
            if (ClockTimerManager.isStopwatchRunning(this)) ClockTimerManager.pauseStopwatch(this)
            else ClockTimerManager.startStopwatch(this)
            render()
        }
        val lapBtn = button("LAP") {
            if (ClockTimerManager.stopwatchElapsedMs(this) > 0L) {
                ClockTimerManager.recordLap(this)
                render()
            }
        }
        val resetBtn = button("RESET") {
            ClockTimerManager.resetStopwatch(this)
            render()
        }
        ctrl.addView(startPause, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginEnd = dp(8) })
        ctrl.addView(lapBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        ctrl.addView(resetBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        swCard.addView(ctrl)
        container.addView(swCard)

        if (laps.isNotEmpty()) {
            val lapsCard = card()
            val headRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }
            headRow.addView(text("Recorded Laps (${laps.size})", 15.5f, primary = true, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            headRow.addView(button("Copy") {
                val report = laps.joinToString("\n") {
                    String.format(
                        Locale.US,
                        "#%02d  +%s  (Total %s)",
                        it.index,
                        ClockTimerManager.formatStopwatch(it.lapMs),
                        ClockTimerManager.formatStopwatch(it.totalMs)
                    )
                }
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Jarvis Stopwatch Laps", report))
                Toast.makeText(this, "Laps copied", Toast.LENGTH_SHORT).show()
            })
            lapsCard.addView(headRow)

            val fastest = if (laps.size >= 2) laps.minOf { it.lapMs } else -1L
            val slowest = if (laps.size >= 2) laps.maxOf { it.lapMs } else -1L

            laps.forEachIndexed { idx, lap ->
                if (idx > 0) lapsCard.addView(divider())
                val tone = when {
                    lap.lapMs == fastest -> success
                    lap.lapMs == slowest -> warning
                    else -> secondaryInk()
                }
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, dp(8))
                }
                r.addView(TextView(this).apply {
                    text = String.format(Locale.US, "LAP %02d", lap.index)
                    setTextColor(tone)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = JarvisFonts.hudBold
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                r.addView(TextView(this).apply {
                    text = "+${ClockTimerManager.formatStopwatch(lap.lapMs)}"
                    setTextColor(tone)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = JarvisFonts.monoBold
                    setPadding(0, 0, dp(12), 0)
                })
                r.addView(TextView(this).apply {
                    text = ClockTimerManager.formatStopwatch(lap.totalMs)
                    setTextColor(primaryInk())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = JarvisFonts.mono
                })
                lapsCard.addView(r)
            }
            container.addView(lapsCard)
        }
    }

    // ── Real-time Tick Sync ──────────────────────────────────────────────────────────────────────

    private fun updateLiveViews() {
        val settings = engine.settings()
        if (worldClockRows.isNotEmpty()) {
            val now = Instant.now()
            worldClockRows.forEach { (zid, tView, rView) ->
                val (timeTxt, relTxt) = ClockTimerManager.formatWorldRow(this, zid, settings, now)
                tView.text = timeTxt
                rView.text = relTxt
            }
        }
        timerRingView?.let { ring ->
            val expiredNow = ClockTimerManager.clearCompletedStateIfExpired(this)
            val isRunning = ClockTimerManager.isTimerRunning(this)
            val rem = ClockTimerManager.timerRemainingMs(this)
            val total = ClockTimerManager.timerTotalMs(this)
            ring.updateState(rem, total, isRunning, ClockTimerManager.timerLabel(this))
            if (expiredNow) render()
            else timerStatusText?.text = if (isRunning) {
                "Running • Background OS alert armed"
            } else if (rem == 0L) {
                "Timer Complete ✓"
            } else {
                "Paused / Ready"
            }
        }
        swReadoutView?.let { tv ->
            tv.text = ClockTimerManager.formatStopwatch(ClockTimerManager.stopwatchElapsedMs(this))
        }
    }
}
