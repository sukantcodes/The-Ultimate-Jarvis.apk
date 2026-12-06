package com.jarvis.assistant.ui.owner

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.owner.OwnerPalette
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private fun View.dp(v: Float): Float = v * resources.displayMetrics.density

private fun View.themeColor(attr: Int, fallback: Int): Int {
    val tv = TypedValue()
    return if (context.theme.resolveAttribute(attr, tv, true)) tv.data else fallback
}

private fun niceMax(value: Int): Int {
    if (value <= 4) return 4
    val step = when {
        value <= 10 -> 2
        value <= 50 -> 10
        value <= 200 -> 50
        value <= 1000 -> 200
        else -> 1000
    }
    return ((value + step - 1) / step) * step
}

/**
 * Interactive cubic-spline trend line chart with gradient fills, animated sweep reveal,
 * series toggle support, and touch-scrubbing floating inspection tooltip.
 */
class TrendChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Series(val name: String, val color: Int, val values: List<Int>)

    private var labels: List<String> = emptyList()
    private var series: List<Series> = emptyList()
    private val hiddenSeries = mutableSetOf<String>()
    private var revealProgress = 1f
    private var revealAnim: ValueAnimator? = null
    private var selectedIndex: Int = -1

    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1f) }
    private val crosshair = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1.2f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(10f)
        typeface = JarvisFonts.mono
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val tooltipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tooltipBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val tooltipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(10.5f)
        typeface = JarvisFonts.monoBold
    }
    private val tooltipRect = RectF()
    private val linePath = Path()
    private val fillPath = Path()

    private var chartLeft = 0f
    private var chartRight = 0f
    private var chartTop = 0f
    private var chartBottom = 0f

    fun setData(newLabels: List<String>, newSeries: List<Series>) {
        labels = newLabels
        series = newSeries
        selectedIndex = -1
        revealAnim?.cancel()
        revealProgress = 0f
        revealAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620L
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                revealProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        invalidate()
    }

    fun setSeriesVisible(name: String, visible: Boolean) {
        if (visible) hiddenSeries.remove(name) else hiddenSeries.add(name)
        invalidate()
    }

    fun isSeriesVisible(name: String): Boolean = name !in hiddenSeries

    override fun onDetachedFromWindow() {
        revealAnim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), dp(224f).toInt())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val n = labels.size
        if (n == 0 || chartRight <= chartLeft) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val norm = ((event.x - chartLeft) / (chartRight - chartLeft)).coerceIn(0f, 1f)
                selectedIndex = if (n == 1) 0 else (norm * (n - 1)).roundToInt().coerceIn(0, n - 1)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val n = labels.size
        val activeSeries = series.filter { it.name !in hiddenSeries }
        val primaryInk = themeColor(R.attr.themeTextPrimary, ThemeManager.getThemeAccentColor())
        val mutedInk = themeColor(R.attr.themeTextMuted, ColorUtils.setAlphaComponent(primaryInk, 140))
        val accent = ThemeManager.getThemeAccentColor()

        if (n == 0 || activeSeries.isEmpty()) {
            text.color = mutedInk
            text.textAlign = Paint.Align.CENTER
            canvas.drawText("No active trend series selected", width / 2f, height / 2f, text)
            text.textAlign = Paint.Align.LEFT
            return
        }

        val yMax = niceMax(activeSeries.maxOfOrNull { it.values.maxOrNull() ?: 0 } ?: 0)
        chartLeft = dp(34f)
        chartRight = width - dp(12f)
        chartTop = dp(18f)
        chartBottom = height - dp(26f)
        val w = chartRight - chartLeft
        val h = chartBottom - chartTop

        fun x(i: Int) = if (n == 1) (chartLeft + chartRight) / 2f else chartLeft + w * i / (n - 1f)
        fun y(v: Int) = chartBottom - h * (v / yMax.toFloat())

        grid.color = ColorUtils.setAlphaComponent(mutedInk, 45)
        text.color = mutedInk
        listOf(0, yMax / 2, yMax).forEach { tick ->
            val ty = y(tick)
            canvas.drawLine(chartLeft, ty, chartRight, ty, grid)
            canvas.drawText(tick.toString(), dp(4f), ty + dp(3.5f), text)
        }

        canvas.save()
        canvas.clipRect(0f, 0f, chartLeft + w * revealProgress + dp(16f), height.toFloat())

        activeSeries.forEach { s ->
            if (s.values.size < n) return@forEach
            linePath.reset()
            fillPath.reset()
            for (i in 0 until n) {
                val px = x(i)
                val py = y(s.values[i])
                if (i == 0) {
                    linePath.moveTo(px, py)
                    fillPath.moveTo(px, chartBottom)
                    fillPath.lineTo(px, py)
                } else {
                    val prevX = x(i - 1)
                    val prevY = y(s.values[i - 1])
                    val midX = (prevX + px) * 0.5f
                    linePath.cubicTo(midX, prevY, midX, py, px, py)
                    fillPath.cubicTo(midX, prevY, midX, py, px, py)
                }
            }
            if (n > 1) {
                fillPath.lineTo(x(n - 1), chartBottom)
                fillPath.close()
                fill.shader = LinearGradient(
                    0f, chartTop, 0f, chartBottom,
                    ColorUtils.setAlphaComponent(s.color, 64),
                    ColorUtils.setAlphaComponent(s.color, 4),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(fillPath, fill)
                fill.shader = null
            }

            line.color = s.color
            canvas.drawPath(linePath, line)

            dot.color = s.color
            val lastIdx = n - 1
            for (i in 0 until n) {
                if (n <= 10 || i == lastIdx) {
                    val px = x(i)
                    val py = y(s.values[i])
                    if (i == lastIdx) {
                        halo.color = ColorUtils.setAlphaComponent(s.color, 72)
                        canvas.drawCircle(px, py, dp(7f), halo)
                    }
                    canvas.drawCircle(px, py, dp(2.8f), dot)
                }
            }
        }
        canvas.restore()

        val firstLabel = labels.first().takeLast(5)
        val midLabel = labels[n / 2].takeLast(5)
        val lastLabel = labels.last().takeLast(5)
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(firstLabel, chartLeft, height - dp(6f), text)
        if (n >= 5) {
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(midLabel, (chartLeft + chartRight) / 2f, height - dp(6f), text)
        }
        text.textAlign = Paint.Align.RIGHT
        canvas.drawText(lastLabel, chartRight, height - dp(6f), text)
        text.textAlign = Paint.Align.LEFT

        // Interactive scrubbing overlay
        if (selectedIndex in 0 until n) {
            val sx = x(selectedIndex)
            crosshair.color = ColorUtils.setAlphaComponent(accent, 190)
            canvas.drawLine(sx, chartTop, sx, chartBottom, crosshair)

            activeSeries.forEach { s ->
                if (selectedIndex < s.values.size) {
                    val sy = y(s.values[selectedIndex])
                    halo.color = ColorUtils.setAlphaComponent(s.color, 95)
                    canvas.drawCircle(sx, sy, dp(8.5f), halo)
                    dot.color = primaryInk
                    canvas.drawCircle(sx, sy, dp(4f), dot)
                    dot.color = s.color
                    canvas.drawCircle(sx, sy, dp(2.6f), dot)
                }
            }

            drawTooltip(canvas, sx, selectedIndex, activeSeries, primaryInk, accent)
        }
    }

    private fun drawTooltip(
        canvas: Canvas,
        sx: Float,
        idx: Int,
        activeSeries: List<Series>,
        primaryInk: Int,
        accent: Int
    ) {
        val header = labels[idx]
        val rows = activeSeries.mapNotNull { s ->
            s.values.getOrNull(idx)?.let { v -> "${s.name.take(9)}: $v" to s.color }
        }
        val lineH = dp(15f)
        val pad = dp(9f)
        var maxTextW = tooltipText.measureText(header)
        rows.forEach { (txt, _) ->
            maxTextW = max(maxTextW, tooltipText.measureText(txt) + dp(12f))
        }
        val boxW = maxTextW + pad * 2
        val boxH = (1 + rows.size) * lineH + pad * 1.4f

        val leftX = if (sx + boxW + dp(12f) <= chartRight) sx + dp(10f) else (sx - boxW - dp(10f)).coerceAtLeast(chartLeft)
        val topY = chartTop
        tooltipRect.set(leftX, topY, leftX + boxW, topY + boxH)

        val isLight = ThemeManager.isCurrentThemeLight()
        val baseCard = themeColor(R.attr.themeBg, if (isLight) android.graphics.Color.WHITE else android.graphics.Color.rgb(12, 18, 34))
        tooltipBg.color = ColorUtils.setAlphaComponent(baseCard, if (isLight) 242 else 230)
        tooltipBorder.color = ColorUtils.setAlphaComponent(accent, 180)
        canvas.drawRoundRect(tooltipRect, dp(10f), dp(10f), tooltipBg)
        canvas.drawRoundRect(tooltipRect, dp(10f), dp(10f), tooltipBorder)

        tooltipText.color = accent
        canvas.drawText(header, leftX + pad, topY + pad + dp(6f), tooltipText)

        rows.forEachIndexed { rIdx, (txt, c) ->
            val cy = topY + pad + (rIdx + 1) * lineH + dp(4f)
            dot.color = c
            canvas.drawCircle(leftX + pad + dp(3f), cy - dp(3.5f), dp(3f), dot)
            tooltipText.color = primaryInk
            canvas.drawText(txt, leftX + pad + dp(10f), cy, tooltipText)
        }
    }
}

