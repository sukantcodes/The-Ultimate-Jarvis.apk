package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Premium mic-tap ripple: soft expanding rings + a breathing glow
 * centred on the mic key, drawn on a transparent overlay above the
 * composer. On tap, two staggered rings bloom outward; while
 * listening, a gentle ring pulse keeps breathing and swells with the
 * voice level; while polishing, the rings draw back in. Never
 * clickable, never blocks the chat.
 */
class MicRippleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var centreX = 0f
    private var centreY = 0f
    private var accent: Int = 0xFF6C8CFF.toInt()
    private var startedAt = 0L
    private var running = false
    private var polishing = false
    private var level = 0f          // smoothed voice level 0..1
    private var levelTarget = 0f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }

    /** Centre the ripple on [anchor]'s centre (in this view's coords). */
    fun centreOn(anchor: View) {
        val mine = IntArray(2); getLocationOnScreen(mine)
        val theirs = IntArray(2); anchor.getLocationOnScreen(theirs)
        centreX = (theirs[0] - mine[0] + anchor.width / 2f)
        centreY = (theirs[1] - mine[1] + anchor.height / 2f)
    }

    fun setAccent(color: Int) {
        accent = color
    }

    fun start() {
        polishing = false
        level = 0f; levelTarget = 0f
        startedAt = System.currentTimeMillis()
        running = true
        visibility = VISIBLE
        invalidate()
    }

    /** Voice level from the recogniser RMS, roughly -2..10 dB. */
    fun updateRms(rmsdB: Float) {
        levelTarget = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
    }

    fun setPolishing() {
        polishing = true
        levelTarget = 0f
        invalidate()
    }

    fun stop() {
        running = false
        polishing = false
        visibility = INVISIBLE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!running) return
        val d = resources.displayMetrics.density
        val now = System.currentTimeMillis()
        val elapsed = (now - startedAt).toFloat()
        level += (levelTarget - level) * 0.18f
        levelTarget *= 0.94f

        val baseR = 22f * d
        // Breathing glow behind the mic disc, swells with the voice.
        val breathe = 0.5f + 0.5f * kotlin.math.sin(elapsed / 620f).toFloat()
        val glowR = baseR * (1.35f + 0.35f * breathe + 0.9f * level)
        glowPaint.color = accent
        glowPaint.alpha = (26 + 30 * breathe + 70 * level).toInt().coerceIn(0, 140)
        canvas.drawCircle(centreX, centreY, glowR, glowPaint)

        // Tap bloom: two staggered rings in the first ~900ms.
        for (i in 0..1) {
            val t = ((elapsed - i * 180f) / 760f).coerceIn(0f, 1f)
            if (t > 0f && t < 1f) {
                val eased = 1f - (1f - t) * (1f - t)
                ringPaint.color = accent
                ringPaint.strokeWidth = (2.2f - 1.4f * t) * d
                ringPaint.alpha = (150 * (1f - t)).toInt()
                canvas.drawCircle(centreX, centreY, baseR + eased * 74f * d, ringPaint)
            }
        }

        // Listening pulse: one slow ring that keeps travelling out,
        // faster and wider the louder the voice. Polishing draws in.
        val cycle = if (polishing) 900f else 1900f - 700f * level
        val phase = (elapsed % cycle) / cycle
        val travel = if (polishing) 1f - phase else phase
        val pulseR = baseR + travel * (46f + 44f * level) * d
        ringPaint.color = accent
        ringPaint.strokeWidth = 1.6f * d
        ringPaint.alpha = (max(0f, min(1f, 1f - travel)) * (70 + 90 * level)).toInt()
        canvas.drawCircle(centreX, centreY, pulseR, ringPaint)

        postInvalidateOnAnimation()
    }
}
