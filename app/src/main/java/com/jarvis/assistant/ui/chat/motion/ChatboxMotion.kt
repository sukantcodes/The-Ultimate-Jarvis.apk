package com.jarvis.assistant.ui.chat.motion

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.jarvis.assistant.ui.chat.GlassMotion

/**
 * The ChatBox motion language, version 2.
 *
 * The old chatbox moved things with flat fades and short slides. This replaces those concepts with a
 * coordinated system built on springs and a shared curve, so every surface in the chatbox speaks the same
 * physical language:
 *
 *  - [arrive] / [depart]: messages rise out of depth with a spring, not a tween.
 *  - [cascade]: children open one after another, each inheriting the same spring, so a reply "unfolds".
 *  - [modeShift]: the mode/accent change is a squash-and-settle, not a colour fade.
 *  - [pressRelease]: tactile squish for every control.
 *  - [breatheOnce]: a single soft pulse used for status changes, never an infinite loop.
 *
 * Every entry point honours the system animation setting via [GlassMotion.animationsOn] and is safe to call
 * on a detached view (it just applies the end state), so callers never need their own guards.
 */
object ChatboxMotion {

    /** The shared curve: a fast, confident ease-out used by all non-spring motion. */
    val easeOut = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    private const val TAG = 0x7f0e0000

    // ---- springs ----------------------------------------------------------------------------------------

    private fun spring(view: View, property: FloatPropertyCompat<View>, target: Float, stiffness: Float, damping: Float = 0.78f, start: Float? = null, onEnd: (() -> Unit)? = null): SpringAnimation? {
        if (!view.isAttachedToWindow) { property.setValue(view, target); onEnd?.invoke(); return null }
        start?.let { property.setValue(view, it) }
        val anim = SpringAnimation(view, property).apply {
            spring = SpringForce(target).apply {
                this.stiffness = stiffness
                this.dampingRatio = damping
            }
            addEndListener(object : DynamicAnimation.OnAnimationEndListener {
                override fun onAnimationEnd(animation: DynamicAnimation<out DynamicAnimation<*>>, canceled: Boolean, value: Float, velocity: Float) {
                    if (!canceled) onEnd?.invoke()
                }
            })
        }
        anim.start()
        return anim
    }

    private val ALPHA = object : FloatPropertyCompat<View>("cbAlpha") {
        override fun getValue(view: View): Float = view.alpha
        override fun setValue(view: View, value: Float) { view.alpha = value }
    }
    private val TRANSLATION_Y = object : FloatPropertyCompat<View>("cbTransY") {
        override fun getValue(view: View): Float = view.translationY
        override fun setValue(view: View, value: Float) { view.translationY = value }
    }
    private val TRANSLATION_X = object : FloatPropertyCompat<View>("cbTransX") {
        override fun getValue(view: View): Float = view.translationX
        override fun setValue(view: View, value: Float) { view.translationX = value }
    }
    private val SCALE = object : FloatPropertyCompat<View>("cbScale") {
        override fun getValue(view: View): Float = view.scaleX
        override fun setValue(view: View, value: Float) { view.scaleX = value; view.scaleY = value }
    }

    // ---- message lifecycle ----------------------------------------------------------------------------

    /**
     * A message arrives: it springs up from [riseDp] below, growing from [fromScale], fading in.
     * [side] nudges it horizontally (-1 from the left for JARVIS, +1 from the right for you) so the two
     * speakers feel like they come from different places before settling onto the same spine.
     */
    fun arrive(view: View, riseDp: Float = 22f, fromScale: Float = 0.92f, side: Int = 0, staggerMs: Long = 0L) {
        if (!GlassMotion.animationsOn(view)) { reset(view); return }
        val d = view.resources.displayMetrics.density
        view.animate().cancel()
        // The row grows from its top edge so it reads as content unfolding, not a card sliding.
        view.pivotY = 0f
        ALPHA.setValue(view, 0f)
        TRANSLATION_Y.setValue(view, riseDp * d)
        TRANSLATION_X.setValue(view, side * 16f * d)
        SCALE.setValue(view, fromScale)
        view.postDelayed({
            if (!view.isAttachedToWindow) { reset(view); return@postDelayed }
            spring(view, ALPHA, 1f, SpringForce.STIFFNESS_LOW, 0.9f)
            spring(view, TRANSLATION_Y, 0f, SpringForce.STIFFNESS_LOW)
            spring(view, TRANSLATION_X, 0f, SpringForce.STIFFNESS_LOW)
            spring(view, SCALE, 1f, SpringForce.STIFFNESS_LOW)
        }, staggerMs)
    }

