package com.jarvis.assistant.ui.chat

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import kotlin.math.roundToInt

/**
 * Premium live work-steps deck under the centred pet header.
 *
 * Always reads as alive, even for a single "Planning" step with no
 * known percent: a status header (pulsing dot + WORKING + a live
 * percent chip, or an elapsed timer while the percent is unknown),
 * finished steps ticked in filled success circles above the live
 * current step, and an always-visible progress bar — determinate
 * with a gradient fill when a percent is known, a smoothly sliding
 * segment while it is not. Theme colours only (zero static hex),
 * size + alpha animation so the header never jumps as steps change.
 * Collapsing is graceful: size and alpha ease to gone, then GONE.
 */
class PetStepsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Status { RUNNING, DONE, FAILED, INTERRUPTED }

    /**
     * One frame of header steps. [completed] is oldest-first; only the last
     * three are drawn. [percent] is 0..100, or -1 when unknown (the bar
     * slides indeterminately and the chip shows elapsed time instead).
     */
    data class Model(
        val completed: List<String>,
        val current: String,
        val percent: Int = -1,
        val status: Status = Status.RUNNING
    )

    // ---- persistent header: status dot + word + live chip ----
    private val headerDot = View(context)
    private val headerText = TextView(context).apply {
        textSize = 11f
        letterSpacing = 0.14f
        includeFontPadding = false
        typeface = font(R.font.jarvis_sans_semibold)
    }
    private val percentChip = TextView(context).apply {
        textSize = 12.5f
        includeFontPadding = false
        gravity = Gravity.CENTER
        typeface = font(R.font.jarvis_sans_semibold)
        setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
    }
    private val divider = View(context)

    private val lines = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.START
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private val hairlineTrack = FrameLayout(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private val hairlineFill = View(context)

    private var currentModel: Model? = null
    private var currentLabel: TextView? = null
    private var currentBase: String = ""
    private var pulseDot: View? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var headerPulseAnimator: ObjectAnimator? = null
    private var heightAnimator: ValueAnimator? = null
    private var hairlineAnimator: ValueAnimator? = null
    private var indeterminateAnimator: ValueAnimator? = null
    private var indeterminateFraction = 0f
    private var displayedPercent = -1
    private var startedAtMs = 0L
    private var lastHeaderStatus: Status? = null
    private var collapsing = false

    private val ellipsisHandler = Handler(Looper.getMainLooper())
    private var ellipsisTick = 0
    private val ellipsisRunnable = object : Runnable {
        override fun run() {
            val model = currentModel ?: return
            if (model.status != Status.RUNNING || visibility != VISIBLE) return
            ellipsisTick = (ellipsisTick + 1) % ELLIPSIS_FRAMES.size
            currentLabel?.text = currentBase + ELLIPSIS_FRAMES[ellipsisTick]
            // Live chip: elapsed time ticks while percent is unknown.
            if (model.percent !in 0..100) percentChip.text = chipText(model)
            ellipsisHandler.postDelayed(this, ELLIPSIS_MS)
        }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = true
        clipToPadding = true
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(dp(14f), dp(9f), dp(14f), dp(10f))
        elevation = 0f

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        header.addView(headerDot, LayoutParams(dp(9f), dp(9f)).apply {
            marginEnd = dp(8f)
        })
        header.addView(
            headerText,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        )
        header.addView(
            View(context),
            LayoutParams(0, 1, 1f)
        )
        header.addView(
            percentChip,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        )
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1f).coerceAtLeast(1)).apply {
            topMargin = dp(8f)
            bottomMargin = dp(6f)
        })
        addView(
            lines,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        hairlineFill.background = progressDrawable(Status.RUNNING)
        hairlineTrack.addView(
            hairlineFill,
            FrameLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, Gravity.START or Gravity.CENTER_VERTICAL)
        )
        addView(
            hairlineTrack,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(6f)).apply {
                topMargin = dp(9f)
            }
        )
        refreshBackdrop(Status.RUNNING)
    }

    /** Draw [model], animating height/alpha from whatever is showing now. Null collapses. */
    fun render(model: Model?) {
        if (model == null || (model.current.isBlank() && model.completed.isEmpty())) {
            collapse()
            return
        }
        val previous = currentModel
        val sameWords = previous != null && !collapsing && visibility == VISIBLE &&
            previous.completed == model.completed &&
            previous.current == model.current &&
            previous.status == model.status
        currentModel = model
        collapsing = false
        if (model.status == Status.RUNNING &&
            (startedAtMs == 0L || previous?.status != Status.RUNNING)) {
            startedAtMs = System.currentTimeMillis()
        }
        contentDescription = buildContentDescription(model)

        if (sameWords) {
            // Percent / elapsed stay live even when the words don't change.
            updateHeader(model)
            updateHairline(model.percent, animate = true, status = model.status)
            return
        }

        val wasGone = visibility != VISIBLE
        val startHeight = if (wasGone) 0 else height
        val startWidth = if (wasGone) 0 else width
        refreshBackdrop(model.status)
        rebuildLines(model)
        updateHeader(model)
        updateHairline(model.percent, animate = !wasGone, status = model.status)

        visibility = VISIBLE
        val (targetWidth, targetHeight) = measureTargetSize()
        if (targetHeight <= 0) {
            layoutParams = layoutParams.apply {
                width = LayoutParams.WRAP_CONTENT
                height = LayoutParams.WRAP_CONTENT
            }
            alpha = 1f
            requestLayout()
            return
        }
        if (wasGone) alpha = 0f
        animateSize(
            fromWidth = if (wasGone) targetWidth else startWidth,
            toWidth = targetWidth,
            fromHeight = startHeight,
            toHeight = targetHeight,
            fadeIn = wasGone
        )
    }

    /** Ease height + alpha away, then GONE. Safe to call when already gone. */
    fun collapse() {
        stopEllipsis()
        stopPulse()
        stopIndeterminate()
        currentModel = null
        currentLabel = null
        if (visibility != VISIBLE || collapsing) {
            if (visibility != VISIBLE) resetCollapsed()
            return
        }
        collapsing = true
        val startHeight = height
        heightAnimator?.cancel()
        if (startHeight <= 0) {
            resetCollapsed()
            return
        }
        layoutParams = layoutParams.apply { height = startHeight }
        heightAnimator = ValueAnimator.ofInt(startHeight, 0).apply {
            duration = COLLAPSE_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                layoutParams = layoutParams.apply { height = h }
                alpha = if (startHeight == 0) 0f else h.toFloat() / startHeight.toFloat()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (collapsing) resetCollapsed()
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        stopEllipsis()
        stopPulse()
        stopIndeterminate()
        heightAnimator?.cancel()
        hairlineAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Track width changed: re-apply progress at the new width.
        val model = currentModel ?: return
        if (visibility == VISIBLE && w != oldw) {
            updateHairline(model.percent, animate = false, status = model.status)
        }
    }

    // ---------------------------------------------------------------- header

    private fun statusColor(status: Status): Int = when (status) {
        Status.RUNNING -> ChatThemeColors.accent(context)
        Status.DONE -> ChatThemeColors.success(context)
        Status.FAILED -> ChatThemeColors.error(context)
        Status.INTERRUPTED -> ChatThemeColors.warning(context)
    }

    private fun updateHeader(model: Model) {
        val color = statusColor(model.status)
        headerText.text = when (model.status) {
            Status.RUNNING -> "WORKING"
            Status.DONE -> "COMPLETED"
            Status.FAILED -> "NEEDS ATTENTION"
            Status.INTERRUPTED -> "PAUSED"
        }
        headerText.setTextColor(color)
        headerDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        percentChip.text = chipText(model)
        percentChip.setTextColor(color)
        percentChip.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20f).toFloat()
            setColor(ColorUtils.setAlphaComponent(
                color, if (ChatThemeColors.isLight(context)) 34 else 46))
            setStroke(dp(1f).coerceAtLeast(1),
                ColorUtils.setAlphaComponent(color, 90))
        }
        if (lastHeaderStatus == model.status && headerPulseAnimator != null) return
        lastHeaderStatus = model.status
        headerPulseAnimator?.cancel()
        headerPulseAnimator = null
        headerDot.alpha = 1f
        if (model.status == Status.RUNNING && GlassMotion.animationsOn(this)) {
            headerPulseAnimator = ObjectAnimator.ofFloat(headerDot, View.ALPHA, 1f, 0.3f).apply {
                duration = PULSE_MS
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                interpolator = DecelerateInterpolator()
                start()
            }
        }
    }

    /** Percent when known; live elapsed while running; tick when done. */
    private fun chipText(model: Model): String = when {
        model.percent in 0..100 -> "${model.percent}%"
        model.status == Status.DONE -> "✓ 100%"
        model.status == Status.FAILED -> "!"
        model.status == Status.INTERRUPTED -> "Ⅱ"
        startedAtMs > 0L -> {
            val sec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
            "%d:%02d".format(sec / 60, sec % 60)
        }
        else -> "0:00"
    }

    // ---------------------------------------------------------------- lines

    private fun rebuildLines(model: Model) {
        stopEllipsis()
        stopPulse()
        lines.removeAllViews()
        currentLabel = null
        pulseDot = null

        val done = model.completed.filter { it.isNotBlank() }.takeLast(MAX_COMPLETED)
        done.forEachIndexed { index, label ->
            // Older steps fade further back; the newest tick stays legible.
            val fade = when (done.size - 1 - index) {
                0 -> 0.92f
                1 -> 0.68f
                else -> 0.48f
            }
            lines.addView(completedRow(label, fade))
        }
        if (model.current.isNotBlank()) {
            lines.addView(currentRow(model))
        }
    }

    private fun completedRow(label: String, fade: Float): View {
        val row = rowLayout()
        // Filled success tick circle — unmistakably done at a glance.
        val tick = TextView(context).apply {
            text = "✓"
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(ChatThemeColors.sheetSurfaceColor(context))
            typeface = font(R.font.jarvis_sans_semibold)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ChatThemeColors.success(context))
            }
        }
        val text = TextView(context).apply {
            text = label
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ChatThemeColors.textMuted(context))
            includeFontPadding = false
            typeface = font(R.font.jarvis_sans)
        }
        row.addView(tick, LayoutParams(dp(20f), dp(20f)).apply {
            marginEnd = dp(10f)
            gravity = Gravity.CENTER_VERTICAL
        })
        row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.CENTER_VERTICAL
        })
        row.alpha = 0f
        row.animate().alpha(fade).setDuration(FADE_MS).start()
        return row
    }

    private fun currentRow(model: Model): View {
        val row = rowLayout()
        val (glyph, glyphColor, textColor) = when (model.status) {
            Status.RUNNING -> Triple(null, ChatThemeColors.accent(context), ChatThemeColors.textPrimary(context))
            Status.DONE -> Triple("✓", ChatThemeColors.success(context), ChatThemeColors.textPrimary(context))
            Status.FAILED -> Triple("!", ChatThemeColors.error(context), ChatThemeColors.error(context))
            Status.INTERRUPTED -> Triple("Ⅱ", ChatThemeColors.warning(context), ChatThemeColors.textSecondary(context))
        }

        if (glyph == null) {
            // Live dot in a soft accent halo, pulsing scale + alpha,
            // aligned with the tick circles above it.
            val halo = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(glyphColor, 44))
                }
            }
            val dot = View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(glyphColor, ChatThemeColors.secondary(context))
                ).apply { shape = GradientDrawable.OVAL }
            }
            pulseDot = dot
            halo.addView(dot, FrameLayout.LayoutParams(dp(11f), dp(11f), Gravity.CENTER))
            row.addView(halo, LayoutParams(dp(20f), dp(20f)).apply {
                marginEnd = dp(10f)
                gravity = Gravity.CENTER_VERTICAL
            })
            startPulse(dot)
        } else {
            val mark = TextView(context).apply {
                text = glyph
                textSize = 11f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(ChatThemeColors.sheetSurfaceColor(context))
                typeface = font(R.font.jarvis_sans_semibold)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(glyphColor)
                }
            }
            row.addView(mark, LayoutParams(dp(20f), dp(20f)).apply {
                marginEnd = dp(10f)
                gravity = Gravity.CENTER_VERTICAL
            })
        }

        currentBase = model.current.trim().trimEnd('.', '…', ' ')
        val label = TextView(context).apply {
            text = if (model.status == Status.RUNNING) currentBase + ELLIPSIS_FRAMES[0] else model.current.trim()
            textSize = 15.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(textColor)
            includeFontPadding = false
            letterSpacing = 0.01f
            typeface = font(R.font.jarvis_sans_medium)
        }
        currentLabel = label
        row.addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.CENTER_VERTICAL
        })

        // New current step rises in softly instead of swapping hard.
        row.alpha = 0f
        row.translationY = dp(4f).toFloat()
        row.animate().alpha(1f).translationY(0f).setDuration(FADE_MS)
            .setInterpolator(DecelerateInterpolator()).start()

        if (model.status == Status.RUNNING) {
            ellipsisTick = 0
            ellipsisHandler.postDelayed(ellipsisRunnable, ELLIPSIS_MS)
        }
        return row
    }

    private fun rowLayout(): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setPadding(0, dp(2.5f), 0, dp(2.5f))
    }

    // ------------------------------------------------------------- progress

    private fun trackWidthPx(): Int {
        val inner = width - paddingLeft - paddingRight
        return if (inner > 0) inner else dp(264f)
    }

    private fun progressDrawable(status: Status): GradientDrawable {
        val colors = when (status) {
            Status.RUNNING -> intArrayOf(
                ChatThemeColors.accent(context), ChatThemeColors.secondary(context))
            Status.DONE -> intArrayOf(
                ChatThemeColors.success(context), ChatThemeColors.accent(context))
            Status.FAILED -> intArrayOf(
                ChatThemeColors.error(context), ChatThemeColors.warning(context))
            Status.INTERRUPTED -> intArrayOf(
                ChatThemeColors.warning(context), ChatThemeColors.accent(context))
        }
        return GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(3f).toFloat()
        }
    }

    /**
     * The bar is ALWAYS visible: determinate gradient fill when a
     * percent is known, a sliding segment while running without one,
     * full on done/failed. Never a plain text-only pill again.
     */
    private fun updateHairline(percent: Int, animate: Boolean, status: Status) {
        hairlineTrack.visibility = VISIBLE
        hairlineFill.background = progressDrawable(status)
        displayedPercent = percent
        val track = trackWidthPx()
        when {
            percent in 0..100 -> {
                stopIndeterminate()
                hairlineFill.translationX = 0f
                animateFillWidth((track * percent / 100f).roundToInt(), animate)
            }
            status == Status.RUNNING -> {
                hairlineAnimator?.cancel()
                val seg = (track * 0.36f).roundToInt()
                setHairlineWidth(seg)
                applyIndeterminate()
                startIndeterminate()
            }
            else -> {
                stopIndeterminate()
                hairlineFill.translationX = 0f
                val fraction = if (status == Status.INTERRUPTED) 0.36f else 1f
                animateFillWidth((track * fraction).roundToInt(), animate)
            }
        }
    }

    private fun animateFillWidth(target: Int, animate: Boolean) {
        val start = hairlineFill.layoutParams?.width ?: 0
        hairlineAnimator?.cancel()
        if (!animate || start == target) {
            setHairlineWidth(target)
            return
        }
        hairlineAnimator = ValueAnimator.ofInt(start, target).apply {
            duration = HAIRLINE_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { setHairlineWidth(it.animatedValue as Int) }
            start()
        }
    }

    private fun startIndeterminate() {
        if (indeterminateAnimator != null) return
        if (!GlassMotion.animationsOn(this)) return
        indeterminateAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = INDETERMINATE_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                indeterminateFraction = it.animatedValue as Float
                applyIndeterminate()
            }
            start()
        }
    }

    private fun applyIndeterminate() {
        val track = trackWidthPx()
        val seg = hairlineFill.layoutParams?.width ?: 0
        hairlineFill.translationX = indeterminateFraction * (track - seg).coerceAtLeast(0)
    }

    private fun stopIndeterminate() {
        indeterminateAnimator?.cancel()
        indeterminateAnimator = null
    }

    private fun setHairlineWidth(widthPx: Int) {
        val lp = hairlineFill.layoutParams ?: return
        lp.width = widthPx
        hairlineFill.layoutParams = lp
    }

    // ------------------------------------------------------------ animation

    /**
     * Slim centred deck width: never full-width (12220 video:
     * measuring AT_MOST the parent and ending WRAP_CONTENT let
     * the MATCH_PARENT children stretch the deck across the
     * whole chat, overlapping messages). Capped at 300dp and
     * 82% of the parent, and kept as an exact width forever.
     */
    private fun targetWidthPx(): Int {
        val parentWidth = (parent as? View)?.width ?: 0
        val cap = dp(300f)
        return if (parentWidth > 0) minOf(cap, (parentWidth * 0.82f).toInt()) else cap
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = targetWidthPx()
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val size = MeasureSpec.getSize(widthMeasureSpec)
        val widthSpec = when {
            mode == MeasureSpec.EXACTLY -> MeasureSpec.makeMeasureSpec(minOf(size, cap), MeasureSpec.EXACTLY)
            mode == MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(minOf(size, cap), MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST)
        }
        super.onMeasure(widthSpec, heightMeasureSpec)
    }

    private fun measureTargetSize(): Pair<Int, Int> {
        val targetWidth = targetWidthPx()
        measure(
            MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        return targetWidth to measuredHeight
    }

    /**
     * Premium glass deck behind the steps: near-opaque theme sheet
     * gradient with an accent-tinted rim, refreshed per render so a
     * theme change re-skins it. Readable over dissolving messages.
     */
    private fun refreshBackdrop(status: Status) {
        val light = ChatThemeColors.isLight(context)
        val accent = ChatThemeColors.accent(context)
        val secondary = ChatThemeColors.secondary(context)
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.setAlphaComponent(
                    ChatThemeColors.sheetCardFillColor(context), 205),
                ColorUtils.setAlphaComponent(
                    ChatThemeColors.sheetCardFillColor(context), 205)
            )
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20f).toFloat()
            setStroke(
                dp(1f).coerceAtLeast(1),
                ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(context), if (light) 16 else 22)
            )
        }
        divider.background = pillDrawable(
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 130)
        )
        hairlineTrack.background = pillDrawable(
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 120)
        )
    }

    private fun animateSize(
        fromWidth: Int,
        toWidth: Int,
        fromHeight: Int,
        toHeight: Int,
        fadeIn: Boolean
    ) {
        heightAnimator?.cancel()
        if (fromWidth == toWidth && fromHeight == toHeight && !fadeIn) {
            layoutParams = layoutParams.apply {
                width = toWidth
                height = LayoutParams.WRAP_CONTENT
            }
            alpha = 1f
            requestLayout()
            return
        }
        layoutParams = layoutParams.apply {
            width = fromWidth
            height = fromHeight
        }
        heightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = HEIGHT_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                layoutParams = layoutParams.apply {
                    width = (fromWidth + (toWidth - fromWidth) * t).toInt()
                    height = (fromHeight + (toHeight - fromHeight) * t).toInt()
                }
                if (fadeIn) alpha = t.coerceIn(0f, 1f)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!collapsing && visibility == VISIBLE) {
                        layoutParams = layoutParams.apply {
                            width = toWidth
                            height = LayoutParams.WRAP_CONTENT
                        }
                        alpha = 1f
                        requestLayout()
                    }
                }
            })
            start()
        }
    }

    private fun resetCollapsed() {
        collapsing = false
        visibility = GONE
        alpha = 1f
        startedAtMs = 0L
        displayedPercent = -1
        indeterminateFraction = 0f
        layoutParams = layoutParams?.apply {
            width = targetWidthPx()
            height = LayoutParams.WRAP_CONTENT
        }
        lines.removeAllViews()
        lastHeaderStatus = null
        hairlineFill.translationX = 0f
        setHairlineWidth(0)
        contentDescription = null
    }

    private fun startPulse(dot: View) {
        stopPulse()
        if (!GlassMotion.animationsOn(this)) return
        pulseAnimator = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.35f).apply {
            duration = PULSE_MS
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        headerPulseAnimator?.cancel()
        headerPulseAnimator = null
        pulseDot?.alpha = 1f
        headerDot.alpha = 1f
    }

    private fun stopEllipsis() {
        ellipsisHandler.removeCallbacks(ellipsisRunnable)
    }

    // ---------------------------------------------------------------- misc

    private fun buildContentDescription(model: Model): String {
        val parts = model.completed.filter { it.isNotBlank() }.takeLast(MAX_COMPLETED)
            .map { "Done: $it" } + listOf(model.current.trim()).filter { it.isNotEmpty() } +
            if (model.percent in 0..100) listOf("${model.percent} percent") else emptyList()
        return parts.joinToString(". ")
    }

    private fun pillDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(3f).toFloat()
        setColor(color)
    }

    private fun font(resId: Int) = try {
        ResourcesCompat.getFont(context, resId)
    } catch (_: Exception) {
        null
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val MAX_COMPLETED = 3
        const val HEIGHT_MS = 460L
        const val COLLAPSE_MS = 340L
        const val FADE_MS = 480L
        const val HAIRLINE_MS = 700L
        const val INDETERMINATE_MS = 1350L
        const val PULSE_MS = 750L
        const val ELLIPSIS_MS = 450L
        val ELLIPSIS_FRAMES = listOf("", ".", "..", "…")
    }
}
