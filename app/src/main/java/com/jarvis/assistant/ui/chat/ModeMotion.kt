package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.ChatWorkModeStore
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Minimal, premium work design language. One calm surface for every ChatBox mode; a mode is
 * recognised only by refined cues — a small thin-line glyph, a soft theme tint, the wording of
 * its verbs, and one subtle motion pattern:
 *
 *  - ASK     a breathing dot inside a soft halo that slowly expands and fades.
 *  - DEBUG   a magnifier glyph with one thin scanning line drifting down its lens.
 *  - CODE    fine angle brackets around a single blinking caret.
 *  - DEVELOP two stacked layer outlines, the upper one gently rising, over a quiet progress arc.
 *
 * No radar, blocks, orbits or toy shapes anywhere. Every colour is read from the active theme
 * through [ChatThemeColors]; nothing here hardcodes a colour. Shared building blocks:
 * [ModeGlyphPainter] (glyph + status marks), [ModeReactorView] (small glyph inside a thin
 * progress arc), [OrbitalStepsView] (steps as small marks on one hairline — name kept for API
 * compatibility) and [ModeFlowStripView] (a 2dp progress line).
 */
enum class ModeMotionKind(
    val key: String,
    val label: String,
    val runningTitle: String,
    val doneTitle: String,
    val failedTitle: String,
    val pausedTitle: String,
    val verb: String,
    /** One shared, calm corner radius for every mode; silhouette no longer shouts the mode. */
    val cardCornerDp: Float,
    val thinkingVerbs: Array<String>
) {
    ASK(
        "ask", "Ask", "Thinking", "Answer ready", "Answer stopped", "Answer paused", "answering", 16f,
        arrayOf("Thinking", "Considering", "Connecting ideas", "Shaping the answer")
    ),
    DEBUG(
        "debug", "Debug", "Tracing the fault", "Debug complete", "Debug stopped", "Debug paused", "tracing", 16f,
        arrayOf("Examining", "Tracing the fault", "Checking edge cases", "Verifying the fix")
    ),
    CODE(
        "code", "Code", "Writing code", "Code ready", "Code stopped", "Code paused", "writing code", 16f,
        arrayOf("Drafting", "Writing code", "Wiring the logic", "Refining")
    ),
    DEVELOP(
        "develop", "Develop", "Building", "Build complete", "Build stopped", "Build paused", "building", 16f,
        arrayOf("Planning", "Building", "Wiring it together", "Checking the result")
    );

    fun title(phase: ChecklistPhase): String = when (phase) {
        ChecklistPhase.RUNNING -> runningTitle
        ChecklistPhase.DONE -> doneTitle
        ChecklistPhase.FAILED -> failedTitle
        ChecklistPhase.INTERRUPTED -> pausedTitle
    }

    /** The mode's own accent, always read from the live theme. [themeAccent] is the caller's accent. */
    fun accent(context: Context, themeAccent: Int = ChatThemeColors.accent(context)): Int = when (this) {
        ASK -> ChatThemeColors.success(context)
        DEBUG -> ChatThemeColors.warning(context)
        CODE -> ChatThemeColors.secondary(context)
        DEVELOP -> themeAccent
    }

    /** A second, quieter theme tone used only for faint supporting strokes. */
    fun partner(context: Context): Int = when (this) {
        ASK -> ChatThemeColors.accent(context)
        DEBUG -> ChatThemeColors.accent(context)
        CODE -> ChatThemeColors.accent(context)
        DEVELOP -> ChatThemeColors.secondary(context)
    }

    companion object {
        fun of(key: String?): ModeMotionKind = values().firstOrNull { it.key == key } ?: DEVELOP
        fun of(mode: ChatWorkMode): ModeMotionKind = of(mode.key)

        /** The mode the user currently has selected; views default to this until a parent calls setMode. */
        fun current(context: Context): ModeMotionKind = try {
            of(ChatWorkModeStore.get(context))
        } catch (_: Throwable) {
            DEVELOP
        }
    }
}

