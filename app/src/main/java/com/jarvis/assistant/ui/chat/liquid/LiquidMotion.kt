package com.jarvis.assistant.ui.chat.liquid

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.TimeInterpolator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import com.jarvis.assistant.ui.chat.GlassMotion

/**
 * Motion for the ChatBox liquid glass. Messages land like drops of liquid with hardware-layered spring settle,
 * directional pivot tilt, and stagger polish. Skips cleanly when system animations are off.
 */
object LiquidMotion {

    private val tagArrive = "liquid_arrive".hashCode()
    private val tagArriveLayer = "liquid_arrive_layer".hashCode()
    private val tagStaggerAlpha = "liquid_stagger_alpha".hashCode()
    private val spring = TimeInterpolator { LiquidMath.spring(it) }
    private val decelerate = PathInterpolator(0.2f, 0f, 0f, 1f)

    /**
     * A message arrives: it rises with a damped-spring settle, scales up from its bottom edge with directional tilt.
     * [fade] is off when the list's own animator already handles alpha fade.
     */
    fun arrive(view: View, fade: Boolean, riseDp: Float = 30f, side: Int = 0): Animator? {
        if (!GlassMotion.animationsOn(view)) return null
        val d = view.resources.displayMetrics.density
        settle(view)

        if (view.getTag(tagArriveLayer) == null) {
            view.setTag(tagArriveLayer, view.layerType)
        }
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        // The message grows out of the side it belongs to: your words from the right, JARVIS' from the left.
        view.pivotX = when {
            side > 0 -> view.width * 0.92f
            side < 0 -> view.width * 0.08f
            else -> view.width / 2f
        }
        view.pivotY = view.height.toFloat()
        val slide = side * 14f * d
        val tilt = -side * 1.4f
        view.translationY = riseDp * d
        view.translationX = slide
        view.rotation = tilt
        view.scaleX = 0.91f
        view.scaleY = 0.93f

        val parts = ArrayList<Animator>(6)
        parts += ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, riseDp * d, 0f).apply { duration = 680L; interpolator = spring }
        parts += ObjectAnimator.ofFloat(view, View.TRANSLATION_X, slide, 0f).apply { duration = 640L; interpolator = spring }
        parts += ObjectAnimator.ofFloat(view, View.ROTATION, tilt, 0f).apply { duration = 680L; interpolator = spring }
        parts += ObjectAnimator.ofFloat(view, View.SCALE_X, 0.91f, 1f).apply { duration = 660L; interpolator = spring }
        parts += ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.93f, 1f).apply { duration = 740L; interpolator = spring }
        if (fade) parts += ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f).apply { duration = 260L; interpolator = decelerate }

        val set = AnimatorSet()
        set.playTogether(parts)
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (view.getTag(tagArrive) === set) resetTransforms(view)
            }
            override fun onAnimationCancel(animation: Animator) {
                if (view.getTag(tagArrive) === set) resetTransforms(view)
            }
        })
        view.setTag(tagArrive, set)
        set.start()
        return set
    }

    private fun resetTransforms(view: View) {
        view.setTag(tagArrive, null)
        view.translationY = 0f
        view.translationX = 0f
        view.rotation = 0f
        view.alpha = 1f
        view.scaleX = 1f
        view.scaleY = 1f
        val origLayer = view.getTag(tagArriveLayer) as? Int
        if (origLayer != null) {
            view.setTag(tagArriveLayer, null)
            view.setLayerType(origLayer, null)
        }
    }

    /** Cancels any active [arrive] transition cleanly and puts [view] back to rest without fighting trailing frames. */
    fun settle(view: View) {
        val active = view.getTag(tagArrive) as? Animator
        if (active != null) {
            view.setTag(tagArrive, null)
            active.cancel()
        }
        resetTransforms(view)
    }

    /** Brings a block of text into focus: it rises a little while its alpha comes up. Used for the first words of an answer. */
    fun focusIn(view: View, riseDp: Float = 10f) {
        if (!GlassMotion.animationsOn(view)) return
        val d = view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = riseDp * d
        view.animate().withLayer().alpha(1f).translationY(0f).setDuration(380L).setInterpolator(decelerate).start()
    }

    /** Children come in one after another, each rising and settling with a spring. Used for the welcome screen. */
    fun staggerIn(views: List<View>, startDelayMs: Long = 70L, stepMs: Long = 65L, riseDp: Float = 18f) {
        views.forEachIndexed { i, v ->
            (v.getTag(tagStaggerAlpha) as? Animator)?.cancel()
            v.setTag(tagStaggerAlpha, null)
            v.animate().cancel()
            if (!GlassMotion.animationsOn(v)) {
                v.alpha = 1f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f
                return@forEachIndexed
            }
            val d = v.resources.displayMetrics.density
            val delay = startDelayMs + stepMs * i
            v.alpha = 0f
            v.translationY = riseDp * d
            v.scaleX = 0.96f
            v.scaleY = 0.96f
            val alphaAnim = ObjectAnimator.ofFloat(v, View.ALPHA, 0f, 1f).apply {
                startDelay = delay
                duration = 300L
                interpolator = decelerate
                start()
            }
            v.setTag(tagStaggerAlpha, alphaAnim)
            v.animate().withLayer().translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(delay).setDuration(580L).setInterpolator(spring).start()
        }
    }

    /** The top bar floats down into place with a springy settle when the chat opens. */
    fun headerIn(view: View, dropDp: Float = 20f) {
        if (!GlassMotion.animationsOn(view)) return
        val d = view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = -dropDp * d
        view.animate().withLayer().alpha(1f).translationY(0f).setStartDelay(30L).setDuration(640L).setInterpolator(spring)
            .withEndAction { view.alpha = 1f; view.translationY = 0f }.start()
    }

    /** A finger on the view presses the glass in; letting go springs it back. Never consumes the touch, so clicks still work. */
    @SuppressLint("ClickableViewAccessibility")
    fun pressFeel(view: View) {
        view.setOnTouchListener { v, e ->
            if (!GlassMotion.animationsOn(v)) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.965f).scaleY(0.965f).setStartDelay(0L).setDuration(110L).setInterpolator(decelerate).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setStartDelay(0L).setDuration(420L).setInterpolator(spring).start()
            }
            false
        }
    }
}
