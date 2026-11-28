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
        }
    }

    /**
     * Applies GPU-layered property animations and theme-synchronized icon framing without restarting
     * seamlessly running loops on repeated token updates.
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
            frameView?.background = frameDrawable(context, dynamicColor)

            if (alreadyRunningSame) return
            stop(iconView, frameView)
            iconView.setTag(TAG_STATE, stateKey)
            if (!GlassMotion.animationsOn(iconView)) return

            ensureDetachCleanup(iconView, frameView)
            val anim: Animator = when (type) {
                WorkActionType.FILE_CREATE -> ObjectAnimator.ofPropertyValuesHolder(
                    iconView,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.88f, 1.12f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.88f, 1.12f),
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0.65f, 1f)
                ).apply {
                    duration = 720L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = AccelerateDecelerateInterpolator()
                }
                WorkActionType.FILE_EDIT -> ObjectAnimator.ofFloat(iconView, View.ROTATION, -13f, 13f).apply {
                    duration = 440L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = AccelerateDecelerateInterpolator()
                }
                WorkActionType.TERMINAL -> ObjectAnimator.ofPropertyValuesHolder(
                    iconView,
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0.35f, 1f),
                    PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, -1.5f * iconView.resources.displayMetrics.density)
                ).apply {
                    duration = 420L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = AccelerateDecelerateInterpolator()
                }
                WorkActionType.WEB_SEARCH -> ObjectAnimator.ofFloat(iconView, View.ROTATION, 0f, 360f).apply {
                    duration = 1750L
                    interpolator = LinearInterpolator()
                    repeatCount = ValueAnimator.INFINITE
                }
                WorkActionType.FILE_READ -> {
                    val d = 2.5f * iconView.resources.displayMetrics.density
                    ObjectAnimator.ofFloat(iconView, View.TRANSLATION_X, -d, d).apply {
                        duration = 620L
                        repeatMode = ValueAnimator.REVERSE
                        repeatCount = ValueAnimator.INFINITE
                        interpolator = AccelerateDecelerateInterpolator()
                    }
                }
                WorkActionType.CODE_SYNTHESIS -> AnimatorSet().apply {
                    playTogether(
                        ObjectAnimator.ofFloat(iconView, View.ROTATION, 0f, 360f).apply {
                            duration = 3200L
                            interpolator = LinearInterpolator()
                            repeatCount = ValueAnimator.INFINITE
                        },
                        ObjectAnimator.ofPropertyValuesHolder(
                            iconView,
                            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.90f, 1.10f),
                            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.90f, 1.10f)
                        ).apply {
                            duration = 780L
                            repeatMode = ValueAnimator.REVERSE
                            repeatCount = ValueAnimator.INFINITE
                            interpolator = AccelerateDecelerateInterpolator()
                        }
                    )
                }
            }
            iconView.setTag(TAG_ANIM, anim)
            anim.start()

            frameView?.let { f ->
                val pulse = ObjectAnimator.ofPropertyValuesHolder(
                    f,
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0.62f, 1f),
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.97f, 1.04f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.97f, 1.04f)
                ).apply {
                    duration = 780L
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
            frameView?.background = frameDrawable(context, successColor)

            if (alreadyRunningSame) return
            stop(iconView, frameView)
            iconView.setTag(TAG_STATE, stateKey)

            if (wasWriting && GlassMotion.animationsOn(iconView) && iconView.isAttachedToWindow) {
                iconView.scaleX = 0.48f
                iconView.scaleY = 0.48f
                iconView.alpha = 0f
                iconView.animate().withLayer()
                    .scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(360L)
                    .setInterpolator(OvershootInterpolator(2.3f))
                    .start()
                frameView?.let { f ->
                    f.scaleX = 0.90f
                    f.scaleY = 0.90f
                    f.animate().withLayer()
                        .scaleX(1f).scaleY(1f)
                        .setDuration(380L)
                        .setInterpolator(OvershootInterpolator(1.8f))
                        .start()
                }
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

    private fun frameDrawable(context: Context, color: Int) =
        ChatThemeColors.circleDrawable(
            context = context,
            fillColor = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 32 else 28),
            strokeColor = ColorUtils.setAlphaComponent(color, 110),
            strokeWidthDp = 1f
        )
}