/** Round-1 name kept as an alias so existing tests/callers keep compiling. */
typealias WorkStyle = ModeMotionKind

/** Honest per-step status. Derived only from real engine state. */
enum class StepSubStatus(val label: String) {
    PENDING("QUEUED"),
    RUNNING("RUNNING"),
    VERIFYING("VERIFYING"),
    WAITING("WAITING"),
    RECOVERING("RECOVERING"),
    FAILED("FAILED"),
    DONE("DONE");

    val isLive: Boolean get() = this == RUNNING || this == VERIFYING || this == WAITING || this == RECOVERING
}

object ModeMotion {

    fun statusColor(context: Context, status: StepSubStatus, accent: Int): Int = when (status) {
        StepSubStatus.PENDING -> ChatThemeColors.textMuted(context)
        StepSubStatus.RUNNING -> accent
        StepSubStatus.VERIFYING -> ChatThemeColors.secondary(context)
        StepSubStatus.WAITING -> ChatThemeColors.warning(context)
        StepSubStatus.RECOVERING -> ChatThemeColors.warning(context)
        StepSubStatus.FAILED -> ChatThemeColors.error(context)
        StepSubStatus.DONE -> ChatThemeColors.success(context)
    }

    fun phaseColor(context: Context, phase: ChecklistPhase, accent: Int): Int = when (phase) {
        ChecklistPhase.RUNNING -> accent
        ChecklistPhase.DONE -> ChatThemeColors.success(context)
        ChecklistPhase.FAILED -> ChatThemeColors.error(context)
        ChecklistPhase.INTERRUPTED -> ChatThemeColors.warning(context)
    }

    /** Gentle ease with the faintest settle; entrances should feel like a breath, not a bounce. */
    fun springInterpolator(): android.view.animation.Interpolator =
        android.view.animation.PathInterpolator(0.22f, 1.04f, 0.36f, 1f)

    fun emphasizedInterpolator(): android.view.animation.Interpolator =
        android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
}

/** Lifecycle-safe frame loop: runs only while [wanted], attached, shown and animations are on. */
internal class FrameDriver(private val view: View, private val onFrame: (Long) -> Unit) {
    private var running = false
    private val frame = object : Runnable {
        override fun run() {
            if (!running || !view.isAttachedToWindow || !view.isShown) {
                running = false
                return
            }
            onFrame(System.currentTimeMillis())
            view.postOnAnimation(this)
        }
    }

    fun sync(wanted: Boolean) {
        if (!wanted || !view.isAttachedToWindow || !view.isShown || !GlassMotion.animationsOn(view)) {
            stop()
            return
        }
        if (!running) {
            running = true
            view.removeCallbacks(frame)
            view.postOnAnimation(frame)
        }
    }

    fun stop() {
        running = false
        view.removeCallbacks(frame)
    }
}

/**
 * Draws the four mode glyphs and the seven status marks with thin strokes and generous
 * whitespace. One painter per view; no allocation in draw. [t] is epoch millis, so every
 * surface sharing a frame time moves in sync. When [live] is false a calm still frame is drawn.
 */
class ModeGlyphPainter(private val density: Float) {
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private val rect = RectF()

    private fun alpha(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 255f).toInt()

    fun drawGlyph(
        canvas: Canvas, kind: ModeMotionKind, cx: Float, cy: Float, r: Float, t: Long,
        color: Int, partner: Int, live: Boolean
    ) {
        when (kind) {
            ModeMotionKind.ASK -> drawAsk(canvas, cx, cy, r, t, color, live)
            ModeMotionKind.DEBUG -> drawDebug(canvas, cx, cy, r, t, color, live)
            ModeMotionKind.CODE -> drawCode(canvas, cx, cy, r, t, color, partner, live)
            ModeMotionKind.DEVELOP -> drawDevelop(canvas, cx, cy, r, t, color, partner, live)
        }
        stroke.alpha = 255
        fill.alpha = 255
    }

