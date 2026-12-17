package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.graphics.drawable.TransitionDrawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * Spring motion helpers for the premium composer, as extension functions the
 * parent can wire in one line each:
 *
 *  - [premiumTap] — tactile squash-and-overshoot on any composer key
 *    (attach / voice / send / stop). Never consumes the touch, so existing
 *    click listeners keep working. Install once; do not combine with a
 *    custom OnTouchListener on the same view.
 *  - [premiumPressPulse] — one-shot version for programmatic feedback.
 *  - [animateComposerFocus] — focus/active state: crossfades the composer
 *    surface drawable while the whole deck springs up a breath and its
 *    elevation (soft glow shadow) deepens; reverses cleanly on blur.
 *  - [crossfadeBackground] — the drawable crossfade on its own.
 *  - [morphIcon] — send ⇄ stop (or mic ⇄ send) icon morph: the glyph
 *    shrinks, twists a few degrees and springs back as the new one.
 *  - [animateSendState] — enabled/disabled send-key presence.
 *  - [premiumEnter] / [premiumExit] — deck-level arrive/depart.
 *
 * Every helper honours the system animation setting via
 * [GlassMotion.animationsOn] (applying the end state instantly instead),
 * is safe on detached views, and cancels its own previous animation so
 * rapid state flips never stack. No colours are touched here — drawables
 * carry the theme (AGENTS.md rule 1).
 */

// Tag keys MUST be application-specific resource ids: View.setTag(int, ...)
// throws IllegalArgumentException for arbitrary ints (e.g. string hashes
// whose top byte is < 2). Declared in res/values/ids_chatbox.xml.
private val tagTapInstalled = com.jarvis.assistant.R.id.tag_premium_composer_tap
private val tagSprings = com.jarvis.assistant.R.id.tag_premium_composer_springs
private val tagFocusAnimator = com.jarvis.assistant.R.id.tag_premium_composer_focus
private val tagMorphAnimator = com.jarvis.assistant.R.id.tag_premium_composer_morph

private val easeOut = PathInterpolator(0.16f, 1f, 0.3f, 1f)

/** Uniform scale property so X/Y can never drift apart mid-spring. */
private val SCALE = object : FloatPropertyCompat<View>("premiumScale") {
    override fun getValue(view: View): Float = view.scaleX
    override fun setValue(view: View, value: Float) {
        view.scaleX = value
        view.scaleY = value
    }
}

private val ALPHA = object : FloatPropertyCompat<View>("premiumAlpha") {
    override fun getValue(view: View): Float = view.alpha
    override fun setValue(view: View, value: Float) {
        view.alpha = value
    }
}

private val ROTATION = object : FloatPropertyCompat<View>("premiumRotation") {
    override fun getValue(view: View): Float = view.rotation
    override fun setValue(view: View, value: Float) {
        view.rotation = value
    }
}

/** Springs [property] to [target], cancelling any spring already driving it. */
private fun View.springTo(
    property: FloatPropertyCompat<View>,
    target: Float,
    stiffness: Float = SpringForce.STIFFNESS_MEDIUM,
    damping: Float = 0.62f,
    onEnd: (() -> Unit)? = null
) {
    @Suppress("UNCHECKED_CAST")
    val springs = (getTag(tagSprings) as? MutableMap<Int, SpringAnimation>)
        ?: mutableMapOf<Int, SpringAnimation>().also { setTag(tagSprings, it) }
    springs.remove(System.identityHashCode(property))?.cancel()
    if (!GlassMotion.animationsOn(this) || !isAttachedToWindow) {
        property.setValue(this, target)
        onEnd?.invoke()
        return
    }
    val anim = SpringAnimation(this, property).apply {
        spring = SpringForce(target).apply {
            this.stiffness = stiffness
            dampingRatio = damping
        }
        addEndListener(object : DynamicAnimation.OnAnimationEndListener {
            override fun onAnimationEnd(
                animation: DynamicAnimation<out DynamicAnimation<*>>,
                canceled: Boolean,
                value: Float,
                velocity: Float
            ) {
                if (!canceled) onEnd?.invoke()
            }
        })
    }
    springs[System.identityHashCode(property)] = anim
    anim.start()
}