    /** A reply's sections unfold in order: each child cascades in slightly after the one above it. */
    fun cascade(views: List<View>, stepMs: Long = 55L) {
        views.forEachIndexed { i, v ->
            if (v.visibility == View.VISIBLE) arrive(v, riseDp = 10f, fromScale = 0.98f, staggerMs = i * stepMs)
        }
    }

    fun depart(view: View, onGone: (() -> Unit)? = null) {
        if (!GlassMotion.animationsOn(view)) { reset(view); onGone?.invoke(); return }
        view.animate().cancel()
        view.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).translationY(-8f * view.resources.displayMetrics.density)
            .setDuration(160L).setInterpolator(easeOut)
            .withEndAction { reset(view); onGone?.invoke() }
            .start()
    }

    fun reset(view: View) {
        view.animate().cancel()
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    // ---- controls -------------------------------------------------------------------------------------

    /** Squash on touch-down, spring back on release. Installed once per view. */
    fun pressRelease(view: View) {
        if (view.getTag(TAG) != null) return
        view.setTag(TAG, true)
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(0.9f).scaleY(0.9f).alpha(0.86f).setDuration(90L).start()
                    false
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    spring(v, SCALE, 1f, SpringForce.STIFFNESS_MEDIUM, 0.55f)
                    spring(v, ALPHA, 1f, SpringForce.STIFFNESS_MEDIUM, 0.9f)
                    false
                }
                else -> false
            }
        }
    }

    /**
     * Mode / accent shift: the target squashes inward then springs back a touch wide, while the accent
     * sweeps across. Replaces the old plain colour cross-fade.
     */
    fun modeShift(target: View, fromColor: Int, toColor: Int, applyColor: (Int) -> Unit) {
        if (!GlassMotion.animationsOn(target)) { applyColor(toColor); return }
        target.animate().cancel()
        target.animate().scaleX(0.94f).scaleY(0.88f).setDuration(90L).withEndAction {
            if (!target.isAttachedToWindow) return@withEndAction
            spring(target, SCALE, 1f, SpringForce.STIFFNESS_MEDIUM, 0.5f)
        }.start()
        ValueAnimator.ofObject(android.animation.ArgbEvaluator(), fromColor, toColor).apply {
            duration = 340L
            interpolator = easeOut
            addUpdateListener { applyColor(it.animatedValue as Int) }
            start()
        }
    }

    /** One soft pulse (scale + glow via alpha) for a status change. Never loops. */
    fun breatheOnce(view: View, peak: Float = 1.06f) {
        if (!GlassMotion.animationsOn(view)) return
        view.animate().cancel()
        view.animate().scaleX(peak).scaleY(peak).setDuration(140L).withEndAction {
            if (!view.isAttachedToWindow) return@withEndAction
            spring(view, SCALE, 1f, SpringForce.STIFFNESS_MEDIUM, 0.5f)
        }.start()
    }

    /**
     * Composer lift: as the input grows or gains focus the composer rises and the send button swells,
     * like a surface catching light. [expanded] drives both directions.
     */
    fun composerLift(send: View, expanded: Boolean) {
        if (!GlassMotion.animationsOn(send)) { send.scaleX = 1f; send.scaleY = 1f; return }
        spring(send, SCALE, if (expanded) 1.08f else 1f, SpringForce.STIFFNESS_MEDIUM, 0.6f)
    }
}