    /** Ask: one breathing dot, a soft halo, and a single ring that expands and fades. */
    private fun drawAsk(canvas: Canvas, cx: Float, cy: Float, r: Float, t: Long, color: Int, live: Boolean) {
        val time = if (live) t else 900L
        val breath = 0.5f + 0.5f * sin(time / 720.0).toFloat()
        // Expanding halo ring, very faint.
        val ripple = (time % 2_800L) / 2_800f
        stroke.color = color
        stroke.strokeWidth = 1.1f * density
        stroke.alpha = alpha((1f - ripple) * 0.38f)
        canvas.drawCircle(cx, cy, r * (0.42f + ripple * 0.58f), stroke)
        // Resting hairline ring.
        stroke.alpha = alpha(0.30f + 0.18f * breath)
        canvas.drawCircle(cx, cy, r * 0.62f, stroke)
        // Soft halo + breathing core.
        fill.color = color
        fill.alpha = alpha(0.13f + 0.10f * breath)
        canvas.drawCircle(cx, cy, r * (0.34f + 0.07f * breath), fill)
        fill.alpha = 255
        canvas.drawCircle(cx, cy, r * (0.17f + 0.035f * breath), fill)
    }

    /** Debug: a fine magnifier; one thin line drifts slowly down the lens and fades at the edges. */
    private fun drawDebug(canvas: Canvas, cx: Float, cy: Float, r: Float, t: Long, color: Int, live: Boolean) {
        val time = if (live) t else 700L
        val lensR = r * 0.62f
        val lensCx = cx - r * 0.16f
        val lensCy = cy - r * 0.16f
        stroke.color = color
        stroke.strokeWidth = 1.5f * density
        stroke.alpha = 235
        canvas.drawCircle(lensCx, lensCy, lensR, stroke)
        // Handle at 45 degrees.
        val hx = lensCx + lensR * 0.72f
        val hy = lensCy + lensR * 0.72f
        canvas.drawLine(hx, hy, cx + r * 0.86f, cy + r * 0.86f, stroke)
        // Scanning line inside the lens, clipped to it, ping-ponging gently.
        val cycle = 2_600L
        val p = (time % cycle) / cycle.toFloat()
        val sweep = if (p < 0.5f) p * 2f else (1f - p) * 2f
        val eased = sweep * sweep * (3f - 2f * sweep)
        val sy = lensCy - lensR * 0.72f + eased * lensR * 1.44f
        val dy = (sy - lensCy) / lensR
        val halfChord = lensR * kotlin.math.sqrt(max(0f, 1f - dy * dy)) * 0.82f
        stroke.strokeWidth = 1.2f * density
        stroke.alpha = alpha(0.25f + 0.65f * sin(eased * PI.toFloat()))
        canvas.drawLine(lensCx - halfChord, sy, lensCx + halfChord, sy, stroke)
        // Quiet centre dot: the point under examination.
        fill.color = color
        fill.alpha = alpha(0.55f)
        canvas.drawCircle(lensCx, lensCy, r * 0.07f, fill)
    }

    /** Code: fine angle brackets and one caret that blinks softly between them. */
    private fun drawCode(
        canvas: Canvas, cx: Float, cy: Float, r: Float, t: Long,
        color: Int, partner: Int, live: Boolean
    ) {
        val time = if (live) t else 1_500L
        stroke.strokeWidth = 1.6f * density
        stroke.color = color
        stroke.alpha = 235
        path.reset()
        path.moveTo(cx - r * 0.52f, cy - r * 0.58f)
        path.lineTo(cx - r * 0.92f, cy)
        path.lineTo(cx - r * 0.52f, cy + r * 0.58f)
        canvas.drawPath(path, stroke)
        path.reset()
        path.moveTo(cx + r * 0.52f, cy - r * 0.58f)
        path.lineTo(cx + r * 0.92f, cy)
        path.lineTo(cx + r * 0.52f, cy + r * 0.58f)
        canvas.drawPath(path, stroke)
        // Caret: smooth fade in/out rather than a hard blink.
        val blink = 0.5f + 0.5f * sin(time / 340.0).toFloat()
        stroke.color = partner
        stroke.strokeWidth = 1.8f * density
        stroke.alpha = alpha(0.18f + 0.82f * blink)
        canvas.drawLine(cx, cy - r * 0.42f, cx, cy + r * 0.42f, stroke)
    }