/** Cancels every premium spring running on this view (e.g. before recycling it). */
fun View.cancelPremiumMotion() {
    @Suppress("UNCHECKED_CAST")
    (getTag(tagSprings) as? MutableMap<Int, SpringAnimation>)?.values?.forEach { it.cancel() }
    (getTag(tagFocusAnimator) as? ValueAnimator)?.cancel()
    (getTag(tagMorphAnimator) as? ValueAnimator)?.cancel()
    animate().cancel()
}

// ---- tap feedback -----------------------------------------------------------

/**
 * Installs spring tap feedback: squash to [pressedScale] on touch-down,
 * overshoot back to rest on release/cancel. Returns false from the touch
 * listener throughout, so clicks, ripples and accessibility are untouched.
 * Safe to call repeatedly — only the first call installs.
 */
fun View.premiumTap(pressedScale: Float = 0.90f) {
    if (getTag(tagTapInstalled) == true) return
    setTag(tagTapInstalled, true)
    setOnTouchListener { v, event ->
        if (GlassMotion.animationsOn(v)) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.springTo(SCALE, pressedScale, SpringForce.STIFFNESS_HIGH, 0.85f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.springTo(SCALE, 1f, SpringForce.STIFFNESS_MEDIUM, 0.52f)
            }
        }
        false
    }
}

/** One-shot squash-and-overshoot pulse, for state changes without a touch. */
fun View.premiumPressPulse(fromScale: Float = 0.88f) {
    if (!GlassMotion.animationsOn(this) || !isAttachedToWindow) return
    SCALE.setValue(this, fromScale)
    springTo(SCALE, 1f, SpringForce.STIFFNESS_MEDIUM, 0.5f)
}

// ---- composer focus / active state -------------------------------------------

/**
 * Crossfades this view's background to [toRes] over [durationMs]. Handles
 * being called mid-crossfade (the in-flight target becomes the new start),
 * so focus flapping never flashes the wrong surface.
 */
fun View.crossfadeBackground(@DrawableRes toRes: Int, durationMs: Long = 240L) {
    val to = ContextCompat.getDrawable(context, toRes) ?: return
    val current = background
    val from = when (current) {
        is TransitionDrawable -> current.getDrawable(current.numberOfLayers - 1)
        else -> current
    }
    if (from == null || !GlassMotion.animationsOn(this) || !isAttachedToWindow) {
        background = to
        return
    }
    val transition = TransitionDrawable(arrayOf(from, to)).apply {
        isCrossFadeEnabled = true
    }
    background = transition
    transition.startTransition(durationMs.toInt())
}

/**
 * The composer's focus/active choreography in one call: surface crossfade
 * ([idleRes] ⇄ [activeRes]), a barely-there spring lift, and a deepening
 * elevation so the active deck floats on a softer, larger glow shadow.
 * Call with `true` on focus/typing, `false` on blur/idle.
 */
fun View.animateComposerFocus(
    active: Boolean,
    @DrawableRes idleRes: Int,
    @DrawableRes activeRes: Int,
    idleElevationDp: Float = 8f,
    activeElevationDp: Float = 16f
) {
    crossfadeBackground(if (active) activeRes else idleRes)
    springTo(SCALE, if (active) 1.012f else 1f, SpringForce.STIFFNESS_LOW, 0.78f)

    (getTag(tagFocusAnimator) as? ValueAnimator)?.cancel()
    val density = resources.displayMetrics.density
    val targetElevation = (if (active) activeElevationDp else idleElevationDp) * density
    if (!GlassMotion.animationsOn(this) || !isAttachedToWindow) {
        elevation = targetElevation
        return
    }
    val animator = ValueAnimator.ofFloat(elevation, targetElevation).apply {
        duration = 300L
        interpolator = easeOut
        addUpdateListener { elevation = it.animatedValue as Float }
    }
    setTag(tagFocusAnimator, animator)
    animator.start()
}

// ---- send key -----------------------------------------------------------------

