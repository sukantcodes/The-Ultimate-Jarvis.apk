package com.jarvis.assistant.ui.chat

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R

/**
 * Gemini 4 Carbon-tuned kinetic icon choreography for task step nodes and code cards.
 * Uses smooth GPU property animations, theme-derived node rings, and crisp completion snaps.
 */
object WorkIconAnimator {

    private val TAG_ANIM = "work_icon_anim".hashCode()
    private val TAG_STATE = "work_icon_state".hashCode()
    private val TAG_ATTACH = "work_icon_attach".hashCode()
    private val TAG_FRAME_ANIM = "work_frame_anim".hashCode()

    /** Stops and resets all active property animators on [iconView] and [frameView]. */
    fun stop(iconView: ImageView, frameView: View? = null) {
        (iconView.getTag(TAG_ANIM) as? Animator)?.cancel()
        iconView.setTag(TAG_ANIM, null)
        iconView.animate().cancel()
        iconView.alpha = 1f
        iconView.scaleX = 1f
        iconView.scaleY = 1f
        iconView.rotation = 0f
        iconView.translationX = 0f
        iconView.translationY = 0f
        frameView?.let { f ->
            (f.getTag(TAG_FRAME_ANIM) as? Animator)?.cancel()
            f.setTag(TAG_FRAME_ANIM, null)
            f.animate().cancel()
            f.alpha = 1f
            f.scaleX = 1f
            f.scaleY = 1f
            f.rotation = 0f
        }
    }

    /**
     * Applies Carbon kinetic animations and theme-synchronized node framing without restarting
     * active loops on streaming token rebinds.
     */
    fun applyWorkAnimation(
        iconView: ImageView,
        frameView: View? = null,
        type: WorkActionType,
        isWriting: Boolean
    ) {
        val context = iconView.context
        val stateKey = "${type.name}:$isWriting"
        val prevState = iconView.getTag(TAG_STATE) as? String
        val alreadyRunningSame = prevState == stateKey && (
            !isWriting || iconView.getTag(TAG_ANIM) != null || !GlassMotion.animationsOn(iconView)
        )

        if (isWriting) {
            val dynamicColor = type.getDynamicColor(context)
            iconView.setImageResource(type.iconRes)
            iconView.imageTintList = ColorStateList.valueOf(dynamicColor)
            frameView?.background = frameDrawable(context, dynamicColor, active = true)

            if (alreadyRunningSame) return
            stop(iconView, frameView)
            iconView.setTag(TAG_STATE, stateKey)
            if (!GlassMotion.animationsOn(iconView)) return

            ensureDetachCleanup(iconView, frameView)
            val anim: Animator = ObjectAnimator.ofPropertyValuesHolder(
                iconView,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.70f, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.03f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1.03f)
            ).apply {
                duration = 920L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
            }
            iconView.setTag(TAG_ANIM, anim)
            anim.start()

            frameView?.let { f ->
                val pulse = ObjectAnimator.ofPropertyValuesHolder(
                    f,
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0.80f, 1f)
                ).apply {
                    duration = 920L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
                f.setTag(TAG_FRAME_ANIM, pulse)
            }
        } else {
            val wasWriting = prevState?.endsWith(":true") == true
            val successColor = ChatThemeColors.success(context)
            iconView.setImageResource(R.drawable.ic_work_check)
            iconView.imageTintList = ColorStateList.valueOf(successColor)
            frameView?.background = frameDrawable(context, successColor, active = false)

            if (alreadyRunningSame) return
            stop(iconView, frameView)
            iconView.setTag(TAG_STATE, stateKey)

            if (wasWriting && GlassMotion.animationsOn(iconView) && iconView.isAttachedToWindow) {
                iconView.scaleX = 0.82f
                iconView.scaleY = 0.82f
                iconView.alpha = 0f
                iconView.animate().withLayer()
                    .scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                    .start()
            }
        }
    }

    private fun ensureDetachCleanup(iconView: ImageView, frameView: View?) {
        if (iconView.getTag(TAG_ATTACH) != null) return
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                stop(iconView, frameView)
                iconView.setTag(TAG_STATE, null)
            }
        }
        iconView.addOnAttachStateChangeListener(listener)
        iconView.setTag(TAG_ATTACH, listener)
    }

    private fun frameDrawable(context: Context, color: Int, active: Boolean) =
        ChatThemeColors.circleDrawable(
            context = context,
            fillColor = ColorUtils.setAlphaComponent(color, if (active) (if (ChatThemeColors.isLight(context)) 40 else 36) else 24),
            strokeColor = ColorUtils.setAlphaComponent(color, if (active) 165 else 110),
            strokeWidthDp = if (active) 1.35f else 1f
        )
}
