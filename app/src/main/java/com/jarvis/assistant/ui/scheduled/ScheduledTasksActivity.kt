package com.jarvis.assistant.ui.scheduled

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.jarvis.assistant.R
import com.jarvis.assistant.gmail.GmailReportScheduler
import com.jarvis.assistant.scheduled.DaysOfWeek
import com.jarvis.assistant.scheduled.NaturalScheduleParser
import com.jarvis.assistant.scheduled.ParseResult
import com.jarvis.assistant.scheduled.RunStatus
import com.jarvis.assistant.scheduled.ScheduleType
import com.jarvis.assistant.scheduled.ScheduledTaskDatabase
import com.jarvis.assistant.scheduled.ScheduledTaskEntity
import com.jarvis.assistant.scheduled.ScheduledTaskRunEntity
import com.jarvis.assistant.scheduled.ScheduledTaskScheduleMath
import com.jarvis.assistant.scheduled.ScheduledTaskScheduler
import com.jarvis.assistant.scheduled.TaskActionKind
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Muse AI-style Scheduled Tasks Builder screen.
 * Strictly dynamic theme tokens ([ChatThemeColors] / [ThemeManager]), [JarvisFonts],
 * [LiquidMotion], 48dp minimum touch targets, and responsive 320dp–600dp+ layout.
 */
class ScheduledTasksActivity : AppCompatActivity() {

    private enum class Filter(val label: String) {
        ALL("All"),
        ACTIVE("Active"),
        PAUSED("Paused"),
        COMPLETED("Completed")
    }

    private val dao by lazy { ScheduledTaskDatabase.get(applicationContext).dao() }
    private var allTasks: List<ScheduledTaskEntity> = emptyList()
    private var currentFilter: Filter = Filter.ALL
    private var quickActionKind: TaskActionKind = TaskActionKind.AI_PROMPT
    private var latestParseResult: ParseResult = ParseResult.Unrecognized("")

    private lateinit var rootFrame: FrameLayout
    private lateinit var headerContainer: LinearLayout
    private lateinit var btnBack: ImageButton
    private lateinit var titleText: TextView
    private lateinit var activeCountPill: TextView
    private lateinit var btnAddAdvanced: ImageButton

    private lateinit var quickCard: LinearLayout
    private lateinit var quickLabel: TextView
    private lateinit var quickInput: EditText
    private lateinit var previewChip: TextView
    private lateinit var btnKindAi: TextView
    private lateinit var btnKindReminder: TextView
    private lateinit var btnOpenAdvanced: TextView
    private lateinit var btnQuickSchedule: TextView

    private val filterViews = LinkedHashMap<Filter, TextView>()
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyCard: LinearLayout
    private lateinit var emptyTitle: TextView
    private lateinit var emptyBody: TextView
    private lateinit var adapter: TaskAdapter

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                this,
                "Enable notifications in system settings to receive scheduled alerts.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.applyTheme(this)
        ScheduledTaskScheduler.ensureNotificationChannel(this)