/**
 * Animated horizontal breakdown bar view with percentage shares and tap highlight.
 */
class DistributionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var items: List<Pair<String, Int>> = emptyList()
    private var colors: IntArray = OwnerPalette.CYCLE
    private var animProgress = 1f
    private var animator: ValueAnimator? = null
    private var highlightedRow = -1

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12.5f)
        typeface = JarvisFonts.medium
    }
    private val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(11.5f)
        typeface = JarvisFonts.monoBold
        textAlign = Paint.Align.RIGHT
    }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val rowH = dp(32f)

    fun setData(data: List<Pair<String, Int>>, palette: IntArray = OwnerPalette.CYCLE) {
        items = data.take(8)
        colors = palette
        highlightedRow = -1
        animator?.cancel()
        animProgress = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 560L
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                animProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        requestLayout()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (items.isEmpty()) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val idx = (event.y / rowH).toInt()
            highlightedRow = if (idx in items.indices && highlightedRow != idx) idx else -1
            invalidate()
        }
        return true
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val h = max(dp(36f), items.size * rowH + dp(6f))
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val primaryInk = themeColor(R.attr.themeTextPrimary, ThemeManager.getThemeAccentColor())
        val mutedInk = themeColor(R.attr.themeTextMuted, ColorUtils.setAlphaComponent(primaryInk, 130))
        val totalSum = items.sumOf { it.second }.coerceAtLeast(1)
        val max = (items.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
        val barH = dp(7.5f)

        items.forEachIndexed { idx, (label, count) ->
            val yTop = idx * rowH
            val isFocus = highlightedRow == idx
            labelPaint.color = primaryInk
            labelPaint.typeface = if (isFocus) JarvisFonts.bold else JarvisFonts.medium
            countPaint.color = if (isFocus) colors[idx % colors.size] else mutedInk

            val pct = ((count.toFloat() / totalSum) * 100f).roundToInt()
            val countLabel = "$count ($pct%)"
            val countW = countPaint.measureText(countLabel)
            val availLabelW = (width - countW - dp(16f)).coerceAtLeast(dp(60f))
            val trimmed = trimLabel(label, labelPaint, availLabelW)

            canvas.drawText(trimmed, 0f, yTop + dp(14f), labelPaint)
            canvas.drawText(countLabel, width.toFloat(), yTop + dp(14f), countPaint)

            val trackTop = yTop + dp(20f)
            rect.set(0f, trackTop, width.toFloat(), trackTop + barH)
            track.color = ColorUtils.setAlphaComponent(mutedInk, 38)
            canvas.drawRoundRect(rect, barH / 2f, barH / 2f, track)

            val frac = min(1f, count.toFloat() / max) * animProgress
            val barW = max(barH, width * frac)
            val baseTone = colors[idx % colors.size]
            val endTone = ColorUtils.blendARGB(baseTone, primaryInk, 0.25f)
            bar.shader = LinearGradient(0f, trackTop, barW, trackTop, baseTone, endTone, Shader.TileMode.CLAMP)
            rect.set(0f, trackTop, barW, trackTop + barH)
            canvas.drawRoundRect(rect, barH / 2f, barH / 2f, bar)
            bar.shader = null
        }
    }

    private fun trimLabel(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }
}
