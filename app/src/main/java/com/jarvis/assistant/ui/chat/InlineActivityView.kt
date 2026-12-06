package com.jarvis.assistant.ui.chat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.NestedScrollView
import com.jarvis.assistant.R
import com.jarvis.assistant.provider.ActivityStep
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity
import com.jarvis.assistant.ui.chat.liquid.LiquidPane
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal fun themeColor(context: Context, attr: Int, fallback: Int): Int =
    ChatThemeColors.attr(context, attr, fallback)

/** "42s", "5m 11s", "1h 02m": the running time shown next to the live verb. */
fun formatElapsed(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return when {
        h > 0 -> "%dh %02dm".format(h, m)
        m > 0 -> "%dm %02ds".format(m, s)
        else -> "%ds".format(s)
    }
}

private fun density(v: View) = v.resources.displayMetrics.density

private val TAG_HEIGHT_ANIM = "inline_height_anim".hashCode()

private fun cancelHeightAnimation(view: View) {
    (view.getTag(TAG_HEIGHT_ANIM) as? Animator)?.cancel()
    view.setTag(TAG_HEIGHT_ANIM, null)
}

private fun animateHeight(view: View, from: Int, to: Int, hideAtEnd: Boolean, durationMs: Long = 240) {
    cancelHeightAnimation(view)
    if (!GlassMotion.animationsOn(view) || !view.isAttachedToWindow) {
        val lp = view.layoutParams
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
        view.layoutParams = lp
        view.alpha = 1f
        if (hideAtEnd) view.visibility = View.GONE
        return
    }
    val startFrom = if (from == 0 && view.visibility == View.VISIBLE && view.height > 0 && view.height < to) view.height else from
    val anim = ValueAnimator.ofInt(startFrom, to).apply {
        duration = durationMs
        interpolator = DecelerateInterpolator(1.3f)
        addUpdateListener { va ->
            val lp = view.layoutParams
            lp.height = va.animatedValue as Int
            view.layoutParams = lp
            if (to > 0) {
                view.alpha = (va.animatedFraction * 1.15f).coerceIn(0f, 1f)
            } else {
                view.alpha = (1f - va.animatedFraction).coerceIn(0f, 1f)
            }
        }
        addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (view.getTag(TAG_HEIGHT_ANIM) === this@apply) {
                    view.setTag(TAG_HEIGHT_ANIM, null)
                }
                if (cancelled) return
                val lp = view.layoutParams
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                view.layoutParams = lp
                view.alpha = 1f
                if (hideAtEnd) view.visibility = View.GONE
            }
        })
    }
    view.setTag(TAG_HEIGHT_ANIM, anim)
    anim.start()
}

class OrbitSpinnerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    enum class Mode { RUNNING, DONE, FAILED }

    var accent: Int = ChatThemeColors.accent(context)
        set(value) { field = value; rebuildShader(); invalidate() }
    var doneColor: Int = ChatThemeColors.success(context)
        set(value) { field = value; invalidate() }
    var failColor: Int = ChatThemeColors.error(context)
        set(value) { field = value; invalidate() }

    private var mode = Mode.RUNNING
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pulseRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val box = RectF()
    private val checkPath = Path()
    private val crossA = Path()
    private val crossB = Path()
    private val seg = Path()
    private val pathMeasure = PathMeasure()
    private val overshoot = OvershootInterpolator(2.2f)
    private var angle = 0f
    private var pulse = 0f
    private var resultT = 1f
    private var spin: ValueAnimator? = null
    private var result: ValueAnimator? = null

    fun setMode(newMode: Mode, animate: Boolean) {
        mode = newMode
        result?.cancel()
        if (newMode == Mode.RUNNING) {
            resultT = 1f
            startSpin()
        } else {
            stopSpin()
            if (animate && isShown && GlassMotion.animationsOn(this)) {
                resultT = 0f
                result = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 480L
                    interpolator = DecelerateInterpolator(1.2f)
                    addUpdateListener { resultT = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else {
                resultT = 1f
            }
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (mode == Mode.RUNNING && isShown) startSpin()
    }

    override fun onDetachedFromWindow() {
        stopSpin()
        result?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && mode == Mode.RUNNING) startSpin() else if (!isVisible) stopSpin()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown && mode == Mode.RUNNING) startSpin() else stopSpin()
    }

    private fun startSpin() {
        if (spin != null || !isAttachedToWindow || !isShown || !GlassMotion.animationsOn(this)) return
        spin = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 960L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val f = it.animatedFraction
                angle = f * 360f
                pulse = 0.5f + 0.5f * sin(2.0 * PI * f * 2.0).toFloat()
                invalidate()
            }
            start()
        }
    }

    private fun stopSpin() {
        spin?.cancel()
        spin = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (22 * density(this)).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val s = min(w, h).toFloat()
        ring.strokeWidth = s * 0.11f
        pulseRing.strokeWidth = s * 0.09f
        arc.strokeWidth = s * 0.14f
        mark.strokeWidth = s * 0.12f
        val pad = arc.strokeWidth / 2f
        box.set(pad, pad, w - pad, h - pad)
        checkPath.reset()
        checkPath.moveTo(w * 0.28f, h * 0.53f)
        checkPath.lineTo(w * 0.44f, h * 0.69f)
        checkPath.lineTo(w * 0.74f, h * 0.35f)
        crossA.reset()
        crossA.moveTo(w * 0.33f, h * 0.33f)
        crossA.lineTo(w * 0.67f, h * 0.67f)
        crossB.reset()
        crossB.moveTo(w * 0.67f, h * 0.33f)
        crossB.lineTo(w * 0.33f, h * 0.67f)
        rebuildShader()
    }

    private fun rebuildShader() {
        if (width == 0 || height == 0) return
        arc.shader = SweepGradient(width / 2f, height / 2f, intArrayOf(accent and 0x00FFFFFF, accent), floatArrayOf(0f, 0.75f))
    }

    private fun drawPartial(canvas: Canvas, path: Path, t: Float) {
        pathMeasure.setPath(path, false)
        seg.reset()
        pathMeasure.getSegment(0f, pathMeasure.length * t.coerceIn(0f, 1f), seg, true)
        canvas.drawPath(seg, mark)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        if (mode == Mode.RUNNING) {
            ring.color = accent
            ring.alpha = 46
            canvas.drawOval(box, ring)
            canvas.save()
            canvas.rotate(angle, cx, cy)
            canvas.drawArc(box, 0f, 270f, false, arc)
            canvas.restore()
            core.color = accent
            core.alpha = (150 + 105 * pulse).toInt()
            canvas.drawCircle(cx, cy, min(width, height) * 0.13f * (0.8f + 0.4f * pulse), core)
        } else {
            val tone = if (mode == Mode.DONE) doneColor else failColor
            val sc = overshoot.getInterpolation(resultT)
            if (resultT in 0.01f..0.98f) {
                pulseRing.color = tone
                pulseRing.alpha = (165f * (1f - resultT)).toInt().coerceIn(0, 255)
                val pr = (min(width, height) * 0.42f) * (1f + 0.42f * resultT)
                canvas.drawCircle(cx, cy, pr, pulseRing)
            }
            canvas.save()
            canvas.scale(sc, sc, cx, cy)
            ring.color = tone
            ring.alpha = (60 + 120 * resultT).toInt()
            canvas.drawOval(box, ring)
            mark.color = tone
            if (mode == Mode.DONE) {
                drawPartial(canvas, checkPath, resultT)
            } else {
                drawPartial(canvas, crossA, resultT)
                drawPartial(canvas, crossB, resultT)
            }
            canvas.restore()
        }
    }
}

