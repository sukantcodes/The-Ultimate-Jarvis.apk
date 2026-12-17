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
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import kotlin.math.roundToInt

/**
 * Written work steps under the centred pet header, Muse-style: the last few
 * finished steps ticked and fading above one live current step
 * ("Writing index.html…") with a soft pulse dot and animated ellipsis.
 *
 * Simple and premium on purpose: centred small type on a soft glass pill
 * (so the words stay readable while messages dissolve underneath), theme
 * colours only (zero static hex), a thin progress hairline when a percent
 * is known, and size + alpha animation so the header never jumps as steps
 * change. Collapsing is graceful: size and alpha ease to gone, then GONE.
 */
class PetStepsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Status { RUNNING, DONE, FAILED, INTERRUPTED }

    /**
     * One frame of header steps. [completed] is oldest-first; only the last
     * three are drawn. [percent] is 0..100, or -1 when unknown (no hairline).
     */
    data class Model(
        val completed: List<String>,
        val current: String,
        val percent: Int = -1,
        val status: Status = Status.RUNNING
    )

    private val lines = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private val hairlineTrack = FrameLayout(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private val hairlineFill = View(context)
    private var hairlineWidthPx: Int = dp(190f)

    private var currentModel: Model? = null
    private var currentLabel: TextView? = null
    private var currentBase: String = ""
    private var pulseDot: View? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var heightAnimator: ValueAnimator? = null
    private var hairlineAnimator: ValueAnimator? = null
    private var collapsing = false

    private val ellipsisHandler = Handler(Looper.getMainLooper())
    private var ellipsisTick = 0
    private val ellipsisRunnable = object : Runnable {
        override fun run() {
            val label = currentLabel ?: return
            if (currentModel?.status != Status.RUNNING || visibility != VISIBLE) return
            ellipsisTick = (ellipsisTick + 1) % ELLIPSIS_FRAMES.size
            label.text = currentBase + ELLIPSIS_FRAMES[ellipsisTick]
            ellipsisHandler.postDelayed(this, ELLIPSIS_MS)
        }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = true
        clipToPadding = true
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(dp(20f), dp(12f), dp(20f), dp(13f))
        elevation = dp(7f).toFloat()
        refreshBackdrop()

        addView(
            lines,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        hairlineTrack.background = pillDrawable(
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 110)
        )
        hairlineFill.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(ChatThemeColors.accent(context), ChatThemeColors.secondary(context))
        ).apply { shape = GradientDrawable.RECTANGLE; cornerRadius = dp(3f).toFloat() }
        hairlineTrack.addView(
            hairlineFill,
            FrameLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, Gravity.START or Gravity.CENTER_VERTICAL)
        )
        hairlineTrack.visibility = GONE
        addView(
            hairlineTrack,
            LayoutParams(hairlineWidthPx, dp(4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(10f)
            }
        )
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
        contentDescription = buildContentDescription(model)

        if (sameWords) {
            updateHairline(model.percent, animate = true)
            return
        }

        val wasGone = visibility != VISIBLE
        val startHeight = if (wasGone) 0 else height
        val startWidth = if (wasGone) 0 else width
        refreshBackdrop()
        rebuildLines(model)
        updateHairline(model.percent, animate = !wasGone)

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
        heightAnimator?.cancel()
        hairlineAnimator?.cancel()
        super.onDetachedFromWindow()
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
                0 -> 0.78f
                1 -> 0.58f
                else -> 0.42f
            }
            lines.addView(completedRow(label, fade))
        }
        if (model.current.isNotBlank()) {
            lines.addView(currentRow(model))
        }
    }

    private fun completedRow(label: String, fade: Float): View {
        val row = rowLayout()
        val tick = TextView(context).apply {
            text = "✓"
            textSize = 12.5f
            setTextColor(ChatThemeColors.success(context))
            alpha = fade
            includeFontPadding = false
        }
        val text = TextView(context).apply {
            text = label
            textSize = 14.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ChatThemeColors.textMuted(context))
            alpha = fade
            includeFontPadding = false
            typeface = font(R.font.jarvis_sans)
        }
        row.addView(tick, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(6f)
        })
        row.addView(text, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        row.alpha = 0f
        row.animate().alpha(1f).setDuration(FADE_MS).start()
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
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(glyphColor)
                }
            }
            pulseDot = dot
            row.addView(dot, LayoutParams(dp(9f), dp(9f)).apply {
                marginEnd = dp(8f)
                gravity = Gravity.CENTER_VERTICAL
            })
            startPulse(dot)
        } else {
            val mark = TextView(context).apply {
                text = glyph
                textSize = 13f
                setTextColor(glyphColor)
                includeFontPadding = false
                typeface = font(R.font.jarvis_sans_semibold)
            }
            row.addView(mark, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            })
        }

        currentBase = model.current.trim().trimEnd('.', '…', ' ') +
            if (model.percent in 0..100) "  ·  ${model.percent}%" else ""
        val label = TextView(context).apply {
            text = if (model.status == Status.RUNNING) currentBase + ELLIPSIS_FRAMES[0] else model.current.trim()
            textSize = 14.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(textColor)
            includeFontPadding = false
            letterSpacing = 0.01f
            typeface = font(R.font.jarvis_sans_medium)
        }
        currentLabel = label
        row.addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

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
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setPadding(0, dp(2.5f), 0, dp(2.5f))
    }

    // ------------------------------------------------------------- hairline

    private fun updateHairline(percent: Int, animate: Boolean) {
        if (percent < 0) {
            hairlineTrack.visibility = GONE
            hairlineAnimator?.cancel()
            return
        }
        hairlineTrack.visibility = VISIBLE
        val target = (hairlineWidthPx * percent.coerceIn(0, 100) / 100f).roundToInt()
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

    private fun setHairlineWidth(widthPx: Int) {
        val lp = hairlineFill.layoutParams ?: return
        lp.width = widthPx
        hairlineFill.layoutParams = lp
    }

    // ------------------------------------------------------------ animation

    private fun measureTargetSize(): Pair<Int, Int> {
        val parentWidth = (parent as? View)?.width ?: 0
        if (parentWidth <= 0) return 0 to 0
        measure(
            MeasureSpec.makeMeasureSpec(parentWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        return measuredWidth to measuredHeight
    }

    /**
     * Soft glass pill behind the words: near-opaque theme sheet fill with a
     * hairline rim, refreshed per render so a theme change re-skins it.
     * Readable over dissolving messages in light and dark alike.
     */
    private fun refreshBackdrop() {
        val light = ChatThemeColors.isLight(context)
        val accent = ChatThemeColors.accent(context)
        val secondary = ChatThemeColors.secondary(context)
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(ChatThemeColors.sheetCardFillColor(context), accent, 0.14f),
                    if (light) 232 else 222),
                ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(ChatThemeColors.sheetSurfaceColor(context), secondary, 0.16f),
                    if (light) 232 else 222)
            )
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24f).toFloat()
            setStroke(
                dp(1f).coerceAtLeast(1),
                ColorUtils.setAlphaComponent(accent, if (light) 110 else 140)
            )
        }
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
                width = LayoutParams.WRAP_CONTENT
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
                            width = LayoutParams.WRAP_CONTENT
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
        layoutParams = layoutParams?.apply {
            width = LayoutParams.WRAP_CONTENT
            height = LayoutParams.WRAP_CONTENT
        }
        lines.removeAllViews()
        hairlineTrack.visibility = GONE
        setHairlineWidth(0)
        contentDescription = null
    }

    private fun startPulse(dot: View) {
        stopPulse()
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
        pulseDot?.alpha = 1f
    }

    private fun stopEllipsis() {
        ellipsisHandler.removeCallbacks(ellipsisRunnable)
    }

    // ---------------------------------------------------------------- misc

    private fun buildContentDescription(model: Model): String {
        val parts = model.completed.filter { it.isNotBlank() }.takeLast(MAX_COMPLETED)
            .map { "Done: $it" } + listOf(model.current.trim()).filter { it.isNotEmpty() }
        return parts.joinToString(". ")
    }

    private fun pillDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(2f).toFloat()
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
        const val PULSE_MS = 750L
        const val ELLIPSIS_MS = 450L
        val ELLIPSIS_FRAMES = listOf("", ".", "..", "…")
    }
}
