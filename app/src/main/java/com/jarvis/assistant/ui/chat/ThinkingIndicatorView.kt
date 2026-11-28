package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.provider.Settings
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.jarvis.assistant.ui.chat.liquid.LiquidMath
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * "Replying" indicator: three liquid-glass beads that ride a travelling wave, followed by a shimmering status word
 * and elapsed seconds, e.g. `Thinking…  4s`. One canvas view, no allocation per frame.
 * Only animates while attached and visible (`isShown`), and honors the system "remove animations" setting.
 */
class ThinkingIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Epoch millis the reply started; the elapsed counter is derived from it so it survives view recycling. */
    var startTimeMs: Long = System.currentTimeMillis()

    private val density = resources.displayMetrics.density
    private var accent = ChatThemeColors.accent(context)
    private var secondary = ChatThemeColors.secondary(context)
    private var highlight = ChatThemeColors.textPrimary(context)
    private var baseText = ChatThemeColors.textSecondary(context)
    private val verbs = arrayOf("Thinking", "Reasoning", "Working it out", "Drafting", "Polishing")

    private val beadPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beadRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val beadSpec = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
        typeface = com.jarvis.assistant.util.JarvisFonts.medium
        color = baseText
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11.5f, resources.displayMetrics)
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var halo: RadialGradient? = null
    private var haloKey = 0f
    private val shimmerMatrix = Matrix()
    private var shimmer: LinearGradient? = null
    private var running = false
    private var reduced = false
    private var t0 = 0L
    private var now = 0L

    init {
        contentDescription = "JARVIS is thinking"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun refreshColors() {
        val nextAccent = ChatThemeColors.accent(context)
        val nextSecondary = ChatThemeColors.secondary(context)
        val nextHighlight = ChatThemeColors.textPrimary(context)
        val nextBase = ChatThemeColors.textSecondary(context)
        if (nextAccent != accent || nextSecondary != secondary || nextHighlight != highlight || nextBase != baseText) {
            accent = nextAccent
            secondary = nextSecondary
            highlight = nextHighlight
            baseText = nextBase
            halo = null
            shimmer = null
            textPaint.color = baseText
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
        val h = (30f * density).toInt()
        val w = (260f * density).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val t = (now - t0).toFloat().coerceAtLeast(0f)
        val cy = height / 2f
        val beadR = 4.4f * density
        val gap = 13f * density
        val x0 = 4f * density + beadR
        val trackEnd = x0 + gap * 2f + beadR

        // Soft breathing glow + periodic sonar ripple under the liquid glass beads.
        if (!reduced) {
            val hr = gap * 2.4f
            if (halo == null || haloKey != hr) {
                haloKey = hr
                halo = RadialGradient(0f, 0f, hr, intArrayOf(accent, (accent and 0x00FFFFFF)), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
                haloPaint.shader = halo
            }
            haloPaint.alpha = (255 * (0.10f + 0.11f * (0.5f + 0.5f * sin(t / 500f)))).toInt()
            canvas.save()
            canvas.translate(x0 + gap, cy)
            canvas.drawCircle(0f, 0f, hr, haloPaint)
            val rippleP = (t % 1600f) / 1600f
            ringPaint.color = secondary
            ringPaint.alpha = (95f * (1f - rippleP)).toInt().coerceIn(0, 255)
            canvas.drawCircle(0f, 0f, gap * (0.75f + 1.1f * rippleP), ringPaint)
            canvas.restore()
        }

        // Three glass beads on a travelling wave; each one is a little fuller and brighter at the top of its swing.
        val intro = if (reduced) 1f else LiquidMath.spring((t / 640f).coerceIn(0f, 1f))
        for (i in 0 until 3) {
            val wave = if (reduced) 0f else LiquidMath.beadWave(t, i)
            val r = beadR * (if (reduced) 1f else LiquidMath.beadScale(wave)) * intro
            val bx = x0 + gap * i
            val by = cy - wave * 3.4f * density
            val lift = 0.5f + 0.5f * wave
            beadPaint.color = accent
            beadPaint.alpha = (255 * (0.58f + 0.42f * lift)).toInt().coerceIn(0, 255)
            canvas.drawCircle(bx, by, r, beadPaint)
            beadRim.color = highlight
            beadRim.alpha = (255 * (0.28f + 0.30f * lift)).toInt().coerceIn(0, 255)
            canvas.drawCircle(bx, by, max(0f, r - 0.5f * density), beadRim)
            beadSpec.color = highlight
            beadSpec.alpha = (255 * (0.55f + 0.35f * lift)).toInt().coerceIn(0, 255)
            canvas.drawCircle(bx - r * 0.32f, by - r * 0.36f, r * 0.26f, beadSpec)
        }

        // Stationary mono timer badge on the right so elapsed seconds never crossfade out with the verb.
        val secs = max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L)
        val timerLabel = "${secs}s"
        val timerTw = timerPaint.measureText(timerLabel)
        val pillPadH = 7f * density
        val pillH = 19f * density
        val pillW = timerTw + pillPadH * 2f
        val x = trackEnd + 12f * density
        val intro2 = if (reduced) 1f else (t / 320f).coerceIn(0f, 1f)

        // Status verb with slot slide and cached Matrix-scaled shimmer shader (zero per-second allocations).
        val verb = "${verbs[((t / 2400f).toInt()) % verbs.size]}…"
        val phase = t % 2400f
        val wordAlpha = if (reduced) 1f else min(1f, min(phase / 260f, (2400f - phase) / 260f)).coerceIn(0f, 1f)
        val wordDrop = if (reduced) 0f else (1f - wordAlpha) * 5f * density * (if (phase < 1200f) 1f else -1f)
        val y = cy - (textPaint.ascent() + textPaint.descent()) / 2f
        val tw = textPaint.measureText(verb)
        val maxVerbWidth = (width - x - pillW - 10f * density).coerceAtLeast(32f * density)

        canvas.save()
        canvas.clipRect(x, 0f, x + maxVerbWidth, height.toFloat())
        if (!reduced && tw > 0f) {
            if (shimmer == null) {
                shimmer = LinearGradient(
                    0f, 0f, 1f, 0f,
                    intArrayOf(baseText, secondary, accent, baseText),
                    floatArrayOf(0f, 0.32f, 0.62f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            val bw = max(1f, tw * 0.55f)
            val travel = tw + bw
            val p = (t % 1750f) / 1750f
            shimmerMatrix.setScale(bw, 1f)
            shimmerMatrix.postTranslate(x - bw + travel * p, 0f)
            shimmer?.setLocalMatrix(shimmerMatrix)
            textPaint.shader = shimmer
        } else {
            textPaint.shader = null
            textPaint.color = baseText
        }
        textPaint.alpha = (255 * wordAlpha * intro2).toInt()
        canvas.drawText(verb, x, min(y, height.toFloat()) + wordDrop, textPaint)
        canvas.restore()

        val timerX = min(x + tw + 8f * density, width - pillW - 2f * density).coerceAtLeast(x + 8f * density)
        val pillTop = cy - pillH / 2f
        pillPaint.color = accent
        pillPaint.alpha = (34 * intro2).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(timerX, pillTop, timerX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillPaint)
        timerPaint.color = accent
        timerPaint.alpha = (220 * intro2).toInt().coerceIn(0, 255)
        val ty = cy - (timerPaint.ascent() + timerPaint.descent()) / 2f
        canvas.drawText(timerLabel, timerX + pillPadH, ty, timerPaint)
    }
}
