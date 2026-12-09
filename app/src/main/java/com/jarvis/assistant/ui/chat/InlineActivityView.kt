package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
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
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.cos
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

    private val headerOrb = WorkOrbView(context)
    private val title = label("Working", 14.5f, Typeface.BOLD)
    private val summary = label("Starting", 12f, Typeface.NORMAL)
    private val elapsed = label("0s", 11.5f, Typeface.BOLD).apply {
        typeface = JarvisFonts.mono
        gravity = Gravity.CENTER
        minWidth = dp(48)
        setPadding(dp(9), dp(4), dp(9), dp(4))
    }
    private val progress = HonestProgressView(context).apply { visibility = GONE }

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
            elapsed.text = formatElapsed(activity.elapsedMs(now))
            headerOrb.frameTimeMs = now
            rowViews.values.forEach { it.frame(now) }
            todoViews.values.forEach { it.frame(now) }
            if (activity.running && GlassMotion.animationsOn(this@InlineActivityView)) {
                postOnAnimationDelayed(this, 48L)
            } else {
                tickerRunning = false
            }
        }
    }

    init {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = true
        setPadding(dp(13), dp(12), dp(13), dp(12))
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

        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(10) })
        addView(todoCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(11) })
        addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(11)
            bottomMargin = dp(2)
        })
        addView(activityHeader, LayoutParams(LayoutParams.MATCH_PARENT, dp(30)))
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(codePanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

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
        currentAccent = if (accent != 0) accent else ChatThemeColors.accent(context)
        val rows = ActivityChecklist.rows(activity)
        val info = ActivityChecklist.summary(activity)

        visibility = if (rows.isNotEmpty() || activity.running || activity.liveCode.isNotBlank()) VISIBLE else GONE
        if (visibility != VISIBLE) {
            stopTicker()
            return
        }

        refreshTheme()
        bindHeader(activity, info)
        bindTodo(rows, info)
        bindRows(rows)
        bindCode(activity)
        contentDescription = accessibleDescription(info, rows)

        if (previous?.running == true && !activity.running) {
            announceCompletion(title.text)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        if (activity.running) startTicker() else stopTicker()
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
        title.text = when (info.phase) {
            ChecklistPhase.RUNNING -> "Working"
            ChecklistPhase.DONE -> "Work complete"
            ChecklistPhase.FAILED -> "Work stopped"
            ChecklistPhase.INTERRUPTED -> "Work paused"
        }
        summary.text = info.text
        elapsed.text = formatElapsed(activity.elapsedMs(System.currentTimeMillis()))

        val color = phaseColor(info.phase)
        headerOrb.bind(info.phase, color)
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

        if (info.percent != null) {
            progress.visibility = VISIBLE
            progress.bind(info.percent, color)
            progress.contentDescription = "Reported progress ${info.percent} percent"
        } else {
            progress.visibility = GONE
        }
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
        todoCard.background = ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 120 else 76),
            ColorUtils.setAlphaComponent(color, 46),
            13f,
            1f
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
                    child.animate().alpha(1f)
                        .setStartDelay(CarbonMotionMath.stepEntranceDelayMs(index))
                        .setDuration(240L).start()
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
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 150 else 105)
        codePanel.background = ChatThemeColors.cardDrawable(
            context, fill, ColorUtils.setAlphaComponent(currentAccent, 58), 13f, 1f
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
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 86 else 54)
        background = ChatThemeColors.cardDrawable(
            context,
            fill,
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), if (ChatThemeColors.isLight(context)) 45 else 62),
            17f,
            1f
        )
        divider.setBackgroundColor(ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 58))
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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastY = event.y
                parent?.requestDisallowInterceptTouchEvent(canScrollVertically(-1) || canScrollVertically(1))
            }
            MotionEvent.ACTION_MOVE -> {
                val fingerMovedUp = event.y < lastY
                val ownsDirection = canScrollVertically(if (fingerMovedUp) 1 else -1)
                parent?.requestDisallowInterceptTouchEvent(ownsDirection)
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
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
            ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 115 else 82),
            ColorUtils.setAlphaComponent(stateColor, 44),
            11f,
            1f
        )
        topRow.background = if (row.mark == ChecklistMark.ACTIVE) ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(stateColor, if (ChatThemeColors.isLight(context)) 13 else 18),
            ColorUtils.setAlphaComponent(stateColor, 38),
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

/** Header reactor: breathing orbit while working, settled glyph once the turn really ended. */
private class WorkOrbView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = RectF()
    private var phase = ChecklistPhase.RUNNING
    private var color = ChatThemeColors.accent(context)
    var frameTimeMs: Long = 0L
        set(value) { field = value; if (phase == ChecklistPhase.RUNNING) invalidate() }

    fun bind(newPhase: ChecklistPhase, phaseColor: Int) {
        phase = newPhase
        color = phaseColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * .32f
        fill.color = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 26 else 38)
        canvas.drawCircle(cx, cy, r + 3.2f * density, fill)
        stroke.color = color

        when (phase) {
            ChecklistPhase.RUNNING -> {
                stroke.alpha = 62
                canvas.drawCircle(cx, cy, r, stroke)
                stroke.alpha = 255
                arc.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(arc, ((frameTimeMs % 1_900L) / 1_900f) * 360f, 96f, false, stroke)
                // Two counter-orbiting nodes: visible life, no implied progress.
                val t = frameTimeMs / 520f
                fill.color = color
                fill.alpha = 235
                canvas.drawCircle(cx + r * .62f * cos(t), cy + r * .62f * sin(t), 1.6f * density, fill)
                canvas.drawCircle(cx - r * .62f * cos(t * .78f), cy - r * .62f * sin(t * .78f), 1.3f * density, fill)
            }
            ChecklistPhase.DONE -> {
                stroke.alpha = 255
                canvas.drawCircle(cx, cy, r, stroke)
                canvas.drawLine(cx - r * .46f, cy, cx - r * .08f, cy + r * .37f, stroke)
                canvas.drawLine(cx - r * .08f, cy + r * .37f, cx + r * .54f, cy - r * .41f, stroke)
            }
            ChecklistPhase.FAILED -> {
                stroke.alpha = 255
                canvas.drawCircle(cx, cy, r, stroke)
                canvas.drawLine(cx - r * .40f, cy - r * .40f, cx + r * .40f, cy + r * .40f, stroke)
                canvas.drawLine(cx + r * .40f, cy - r * .40f, cx - r * .40f, cy + r * .40f, stroke)
            }
            ChecklistPhase.INTERRUPTED -> {
                stroke.alpha = 255
                canvas.drawCircle(cx, cy, r, stroke)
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
    }
}

/** A progress bar that is only ever shown when the engine reported a real 0..100 value. */
private class HonestProgressView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var percent = 0

    fun bind(reportedPercent: Int, color: Int) {
        percent = reportedPercent.coerceIn(0, 100)
        bar.color = color
        track.color = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 36 else 46)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, track)
        if (percent <= 0) return
        val filled = (width * (percent / 100f)).coerceAtLeast(height.toFloat())
        rect.set(0f, 0f, filled, height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, bar)
    }
}
