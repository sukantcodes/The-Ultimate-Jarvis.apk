package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.jarvis.assistant.provider.TurnActivity
import com.jarvis.assistant.util.HorizontalPanGuard
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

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
 * Live execution surface backed only by [TurnActivity].
 *
 * Three stacked surfaces, each with a distinct job:
 *  1. a pinned header (state orb, phase title, honest elapsed time, engine-reported progress),
 *  2. a real TO-DO checklist card showing every task at a glance,
 *  3. an ACTIVITY timeline whose rows can each reveal the step's real code or tool output.
 *
 * Every row comes from [ActivityChecklist], which only ever lists steps the engine actually started,
 * so no task and no percentage is ever guessed.
 */
class InlineActivityView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val rowViews = LinkedHashMap<String, ChecklistRowView>()
    private val todoViews = LinkedHashMap<String, TodoItemView>()
    private var current: TurnActivity? = null
    private var currentAccent = ChatThemeColors.accent(context)
    private var tickerRunning = false
    private var compactWindow = false
    private var codeExpanded = false
    private var codeKey = ""
    private var collapsedOnDone = false
    private var userToggledExpand = false

    private val headerOrb = WorkOrbView(context)
    private val title = label("Working", 14.5f, Typeface.BOLD)
    private val summary = label("Starting", 12f, Typeface.NORMAL)
    private val elapsed = label("0s", 11.5f, Typeface.BOLD).apply {
        typeface = JarvisFonts.mono
        gravity = Gravity.CENTER
        minWidth = dp(48)
        setPadding(dp(9), dp(4), dp(9), dp(4))
    }
    private val progress = ModeBeltView(context).apply { visibility = GONE }
    private var style = WorkStyle.DEVELOP
    private var boundTurnId = ""
    private var lastElapsedSecond = -1L
    private var lastRowFrame = 0L
    private var lastDots = -1

    // ---- TO-DO checklist card -------------------------------------------------------------
    private val todoTitle = label("TO-DO", 10.5f, Typeface.BOLD).apply { letterSpacing = .13f }
    private val todoCount = label("WAITING", 10.5f, Typeface.BOLD).apply {
        typeface = JarvisFonts.mono
        gravity = Gravity.END
    }
    private val todoList = LinearLayout(context).apply {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = true
    }
    private val todoCard = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
        clipChildren = true
        clipToPadding = true
        setPadding(dp(12), dp(9), dp(12), dp(10))
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(todoTitle, LayoutParams(0, dp(22), 1f))
            addView(todoCount, LayoutParams(LayoutParams.WRAP_CONTENT, dp(22)))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(todoList, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(5)
        })
    }

    // ---- ACTIVITY timeline ----------------------------------------------------------------
    private val activityTitle = label("ACTIVITY", 10.5f, Typeface.BOLD).apply { letterSpacing = .13f }
    private val activityHint = label("", 10.5f, Typeface.NORMAL).apply {
        typeface = JarvisFonts.mono
        gravity = Gravity.END
    }
    private val activityHeader = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        addView(activityTitle, LayoutParams(0, dp(30), 1f))
        addView(activityHint, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30)))
    }
    private val divider = View(context)

    /**
     * Clipping is deliberate. With clipChildren off, an expanded detail panel painted outside its
     * own row and over the next one, which is exactly the overlap seen when two code views are open.
     */
    private val list = LinearLayout(context).apply {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = true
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

    // ---- live code ------------------------------------------------------------------------
    private val codeTarget = label("", 11.5f, Typeface.BOLD).apply {
        maxLines = 2
        gravity = Gravity.CENTER_VERTICAL
    }
    private val codeToggle = label("EXPAND", 9.5f, Typeface.BOLD).apply {
        gravity = Gravity.CENTER
        setPadding(dp(9), dp(6), dp(9), dp(6))
        isClickable = true
        isFocusable = true
        minHeight = dp(36)
    }
    private val codeText = label("", 11.5f, Typeface.NORMAL).apply {
        typeface = JarvisFonts.mono
        setTextIsSelectable(true)
        setLineSpacing(0f, 1.18f)
        maxLines = 12
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(3), dp(8), dp(3))
    }
    private val codeScroll = DrawerAwareHorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(codeText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val codePanel = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
        clipChildren = true
        clipToPadding = true
        setPadding(dp(12), dp(9), dp(12), dp(10))
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(codeTarget, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(codeToggle, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(codeScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
    }

    private val tick = object : Runnable {
        override fun run() {
            val activity = current ?: return stopTicker()
            if (!isAttachedToWindow || !isShown) return stopTicker()
            val now = System.currentTimeMillis()
            val second = activity.elapsedMs(now) / 1_000L
            if (second != lastElapsedSecond) {
                lastElapsedSecond = second
                elapsed.text = formatElapsed(activity.elapsedMs(now))
            }
            // The orb and the belt move every frame; the rows only need a gentler beat.
            headerOrb.frameTimeMs = now
            if (progress.visibility == VISIBLE) progress.frameTimeMs = now
            if (now - lastRowFrame >= 48L) {
                lastRowFrame = now
                rowViews.values.forEach { it.frame(now) }
                todoViews.values.forEach { it.frame(now) }
            }
            val dots = ((now / 420L) % 4L).toInt()
            if (dots != lastDots && activity.running) {
                lastDots = dots
                title.text = style.title(ChecklistPhase.RUNNING) + ".".repeat(dots)
            }
            if (activity.running && GlassMotion.animationsOn(this@InlineActivityView)) {
                postOnAnimation(this)
            } else {
                tickerRunning = false
            }
        }
    }

    init {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = true
        setPadding(dp(12), dp(10), dp(12), dp(10))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(headerOrb, LayoutParams(dp(32), dp(32)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                addView(summary, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
                marginEnd = dp(8)
            })
            addView(elapsed, LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)))
        }

        header.isClickable = true
        header.isFocusable = true
        header.setOnClickListener {
            if (current?.running == false) {
                userToggledExpand = true
                collapsedOnDone = !collapsedOnDone
                applyCollapseState()
                header.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(8) })
        addView(todoCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(9) })
        addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(11)
            bottomMargin = dp(2)
        })
        addView(activityHeader, LayoutParams(LayoutParams.MATCH_PARENT, dp(30)))
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(codePanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        // Horizontal pans starting on task steps must never open the drawer.
        val stepGuard = View.OnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { HorizontalPanGuard.claim(); parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { HorizontalPanGuard.release(); parent?.requestDisallowInterceptTouchEvent(false) }
            }
            false
        }
        todoCard.setOnTouchListener(stepGuard)
        setOnTouchListener(stepGuard)

        codeToggle.setOnClickListener {
            codeExpanded = !codeExpanded
            applyCodeExpansion()
            codeToggle.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        refreshTheme()
    }

    /** Binds a new immutable engine snapshot without replacing unchanged rows. */
    fun bind(activity: TurnActivity, accent: Int = 0) {
        val previous = current
        current = activity
        val newTurn = activity.turnId != boundTurnId
        if (newTurn) {
            boundTurnId = activity.turnId
            progress.reset()
            lastElapsedSecond = -1L
            lastDots = -1
            collapsedOnDone = false
            userToggledExpand = false
        }
        style = WorkStyle.of(activity.mode)
        val themeAccent = if (accent != 0) accent else ChatThemeColors.accent(context)
        currentAccent = style.accent(context, themeAccent)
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
        bindTodo(rows, info)
        bindRows(rows)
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
        todoCard.visibility = if (!hideDetails && hasRows) VISIBLE else GONE
        divider.visibility = if (!hideDetails && hasRows) VISIBLE else GONE
        activityHeader.visibility = if (!hideDetails && hasRows) VISIBLE else GONE
        scroller.visibility = if (!hideDetails && hasRows) VISIBLE else GONE
    }

    /** Keeps both task scrolling and code legibility when the keyboard shrinks the chat window. */
    fun applyWindowSizing(imeOpen: Boolean) {
        compactWindow = imeOpen
        scroller.maxHeightPx = dp(if (imeOpen) 184 else 304)
        applyCodeExpansion()
        requestLayout()
    }

    fun release() {
        stopTicker()
        rowViews.values.forEach { it.release() }
        todoViews.values.forEach { it.release() }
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

    private fun phaseColor(phase: ChecklistPhase): Int = when (phase) {
        ChecklistPhase.RUNNING -> currentAccent
        ChecklistPhase.DONE -> ChatThemeColors.success(context)
        ChecklistPhase.FAILED -> ChatThemeColors.error(context)
        ChecklistPhase.INTERRUPTED -> ChatThemeColors.warning(context)
    }

    private fun bindHeader(activity: TurnActivity, info: ChecklistSummary) {
        title.text = style.title(info.phase)
        summary.text = info.text
        elapsed.text = formatElapsed(activity.elapsedMs(System.currentTimeMillis()))

        val color = phaseColor(info.phase)
        headerOrb.bind(style, info.phase, color)
        title.setTextColor(ChatThemeColors.textPrimary(context))
        summary.setTextColor(ChatThemeColors.textSecondary(context))
        elapsed.setTextColor(color)
        elapsed.background = ChatThemeColors.pillDrawable(
            context,
            ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 22 else 30),
            ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 12 else 18),
            14f,
            ColorUtils.setAlphaComponent(color, 64)
        )

        // The belt shows a real percent when the engine reported one, the mode's own motion while the work runs,
        // and nothing once the work has ended without a number.
        val reported = info.percent
        if (reported != null || info.phase == ChecklistPhase.RUNNING) {
            progress.visibility = VISIBLE
            progress.bind(style, reported, color, info.phase == ChecklistPhase.RUNNING)
            progress.contentDescription = if (reported != null) "Reported progress $reported percent" else "${style.verb} in progress"
        } else {
            progress.visibility = GONE
        }
    }

    /** A new turn's card unfolds: clips open from the top edge as it rises, so the work seems to pour into place. */
    private fun playEntrance() {
        if (!GlassMotion.animationsOn(this)) return
        animate().cancel()
        alpha = 0f
        translationY = 16f * density
        scaleX = 1f
        scaleY = .92f
        pivotY = 0f
        val unfold = android.view.animation.PathInterpolator(0.22f, 1.16f, 0.4f, 1f)
        animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(420L).setInterpolator(unfold).start()
    }

    /** The at-a-glance checklist. Same real rows as the timeline, drawn as true checkboxes. */
    private fun bindTodo(rows: List<ChecklistRow>, info: ChecklistSummary) {
        todoCard.visibility = if (rows.isEmpty()) GONE else VISIBLE
        if (rows.isEmpty()) {
            todoViews.values.forEach { it.release() }
            todoViews.clear()
            todoList.removeAllViews()
            return
        }

        val color = phaseColor(info.phase)
        todoCount.text = "${info.done}/${info.total} DONE"
        todoTitle.setTextColor(ChatThemeColors.textMuted(context))
        todoCount.setTextColor(color)
        // Zero-box ethereal task list: whisper-subtle translucent tint, zero hard stroke border
        todoCard.background = ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 10 else 14),
            Color.TRANSPARENT,
            12f,
            0f
        )

        val ids = rows.map { it.id }
        if (ids != todoViews.keys.toList()) {
            val retained = HashMap(todoViews)
            todoList.removeAllViews()
            todoViews.clear()
            rows.forEachIndexed { index, row ->
                val existing = retained.remove(row.id)
                val item = existing ?: TodoItemView(context)
                item.bind(row, currentAccent, animateChange = existing != null)
                todoViews[row.id] = item
                todoList.addView(item, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                if (existing == null && GlassMotion.animationsOn(this)) {
                    item.alpha = 0f
                    item.animate().alpha(1f)
                        .setStartDelay(CarbonMotionMath.stepEntranceDelayMs(index))
                        .setDuration(200L).start()
                }
            }
            retained.values.forEach { it.release() }
        } else {
            rows.forEach { todoViews[it.id]?.bind(it, currentAccent, animateChange = true) }
        }
    }

    private fun bindRows(rows: List<ChecklistRow>) {
        val ids = rows.map { it.id }
        val oldIds = rowViews.keys.toList()
        val setChanged = ids != oldIds
        val shouldFollowNewStep = oldIds.isNotEmpty() && rows.size > oldIds.size && scroller.isNearBottom()

        if (setChanged) {
            val retained = HashMap(rowViews)
            list.removeAllViews()
            rowViews.clear()
            rows.forEachIndexed { index, row ->
                val existing = retained.remove(row.id)
                val child = existing ?: ChecklistRowView(context)
                child.bind(
                    row = row,
                    accent = currentAccent,
                    first = index == 0,
                    last = index == rows.lastIndex,
                    animateChange = existing != null
                )
                rowViews[row.id] = child
                list.addView(child, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                if (existing == null && GlassMotion.animationsOn(this)) {
                    child.alpha = 0f
                    child.translationY = 8f * density
                    child.animate().alpha(1f).translationY(0f)
                        .setStartDelay(CarbonMotionMath.stepEntranceDelayMs(index))
                        .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                        .setDuration(380L).start()
                }
            }
            retained.values.forEach { it.release() }
        } else {
            rows.forEachIndexed { index, row ->
                rowViews[row.id]?.bind(row, currentAccent, index == 0, index == rows.lastIndex, animateChange = true)
            }
        }

        val hasRows = rows.isNotEmpty()
        scroller.visibility = if (hasRows) VISIBLE else GONE
        activityHeader.visibility = if (hasRows) VISIBLE else GONE
        divider.visibility = if (hasRows) VISIBLE else GONE
        activityTitle.setTextColor(ChatThemeColors.textMuted(context))
        activityHint.setTextColor(ChatThemeColors.textMuted(context))
        activityHint.text = if (rows.any { it.detail.isNotBlank() }) "TAP A STEP" else ""
        scroller.maxHeightPx = dp(if (compactWindow) 184 else 304)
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
        }
        codeTarget.text = listOf("LIVE CODE", language, target).filter { it.isNotBlank() }.joinToString("  ·  ")
        if (codeText.text.toString() != activity.liveCode) codeText.text = activity.liveCode
        applyCodeExpansion()
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 170 else 125)
        codePanel.background = ChatThemeColors.cardDrawable(
            context, fill, ColorUtils.setAlphaComponent(currentAccent, 78), 14f, 1f
        )
        codeTarget.setTextColor(currentAccent)
        codeText.setTextColor(ChatThemeColors.textSecondary(context))
        codeToggle.setTextColor(currentAccent)
        codeToggle.background = ChatThemeColors.pillDrawable(
            context,
            ColorUtils.setAlphaComponent(currentAccent, if (ChatThemeColors.isLight(context)) 18 else 26),
            strokeColor = ColorUtils.setAlphaComponent(currentAccent, 56),
            cornerRadiusDp = 12f
        )
    }

    private fun applyCodeExpansion() {
        codeToggle.text = if (codeExpanded) "COLLAPSE" else "EXPAND"
        codeText.maxLines = if (codeExpanded) Int.MAX_VALUE else if (compactWindow) 7 else 12
        codeText.ellipsize = if (codeExpanded) null else TextUtils.TruncateAt.END
        codeText.requestLayout()
    }

    private fun refreshTheme() {
        // Ethereal zero-box container: no heavy outer card frame, just clean breathing space + whisper filament divider
        background = null
        divider.setBackgroundColor(ColorUtils.setAlphaComponent(currentAccent, if (ChatThemeColors.isLight(context)) 62 else 72))
        rowViews.values.forEach { it.refreshTheme(currentAccent) }
        todoViews.values.forEach { it.refreshTheme(currentAccent) }
    }

    private fun accessibleDescription(info: ChecklistSummary, rows: List<ChecklistRow>): String {
        val phase = when (info.phase) {
            ChecklistPhase.RUNNING -> "Work in progress"
            ChecklistPhase.DONE -> "Work complete"
            ChecklistPhase.FAILED -> "Work failed"
            ChecklistPhase.INTERRUPTED -> "Work interrupted"
        }
        val tasks = rows.joinToString(". ") {
            val status = when (it.mark) {
                ChecklistMark.ACTIVE -> "running"
                ChecklistMark.DONE -> "done"
                ChecklistMark.FAILED -> "failed"
            }
            "${it.label}, $status${if (it.cached) ", cached" else ""}${if (it.detail.isNotBlank()) ", details available" else ""}"
        }
        return listOf(phase, info.text, "Checklist ${info.done} of ${info.total} done", tasks)
            .filter { it.isNotBlank() }.joinToString(". ")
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

    private fun label(text: String, sp: Float, style: Int) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = if (style == Typeface.BOLD) JarvisFonts.semibold else JarvisFonts.regular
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
                // Steps surface: never let a horizontal drag reach the drawer.
                HorizontalPanGuard.claim()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(event.x - stepsDownX)
                val dy = kotlin.math.abs(event.y - stepsDownY)
                if (!stepsDecidedHorizontal && dx > 24f && dy > dx) {
                    // Clearly vertical: hand back to normal nested scrolling.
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
 * One line of the TO-DO card: a real checkbox, the task, and a CACHED tag when the tool reused a result.
 * Completed work is struck through so finished and remaining tasks separate instantly.
 */
private class TodoItemView(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val box = TodoBoxView(context)
    private val text = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = JarvisFonts.regular
        includeFontPadding = false
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setLineSpacing(0f, 1.05f)
    }
    private val cache = TextView(context).apply {
        text = "CACHED"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
        typeface = JarvisFonts.mono
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(5), dp(2), dp(5), dp(2))
        visibility = GONE
    }
    private var bound: ChecklistRow? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = true
        clipToPadding = true
        minimumHeight = dp(30)
        setPadding(0, dp(3), 0, dp(3))
        addView(box, LayoutParams(dp(17), dp(17)))
        addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(9)
            marginEnd = dp(5)
        })
        addView(cache, LayoutParams(LayoutParams.WRAP_CONTENT, dp(18)))
    }

    fun bind(row: ChecklistRow, accent: Int, animateChange: Boolean) {
        val changed = bound != null && bound?.mark != row.mark
        bound = row
        text.text = row.label
        text.paintFlags = if (row.mark == ChecklistMark.DONE) {
            text.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        } else {
            text.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
        cache.visibility = if (row.cached) VISIBLE else GONE
        refreshTheme(accent)
        contentDescription = "${row.label}, ${when (row.mark) {
            ChecklistMark.ACTIVE -> "in progress"
            ChecklistMark.DONE -> "completed"
            ChecklistMark.FAILED -> "failed"
        }}"
        if (changed && animateChange && GlassMotion.animationsOn(this)) {
            box.scaleX = .55f
            box.scaleY = .55f
            box.animate().scaleX(1f).scaleY(1f).setDuration(240L).start()
        }
    }

    fun refreshTheme(accent: Int) {
        val row = bound ?: return
        val stateColor = when (row.mark) {
            ChecklistMark.ACTIVE -> accent
            ChecklistMark.DONE -> ChatThemeColors.success(context)
            ChecklistMark.FAILED -> ChatThemeColors.error(context)
        }
        text.setTextColor(
            when (row.mark) {
                ChecklistMark.ACTIVE -> ChatThemeColors.textPrimary(context)
                ChecklistMark.DONE -> ChatThemeColors.textMuted(context)
                ChecklistMark.FAILED -> ChatThemeColors.textSecondary(context)
            }
        )
        cache.setTextColor(ChatThemeColors.textMuted(context))
        cache.background = ChatThemeColors.pillDrawable(
            context,
            ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), 118),
            strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 82),
            cornerRadiusDp = 10f
        )
        box.bind(row.mark, stateColor)
    }

    fun frame(now: Long) { box.frameTimeMs = now }
    fun release() {
        animate().cancel()
        box.animate().cancel()
    }
    private fun dp(value: Int): Int = (value * density + .5f).toInt()
}

