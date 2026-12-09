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
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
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
    return if (hours == 0L) "%dm %02ds".format(minutes, seconds)
    else "%dh %02dm".format(hours, minutes)
}

/**
 * Premium live execution panel backed only by [TurnActivity].
 *
 * The list never creates speculative tasks and never derives a percentage from row counts. Rows come from
 * [ActivityChecklist.rows], completion marks come from the engine's step state, and progress is visible only when the
 * engine supplied it. The view keeps its children stable between updates so a streaming activity refresh does not
 * flicker or restart every animation.
 */
class InlineActivityView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val rowViews = LinkedHashMap<String, ChecklistRowView>()
    private var current: TurnActivity? = null
    private var currentAccent = ChatThemeColors.accent(context)
    private var tickerRunning = false
    private var compactWindow = false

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
    private val list = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroller = BoundedScrollView(context).apply {
        isFillViewport = false
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    private val codeTarget = label("", 11.5f, Typeface.BOLD)
    private val codeText = label("", 11.5f, Typeface.NORMAL).apply {
        typeface = JarvisFonts.mono
        setTextIsSelectable(true)
        setLineSpacing(0f, 1.15f)
        maxLines = 8
        ellipsize = TextUtils.TruncateAt.END
    }
    private val codePanel = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(codeTarget, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(codeText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
    }

    private val tick = object : Runnable {
        override fun run() {
            val activity = current ?: return stopTicker()
            if (!isAttachedToWindow || !isShown) return stopTicker()
            val now = System.currentTimeMillis()
            elapsed.text = formatElapsed(activity.elapsedMs(now))
            headerOrb.frameTimeMs = now
            rowViews.values.forEach { it.frame(now) }
            if (activity.running && GlassMotion.animationsOn(this@InlineActivityView)) {
                postOnAnimationDelayed(this, 48L)
            } else {
                tickerRunning = false
            }
        }
    }

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(dp(13), dp(12), dp(13), dp(12))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(headerOrb, LayoutParams(dp(32), dp(32)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                addView(summary, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(1) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
                marginEnd = dp(8)
            })
            addView(elapsed, LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)))
        }

        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(10) })
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(9) })
        addView(codePanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        refreshTheme()
    }

    /** Binds a new immutable engine snapshot without replacing unchanged checklist rows. */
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
        bindRows(rows)
        bindCode(activity)
        contentDescription = accessibleDescription(info, rows)

        if (previous?.running == true && !activity.running) {
            announceCompletion(title.text)
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        if (activity.running) startTicker() else stopTicker()
    }

    /** Adapts the checklist window to the keyboard without hiding any task; the list remains scrollable. */
    fun applyWindowSizing(imeOpen: Boolean) {
        compactWindow = imeOpen
        scroller.maxHeightPx = dp(if (imeOpen) 164 else 252)
        codeText.maxLines = if (imeOpen) 5 else 8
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
        title.text = when (info.phase) {
            ChecklistPhase.RUNNING -> "Working"
            ChecklistPhase.DONE -> "Work complete"
            ChecklistPhase.FAILED -> "Work stopped"
            ChecklistPhase.INTERRUPTED -> "Work paused"
        }
        summary.text = info.text
        elapsed.text = formatElapsed(activity.elapsedMs(System.currentTimeMillis()))
        val phaseColor = when (info.phase) {
            ChecklistPhase.RUNNING -> currentAccent
            ChecklistPhase.DONE -> ChatThemeColors.success(context)
            ChecklistPhase.FAILED -> ChatThemeColors.error(context)
            ChecklistPhase.INTERRUPTED -> ChatThemeColors.warning(context)
        }
        headerOrb.bind(info.phase, phaseColor)
        title.setTextColor(ChatThemeColors.textPrimary(context))
        summary.setTextColor(ChatThemeColors.textSecondary(context))
        elapsed.setTextColor(phaseColor)
        elapsed.background = ChatThemeColors.pillDrawable(
            context,
            ColorUtils.setAlphaComponent(phaseColor, if (ChatThemeColors.isLight(context)) 22 else 30),
            ColorUtils.setAlphaComponent(phaseColor, if (ChatThemeColors.isLight(context)) 12 else 18),
            14f,
            ColorUtils.setAlphaComponent(phaseColor, 64)
        )

        if (info.percent != null) {
            progress.visibility = VISIBLE
            progress.bind(info.percent, phaseColor)
            progress.contentDescription = "Reported progress ${info.percent} percent"
        } else {
            progress.visibility = GONE
        }
    }

    private fun bindRows(rows: List<ChecklistRow>) {
        val ids = rows.map { it.id }
        val oldIds = rowViews.keys.toList()
        val setChanged = ids != oldIds
        if (setChanged) {
            val retained = HashMap(rowViews)
            list.removeAllViews()
            rowViews.clear()
            rows.forEachIndexed { index, row ->
                val existing = retained.remove(row.id)
                val child = existing ?: ChecklistRowView(context)
                // A row that already existed keeps animating its own mark change (spinner to tick or cross),
                // even when the same snapshot also added the next step. Only brand-new rows skip the pop.
                child.bind(row, currentAccent, animateChange = existing != null)
                rowViews[row.id] = child
                list.addView(child, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                    if (index > 0) topMargin = dp(2)
                })
                if (existing == null && GlassMotion.animationsOn(this)) {
                    child.alpha = 0f
                    child.translationY = dp(7).toFloat()
                    child.animate().alpha(1f).translationY(0f)
                        .setStartDelay(CarbonMotionMath.stepEntranceDelayMs(index)).setDuration(240L).start()
                }
            }
            retained.values.forEach { it.release() }
        } else {
            rows.forEach { row -> rowViews[row.id]?.bind(row, currentAccent, animateChange = true) }
        }
        scroller.visibility = if (rows.isEmpty()) GONE else VISIBLE
        scroller.maxHeightPx = dp(if (compactWindow) 164 else 252)
        // Follow the newest step only when one actually joined the list, so a reader scrolling up to look at
        // earlier steps is not dragged back to the bottom by every streaming refresh.
        if (setChanged && rows.isNotEmpty()) post { scroller.smoothScrollTo(0, list.bottom) }
    }

    private fun bindCode(activity: TurnActivity) {
        val visible = activity.liveCode.isNotBlank()
        codePanel.visibility = if (visible) VISIBLE else GONE
        if (!visible) return
        val target = activity.liveCodeTarget.trim()
        val language = activity.liveCodeLanguage.trim()
        codeTarget.text = listOf(language, target).filter { it.isNotBlank() }.joinToString("  ·  ").ifBlank { "Live output" }
        codeText.text = activity.liveCode
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 150 else 105)
        codePanel.background = ChatThemeColors.cardDrawable(
            context, fill, ColorUtils.setAlphaComponent(currentAccent, 58), 13f, 1f
        )
        codeTarget.setTextColor(currentAccent)
        codeText.setTextColor(ChatThemeColors.textSecondary(context))
    }

    private fun refreshTheme() {
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), if (ChatThemeColors.isLight(context)) 115 else 72)
        background = ChatThemeColors.cardDrawable(
            context, fill, ColorUtils.setAlphaComponent(currentAccent, if (ChatThemeColors.isLight(context)) 54 else 76), 18f, 1f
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
            val status = when (it.mark) {
                ChecklistMark.ACTIVE -> "running"
                ChecklistMark.DONE -> "done"
                ChecklistMark.FAILED -> "failed"
            }
            "${it.label}, $status${if (it.cached) ", cached" else ""}"
        }
        return listOf(phase, info.text, tasks).filter { it.isNotBlank() }.joinToString(". ")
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
        typeface = when (style) {
            Typeface.BOLD -> JarvisFonts.semibold
            else -> JarvisFonts.regular
        }
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}

