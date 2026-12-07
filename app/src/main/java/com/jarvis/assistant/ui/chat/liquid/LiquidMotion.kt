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
import com.jarvis.assistant.ui.chat.CarbonMotionMath
import com.jarvis.assistant.ui.chat.GlassMotion

/**
 * Gemini 4 Carbon ChatBox motion choreography:
 * High-precision damped spring arrivals with directional magnetic snap-in (zero cartoonish wobble),
 * crisp focus-in materializations, and tactile press responses. Respects system animation settings.
 */
object LiquidMotion {

    private val tagArrive = "liquid_arrive".hashCode()
    private val tagArriveLayer = "liquid_arrive_layer".hashCode()
    private val tagStaggerAlpha = "liquid_stagger_alpha".hashCode()
    private val carbonSpring = TimeInterpolator { CarbonMotionMath.carbonSpring(it) }
    private val carbonEaseOut = TimeInterpolator { CarbonMotionMath.carbonEaseOut(it) }
    private val pressEase = PathInterpolator(0.2f, 0f, 0f, 1f)

    /**
     * A message materializes cleanly with Carbon magnetic snap-in: crisp vertical rise + subtle directional glide
     * and focal scale settle, without exaggerated tilt rotation.
     */
    fun arrive(view: View, fade: Boolean, riseDp: Float = 16f, side: Int = 0): Animator? {
        if (!GlassMotion.animationsOn(view)) return null
        val d = view.resources.displayMetrics.density
        settle(view)

        if (view.getTag(tagArriveLayer) == null) {
            view.setTag(tagArriveLayer, view.layerType)
        }
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        view.pivotX = when {
            side > 0 -> view.width * 0.90f
            side < 0 -> view.width * 0.10f
            else -> view.width / 2f
        }
        view.pivotY = view.height.toFloat()
        val slide = side * 10f * d
        val scaleStart = if (side > 0) 0.945f else 0.968f
        view.translationY = riseDp * d
        view.translationX = slide
        view.rotation = 0f
        view.scaleX = scaleStart
        view.scaleY = scaleStart

        val durationMain = if (side > 0) 320L else 380L
        val parts = ArrayList<Animator>(5)
        parts += ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, riseDp * d, 0f).apply {
            duration = durationMain
            interpolator = carbonSpring
        }
        if (slide != 0f) {
            parts += ObjectAnimator.ofFloat(view, View.TRANSLATION_X, slide, 0f).apply {
                duration = durationMain - 20L
                interpolator = carbonEaseOut
            }
        }
        parts += ObjectAnimator.ofFloat(view, View.SCALE_X, scaleStart, 1f).apply {
            duration = durationMain
            interpolator = carbonSpring
        }
        parts += ObjectAnimator.ofFloat(view, View.SCALE_Y, scaleStart, 1f).apply {
            duration = durationMain
            interpolator = carbonSpring
        }
        if (fade) {
            parts += ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f).apply {
                duration = 210L
                interpolator = carbonEaseOut
            }
        }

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

    /** Brings the first streaming text block into focus with a crisp Carbon lift. */
    fun focusIn(view: View, riseDp: Float = 7f) {
        if (!GlassMotion.animationsOn(view)) return
        val d = view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = riseDp * d
        view.animate().withLayer().alpha(1f).translationY(0f).setDuration(250L).setInterpolator(carbonEaseOut).start()
    }

    /** Staggered Carbon cascade entrance for welcome hero elements. */
    fun staggerIn(views: List<View>, startDelayMs: Long = 35L, stepMs: Long = 45L, riseDp: Float = 14f) {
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
            v.scaleX = 0.97f
            v.scaleY = 0.97f
            val alphaAnim = ObjectAnimator.ofFloat(v, View.ALPHA, 0f, 1f).apply {
                startDelay = delay
                duration = 220L
                interpolator = carbonEaseOut
                start()
            }
            v.setTag(tagStaggerAlpha, alphaAnim)
            v.animate().withLayer().translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(delay).setDuration(360L).setInterpolator(carbonSpring).start()
        }
    }

    /** The top bar glides into place cleanly when the chat opens. */
    fun headerIn(view: View, dropDp: Float = 14f) {
        if (!GlassMotion.animationsOn(view)) return
        val d = view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = -dropDp * d
        view.animate().withLayer().alpha(1f).translationY(0f).setStartDelay(20L).setDuration(360L).setInterpolator(carbonSpring)
            .withEndAction { view.alpha = 1f; view.translationY = 0f }.start()
    }

    /** Tactile Carbon press feel: crisp compression on down and damped spring recovery on release. */
    @SuppressLint("ClickableViewAccessibility")
    fun pressFeel(view: View) {
        view.setOnTouchListener { v, e ->
            if (!GlassMotion.animationsOn(v)) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.968f).scaleY(0.968f).setStartDelay(0L).setDuration(95L).setInterpolator(pressEase).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setStartDelay(0L).setDuration(290L).setInterpolator(carbonSpring).start()
            }
            false
        }
    }
}