/** A rounded checkbox: live sweep while running, filled tick when done, filled cross when failed. */
private class TodoBoxView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var state = ChecklistMark.ACTIVE
    private var color = ChatThemeColors.accent(context)
    var frameTimeMs: Long = 0L
        set(value) { field = value; if (state == ChecklistMark.ACTIVE) invalidate() }

    fun bind(mark: ChecklistMark, stateColor: Int) {
        state = mark
        color = stateColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val inset = 1.2f * density
        rect.set(inset, inset, width - inset, height - inset)
        val radius = 4.5f * density
        when (state) {
            ChecklistMark.ACTIVE -> {
                stroke.color = ColorUtils.setAlphaComponent(color, 90)
                canvas.drawRoundRect(rect, radius, radius, stroke)
                // A short sweep along the box edge: motion that never implies a percentage.
                val sweep = ((frameTimeMs % 1_500L) / 1_500f)
                val cx = rect.centerX()
                val cy = rect.centerY()
                val r = min(rect.width(), rect.height()) * .3f
                fill.color = color
                fill.alpha = (140 + 100 * sin(sweep * 2f * Math.PI.toFloat())).toInt().coerceIn(60, 255)
                canvas.drawCircle(cx, cy, r * .72f, fill)
            }
            ChecklistMark.DONE -> {
                fill.color = color
                fill.alpha = 255
                canvas.drawRoundRect(rect, radius, radius, fill)
                stroke.color = ChatThemeColors.onAccent(context, color)
                val w = rect.width()
                val h = rect.height()
                canvas.drawLine(rect.left + w * .26f, rect.top + h * .52f, rect.left + w * .44f, rect.top + h * .70f, stroke)
                canvas.drawLine(rect.left + w * .44f, rect.top + h * .70f, rect.left + w * .75f, rect.top + h * .31f, stroke)
            }
            ChecklistMark.FAILED -> {
                fill.color = color
                fill.alpha = 255
                canvas.drawRoundRect(rect, radius, radius, fill)
                stroke.color = ChatThemeColors.onAccent(context, color)
                val w = rect.width()
                val h = rect.height()
                canvas.drawLine(rect.left + w * .31f, rect.top + h * .31f, rect.left + w * .69f, rect.top + h * .69f, stroke)
                canvas.drawLine(rect.left + w * .69f, rect.top + h * .31f, rect.left + w * .31f, rect.top + h * .69f, stroke)
            }
        }
    }
}