/** A bounded viewport that measures all real rows but avoids letting long tool runs consume the whole answer. */
private class BoundedScrollView(context: Context) : ScrollView(context) {
    var maxHeightPx: Int = Int.MAX_VALUE
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val bounded = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, bounded)
    }
}

private class ChecklistRowView(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val mark = ChecklistMarkView(context)
    private val text = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = JarvisFonts.regular
        includeFontPadding = false
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }
    private val cache = TextView(context).apply {
        text = "CACHED"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        typeface = JarvisFonts.mono
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(6), dp(3), dp(6), dp(3))
        visibility = GONE
    }
    private var bound: ChecklistRow? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), 0, dp(6), 0)
        addView(mark, LayoutParams(dp(26), dp(26)))
        addView(text, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
            marginStart = dp(9)
            marginEnd = dp(6)
        })
        addView(cache, LayoutParams(LayoutParams.WRAP_CONTENT, dp(22)))
    }

    fun bind(row: ChecklistRow, accent: Int, animateChange: Boolean) {
        val changed = bound?.mark != null && bound?.mark != row.mark
        bound = row
        text.text = row.label
        cache.visibility = if (row.cached) VISIBLE else GONE
        refreshTheme(accent)
        contentDescription = "${row.label}, ${when (row.mark) {
            ChecklistMark.ACTIVE -> "running"
            ChecklistMark.DONE -> "done"
            ChecklistMark.FAILED -> "failed"
        }}${if (row.cached) ", cached" else ""}"
        if (changed && animateChange && GlassMotion.animationsOn(this)) {
            mark.scaleX = 0.62f
            mark.scaleY = 0.62f
            mark.animate().scaleX(1f).scaleY(1f).setDuration(260L).start()
        }
    }

    fun refreshTheme(accent: Int) {
        val row = bound ?: return
        val stateColor = when (row.mark) {
            ChecklistMark.ACTIVE -> accent
            ChecklistMark.DONE -> ChatThemeColors.success(context)
            ChecklistMark.FAILED -> ChatThemeColors.error(context)
        }
        text.setTextColor(if (row.mark == ChecklistMark.ACTIVE) ChatThemeColors.textPrimary(context) else ChatThemeColors.textSecondary(context))
        cache.setTextColor(ChatThemeColors.textMuted(context))
        cache.background = ChatThemeColors.pillDrawable(
            context,
            ColorUtils.setAlphaComponent(ChatThemeColors.chipBg(context), 118),
            strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 82),
            cornerRadiusDp = 11f
        )
        background = if (row.mark == ChecklistMark.ACTIVE) ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(stateColor, if (ChatThemeColors.isLight(context)) 13 else 18),
            ColorUtils.setAlphaComponent(stateColor, 38),
            12f,
            1f
        ) else null
        mark.bind(row.mark, accent)
    }

    fun frame(now: Long) { mark.frameTimeMs = now }
    fun release() { animate().cancel(); mark.animate().cancel() }
    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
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
        val r = min(width, height) * 0.29f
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
                val pulse = 1f + 0.22f * sin(frameTimeMs / 230f)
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
                canvas.drawLine(cx - r * .38f, cy - r * .38f, cx + r * .38f, cy + r * .38f, paint)
                canvas.drawLine(cx + r * .38f, cy - r * .38f, cx - r * .38f, cy + r * .38f, paint)
            }
        }
    }
}