    /** Develop: two stacked layer outlines; the upper layer rises and settles, very gently. */
    private fun drawDevelop(
        canvas: Canvas, cx: Float, cy: Float, r: Float, t: Long,
        color: Int, partner: Int, live: Boolean
    ) {
        val time = if (live) t else 2_400L
        val rise = (0.5f + 0.5f * sin(time / 900.0).toFloat()) * r * 0.14f
        val w = r * 0.92f
        val h = r * 0.40f
        stroke.strokeWidth = 1.5f * density
        // Lower layer, quiet.
        stroke.color = partner
        stroke.alpha = alpha(0.55f)
        layerPath(cx, cy + r * 0.34f, w, h)
        canvas.drawPath(path, stroke)
        // Upper layer, gently rising.
        stroke.color = color
        stroke.alpha = 240
        layerPath(cx, cy - r * 0.10f - rise, w, h)
        canvas.drawPath(path, stroke)
        // A single point of light at the apex, breathing with the rise.
        fill.color = color
        fill.alpha = alpha(0.45f + 0.4f * (rise / (r * 0.14f + 0.001f)))
        canvas.drawCircle(cx, cy - r * 0.10f - rise - h, r * 0.07f, fill)
    }

    private fun layerPath(cx: Float, cy: Float, w: Float, h: Float) {
        path.reset()
        path.moveTo(cx, cy - h)
        path.lineTo(cx + w, cy)
        path.lineTo(cx, cy + h)
        path.lineTo(cx - w, cy)
        path.close()
    }