/** One ACTIVITY row: connected rail, live mark, and an optional real code/output disclosure. */
private class ChecklistRowView(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val rail = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1).toFloat() }
    private val mark = ChecklistMarkView(context)
    private val text = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = JarvisFonts.regular
        includeFontPadding = false
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setLineSpacing(dp(1).toFloat(), 1.04f)
    }
    private val disclosure = TextView(context).apply {
        text = "VIEW"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        typeface = JarvisFonts.semibold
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
        letterSpacing = .08f
    }
    private val detailText = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = JarvisFonts.mono
        includeFontPadding = false
        setTextIsSelectable(true)
        setLineSpacing(0f, 1.18f)
        setPadding(0, dp(6), dp(8), dp(3))
    }

    /** Drawer-aware so panning this code sideways never drags the navigation drawer open. */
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
        clipToOutline = true
        setPadding(dp(11), dp(9), dp(11), dp(9))
        addView(detailTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(detailScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
    }
    private val topRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(52)
        clipChildren = true
        clipToPadding = true
        setPadding(dp(4), dp(3), 0, dp(3))
        addView(mark, LayoutParams(dp(28), dp(28)))
        addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(9)
            marginEnd = dp(5)
        })
        addView(disclosure, LayoutParams(dp(44), dp(44)))
    }
    private var bound: ChecklistRow? = null
    private var first = false
    private var last = false
    private var expanded = false

    init {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = true
        setWillNotDraw(false)
        addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(detailPanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(41)
            marginEnd = dp(3)
            bottomMargin = dp(8)
        })
        topRow.setOnClickListener {
            val row = bound ?: return@setOnClickListener
            if (row.detail.isBlank()) return@setOnClickListener
            expanded = !expanded
            applyExpansion(animate = true)
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    fun bind(row: ChecklistRow, accent: Int, first: Boolean, last: Boolean, animateChange: Boolean) {
        val changed = bound != null && bound?.mark != row.mark
        this.first = first
        this.last = last
        bound = row
        text.text = row.label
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
        contentDescription = "${row.label}, ${when (row.mark) {
            ChecklistMark.ACTIVE -> "running"
            ChecklistMark.DONE -> "done"
            ChecklistMark.FAILED -> "failed"
        }}${if (row.cached) ", cached" else ""}${if (row.detail.isNotBlank()) ", tap to view details" else ""}"
        topRow.isClickable = row.detail.isNotBlank()
        topRow.isFocusable = row.detail.isNotBlank()
        if (changed && animateChange && GlassMotion.animationsOn(this)) {
            mark.scaleX = .62f
            mark.scaleY = .62f
            mark.animate().scaleX(1f).scaleY(1f).setDuration(260L).start()
        }
        invalidate()
    }

    private fun applyExpansion(animate: Boolean) {
        disclosure.text = if (expanded) "HIDE" else "VIEW"
        detailPanel.visibility = if (expanded && bound?.detail?.isNotBlank() == true) VISIBLE else GONE
        if (animate && detailPanel.visibility == VISIBLE && GlassMotion.animationsOn(this)) {
            detailPanel.alpha = 0f
            detailPanel.animate().alpha(1f).setDuration(180L).start()
        }
        requestLayout()
    }

    /**
     * The rail connects this node to its neighbours. It is drawn only beside the row header, never
     * down the side of an expanded detail panel, so an open code view keeps a clean edge.
     */
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = dp(18).toFloat()
        val nodeCenterY = (topRow.top + topRow.height / 2f)
        val gap = dp(15).toFloat()
        rail.color = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 100)
        if (!first) canvas.drawLine(centerX, 0f, centerX, nodeCenterY - gap, rail)
        if (!last) canvas.drawLine(centerX, nodeCenterY + gap, centerX, height.toFloat(), rail)
    }

    fun refreshTheme(accent: Int) {
        val row = bound ?: return
        val stateColor = when (row.mark) {
            ChecklistMark.ACTIVE -> accent
            ChecklistMark.DONE -> ChatThemeColors.success(context)
            ChecklistMark.FAILED -> ChatThemeColors.error(context)
        }
        text.setTextColor(if (row.mark == ChecklistMark.ACTIVE) ChatThemeColors.textPrimary(context) else ChatThemeColors.textSecondary(context))
        disclosure.setTextColor(if (row.detail.isNotBlank()) stateColor else ChatThemeColors.textMuted(context))
        detailTitle.setTextColor(stateColor)
        detailText.setTextColor(ChatThemeColors.textSecondary(context))
        detailPanel.background = ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 135 else 100),
            ColorUtils.setAlphaComponent(stateColor, 58),
            12f,
            1f
        )
        topRow.background = if (row.mark == ChecklistMark.ACTIVE) ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(stateColor, if (ChatThemeColors.isLight(context)) 16 else 22),
            ColorUtils.setAlphaComponent(stateColor, 52),
            12f,
            1f
        ) else null
        mark.bind(row.mark, accent)
        invalidate()
    }

    fun frame(now: Long) { mark.frameTimeMs = now }
    fun release() {
        animate().cancel()
        mark.animate().cancel()
        detailPanel.animate().cancel()
    }
    private fun dp(value: Int): Int = (value * density + .5f).toInt()
}

