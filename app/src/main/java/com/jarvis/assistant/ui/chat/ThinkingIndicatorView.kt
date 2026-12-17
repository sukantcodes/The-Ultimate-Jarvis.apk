package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.min

/**
 * Compact "working" indicator, 52dp tall and as wide as the chat column gives it.
 *
 * One calm row: the mode's small thin-line glyph on the left, a small-caps mode label over
 * the current verb (or the live action, when a parent supplies one via [setActionLabel]),
 * and the elapsed time in quiet mono on the right. Verbs cross-fade slowly; nothing bounces,
 * orbits or sweeps. Honours the system animation preference via [GlassMotion] and reads every
 * colour from the active theme through [ChatThemeColors].
 */
class ThinkingIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Epoch millis the reply started; elapsed time is derived so it survives ViewHolder recycling. */
    var startTimeMs: Long = System.currentTimeMillis()
        set(value) {
            field = value
            if (value > 0L) t0 = value
        }

    /** Smooth cadence multiplier (default 1.0x; adaptable to model speed). */
    var speedMultiplier: Float = 1.0f
        set(value) {
            field = value.coerceIn(0.25f, 2.5f)
        }

    private val density = resources.displayMetrics.density
    private val painter = ModeGlyphPainter(density)
    private var kind = ModeMotionKind.current(context)
    private var explicitMode = false
    private var accent = kind.accent(context)
    private var partner = kind.partner(context)
    private var primaryText = ChatThemeColors.textPrimary(context)
    private var secondaryText = ChatThemeColors.textSecondary(context)
    private var mutedText = ChatThemeColors.textMuted(context)

    /** Live action supplied by a parent (e.g. "Writing index.html"); replaces the rotating verb. */
    private var actionLabel: String? = null
    private var shownActionLabel: String? = null
    private var actionChangedAt = 0L

    private val verbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14.5f, resources.displayMetrics)
        typeface = JarvisFonts.medium
    }
    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, resources.displayMetrics)
        typeface = JarvisFonts.semibold
        letterSpacing = 0.16f
    }
    private val measurePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14.5f, resources.displayMetrics)
        typeface = JarvisFonts.medium
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11.5f, resources.displayMetrics)
        typeface = JarvisFonts.mono
        textAlign = Paint.Align.RIGHT
    }

    private var running = false
    private var reduced = false
    private var t0 = 0L
    private var now = 0L

    init {
        contentDescription = "JARVIS is thinking"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** Parent wiring (optional): pin the indicator to the mode this turn was asked in. */
    fun setMode(newKind: ModeMotionKind) {
        explicitMode = true
        if (kind != newKind) {
            kind = newKind
            refreshColors(force = true)
        }
    }

    fun setMode(mode: ChatWorkMode) = setMode(ModeMotionKind.of(mode))
    fun setModeKey(key: String?) = setMode(ModeMotionKind.of(key))

    /**
     * Parent wiring (optional): show exactly what Jarvis is doing right now, e.g. the
     * `TurnActivity.currentActionLabel()` value. Pass null/blank to return to the mode verbs.
     * Changes cross-fade instead of snapping.
     */
    fun setActionLabel(label: String?) {
        val next = label?.trim()?.takeIf { it.isNotEmpty() }
        if (next == actionLabel) return
        actionLabel = next
        if (next != null) contentDescription = "JARVIS: $next"
        invalidate()
    }

    fun refreshColors() = refreshColors(force = false)

    private fun refreshColors(force: Boolean) {
        if (!explicitMode) kind = ModeMotionKind.current(context)
        val nextAccent = kind.accent(context)
        val nextPartner = kind.partner(context)
        val nextPrimary = ChatThemeColors.textPrimary(context)
        val nextSecondary = ChatThemeColors.textSecondary(context)
        val nextMuted = ChatThemeColors.textMuted(context)
        if (force || nextAccent != accent || nextPartner != partner ||
            nextPrimary != primaryText || nextSecondary != secondaryText || nextMuted != mutedText
        ) {
            accent = nextAccent
            partner = nextPartner
            primaryText = nextPrimary
            secondaryText = nextSecondary
            mutedText = nextMuted
            if (actionLabel == null) contentDescription = "JARVIS is ${kind.verb}"
            invalidate()
        }
    }

    private val frame = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || !isShown) {
                running = false
                return
            }
            now = System.currentTimeMillis()
            invalidate()
            postOnAnimation(this)
        }
    }

    private fun syncRunning() {
        if (!isAttachedToWindow || !isShown) {
            stop()
            return
        }
        refreshColors()
        reduced = !GlassMotion.animationsOn(this)
        if (t0 <= 0L) t0 = startTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        now = System.currentTimeMillis()
        if (reduced) {
            stop()
            invalidate()
            return
        }
        if (!running) {
            running = true
            postOnAnimation(frame)
        }
    }

    private fun stop() {
        running = false
        removeCallbacks(frame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (t0 <= 0L) t0 = startTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        syncRunning()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) syncRunning() else stop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) syncRunning() else stop()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (52f * density).toInt()
        val w = (280f * density).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val rawT = (now - t0).toFloat().coerceAtLeast(0f)
        val t = rawT * speedMultiplier
        val cy = height / 2f
        val intro = if (reduced) 1f else (rawT / 380f).coerceIn(0f, 1f)
        val epoch = if (reduced) t0 + 1_200L else now

        // Glyph: small, thin-lined, with air around it. No stage, blob or panel behind it.
        val glyphCx = 20f * density
        painter.drawGlyph(
            canvas, kind, glyphCx, cy, 13f * density,
            epoch, accent, partner, live = !reduced
        )

        // Elapsed time, quiet mono at the trailing edge.
        val secs = ((System.currentTimeMillis() - startTimeMs) / 1_000L).coerceAtLeast(0L)
        val timerLabel = formatElapsed(secs * 1_000L)
        val timerW = timerPaint.measureText(timerLabel)
        timerPaint.color = mutedText
        timerPaint.alpha = (255 * intro).toInt().coerceIn(0, 255)
        val timerY = cy - (timerPaint.ascent() + timerPaint.descent()) / 2f
        canvas.drawText(timerLabel, width - 2f * density, timerY, timerPaint)

        // Small-caps mode label over the verb / live action.
        val contentX = 44f * density
        val maxTextW = (width - contentX - timerW - 18f * density).coerceAtLeast(48f * density)
        captionPaint.color = ColorUtils.setAlphaComponent(accent, (215 * intro).toInt().coerceIn(0, 255))
        canvas.drawText(kind.label.uppercase(), contentX, cy - 6f * density, captionPaint)

        val liveAction = actionLabel
        val verbText: String
        val verbAlpha: Float
        if (liveAction != null) {
            // Cross-fade only when the action itself changes.
            if (shownActionLabel != liveAction) {
                shownActionLabel = liveAction
                actionChangedAt = now
            }
            val fade = if (reduced) 1f else ((now - actionChangedAt) / 320f).coerceIn(0f, 1f)
            verbText = if (liveAction.endsWith("…") || liveAction.endsWith(".")) liveAction else "$liveAction…"
            verbAlpha = 0.35f + 0.65f * fade
            verbPaint.color = primaryText
        } else {
            shownActionLabel = null
            val verbs = kind.thinkingVerbs
            val verbPeriod = 3_000f
            val verbIndex = ((t / verbPeriod).toInt()) % verbs.size
            verbText = "${verbs[verbIndex]}…"
            val phaseMs = t % verbPeriod
            verbAlpha = if (reduced) 1f else
                min(1f, min(phaseMs / 420f, (verbPeriod - phaseMs) / 420f)).coerceIn(0f, 1f)
            verbPaint.color = secondaryText
        }
        val shown = TextUtils.ellipsize(verbText, measurePaint, maxTextW, TextUtils.TruncateAt.END)
        verbPaint.alpha = (255 * verbAlpha * intro).toInt().coerceIn(0, 255)
        canvas.drawText(shown.toString(), contentX, cy + 15f * density, verbPaint)
        verbPaint.alpha = 255
    }
}
