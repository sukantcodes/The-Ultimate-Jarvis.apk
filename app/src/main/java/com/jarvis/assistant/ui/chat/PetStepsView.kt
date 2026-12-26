package com.jarvis.assistant.ui.chat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import kotlin.math.roundToInt

/**
 * Live work steps attached beneath the centred pet (Muse-style):
 *  - Clean soft glass card (radius 20dp, fill alpha ~94%, hairline stroke 10/14).
 *  - Dead chrome (WORKING header, percent chip, divider, progress hairline) removed completely.
 *  - Emerges from inside the pet (720ms ease-out-quint, no overshoot) and collapses back (560ms).
 *  - Uses GPU transform + clipBounds during motion instead of mutating layoutParams per frame.
 *  - Zero static hex colors; theme attributes via [ChatThemeColors].
 */
class PetStepsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Status { RUNNING, DONE, FAILED, INTERRUPTED }

    data class Model(
        val completed: List<String>,
        val current: String,
        val percent: Int = -1,
        val status: Status = Status.RUNNING
    )

    private val lines = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.START
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private var currentModel: Model? = null
    private var currentLabel: TextView? = null
    private var currentBase: String = ""
    private var pulseDot: View? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var motionAnimator: ValueAnimator? = null
    private var collapsing = false
    private val animClipRect = Rect()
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
            ellipsisHandler.postDelayed(this, ELLIPSIS_MS)
        }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = true
        clipToPadding = true
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(dp(18f), dp(10f), dp(18f), dp(12f))
        elevation = 0f

        addView(
            lines,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        refreshBackdrop()
    }

    /** Draw [model], emerging from the pet on appearance or collapsing when null/empty. */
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
        contentDescription = buildContentDescription(model)

        if (sameWords) return

        val wasGone = visibility != VISIBLE
        val wasCollapsing = collapsingBeforeRender
        refreshBackdrop()
        rebuildLines(model)

        visibility = VISIBLE
        val (targetWidth, targetHeight) = measureTargetSize()
        if (targetHeight <= 0) {
            layoutParams = layoutParams?.apply {
                width = LayoutParams.WRAP_CONTENT
                height = LayoutParams.WRAP_CONTENT
            }
            resetTransform()
            alpha = 1f
            clipBounds = null
            requestLayout()
            return
        }
        val emerge = wasGone || wasCollapsing || motionAnimator?.isRunning == true
        layoutParams = layoutParams?.apply {
            width = targetWidth
            height = LayoutParams.WRAP_CONTENT
        }
        if (wasGone) tuckIntoPet(targetWidth)
        animateMotion(targetWidth, targetHeight, emerge = emerge, fadeIn = wasGone)
    }

    /** Collapse back into the pet (560ms, animations-on) or snap GONE immediately. */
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
        val startScaleX = scaleX
        val startScaleY = scaleY
        val startTransY = translationY
        val startAlpha = alpha
        motionGeneration++
        val generation = motionGeneration
        motionAnimator?.cancel()
        if (startHeight <= 0 || !GlassMotion.animationsOn(this)) {
            resetCollapsed()
            return
        }
        pivotX = width / 2f
        pivotY = 0f
        translationZ = TUCKED_Z
        setLayerType(LAYER_TYPE_HARDWARE, null)
        motionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = COLLAPSE_MS
            interpolator = COLLAPSE_EASING
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val clipH = (startHeight * (1f - t)).roundToInt().coerceAtLeast(1)
                animClipRect.set(0, 0, width, clipH)
                clipBounds = animClipRect
                scaleX = startScaleX + (TUCKED_SCALE_X - startScaleX) * t
                scaleY = startScaleY + (TUCKED_SCALE_Y - startScaleY) * t
                translationY = startTransY + (tuckedTranslationY() - startTransY) * t
                alpha = startAlpha * (1f - smoothStep(0.12f, 0.96f, t))
                onPetSync?.invoke(kotlin.math.sin(Math.PI * t).toFloat() * 0.6f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (generation != motionGeneration) return
                    setLayerType(LAYER_TYPE_NONE, null)
                    clipBounds = null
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
        motionAnimator?.cancel()
        clipBounds = null
        super.onDetachedFromWindow()
    }

    // ---------------------------------------------------------------- lines

    private fun isCompactHeight(): Boolean {
        val hDp = resources.configuration.screenHeightDp
        return hDp in 1..480
    }

    private fun rebuildLines(model: Model) {
        stopEllipsis()
        stopPulse()
        lines.removeAllViews()
        currentLabel = null
        pulseDot = null

        val compact = isCompactHeight()
        val fontLarge = resources.configuration.fontScale >= 1.25f
        val maxDone = if (compact) 1 else MAX_COMPLETED
        val done = model.completed.filter { it.isNotBlank() }.takeLast(maxDone)
        done.forEachIndexed { index, label ->
            val age = done.size - 1 - index
            val fade = if (age == 0) 0.75f else 0.55f
            lines.addView(completedRow(label, fade, index, compact || fontLarge))
        }
        if (model.current.isNotBlank()) {
            lines.addView(currentRow(model, compact || fontLarge))
        }
    }

    private fun completedRow(label: String, fade: Float, index: Int, ellipsizeEnd: Boolean): View {
        val row = rowLayout()
        val tick = TextView(context).apply {
            text = stepEmoji(label, Status.DONE)
            textSize = 14f
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        val text = TextView(context).apply {
            text = label
            textSize = 14f
            setSingleLine(false)
            maxLines = if (ellipsizeEnd) 1 else 2
            ellipsize = TextUtils.TruncateAt.END
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
            setTextColor(ChatThemeColors.textMuted(context))
            includeFontPadding = false
            typeface = font(R.font.jarvis_sans)
        }
        row.addView(tick, LayoutParams(dp(24f), dp(22f)).apply {
            marginEnd = dp(8f)
            gravity = Gravity.TOP
        })
        row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.TOP
            topMargin = dp(2f)
        })
        if (GlassMotion.animationsOn(this)) {
            row.alpha = 0f
            row.translationY = dp(4f).toFloat()
            row.animate().alpha(fade).translationY(0f).setDuration(MICRO_MS)
                .setStartDelay(index * ROW_STAGGER_MS)
                .setInterpolator(STANDARD_EASING).start()
        } else {
            row.alpha = fade
        }
        return row
    }

    private fun currentRow(model: Model, ellipsizeEnd: Boolean): View {
        val row = rowLayout()
        val textColor = when (model.status) {
            Status.RUNNING, Status.DONE -> ChatThemeColors.textPrimary(context)
            Status.FAILED -> ChatThemeColors.error(context)
            Status.INTERRUPTED -> ChatThemeColors.textSecondary(context)
        }
        val mark = TextView(context).apply {
            text = stepEmoji(model.current, model.status)
            textSize = 15f
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        pulseDot = mark
        row.addView(mark, LayoutParams(dp(24f), dp(22f)).apply {
            marginEnd = dp(8f)
            gravity = Gravity.TOP
        })
        if (model.status == Status.RUNNING) startPulse(mark)

        currentBase = model.current.trim().trimEnd('.', '…', ' ')
        val label = TextView(context).apply {
            text = if (model.status == Status.RUNNING) runningText(currentBase, 0) else model.current.trim()
            textSize = 15f
            setSingleLine(false)
            maxLines = if (ellipsizeEnd) 2 else 3
            ellipsize = TextUtils.TruncateAt.END
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
            setTextColor(textColor)
            includeFontPadding = false
            letterSpacing = 0.01f
            typeface = font(R.font.jarvis_sans_medium)
        }
        currentLabel = label
        row.addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.TOP
            topMargin = dp(1f)
        })

        if (GlassMotion.animationsOn(this)) {
            row.alpha = 0f
            row.translationY = dp(4f).toFloat()
            row.animate().alpha(1f).translationY(0f).setDuration(STANDARD_MS)
                .setStartDelay(ROW_STAGGER_MS)
                .setInterpolator(EMERGE_EASING).start()
        } else {
            row.alpha = 1f
        }

        if (model.status == Status.RUNNING) {
            ellipsisTick = 0
            ellipsisHandler.postDelayed(ellipsisRunnable, ELLIPSIS_MS)
        }
        return row
    }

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
        setPadding(0, dp(4f), 0, dp(4f))
    }

    // ------------------------------------------------------------ layout & animation

    private fun targetWidthPx(): Int {
        val screenWidth = resources.displayMetrics.widthPixels
        val cap = resources.getDimensionPixelSize(R.dimen.pet_steps_width)
        return if (screenWidth > 0) minOf(cap, (screenWidth * 0.88f).toInt()) else cap
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = targetWidthPx()
        val screenH = resources.displayMetrics.heightPixels
        val maxH = if (isCompactHeight() && screenH > 0) (screenH * 0.32f).toInt() else Int.MAX_VALUE
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val size = MeasureSpec.getSize(widthMeasureSpec)
        val widthSpec = when (mode) {
            MeasureSpec.EXACTLY -> MeasureSpec.makeMeasureSpec(minOf(size, cap), MeasureSpec.EXACTLY)
            MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(minOf(size, cap), MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST)
        }
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val heightSpec = if (maxH < Int.MAX_VALUE) {
            MeasureSpec.makeMeasureSpec(if (hMode == MeasureSpec.UNSPECIFIED) maxH else minOf(hSize, maxH), MeasureSpec.AT_MOST)
        } else heightMeasureSpec
        super.onMeasure(widthSpec, heightSpec)
    }

    private fun measureTargetSize(): Pair<Int, Int> {
        val cap = targetWidthPx()
        measure(
            MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        return measuredWidth.coerceAtMost(cap) to measuredHeight
    }

    /** Soft glass deck (radius 20dp, fill alpha ~94%, subtle hairline stroke 10/14). */
    private fun refreshBackdrop() {
        val light = ChatThemeColors.isLight(context)
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.sheetCardFillColor(context), 240)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20f).toFloat()
            setColor(fill)
            setStroke(
                dp(1f).coerceAtLeast(1),
                ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(context), if (light) 10 else 14)
            )
        }
    }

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
        clipBounds = null
    }

    private fun animateMotion(
        targetWidth: Int,
        targetHeight: Int,
        emerge: Boolean,
        fadeIn: Boolean
    ) {
        val startScaleX = scaleX
        val startScaleY = scaleY
        val startTransY = translationY
        val startAlpha = alpha
        motionGeneration++
        val generation = motionGeneration
        motionAnimator?.cancel()
        if (!GlassMotion.animationsOn(this)) {
            resetTransform()
            alpha = 1f
            requestLayout()
            return
        }
        if (emerge) {
            pivotX = targetWidth / 2f
            pivotY = 0f
            translationZ = TUCKED_Z
        }
        setLayerType(LAYER_TYPE_HARDWARE, null)
        motionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (emerge) EMERGE_MS else STANDARD_MS
            interpolator = if (emerge) EMERGE_EASING else STANDARD_EASING
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                if (emerge) {
                    val clipH = (targetHeight * (0.45f + 0.55f * t)).roundToInt().coerceAtLeast(1)
                    animClipRect.set(0, 0, targetWidth, clipH)
                    clipBounds = animClipRect
                    scaleX = startScaleX + (1f - startScaleX) * t
                    scaleY = startScaleY + (1f - startScaleY) * t
                    translationY = startTransY * (1f - t)
                    alpha = startAlpha + (1f - startAlpha) * smoothStep(0.02f, 0.78f, t)
                    onPetSync?.invoke(kotlin.math.sin(Math.PI * t).toFloat())
                } else if (fadeIn) {
                    alpha = smoothStep(0f, 0.7f, t)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (generation != motionGeneration) return
                    setLayerType(LAYER_TYPE_NONE, null)
                    clipBounds = null
                    onPetSync?.invoke(0f)
                    if (!collapsing && visibility == VISIBLE) {
                        resetTransform()
                        alpha = 1f
                    }
                }
            })
            start()
        }
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun resetCollapsed() {
        collapsing = false
        visibility = GONE
        resetTransform()
        alpha = 1f
        lines.removeAllViews()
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
        pulseDot?.alpha = 1f
    }

    private fun stopEllipsis() {
        ellipsisHandler.removeCallbacks(ellipsisRunnable)
    }

    private fun buildContentDescription(model: Model): String {
        val parts = model.completed.filter { it.isNotBlank() }.takeLast(MAX_COMPLETED)
            .map { "Done: $it" } + listOf(model.current.trim()).filter { it.isNotEmpty() } +
            if (model.percent in 0..100) listOf("${model.percent} percent") else emptyList()
        return parts.joinToString(". ")
    }

    private fun font(resId: Int) = try {
        ResourcesCompat.getFont(context, resId)
    } catch (_: Exception) {
        null
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).roundToInt()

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
        const val MICRO_MS = 180L
        const val STANDARD_MS = 320L
        const val EMERGE_MS = 720L
        const val COLLAPSE_MS = 560L
        const val TUCKED_SCALE_X = 0.68f
        const val TUCKED_SCALE_Y = 0.46f
        const val TUCKED_Z = -2f
        const val ROW_STAGGER_MS = 60L
        const val PULSE_MS = 750L
        const val ELLIPSIS_MS = 450L
        val ELLIPSIS_FRAMES = listOf("", ".", "..", "…")
        val EMERGE_EASING = PathInterpolator(0.16f, 1f, 0.3f, 1f)
        val STANDARD_EASING = PathInterpolator(0.2f, 0f, 0f, 1f)
        val COLLAPSE_EASING = PathInterpolator(0.2f, 0f, 0f, 1f)
    }
}