/** Calm orbital state mark: animated only for a genuinely running task. */
private class ChecklistMarkView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var state = ChecklistMark.ACTIVE
    private var color = ChatThemeColors.accent(context)
    var frameTimeMs: Long = 0L
        set(value) { field = value; if (state == ChecklistMark.ACTIVE) invalidate() }

    fun bind(mark: ChecklistMark, accent: Int) {
        state = mark
        color = when (mark) {
            ChecklistMark.ACTIVE -> accent
            ChecklistMark.DONE -> ChatThemeColors.success(context)
            ChecklistMark.FAILED -> ChatThemeColors.error(context)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * .29f
        fill.color = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 22 else 32)
        canvas.drawCircle(cx, cy, r + 2.4f * density, fill)
        paint.color = color
        when (state) {
            ChecklistMark.ACTIVE -> {
                paint.alpha = 70
                canvas.drawCircle(cx, cy, r, paint)
                paint.alpha = 255
                box.set(cx - r, cy - r, cx + r, cy + r)
                val rotation = ((frameTimeMs % 1_600L) / 1_600f) * 360f
                canvas.drawArc(box, rotation, 112f, false, paint)
                fill.color = color
                val pulse = 1f + .22f * sin(frameTimeMs / 230f)
                canvas.drawCircle(cx, cy, 1.7f * density * pulse, fill)
            }
            ChecklistMark.DONE -> {
                paint.alpha = 255
                canvas.drawCircle(cx, cy, r, paint)
                canvas.drawLine(cx - r * .48f, cy, cx - r * .1f, cy + r * .38f, paint)
                canvas.drawLine(cx - r * .1f, cy + r * .38f, cx + r * .55f, cy - r * .42f, paint)
            }
            ChecklistMark.FAILED -> {
                paint.alpha = 255
                canvas.drawCircle(cx, cy, r, paint)
                canvas.drawLine(cx - r * .42f, cy - r * .42f, cx + r * .42f, cy + r * .42f, paint)
                canvas.drawLine(cx + r * .42f, cy - r * .42f, cx - r * .42f, cy + r * .42f, paint)
            }
        }
    }
}

