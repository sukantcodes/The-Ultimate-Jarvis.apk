package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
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
 * Live work surface inside one chat turn, backed only by [TurnActivity]. Deliberately quiet:
 * one calm hairline card, generous whitespace, thin lines, and text that says exactly what
 * Jarvis is doing right now.
 *
 *  1. Header (compact): the mode's small glyph inside a thin progress arc, a small-caps mode
 *     label, the current action as the title ("Writing index.html…", cross-fading as it
 *     changes), the goal or step summary beneath, and elapsed time in quiet mono.
 *  2. A 2dp progress line — the reported percent when there is one, a slow soft segment while
 *     running without one, a still line when settled.
 *  3. File chips that appear as files are touched ("index.html ✓", "style.css …").
 *  4. Creation stages (Plan · Create · Check · Deliver) on one hairline, when creating.
 *  5. The step list: small status marks, human labels, completed steps ticked and faded,
 *     the running step gently pulsing, failures in soft theme red. Tap a step for its real
 *     code or tool output.
 *  6. A minimal live code peek with the file name, line gutter and an expand toggle.
 *
 * Every row comes from [ActivityChecklist], which only ever lists steps the engine actually
 * started, so no task and no percentage is ever guessed. The mode is read from
 * [TurnActivity.mode]; [setMode] can pin it when a parent knows better.
 */