class ShimmerTextView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : TextView(context, attrs) {
    var shimmering: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) start() else stop()
            invalidate()
        }
    var shimmerColor: Int = ChatThemeColors.accent(context)

    private val shaderMatrix = Matrix()
    private var shader: LinearGradient? = null
    private var shaderBase = 0
    private var shaderBand = 0f
    private var shaderHighlight = 0
    private var phase = 0f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shimmering && isShown) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && shimmering) start() else stop()
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !isShown || !GlassMotion.animationsOn(this)) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1700
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
        paint.shader = null
    }

    override fun onDraw(canvas: Canvas) {
        if (shimmering && width > 0) {
            val base = currentTextColor
            val band = max(width * 0.55f, 48f)
            if (shader == null || shaderBase != base || shaderBand != band || shaderHighlight != shimmerColor) {
                shader = LinearGradient(0f, 0f, band, 0f, intArrayOf(base, shimmerColor, base), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                shaderBase = base
                shaderBand = band
                shaderHighlight = shimmerColor
            }
            shaderMatrix.setTranslate(phase * (width + band) - band, 0f)
            shader?.setLocalMatrix(shaderMatrix)
            paint.shader = shader
        } else {
            paint.shader = null
        }
        super.onDraw(canvas)
    }
}

class ScanLineView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var color: Int = ChatThemeColors.accent(context)
        set(value) { field = value; shader = null; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaderMatrix = Matrix()
    private var shader: LinearGradient? = null
    private var shaderWidth = 0f
    private var phase = 0f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isShown) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) start() else stop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) start() else stop()
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !isShown || !GlassMotion.animationsOn(this)) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 0f) return
        paint.shader = null
        paint.color = color
        paint.alpha = 28
        canvas.drawRect(0f, 0f, w, height.toFloat(), paint)
        val band = w * 0.4f
        if (shader == null || shaderWidth != band) {
            shader = LinearGradient(0f, 0f, band, 0f, intArrayOf(color and 0x00FFFFFF, color, color and 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            shaderWidth = band
        }
        shaderMatrix.setTranslate(phase * (w + band) - band, 0f)
        shader?.setLocalMatrix(shaderMatrix)
        paint.shader = shader
        paint.alpha = 255
        canvas.drawRect(0f, 0f, w, height.toFloat(), paint)
    }
}