/** What each ChatBox mode looks like while it works: its words, its colour and its own motion. */
internal enum class WorkStyle(
    val key: String,
    val running: String,
    val done: String,
    val failed: String,
    val paused: String,
    val verb: String
) {
    ASK("ask", "Consulting", "Answer ready", "Answer stopped", "Answer paused", "answering"),
    CODE("code", "Composing code", "Code ready", "Code stopped", "Code paused", "writing code"),
    DEBUG("debug", "Tracing", "Debug complete", "Debug stopped", "Debug paused", "tracing"),
    DEVELOP("develop", "Assembling", "Build complete", "Build stopped", "Build paused", "assembling");

    fun title(phase: ChecklistPhase): String = when (phase) {
        ChecklistPhase.RUNNING -> running
        ChecklistPhase.DONE -> done
        ChecklistPhase.FAILED -> failed
        ChecklistPhase.INTERRUPTED -> paused
    }

    fun accent(context: Context, themeAccent: Int): Int = when (this) {
        ASK -> ChatThemeColors.success(context)
        DEBUG -> ChatThemeColors.warning(context)
        CODE -> ChatThemeColors.secondary(context)
        DEVELOP -> themeAccent
    }

    companion object {
        fun of(key: String?): WorkStyle = values().firstOrNull { it.key == key } ?: DEVELOP
    }
}