        buildUi()
        applyThemePalette()
        wireObservers()
        LiquidMotion.headerIn(headerContainer)
        LiquidMotion.arrive(quickCard, fade = true, riseDp = 10f)
    }

    private fun buildUi() {
        rootFrame = FrameLayout(this)

        val outerScroll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val maxContentWidth = dp(640)
        val screenW = resources.displayMetrics.widthPixels
        val colWidth = if (screenW > maxContentWidth) maxContentWidth else ViewGroup.LayoutParams.MATCH_PARENT
        outerScroll.addView(column, LinearLayout.LayoutParams(colWidth, ViewGroup.LayoutParams.MATCH_PARENT))

        // Header
        headerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
        }
        btnBack = iconButton(R.drawable.ic_arrow_back, "Back") { finish() }
        headerContainer.addView(btnBack, LinearLayout.LayoutParams(dp(48), dp(48)))

        titleText = TextView(this).apply {
            text = "Scheduled Tasks"
            typeface = JarvisFonts.bold
            textSize = 20f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        headerContainer.addView(
            titleText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(8)
            }
        )

        activeCountPill = TextView(this).apply {
            text = "0 active"
            typeface = JarvisFonts.semibold
            textSize = 12f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            maxLines = 1
        }
        headerContainer.addView(activeCountPill)

        btnAddAdvanced = iconButton(R.drawable.ic_plus, "Create advanced scheduled task") {
            openEditorSheet(existing = null, prefillPrompt = quickInput.text?.toString()?.trim().orEmpty())
        }
        headerContainer.addView(btnAddAdvanced, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            marginStart = dp(4)
        })
        column.addView(headerContainer)

        // Quick Natural-Language Creator Card
        quickCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        quickLabel = TextView(this).apply {
            text = "Schedule in plain English or Hinglish"
            typeface = JarvisFonts.semibold
            textSize = 13f
        }
        quickCard.addView(quickLabel)

        quickInput = EditText(this).apply {
            hint = "Every day at 8 AM check my tasks"
            typeface = JarvisFonts.regular
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = null
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) { updateQuickPreview(s?.toString().orEmpty()) }
            })
        }
        quickCard.addView(
            quickInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        )

        previewChip = TextView(this).apply {
            typeface = JarvisFonts.medium
            textSize = 12f
            setPadding(dp(12), dp(7), dp(12), dp(7))
            text = "Try: \"in 20 minutes\", \"every 2 hours\", \"weekdays at 9 am\", or \"kal subah 10 baje\""
        }
        quickCard.addView(
            previewChip,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        )

        // Action kind toggle row + Advanced + Schedule
        val kindRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnKindAi = pillTab("AI Task") {
            quickActionKind = TaskActionKind.AI_PROMPT
            styleKindToggle()
        }
        btnKindReminder = pillTab("Reminder") {
            quickActionKind = TaskActionKind.REMINDER
            styleKindToggle()
        }
        kindRow.addView(btnKindAi, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        kindRow.addView(btnKindReminder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
            marginStart = dp(8)
        })
        kindRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        btnOpenAdvanced = TextView(this).apply {
            text = "+ Advanced"
            typeface = JarvisFonts.semibold
            textSize = 13f
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                openEditorSheet(existing = null, prefillPrompt = quickInput.text?.toString()?.trim().orEmpty())
            }
            LiquidMotion.pressFeel(this)
        }
        kindRow.addView(btnOpenAdvanced)
        quickCard.addView(
            kindRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        btnQuickSchedule = TextView(this).apply {
            text = "Schedule Task"
            typeface = JarvisFonts.bold
            textSize = 14f
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            setOnClickListener { submitQuickCreate() }
            LiquidMotion.pressFeel(this)
        }
        quickCard.addView(
            btnQuickSchedule,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                topMargin = dp(8)
            }
        )
        column.addView(
            quickCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        )

        // Filter chips
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }
        for (filter in Filter.entries) {
            val chip = pillTab(filter.label) {
                currentFilter = filter
                styleFilterChips()
                renderFilteredList()
            }
            filterViews[filter] = chip
            filterRow.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                    if (filter != Filter.ALL) marginStart = dp(8)
                }
            )
        }
        filterScroll.addView(filterRow)
        column.addView(filterScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Task list + empty state inside weighted container
        val listHost = FrameLayout(this)
        adapter = TaskAdapter(
            onToggle = { task, enabled -> toggleTask(task, enabled) },
            onRunNow = { task -> runTaskNow(task) },
            onHistory = { task -> openHistorySheet(task) },
            onEdit = { task -> openEditorSheet(task, prefillPrompt = "") },
            onDelete = { task -> confirmDelete(task) }
        )
        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ScheduledTasksActivity)
            this.adapter = this@ScheduledTasksActivity.adapter
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(24))
        }
        listHost.addView(recyclerView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        emptyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(24), dp(22), dp(24))
            visibility = View.GONE
        }
        val emptyIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_dyn_clock)
            tag = "empty_icon"
        }
        emptyCard.addView(emptyIcon, LinearLayout.LayoutParams(dp(40), dp(40)))
        emptyTitle = TextView(this).apply {
            text = "No scheduled tasks here"
            typeface = JarvisFonts.semibold
            textSize = 16f
            gravity = Gravity.CENTER
        }
        emptyCard.addView(
            emptyTitle,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )
        emptyBody = TextView(this).apply {
            text = "Create one above, or simply tell JARVIS in ChatBox or Live Voice — for example \"Every morning at 8 AM summarize my priorities\" or \"Kal subah 10 baje remind me to call Mom.\""
            typeface = JarvisFonts.regular
            textSize = 13f
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1.0f)
        }
        emptyCard.addView(
            emptyBody,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )
        listHost.addView(
            emptyCard,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(20)
            }
        )

        column.addView(listHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        rootFrame.addView(outerScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(rootFrame)

        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            outerScroll.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        ViewCompat.requestApplyInsets(rootFrame)
    }

    private fun wireObservers() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    dao.observeAll().collect { list ->
                        allTasks = list
                        val activeCount = list.count { it.enabled && !it.completed }
                        activeCountPill.text = "$activeCount active"
                        renderFilteredList()
                    }
                }
                launch {
                    ThemeManager.themeChanges.collect {
                        applyThemePalette()
                    }
                }
                launch {
                    while (isActive) {
                        delay(30_000L)
                        if (allTasks.any { it.enabled && !it.completed }) {
                            adapter.notifyItemRangeChanged(0, adapter.itemCount, PAYLOAD_COUNTDOWN)
                        }
                    }
                }
            }
        }
    }

    private fun applyThemePalette() {
        val base = ChatThemeColors.opaqueThemeBase(this)
        val accent = ChatThemeColors.accent(this)
        val textPrimary = ChatThemeColors.textPrimary(this)
        val textSecondary = ChatThemeColors.textSecondary(this)
        val cardFill = ChatThemeColors.sheetCardFillColor(this)
        val cardBorder = ColorUtils.setAlphaComponent(accent, if (ChatThemeColors.isLight(this)) 42 else 68)
        val inputFill = ChatThemeColors.sheetSubtleFillColor(this)

        rootFrame.setBackgroundColor(base)
        titleText.setTextColor(textPrimary)
        btnBack.imageTintList = ColorStateList.valueOf(textPrimary)
        btnAddAdvanced.imageTintList = ColorStateList.valueOf(accent)

        activeCountPill.background = ChatThemeColors.pillDrawable(
            this,
            ColorUtils.setAlphaComponent(accent, 34),
            ColorUtils.setAlphaComponent(accent, 20),
            16f,
            ColorUtils.setAlphaComponent(accent, 90),
            1f
        )
        activeCountPill.setTextColor(ChatThemeColors.readableInkOverTint(this, accent, 0.14f, base))

        quickCard.background = ChatThemeColors.cardDrawable(this, cardFill, cardBorder, 20f, 1f)
        quickLabel.setTextColor(textSecondary)
        quickInput.setTextColor(textPrimary)
        quickInput.setHintTextColor(ChatThemeColors.textMuted(this))
        quickInput.background = ChatThemeColors.cardDrawable(
            this,
            inputFill,
            ColorUtils.setAlphaComponent(textPrimary, 26),
            14f,
            1f
        )

        btnOpenAdvanced.setTextColor(accent)
        btnQuickSchedule.background = ChatThemeColors.pillDrawable(
            this,
            accent,
            ChatThemeColors.secondary(this),
            16f
        )
        btnQuickSchedule.setTextColor(ChatThemeColors.onAccent(this, accent))

        emptyCard.background = ChatThemeColors.cardDrawable(
            this,
            cardFill,
            ColorUtils.setAlphaComponent(textPrimary, 24),
            20f,
            1f
        )
        emptyCard.findViewWithTag<ImageView>("empty_icon")?.imageTintList = ColorStateList.valueOf(accent)
        emptyTitle.setTextColor(textPrimary)
        emptyBody.setTextColor(textSecondary)

        styleKindToggle()
        styleFilterChips()
        updateQuickPreview(quickInput.text?.toString().orEmpty())
        adapter.notifyDataSetChanged()
    }

    private fun styleKindToggle() {
        styleChoiceChip(btnKindAi, quickActionKind == TaskActionKind.AI_PROMPT)
        styleChoiceChip(btnKindReminder, quickActionKind == TaskActionKind.REMINDER)
    }

    private fun styleFilterChips() {
        filterViews.forEach { (filter, view) ->
            styleChoiceChip(view, filter == currentFilter)
        }
    }

    private fun styleChoiceChip(view: TextView, selected: Boolean) {
        val accent = ChatThemeColors.accent(this)
        val base = ChatThemeColors.opaqueThemeBase(this)
        if (selected) {
            view.background = ChatThemeColors.pillDrawable(
                this,
                ColorUtils.setAlphaComponent(accent, 38),
                ColorUtils.setAlphaComponent(accent, 26),
                18f,
                accent,
                1.2f
            )
            view.setTextColor(ChatThemeColors.readableInkOverTint(this, accent, 0.16f, base))
        } else {
            view.background = ChatThemeColors.pillDrawable(
                this,
                ChatThemeColors.chipBg(this),
                ChatThemeColors.chipBg(this),
                18f,
                ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this), 24),
                1f
            )
            view.setTextColor(ChatThemeColors.textSecondary(this))
        }
    }

    private fun updateQuickPreview(raw: String) {
        val trimmed = raw.trim()
        val base = ChatThemeColors.opaqueThemeBase(this)
        if (trimmed.isEmpty()) {
            latestParseResult = ParseResult.Unrecognized("")
            previewChip.text = "Try: \"in 20 minutes\", \"every 2 hours\", \"weekdays at 9 am\", or \"kal subah 10 baje\""
            previewChip.background = ChatThemeColors.cardDrawable(
                this,
                ChatThemeColors.chipBg(this),
                ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this), 18),
                12f,
                1f
            )
            previewChip.setTextColor(ChatThemeColors.textMuted(this))
            return
        }

        val parsed = NaturalScheduleParser.parse(trimmed, System.currentTimeMillis(), ZoneId.systemDefault())
        latestParseResult = parsed
        when (parsed) {
            is ParseResult.Ok -> {
                val okColor = ChatThemeColors.success(this)
                val taskPreview = parsed.spec.remainingPrompt.takeIf { it.isNotBlank() }?.let { " · \"$it\"" }.orEmpty()
                previewChip.text = "Parsed: ${parsed.spec.displayLabel}$taskPreview"
                previewChip.background = ChatThemeColors.cardDrawable(
                    this,
                    ColorUtils.setAlphaComponent(okColor, 28),
                    ColorUtils.setAlphaComponent(okColor, 100),
                    12f,
                    1f
                )
                previewChip.setTextColor(ChatThemeColors.readableInkOverTint(this, okColor, 0.12f, base))
            }
            is ParseResult.NeedsClarification -> {
                val warnColor = ChatThemeColors.warning(this)
                previewChip.text = "Clarify: ${parsed.question}"
                previewChip.background = ChatThemeColors.cardDrawable(
                    this,
                    ColorUtils.setAlphaComponent(warnColor, 30),
                    ColorUtils.setAlphaComponent(warnColor, 110),
                    12f,
                    1f
                )
                previewChip.setTextColor(ChatThemeColors.readableInkOverTint(this, warnColor, 0.12f, base))
            }
            is ParseResult.Unrecognized -> {
                previewChip.text = parsed.reason
                previewChip.background = ChatThemeColors.cardDrawable(
                    this,
                    ChatThemeColors.chipBg(this),
                    ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this), 24),
                    12f,
                    1f
                )
                previewChip.setTextColor(ChatThemeColors.textSecondary(this))
            }
        }
    }

    private fun submitQuickCreate() {
        val raw = quickInput.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            Toast.makeText(this, "Type a schedule like \"Daily at 8 AM check my tasks\".", Toast.LENGTH_SHORT).show()
            return
        }
        val parsed = NaturalScheduleParser.parse(raw, System.currentTimeMillis(), ZoneId.systemDefault())
        when (parsed) {
            is ParseResult.NeedsClarification -> {
                Toast.makeText(this, parsed.question, Toast.LENGTH_LONG).show()
            }
            is ParseResult.Unrecognized -> {
                Toast.makeText(this, parsed.reason, Toast.LENGTH_LONG).show()
            }
            is ParseResult.Ok -> {
                val promptText = parsed.spec.remainingPrompt.ifBlank { raw }
                val title = deriveTitle(promptText)
                val nowMs = System.currentTimeMillis()
                val entity = ScheduledTaskEntity(
                    title = title,
                    prompt = promptText,
                    actionKind = quickActionKind.name,
                    scheduleType = parsed.spec.scheduleType.name,
                    hour = parsed.spec.hour,
                    minute = parsed.spec.minute,
                    daysOfWeekMask = parsed.spec.daysOfWeekMask,
                    intervalMinutes = parsed.spec.intervalMinutes,
                    onceAtMs = parsed.spec.onceAtMs,
                    timeZoneId = ZoneId.systemDefault().id,
                    anchorAtMs = nowMs,
                    enabled = true,
                    completed = false,
                    requiresNetwork = quickActionKind == TaskActionKind.AI_PROMPT,
                    postToChatBox = true,
                    notifyOnComplete = true,
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs,
                    announceStyle = com.jarvis.assistant.scheduled.AnnounceStyle.infer(promptText, quickActionKind).name
                )
                saveAndSchedule(entity) {
                    quickInput.text?.clear()
                    maybeRequestNotificationPermission()
                    Toast.makeText(this, "Scheduled: ${parsed.spec.displayLabel}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun deriveTitle(promptText: String): String {
        val clean = promptText.trim().replace(Regex("\\s+"), " ")
        if (clean.length <= 42) return clean.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        return clean.take(40).substringBeforeLast(' ').ifBlank { clean.take(40) } + "…"
    }

    private fun renderFilteredList() {
        val filtered = allTasks.filter { task ->
            when (currentFilter) {
                Filter.ALL -> true
                Filter.ACTIVE -> task.enabled && !task.completed
                Filter.PAUSED -> !task.enabled && !task.completed
                Filter.COMPLETED -> task.completed
            }
        }
        adapter.submitList(filtered)
        emptyCard.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        recyclerView.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        emptyTitle.text = when (currentFilter) {
            Filter.ALL -> "No scheduled tasks yet"
            Filter.ACTIVE -> "No active tasks"
            Filter.PAUSED -> "No paused tasks"
            Filter.COMPLETED -> "No completed one-shot tasks"
        }
    }

    private fun saveAndSchedule(task: ScheduledTaskEntity, onDone: (() -> Unit)? = null) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { ScheduledTaskScheduler.schedule(applicationContext, task) }
                onDone?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Toast.makeText(this@ScheduledTasksActivity, "Failed to schedule: ${t.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun toggleTask(task: ScheduledTaskEntity, enabled: Boolean) {
        val nowMs = System.currentTimeMillis()
        val updated = task.copy(
            enabled = enabled,
            completed = if (enabled && task.typeEnum() == ScheduleType.ONCE && (task.onceAtMs ?: 0L) > nowMs) false else task.completed,
            updatedAtMs = nowMs
        )
        saveAndSchedule(updated)
    }

    private fun runTaskNow(task: ScheduledTaskEntity) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { ScheduledTaskScheduler.runNow(applicationContext, task.id) }
            val msg = if (ok) "Running \"${task.title}\" in background…" else "Could not enqueue task."
            Toast.makeText(this@ScheduledTasksActivity, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete(task: ScheduledTaskEntity) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete scheduled task?")
            .setMessage("Remove \"${task.title}\" and cancel all future runs?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        ScheduledTaskScheduler.cancel(applicationContext, task.id)
                        ScheduledTaskScheduler.removeLinkedAlarm(applicationContext, task.linkedAlarmId)
                        dao.deleteRunsForTask(task.id)
                        dao.deleteById(task.id)
                    }
                    Toast.makeText(this@ScheduledTasksActivity, "Deleted \"${task.title}\"", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openEditorSheet(existing: ScheduledTaskEntity?, prefillPrompt: String) {
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val zone = existing?.zoneIdOrDefault() ?: ZoneId.systemDefault()
        val nowZdt = Instant.now().atZone(zone)

        var selectedKind = existing?.kindEnum() ?: quickActionKind
        var selectedType = existing?.typeEnum() ?: ScheduleType.DAILY
        var selectedHour = existing?.hour ?: ((nowZdt.hour + 1) % 24)
        var selectedMinute = existing?.minute ?: 0
        var selectedDate: LocalDate = existing?.onceAtMs?.let {
            Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
        } ?: nowZdt.toLocalDate()
        var selectedMask = existing?.daysOfWeekMask ?: DaysOfWeek.WEEKDAYS
        var selectedIntervalMins = (existing?.intervalMinutes ?: 60).coerceAtLeast(ScheduledTaskScheduleMath.MIN_INTERVAL_MINUTES)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(22))
        }
        root.addView(sheetHandle())

        val heading = TextView(this).apply {
            text = if (existing == null) "New Scheduled Task" else "Edit Scheduled Task"
            typeface = JarvisFonts.bold
            textSize = 18f
            setTextColor(ChatThemeColors.textPrimary(this@ScheduledTasksActivity))
        }
        root.addView(heading, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        val titleEt = styledInput(hint = "Title (e.g., Morning Priorities)", initial = existing?.title.orEmpty(), multiLine = false)
        root.addView(fieldLabel("Title"))
        root.addView(titleEt)

        val promptEt = styledInput(
            hint = "What should JARVIS do or remind you about?",
            initial = existing?.prompt ?: prefillPrompt,
            multiLine = true
        )
        root.addView(fieldLabel("Prompt / Message"))
        root.addView(promptEt)

        // Action Kind
        root.addView(fieldLabel("Action"))
        val kindRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var aiChip: TextView
        lateinit var remChip: TextView
        lateinit var netSwitch: SwitchMaterial
        fun refreshKind() {
            styleChoiceChip(aiChip, selectedKind == TaskActionKind.AI_PROMPT)
            styleChoiceChip(remChip, selectedKind == TaskActionKind.REMINDER)
            netSwitch.isEnabled = selectedKind == TaskActionKind.AI_PROMPT
            if (selectedKind == TaskActionKind.REMINDER) netSwitch.isChecked = false
        }
        aiChip = pillTab("AI Task") { selectedKind = TaskActionKind.AI_PROMPT; refreshKind() }
        remChip = pillTab("Reminder") { selectedKind = TaskActionKind.REMINDER; refreshKind() }
        kindRow.addView(aiChip, LinearLayout.LayoutParams(0, dp(48), 1f))
        kindRow.addView(remChip, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) })
        root.addView(kindRow)

        // Schedule Type
        root.addView(fieldLabel("Repeat"))
        val typeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val typeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val typeChips = LinkedHashMap<ScheduleType, TextView>()
        val dynamicSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val timeBtn = TextView(this).apply {
            typeface = JarvisFonts.semibold
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            isClickable = true
            isFocusable = true
        }
        val dateBtn = TextView(this).apply {
            typeface = JarvisFonts.semibold
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            isClickable = true
            isFocusable = true
        }
        val intervalEt = styledInput(
            hint = "Minutes (min 15)",
            initial = selectedIntervalMins.toString(),
            multiLine = false
        ).apply { inputType = InputType.TYPE_CLASS_NUMBER }

        fun refreshTimeButtons() {
            val timeFormatted = ScheduledTaskScheduleMath.formatLocalTime(selectedHour, selectedMinute, zone)
            timeBtn.text = "Time: $timeFormatted"
            timeBtn.background = ChatThemeColors.cardDrawable(
                this,
                ChatThemeColors.sheetSubtleFillColor(this),
                ColorUtils.setAlphaComponent(ChatThemeColors.accent(this), 88),
                14f,
                1f
            )
            timeBtn.setTextColor(ChatThemeColors.textPrimary(this))
            dateBtn.text = "Date: ${selectedDate.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US))}"
            dateBtn.background = ChatThemeColors.cardDrawable(
                this,
                ChatThemeColors.sheetSubtleFillColor(this),
                ColorUtils.setAlphaComponent(ChatThemeColors.accent(this), 88),
                14f,
                1f
            )
            dateBtn.setTextColor(ChatThemeColors.textPrimary(this))
        }

        timeBtn.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                selectedHour = h
                selectedMinute = m
                refreshTimeButtons()
            }, selectedHour, selectedMinute, false).show()
        }
        dateBtn.setOnClickListener {
            DatePickerDialog(this, { _, y, monthZero, d ->
                selectedDate = LocalDate.of(y, monthZero + 1, d)
                refreshTimeButtons()
            }, selectedDate.year, selectedDate.monthValue - 1, selectedDate.dayOfMonth).show()
        }

        fun rebuildScheduleFields() {
            dynamicSection.removeAllViews()
            typeChips.forEach { (t, v) -> styleChoiceChip(v, t == selectedType) }
            refreshTimeButtons()

            when (selectedType) {
                ScheduleType.ONCE -> {
                    dynamicSection.addView(dateBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
                    dynamicSection.addView(timeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
                }
                ScheduleType.DAILY -> {
                    dynamicSection.addView(timeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
                }
                ScheduleType.WEEKLY -> {
                    dynamicSection.addView(timeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
                    val dayScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                    val dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    val dayPairs = listOf(
                        DayOfWeek.MONDAY to "Mon", DayOfWeek.TUESDAY to "Tue", DayOfWeek.WEDNESDAY to "Wed",
                        DayOfWeek.THURSDAY to "Thu", DayOfWeek.FRIDAY to "Fri", DayOfWeek.SATURDAY to "Sat", DayOfWeek.SUNDAY to "Sun"
                    )
                    val dayViews = ArrayList<Pair<DayOfWeek, TextView>>()
                    fun refreshDays() {
                        dayViews.forEach { (day, tv) -> styleChoiceChip(tv, DaysOfWeek.contains(selectedMask, day)) }
                    }
                    for ((day, label) in dayPairs) {
                        val tv = pillTab(label) {
                            val bit = DaysOfWeek.bitFor(day)
                            selectedMask = selectedMask xor bit
                            refreshDays()
                        }
                        dayViews.add(day to tv)
                        dayRow.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                            if (day != DayOfWeek.MONDAY) marginStart = dp(6)
                        })
                    }
                    refreshDays()
                    dayScroll.addView(dayRow)
                    dynamicSection.addView(dayScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    })
                }
                ScheduleType.INTERVAL -> {
                    val quickIntScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                    val quickIntRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    listOf(15 to "15m", 30 to "30m", 60 to "1h", 120 to "2h", 360 to "6h").forEachIndexed { idx, (mins, lbl) ->
                        val chip = pillTab(lbl) {
                            selectedIntervalMins = mins
                            intervalEt.setText(mins.toString())
                        }
                        styleChoiceChip(chip, selectedIntervalMins == mins)
                        quickIntRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                            if (idx > 0) marginStart = dp(6)
                        })
                    }
                    quickIntScroll.addView(quickIntRow)
                    dynamicSection.addView(quickIntScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    })
                    dynamicSection.addView(intervalEt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    })
                }
            }
        }

        for (type in ScheduleType.entries) {
            val chip = pillTab(type.label) {
                selectedType = type
                rebuildScheduleFields()
            }
            typeChips[type] = chip
            typeRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                if (type != ScheduleType.ONCE) marginStart = dp(8)
            })
        }
        typeScroll.addView(typeRow)
        root.addView(typeScroll)
        root.addView(dynamicSection)

        // Delivery toggles
        netSwitch = SwitchMaterial(this).apply { isChecked = existing?.requiresNetwork ?: (selectedKind == TaskActionKind.AI_PROMPT) }
        val chatSwitch = SwitchMaterial(this).apply { isChecked = existing?.postToChatBox ?: true }
        val notifSwitch = SwitchMaterial(this).apply { isChecked = existing?.notifyOnComplete ?: true }
        ThemeManager.tintSwitch(netSwitch)
        ThemeManager.tintSwitch(chatSwitch)
        ThemeManager.tintSwitch(notifSwitch)
        refreshKind()
        rebuildScheduleFields()

        root.addView(switchRow("Requires internet", netSwitch))
        root.addView(switchRow("Post result to ChatBox", chatSwitch))
        root.addView(switchRow("Notify on completion", notifSwitch))

        var selectedAnnounce = existing?.effectiveAnnounceStyle()
            ?: com.jarvis.assistant.scheduled.AnnounceStyle.defaultFor(selectedKind)
        var selectedSnooze = if (existing?.snoozeMinutes == 5) 5 else 10

        val announceTitle = TextView(this).apply {
            text = "How to announce when due"
            typeface = JarvisFonts.semibold
            textSize = 13f
            setTextColor(ChatThemeColors.textSecondary(this@ScheduledTasksActivity))
            setPadding(0, dp(12), 0, dp(4))
        }
        val announceNote = TextView(this).apply {
            text = selectedAnnounce.subtitle
            typeface = JarvisFonts.regular
            textSize = 12f
            setTextColor(ChatThemeColors.textMuted(this@ScheduledTasksActivity))
            setPadding(0, dp(4), 0, dp(8))
        }
        val announceRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val announceButtons = LinkedHashMap<com.jarvis.assistant.scheduled.AnnounceStyle, TextView>()
        fun styleAnnounceChips() {
            val accent = ChatThemeColors.accent(this@ScheduledTasksActivity)
            val chipBg = ChatThemeColors.chipBg(this@ScheduledTasksActivity)
            for ((style, btn) in announceButtons) {
                val active = style == selectedAnnounce
                btn.background = ChatThemeColors.pillDrawable(
                    this@ScheduledTasksActivity,
                    if (active) ColorUtils.setAlphaComponent(accent, 42) else chipBg,
                    if (active) ColorUtils.setAlphaComponent(accent, 28) else chipBg,
                    12f
                )
                btn.setTextColor(
                    if (active) ChatThemeColors.readableInkOverTint(this@ScheduledTasksActivity, accent, 0.16f, ChatThemeColors.sheetCardFillColor(this@ScheduledTasksActivity))
                    else ChatThemeColors.textSecondary(this@ScheduledTasksActivity)
                )
            }
            announceNote.text = selectedAnnounce.subtitle
        }
        com.jarvis.assistant.scheduled.AnnounceStyle.entries.forEachIndexed { idx, style ->
            val btn = TextView(this).apply {
                text = style.label
                typeface = JarvisFonts.semibold
                textSize = 12.5f
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedAnnounce = style
                    styleAnnounceChips()
                }
            }
            announceButtons[style] = btn
            announceRow.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
        styleAnnounceChips()
        val announceScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(announceRow)
        }
        root.addView(announceTitle)
        root.addView(announceScroll)
        root.addView(announceNote)

        val snoozeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        snoozeRow.addView(TextView(this).apply {
            text = "Snooze"
            typeface = JarvisFonts.semibold
            textSize = 13f
            setTextColor(ChatThemeColors.textSecondary(this@ScheduledTasksActivity))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val snoozeButtons = LinkedHashMap<Int, TextView>()
        fun styleSnoozeChips() {
            val accent = ChatThemeColors.accent(this@ScheduledTasksActivity)
            val chipBg = ChatThemeColors.chipBg(this@ScheduledTasksActivity)
            for ((mins, btn) in snoozeButtons) {
                val active = mins == selectedSnooze
                btn.background = ChatThemeColors.pillDrawable(
                    this@ScheduledTasksActivity,
                    if (active) ColorUtils.setAlphaComponent(accent, 42) else chipBg,
                    if (active) ColorUtils.setAlphaComponent(accent, 28) else chipBg,
                    12f
                )
                btn.setTextColor(
                    if (active) ChatThemeColors.readableInkOverTint(this@ScheduledTasksActivity, accent, 0.16f, ChatThemeColors.sheetCardFillColor(this@ScheduledTasksActivity))
                    else ChatThemeColors.textSecondary(this@ScheduledTasksActivity)
                )
            }
        }
        listOf(5, 10).forEach { mins ->
            val btn = TextView(this).apply {
                text = "$mins min"
                typeface = JarvisFonts.semibold
                textSize = 12.5f
                gravity = Gravity.CENTER
                minHeight = dp(48)
                minWidth = dp(72)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedSnooze = mins
                    styleSnoozeChips()
                }
            }
            snoozeButtons[mins] = btn
            snoozeRow.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                marginStart = dp(8)
            })
        }
        styleSnoozeChips()
        root.addView(snoozeRow)

        val saveBtn = TextView(this).apply {
            text = if (existing == null) "Save & Schedule" else "Save Changes"
            typeface = JarvisFonts.bold
            textSize = 15f
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            val accent = ChatThemeColors.accent(this@ScheduledTasksActivity)
            background = ChatThemeColors.pillDrawable(this@ScheduledTasksActivity, accent, ChatThemeColors.secondary(this@ScheduledTasksActivity), 16f)
            setTextColor(ChatThemeColors.onAccent(this@ScheduledTasksActivity, accent))
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
            setOnClickListener {
                val prompt = promptEt.text?.toString()?.trim().orEmpty()
                val title = titleEt.text?.toString()?.trim().orEmpty().ifBlank { deriveTitle(prompt) }
                if (prompt.isBlank() && title.isBlank()) {
                    Toast.makeText(this@ScheduledTasksActivity, "Enter a title or prompt.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (selectedType == ScheduleType.WEEKLY && (selectedMask and DaysOfWeek.ALL) == 0) {
                    Toast.makeText(this@ScheduledTasksActivity, "Pick at least one day of the week.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val nowMs = System.currentTimeMillis()
                val intervalVal = intervalEt.text?.toString()?.trim()?.toIntOrNull() ?: selectedIntervalMins
                if (selectedType == ScheduleType.INTERVAL && intervalVal < ScheduledTaskScheduleMath.MIN_INTERVAL_MINUTES) {
                    Toast.makeText(this@ScheduledTasksActivity, "Interval must be at least ${ScheduledTaskScheduleMath.MIN_INTERVAL_MINUTES} minutes.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val onceMs = if (selectedType == ScheduleType.ONCE) {
                    val target = selectedDate.atTime(LocalTime.of(selectedHour, selectedMinute)).atZone(zone)
                    val ms = target.toInstant().toEpochMilli()
                    if (ms <= nowMs) {
                        Toast.makeText(this@ScheduledTasksActivity, "Pick a future date and time.", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    ms
                } else null

                val updated = (existing ?: ScheduledTaskEntity(title = title, prompt = prompt)).copy(
                    title = title,
                    prompt = prompt.ifBlank { title },
                    actionKind = selectedKind.name,
                    scheduleType = selectedType.name,
                    hour = selectedHour,
                    minute = selectedMinute,
                    daysOfWeekMask = if (selectedType == ScheduleType.WEEKLY) selectedMask else DaysOfWeek.ALL,
                    intervalMinutes = intervalVal.coerceAtLeast(ScheduledTaskScheduleMath.MIN_INTERVAL_MINUTES),
                    onceAtMs = onceMs,
                    timeZoneId = zone.id,
                    anchorAtMs = nowMs,
                    enabled = true,
                    completed = false,
                    requiresNetwork = if (selectedKind == TaskActionKind.REMINDER) false else netSwitch.isChecked,
                    postToChatBox = chatSwitch.isChecked,
                    notifyOnComplete = notifSwitch.isChecked,
                    updatedAtMs = nowMs,
                    announceStyle = selectedAnnounce.name,
                    snoozeMinutes = selectedSnooze
                )
                saveAndSchedule(updated) {
                    if (notifSwitch.isChecked) maybeRequestNotificationPermission()
                    sheet.dismiss()
                }
            }
        }
        root.addView(saveBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(16)
        })

        val scroll = ScrollView(this).apply { addView(root) }
        sheet.setContentView(scroll)
        ChatThemeColors.applyBottomSheetSurface(sheet, scroll)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.show()
    }

    private fun openHistorySheet(task: ScheduledTaskEntity) {
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(22))
        }
        root.addView(sheetHandle())
        root.addView(TextView(this).apply {
            text = "Run History · ${task.title}"
            typeface = JarvisFonts.bold
            textSize = 17f
            setTextColor(ChatThemeColors.textPrimary(this@ScheduledTasksActivity))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        val loadingText = TextView(this).apply {
            text = "Loading history…"
            typeface = JarvisFonts.regular
            textSize = 13f
            setTextColor(ChatThemeColors.textMuted(this@ScheduledTasksActivity))
        }
        listContainer.addView(loadingText)
        root.addView(listContainer)

        val fmt = DateTimeFormatter.ofPattern("MMM d, h:mm:ss a", Locale.US)
        val zone = task.zoneIdOrDefault()
        val collectJob: Job = lifecycleScope.launch {
            dao.observeRunsForTask(task.id, 40).collect { runs ->
                listContainer.removeAllViews()
                if (runs.isEmpty()) {
                    listContainer.addView(TextView(this@ScheduledTasksActivity).apply {
                        text = "No executions yet. Tap Run Now to test this task."
                        typeface = JarvisFonts.regular
                        textSize = 13f
                        setTextColor(ChatThemeColors.textSecondary(this@ScheduledTasksActivity))
                        setPadding(0, dp(8), 0, dp(12))
                    })
                    return@collect
                }
                for (run in runs) {
                    listContainer.addView(buildRunRow(run, zone, fmt, sheet))
                }
            }
        }
        sheet.setOnDismissListener { collectJob.cancel() }

        val scroll = ScrollView(this).apply { addView(root) }
        sheet.setContentView(scroll)
        ChatThemeColors.applyBottomSheetSurface(sheet, scroll)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.show()
    }

    private fun buildRunRow(
        run: ScheduledTaskRunEntity,
        zone: ZoneId,
        fmt: DateTimeFormatter,
        sheet: BottomSheetDialog
    ): View {
        val statusColor = statusColorFor(run.statusEnum())
        val base = ChatThemeColors.sheetSurfaceColor(this)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ChatThemeColors.cardDrawable(
                this@ScheduledTasksActivity,
                ChatThemeColors.sheetCardFillColor(this@ScheduledTasksActivity),
                ColorUtils.setAlphaComponent(statusColor, 85),
                14f,
                1f
            )
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusPill = TextView(this).apply {
            text = run.statusEnum().label
            typeface = JarvisFonts.semibold
            textSize = 11f
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = ChatThemeColors.pillDrawable(
                this@ScheduledTasksActivity,
                ColorUtils.setAlphaComponent(statusColor, 34),
                ColorUtils.setAlphaComponent(statusColor, 20),
                10f
            )
            setTextColor(ChatThemeColors.readableInkOverTint(this@ScheduledTasksActivity, statusColor, 0.14f, base))
        }
        top.addView(statusPill)
        val meta = buildString {
            append(Instant.ofEpochMilli(run.startedAtMs).atZone(zone).format(fmt))
            if (run.manualRun) append(" · Manual")
            if (run.attempt > 1) append(" · Try ${run.attempt}")
        }
        top.addView(TextView(this).apply {
            text = meta
            typeface = JarvisFonts.regular
            textSize = 11.5f
            setTextColor(ChatThemeColors.textMuted(this@ScheduledTasksActivity))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        card.addView(top)

        if (run.providerUsed.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = run.providerUsed
                typeface = JarvisFonts.medium
                textSize = 11f
                setTextColor(ChatThemeColors.textSecondary(this@ScheduledTasksActivity))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        }

        val bodyText = run.outputPreview.ifBlank { run.errorMessage }
        if (bodyText.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = bodyText
                typeface = JarvisFonts.regular
                textSize = 13f
                setTextColor(ChatThemeColors.textPrimary(this@ScheduledTasksActivity))
                maxLines = 5
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
        }

        if (run.turnId.isNotBlank()) {
            val openBtn = TextView(this).apply {
                text = "Open in ChatBox"
                typeface = JarvisFonts.semibold
                textSize = 12.5f
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setTextColor(ChatThemeColors.accent(this@ScheduledTasksActivity))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    sheet.dismiss()
                    startActivity(
                        Intent(this@ScheduledTasksActivity, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT)
                            putExtra(GmailReportScheduler.EXTRA_SCROLL_TO_TURN_ID, run.turnId)
                        }
                    )
                }
            }
            card.addView(openBtn)
        }

        return FrameLayout(this).apply {
            addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
    }

    private fun statusColorFor(status: RunStatus): Int = when (status) {
        RunStatus.SUCCEEDED -> ChatThemeColors.success(this)
        RunStatus.FAILED -> ChatThemeColors.error(this)
        RunStatus.RETRYING -> ChatThemeColors.warning(this)
        RunStatus.RUNNING -> ChatThemeColors.accent(this)
        RunStatus.SKIPPED -> ChatThemeColors.textMuted(this)
    }

    private fun sheetHandle(): View = View(this).apply {
        background = ChatThemeColors.pillDrawable(
            this@ScheduledTasksActivity,
            ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this@ScheduledTasksActivity), 56)
        )
    }.also {
        it.layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        }
    }

    private fun fieldLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        typeface = JarvisFonts.semibold
        textSize = 12.5f
        setTextColor(ChatThemeColors.textSecondary(this@ScheduledTasksActivity))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
            bottomMargin = dp(4)
        }
    }

    private fun styledInput(hint: String, initial: String, multiLine: Boolean): EditText = EditText(this).apply {
        this.hint = hint
        setText(initial)
        typeface = JarvisFonts.regular
        textSize = 14.5f
        setTextColor(ChatThemeColors.textPrimary(this@ScheduledTasksActivity))
        setHintTextColor(ChatThemeColors.textMuted(this@ScheduledTasksActivity))
        inputType = if (multiLine) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        if (multiLine) {
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
        }
        minimumHeight = dp(48)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = ChatThemeColors.cardDrawable(
            this@ScheduledTasksActivity,
            ChatThemeColors.sheetSubtleFillColor(this@ScheduledTasksActivity),
            ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this@ScheduledTasksActivity), 28),
            12f,
            1f
        )
    }

    private fun switchRow(label: String, toggle: SwitchMaterial): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(2), dp(2), dp(2), dp(2))
        addView(TextView(this@ScheduledTasksActivity).apply {
            text = label
            typeface = JarvisFonts.medium
            textSize = 14f
            setTextColor(ChatThemeColors.textPrimary(this@ScheduledTasksActivity))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(toggle)
        setOnClickListener { if (toggle.isEnabled) toggle.toggle() }
    }

    private fun iconButton(iconRes: Int, contentDesc: String, onClick: () -> Unit): ImageButton = ImageButton(this).apply {
        setImageResource(iconRes)
        contentDescription = contentDesc
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setBackgroundColor(Color.TRANSPARENT)
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setOnClickListener { onClick() }
        LiquidMotion.pressFeel(this)
    }

    private fun pillTab(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        typeface = JarvisFonts.semibold
        textSize = 13f
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(14), 0, dp(14), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        LiquidMotion.pressFeel(this)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class TaskAdapter(
        private val onToggle: (ScheduledTaskEntity, Boolean) -> Unit,
        private val onRunNow: (ScheduledTaskEntity) -> Unit,
        private val onHistory: (ScheduledTaskEntity) -> Unit,
        private val onEdit: (ScheduledTaskEntity) -> Unit,
        private val onDelete: (ScheduledTaskEntity) -> Unit
    ) : ListAdapter<ScheduledTaskEntity, TaskAdapter.VH>(DIFF) {

        private val animatedIds = HashSet<String>()

        inner class VH(
            val card: LinearLayout,
            val title: TextView,
            val kindBadge: TextView,
            val statusPill: TextView,
            val scheduleBadge: TextView,
            val countdown: TextView,
            val prompt: TextView,
            val lastSummary: TextView,
            val toggle: SwitchMaterial,
            val btnRun: TextView,
            val btnHistory: TextView,
            val btnEdit: ImageButton,
            val btnDelete: ImageButton
        ) : RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(14), dp(12), dp(8))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            }

            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(ctx).apply {
                typeface = JarvisFonts.semibold
                textSize = 15.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val toggle = SwitchMaterial(ctx).apply {
                minimumWidth = dp(48)
                minimumHeight = dp(48)
            }
            head.addView(toggle)
            card.addView(head)

            val metaRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val kindBadge = TextView(ctx).apply {
                typeface = JarvisFonts.semibold
                textSize = 11f
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            val scheduleBadge = TextView(ctx).apply {
                typeface = JarvisFonts.medium
                textSize = 11.5f
                setPadding(dp(8), dp(3), dp(8), dp(3))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val countdown = TextView(ctx).apply {
                typeface = JarvisFonts.semibold
                textSize = 11.5f
                maxLines = 1
            }
            metaRow.addView(kindBadge)
            metaRow.addView(scheduleBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6)
            })
            metaRow.addView(countdown, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            })
            card.addView(metaRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })

            val prompt = TextView(ctx).apply {
                typeface = JarvisFonts.regular
                textSize = 13.5f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            card.addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })

            val footerMeta = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val statusPill = TextView(ctx).apply {
                typeface = JarvisFonts.semibold
                textSize = 11f
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            val lastSummary = TextView(ctx).apply {
                typeface = JarvisFonts.regular
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            footerMeta.addView(statusPill)
            footerMeta.addView(lastSummary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            })
            card.addView(footerMeta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })

            val actions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val btnRun = actionText(R.drawable.ic_dyn_play, "Run Now")
            val btnHistory = actionText(R.drawable.ic_study_history, "History")
            val btnEdit = iconButton(R.drawable.ic_edit, "Edit task") {}
            val btnDelete = iconButton(R.drawable.ic_delete, "Delete task") {}
            actions.addView(btnRun, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
            actions.addView(btnHistory, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                marginStart = dp(6)
            })
            actions.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            actions.addView(btnEdit, LinearLayout.LayoutParams(dp(48), dp(48)))
            actions.addView(btnDelete, LinearLayout.LayoutParams(dp(48), dp(48)))
            card.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })

            return VH(card, title, kindBadge, statusPill, scheduleBadge, countdown, prompt, lastSummary, toggle, btnRun, btnHistory, btnEdit, btnDelete)
        }

        private fun actionText(iconRes: Int, label: String): TextView = TextView(this@ScheduledTasksActivity).apply {
            text = label
            typeface = JarvisFonts.semibold
            textSize = 12.5f
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(8), 0, dp(10), 0)
            compoundDrawablePadding = dp(5)
            setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val task = getItem(position)
            bindCountdown(holder, task)
            bindStyleAndContent(holder, task)
            if (animatedIds.add(task.id)) {
                LiquidMotion.arrive(holder.card, fade = true, riseDp = 8f)
            }
        }

        override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
            if (payloads.contains(PAYLOAD_COUNTDOWN) && payloads.size == 1) {
                bindCountdown(holder, getItem(position))
                return
            }
            super.onBindViewHolder(holder, position, payloads)
        }

        private fun bindCountdown(holder: VH, task: ScheduledTaskEntity) {
            holder.countdown.text = when {
                task.completed -> "Completed"
                !task.enabled -> "Paused"
                else -> ScheduledTaskScheduleMath.formatCountdown(task.nextRunAtMs)
            }
        }

        private fun bindStyleAndContent(holder: VH, task: ScheduledTaskEntity) {
            val ctx = this@ScheduledTasksActivity
            val base = ChatThemeColors.opaqueThemeBase(ctx)
            val accent = ChatThemeColors.accent(ctx)
            val secondary = ChatThemeColors.secondary(ctx)
            val textPrimary = ChatThemeColors.textPrimary(ctx)
            val textSecondary = ChatThemeColors.textSecondary(ctx)
            val textMuted = ChatThemeColors.textMuted(ctx)
            val border = ColorUtils.setAlphaComponent(
                if (task.enabled && !task.completed) accent else textPrimary,
                if (ChatThemeColors.isLight(ctx)) 44 else 68
            )

            holder.card.background = ChatThemeColors.cardDrawable(ctx, ChatThemeColors.sheetCardFillColor(ctx), border, 18f, 1f)
            holder.title.text = task.title
            holder.title.setTextColor(if (task.enabled && !task.completed) textPrimary else textSecondary)

            val kindColor = if (task.kindEnum() == TaskActionKind.AI_PROMPT) accent else secondary
            holder.kindBadge.text = "${task.kindEnum().label} · ${task.effectiveAnnounceStyle().label}"
            holder.kindBadge.background = ChatThemeColors.pillDrawable(ctx, ColorUtils.setAlphaComponent(kindColor, 28), ColorUtils.setAlphaComponent(kindColor, 18), 10f)
            holder.kindBadge.setTextColor(ChatThemeColors.readableInkOverTint(ctx, kindColor, 0.14f, base))

            holder.scheduleBadge.text = task.humanScheduleSummary()
            holder.scheduleBadge.background = ChatThemeColors.pillDrawable(ctx, ChatThemeColors.chipBg(ctx), ChatThemeColors.chipBg(ctx), 10f)
            holder.scheduleBadge.setTextColor(textSecondary)

            holder.countdown.setTextColor(if (task.enabled && !task.completed) accent else textMuted)

            holder.prompt.text = task.prompt
            holder.prompt.setTextColor(textSecondary)

            val statusEnum = task.lastStatusEnum()
            if (statusEnum != null) {
                val sColor = statusColorFor(statusEnum)
                holder.statusPill.visibility = View.VISIBLE
                holder.statusPill.text = statusEnum.label
                holder.statusPill.background = ChatThemeColors.pillDrawable(ctx, ColorUtils.setAlphaComponent(sColor, 30), ColorUtils.setAlphaComponent(sColor, 18), 10f)
                holder.statusPill.setTextColor(ChatThemeColors.readableInkOverTint(ctx, sColor, 0.14f, base))
            } else {
                holder.statusPill.visibility = View.GONE
            }
            holder.lastSummary.text = task.lastSummary.ifBlank {
                if (task.runCount > 0) "${task.runCount} runs" else "Never run yet"
            }
            holder.lastSummary.setTextColor(textMuted)

            holder.toggle.setOnCheckedChangeListener(null)
            holder.toggle.isChecked = task.enabled && !task.completed
            holder.toggle.isEnabled = !(task.completed && task.typeEnum() == ScheduleType.ONCE && (task.onceAtMs ?: 0L) <= System.currentTimeMillis())
            holder.toggle.contentDescription = "Enable or pause ${task.title}"
            ThemeManager.tintSwitch(holder.toggle, accent)
            holder.toggle.setOnCheckedChangeListener { _, checked -> onToggle(task, checked) }

            holder.btnRun.setTextColor(accent)
            holder.btnRun.compoundDrawableTintList = ColorStateList.valueOf(accent)
            holder.btnRun.setOnClickListener { onRunNow(task) }

            holder.btnHistory.setTextColor(textSecondary)
            holder.btnHistory.compoundDrawableTintList = ColorStateList.valueOf(textSecondary)
            holder.btnHistory.setOnClickListener { onHistory(task) }

            holder.btnEdit.imageTintList = ColorStateList.valueOf(textSecondary)
            holder.btnEdit.setOnClickListener { onEdit(task) }

            val errColor = ChatThemeColors.error(ctx)
            holder.btnDelete.imageTintList = ColorStateList.valueOf(errColor)
            holder.btnDelete.setOnClickListener { onDelete(task) }
        }
    }

    private companion object {
        const val PAYLOAD_COUNTDOWN = "countdown"

        val DIFF = object : DiffUtil.ItemCallback<ScheduledTaskEntity>() {
            override fun areItemsTheSame(oldItem: ScheduledTaskEntity, newItem: ScheduledTaskEntity): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: ScheduledTaskEntity, newItem: ScheduledTaskEntity): Boolean =
                oldItem == newItem
        }
    }
}