class InlineActivityView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val rowViews = LinkedHashMap<String, StepRowView>()
    private val chipViews = LinkedHashMap<String, TextView>()
    private var current: TurnActivity? = null
    private var currentAccent = ChatThemeColors.accent(context)
    private var tickerRunning = false
    private var compactWindow = false
    private var codeExpanded = false
    private var codeKey = ""
    private var collapsedOnDone = false
    private var userToggledExpand = false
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

    private val stages = CreationStageView(context).apply { visibility = GONE }

    // ---- steps ------------------------------------------------------------------------------
    private val stepsTitle = label("STEPS", 9.5f, bold = true).apply { letterSpacing = 0.16f }
    private val stepsHint = label("", 10f, bold = false).apply {
        typeface = JarvisFonts.mono
        gravity = Gravity.END
    }
    private val stepsHeader = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        addView(stepsTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(stepsHint, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val list = LinearLayout(context).apply {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val scroller = BoundedNestedScrollView(context).apply {
        isFillViewport = false
        isVerticalScrollBarEnabled = true
        scrollBarStyle = SCROLLBARS_INSIDE_OVERLAY
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        clipChildren = true
        clipToPadding = true
        ViewCompat.setNestedScrollingEnabled(this, true)
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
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
        header.isClickable = true
        header.isFocusable = true
        header.contentDescription = "Work summary. Tap to expand or collapse the steps."
        header.setOnClickListener {
            if (current?.running == false) {
                userToggledExpand = true
                collapsedOnDone = !collapsedOnDone
                applyCollapseState()
                header.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progressLine, LayoutParams(LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = dp(12) })
        addView(chipScroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        addView(stages, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(4) })
        addView(stepsHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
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
        stages.setMode(newKind)
    }

    fun setMode(mode: ChatWorkMode) = setMode(ModeMotionKind.of(mode))
    fun setModeKey(key: String?) = setMode(ModeMotionKind.of(key))

    /** Binds a new immutable engine snapshot without replacing unchanged rows or chips. */
    fun bind(activity: TurnActivity, accent: Int = 0) {
        val previous = current
        current = activity
        val newTurn = activity.turnId != boundTurnId
        if (newTurn) {
            boundTurnId = activity.turnId
            reactor.reset()
            lastElapsedSecond = -1L
            lastTitle = ""
            collapsedOnDone = false
            userToggledExpand = false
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
        stages.bind(activity, currentAccent)
        bindRows(rows, info)
        bindCode(activity)
        contentDescription = accessibleDescription(info, rows)

        if (previous?.running == true && !activity.running) {
            announceCompletion(title.text)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        if (!activity.running && info.phase == ChecklistPhase.DONE && activity.liveCode.isBlank() && !userToggledExpand) {
            collapsedOnDone = true
        } else if (activity.running) {
            collapsedOnDone = false
        }
        applyCollapseState()
        if (activity.running) startTicker() else stopTicker()
    }

    private fun applyCollapseState() {
        val hideDetails = collapsedOnDone && current?.running == false
        val hasRows = rowViews.isNotEmpty()
        stepsHeader.visibility = if (!hideDetails && hasRows) VISIBLE else GONE
        scroller.visibility = if (!hideDetails && hasRows) VISIBLE else GONE
        if (hideDetails) stages.visibility = GONE
        else current?.let { stages.bind(it, currentAccent) }
    }

    /** Keeps both task scrolling and code legibility when the keyboard shrinks the chat window. */
    fun applyWindowSizing(imeOpen: Boolean) {
        compactWindow = imeOpen
        scroller.maxHeightPx = dp(if (imeOpen) 176 else 300)
        applyCodeExpansion()
        requestLayout()
    }

    fun release() {
        stopTicker()
        rowViews.values.forEach { it.release() }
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
        val newTitle = when {
            info.phase == ChecklistPhase.RUNNING && info.currentAction.isNotBlank() ->
                if (info.currentAction.endsWith("…") || info.currentAction.endsWith(".")) {
                    info.currentAction
                } else {
                    "${info.currentAction}…"
                }
            else -> kind.title(info.phase)
        }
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

        // Phase is often a full action sentence; only a short phase word belongs in the label.
        val phaseWord = info.phaseLabel.replace('_', ' ').trim()
            .takeIf { it.length <= 18 && !it.contains('…') && it.count { ch -> ch == ' ' } <= 1 }
            .orEmpty()
        modeLabel.text = buildString {
            append(kind.label.uppercase())
            if (phaseWord.isNotBlank() && !phaseWord.equals(kind.label, ignoreCase = true)) {
                append("  ·  ").append(phaseWord.uppercase())
            }
        }
        modeLabel.setTextColor(color)

        subtitle.text = buildString {
            append(info.goal.ifBlank { info.text })
            if (info.percent != null) append("  ·  ${info.percent}%")
            else if (info.goal.isNotBlank() && info.total > 0) append("  ·  ${info.text}")
        }
        subtitle.setTextColor(ChatThemeColors.textSecondary(context))
        subtitle.visibility = if (subtitle.text.isNullOrBlank()) GONE else VISIBLE

        elapsed.text = formatElapsed(activity.elapsedMs(System.currentTimeMillis()))
        elapsed.setTextColor(ChatThemeColors.textMuted(context))

        reactor.bind(kind, info.phase, color, info.percent, info.done, info.total)
        reactor.contentDescription = when {
            info.percent != null -> "Reported progress ${info.percent} percent"
            info.total > 0 -> "${info.done} of ${info.total} steps done"
            else -> "${kind.label} mode ${kind.verb}"
        }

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

    private fun bindRows(rows: List<ChecklistRow>, info: ChecklistSummary) {
        val ids = rows.map { it.id }
        val oldIds = rowViews.keys.toList()
        val setChanged = ids != oldIds
        val shouldFollowNewStep = oldIds.isNotEmpty() && rows.size > oldIds.size && scroller.isNearBottom()
        val statuses = rows.map { ActivityChecklist.subStatus(it, info.phase) }

        if (setChanged) {
            val retained = HashMap(rowViews)
            list.removeAllViews()
            rowViews.clear()
            rows.forEachIndexed { index, row ->
                val existing = retained.remove(row.id)
                val child = existing ?: StepRowView(context)
                child.bind(row, statuses[index], currentAccent, animateChange = existing != null)
                rowViews[row.id] = child
                list.addView(child, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                if (existing == null && GlassMotion.animationsOn(this)) {
                    child.alpha = 0f
                    child.translationY = 4f * density
                    child.animate().alpha(1f).translationY(0f)
                        .setStartDelay(min(index * 36L, 180L))
                        .setInterpolator(ModeMotion.emphasizedInterpolator())
                        .setDuration(300L).start()
                }
            }
            retained.values.forEach { it.release() }
        } else {
            rows.forEachIndexed { index, row ->
                rowViews[row.id]?.bind(row, statuses[index], currentAccent, animateChange = true)
            }
        }

        val hasRows = rows.isNotEmpty()
        scroller.visibility = if (hasRows) VISIBLE else GONE
        stepsHeader.visibility = if (hasRows) VISIBLE else GONE
        stepsTitle.setTextColor(ChatThemeColors.textMuted(context))
        stepsHint.setTextColor(ChatThemeColors.textMuted(context))
        stepsHint.text = buildString {
            append("${info.done}/${info.total}")
            if (rows.any { it.detail.isNotBlank() }) append("  ·  TAP FOR DETAIL")
        }
        scroller.maxHeightPx = dp(if (compactWindow) 176 else 300)
        if (shouldFollowNewStep) post { scroller.smoothScrollTo(0, list.bottom) }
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
        rowViews.values.forEach { it.refreshTheme(currentAccent) }
    }

    private fun accessibleDescription(info: ChecklistSummary, rows: List<ChecklistRow>): String {
        val phase = when (info.phase) {
            ChecklistPhase.RUNNING -> "Work in progress"
            ChecklistPhase.DONE -> "Work complete"
            ChecklistPhase.FAILED -> "Work failed"
            ChecklistPhase.INTERRUPTED -> "Work interrupted"
        }
        val tasks = rows.joinToString(". ") {
            val status = ActivityChecklist.subStatus(it, info.phase).label.lowercase()
            "${it.label}, $status${if (it.cached) ", cached" else ""}${if (it.detail.isNotBlank()) ", details available" else ""}"
        }
        return listOf(
            phase,
            info.currentAction,
            if (info.files.isNotEmpty()) "Files: ${info.files.joinToString(", ")}" else "",
            info.text,
            "Steps ${info.done} of ${info.total} done",
            tasks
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

/** Bounded nested viewport that keeps ownership while it can scroll, then hands the gesture back to chat. */
private class BoundedNestedScrollView(context: Context) : NestedScrollView(context) {
    var maxHeightPx: Int = Int.MAX_VALUE
    private var lastY = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentSize = MeasureSpec.getSize(heightMeasureSpec)
        val limit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maxHeightPx else min(maxHeightPx, parentSize)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }

    private var stepsDownX = 0f
    private var stepsDownY = 0f
    private var stepsDecidedHorizontal = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastY = event.y
                stepsDownX = event.x; stepsDownY = event.y; stepsDecidedHorizontal = false
                HorizontalPanGuard.claim()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(event.x - stepsDownX)
                val dy = kotlin.math.abs(event.y - stepsDownY)
                if (!stepsDecidedHorizontal && dx > 24f && dy > dx) {
                    stepsDecidedHorizontal = true
                    HorizontalPanGuard.release()
                    parent?.requestDisallowInterceptTouchEvent(canScrollVertically(-1) || canScrollVertically(1))
                } else if (!stepsDecidedHorizontal) {
                    HorizontalPanGuard.claim()
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                val fingerMovedUp = event.y < lastY
                val ownsDirection = canScrollVertically(if (fingerMovedUp) 1 else -1)
                if (!stepsDecidedHorizontal) parent?.requestDisallowInterceptTouchEvent(true)
                else parent?.requestDisallowInterceptTouchEvent(ownsDirection)
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                HorizontalPanGuard.release()
                parent?.requestDisallowInterceptTouchEvent(false)
                stepsDecidedHorizontal = false
            }
        }
        return super.onTouchEvent(event)
    }

    fun isNearBottom(): Boolean = !canScrollVertically(1) || scrollY + height >= getChildAt(0)?.height.orZero() - dp(36)
    private fun Int?.orZero() = this ?: 0
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + .5f).toInt()
}

/**
 * One calm step row: a small status mark, the human label, and a quiet status word only when
 * it adds information (live, failed, cached). The live row wears a faint tint; settled rows
 * are plain text. Tap reveals the step's real code or tool output.
 */
private class StepRowView(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val node = StatusNodeView(context)
    private val text = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = JarvisFonts.regular
        includeFontPadding = false
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setLineSpacing(dp(1).toFloat(), 1.05f)
    }
    private val statusWord = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        typeface = JarvisFonts.mono
        letterSpacing = 0.1f
        includeFontPadding = false
        maxLines = 1
    }
    private val disclosure = TextView(context).apply {
        text = "VIEW"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        typeface = JarvisFonts.semibold
        letterSpacing = 0.08f
        gravity = Gravity.CENTER
        includeFontPadding = false
        minWidth = dp(44)
        minHeight = dp(44)
        visibility = GONE
    }
    private val detailTitle = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
        typeface = JarvisFonts.semibold
        includeFontPadding = false
        letterSpacing = .1f
    }
    private val detailText = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = JarvisFonts.mono
        includeFontPadding = false
        setTextIsSelectable(true)
        setLineSpacing(0f, 1.2f)
        setPadding(0, dp(5), dp(8), dp(2))
    }
    private val detailScroll = DrawerAwareHorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(detailText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val detailPanel = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
        clipChildren = true
        clipToPadding = true
        setPadding(dp(11), dp(9), dp(11), dp(9))
        addView(detailTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(detailScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
    }
    private val topRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(node, LayoutParams(dp(20), dp(20)))
        addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(10)
            marginEnd = dp(6)
        })
        addView(statusWord, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(disclosure, LayoutParams(dp(44), dp(44)))
    }
    private var bound: ChecklistRow? = null
    private var boundStatus: StepSubStatus = StepSubStatus.RUNNING
    private var expanded = false

    init {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = true
        setPadding(dp(6), dp(3), dp(2), dp(3))
        addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(detailPanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(30)
            marginEnd = dp(4)
            topMargin = dp(2)
            bottomMargin = dp(6)
        })
        topRow.setOnClickListener {
            val row = bound ?: return@setOnClickListener
            if (row.detail.isBlank()) return@setOnClickListener
            expanded = !expanded
            applyExpansion(animate = true)
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    fun bind(row: ChecklistRow, status: StepSubStatus, accent: Int, animateChange: Boolean) {
        val changed = bound != null && boundStatus != status
        bound = row
        boundStatus = status
        text.text = row.label
        statusWord.text = when {
            status == StepSubStatus.RECOVERING -> "FAILED · CONTINUING"
            row.cached && status == StepSubStatus.DONE -> "CACHED"
            status.isLive -> status.label
            status == StepSubStatus.FAILED -> "FAILED"
            else -> ""
        }
        statusWord.visibility = if (statusWord.text.isNullOrBlank()) GONE else VISIBLE
        disclosure.visibility = if (row.detail.isNotBlank()) VISIBLE else GONE
        if (row.detail.isNotBlank()) {
            detailTitle.text = listOf(row.tool.replace('_', ' ').uppercase(), row.language.uppercase())
                .filter { it.isNotBlank() }.joinToString("  ·  ").ifBlank { "STEP OUTPUT" }
            if (detailText.text.toString() != row.detail) detailText.text = row.detail
        } else {
            expanded = false
        }
        applyExpansion(animate = false)
        refreshTheme(accent)
        contentDescription = "${row.label}, ${status.label.lowercase()}" +
            "${if (row.cached) ", cached" else ""}${if (row.detail.isNotBlank()) ", tap to view details" else ""}"
        topRow.isClickable = row.detail.isNotBlank()
        topRow.isFocusable = row.detail.isNotBlank()
        if (changed && animateChange && GlassMotion.animationsOn(this)) {
            // Settle quietly: the mark eases in, the status word cross-fades. No card morph.
            node.playPop()
            statusWord.alpha = 0f
            statusWord.animate().alpha(1f).setDuration(280L).start()
            if (status == StepSubStatus.DONE) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
    }

    private fun applyExpansion(animate: Boolean) {
        disclosure.text = if (expanded) "HIDE" else "VIEW"
        detailPanel.visibility = if (expanded && bound?.detail?.isNotBlank() == true) VISIBLE else GONE
        if (animate && detailPanel.visibility == VISIBLE && GlassMotion.animationsOn(this)) {
            detailPanel.alpha = 0f
            detailPanel.animate().alpha(1f)
                .setDuration(280L).setInterpolator(ModeMotion.emphasizedInterpolator()).start()
        }
        requestLayout()
    }

    fun refreshTheme(accent: Int) {
        val row = bound ?: return
        val status = boundStatus
        val stateColor = ModeMotion.statusColor(context, status, accent)
        val live = status.isLive
        val light = ChatThemeColors.isLight(context)

        text.typeface = if (live) JarvisFonts.semibold else JarvisFonts.regular
        text.setTextColor(
            when {
                live -> ChatThemeColors.textPrimary(context)
                status == StepSubStatus.DONE -> ChatThemeColors.textMuted(context)
                status == StepSubStatus.FAILED -> ChatThemeColors.error(context)
                else -> ChatThemeColors.textSecondary(context)
            }
        )
        alpha = if (status == StepSubStatus.DONE && !expanded) 0.82f else 1f
        background = if (live) {
            ChatThemeColors.cardDrawable(
                context,
                ColorUtils.setAlphaComponent(stateColor, if (light) 18 else 26),
                ColorUtils.setAlphaComponent(stateColor, 0),
                12f,
                1f
            )
        } else {
            null
        }
        statusWord.setTextColor(stateColor)
        disclosure.setTextColor(ChatThemeColors.textMuted(context))
        detailTitle.setTextColor(ChatThemeColors.textMuted(context))
        detailText.setTextColor(ChatThemeColors.textSecondary(context))
        detailPanel.background = ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (light) 140 else 105),
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 160),
            12f,
            1f
        )
        node.bind(status, stateColor, ChatThemeColors.secondary(context))
    }

    fun release() {
        animate().cancel()
        node.release()
        detailPanel.animate().cancel()
        statusWord.animate().cancel()
    }

    private fun dp(value: Int): Int = (value * density + .5f).toInt()
}

/** The small status mark inside a step row; self-animates only while its status is live. */
private class StatusNodeView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val painter = ModeGlyphPainter(density)
    private var status = StepSubStatus.RUNNING
    private var color = ChatThemeColors.accent(context)
    private var partner = ChatThemeColors.secondary(context)
    private var frameTimeMs = 0L
    private var pop = 1f
    private var popAnim: ValueAnimator? = null

    private val driver = FrameDriver(this) { now ->
        frameTimeMs = now
        invalidate()
    }

    fun bind(newStatus: StepSubStatus, stateColor: Int, partnerColor: Int) {
        status = newStatus
        color = stateColor
        partner = partnerColor
        driver.sync(status.isLive)
        invalidate()
    }

    fun playPop() {
        popAnim?.cancel()
        if (!GlassMotion.animationsOn(this)) {
            pop = 1f
            invalidate()
            return
        }
        popAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            interpolator = ModeMotion.emphasizedInterpolator()
            addUpdateListener { pop = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun release() {
        driver.stop()
        popAnim?.cancel()
        animate().cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        driver.sync(status.isLive)
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        popAnim?.cancel()
        pop = 1f
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        driver.sync(isVisible && status.isLive)
    }

    override fun onDraw(canvas: Canvas) {
        val t = if (frameTimeMs > 0L) frameTimeMs else System.currentTimeMillis()
        painter.drawStatusNode(
            canvas, status, width / 2f, height / 2f,
            min(width, height) * 0.46f, t, color, partner, pop
        )
    }
}