/**
 * Header reactor. Every mode has its own motion while it works, then settles into the same honest end glyphs:
 *  - Ask: concentric knowledge rings ripple out while a nucleus breathes and a satellite orbits it,
 *  - Code: a stack of code lines types itself in row by row with a blinking caret,
 *  - Debug: a crosshair with a scan line sweeping it, lighting the blips it passes,
 *  - Develop: a rotating hexagonal wireframe with spokes and a vertex that lights in sequence.
 * None of these imply progress; they only show that the work is alive.
 */
private class WorkOrbView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var style = WorkStyle.DEVELOP
    private var phase = ChecklistPhase.RUNNING
    private var color = ChatThemeColors.accent(context)
    /** 0..1 pop of the end glyph when the work settles. */
    private var settle = 1f
    private var settleAnim: ValueAnimator? = null
    var frameTimeMs: Long = 0L
        set(value) { field = value; if (phase == ChecklistPhase.RUNNING) invalidate() }

    fun bind(newStyle: WorkStyle, newPhase: ChecklistPhase, phaseColor: Int) {
        // The pop only plays when live work really ends in front of the reader, never when an old card scrolls by.
        val justEnded = phase == ChecklistPhase.RUNNING && newPhase != ChecklistPhase.RUNNING && isShown
        style = newStyle
        phase = newPhase
        color = phaseColor
        if (justEnded) playSettle() else { settleAnim?.cancel(); settle = 1f; invalidate() }
    }

    private fun playSettle() {
        settleAnim?.cancel()
        if (!GlassMotion.animationsOn(this)) {
            settle = 1f
            invalidate()
            return
        }
        settleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520L
            interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { settle = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        settleAnim?.cancel()
        settleAnim = null
        settle = 1f
        super.onDetachedFromWindow()
    }

    private fun a(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).toInt()

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * .32f
        fill.style = Paint.Style.FILL
        fill.color = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 26 else 38)
        canvas.drawCircle(cx, cy, r + 3.2f * density, fill)
        stroke.color = color
        stroke.strokeWidth = 1.9f * density

        if (phase == ChecklistPhase.RUNNING) {
            when (style) {
                WorkStyle.ASK -> drawAsk(canvas, cx, cy, r)
                WorkStyle.CODE -> drawCode(canvas, cx, cy, r)
                WorkStyle.DEBUG -> drawDebug(canvas, cx, cy, r)
                WorkStyle.DEVELOP -> drawDevelop(canvas, cx, cy, r)
            }
            return
        }
        // End glyphs pop in with a small overshoot, so finishing feels like an event.
        val pop = if (settle < 1f) settle.coerceAtLeast(0.01f) else 1f
        canvas.save()
        canvas.scale(pop, pop, cx, cy)
        stroke.alpha = 255
        canvas.drawCircle(cx, cy, r, stroke)
        when (phase) {
            ChecklistPhase.DONE -> {
                canvas.drawLine(cx - r * .46f, cy, cx - r * .08f, cy + r * .37f, stroke)
                canvas.drawLine(cx - r * .08f, cy + r * .37f, cx + r * .54f, cy - r * .41f, stroke)
            }
            ChecklistPhase.FAILED -> {
                canvas.drawLine(cx - r * .40f, cy - r * .40f, cx + r * .40f, cy + r * .40f, stroke)
                canvas.drawLine(cx + r * .40f, cy - r * .40f, cx - r * .40f, cy + r * .40f, stroke)
            }
            else -> {
                fill.color = color
                fill.alpha = 255
                val barW = 1.9f * density
                val barH = r * .86f
                canvas.drawRoundRect(
                    RectF(cx - r * .30f - barW / 2f, cy - barH / 2f, cx - r * .30f + barW / 2f, cy + barH / 2f),
                    barW / 2f, barW / 2f, fill
                )
                canvas.drawRoundRect(
                    RectF(cx + r * .30f - barW / 2f, cy - barH / 2f, cx + r * .30f + barW / 2f, cy + barH / 2f),
                    barW / 2f, barW / 2f, fill
                )
            }
        }
        canvas.restore()
        // One soft ring that leaves the orb when the work ends well.
        if (phase == ChecklistPhase.DONE && settle < 1f) {
            stroke.alpha = a(1f - settle)
            canvas.drawCircle(cx, cy, r * (1f + settle * .9f), stroke)
            stroke.alpha = 255
        }
    }

    /** Ask: concentric rings ripple out while a nucleus breathes and a satellite orbits it. */
    private fun drawAsk(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val t = frameTimeMs
        stroke.alpha = 56
        canvas.drawCircle(cx, cy, r, stroke)
        // Three staggered rings, each expanding and fading on its own phase.
        for (k in 0..2) {
            val ripple = ((t % 1_800L) / 1_800f + k / 3f) % 1f
            stroke.alpha = a((1f - ripple) * .5f)
            canvas.drawCircle(cx, cy, r * (.35f + ripple * .95f), stroke)
        }
        stroke.alpha = 255
        fill.color = color
        // A breathing nucleus.
        val breath = sin(t / 420.0).toFloat() * .5f + .5f
        fill.alpha = a(.6f + .4f * breath)
        canvas.drawCircle(cx, cy, (1.8f + 1.0f * breath) * density, fill)
        // One satellite on a tilted orbit.
        val ang = (t / 700.0).toFloat()
        val ox = cos(ang) * r * .78f
        val oy = sin(ang) * r * .40f
        fill.alpha = a(.5f + .5f * (sin(ang) * .5f + .5f))
        canvas.drawCircle(cx + ox, cy + oy, 1.3f * density, fill)
        fill.alpha = 255
    }

    /** Code: code lines type themselves in row by row, with a blinking caret on the live row. */
    private fun drawCode(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val t = frameTimeMs
        val rows = 3
        val lineH = r * .52f
        val top = cy - lineH * (rows - 1) / 2f
        val maxW = r * 1.5f
        val cycle = 2_600L
        val p = (t % cycle) / cycle.toFloat()
        val typed = (p / .78f).coerceIn(0f, 1f)
        stroke.strokeWidth = 1.7f * density
        for (i in 0 until rows) {
            val y = top + i * lineH
            // Each row fills in sequence across the whole typed fraction.
            val rowStart = i / rows.toFloat()
            val local = ((typed - rowStart) * rows).coerceIn(0f, 1f)
            val len = maxW * (.5f + .3f * ((i * 37) % 3)) * local
            if (len > 0.5f) {
                stroke.alpha = 220
                canvas.drawLine(cx - maxW / 2f, y, cx - maxW / 2f + len, y, stroke)
            }
        }
        // Caret on the live row.
        val liveRow = (typed * rows).toInt().coerceIn(0, rows - 1)
        val y = top + liveRow * lineH
        val rowStart = liveRow / rows.toFloat()
        val local = ((typed - rowStart) * rows).coerceIn(0f, 1f)
        val caretX = cx - maxW / 2f + maxW * (.5f + .3f * ((liveRow * 37) % 3)) * local + 1.5f * density
        if ((t / 420L) % 2L == 0L) {
            stroke.alpha = 255
            canvas.drawLine(caretX, y - lineH * .28f, caretX, y + lineH * .28f, stroke)
        }
        stroke.strokeWidth = 1.9f * density
    }

    /** Debug: a crosshair with a scan line sweeping it; blips light as the line crosses them. */
    private fun drawDebug(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val t = frameTimeMs
        stroke.alpha = 62
        canvas.drawCircle(cx, cy, r, stroke)
        // Crosshair ticks.
        stroke.alpha = 120
        canvas.drawLine(cx - r, cy, cx - r * .7f, cy, stroke)
        canvas.drawLine(cx + r * .7f, cy, cx + r, cy, stroke)
        canvas.drawLine(cx, cy - r, cx, cy - r * .7f, stroke)
        canvas.drawLine(cx, cy + r * .7f, cx, cy + r, stroke)
        // A vertical scan line sweeping left to right and back.
        val p = ((t % 2_000L) / 2_000f)
        val sweepPos = if (p < .5f) p * 2f else (1f - p) * 2f
        val sx = cx - r + sweepPos * 2f * r
        stroke.alpha = 200
        canvas.drawLine(sx, cy - r, sx, cy + r, stroke)
        // Blips near the line light up.
        val blips = floatArrayOf(40f, 215f, 300f)
        for ((i, angle) in blips.withIndex()) {
            val br = Math.toRadians(angle.toDouble())
            val dist = r * if (i == 0) .72f else if (i == 1) .48f else .86f
            val bx = cx + dist * cos(br).toFloat()
            val by = cy + dist * sin(br).toFloat()
            val lit = (1f - kotlin.math.abs(bx - sx) / (r * .5f)).coerceIn(0f, 1f)
            fill.style = Paint.Style.FILL
            fill.color = color
            fill.alpha = a(.22f + .78f * lit)
            canvas.drawCircle(bx, by, (1.1f + 1.0f * lit) * density, fill)
        }
        fill.alpha = 255
    }

    /** Develop: a rotating hexagonal wireframe with spokes and a vertex that lights in sequence. */
    private fun drawDevelop(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val t = frameTimeMs
        stroke.alpha = 62
        canvas.drawCircle(cx, cy, r, stroke)
        val hexR = r * .84f
        val rot = (t / 1_400f) * (Math.PI.toFloat() / 3f)
        val verts = Array(6) { i ->
            val a = rot + i * (Math.PI.toFloat() / 3f)
            Pair(cx + cos(a) * hexR, cy + sin(a) * hexR)
        }
        stroke.alpha = 190
        stroke.strokeWidth = 1.5f * density
        for (i in 0 until 6) {
            val v0 = verts[i]
            val v1 = verts[(i + 1) % 6]
            canvas.drawLine(v0.first, v0.second, v1.first, v1.second, stroke)
            // Spokes to the hub.
            stroke.alpha = 60
            canvas.drawLine(cx, cy, v0.first, v0.second, stroke)
            stroke.alpha = 190
        }
        // A vertex that lights in sequence around the ring.
        val litIdx = ((t / 240L) % 6L).toInt()
        fill.style = Paint.Style.FILL
        fill.color = color
        for (i in 0 until 6) {
            val on = i == litIdx
            fill.alpha = if (on) 255 else 130
            canvas.drawCircle(verts[i].first, verts[i].second, (if (on) 2.2f else 1.4f) * density, fill)
        }
        fill.alpha = 255
        canvas.drawCircle(cx, cy, 1.6f * density, fill)
        stroke.strokeWidth = 1.9f * density
    }
}