    /**
     * One small status mark: a hairline ring whose centre says the state. [pop] 0..1 eases the
     * end glyph in when a step settles. Live states move slowly and never spin fast.
     */
    fun drawStatusNode(
        canvas: Canvas, status: StepSubStatus, cx: Float, cy: Float, r: Float, t: Long,
        color: Int, partner: Int, pop: Float = 1f
    ) {
        stroke.color = color
        stroke.strokeWidth = max(1.3f * density, r * 0.11f)
        val ringR = r * 0.78f
        when (status) {
            StepSubStatus.PENDING -> {
                stroke.alpha = alpha(0.45f)
                canvas.drawCircle(cx, cy, ringR, stroke)
                fill.color = color
                fill.alpha = alpha(0.40f)
                canvas.drawCircle(cx, cy, r * 0.13f, fill)
            }
            StepSubStatus.RUNNING, StepSubStatus.VERIFYING -> {
                // Faint track, one slow arc, a softly pulsing centre dot.
                stroke.alpha = alpha(0.22f)
                canvas.drawCircle(cx, cy, ringR, stroke)
                val period = if (status == StepSubStatus.RUNNING) 2_400L else 3_200L
                val rot = (t % period) / period.toFloat() * 360f
                stroke.alpha = 255
                rect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
                canvas.drawArc(rect, rot - 90f, 96f, false, stroke)
                val pulse = 0.5f + 0.5f * sin(t / 520.0).toFloat()
                fill.color = color
                fill.alpha = alpha(0.55f + 0.45f * pulse)
                canvas.drawCircle(cx, cy, r * (0.16f + 0.05f * pulse), fill)
            }
            StepSubStatus.WAITING -> {
                val pulse = 0.5f + 0.5f * sin(t / 900.0).toFloat()
                stroke.alpha = alpha(0.35f + 0.30f * pulse)
                canvas.drawCircle(cx, cy, ringR, stroke)
                fill.color = color
                fill.alpha = alpha(0.55f + 0.35f * pulse)
                val barW = r * 0.16f
                val barH = r * 0.62f
                rect.set(cx - r * 0.26f - barW / 2f, cy - barH / 2f, cx - r * 0.26f + barW / 2f, cy + barH / 2f)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, fill)
                rect.set(cx + r * 0.26f - barW / 2f, cy - barH / 2f, cx + r * 0.26f + barW / 2f, cy + barH / 2f)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, fill)
            }
            StepSubStatus.RECOVERING -> {
                stroke.alpha = alpha(0.22f)
                canvas.drawCircle(cx, cy, ringR, stroke)
                val rot = (t % 2_800L) / 2_800f * 360f
                stroke.alpha = 255
                rect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
                canvas.drawArc(rect, rot - 90f, 240f, false, stroke)
                val headAng = Math.toRadians((rot + 150f).toDouble())
                val hx = cx + cos(headAng).toFloat() * ringR
                val hy = cy + sin(headAng).toFloat() * ringR
                fill.color = color
                fill.alpha = 255
                path.reset()
                path.moveTo(hx, hy)
                path.lineTo(hx - cos(headAng - 0.6).toFloat() * r * 0.30f, hy - sin(headAng - 0.6).toFloat() * r * 0.30f)
                path.lineTo(hx - cos(headAng + 0.6).toFloat() * r * 0.30f, hy - sin(headAng + 0.6).toFloat() * r * 0.30f)
                path.close()
                canvas.drawPath(path, fill)
            }
            StepSubStatus.DONE, StepSubStatus.FAILED -> {
                canvas.save()
                val scale = pop.coerceIn(0.01f, 1.06f)
                canvas.scale(scale, scale, cx, cy)
                // Faint tinted disc so a settled step reads at a glance, then hairline + glyph.
                fill.color = color
                fill.alpha = alpha(0.12f)
                canvas.drawCircle(cx, cy, ringR, fill)
                stroke.alpha = alpha(0.85f)
                canvas.drawCircle(cx, cy, ringR, stroke)
                val g = r * 0.40f
                if (status == StepSubStatus.DONE) {
                    val draw = pop.coerceIn(0f, 1f)
                    path.reset()
                    path.moveTo(cx - g * 0.95f, cy + g * 0.05f)
                    path.lineTo(cx - g * 0.20f, cy + g * 0.75f)
                    if (draw > 0.45f) {
                        val f = (draw - 0.45f) / 0.55f
                        path.lineTo(cx - g * 0.20f + g * 1.25f * f, cy + g * 0.75f - g * 1.45f * f)
                    }
                    stroke.alpha = 255
                    canvas.drawPath(path, stroke)
                } else {
                    stroke.alpha = 255
                    canvas.drawLine(cx - g * 0.7f, cy - g * 0.7f, cx + g * 0.7f, cy + g * 0.7f, stroke)
                    canvas.drawLine(cx + g * 0.7f, cy - g * 0.7f, cx - g * 0.7f, cy + g * 0.7f, stroke)
                }
                canvas.restore()
            }
        }
        fill.alpha = 255
        stroke.alpha = 255
    }
}

/**
 * The compact header mark: the mode glyph inside one thin progress arc. The arc only ever
 * shows a real number — the engine-reported percent, or the honest done/total step fraction;
 * with neither, a short segment drifts slowly and implies no progress. Designed for 32–48dp.
 * (Class name kept from the previous design for caller compatibility.)
 */
class ModeReactorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val painter = ModeGlyphPainter(density)
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.mono
    }
    private val rect = RectF()

    private var kind = ModeMotionKind.current(context)
    private var phase = ChecklistPhase.RUNNING
    private var color = kind.accent(context)
    private var partner = kind.partner(context)
    private var percent: Int? = null
    private var done = 0
    private var total = 0
    private var shownFraction = 0f
    private var lastFrame = 0L
    private var settle = 1f
    private var settleAnim: ValueAnimator? = null
    private var explicitMode = false

    var frameTimeMs: Long = 0L
        set(value) {
            field = value
            if (phase == ChecklistPhase.RUNNING) invalidate()
        }

    private val driver = FrameDriver(this) { now -> frameTimeMs = now }

    /** Parent wiring (optional): pin this mark to a mode instead of the selected one. */
    fun setMode(newKind: ModeMotionKind) {
        explicitMode = true
        kind = newKind
        partner = kind.partner(context)
        invalidate()
    }

    fun setMode(mode: ChatWorkMode) = setMode(ModeMotionKind.of(mode))
    fun setModeKey(key: String?) = setMode(ModeMotionKind.of(key))

    fun bind(
        newKind: ModeMotionKind,
        newPhase: ChecklistPhase,
        phaseColor: Int,
        reportedPercent: Int?,
        doneSteps: Int,
        totalSteps: Int
    ) {
        val justEnded = phase == ChecklistPhase.RUNNING && newPhase != ChecklistPhase.RUNNING && isShown
        kind = newKind
        phase = newPhase
        color = phaseColor
        partner = kind.partner(context)
        percent = reportedPercent?.coerceIn(0, 100)
        done = doneSteps
        total = totalSteps
        if (justEnded) playSettle() else {
            settleAnim?.cancel()
            settle = 1f
        }
        driver.sync(phase == ChecklistPhase.RUNNING)
        invalidate()
    }

    /** Forgets the previous turn's arc; the mark never sweeps backwards inside one turn. */
    fun reset() {
        shownFraction = 0f
        percent = null
        done = 0
        total = 0
        lastFrame = 0L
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
            interpolator = ModeMotion.emphasizedInterpolator()
            addUpdateListener { settle = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!explicitMode) kind = ModeMotionKind.current(context)
        driver.sync(phase == ChecklistPhase.RUNNING)
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        settleAnim?.cancel()
        settle = 1f
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        driver.sync(isVisible && phase == ChecklistPhase.RUNNING)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (40f * density).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val ringR = min(width, height) / 2f - 2.5f * density
        if (ringR <= 0f) return
        val t = if (frameTimeMs > 0L) frameTimeMs else System.currentTimeMillis()
        val live = phase == ChecklistPhase.RUNNING

        // Hairline track.
        arcPaint.strokeWidth = 1.6f * density
        arcPaint.color = ColorUtils.setAlphaComponent(color, 40)
        rect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        canvas.drawArc(rect, 0f, 360f, false, arcPaint)

        val target = when {
            phase == ChecklistPhase.DONE -> 1f
            percent != null -> percent!! / 100f
            total > 0 -> done.toFloat() / total.toFloat()
            else -> -1f
        }
        arcPaint.color = color
        if (target >= 0f) {
            val now = System.currentTimeMillis()
            val dt = if (lastFrame == 0L) 16f else (now - lastFrame).coerceIn(1L, 64L).toFloat()
            lastFrame = now
            shownFraction = when {
                shownFraction < target ->
                    min(target, shownFraction + max(0.003f, (target - shownFraction) * 0.005f * dt))
                !live -> target
                else -> shownFraction
            }
            if (shownFraction > 0.003f) {
                canvas.drawArc(rect, -90f, 360f * shownFraction, false, arcPaint)
            }
            if (shownFraction < target && GlassMotion.animationsOn(this)) postInvalidateOnAnimation()
        } else {
            lastFrame = 0L
            shownFraction = 0f
            if (live) {
                // Indeterminate: one short, soft segment drifting slowly — no implied percentage.
                val rot = (t % 3_200L) / 3_200f * 360f
                arcPaint.alpha = 200
                canvas.drawArc(rect, rot - 90f, 64f, false, arcPaint)
                arcPaint.alpha = 255
            }
        }

        // Mode glyph, small and centred. On larger sizes the honest number sits beneath it.
        val showNumber = min(width, height) >= 56f * density &&
            ((percent != null && phase != ChecklistPhase.DONE) || total > 0)
        val glyphR = ringR * if (showNumber) 0.46f else 0.58f
        val glyphCy = if (showNumber) cy - ringR * 0.18f else cy
        if (live || phase == ChecklistPhase.INTERRUPTED) {
            painter.drawGlyph(canvas, kind, cx, glyphCy, glyphR, t, color, partner, live)
        } else {
            // Settled: a quiet tick or cross replaces the glyph.
            val status = if (phase == ChecklistPhase.DONE) StepSubStatus.DONE else StepSubStatus.FAILED
            painter.drawStatusNode(canvas, status, cx, glyphCy, glyphR * 1.15f, t, color, partner, settle)
        }
        if (showNumber) {
            val centre = if (percent != null && phase != ChecklistPhase.DONE) "$percent%" else "$done/$total"
            textPaint.textSize = 10f * resources.displayMetrics.scaledDensity
            textPaint.color = ColorUtils.setAlphaComponent(color, 220)
            canvas.drawText(centre, cx, cy + ringR * 0.68f, textPaint)
        }
    }
}

