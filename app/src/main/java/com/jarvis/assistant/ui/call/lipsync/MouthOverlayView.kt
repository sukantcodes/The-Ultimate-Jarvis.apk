package com.jarvis.assistant.ui.call.lipsync

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.chat.ChatThemeColors

/**
 * Lightweight 60fps mouth lip-sync overlay positioned cleanly inside the pet circle/card.
 *
 * Upgraded from the Muse pack skeleton:
 * - Zero allocations in [onDraw] (reuses Path, Paints, RectF)
 * - Exact quadratic-bezier lip curve driven by continuous `open`, `width`, `round`
 * - Subtle teeth (`fv`/`sz`) and tongue (`th`) cues matching `animation-spec.json`
 * - Theme-synchronized dynamic colors (zero static hex codes; crisp in light & dark themes)
 * - Smoothly fades out when silent/idle so Sukant's pet video face stays completely clean
 */
class MouthOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var open = Viseme.SILENCE.open
    private var mouthWidth = Viseme.SILENCE.width
    private var round = Viseme.SILENCE.round
    private var teeth = 0f
    private var tongue = 0f
    private var activeAlpha = 0f

    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val teethPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tonguePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val mouthPath = Path()
    private val detailRect = RectF()
    private val density = resources.displayMetrics.density

    init {
        refreshTheme()
    }

    fun refreshTheme() {
        val accent = ChatThemeColors.accent(context)
        val primary = ChatThemeColors.textPrimary(context)
        val onAccent = ChatThemeColors.onColor(accent)
        val isLight = ChatThemeColors.isLight(context)
        val interior = ColorUtils.blendARGB(primary, accent, if (isLight) 0.18f else 0.35f)
        mouthPaint.color = interior
        rimPaint.color = ColorUtils.setAlphaComponent(accent, 190)
        rimPaint.strokeWidth = 1.6f * density
        teethPaint.color = ColorUtils.setAlphaComponent(onAccent, 220)
        tonguePaint.color = ColorUtils.setAlphaComponent(ChatThemeColors.error(context), 185)
        invalidate()
    }

    fun setMouth(
        open: Float,
        width: Float,
        round: Float,
        teeth: Float = 0f,
        tongue: Float = 0f
    ) {
        this.open = open.coerceIn(0f, 1f)
        this.mouthWidth = width.coerceIn(0f, 1f)
        this.round = round.coerceIn(0f, 1f)
        this.teeth = teeth.coerceIn(0f, 1f)
        this.tongue = tongue.coerceIn(0f, 1f)
        invalidate()
    }

    fun setActiveAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(0f, 1f)
        if (clamped == activeAlpha) return
        activeAlpha = clamped
        visibility = if (clamped <= 0.01f) INVISIBLE else VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (activeAlpha <= 0.01f || width <= 0 || height <= 0) return

        val cx = width / 2f
        val cy = height / 2f
        val baseW = width * 0.34f
        val baseH = height * 0.30f
        val w = baseW * (0.45f + 0.55f * mouthWidth) * (1f - 0.45f * round)
        val h = baseH * maxOf(0.08f, open)

        val save = canvas.save()
        // Outer mouth curve (exact quadratic bezier formula from Muse pack guide §2.3)
        mouthPath.reset()
        mouthPath.moveTo(cx - w, cy)
        mouthPath.quadTo(cx, cy + h * 1.65f, cx + w, cy)
        mouthPath.quadTo(cx, cy - h * 0.48f, cx - w, cy)
        mouthPath.close()

        val fillAlpha = (activeAlpha * 235f).toInt().coerceIn(0, 255)
        mouthPaint.alpha = fillAlpha
        rimPaint.alpha = (activeAlpha * 185f).toInt().coerceIn(0, 255)

        canvas.drawPath(mouthPath, mouthPaint)

        // Subtle inner details clipped cleanly to the mouth cavity (zero allocation)
        if (open > 0.14f && (teeth > 0.2f || tongue > 0.2f)) {
            canvas.clipPath(mouthPath)
            if (teeth > 0.2f) {
                teethPaint.alpha = (activeAlpha * teeth * 210f).toInt().coerceIn(0, 255)
                detailRect.set(cx - w * 0.72f, cy - h * 0.25f, cx + w * 0.72f, cy + h * 0.22f)
                canvas.drawRoundRect(detailRect, 3f * density, 3f * density, teethPaint)
            }
            if (tongue > 0.2f) {
                tonguePaint.alpha = (activeAlpha * tongue * 195f).toInt().coerceIn(0, 255)
                detailRect.set(cx - w * 0.5f, cy + h * 0.22f, cx + w * 0.5f, cy + h * 1.35f)
                canvas.drawOval(detailRect, tonguePaint)
            }
        }
        canvas.restoreToCount(save)
        canvas.drawPath(mouthPath, rimPaint)
    }
}
