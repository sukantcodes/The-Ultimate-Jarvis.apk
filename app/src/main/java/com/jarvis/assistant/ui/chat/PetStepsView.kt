package com.jarvis.assistant.ui.chat

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import kotlin.math.roundToInt

/**
 * Live work steps under the centred pet, Muse-style: small, clean,
 * centred emoji lines — no big deck, no WORKING header, no percent
 * chip, no progress bar. Each step carries the emoji that fits it
 * (search, read, write, code, check...), finished steps sit muted
 * above the live current step with its animated ellipsis, and the
 * whole block hugs its text (capped 320dp). Theme colours only
 * (zero static hex). The card EMERGES from inside the pet circle
 * above it (tucked behind the pet, scaled down toward the pet
 * centre, easing down + out as it fades in) and collapses
 * back INTO the pet when done — never a plain fade in place.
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
    private var emergeAnimator: ValueAnimator? = null
    private var hairlineAnimator: ValueAnimator? = null
    private var indeterminateAnimator: ValueAnimator? = null
    private var indeterminateFraction = 0f
    private var displayedPercent = -1
    private var startedAtMs = 0L
    private var lastHeaderStatus: Status? = null
    private var collapsing = false
    /** Pet sync: 0 at rest, 1 at the gentle mid-emerge swell. */
    var onPetSync: ((Float) -> Unit)? = null
    private var motionGeneration = 0

    private val ellipsisHandler = Handler(Looper.getMainLooper())
    private var ellipsisTick = 0
    private val ellipsisRunnable = object : Runnable {
        override fun run() {
            val model = currentModel ?: return
            if (model.status != Status.RUNNING || visibility != VISIBLE) return
            ellipsisTick = (ellipsisTick + 1) % ELLIPSIS_FRAMES.size
            currentLabel?.text = runningText(currentBase, ellipsisTick)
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
        setPadding(dp(16f), dp(6f), dp(16f), dp(9f))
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
        // Muse-style: the written steps ARE the display. The old deck
        // chrome (WORKING header, percent chip, divider, progress bar)
        // stays built for state bookkeeping but is never shown; the
        // percentage still lives in the essentials bar below.
        header.visibility = View.GONE
        divider.visibility = View.GONE
        hairlineTrack.visibility = View.GONE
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
        val collapsingBeforeRender = collapsing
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
        val wasCollapsing = collapsingBeforeRender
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
            resetTransform()
            alpha = 1f
            requestLayout()
            return
        }
        // Fresh appearance (or reversing a collapse into the pet):
        // emerge from inside the pet circle. Step-to-step changes
        // while already out keep the plain size ease, no re-emerge.
        val emerge = wasGone || wasCollapsing || emergeAnimator?.isRunning == true
        if (wasGone) tuckIntoPet(targetWidth)
        animateSize(
            fromWidth = if (wasGone) targetWidth else startWidth,
            toWidth = targetWidth,
            fromHeight = startHeight,
            toHeight = targetHeight,
            fadeIn = wasGone,
            emerge = emerge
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
        // Capture before cancelling: the emerge end-listener resets
        // the transform, which would snap a mid-emerge card full-size.
        val startScaleX = scaleX
        val startScaleY = scaleY
        val startTransY = translationY
        val startAlpha = alpha
        motionGeneration++
        val generation = motionGeneration
        heightAnimator?.cancel()
        emergeAnimator?.cancel()
        if (startHeight <= 0 || !GlassMotion.animationsOn(this)) {
            resetCollapsed()
            return
        }
        // Collapse back INTO the pet: slide up behind the circle
        // while shrinking toward its centre and fading, height
        // easing shut alongside so the header never jumps.
        pivotX = width / 2f
        pivotY = 0f
        translationZ = TUCKED_Z
        layoutParams = layoutParams.apply { height = startHeight }
        setLayerType(LAYER_TYPE_HARDWARE, null)
        heightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = COLLAPSE_MS
            interpolator = COLLAPSE_EASING
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                layoutParams = layoutParams.apply {
                    height = (startHeight * (1f - t)).roundToInt()
                }
                scaleX = startScaleX + (TUCKED_SCALE_X - startScaleX) * t
                scaleY = startScaleY + (TUCKED_SCALE_Y - startScaleY) * t
                translationY = startTransY + (tuckedTranslationY() - startTransY) * t
                // Alpha holds a touch longer than the shrink, then
                // melts away — no sudden blink at either end.
                alpha = startAlpha * (1f - smoothStep(0.12f, 0.96f, t))
                onPetSync?.invoke(kotlin.math.sin(Math.PI * t).toFloat() * 0.6f)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (generation != motionGeneration) return
                    setLayerType(LAYER_TYPE_NONE, null)
                    onPetSync?.invoke(0f)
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
        emergeAnimator?.cancel()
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
            cornerRadius = dp(16f).toFloat()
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
            lines.addView(completedRow(label, fade, index))
        }
        if (model.current.isNotBlank()) {
            lines.addView(currentRow(model))
        }
    }

    private fun completedRow(label: String, fade: Float, index: Int = 0): View {
        val row = rowLayout()
        // Filled success tick circle — unmistakably done at a glance.
        val tick = TextView(context).apply {
            text = stepEmoji(label, Status.DONE)
            textSize = 15f
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        val text = TextView(context).apply {
            text = label
            textSize = 14.5f
            setSingleLine(false)
            maxLines = Int.MAX_VALUE
            ellipsize = null
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
            setTextColor(ChatThemeColors.textMuted(context))
            includeFontPadding = false
            typeface = font(R.font.jarvis_sans)
        }
        row.addView(tick, LayoutParams(dp(26f), dp(24f)).apply {
            marginEnd = dp(9f)
            gravity = Gravity.TOP
        })
        row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.TOP
            topMargin = dp(2f)
        })
        row.alpha = 0f
        row.translationY = dp(2f).toFloat()
        row.animate().alpha(fade).translationY(0f).setDuration(FADE_MS)
            .setStartDelay(index * ROW_STAGGER_MS)
            .setInterpolator(EMERGE_EASING).start()
        return row
    }

    private fun currentRow(model: Model): View {
        val row = rowLayout()
        val textColor = when (model.status) {
            Status.RUNNING, Status.DONE -> ChatThemeColors.textPrimary(context)
            Status.FAILED -> ChatThemeColors.error(context)
            Status.INTERRUPTED -> ChatThemeColors.textSecondary(context)
        }
        // The step's own emoji, Muse-style; while running it breathes
        // softly so the line reads alive without a big pulsing deck.
        val mark = TextView(context).apply {
            text = stepEmoji(model.current, model.status)
            textSize = 16f
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        pulseDot = mark
        row.addView(mark, LayoutParams(dp(26f), dp(24f)).apply {
            marginEnd = dp(9f)
            gravity = Gravity.TOP
        })
        if (model.status == Status.RUNNING) startPulse(mark)

        currentBase = model.current.trim().trimEnd('.', '…', ' ')
        val label = TextView(context).apply {
            text = if (model.status == Status.RUNNING) runningText(currentBase, 0) else model.current.trim()
            textSize = 15.5f
            // Full text, wrapped: a long step is never cut off with "...".
            setSingleLine(false)
            maxLines = Int.MAX_VALUE
            ellipsize = null
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
            setTextColor(textColor)
            includeFontPadding = false
            letterSpacing = 0.01f
            typeface = font(R.font.jarvis_sans_medium)
        }
        currentLabel = label
        row.addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.TOP
            topMargin = dp(2f)
        })

        // New current step rises in softly instead of swapping hard.
        row.alpha = 0f
        row.translationY = dp(2f).toFloat()
        row.animate().alpha(1f).translationY(0f).setDuration(FADE_MS)
            .setStartDelay(ROW_STAGGER_MS * 2)
            .setInterpolator(EMERGE_EASING).start()

        if (model.status == Status.RUNNING) {
            ellipsisTick = 0
            ellipsisHandler.postDelayed(ellipsisRunnable, ELLIPSIS_MS)
        }
        return row
    }

    /**
     * The running step with its animated dots. The dots are always laid out (the not-yet-shown
     * ones are transparent), so the text never re-wraps and the card height never jumps while
     * the ellipsis animates.
     */
    private fun runningText(base: String, tick: Int): CharSequence {
        val full = "$base..."
        val text = SpannableString(full)
        val shown = tick.coerceIn(0, 3)
        if (shown < 3) {
            text.setSpan(
                ForegroundColorSpan(Color.TRANSPARENT),
                base.length + shown, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return text
    }

    private fun rowLayout(): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.TOP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setPadding(0, dp(3f), 0, dp(3f))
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
        hairlineTrack.visibility = View.GONE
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
     * Small centred block hugging its longest line, Muse-style:
     * capped at the pet_steps_width dimen (320dp phone, 340dp
     * tablet) and 88% of the screen, never full-width
     * (12220 video: MATCH_PARENT children stretched the old deck
     * across the whole chat, overlapping messages).
     */
    private fun targetWidthPx(): Int {
        // 88% of the SCREEN, like the preview (max-width:88% of
        // the phone). 88% of the header was narrower than the
        // preview on normal phones (header already has 18dp
        // side margins), so steps would have ellipsised sooner
        // in the app than in the preview Sukant approved.
        val screenWidth = resources.displayMetrics.widthPixels
        val cap = resources.getDimensionPixelSize(R.dimen.pet_steps_width)
        return if (screenWidth > 0) minOf(cap, (screenWidth * 0.88f).toInt()) else cap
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
        val cap = targetWidthPx()
        measure(
            MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        return measuredWidth.coerceAtMost(cap) to measuredHeight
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
                    ChatThemeColors.sheetCardFillColor(context), 255),
                ColorUtils.setAlphaComponent(
                    ChatThemeColors.sheetCardFillColor(context), 255)
            )
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16f).toFloat()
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

    /** Tucked state: hidden up inside the pet circle. The steps top
     *  sits at the pet's foot, so translating up by ~46dp puts the
     *  card centre on the pet centre; scaling about the top-centre
     *  pivot shrinks it into the circle; negative Z keeps it behind
     *  the pet while it travels. */
    private fun tuckedTranslationY(): Float = -dp(46f).toFloat()

    private fun tuckIntoPet(targetWidth: Int) {
        pivotX = targetWidth / 2f
        pivotY = 0f
        scaleX = TUCKED_SCALE_X
        scaleY = TUCKED_SCALE_Y
        translationY = tuckedTranslationY()
        translationZ = TUCKED_Z
        alpha = 0f
    }

    private fun resetTransform() {
        scaleX = 1f
        scaleY = 1f
        translationY = 0f
        translationZ = 0f
    }

    private fun animateSize(
        fromWidth: Int,
        toWidth: Int,
        fromHeight: Int,
        toHeight: Int,
        fadeIn: Boolean,
        emerge: Boolean = false
    ) {
        // Capture before cancelling (emerge end-listener resets).
        val startScaleX = scaleX
        val startScaleY = scaleY
        val startTransY = translationY
        val startAlpha = alpha
        // Bump before cancelling so the cancelled animator's end
        // listener cannot snap the transform mid-flight.
        motionGeneration++
        val generation = motionGeneration
        heightAnimator?.cancel()
        emergeAnimator?.cancel()
        if (!GlassMotion.animationsOn(this)) {
            layoutParams = layoutParams.apply {
                width = toWidth
                height = LayoutParams.WRAP_CONTENT
            }
            resetTransform()
            alpha = 1f
            requestLayout()
            return
        }
        if (fromWidth == toWidth && fromHeight == toHeight && !fadeIn && !emerge) {
            layoutParams = layoutParams.apply {
                width = toWidth
                height = LayoutParams.WRAP_CONTENT
            }
            resetTransform()
            alpha = 1f
            requestLayout()
            return
        }
        // ONE animator drives height, width, scale, translation and
        // alpha from the same eased progress, so nothing can drift
        // out of sync (the old two-animator version ran height at
        // 460ms Decelerate against a 620ms Overshoot spring — the
        // overshoot past 1.0 plus the timing mismatch was the jerk
        // Sukant felt). Ease-out-quint style curve: fast, soft
        // start, long gentle landing, never past the target.
        if (emerge) {
            pivotX = toWidth / 2f
            pivotY = 0f
            translationZ = TUCKED_Z
        }
        layoutParams = layoutParams.apply {
            width = fromWidth
            height = fromHeight
        }
        setLayerType(LAYER_TYPE_HARDWARE, null)
        heightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (emerge) EMERGE_MS else HEIGHT_MS
            interpolator = EMERGE_EASING
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                layoutParams = layoutParams.apply {
                    width = (fromWidth + (toWidth - fromWidth) * t).roundToInt()
                    height = (fromHeight + (toHeight - fromHeight) * t).roundToInt()
                }
                if (emerge) {
                    scaleX = startScaleX + (1f - startScaleX) * t
                    scaleY = startScaleY + (1f - startScaleY) * t
                    translationY = startTransY * (1f - t)
                    // Fade in over the first ~60% with a soft
                    // smoothstep — fully present before it lands,
                    // never a hard pop at the start.
                    alpha = startAlpha +
                        (1f - startAlpha) * smoothStep(0.02f, 0.78f, t)
                    // Pet swells a touch as the card leaves it,
                    // settling back exactly as the card lands.
                    onPetSync?.invoke(kotlin.math.sin(Math.PI * t).toFloat())
                } else if (fadeIn) {
                    alpha = smoothStep(0f, 0.7f, t)
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (generation != motionGeneration) return
                    setLayerType(LAYER_TYPE_NONE, null)
                    onPetSync?.invoke(0f)
                    if (!collapsing && visibility == VISIBLE) {
                        layoutParams = layoutParams.apply {
                            width = toWidth
                            height = LayoutParams.WRAP_CONTENT
                        }
                        resetTransform()
                        alpha = 1f
                        requestLayout()
                    }
                }
            })
            start()
        }
        // Kept in sync for the mid-emerge / reversing checks in
        // render() and collapse(); the motion itself is the single
        // animator above.
        emergeAnimator = if (emerge) heightAnimator else null
    }

    /** Soft 0..1 ramp between [edge0] and [edge1] (smoothstep). */
    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun resetCollapsed() {
        collapsing = false
        visibility = GONE
        emergeAnimator?.cancel()
        resetTransform()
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

    /** The emoji that fits a step, the way Muse marks its steps. */
    private fun stepEmoji(label: String, status: Status): String {
        val t = label.lowercase()
        return when {
            status == Status.FAILED -> "⚠️"
            status == Status.INTERRUPTED -> "⏸️"
            status == Status.DONE && (t == "done" || t.startsWith("done")) -> "🎉"
            listOf("search", "dhundh", "find", "look up", "research", "brows").any { t.contains(it) } -> "🔍"
            listOf("read", "padh", "open", "dekho", "review").any { t.contains(it) } -> "📖"
            listOf("writ", "likh", "draft", "creat", "banaya", "bana").any { t.contains(it) } -> "✍️"
            listOf("code", "kotlin", "python", "script", "compile", "build").any { t.contains(it) } -> "💻"
            listOf("fix", "theek", "repair", "debug", "error").any { t.contains(it) } -> "🛠️"
            listOf("check", "test", "verif", "audit", "jaanch").any { t.contains(it) } -> "🧪"
            listOf("image", "photo", "poster", "draw", "tasveer").any { t.contains(it) } -> "🎨"
            listOf("email", "mail", "message bhej", "send").any { t.contains(it) } -> "📧"
            listOf("file", ".kt", ".html", ".css", ".js", ".md", ".xml", ".json").any { t.contains(it) } -> "📁"
            listOf("push", "deploy", "release", "publish", "upload").any { t.contains(it) } -> "🚀"
            listOf("save", "download", "store").any { t.contains(it) } -> "💾"
            listOf("delet", "remove", "hata").any { t.contains(it) } -> "🗑️"
            listOf("plan", "think", "soch", "samajh", "analy").any { t.contains(it) } -> "🧠"
            listOf("wait", "ruko", "pause").any { t.contains(it) } -> "⏳"
            status == Status.DONE -> "✅"
            else -> "✨"
        }
    }

    private companion object {
        const val MAX_COMPLETED = 2
        const val HEIGHT_MS = 540L
        const val EMERGE_MS = 920L
        const val COLLAPSE_MS = 700L
        const val TUCKED_SCALE_X = 0.68f
        const val TUCKED_SCALE_Y = 0.46f
        const val TUCKED_Z = -2f
        const val FADE_MS = 540L
        const val ROW_STAGGER_MS = 80L
        const val HAIRLINE_MS = 700L
        const val INDETERMINATE_MS = 1350L
        const val PULSE_MS = 750L
        const val ELLIPSIS_MS = 450L
        val ELLIPSIS_FRAMES = listOf("", ".", "..", "…")
        // Ease-out-quint feel: no overshoot, no jerk, long soft landing.
        val EMERGE_EASING = PathInterpolator(0.16f, 1f, 0.3f, 1f)
        // Gentle ease-in-out for melting back into the pet.
        val COLLAPSE_EASING = PathInterpolator(0.45f, 0f, 0.55f, 1f)
    }
}
