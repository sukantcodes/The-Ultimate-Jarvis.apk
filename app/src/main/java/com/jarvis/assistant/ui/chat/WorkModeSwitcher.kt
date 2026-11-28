package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.ChatWorkMode
import kotlin.math.abs
import kotlin.math.min

/**
 * The glass mode selector in the ChatBox composer: Ask, Debug, Code, Develop.
 *
 * Four round glass segments sit in one glossy track. The chosen mode is a glowing pill that glides to its place with a
 * soft overshoot, squashes under the finger, and opens up to show its name while the others fold back to an icon.
 * Every colour comes from the active theme. The visible track is 30dp tall; the touch area is 44dp.
 */
class WorkModeSwitcher @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onModeSelected: ((ChatWorkMode) -> Unit)? = null

    private val modes = ChatWorkMode.values()
    private val density = resources.displayMetrics.density
    private val scaledText = resources.displayMetrics.scaledDensity

    private val trackH = 30f * density
    private val collapsedW = 34f * density
    private val gap = 3f * density
    private val glyph = 13f * density
    private val edgePad = 5f * density

    private var selected = ChatWorkMode.DEFAULT.ordinal
    /** The pill's position as a fractional index; animates between segments. */
    private var position = selected.toFloat()
    private var press = 0f
    private var pressedIndex = -1
    private var lastTouchX = -1f

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        textSize = 10f * scaledText
        letterSpacing = 0.07f
    }
    private val glyphText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        textAlign = Paint.Align.CENTER
        textSize = glyph * 1.15f
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelWidths = FloatArray(modes.size) { labelPaint.measureText(modes[it].label.uppercase()) }

    private val rect = RectF()
    private val innerRect = RectF()
    private val pill = RectF()
    private val segA = RectF()
    private val segB = RectF()
    private val segDraw = RectF()
    private val glossRect = RectF()
    private val trackGlowRect = RectF()
    private val path = Path()
    private var anim: ValueAnimator? = null
    private var pressAnim: ValueAnimator? = null

    private val shaderMatrix = android.graphics.Matrix()
    private var cachedTrackTop = Float.NaN
    private var cachedTrackBottom = Float.NaN
    private var cachedLight = false
    private var cachedTextPrimary = 0
    private var trackShader: LinearGradient? = null
    private var pillGradientTop: LinearGradient? = null
    private var cachedPillColor = 0
    private var glossTopShader: LinearGradient? = null
    private var glossBotShader: LinearGradient? = null

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateDescription()
    }

    fun refreshTheme() {
        trackShader = null
        pillGradientTop = null
        invalidate()
    }

    fun setMode(mode: ChatWorkMode, animate: Boolean) {
        val target = mode.ordinal
        selected = target
        updateDescription()
        anim?.cancel()
        if (!animate || !GlassMotion.animationsOn(this)) {
            position = target.toFloat()
            invalidate()
            return
        }
        val from = position
        anim = ValueAnimator.ofFloat(from, target.toFloat()).apply {
            duration = (260 + 90 * abs(target - from)).toLong().coerceAtMost(560L)
            interpolator = OvershootInterpolator(1.05f)
            addUpdateListener { position = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun updateDescription() {
        contentDescription = "Chat mode: ${modes[selected].label}. Double tap to change."
    }

    // ---- geometry -------------------------------------------------------------------------------------------

    /** How open each segment is: 1 under the pill, 0 when it is a plain icon (clamped so outer overshoot never shrinks ends). */
    private fun openness(i: Int): Float {
        val clamped = position.coerceIn(0f, (modes.size - 1).toFloat())
        return 1f - min(1f, abs(clamped - i))
    }

    private fun segmentWidth(i: Int): Float = collapsedW + (labelWidths[i] + 6f * density) * openness(i)

    private fun totalWidth(): Float = modes.indices.sumOf { segmentWidth(it).toDouble() }.toFloat() + gap * (modes.size - 1)

    private fun maxWidth(): Float {
        val widest = labelWidths.maxOrNull()!! + 6f * density
        return collapsedW * modes.size + widest + gap * (modes.size - 1) + edgePad * 2f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (maxWidth() + 2f * density).toInt()
        val h = (44f * density).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    private fun segmentRect(i: Int, startX: Float, top: Float, out: RectF): RectF {
        var x = startX
        for (k in 0 until i) x += segmentWidth(k) + gap
        out.set(x, top, x + segmentWidth(i), top + trackH)
        return out
    }

    // ---- colour ---------------------------------------------------------------------------------------------

    private fun modeColor(mode: ChatWorkMode): Int = when (mode) {
        ChatWorkMode.ASK -> ChatThemeColors.success(context)
        ChatWorkMode.DEBUG -> ChatThemeColors.warning(context)
        ChatWorkMode.CODE -> ChatThemeColors.secondary(context)
        ChatWorkMode.DEVELOP -> ChatThemeColors.accent(context)
    }

    private fun pillColor(): Int {
        val a = position.coerceIn(0f, (modes.size - 1).toFloat())
        val lo = a.toInt()
        val hi = min(lo + 1, modes.size - 1)
        return ColorUtils.blendARGB(modeColor(modes[lo]), modeColor(modes[hi]), a - lo)
    }

    // ---- drawing --------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val light = ChatThemeColors.isLight(context)
        val textPrimary = ChatThemeColors.textPrimary(context)
        val textMuted = ChatThemeColors.textSecondary(context)
        val borderColor = ChatThemeColors.cardBorder(context)

        val top = (height - trackH) / 2f
        val total = totalWidth()
        val startX = (width - total - edgePad).coerceAtLeast(edgePad)

        // Glass track (padded cleanly inside view bounds so outer stroke and glow never clip).
        rect.set(
            (startX - 3f * density).coerceAtLeast(1f * density),
            top - 2f * density,
            (startX + total + 3f * density).coerceAtMost(width - 1f * density),
            top + trackH + 2f * density
        )
        if (trackShader == null || cachedLight != light || cachedTextPrimary != textPrimary ||
            cachedTrackTop != rect.top || cachedTrackBottom != rect.bottom
        ) {
            cachedLight = light
            cachedTextPrimary = textPrimary
            cachedTrackTop = rect.top
            cachedTrackBottom = rect.bottom
            val trackTop = if (light) ColorUtils.setAlphaComponent(Color.WHITE, 170) else ColorUtils.setAlphaComponent(textPrimary, 46)
            val trackBot = if (light) ColorUtils.setAlphaComponent(Color.WHITE, 95) else ColorUtils.setAlphaComponent(textPrimary, 16)
            trackShader = LinearGradient(0f, rect.top, 0f, rect.bottom, trackTop, trackBot, Shader.TileMode.CLAMP)
        }
        fill.shader = trackShader
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, fill)
        fill.shader = null

        stroke.strokeWidth = 1f * density
        stroke.shader = null
        stroke.color = if (light) ColorUtils.setAlphaComponent(borderColor, 210) else ColorUtils.setAlphaComponent(textPrimary, 115)
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, stroke)
        stroke.color = ColorUtils.setAlphaComponent(modeColor(ChatWorkMode.DEFAULT), 0x36)
        innerRect.set(rect)
        innerRect.inset(1.2f * density, 1.2f * density)
        canvas.drawRoundRect(innerRect, innerRect.height() / 2f, innerRect.height() / 2f, stroke)

        // The pill: spans the segment under it, stretching across neighbours cleanly without outer-edge overshoot distortion.
        val clampedPos = position.coerceIn(0f, (modes.size - 1).toFloat())
        val overshootDx = (position - clampedPos) * 5f * density
        val lo = clampedPos.toInt().coerceIn(0, modes.size - 1)
        val hi = min(lo + 1, modes.size - 1)
        val frac = (clampedPos - lo).coerceIn(0f, 1f)
        segmentRect(lo, startX, top, segA)
        segmentRect(hi, startX, top, segB)
        pill.set(segA.left + (segB.left - segA.left) * frac + overshootDx, top, segA.right + (segB.right - segA.right) * frac + overshootDx, top + trackH)
        val squashX = 1f + 0.05f * press
        val squashY = 1f - 0.10f * press
        val cx = pill.centerX(); val cy = pill.centerY()
        val pw = pill.width() * squashX; val ph = pill.height() * squashY
        pill.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f)

        val color = pillColor()
        for (i in 3 downTo 1) {
            glow.color = ColorUtils.setAlphaComponent(color, 14 + (3 - i) * 6)
            val g = i * 2.0f * density
            trackGlowRect.set(pill.left - g, pill.top - g * 0.5f, pill.right + g, pill.bottom + g * 0.7f)
            canvas.drawRoundRect(trackGlowRect, ph / 2f + g, ph / 2f + g, glow)
        }
        if (pillGradientTop == null || cachedPillColor != color) {
            cachedPillColor = color
            pillGradientTop = LinearGradient(
                0f, 0f, 1f, 1f,
                ColorUtils.blendARGB(color, Color.WHITE, 0.24f),
                ColorUtils.blendARGB(color, Color.BLACK, 0.16f),
                Shader.TileMode.CLAMP
            )
        }
        shaderMatrix.setScale(maxOf(pw, 1f), maxOf(ph, 1f))
        shaderMatrix.postTranslate(pill.left, pill.top)
        pillGradientTop?.setLocalMatrix(shaderMatrix)
        fill.shader = pillGradientTop
        canvas.drawRoundRect(pill, ph / 2f, ph / 2f, fill)

        // Cached gloss overlays scaled with Matrix (zero per-frame gradient allocations).
        if (glossTopShader == null) {
            glossTopShader = LinearGradient(0f, 0f, 0f, 1f, ColorUtils.setAlphaComponent(Color.WHITE, 153), ColorUtils.setAlphaComponent(Color.WHITE, 0), Shader.TileMode.CLAMP)
            glossBotShader = LinearGradient(0f, 0f, 0f, 1f, ColorUtils.setAlphaComponent(Color.WHITE, 0), ColorUtils.setAlphaComponent(Color.WHITE, 48), Shader.TileMode.CLAMP)
        }
        glossRect.set(pill.left + 2.5f * density, pill.top + 1.5f * density, pill.right - 2.5f * density, cy)
        shaderMatrix.setScale(1f, maxOf(glossRect.height(), 1f))
        shaderMatrix.postTranslate(0f, glossRect.top)
        glossTopShader?.setLocalMatrix(shaderMatrix)
        fill.shader = glossTopShader
        canvas.drawRoundRect(glossRect, glossRect.height() / 2f, glossRect.height() / 2f, fill)

        shaderMatrix.setScale(1f, maxOf(pill.bottom - cy, 1f))
        shaderMatrix.postTranslate(0f, cy)
        glossBotShader?.setLocalMatrix(shaderMatrix)
        fill.shader = glossBotShader
        canvas.drawRoundRect(pill, ph / 2f, ph / 2f, fill)
        fill.shader = null
        stroke.strokeWidth = 1f * density
        stroke.color = ColorUtils.setAlphaComponent(Color.WHITE, if (light) 220 else 190)
        canvas.drawRoundRect(pill, ph / 2f, ph / 2f, stroke)

        // Contrast-checked ink for the active pill icon & text, and muted theme ink for inactive segments.
        val activeInk = ChatThemeColors.onColor(color)
        for (i in modes.indices) {
            segmentRect(i, startX, top, segDraw)
            val open = openness(i)
            val ink = ColorUtils.blendARGB(ColorUtils.setAlphaComponent(textMuted, 220), activeInk, open)
            val iconCx = segDraw.left + collapsedW / 2f + (if (open > 0f) 1f * density * open else 0f)
            drawGlyph(canvas, modes[i], iconCx, segDraw.centerY(), ink)
            if (open > 0.02f) {
                labelPaint.color = ColorUtils.setAlphaComponent(activeInk, (255 * open * open).toInt())
                val textX = segDraw.left + collapsedW - 3f * density
                canvas.drawText(modes[i].label.uppercase(), textX, segDraw.centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f, labelPaint)
            }
        }
    }

    private fun drawGlyph(canvas: Canvas, mode: ChatWorkMode, cx: Float, cy: Float, ink: Int) {
        val g = glyph
        stroke.color = ink
        stroke.strokeWidth = 1.5f * density
        glyphText.color = ink
        when (mode) {
            ChatWorkMode.ASK -> {
                glyphText.textSize = g * 1.2f
                canvas.drawText("?", cx, cy - (glyphText.ascent() + glyphText.descent()) / 2f, glyphText)
            }
            ChatWorkMode.DEBUG -> {
                val bw = g * 0.46f; val bh = g * 0.62f
                canvas.drawOval(cx - bw / 2f, cy - bh * 0.35f, cx + bw / 2f, cy + bh * 0.65f, stroke)
                canvas.drawCircle(cx, cy - bh * 0.5f, g * 0.17f, stroke)
                for (k in -1..1) {
                    val y = cy + k * g * 0.2f + g * 0.08f
                    canvas.drawLine(cx - bw / 2f, y, cx - bw / 2f - g * 0.3f, y + k * g * 0.12f, stroke)
                    canvas.drawLine(cx + bw / 2f, y, cx + bw / 2f + g * 0.3f, y + k * g * 0.12f, stroke)
                }
            }
            ChatWorkMode.CODE -> {
                glyphText.textSize = g * 0.92f
                canvas.drawText("</>", cx, cy - (glyphText.ascent() + glyphText.descent()) / 2f, glyphText)
            }
            ChatWorkMode.DEVELOP -> {
                path.reset()
                path.moveTo(cx + g * 0.12f, cy - g * 0.52f)
                path.lineTo(cx - g * 0.30f, cy + g * 0.06f)
                path.lineTo(cx - g * 0.02f, cy + g * 0.06f)
                path.lineTo(cx - g * 0.14f, cy + g * 0.52f)
                path.lineTo(cx + g * 0.32f, cy - g * 0.12f)
                path.lineTo(cx + g * 0.04f, cy - g * 0.12f)
                path.close()
                fill.color = ink
                canvas.drawPath(path, fill)
            }
        }
    }

    // ---- touch ----------------------------------------------------------------------------------------------

    private fun indexAt(x: Float): Int {
        val startX = (width - totalWidth() - edgePad).coerceAtLeast(edgePad)
        var cursor = startX
        for (i in modes.indices) {
            val end = cursor + segmentWidth(i) + gap / 2f
            if (x < end) return i
            cursor = end + gap / 2f
        }
        return modes.size - 1
    }

    private fun pressTo(target: Float) {
        pressAnim?.cancel()
        if (!GlassMotion.animationsOn(this)) {
            press = 0f
            invalidate()
            return
        }
        pressAnim = ValueAnimator.ofFloat(press, target).apply {
            duration = if (target > press) 110 else 360
            interpolator = if (target > press) DecelerateInterpolator() else OvershootInterpolator(2.4f)
            addUpdateListener { press = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedIndex = indexAt(event.x)
                lastTouchX = event.x
                parent?.requestDisallowInterceptTouchEvent(true)
                pressTo(1f)
                return true
            }
            MotionEvent.ACTION_UP -> {
                pressTo(0f)
                val up = indexAt(event.x)
                if (up == pressedIndex) { lastTouchX = event.x; performClick() }
                pressedIndex = -1
                return true
            }
            MotionEvent.ACTION_CANCEL -> { pressTo(0f); pressedIndex = -1; return true }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        val target = if (lastTouchX >= 0f) indexAt(lastTouchX) else (selected + 1) % modes.size
        lastTouchX = -1f
        super.performClick()
        if (target != selected) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            setMode(modes[target], animate = true)
            onModeSelected?.invoke(modes[target])
        }
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, "Switch to the next mode"))
    }

    override fun onDetachedFromWindow() {
        anim?.cancel(); pressAnim?.cancel()
        super.onDetachedFromWindow()
    }
}
