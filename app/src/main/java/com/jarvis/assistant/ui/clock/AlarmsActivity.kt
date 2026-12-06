package com.jarvis.assistant.ui.clock

import android.app.DatePickerDialog
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.clock.AlarmDraft
import com.jarvis.assistant.clock.AlarmItem
import com.jarvis.assistant.clock.AlarmPatch
import com.jarvis.assistant.clock.ClockEngine
import com.jarvis.assistant.clock.ClockFormat
import com.jarvis.assistant.clock.ClockResult
import com.jarvis.assistant.clock.ClockSettings
import com.jarvis.assistant.clock.ToneCatalog
import com.jarvis.assistant.clock.ToneChoice
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.theme.ChatThemeColors
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Full crystal-glass Alarm Manager: live Next-Alarm hero, 1-tap quick nap alarms,
 * search & status filters, >=48dp touch targets, and Crystal PremiumDialog editor.
 */
class AlarmsActivity : ClockPageActivity() {

    private var searchQuery: String = ""
    private var alarmFilter: AlarmFilter = AlarmFilter.ALL
    private var alarmListContainer: LinearLayout? = null
    private var alarmListHeader: TextView? = null

    private enum class AlarmFilter { ALL, ON, OFF }

    override val titleRes = R.string.clock_alarms_title
    override val subtitleRes = R.string.clock_alarms_subtitle