/**
 * The slim bar under the header. With a reported percent it is a real, forward-only progress bar that glides to each
 * new value. Without one it shows the mode's own indeterminate motion, which implies no progress at all.
 */
private class ModeBeltView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private var style = WorkStyle.DEVELOP
    private var color = ChatThemeColors.accent(context)
    private var running = true
    private var reported = -1
    private var shown = 0f
    private var lastFrame = 0L
    var frameTimeMs: Long = 0L
        set(value) { field = value; invalidate() }

    /** Forgets the previous turn's progress; a bar never moves backwards inside one turn. */
    fun reset() {
        reported = -1
        shown = 0f
    }

    fun bind(newStyle: WorkStyle, percent: Int?, color: Int, isRunning: Boolean) {
        style = newStyle
        this.color = color
        running = isRunning
        if (percent != null) reported = max(reported, percent.coerceIn(0, 100))
        track.color = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 36 else 46)
        bar.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        val radius = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, track)
        val now = System.currentTimeMillis()
        if (reported >= 0) {
            val dt = if (lastFrame == 0L) 16f else (now - lastFrame).coerceIn(1L, 64L).toFloat()
            lastFrame = now
            val target = reported.toFloat()
            if (shown < target) shown = min(target, shown + max(.12f, (target - shown) * .0045f * dt))
            val filled = (w * (shown / 100f)).coerceAtLeast(h)
            rect.set(0f, 0f, filled, h)
            canvas.drawRoundRect(rect, radius, radius, bar)
            if (running) {
                // a soft sheen travels along the filled part so a slow step still looks alive
                val sheenW = min(filled, 46f * density)
                val sx = ((frameTimeMs % 1_500L) / 1_500f) * (filled + sheenW) - sheenW
                val save = canvas.save()
                canvas.clipRect(0f, 0f, filled, h)
                bar.alpha = 120
                bar.color = Color.WHITE
                rect.set(sx, 0f, sx + sheenW, h)
                canvas.drawRoundRect(rect, radius, radius, bar)
                bar.color = color
                bar.alpha = 255
                canvas.restoreToCount(save)
            }
            if (shown < target) postInvalidateOnAnimation()
            return
        }
        lastFrame = 0L
        if (!running) return
        val t = frameTimeMs
        when (style) {
            // Ask: a pulse travels out from the centre and fades, then a new one starts.
            WorkStyle.ASK -> {
                val cycle = 1_500L
                for (k in 0..2) {
                    val p = ((t % cycle) / cycle.toFloat() + k / 3f) % 1f
                    val half = w * .5f * p
                    val a = (1f - p) * (1f - p)
                    bar.alpha = (235 * a).toInt().coerceIn(0, 255)
                    rect.set(w / 2f - half, 0f, w / 2f + half, h)
                    canvas.drawRoundRect(rect, radius, radius, bar)
                }
            }
            // Code: a stream of binary glyphs flows left to right, varied in width like tokens.
            WorkStyle.CODE -> {
                val cellW = 7f * density
                val period = cellW * 2f
                val offset = ((t % 900L) / 900f) * period
                var x = -period + offset
                var i = 0
                while (x < w) {
                    val left = max(x, 0f)
                    val right = min(x + cellW, w)
                    if (right > left) {
                        bar.alpha = if (i % 3 == 0) 255 else 170
                        rect.set(left, h * .18f, right, h * .82f)
                        canvas.drawRoundRect(rect, h * .3f, h * .3f, bar)
                    }
                    x += period
                    i++
                }
            }
            // Debug: a vertical probe sweeps the belt with a trailing heat gradient.
            WorkStyle.DEBUG -> {
                val cycle = 1_800L
                val p = (t % cycle) / cycle.toFloat()
                val pingPong = if (p < .5f) p * 2f else (1f - p) * 2f
                val probeX = pingPong * w
                val tailW = 70f * density
                for (i in 0 until 10) {
                    val seg = tailW / 10
                    val dir = if (p < .5f) -1 else 1
                    val x = probeX + dir * i * seg
                    bar.alpha = ((10 - i) * 24).coerceIn(0, 255)
                    rect.set(max(0f, min(x, x + seg)), 0f, min(w, max(x, x + seg)), h)
                    if (rect.right > rect.left) canvas.drawRect(rect, bar)
                }
                bar.alpha = 255
                rect.set((probeX - 1f * density).coerceIn(0f, w - 2f * density), 0f, (probeX + 1f * density).coerceIn(2f * density, w), h)
                canvas.drawRect(rect, bar)
            }
            // Develop: chevrons march to the right, each lit from the one behind it.
            WorkStyle.DEVELOP -> {
                val step = 12f * density
                val offset = ((t % 700L) / 700f) * step
                var x = -step + offset
                while (x < w) {
                    val cx = x + step / 2f
                    bar.alpha = 235
                    path.reset()
                    path.moveTo(max(cx - step * .3f, 0f), h * .2f)
                    path.lineTo(min(cx, w), h * .5f)
                    path.lineTo(max(cx - step * .3f, 0f), h * .8f)
                    path.lineTo(max(cx - step * .3f, 0f), h * .6f)
                    path.lineTo(min(cx - step * .15f, w), h * .5f)
                    path.lineTo(max(cx - step * .3f, 0f), h * .4f)
                    path.close()
                    canvas.drawPath(path, bar)
                    x += step
                }
            }
        }
        bar.alpha = 255
    }
}
