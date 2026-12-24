package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.ChatWorkMode
import kotlin.math.abs
import kotlin.math.min

/**
 * The mode selector in the ChatBox composer: Ask, Debug, Code, Develop.
 *
 * Four segments sit on one flat hairline track. The chosen mode is a solid key that glides to its place on a
 * spring, presses flat under the finger, and opens up to show its name while the others fold back to their glyph.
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

    // D102: Scale pill height slightly with fontScale so 2x system font never clips labels.
    private val fontScale = (scaledText / density).coerceIn(1f, 2f)
    private val trackH = (30f * (0.85f + 0.15f * fontScale)) * density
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
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelWidths = FloatArray(modes.size) { labelPaint.measureText(modes[it].label.uppercase()) }

    private val rect = RectF()
    private val pill = RectF()
    private val segA = RectF()
    private val segB = RectF()
    private val segDraw = RectF()
    private val path = Path()
    private var anim: ValueAnimator? = null
    private var pressAnim: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateDescription()
    }

    fun refreshTheme() {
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
            duration = (240 + 80 * abs(target - from)).toLong().coerceAtMost(520L)
            // A crisp, barely-there settle: enough bounce to feel physical, not enough to look elastic.
            interpolator = PathInterpolator(0.34f, 1.28f, 0.5f, 1f)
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

        // A flat hairline track: a faint fill and a single 1dp stroke. No gloss, no inner shimmer.
        rect.set(
            (startX - 3f * density).coerceAtLeast(1f * density),
            top - 2f * density,
            (startX + total + 3f * density).coerceAtMost(width - 1f * density),
            top + trackH + 2f * density
        )
        fill.color = if (light) ColorUtils.setAlphaComponent(Color.WHITE, 70) else ColorUtils.setAlphaComponent(textPrimary, 12)
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, fill)
        stroke.strokeWidth = 1f * density
        stroke.color = if (light) ColorUtils.setAlphaComponent(borderColor, 150) else ColorUtils.setAlphaComponent(textPrimary, 64)
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, stroke)

        // The chosen key: a solid flat lozenge in the mode's own colour, with a single clear rim.
        val clampedPos = position.coerceIn(0f, (modes.size - 1).toFloat())
        val overshootDx = (position - clampedPos) * 4f * density
        val lo = clampedPos.toInt().coerceIn(0, modes.size - 1)
        val hi = min(lo + 1, modes.size - 1)
        val frac = (clampedPos - lo).coerceIn(0f, 1f)
        segmentRect(lo, startX, top, segA)
        segmentRect(hi, startX, top, segB)
        pill.set(segA.left + (segB.left - segA.left) * frac + overshootDx, top, segA.right + (segB.right - segA.right) * frac + overshootDx, top + trackH)
        val squashX = 1f + 0.06f * press
        val squashY = 1f - 0.12f * press
        val cx = pill.centerX(); val cy = pill.centerY()
        val pw = pill.width() * squashX; val ph = pill.height() * squashY
        pill.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f)

        val color = pillColor()
        fill.color = color
        canvas.drawRoundRect(pill, ph / 2f, ph / 2f, fill)
        stroke.strokeWidth = 1f * density
        stroke.color = ColorUtils.setAlphaComponent(Color.WHITE, if (light) 90 else 60)
        canvas.drawRoundRect(pill, ph / 2f, ph / 2f, stroke)

        // Contrast-checked ink for the active key glyph and text, muted theme ink for the rest.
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
        when (mode) {
            ChatWorkMode.ASK -> {
                // A speech bubble: rounded rect with a small tail.
                val w = g * 0.86f
                val h = g * 0.66f
                path.reset()
                path.addRoundRect(cx - w / 2f, cy - h / 2f - g * 0.04f, cx + w / 2f, cy + h / 2f - g * 0.04f, g * 0.22f, g * 0.22f, Path.Direction.CW)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(cx - w * 0.16f, cy + h / 2f - g * 0.04f)
                path.lineTo(cx - w * 0.16f, cy + h / 2f + g * 0.2f)
                path.lineTo(cx + w * 0.04f, cy + h / 2f - g * 0.04f)
                path.close()
                canvas.drawPath(path, stroke)
            }
            ChatWorkMode.DEBUG -> {
                // A bug: oval body, dome, antennae and six legs.
                val bw = g * 0.44f; val bh = g * 0.6f
                canvas.drawOval(cx - bw / 2f, cy - bh * 0.3f, cx + bw / 2f, cy + bh * 0.62f, stroke)
                canvas.drawCircle(cx, cy - bh * 0.48f, g * 0.16f, stroke)
                canvas.drawLine(cx, cy - bh * 0.62f, cx - g * 0.14f, cy - bh * 0.82f, stroke)
                canvas.drawLine(cx, cy - bh * 0.62f, cx + g * 0.14f, cy - bh * 0.82f, stroke)
                for (k in -1..1) {
                    val y = cy + k * g * 0.18f + g * 0.06f
                    canvas.drawLine(cx - bw / 2f, y, cx - bw / 2f - g * 0.28f, y + k * g * 0.1f, stroke)
                    canvas.drawLine(cx + bw / 2f, y, cx + bw / 2f + g * 0.28f, y + k * g * 0.1f, stroke)
                }
            }
            ChatWorkMode.CODE -> {
                // Angle brackets drawn as strokes, with a slash between them.
                val w = g * 0.34f
                val h = g * 0.30f
                canvas.drawLine(cx - g * 0.5f, cy - h, cx - g * 0.5f - w, cy, stroke)
                canvas.drawLine(cx - g * 0.5f - w, cy, cx - g * 0.5f, cy + h, stroke)
                canvas.drawLine(cx + g * 0.5f, cy - h, cx + g * 0.5f + w, cy, stroke)
                canvas.drawLine(cx + g * 0.5f + w, cy, cx + g * 0.5f, cy + h, stroke)
                canvas.drawLine(cx - g * 0.16f, cy + h, cx + g * 0.16f, cy - h, stroke)
            }
            ChatWorkMode.DEVELOP -> {
                // A gear: outer notched ring with a hollow hub.
                val r = g * 0.42f
                path.reset()
                for (i in 0 until 8) {
                    val a = i * (Math.PI / 4).toFloat()
                    val px = cx + kotlin.math.cos(a) * r
                    val py = cy + kotlin.math.sin(a) * r
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                canvas.drawPath(path, stroke)
                canvas.drawCircle(cx, cy, r * 0.42f, stroke)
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
