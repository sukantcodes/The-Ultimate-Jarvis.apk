package com.jarvis.assistant.ui.clock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.clock.ClockFormat
import com.jarvis.assistant.clock.ClockSettings
import com.jarvis.assistant.clock.ClockTimerManager
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private fun View.themeColorOr(attr: Int, fallback: Int): Int {
    val tv = TypedValue()
    return if (context.theme.resolveAttribute(attr, tv, true)) tv.data else fallback
}

/**
 * Animated futuristic analog + digital chronometer dial for the Jarvis Clock Suite.
 * Automatically honors 12h/24h ClockDisplay settings and updates continuously at 60Hz when attached.
 */
class JarvisChronometerView(context: Context) : View(context) {

    private var settings = ClockSettings()
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sweepArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.hudBold
    }
    private val secPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.monoBold
    }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.medium
    }
    private val oval = RectF()
    private var running = false

    private val frameTick = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            postOnAnimationDelayed(this, 33L)
        }
    }

    fun updateSettings(s: ClockSettings) {
        settings = s
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        postOnAnimation(frameTick)
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val targetH = min((w * 0.68f).toInt(), (246f * d).toInt()).coerceAtLeast((190f * d).toInt())
        setMeasuredDimension(w, targetH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = size * 0.43f

        val accent = ThemeManager.getThemeAccentColor(context)
        val secondary = ThemeManager.getThemeSecondaryColor(context)
        val textPrimary = themeColorOr(R.attr.themeTextPrimary, accent)
        val textMuted = themeColorOr(R.attr.themeTextSecondary, accent)

        val now = ZonedDateTime.now()
        val smoothSec = now.second + now.nano / 1_000_000_000f

        // Outer glass track ring
        ringPaint.strokeWidth = 2f * d
        ringPaint.color = ColorUtils.setAlphaComponent(accent, 42)
        canvas.drawCircle(cx, cy, radius, ringPaint)

        // 60 crystal precision ticks
        for (i in 0 until 60) {
            val major = i % 5 == 0
            val a = Math.toRadians((i * 6f - 90f).toDouble())
            val outer = radius - 5f * d
            val inner = outer - (if (major) 9f else 4.5f) * d
            tickPaint.strokeWidth = if (major) 2f * d else 1.1f * d
            tickPaint.color = if (major) {
                ColorUtils.setAlphaComponent(accent, 175)
            } else {
                ColorUtils.setAlphaComponent(textMuted, 75)
            }
            canvas.drawLine(
                (cx + inner * cos(a)).toFloat(),
                (cy + inner * sin(a)).toFloat(),
                (cx + outer * cos(a)).toFloat(),
                (cy + outer * sin(a)).toFloat(),
                tickPaint
            )
        }

        // Smooth animated second orbital sweep
        val secSweep = (smoothSec / 60f) * 360f
        val arcR = radius
        oval.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        sweepArcPaint.strokeWidth = 4.5f * d
        sweepArcPaint.shader = SweepGradient(
            cx,
            cy,
            intArrayOf(ColorUtils.setAlphaComponent(accent, 18), accent, secondary, accent),
            floatArrayOf(0f, 0.35f, 0.75f, 1f)
        )
        canvas.drawArc(oval, -90f, secSweep, false, sweepArcPaint)
        sweepArcPaint.shader = null

        val tipAngle = Math.toRadians((secSweep - 90f).toDouble())
        val tx = (cx + arcR * cos(tipAngle)).toFloat()
        val ty = (cy + arcR * sin(tipAngle)).toFloat()
        tipPaint.color = ColorUtils.setAlphaComponent(accent, 80)
        canvas.drawCircle(tx, ty, 8.5f * d, tipPaint)
        tipPaint.color = textPrimary
        canvas.drawCircle(tx, ty, 3.2f * d, tipPaint)

        // Digital core readout inside dial
        val is24 = ClockFormat.is24Hour(context, settings)
        val mainStr = now.format(DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm", Locale.getDefault()))
        val secSuffix = String.format(
            Locale.US,
            if (is24) ":%02d" else ":%02d %s",
            now.second,
            if (now.hour >= 12) "PM" else "AM"
        )
        val dateStr = now.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())) +
            " · " + ZoneId.systemDefault().id.substringAfterLast('/').replace('_', ' ')

        timePaint.color = textPrimary
        timePaint.textSize = (size * 0.19f).coerceAtMost(42f * d)
        canvas.drawText(mainStr, cx, cy - 2f * d, timePaint)

        secPaint.color = accent
        secPaint.textSize = 13f * d
        canvas.drawText(secSuffix, cx, cy + 20f * d, secPaint)

        datePaint.color = textMuted
        datePaint.textSize = 11.5f * d
        canvas.drawText(dateStr, cx, cy + 40f * d, datePaint)
    }
}

/**
 * Circular animated progress dial for the active Countdown Timer.
 */
class TimerProgressRingView(context: Context) : View(context) {

    private var remainingMs = 0L
    private var totalMs = 1L
    private var running = false
    private var label = "Focus Timer"

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.hudBold
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.hudBold
    }
    private val oval = RectF()

    fun updateState(remMs: Long, totMs: Long, isRunning: Boolean, timerLabel: String) {
        remainingMs = remMs.coerceAtLeast(0L)
        totalMs = totMs.coerceAtLeast(1L)
        running = isRunning
        label = timerLabel
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = min((w * 0.62f).toInt(), (228f * d).toInt()).coerceAtLeast((175f * d).toInt())
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val r = size * 0.42f
        val accent = ThemeManager.getThemeAccentColor(context)
        val secondary = ThemeManager.getThemeSecondaryColor(context)
        val success = ThemeManager.getThemeSuccessColor(context)
        val primaryInk = themeColorOr(R.attr.themeTextPrimary, accent)
        val mutedInk = themeColorOr(R.attr.themeTextSecondary, accent)

        oval.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.strokeWidth = 8f * d
        trackPaint.color = ColorUtils.setAlphaComponent(accent, 34)
        canvas.drawArc(oval, -90f, 360f, false, trackPaint)

        val progress = (remainingMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
        val sweep = 360f * progress
        arcPaint.strokeWidth = 8f * d
        val activeTone = if (remainingMs == 0L) success else accent
        arcPaint.shader = SweepGradient(cx, cy, intArrayOf(activeTone, secondary, activeTone), null)
        canvas.drawArc(oval, -90f, sweep, false, arcPaint)
        arcPaint.shader = null

        if (running && sweep > 4f) {
            val a = Math.toRadians((sweep - 90f).toDouble())
            val tx = (cx + r * cos(a)).toFloat()
            val ty = (cy + r * sin(a)).toFloat()
            dotPaint.color = ColorUtils.setAlphaComponent(secondary, 95)
            canvas.drawCircle(tx, ty, 9f * d, dotPaint)
            dotPaint.color = primaryInk
            canvas.drawCircle(tx, ty, 3.5f * d, dotPaint)
        }

        timePaint.color = primaryInk
        timePaint.textSize = (size * 0.19f).coerceAtMost(40f * d)
        val labelText = ClockTimerManager.formatDuration(remainingMs)
        canvas.drawText(labelText, cx, cy + 4f * d, timePaint)

        subPaint.color = if (running) accent else mutedInk
        subPaint.textSize = 10.5f * d
        canvas.drawText(label.uppercase(Locale.US), cx, cy + 28f * d, subPaint)
    }
}