/**
 * Morphs this button's glyph to [toRes]: shrink + slight twist out, swap at
 * the bottom, spring back with overshoot. Built for send ⇄ stop, where the
 * disc stays put and only the glyph transforms. [tint] is applied at the
 * swap moment when non-null.
 */
fun ImageButton.morphIcon(@DrawableRes toRes: Int, tint: Int? = null) {
    if (!GlassMotion.animationsOn(this) || !isAttachedToWindow) {
        setImageResource(toRes)
        tint?.let { imageTintList = android.content.res.ColorStateList.valueOf(it) }
        SCALE.setValue(this, 1f)
        rotation = 0f
        alpha = 1f
        return
    }
    (getTag(tagMorphAnimator) as? ValueAnimator)?.cancel()
    cancelPremiumMotion()
    val out = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 130L
        interpolator = easeOut
        addUpdateListener {
            val f = it.animatedValue as Float
            SCALE.setValue(this@morphIcon, 1f - 0.45f * f)
            rotation = -14f * f
            alpha = 1f - 0.55f * f
        }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: android.animation.Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (cancelled) return
                setImageResource(toRes)
                tint?.let { imageTintList = android.content.res.ColorStateList.valueOf(it) }
                rotation = 14f
                springTo(SCALE, 1f, SpringForce.STIFFNESS_MEDIUM, 0.5f)
                springTo(ROTATION, 0f, SpringForce.STIFFNESS_MEDIUM, 0.62f)
                springTo(ALPHA, 1f, SpringForce.STIFFNESS_MEDIUM, 0.9f)
            }
        })
    }
    setTag(tagMorphAnimator, out)
    out.start()
}

/**
 * Send-key presence for empty ⇄ ready text: disabled rests smaller and
 * translucent, enabled springs to full presence with a hint of overshoot.
 * Only visual — the caller still owns isEnabled / clickability.
 */
fun View.animateSendState(enabled: Boolean) {
    springTo(SCALE, if (enabled) 1f else 0.92f, SpringForce.STIFFNESS_MEDIUM, 0.58f)
    springTo(ALPHA, if (enabled) 1f else 0.45f, SpringForce.STIFFNESS_MEDIUM, 0.9f)
}

// ---- deck enter / exit ----------------------------------------------------------

/** The composer deck rises into place: fade + lift + settle, spring-driven. */
fun View.premiumEnter(delayMs: Long = 0L) {
    visibility = View.VISIBLE
    if (!GlassMotion.animationsOn(this) || !isAttachedToWindow) {
        alpha = 1f
        translationY = 0f
        SCALE.setValue(this, 1f)
        return
    }
    val density = resources.displayMetrics.density
    alpha = 0f
    translationY = 18f * density
    SCALE.setValue(this, 0.97f)
    animate().cancel()
    animate()
        .alpha(1f)
        .translationY(0f)
        .scaleX(1f)
        .scaleY(1f)
        .setStartDelay(delayMs)
        .setDuration(420L)
        .setInterpolator(easeOut)
        .start()
}

/** The deck sinks away and is set GONE; [onGone] fires after it settles. */
fun View.premiumExit(onGone: (() -> Unit)? = null) {
    if (!GlassMotion.animationsOn(this) || !isAttachedToWindow || visibility != View.VISIBLE) {
        visibility = View.GONE
        alpha = 1f
        translationY = 0f
        SCALE.setValue(this, 1f)
        onGone?.invoke()
        return
    }
    val density = resources.displayMetrics.density
    animate().cancel()
    animate()
        .alpha(0f)
        .translationY(14f * density)
        .scaleX(0.97f)
        .scaleY(0.97f)
        .setDuration(240L)
        .setInterpolator(easeOut)
        .withEndAction {
            visibility = View.GONE
            alpha = 1f
            translationY = 0f
            SCALE.setValue(this, 1f)
            onGone?.invoke()
        }
        .start()
}

/** Keeps [ImageView] scale-type expectations explicit for morphing glyphs. */
fun ImageButton.prepareForMorph() {
    scaleType = ImageView.ScaleType.CENTER_INSIDE
}