/**
 * Steps as small marks on one straight hairline. Completed stretch is a thin success line;
 * the live mark carries a faint breathing halo. Nothing travels, bounces or orbits.
 * (Class name kept from the previous design for caller compatibility.)
 */
class OrbitalStepsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val painter = ModeGlyphPainter(density)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var statuses: List<StepSubStatus> = emptyList()
    private var activeIndex = -1
    private var accent = ChatThemeColors.accent(context)
    private var partner = ChatThemeColors.secondary(context)
    private var frameTimeMs = 0L

    private val driver = FrameDriver(this) { now ->
        frameTimeMs = now
        invalidate()
    }

    fun bind(newStatuses: List<StepSubStatus>, newActiveIndex: Int, accentColor: Int, partnerColor: Int) {
        statuses = newStatuses
        activeIndex = newActiveIndex
        accent = accentColor
        partner = partnerColor
        driver.sync(statuses.any { it.isLive })
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        driver.sync(statuses.any { it.isLive })
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        driver.sync(isVisible && statuses.any { it.isLive })
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize((240f * density).toInt(), widthMeasureSpec),
            resolveSize((28f * density).toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val n = statuses.size
        if (n == 0 || width == 0) return
        val t = if (frameTimeMs > 0L) frameTimeMs else System.currentTimeMillis()
        val cy = height / 2f
        val pad = 12f * density
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        fun nodeX(i: Int): Float = if (n == 1) width / 2f else pad + usable * i / (n - 1).toFloat()

        if (n > 1) {
            linePaint.strokeWidth = 1.2f * density
            linePaint.color = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 170)
            canvas.drawLine(nodeX(0), cy, nodeX(n - 1), cy, linePaint)
            val doneUpto = statuses.indexOfLast { it == StepSubStatus.DONE }
            if (doneUpto > 0) {
                linePaint.color = ColorUtils.setAlphaComponent(ChatThemeColors.success(context), 200)
                canvas.drawLine(nodeX(0), cy, nodeX(min(doneUpto, n - 1)), cy, linePaint)
            }
        }

        for (i in 0 until n) {
            val status = statuses[i]
            val isActive = i == activeIndex
            val r = (if (isActive) 9f else 7.5f) * density
            val color = ModeMotion.statusColor(context, status, accent)
            if (isActive && status.isLive) {
                val pulse = 0.5f + 0.5f * sin(t / 720.0).toFloat()
                painter.fill.color = color
                painter.fill.alpha = (18 + 22 * pulse).toInt().coerceIn(0, 255)
                canvas.drawCircle(nodeX(i), cy, r + (3f + 2f * pulse) * density, painter.fill)
                painter.fill.alpha = 255
            }
            // Opaque-enough backing so the hairline does not cross the mark.
            painter.fill.color = ChatThemeColors.sheetSurfaceColor(context)
            painter.fill.alpha = 235
            canvas.drawCircle(nodeX(i), cy, r * 0.86f, painter.fill)
            painter.fill.alpha = 255
            painter.drawStatusNode(canvas, status, nodeX(i), cy, r, t, color, partner)
        }
    }
}