    override fun buildContent(container: LinearLayout) {
        val settings = engine.settings()
        val accent = ThemeManager.getThemeAccentColor(this)
        addNotices(container)

        container.addView(nextAlarmCard())

        val allAlarms = engine.alarms()
        val enabledCount = allAlarms.count { it.enabled }
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(10))
        }
        statsRow.addView(
            statPill(getString(R.string.clock_alarm_total_fmt, allAlarms.size), false),
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
        )
        statsRow.addView(
            statPill(getString(R.string.clock_alarm_active_fmt, enabledCount), enabledCount > 0),
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        container.addView(statsRow)

        val primaryAdd = button("+ " + getString(R.string.clock_add_alarm), filled = true) { openEditor(null) }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        container.addView(primaryAdd)

        // One-tap nap/reminder presets row
        val napRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        listOf(15 to "+15m Nap", 30 to "+30m", 60 to "+1h").forEachIndexed { idx, (mins, lbl) ->
            napRow.addView(button(lbl) {
                val at = ZonedDateTime.now().plusMinutes(mins.toLong())
                when (val r = engine.create(AlarmDraft(hour = at.hour, minute = at.minute, label = lbl))) {
                    is ClockResult.Ok -> toastScheduled(r.nextRingMillis)
                    is ClockResult.Failed -> showFailure(r)
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (idx < 2) dp(8) else 0
            })
        }
        container.addView(napRow)

        val search = EditText(this).apply {
            hint = getString(R.string.clock_alarm_search_hint)
            setText(searchQuery)
            setSingleLine()
            setTextColor(primaryInk())
            setHintTextColor(secondaryInk())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = JarvisFonts.regular
            minHeight = dp(48)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = ThemeManager.createDynamicCardDrawable(
                this@AlarmsActivity,
                radiusDp = 16f,
                strokeWidthDp = 1f,
                accentColor = ColorUtils.setAlphaComponent(accent, 110)
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString().orEmpty()
                    renderAlarmList(engine.settings())
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        container.addView(
            search,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        val filters = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf(
            AlarmFilter.ALL to getString(R.string.clock_filter_all),
            AlarmFilter.ON to getString(R.string.clock_filter_on),
            AlarmFilter.OFF to getString(R.string.clock_filter_off)
        ).forEachIndexed { idx, (filter, label) ->
            val selected = alarmFilter == filter
            filters.addView(
                button(label, filled = selected) {
                    alarmFilter = filter
                    render()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx < 2) dp(8) else 0
                }
            )
        }
        container.addView(filters)

        alarmListHeader = text("", 15.5f, primary = true, bold = true).apply {
            setPadding(0, dp(16), 0, dp(10))
        }
        container.addView(alarmListHeader)
        alarmListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(alarmListContainer)
        renderAlarmList(settings)
    }

    private fun renderAlarmList(settings: ClockSettings) {
        val target = alarmListContainer ?: return
        val allAlarms = engine.alarms()
        val alarms = allAlarms.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id })).filter { alarm ->
            val passFilter = when (alarmFilter) {
                AlarmFilter.ALL -> true
                AlarmFilter.ON -> alarm.enabled
                AlarmFilter.OFF -> !alarm.enabled
            }
            val q = searchQuery.trim().lowercase(Locale.getDefault())
            val passSearch = q.isEmpty() ||
                ClockFormat.title(this, alarm).lowercase(Locale.getDefault()).contains(q) ||
                ClockFormat.time(this, alarm.hour, alarm.minute, settings).lowercase(Locale.getDefault()).contains(q)
            passFilter && passSearch
        }

        alarmListHeader?.text = getString(R.string.clock_alarm_list_header_fmt, alarms.size)
        target.removeAllViews()
        when {
            allAlarms.isEmpty() -> target.addView(emptyAlarmsCard())
            alarms.isEmpty() -> target.addView(card().apply {
                addView(text(getString(R.string.clock_alarm_no_match), 13.5f, primary = false))
            })
            else -> alarms.forEach { target.addView(alarmCard(it, settings)) }
        }
    }

    private fun statPill(label: String, active: Boolean): View {
        val accent = ThemeManager.getThemeAccentColor(this)
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 12f
            typeface = JarvisFonts.bold
            setTextColor(if (active) ChatThemeColors.onColor(accent) else primaryInk())
            background = if (active) {
                GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accent, 232))
                }
            } else {
                ThemeManager.createDynamicCardDrawable(this@AlarmsActivity, radiusDp = 14f, strokeWidthDp = 1f)
            }
        }
    }

    private fun emptyAlarmsCard(): View = card().apply {
        addView(text("◷", 34f, primary = true, bold = true))
        addView(text(getString(R.string.clock_no_alarms), 15.5f, primary = true, bold = true).apply { setPadding(0, dp(6), 0, dp(4)) })
        addView(text(getString(R.string.clock_empty_alarm_hint), 13f, primary = false))
        addView(button(getString(R.string.clock_add_alarm), filled = true) { openEditor(null) }.apply {
            (layoutParams as LinearLayout.LayoutParams).apply { marginStart = 0; topMargin = dp(12) }
        })
    }

    private fun nextAlarmCard(): View {
        val accent = ThemeManager.getThemeAccentColor(this)
        val card = card(accentTone = accent)
        card.addView(text("◷  " + getString(R.string.clock_next_alarm), 12.5f, primary = false).apply {
            setTextColor(accent)
            typeface = JarvisFonts.hudBold
        })
        val next = engine.nextAlarm()
        if (next == null) {
            card.addView(text(getString(R.string.clock_next_alarm_none), 19f, primary = true, bold = true).apply { setPadding(0, dp(8), 0, dp(2)) })
            card.addView(text(getString(R.string.clock_next_alarm_hint), 12f, primary = false))
        } else {
            val (alarm, at) = next
            val settings = engine.settings()
            card.addView(TextView(this).apply {
                text = ClockFormat.time(this@AlarmsActivity, alarm.hour, alarm.minute, settings)
                setTextColor(primaryInk())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
                typeface = JarvisFonts.hudBold
                setPadding(0, dp(6), 0, 0)
            })
            card.addView(text(ClockFormat.whenText(this, at, settings) + " · " + ClockFormat.timeUntil(this, at), 13f, primary = true))
            card.addView(text(ClockFormat.title(this, alarm) + " · " + ClockFormat.repeatSummary(this, alarm, settings), 12f, primary = false).apply {
                setPadding(0, dp(4), 0, 0)
            })
        }
        return card
    }

    private fun alarmCard(alarm: AlarmItem, settings: ClockSettings): View {
        val accent = ThemeManager.getThemeAccentColor(this)
        val c = card(accentTone = if (alarm.enabled) accent else null)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                ViewSprings.pop(c)
                openEditor(alarm)
            }
        }
        val timeView = TextView(this).apply {
            text = ClockFormat.time(this@AlarmsActivity, alarm.hour, alarm.minute, settings)
            setTextColor(if (alarm.enabled) primaryInk() else secondaryInk())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            typeface = JarvisFonts.hudBold
        }
        info.addView(timeView)
        info.addView(text(ClockFormat.title(this, alarm), 14.5f, primary = true, bold = true).apply { setPadding(0, dp(2), 0, 0) })
        info.addView(text(ClockFormat.repeatSummary(this, alarm, settings), 12f, primary = false))
        info.addView(text(
            ToneCatalog.describe(this, ToneChoice.of(alarm)) + if (alarm.vibrate) " · " + getString(R.string.clock_vibrate_short) else "",
            12f,
            primary = false
        ))
        if (alarm.snoozedUntilMillis > System.currentTimeMillis()) {
            val zdt = ZonedDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(alarm.snoozedUntilMillis),
                java.time.ZoneId.systemDefault()
            )
            info.addView(text(
                getString(R.string.clock_snoozed_until, ClockFormat.time(this, zdt.hour, zdt.minute, settings)),
                12f,
                primary = true
            ).apply { setTextColor(accent) })
        }
        top.addView(info)

        val toggle = SwitchCompat(this).apply {
            isChecked = alarm.enabled
            ThemeManager.tintSwitch(this, accent)
            contentDescription = getString(R.string.clock_alarm_switch_desc, ClockFormat.title(this@AlarmsActivity, alarm))
            setOnCheckedChangeListener { _, on ->
                when (val r = engine.setEnabled(alarm.id, on)) {
                    is ClockResult.Ok -> {
                        toastScheduled(if (on) r.nextRingMillis else null)
                        if (!on) Toast.makeText(this@AlarmsActivity, R.string.clock_alarm_off_toast, Toast.LENGTH_SHORT).show()
                    }
                    is ClockResult.Failed -> {
                        showFailure(r)
                        render()
                    }
                }
            }
        }
        top.addView(toggle)
        c.addView(top)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        actions.addView(button(getString(R.string.clock_edit)) { openEditor(alarm) }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = 0
        })
        actions.addView(button(getString(R.string.clock_delete)) { confirmDelete(alarm) })
        c.addView(actions)
        return c
    }

    private fun confirmDelete(alarm: AlarmItem) {
        PremiumDialog.confirm(
            ctx = this,
            eyebrow = "REMOVE ALARM",
            title = getString(R.string.clock_delete_title),
            message = getString(
                R.string.clock_delete_message,
                ClockFormat.title(this, alarm),
                ClockFormat.time(this, alarm.hour, alarm.minute, engine.settings())
            ),
            confirmLabel = getString(R.string.clock_delete),
            destructive = true
        ) {
            when (val r = engine.delete(alarm.id)) {
                is ClockResult.Ok -> Toast.makeText(this, R.string.clock_deleted_toast, Toast.LENGTH_SHORT).show()
                is ClockResult.Failed -> showFailure(r)
            }
        }
    }

    // ---- Crystal Alarm Editor ------------------------------------------------------------------

    private fun openEditor(existing: AlarmItem?) {
        val settings = engine.settings()
        val accent = ThemeManager.getThemeAccentColor(this)
        var days: Set<DayOfWeek> = existing?.repeatDays ?: emptySet()
        var date: LocalDate? = existing?.oneTimeDate
        var tone: ToneChoice = if (existing != null) ToneChoice.of(existing) else ToneChoice.ofDefault(settings)
        var vibrate = existing?.vibrate ?: settings.defaultVibrate
        var snooze = existing?.snoozeMinutes ?: settings.defaultSnoozeMinutes

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val picker = TimePicker(this).apply {
            setIs24HourView(ClockFormat.is24Hour(this@AlarmsActivity, settings))
            hour = existing?.hour ?: java.time.LocalTime.now().plusMinutes(1).hour
            minute = existing?.minute ?: java.time.LocalTime.now().plusMinutes(1).minute
        }
        body.addView(picker)

        val label = PremiumDialog.styledField(
            this,
            accent,
            getString(R.string.clock_label_hint),
            existing?.label ?: "",
            password = false
        ).apply {
            filters = arrayOf(InputFilter.LengthFilter(ClockEngine.MAX_LABEL))
        }
        body.addView(label)

        body.addView(text(getString(R.string.clock_repeat), 12.5f, primary = false, bold = true).apply {
            setPadding(0, dp(14), 0, dp(8))
        })
        val dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val dateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dateText = text("", 13.5f, primary = true)
        fun refreshDate() {
            dateRow.visibility = if (days.isEmpty()) View.VISIBLE else View.GONE
            dateText.text = date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                ?: getString(R.string.clock_date_next)
        }

        val inkOnAccent = ChatThemeColors.onColor(accent)
        fun styleDay(v: TextView, on: Boolean) {
            v.background = if (on) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(accent, 236))
                }
            } else {
                ThemeManager.createDynamicCardDrawable(this, radiusDp = 24f, strokeWidthDp = 1f)
            }
            v.setTextColor(if (on) inkOnAccent else primaryInk())
        }

        ClockFormat.orderedDays(settings).forEach { d ->
            val v = TextView(this).apply {
                text = ClockFormat.dayShort(d).take(2)
                contentDescription = d.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = JarvisFonts.bold
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) }
                isClickable = true
                isFocusable = true
            }
            styleDay(v, d in days)
            v.setOnClickListener {
                ViewSprings.pop(it)
                days = if (d in days) days - d else days + d
                styleDay(v, d in days)
                refreshDate()
            }
            dayRow.addView(v)
        }
        body.addView(dayRow)

        dateRow.addView(text(getString(R.string.clock_date), 12.5f, primary = false).apply { setPadding(0, 0, dp(8), 0) })
        dateRow.addView(dateText.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        dateRow.addView(button(getString(R.string.clock_pick_date)) {
            val base = date ?: LocalDate.now()
            DatePickerDialog(this, { _, y, m, d -> date = LocalDate.of(y, m + 1, d); refreshDate() }, base.year, base.monthValue - 1, base.dayOfMonth).apply {
                datePicker.minDate = System.currentTimeMillis() - 1000
            }.show()
        })
        dateRow.addView(button(getString(R.string.clock_clear)) { date = null; refreshDate() })
        dateRow.setPadding(0, dp(10), 0, 0)
        body.addView(dateRow)
        refreshDate()

        val toneText = text("", 13.5f, primary = true)
        fun refreshTone() { toneText.text = ToneCatalog.describe(this, tone) }
        refreshTone()
        val toneRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(10), 0, dp(6))
            isClickable = true
            isFocusable = true
        }
        toneRow.addView(text(getString(R.string.clock_tone), 12.5f, primary = false).apply { setPadding(0, 0, dp(8), 0) })
        toneRow.addView(toneText.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        toneRow.addView(text("›", 22f, primary = false).apply { setTextColor(accent) })
        toneRow.setOnClickListener { ToneChooser.show(this, tone) { tone = it; refreshTone() } }
        body.addView(toneRow)

        body.addView(switchRow(getString(R.string.clock_vibrate), null, vibrate) { vibrate = it })

        val snoozeText = text("", 13.5f, primary = true)
        fun refreshSnooze() { snoozeText.text = getString(R.string.clock_minutes_fmt, snooze) }
        refreshSnooze()
        val snoozeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(6), 0, dp(6))
            isClickable = true
            isFocusable = true
        }
        snoozeRow.addView(text(getString(R.string.clock_snooze_length), 12.5f, primary = false).apply { setPadding(0, 0, dp(8), 0) })
        snoozeRow.addView(snoozeText.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        snoozeRow.addView(text("›", 22f, primary = false).apply { setTextColor(accent) })
        snoozeRow.setOnClickListener {
            val options = SNOOZE_CHOICES.let { if (snooze in it) it else (it + snooze).sorted() }
            chooseOne(
                R.string.clock_snooze_length,
                options.map { getString(R.string.clock_minutes_fmt, it) },
                options.indexOf(snooze)
            ) {
                snooze = options[it]
                refreshSnooze()
            }
        }
        body.addView(snoozeRow)

        PremiumDialog.create(this)
            .eyebrow("ALARM SCHEDULE")
            .title(getString(if (existing == null) R.string.clock_new_alarm else R.string.clock_edit_alarm))
            .add(PremiumDialog.scrollOf(this, body, 0.62f))
            .negative(getString(R.string.clock_cancel))
            .positive(getString(R.string.clock_save)) {
                picker.clearFocus()
                val h = picker.hour
                val m = picker.minute
                val name = label.text?.toString().orEmpty()
                val result: ClockResult<AlarmItem> = if (existing == null) {
                    engine.create(
                        AlarmDraft(
                            hour = h,
                            minute = m,
                            label = name,
                            repeatDays = days,
                            oneTimeDate = if (days.isEmpty()) date else null,
                            toneMode = tone.mode,
                            toneUri = tone.uri,
                            toneTitle = tone.title,
                            vibrate = vibrate,
                            snoozeMinutes = snooze
                        )
                    )
                } else {
                    engine.update(
                        existing.id,
                        AlarmPatch(
                            hour = h,
                            minute = m,
                            label = name,
                            repeatDays = days,
                            oneTimeDate = if (days.isEmpty()) date else null,
                            clearOneTimeDate = days.isEmpty() && date == null,
                            toneMode = tone.mode,
                            toneUri = tone.uri,
                            toneTitle = tone.title,
                            vibrate = vibrate,
                            snoozeMinutes = snooze
                        )
                    )
                }
                when (result) {
                    is ClockResult.Ok -> {
                        toastScheduled(result.nextRingMillis)
                        true
                    }
                    is ClockResult.Failed -> {
                        showFailure(result)
                        false
                    }
                }
            }
            .show()
    }

    private companion object {
        val SNOOZE_CHOICES = listOf(1, 2, 3, 5, 10, 15, 20, 30, 45, 60)
    }
}
