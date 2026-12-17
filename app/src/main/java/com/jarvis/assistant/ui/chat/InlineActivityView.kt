package com.jarvis.assistant.ui.chat

import android.content.Context
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.TurnActivity
import com.jarvis.assistant.util.HorizontalPanGuard
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.min

/** Formats a real elapsed duration without implying progress. */
fun formatElapsed(elapsedMs: Long): String {
    val totalSeconds = elapsedMs.coerceAtLeast(0L) / 1_000L
    val seconds = totalSeconds % 60L
    val totalMinutes = totalSeconds / 60L
    if (totalMinutes == 0L) return "${seconds}s"
    val minutes = totalMinutes % 60L
    val hours = totalMinutes / 60L
    return if (hours == 0L) "%dm %02ds".format(minutes, seconds) else "%dh %02dm".format(hours, minutes)
}

/**
 * Live work surface inside one chat turn, backed only by [TurnActivity].
 *
 * Written steps live in exactly one place: under the top pet
 * ([PetStepsView]). This card therefore never shows step titles, step rows
 * or a stage strip — only the goal, the reported percentage and progress
 * line, file chips as files are touched, and the live code peek. The mode
 * is read from [TurnActivity.mode]; [setMode] can pin it when a parent
 * knows better.
 */
class InlineActivityView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val chipViews = LinkedHashMap<String, TextView>()
    private var current: TurnActivity? = null
    private var currentAccent = ChatThemeColors.accent(context)
    private var tickerRunning = false
    private var compactWindow = false
    private var codeExpanded = false
    private var codeKey = ""
    private var kind = ModeMotionKind.DEVELOP
    private var modeOverride: ModeMotionKind? = null
    private var boundTurnId = ""
    private var lastElapsedSecond = -1L
    private var lastTitle = ""

    // ---- header -----------------------------------------------------------------------------
    private val reactor = ModeReactorView(context)
    private val modeLabel = label("DEVELOP", 9.5f, bold = true).apply {
        letterSpacing = 0.16f
    }
    private val elapsed = label("0s", 11.5f, bold = false).apply {
        typeface = JarvisFonts.mono
        gravity = Gravity.END
    }
    private val title = label("Working", 15f, bold = true).apply { maxLines = 1 }
    private val subtitle = label("", 12f, bold = false).apply { maxLines = 1 }
    private val progressLine = ModeFlowStripView(context)

    // ---- file chips -------------------------------------------------------------------------
    private val chipRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val chipScroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        clipChildren = false
        clipToPadding = false
        visibility = GONE
        addView(chipRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    // ---- live code peek ---------------------------------------------------------------------
    private val codeTarget = label("", 11f, bold = true).apply {
        typeface = JarvisFonts.mono
        maxLines = 1
        gravity = Gravity.CENTER_VERTICAL
    }
    private val codeLive = label("", 9f, bold = true).apply {
        letterSpacing = 0.14f
        gravity = Gravity.CENTER_VERTICAL
    }
    private val codeToggle = label("EXPAND", 9f, bold = true).apply {
        letterSpacing = 0.1f
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(6), dp(4), dp(6))
        isClickable = true
        isFocusable = true
        minWidth = dp(56)
        minHeight = dp(44)
    }
    private val codeGutter = label("", 11f, bold = false).apply {
        typeface = JarvisFonts.mono
        gravity = Gravity.END
        setLineSpacing(0f, 1.2f)
        setPadding(0, dp(2), dp(10), dp(2))
    }
    private val codeText = label("", 11.5f, bold = false).apply {
        typeface = JarvisFonts.mono
        setTextIsSelectable(true)
        setLineSpacing(0f, 1.2f)
        maxLines = 10
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(2), dp(8), dp(2))
    }
    private val codeScroll = DrawerAwareHorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(codeGutter, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(codeText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val codePanel = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
        clipChildren = true
        clipToPadding = true
        setPadding(dp(12), dp(4), dp(8), dp(10))
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(codeTarget, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(codeLive, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            addView(codeToggle, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)).apply { marginStart = dp(4) })
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(codeScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private val tick = object : Runnable {
        override fun run() {
            val activity = current ?: return stopTicker()
            if (!isAttachedToWindow || !isShown || !activity.running) return stopTicker()
            val now = System.currentTimeMillis()
            val second = activity.elapsedMs(now) / 1_000L
            if (second != lastElapsedSecond) {
                lastElapsedSecond = second
                elapsed.text = formatElapsed(activity.elapsedMs(now))
            }
            postDelayed(this, 250L)
        }
    }

    init {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = true
        setPadding(dp(14), dp(12), dp(14), dp(12))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(reactor, LayoutParams(dp(38), dp(38)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(modeLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    addView(elapsed, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
                addView(subtitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progressLine, LayoutParams(LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = dp(12) })
        addView(chipScroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        // No step rows or stage strip here: written steps live under the pet.
        addView(codePanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        // Horizontal pans starting on the work surface must never open the drawer.
        setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { HorizontalPanGuard.claim(); parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { HorizontalPanGuard.release(); parent?.requestDisallowInterceptTouchEvent(false) }
            }
            false
        }

        codeToggle.setOnClickListener {
            codeExpanded = !codeExpanded
            applyCodeExpansion()
            codeToggle.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        refreshTheme()
    }

    /** Parent wiring (optional): pin the mode instead of reading [TurnActivity.mode] on every bind. */
    fun setMode(newKind: ModeMotionKind) {
        modeOverride = newKind
        kind = newKind
        reactor.setMode(newKind)
        progressLine.setMode(newKind)
    }

    fun setMode(mode: ChatWorkMode) = setMode(ModeMotionKind.of(mode))
    fun setModeKey(key: String?) = setMode(ModeMotionKind.of(key))

    /** Binds a new immutable engine snapshot without replacing unchanged chips. */
    fun bind(activity: TurnActivity, accent: Int = 0) {
        val previous = current
        current = activity
        val newTurn = activity.turnId != boundTurnId
        if (newTurn) {
            boundTurnId = activity.turnId
            reactor.reset()
            lastElapsedSecond = -1L
            lastTitle = ""
            chipViews.clear()
            chipRow.removeAllViews()
        }
        kind = modeOverride ?: ModeMotionKind.of(activity.mode)
        val themeAccent = if (accent != 0) accent else ChatThemeColors.accent(context)
        currentAccent = kind.accent(context, themeAccent)
        val rows = ActivityChecklist.rows(activity)
        val info = ActivityChecklist.summary(activity)

        visibility = if (rows.isNotEmpty() || activity.running || activity.liveCode.isNotBlank()) VISIBLE else GONE
        if (visibility != VISIBLE) {
            stopTicker()
            return
        }

        refreshTheme()
        bindHeader(activity, info)
        if (newTurn && activity.running) playEntrance()
        bindChips(info, rows)
        bindCode(activity)
        contentDescription = accessibleDescription(info)

        if (previous?.running == true && !activity.running) {
            announceCompletion(title.text)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        if (activity.running) startTicker() else stopTicker()
    }

    /** Keeps code legibility when the keyboard shrinks the chat window. */
    fun applyWindowSizing(imeOpen: Boolean) {
        compactWindow = imeOpen
        applyCodeExpansion()
        requestLayout()
    }

    fun release() {
        stopTicker()
        current = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (current?.running == true) startTicker()
    }

    override fun onDetachedFromWindow() {
        stopTicker()
        super.onDetachedFromWindow()
    }

    private fun bindHeader(activity: TurnActivity, info: ChecklistSummary) {
        val color = ModeMotion.phaseColor(context, info.phase, currentAccent)

        // The title is what Jarvis is doing right now; settled turns get the calm outcome title.
        val newTitle = info.goal.ifBlank { kind.title(info.phase) }
        if (newTitle != lastTitle) {
            val first = lastTitle.isEmpty()
            lastTitle = newTitle
            title.text = newTitle
            if (!first && isAttachedToWindow && GlassMotion.animationsOn(this)) {
                title.animate().cancel()
                title.alpha = 0.25f
                title.translationY = 3f * density
                title.animate().alpha(1f).translationY(0f)
                    .setDuration(280L).setInterpolator(ModeMotion.emphasizedInterpolator()).start()
            } else {
                title.alpha = 1f
                title.translationY = 0f
            }
        }
        title.setTextColor(ChatThemeColors.textPrimary(context))

        modeLabel.text = kind.label.uppercase()
        modeLabel.setTextColor(color)

        // Percentage only: step counts and step titles belong under the pet.
        subtitle.text = info.percent?.let { "$it%" }.orEmpty()
        subtitle.setTextColor(ChatThemeColors.textSecondary(context))
        subtitle.visibility = if (subtitle.text.isNullOrBlank()) GONE else VISIBLE

        elapsed.text = formatElapsed(activity.elapsedMs(System.currentTimeMillis()))
        elapsed.setTextColor(ChatThemeColors.textMuted(context))

        reactor.bind(kind, info.phase, color, info.percent)
        reactor.contentDescription = info.percent?.let { "Reported progress $it percent" }
            ?: "${kind.label} mode ${kind.verb}"

        // Thin progress line: reported percent, slow glide while running, still when settled.
        val linePercent = when (info.phase) {
            ChecklistPhase.DONE -> 100
            ChecklistPhase.FAILED, ChecklistPhase.INTERRUPTED -> info.percent ?: 100
            ChecklistPhase.RUNNING -> info.percent
        }
        progressLine.bind(kind, color, info.phase == ChecklistPhase.RUNNING, linePercent)
    }

    /** A new turn's card simply fades in with a short rise. */
    private fun playEntrance() {
        if (!GlassMotion.animationsOn(this)) return
        animate().cancel()
        alpha = 0f
        translationY = 6f * density
        animate().alpha(1f).translationY(0f)
            .setDuration(340L).setInterpolator(ModeMotion.emphasizedInterpolator()).start()
    }

    /** File chips appear as files are touched and settle to a tick when their step completes. */
    private fun bindChips(info: ChecklistSummary, rows: List<ChecklistRow>) {
        val files = info.files
        chipScroller.visibility = if (files.isEmpty()) GONE else VISIBLE
        if (files.isEmpty()) {
            if (chipViews.isNotEmpty()) {
                chipViews.clear()
                chipRow.removeAllViews()
            }
            return
        }
        val orderChanged = chipViews.keys.toList() != files
        val retained = HashMap(chipViews)
        if (orderChanged) {
            chipRow.removeAllViews()
            chipViews.clear()
        }
        files.forEachIndexed { index, file ->
            val existing = if (orderChanged) retained.remove(file) else chipViews[file]
            val chip = existing ?: label("", 11f, bold = false).apply {
                typeface = JarvisFonts.mono
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(5), dp(9), dp(5))
            }
            val fileRows = rows.filter { it.fileName == file }
            val mark = when {
                fileRows.any { it.mark == ChecklistMark.ACTIVE } -> ChecklistMark.ACTIVE
                fileRows.isNotEmpty() && fileRows.last().mark == ChecklistMark.FAILED -> ChecklistMark.FAILED
                fileRows.isNotEmpty() -> ChecklistMark.DONE
                else -> null
            }
            val chipColor = when (mark) {
                ChecklistMark.ACTIVE -> currentAccent
                ChecklistMark.FAILED -> ChatThemeColors.error(context)
                ChecklistMark.DONE -> ChatThemeColors.success(context)
                null -> ChatThemeColors.textSecondary(context)
            }
            chip.text = when (mark) {
                ChecklistMark.ACTIVE -> "$file …"
                ChecklistMark.FAILED -> "$file ✕"
                ChecklistMark.DONE -> "$file ✓"
                null -> file
            }
            chip.setTextColor(chipColor)
            chip.background = ChatThemeColors.pillDrawable(
                context,
                ColorUtils.setAlphaComponent(chipColor, if (ChatThemeColors.isLight(context)) 16 else 24),
                strokeColor = ColorUtils.setAlphaComponent(chipColor, 64),
                cornerRadiusDp = 999f
            )
            chip.contentDescription = when (mark) {
                ChecklistMark.ACTIVE -> "Writing $file"
                ChecklistMark.FAILED -> "$file failed"
                ChecklistMark.DONE -> "$file done"
                null -> file
            }
            if (orderChanged) {
                chipViews[file] = chip
                chipRow.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    if (index > 0) marginStart = dp(6)
                })
                if (existing == null && GlassMotion.animationsOn(this)) {
                    chip.alpha = 0f
                    chip.translationX = 6f * density
                    chip.animate().alpha(1f).translationX(0f)
                        .setDuration(300L).setInterpolator(ModeMotion.emphasizedInterpolator()).start()
                }
            }
        }
        if (orderChanged) {
            retained.values.forEach { it.animate().cancel() }
            post { chipScroller.fullScroll(FOCUS_RIGHT) }
        }
    }

    private fun bindCode(activity: TurnActivity) {
        val visible = activity.liveCode.isNotBlank()
        codePanel.visibility = if (visible) VISIBLE else GONE
        if (!visible) return
        val target = activity.liveCodeTarget.trim()
        val language = activity.liveCodeLanguage.trim()
        val newKey = "$language|$target"
        if (newKey != codeKey) {
            codeKey = newKey
            codeExpanded = false
            if (GlassMotion.animationsOn(this)) {
                codePanel.alpha = 0f
                codePanel.animate().alpha(1f)
                    .setDuration(320L).setInterpolator(ModeMotion.emphasizedInterpolator()).start()
            }
        }
        codeTarget.text = target.ifBlank { language.ifBlank { "Code" } }
        codeLive.text = when {
            activity.running -> "● LIVE"
            language.isNotBlank() && target.isNotBlank() -> language.uppercase()
            else -> ""
        }
        codeLive.setTextColor(
            if (activity.running) ChatThemeColors.success(context) else ChatThemeColors.textMuted(context)
        )
        codeLive.visibility = if (codeLive.text.isNullOrBlank()) GONE else VISIBLE
        if (codeText.text.toString() != activity.liveCode) {
            codeText.text = activity.liveCode
            val lines = activity.liveCode.count { it == '\n' } + 1
            codeGutter.text = (1..min(lines, 400)).joinToString("\n")
        }
        applyCodeExpansion()
        codePanel.background = ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(
                ChatThemeColors.chipBg(context),
                if (ChatThemeColors.isLight(context)) 150 else 110
            ),
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 170),
            14f,
            1f
        )
        codeTarget.setTextColor(ChatThemeColors.textPrimary(context))
        codeText.setTextColor(ChatThemeColors.textSecondary(context))
        codeGutter.setTextColor(ChatThemeColors.textMuted(context))
        codeToggle.setTextColor(currentAccent)
    }

    private fun applyCodeExpansion() {
        codeToggle.text = if (codeExpanded) "COLLAPSE" else "EXPAND"
        val lines = if (codeExpanded) Int.MAX_VALUE else if (compactWindow) 7 else 10
        codeText.maxLines = lines
        codeGutter.maxLines = lines
        codeText.ellipsize = if (codeExpanded) null else TextUtils.TruncateAt.END
        codeText.requestLayout()
    }

    private fun refreshTheme() {
        background = ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(
                ChatThemeColors.sheetCardFillColor(context),
                if (ChatThemeColors.isLight(context)) 175 else 140
            ),
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 170),
            18f,
            1f
        )
    }

    private fun accessibleDescription(info: ChecklistSummary): String {
        val phase = when (info.phase) {
            ChecklistPhase.RUNNING -> "Work in progress"
            ChecklistPhase.DONE -> "Work complete"
            ChecklistPhase.FAILED -> "Work failed"
            ChecklistPhase.INTERRUPTED -> "Work interrupted"
        }
        return listOf(
            phase,
            info.goal,
            info.percent?.let { "$it percent" }.orEmpty(),
            if (info.files.isNotEmpty()) "Files: ${info.files.joinToString(", ")}" else ""
        ).filter { it.isNotBlank() }.joinToString(". ")
    }

    private fun announceCompletion(message: CharSequence) {
        if (!isShown) return
        super.announceForAccessibility(message)
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    private fun startTicker() {
        if (tickerRunning || !isAttachedToWindow || !isShown) return
        tickerRunning = true
        removeCallbacks(tick)
        post(tick)
    }

    private fun stopTicker() {
        tickerRunning = false
        removeCallbacks(tick)
    }

    private fun label(text: String, sp: Float, bold: Boolean) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = if (bold) JarvisFonts.semibold else JarvisFonts.regular
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}