/**
 * A 2dp progress line. With a reported percent the filled part is exactly that percent;
 * while running without one, a single soft segment glides slowly (its pace is the only
 * per-mode cue) and implies no progress. Settled states draw a still line.
 * (Class name kept from the previous design for caller compatibility.)
 */
class ModeFlowStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private var kind = ModeMotionKind.current(context)
    private var color = kind.accent(context)
    private var partner = kind.partner(context)
    private var running = false
    private var percent: Int? = null
    private var frameTimeMs = 0L
    private var explicitMode = false
    private var shownFraction = 0f
    private var lastFrame = 0L

    private val driver = FrameDriver(this) { now ->
        frameTimeMs = now
        invalidate()
    }

    fun setMode(newKind: ModeMotionKind) {
        explicitMode = true
        kind = newKind
        partner = kind.partner(context)
        invalidate()
    }

    fun setMode(mode: ChatWorkMode) = setMode(ModeMotionKind.of(mode))

    fun bind(newKind: ModeMotionKind, stripColor: Int, isRunning: Boolean, reportedPercent: Int? = null) {
        kind = newKind
        color = stripColor
        partner = kind.partner(context)
        running = isRunning
        percent = reportedPercent?.coerceIn(0, 100)
        if (!running) shownFraction = (percent ?: 0) / 100f
        driver.sync(running)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!explicitMode) kind = ModeMotionKind.current(context)
        driver.sync(running)
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        driver.sync(isVisible && running)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize((240f * density).toInt(), widthMeasureSpec),
            resolveSize((3f * density).toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = if (frameTimeMs > 0L) frameTimeMs else System.currentTimeMillis()
        val radius = h / 2f
        paint.style = Paint.Style.FILL
        // Track.
        paint.color = ColorUtils.setAlphaComponent(color, 34)
        paint.alpha = 255
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, paint)

        val reported = percent
        if (reported != null) {
            // Glide toward the reported value; never overshoot it, never move backwards live.
            val target = reported / 100f
            if (running && GlassMotion.animationsOn(this)) {
                val now = System.currentTimeMillis()
                val dt = if (lastFrame == 0L) 16f else (now - lastFrame).coerceIn(1L, 64L).toFloat()
                lastFrame = now
                shownFraction = when {
                    shownFraction < target ->
                        min(target, shownFraction + max(0.002f, (target - shownFraction) * 0.006f * dt))
                    else -> shownFraction
                }
                if (shownFraction < target) postInvalidateOnAnimation()
            } else {
                shownFraction = target
                lastFrame = 0L
            }
            if (shownFraction > 0.001f) {
                paint.color = color
                paint.alpha = 255
                rect.set(0f, 0f, max(w * shownFraction, h), h)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
            return
        }

        if (!running) return
        // Indeterminate: one soft segment gliding back and forth. Pace/width vary by mode only.
        val (cycleMs, segmentFraction) = when (kind) {
            ModeMotionKind.ASK -> 3_600L to 0.30f
            ModeMotionKind.DEBUG -> 2_800L to 0.22f
            ModeMotionKind.CODE -> 2_400L to 0.26f
            ModeMotionKind.DEVELOP -> 3_200L to 0.34f
        }
        val p = (t % cycleMs) / cycleMs.toFloat()
        val pingPong = if (p < 0.5f) p * 2f else (1f - p) * 2f
        val eased = pingPong * pingPong * (3f - 2f * pingPong)
        val segW = w * segmentFraction
        val x = eased * (w - segW)
        // Soft edges: three nested segments with rising alpha.
        for (i in 0..2) {
            val inset = segW * 0.16f * i
            paint.color = if (i == 2) color else partner
            paint.alpha = intArrayOf(46, 96, 200)[i]
            rect.set(x + inset, 0f, x + segW - inset, h)
            if (rect.width() > 0f) canvas.drawRoundRect(rect, radius, radius, paint)
        }
        paint.alpha = 255
    }
}