class GlowProgressBarView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var accent: Int = ChatThemeColors.accent(context)
        set(value) { field = value; invalidate() }

    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val fillMatrix = Matrix()
    private val shineMatrix = Matrix()
    private var shown = 0f
    private var sweep = 0f
    private var fillShader: LinearGradient? = null
    private var shineShader: LinearGradient? = null
    private var lastFillAccent = 0
    private var progressAnimator: ValueAnimator? = null
    private var sweepAnimator: ValueAnimator? = null

    fun resetPercent() {
        progressAnimator?.cancel()
        shown = 0f
        invalidate()
    }

    fun setPercent(percent: Int) {
        val target = maxOf(percent.coerceIn(0, 100).toFloat(), shown)
        progressAnimator?.cancel()
        if (!GlassMotion.animationsOn(this)) {
            shown = target
            invalidate()
            return
        }
        progressAnimator = ValueAnimator.ofFloat(shown, target).apply {
            duration = 460L
            interpolator = DecelerateInterpolator(1.3f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    val percentShown: Int get() = shown.toInt()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isShown) startSweep()
    }

    override fun onDetachedFromWindow() {
        sweepAnimator?.cancel()
        sweepAnimator = null
        progressAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) startSweep() else { sweepAnimator?.cancel(); sweepAnimator = null }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) startSweep() else { sweepAnimator?.cancel(); sweepAnimator = null }
    }

    private fun startSweep() {
        if (sweepAnimator != null || !isAttachedToWindow || !isShown || !GlassMotion.animationsOn(this)) return
        sweepAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { sweep = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(0, widthMeasureSpec), resolveSize((8 * density(this)).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val bar = h * 0.5f
        val top = (h - bar) / 2f
        val r = bar / 2f
        track.color = accent
        track.alpha = 36
        rect.set(0f, top, w, top + bar)
        canvas.drawRoundRect(rect, r, r, track)
        val fw = w * shown / 100f
        if (fw <= 0.5f) return
        val light = ColorUtils.blendARGB(accent, Color.WHITE, 0.48f)
        halo.color = accent
        halo.alpha = 48
        rect.set(0f, top - h * 0.18f, fw, top + bar + h * 0.18f)
        canvas.drawRoundRect(rect, r * 1.6f, r * 1.6f, halo)
        if (fillShader == null || lastFillAccent != accent) {
            fillShader = LinearGradient(0f, 0f, 1f, 0f, accent, light, Shader.TileMode.CLAMP)
            shineShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(light, 0),
                    ColorUtils.setAlphaComponent(Color.WHITE, 160),
                    ColorUtils.setAlphaComponent(light, 0)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            lastFillAccent = accent
        }
        fillMatrix.setScale(max(fw, 1f), 1f)
        fillShader?.setLocalMatrix(fillMatrix)
        fill.shader = fillShader
        rect.set(0f, top, fw, top + bar)
        canvas.drawRoundRect(rect, r, r, fill)
        canvas.save()
        canvas.clipRect(rect)
        val band = max(fw * 0.35f, 24f)
        shineMatrix.setScale(band, 1f)
        shineMatrix.postTranslate(sweep * (fw + band) - band, 0f)
        shineShader?.setLocalMatrix(shineMatrix)
        shine.shader = shineShader
        canvas.drawRoundRect(rect, r, r, shine)
        canvas.restore()
    }
}

object CodeTint {
    private val strings = Regex("\"[^\"\\n]*\"|'[^'\\n]*'")
    private val comments = Regex("(?m)(?:^|\\s)#.*$|//.*$")
    private val keywords = Regex("\\b(cd|ls|cat|grep|git|rm|mv|cp|mkdir|echo|sed|for|in|do|done|if|then|fi|else|fun|val|var|class|object|import|package|return|def|function|const|let|public|private)\\b")
    private val flags = Regex("(?<=\\s)--?[A-Za-z][\\w-]*")
    private val numbers = Regex("\\b\\d+(?:\\.\\d+)?\\b")

    fun apply(text: String, accent: Int, isLight: Boolean = false): CharSequence {
        val out = SpannableString(text)
        fun color(regex: Regex, c: Int) {
            for (m in regex.findAll(text)) out.setSpan(ForegroundColorSpan(c), m.range.first, m.range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (isLight) {
            color(numbers, Color.rgb(180, 83, 9))
            color(flags, Color.rgb(29, 78, 216))
            color(keywords, Color.rgb(126, 34, 206))
            color(comments, Color.rgb(100, 116, 139))
            color(strings, Color.rgb(21, 128, 61))
        } else {
            color(numbers, Color.rgb(209, 154, 102))
            color(flags, Color.rgb(97, 175, 239))
            color(keywords, Color.rgb(198, 120, 221))
            color(comments, Color.rgb(127, 132, 142))
            color(strings, Color.rgb(152, 195, 121))
        }
        if (text.startsWith("$ ")) {
            out.setSpan(ForegroundColorSpan(accent), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(StyleSpan(Typeface.BOLD), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }
}

class ActivityStepRow(private val context: Context, parent: ViewGroup) {
    val root: View = LayoutInflater.from(context).inflate(R.layout.item_work_step_card, parent, false)
    private val divider: View = root.findViewById(R.id.viewRowDivider)
    private val rowMain: View = root.findViewById(R.id.layoutRowMain)
    private val frame: View = root.findViewById(R.id.ivWorkFrame)
    private val icon: ImageView = root.findViewById(R.id.ivWorkIcon)
    private val title: ShimmerTextView = root.findViewById(R.id.tvWorkStepTitle)
    private val status: TextView = root.findViewById(R.id.tvWorkStepStatus)
    private val chevron: TextView = root.findViewById(R.id.tvWorkStepChevron)
    private val scan: ScanLineView = root.findViewById(R.id.viewScanLine)
    private val detail: ViewGroup = root.findViewById(R.id.layoutDetail)
    private val requestLabel: TextView = root.findViewById(R.id.tvRequestLabel)
    private val requestBody: TextView = root.findViewById(R.id.tvRequestBody)
    private val responseLabel: TextView = root.findViewById(R.id.tvResponseLabel)
    private val responseBody: TextView = root.findViewById(R.id.tvResponseBody)

    private var lastState: StepState? = null
    private var open = false

    fun titleOf(step: ActivityStep): String {
        val type = WorkActionType.resolve(step.language, step.target, step.toolName)
        val raw = if (step.state == StepState.RUNNING) type.activeBadgeText(step.target) else type.doneBadgeText(step.target)
        return raw.removePrefix("✦ ").removePrefix("✓ ").trimEnd('…', '.').ifBlank { step.target.ifBlank { step.toolName } }
    }

    fun bind(step: ActivityStep, accent: Int, showDivider: Boolean, animateIn: Boolean) {
        val type = WorkActionType.resolve(step.language, step.target, step.toolName)
        val running = step.state == StepState.RUNNING
        val op = step.opStatus
        val textSecondary = ChatThemeColors.textSecondary(context)
        val textPrimary = ChatThemeColors.textPrimary(context)
        val errorColor = ChatThemeColors.error(context)
        val warnColor = ChatThemeColors.warning(context)
        val successColor = ChatThemeColors.success(context)

        divider.visibility = if (showDivider) View.VISIBLE else View.GONE
        divider.setBackgroundColor(ChatThemeColors.cardBorder(context))
        title.text = titleOf(step)
        title.setTextColor(if (running) textPrimary else textSecondary)
        title.shimmerColor = accent
        title.shimmering = running
        scan.color = accent
        scan.visibility = if (running) View.VISIBLE else View.GONE
        when {
            step.state == StepState.FAILED -> {
                status.text = "FAILED"
                status.setTextColor(errorColor)
                status.visibility = View.VISIBLE
            }
            op == com.jarvis.assistant.provider.OpStatus.RETRYING -> {
                status.text = "RETRYING"
                status.setTextColor(warnColor)
                status.visibility = View.VISIBLE
            }
            op == com.jarvis.assistant.provider.OpStatus.SKIPPED -> {
                status.text = "REUSED"
                status.setTextColor(successColor)
                status.visibility = View.VISIBLE
            }
            running -> {
                status.text = "LIVE"
                status.setTextColor(accent)
                status.visibility = View.VISIBLE
            }
            else -> {
                status.visibility = View.GONE
            }
        }
        chevron.setTextColor(textSecondary)
        requestLabel.setTextColor(textSecondary)
        responseLabel.setTextColor(textSecondary)
        requestBody.setTextColor(textPrimary)
        responseBody.setTextColor(textPrimary)

        if (lastState != step.state) {
            when (step.state) {
                StepState.RUNNING -> WorkIconAnimator.applyWorkAnimation(icon, frame, type, isWriting = true)
                StepState.DONE -> WorkIconAnimator.applyWorkAnimation(icon, frame, type, isWriting = false)
                StepState.FAILED -> {
                    WorkIconAnimator.stop(icon, frame)
                    icon.setImageResource(type.iconRes)
                    icon.imageTintList = ColorStateList.valueOf(errorColor)
                    frame.background = ChatThemeColors.circleDrawable(
                        context = context,
                        fillColor = ColorUtils.setAlphaComponent(errorColor, 30),
                        strokeColor = ColorUtils.setAlphaComponent(errorColor, 120),
                        strokeWidthDp = 1f
                    )
                    if (lastState != null && GlassMotion.animationsOn(frame)) {
                        val amp = 5f * density(root)
                        android.animation.ObjectAnimator.ofFloat(frame, View.TRANSLATION_X, 0f, -amp, amp, -amp * 0.5f, 0f).apply {
                            duration = 360L
                            start()
                        }
                    }
                }
            }
            lastState = step.state
        }

        val hasRequest = step.request.isNotBlank()
        val hasResponse = !step.response.isNullOrBlank()
        // Allow inspecting code/args even while the step is actively running
        val canOpen = hasRequest || hasResponse
        requestLabel.visibility = if (hasRequest) View.VISIBLE else View.GONE
        requestBody.visibility = if (hasRequest) View.VISIBLE else View.GONE
        responseLabel.visibility = if (hasResponse) View.VISIBLE else View.GONE
        responseBody.visibility = if (hasResponse) View.VISIBLE else View.GONE
        val light = ChatThemeColors.isLight(context)
        if (hasRequest) requestBody.text = CodeTint.apply(clip(step.request), accent, light)
        if (hasResponse) responseBody.text = CodeTint.apply(clip(step.response.orEmpty()), accent, light)

        chevron.visibility = if (canOpen) View.VISIBLE else View.GONE
        if (!canOpen) open = false
        chevron.rotation = if (open) 90f else 0f
        detail.visibility = if (open && canOpen) View.VISIBLE else View.GONE
        rowMain.isClickable = canOpen
        rowMain.setOnClickListener(if (canOpen) View.OnClickListener { toggle() } else null)

        if (animateIn && GlassMotion.animationsOn(root)) {
            root.animate().cancel()
            root.alpha = 0f
            root.translationY = 10f * density(root)
            root.scaleX = 0.98f
            root.scaleY = 0.98f
            root.animate().withLayer().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(280L).setInterpolator(DecelerateInterpolator(1.3f)).start()
        }
    }

    private fun clip(text: String): String = if (text.length > MAX_DETAIL_CHARS) text.take(MAX_DETAIL_CHARS) + "\n… (${text.length - MAX_DETAIL_CHARS} more characters)" else text

    private fun toggle() {
        open = !open
        if (GlassMotion.animationsOn(chevron)) {
            chevron.animate().rotation(if (open) 90f else 0f).setDuration(180).start()
        } else {
            chevron.rotation = if (open) 90f else 0f
        }
        if (open) {
            detail.visibility = View.VISIBLE
            detail.measure(
                View.MeasureSpec.makeMeasureSpec(root.width.coerceAtLeast(1), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            animateHeight(detail, 0, detail.measuredHeight, hideAtEnd = false)
        } else {
            animateHeight(detail, detail.height, 0, hideAtEnd = true)
        }
    }

    fun release() {
        WorkIconAnimator.stop(icon, frame)
        cancelHeightAnimation(detail)
        chevron.animate().cancel()
        scan.animate().cancel()
        title.shimmering = false
        root.animate().cancel()
    }

    private companion object {
        const val MAX_DETAIL_CHARS = 2500
    }
}

/**
 * NestedScrollView with smart bottom-following auto-scroll and clean parent RecyclerView
 * touch isolation (Feature 3):
 *  - Automatically follows new output when near the bottom.
 *  - Respects upward scrolling immediately and stops pulling the user back down.
 *  - Supports dynamic height resizing between [minHeightDp] and [maxResizableHeightDp].
 */
class AutoFollowNestedScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : NestedScrollView(context, attrs) {

    var maxHeightDp: Int = 260
        set(value) {
            field = value.coerceIn(minHeightDp, maxResizableHeightDp)
            requestLayout()
        }
    val minHeightDp: Int = 140
    val maxResizableHeightDp: Int = 560

    @Volatile
    var userScrolledAway: Boolean = false
        private set

    var onScrollAwayChanged: ((Boolean) -> Unit)? = null

    private var programmaticScroll = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = (maxHeightDp * density(this)).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }

    override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (canScrollVertically(1) || canScrollVertically(-1)) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
        val scrollable = canScrollVertically(1) || canScrollVertically(-1)
        if (scrollable) parent?.requestDisallowInterceptTouchEvent(true)
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (programmaticScroll) return
        val atBottom = !canScrollVertically(1)
        val scrolledUp = t < oldt && !atBottom
        val nextAway = if (scrolledUp) true else if (atBottom) false else userScrolledAway
        if (nextAway != userScrolledAway) {
            userScrolledAway = nextAway
            onScrollAwayChanged?.invoke(nextAway)
        }
    }

    fun followBottomIfAnchored() {
        if (userScrolledAway) return
        scrollToLatest(animated = false)
    }

    fun scrollToLatest(animated: Boolean = true) {
        userScrolledAway = false
        onScrollAwayChanged?.invoke(false)
        post {
            val child = getChildAt(0) ?: return@post
            val targetY = (child.height + paddingBottom - height).coerceAtLeast(0)
            programmaticScroll = true
            try {
                if (animated) smoothScrollTo(0, targetY) else scrollTo(0, targetY)
            } finally {
                postDelayed({ programmaticScroll = false }, 180L)
            }
        }
    }

    fun resetScrollState() {
        userScrolledAway = false
        onScrollAwayChanged?.invoke(false)
        scrollTo(0, 0)
    }
}

class MaxHeightNestedScrollView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : NestedScrollView(context, attrs) {
    var maxHeightDp: Int = 260

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = (maxHeightDp * density(this)).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }
}

class InlineActivityView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private val handler = Handler(Looper.getMainLooper())
    private var turnId: String? = null
    private var current: TurnActivity? = null
    private var accent = ChatThemeColors.accent(context)
    private var lastTimerBgMuted = 0
    private var expanded = true
    private var userToggled = false
    private var wasRunning = false
    private var verbIndex = 0
    private val rows = LinkedHashMap<String, ActivityStepRow>()

    private val spinner = OrbitSpinnerView(context)
    private val verb = ShimmerTextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = com.jarvis.assistant.util.JarvisFonts.medium
        letterSpacing = 0.01f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val timer = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(2), dp(8), dp(2))
    }
    private val stepsInfo = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        maxLines = 1
    }
    private val chevron = TextView(context).apply {
        text = "›"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        rotation = 90f
        gravity = Gravity.CENTER
    }
    private val ticker = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = com.jarvis.assistant.util.JarvisFonts.regular
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private var peakPercent = 0
    private val percentLabel = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
    }
    private val bar = GlowProgressBarView(context)
    private val stages = CreationStageView(context).apply { visibility = View.GONE }
    private val progressBlock = LinearLayout(context).apply { orientation = VERTICAL; visibility = GONE }
    private val stepsList = LinearLayout(context).apply { orientation = VERTICAL }
    private val stepsScroll = AutoFollowNestedScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    private val jumpToLatestPill = TextView(context).apply {
        text = "↓ Latest"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        gravity = Gravity.CENTER
        minHeight = dp(36)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { stepsScroll.scrollToLatest(animated = true) }
    }
    private val resizeGrip = View(context).apply {
        contentDescription = "Drag to resize execution panel"
    }
    private val stepsFrame = FrameLayout(context).apply { visibility = GONE; clipToOutline = true }

    // Dedicated Live Streaming Code Panel (separated clearly from progress updates)
    private val liveCodeScroll = AutoFollowNestedScrollView(context).apply {
        maxHeightDp = 210
        isVerticalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    private val liveCodeHoriz = android.widget.HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    private val liveCodeTitle = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.MIDDLE
    }
    private val liveCodeExpand = TextView(context).apply {
        text = "↗ Viewer"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        minHeight = dp(44)
        minWidth = dp(44)
        gravity = Gravity.CENTER
        setPadding(dp(10), 0, dp(10), 0)
        isClickable = true
        isFocusable = true
    }
    private val liveCodeBody = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
        setTextIsSelectable(true)
        setLineSpacing(dp(2).toFloat(), 1f)
        setPadding(dp(12), dp(8), dp(12), dp(10))
    }
    private val liveCodeLatestPill = TextView(context).apply {
        text = "↓ Follow stream"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        setPadding(dp(10), dp(4), dp(10), dp(4))
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { liveCodeScroll.scrollToLatest(animated = true) }
    }
    private val liveCodeFrame = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = View.GONE
        clipToOutline = true
    }

    private val verbTick = object : Runnable {
        override fun run() {
            if (current?.running != true) return
            nextVerb()
            handler.postDelayed(this, VERB_EVERY_MS)
        }
    }
    private val timeTick = object : Runnable {
        override fun run() {
            val a = current ?: return
            if (!a.running) return
            timer.text = formatElapsed(a.elapsedMs(System.currentTimeMillis()))
            handler.postDelayed(this, 1000L)
        }
    }

    init {
        orientation = VERTICAL
        visibility = GONE
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
        }
        header.addView(spinner, LayoutParams(dp(24), dp(24)))

        val verbGroup = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        verbGroup.addView(verb, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        verbGroup.addView(timer, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        header.addView(verbGroup, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10); marginEnd = dp(8) })

        header.addView(stepsInfo, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        header.addView(chevron, LayoutParams(dp(28), dp(28)).apply { marginStart = dp(2) })
        header.isClickable = true
        header.isFocusable = true
        header.setOnClickListener {
            if (current?.steps.isNullOrEmpty()) return@setOnClickListener
            userToggled = true
            setExpanded(!expanded, animate = true)
        }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(ticker, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2); marginStart = dp(34) })

        val barRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        barRow.addView(bar, LayoutParams(0, dp(8), 1f))
        barRow.addView(percentLabel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        progressBlock.addView(barRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progressBlock, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); marginStart = dp(34) })

        addView(stages, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // Separate Live Code Stream Box above/beside step list
        val codeBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(8), dp(4))
        }
        codeBar.addView(liveCodeTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        codeBar.addView(liveCodeExpand, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
        liveCodeFrame.background = LiquidPane.make(context, LiquidPane.Kind.INSET, 16f)
        liveCodeFrame.addView(codeBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        liveCodeHoriz.addView(liveCodeBody, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        liveCodeScroll.addView(liveCodeHoriz, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val liveCodeHolder = FrameLayout(context)
        liveCodeHolder.addView(liveCodeScroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        liveCodeHolder.addView(liveCodeLatestPill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(dp(8), dp(8), dp(10), dp(8))
        })
        liveCodeScroll.onScrollAwayChanged = { away ->
            liveCodeLatestPill.visibility = if (away && current?.running == true) View.VISIBLE else View.GONE
        }
        liveCodeFrame.addView(liveCodeHolder, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(liveCodeFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        stepsScroll.addView(stepsList, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        stepsScroll.onScrollAwayChanged = { away ->
            jumpToLatestPill.visibility = if (away && current?.steps?.isNotEmpty() == true) View.VISIBLE else View.GONE
        }
        val stepsCol = LinearLayout(context).apply { orientation = VERTICAL }
        val innerOverlay = FrameLayout(context)
        innerOverlay.addView(stepsScroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        innerOverlay.addView(jumpToLatestPill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(dp(8), dp(8), dp(12), dp(10))
        })
        stepsCol.addView(innerOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // Drag grip to resize the execution panel height cleanly
        var dragStartY = 0f
        var dragStartHeightDp = 260
        val gripWrap = FrameLayout(context).apply {
            minimumHeight = dp(24)
            isClickable = true
            isFocusable = true
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        dragStartY = ev.rawY
                        dragStartHeightDp = stepsScroll.maxHeightDp
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val deltaDp = ((ev.rawY - dragStartY) / resources.displayMetrics.density).toInt()
                        stepsScroll.maxHeightDp = (dragStartHeightDp + deltaDp).coerceIn(stepsScroll.minHeightDp, stepsScroll.maxResizableHeightDp)
                        true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        true
                    }
                    else -> false
                }
            }
        }
        gripWrap.addView(resizeGrip, FrameLayout.LayoutParams(dp(44), dp(4)).apply { gravity = Gravity.CENTER })
        stepsCol.addView(gripWrap, LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))

        stepsFrame.background = LiquidPane.make(context, LiquidPane.Kind.INSET, 20f)
        stepsFrame.addView(stepsCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        addView(stepsFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        ticker.visibility = GONE
    }

    private val collapseTask = Runnable {
        if (!userToggled && current?.running == false) setExpanded(false, animate = true)
    }

    fun bind(activity: TurnActivity, accentColor: Int) {
        val newTurn = turnId != activity.turnId
        accent = accentColor
        handler.removeCallbacks(collapseTask)
        if (newTurn) {
            stepsScroll.resetScrollState()
            liveCodeScroll.resetScrollState()
            clearRows()
            turnId = activity.turnId
            userToggled = false
            expanded = activity.running
            wasRunning = activity.running
            cancelHeightAnimation(stepsFrame)
            stepsFrame.visibility = GONE
            progressBlock.visibility = GONE
            chevron.animate().cancel()
            chevron.rotation = if (expanded) 90f else 0f
            animate().cancel()
            if (activity.running && GlassMotion.animationsOn(this)) {
                alpha = 0f
                translationY = dp(8).toFloat()
                animate().withLayer().alpha(1f).translationY(0f).setDuration(300L).setInterpolator(DecelerateInterpolator(1.3f)).start()
            } else {
                alpha = 1f
                translationY = 0f
            }
        }
        current = activity

        if (!activity.running && activity.steps.isEmpty()) {
            stopTicks()
            verb.animate().cancel()
            ticker.animate().cancel()
            visibility = GONE
            return
        }
        visibility = VISIBLE
        LiquidPane.ensure(stepsFrame, LiquidPane.Kind.INSET, 20f)
        applyColors()
        spinner.accent = accent
        spinner.doneColor = ChatThemeColors.success(context)
        spinner.failColor = ChatThemeColors.error(context)

        if (activity.running) {
            spinner.setMode(OrbitSpinnerView.Mode.RUNNING, animate = false)
            verb.shimmering = GlassMotion.animationsOn(this)
            if (newTurn || verb.text.isNullOrEmpty()) {
                verb.animate().cancel()
                verb.alpha = 1f
                verb.translationY = 0f
                verbIndex = (System.nanoTime() % VERBS.size).toInt().coerceAtLeast(0)
                verb.text = VERBS[verbIndex]
            }
            timer.text = formatElapsed(activity.elapsedMs(System.currentTimeMillis()))
            startTicks()
        } else {
            stopTicks()
            verb.animate().cancel()
            verb.shimmering = false
            verb.alpha = 1f
            verb.translationY = 0f
            verb.text = if (activity.failed) "Stopped after" else "Worked for"
            timer.text = formatElapsed(activity.elapsedMs(0))
            spinner.setMode(if (activity.failed) OrbitSpinnerView.Mode.FAILED else OrbitSpinnerView.Mode.DONE, animate = wasRunning)
        }

        syncRows(activity, animateNewRows = !newTurn)

        if (activity.liveCode.isNotBlank()) {
            liveCodeFrame.visibility = VISIBLE
            val targetTitle = if (activity.liveCodeTarget.isNotBlank()) "LIVE STREAM · ${activity.liveCodeTarget}" else "LIVE STREAM"
            liveCodeTitle.text = targetTitle
            val palette = CodeSyntaxHighlighter.themePalette(context)
            val tailClipped = if (activity.liveCode.length > 16_000) "…\n" + activity.liveCode.takeLast(16_000) else activity.liveCode
            liveCodeBody.setTextColor(palette.defaultTextColor)
            liveCodeBody.text = CodeSyntaxHighlighter.highlight(tailClipped, activity.liveCodeLanguage, palette)
            liveCodeExpand.setOnClickListener {
                CodeViewerBottomSheet.show(context, activity.liveCodeLanguage, activity.liveCode, isWriting = activity.running)
            }
            liveCodeScroll.followBottomIfAnchored()
        } else {
            liveCodeFrame.visibility = GONE
        }

        val n = activity.steps.size
        val stage = CreationStages.of(activity)
        if (stage >= 0) {
            stages.visibility = View.VISIBLE
            stages.show(stage, activity.failed || (activity.interrupted && stage < CreationStages.LABELS.size), accent)
        } else {
            stages.visibility = View.GONE
        }
        val files = CreationStages.fileCount(activity)
        val stepText = if (n == 0) "" else if (n == 1) "1 step" else "$n steps"
        stepsInfo.text = if (stage < 0 || files == 0) stepText else if (files == 1) "1 file · $stepText" else "$files files · $stepText"
        chevron.visibility = if (n == 0) GONE else VISIBLE

        val liveStep = activity.steps.lastOrNull { it.state == StepState.RUNNING }
        if (activity.running && liveStep != null) {
            ticker.animate().cancel()
            ticker.visibility = VISIBLE
            val line = "● " + (rows[liveStep.id]?.titleOf(liveStep) ?: liveStep.target)
            if (ticker.text.toString() != line) {
                if (GlassMotion.animationsOn(this)) {
                    ticker.alpha = 0f
                    ticker.text = line
                    ticker.animate().alpha(1f).setDuration(200L).start()
                } else {
                    ticker.alpha = 1f
                    ticker.text = line
                }
            }
        } else {
            ticker.animate().cancel()
            ticker.visibility = GONE
        }

        if (newTurn) { peakPercent = 0; bar.resetPercent() }
        if (activity.running && activity.percent >= 0) {
            progressBlock.visibility = VISIBLE
            bar.accent = accent
            // The bar and the number only ever go up.
            peakPercent = maxOf(peakPercent, activity.percent)
            bar.setPercent(peakPercent)
            percentLabel.text = "${peakPercent}%"
        } else {
            progressBlock.visibility = GONE
        }

        if (n > 0 && expanded && stepsFrame.visibility != VISIBLE) {
            val shouldAnimateOpen = !newTurn && GlassMotion.animationsOn(this) && isAttachedToWindow && width > 0
            setExpanded(true, animate = shouldAnimateOpen)
        }
        if (n == 0) {
            cancelHeightAnimation(stepsFrame)
            stepsFrame.visibility = GONE
        }

        if (wasRunning && !activity.running) {
            wasRunning = false
            if (!userToggled && n > 0) handler.postDelayed(collapseTask, 1500L)
        } else if (activity.running) {
            wasRunning = true
        }
    }

    fun release() {
        stopTicks()
        handler.removeCallbacksAndMessages(null)
        verb.animate().cancel()
        ticker.animate().cancel()
        chevron.animate().cancel()
        cancelHeightAnimation(stepsFrame)
        verb.shimmering = false
        clearRows()
        animate().cancel()
    }

    private fun syncRows(activity: TurnActivity, animateNewRows: Boolean) {
        val seen = HashSet<String>()
        activity.steps.forEachIndexed { index, step ->
            seen += step.id
            var row = rows[step.id]
            val isNew = row == null
            if (row == null) {
                row = ActivityStepRow(context, stepsList)
                rows[step.id] = row
                stepsList.addView(row.root, index)
            }
            row.bind(step, accent, showDivider = index > 0, animateIn = isNew && animateNewRows)
        }
        val gone = rows.keys.filter { it !in seen }
        for (id in gone) {
            rows.remove(id)?.let { stepsList.removeView(it.root); it.release() }
        }
        if (activity.running && animateNewRows && activity.steps.isNotEmpty()) stepsScroll.followBottomIfAnchored()
    }

    private fun clearRows() {
        rows.values.forEach { it.release() }
        rows.clear()
        stepsList.removeAllViews()
    }

    private fun setExpanded(value: Boolean, animate: Boolean) {
        if (expanded == value && (value == (stepsFrame.visibility == VISIBLE)) && stepsFrame.getTag(TAG_HEIGHT_ANIM) == null) return
        expanded = value
        chevron.animate().cancel()
        if (animate && GlassMotion.animationsOn(this)) {
            chevron.animate().rotation(if (value) 90f else 0f).setDuration(200L).start()
        } else {
            chevron.rotation = if (value) 90f else 0f
        }
        if (value) {
            stepsFrame.visibility = VISIBLE
            if (animate && GlassMotion.animationsOn(this) && width > 0) {
                stepsFrame.measure(
                    MeasureSpec.makeMeasureSpec(width.coerceAtLeast(1), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                )
                animateHeight(stepsFrame, stepsFrame.height, stepsFrame.measuredHeight, hideAtEnd = false)
            }
        } else {
            if (animate && GlassMotion.animationsOn(this) && stepsFrame.height > 0) {
                animateHeight(stepsFrame, stepsFrame.height, 0, hideAtEnd = true)
            } else {
                cancelHeightAnimation(stepsFrame)
                stepsFrame.visibility = GONE
            }
        }
    }

    private fun applyColors() {
        val primary = ChatThemeColors.textPrimary(context)
        val muted = ChatThemeColors.textSecondary(context)
        verb.setTextColor(primary)
        verb.shimmerColor = accent
        timer.setTextColor(muted)
        if (lastTimerBgMuted != muted || timer.background == null) {
            lastTimerBgMuted = muted
            timer.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(ColorUtils.setAlphaComponent(muted, 34))
            }
        }
        stepsInfo.setTextColor(muted)
        chevron.setTextColor(muted)
        ticker.setTextColor(ColorUtils.setAlphaComponent(accent, 235))
        percentLabel.setTextColor(muted)
        jumpToLatestPill.setTextColor(ChatThemeColors.onColor(accent))
        jumpToLatestPill.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(accent)
        }
        liveCodeLatestPill.setTextColor(ChatThemeColors.onColor(accent))
        liveCodeLatestPill.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(accent)
        }
        resizeGrip.background = GradientDrawable().apply {
            cornerRadius = dp(2).toFloat()
            setColor(ColorUtils.setAlphaComponent(muted, 110))
        }
        liveCodeTitle.setTextColor(accent)
        liveCodeExpand.setTextColor(accent)
    }

    private fun startTicks() {
        handler.removeCallbacks(verbTick)
        handler.removeCallbacks(timeTick)
        handler.postDelayed(verbTick, VERB_EVERY_MS)
        handler.postDelayed(timeTick, 1000L)
    }

    private fun stopTicks() {
        handler.removeCallbacks(verbTick)
        handler.removeCallbacks(timeTick)
    }

    private fun nextVerb() {
        if (current?.running != true || !isAttachedToWindow) return
        var next = (System.nanoTime() % VERBS.size).toInt().coerceAtLeast(0)
        if (next == verbIndex) next = (next + 1) % VERBS.size
        verbIndex = next
        if (!GlassMotion.animationsOn(this)) {
            verb.text = VERBS[verbIndex]
            return
        }
        val lift = dp(6).toFloat()
        verb.animate().cancel()
        verb.animate().alpha(0f).translationY(-lift).setDuration(160L).withEndAction {
            if (current?.running != true || !isAttachedToWindow) return@withEndAction
            verb.text = VERBS[verbIndex]
            verb.translationY = lift
            verb.animate().alpha(1f).translationY(0f).setDuration(200L).start()
        }.start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (current?.running == true) startTicks()
    }

    override fun onDetachedFromWindow() {
        stopTicks()
        animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val VERB_EVERY_MS = 3200L
        val VERBS = listOf("Thinking", "Contemplating", "Honing", "Analyzing", "Crafting", "Assembling", "Refining", "Pondering", "Wiring up", "Building")
    }
}