/** Header reactor with restrained motion and explicit terminal-state glyphs. */
private class WorkOrbView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val oval = RectF()
    private var phase = ChecklistPhase.RUNNING
    private var color = ChatThemeColors.accent(context)
    var frameTimeMs: Long = 0L
        set(value) { field = value; if (phase == ChecklistPhase.RUNNING) invalidate() }

    fun bind(value: ChecklistPhase, tint: Int) {
        phase = value
        color = tint
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * .29f
        paint.color = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 24 else 38)
        canvas.drawCircle(cx, cy, r * 1.55f, paint)
        stroke.color = color
        oval.set(cx - r, cy - r, cx + r, cy + r)
        if (phase == ChecklistPhase.RUNNING) {
            val angle = ((frameTimeMs % 2_200L) / 2_200f) * 360f
            stroke.alpha = 88
            canvas.drawCircle(cx, cy, r, stroke)
            stroke.alpha = 255
            canvas.drawArc(oval, angle, 118f, false, stroke)
            paint.color = color
            canvas.drawCircle(cx, cy, (2.7f + .45f * sin(frameTimeMs / 260f)) * density, paint)
            for (i in 0..1) {
                val a = frameTimeMs / 480f + Math.PI.toFloat() * i
                canvas.drawCircle(cx + cos(a) * r * .92f, cy + sin(a) * r * .52f, 1.05f * density, paint)
            }
        } else {
            stroke.alpha = 255
            canvas.drawCircle(cx, cy, r, stroke)
            if (phase == ChecklistPhase.DONE) {
                canvas.drawLine(cx - r * .45f, cy, cx - r * .08f, cy + r * .36f, stroke)
                canvas.drawLine(cx - r * .08f, cy + r * .36f, cx + r * .55f, cy - r * .42f, stroke)
            } else {
                canvas.drawLine(cx, cy - r * .42f, cx, cy + r * .14f, stroke)
                paint.color = color
                canvas.drawCircle(cx, cy + r * .48f, 1.1f * density, paint)
            }
        }
    }
}

/** A progress bar shown only for engine-reported percentages. */
private class HonestProgressView(context: Context) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var percent = 0
    private var color = ChatThemeColors.accent(context)

    fun bind(reportedPercent: Int, tint: Int) {
        percent = reportedPercent.coerceIn(0, 100)
        color = tint
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        track.color = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 32 else 45)
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, track)
        val right = width * (percent / 100f)
        if (right > 0f) {
            bar.color = color
            rect.set(0f, 0f, right.coerceAtLeast(height.toFloat()), height.toFloat())
            canvas.drawRoundRect(rect, radius, radius, bar)
        }
    }
}
