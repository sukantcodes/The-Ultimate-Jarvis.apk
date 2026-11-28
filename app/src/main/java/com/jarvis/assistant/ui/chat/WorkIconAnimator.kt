package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.RotateAnimation
import android.view.animation.ScaleAnimation
import android.view.animation.TranslateAnimation
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R

object WorkIconAnimator {

    /**
     * Applies the distinct reactive work icon, theme-synchronized oval frame, and animation to the target ImageView.
     */
    fun applyWorkAnimation(
        iconView: ImageView,
        frameView: View? = null,
        type: WorkActionType,
        isWriting: Boolean
    ) {
        val context = iconView.context
        iconView.clearAnimation()
        frameView?.clearAnimation()

        if (isWriting) {
            val dynamicColor = type.getDynamicColor(context)
            iconView.setImageResource(type.iconRes)
            iconView.imageTintList = ColorStateList.valueOf(dynamicColor)
            frameView?.background = frameDrawable(context, dynamicColor)

            val anim: Animation = when (type) {
                WorkActionType.FILE_CREATE -> {
                    AnimationSet(true).apply {
                        addAnimation(ScaleAnimation(
                            0.88f, 1.12f, 0.88f, 1.12f,
                            Animation.RELATIVE_TO_SELF, 0.5f,
                            Animation.RELATIVE_TO_SELF, 0.5f
                        ).apply {
                            duration = 750
                            repeatMode = Animation.REVERSE
                            repeatCount = Animation.INFINITE
                        })
                        addAnimation(AlphaAnimation(0.6f, 1.0f).apply {
                            duration = 750
                            repeatMode = Animation.REVERSE
                            repeatCount = Animation.INFINITE
                        })
                    }
                }
                WorkActionType.FILE_EDIT -> {
                    RotateAnimation(
                        -14f, 14f,
                        Animation.RELATIVE_TO_SELF, 0.5f,
                        Animation.RELATIVE_TO_SELF, 0.5f
                    ).apply {
                        duration = 450
                        repeatMode = Animation.REVERSE
                        repeatCount = Animation.INFINITE
                    }
                }
                WorkActionType.TERMINAL -> {
                    AlphaAnimation(0.25f, 1.0f).apply {
                        duration = 400
                        repeatMode = Animation.REVERSE
                        repeatCount = Animation.INFINITE
                    }
                }
                WorkActionType.WEB_SEARCH -> {
                    RotateAnimation(
                        0f, 360f,
                        Animation.RELATIVE_TO_SELF, 0.5f,
                        Animation.RELATIVE_TO_SELF, 0.5f
                    ).apply {
                        duration = 1800
                        interpolator = LinearInterpolator()
                        repeatCount = Animation.INFINITE
                    }
                }
                WorkActionType.FILE_READ -> {
                    TranslateAnimation(
                        Animation.RELATIVE_TO_SELF, -0.15f,
                        Animation.RELATIVE_TO_SELF, 0.15f,
                        Animation.RELATIVE_TO_SELF, 0f,
                        Animation.RELATIVE_TO_SELF, 0f
                    ).apply {
                        duration = 600
                        repeatMode = Animation.REVERSE
                        repeatCount = Animation.INFINITE
                    }
                }
                WorkActionType.CODE_SYNTHESIS -> {
                    AnimationSet(true).apply {
                        addAnimation(RotateAnimation(
                            0f, 360f,
                            Animation.RELATIVE_TO_SELF, 0.5f,
                            Animation.RELATIVE_TO_SELF, 0.5f
                        ).apply {
                            duration = 3200
                            interpolator = LinearInterpolator()
                            repeatCount = Animation.INFINITE
                        })
                        addAnimation(ScaleAnimation(
                            0.90f, 1.10f, 0.90f, 1.10f,
                            Animation.RELATIVE_TO_SELF, 0.5f,
                            Animation.RELATIVE_TO_SELF, 0.5f
                        ).apply {
                            duration = 800
                            repeatMode = Animation.REVERSE
                            repeatCount = Animation.INFINITE
                        })
                    }
                }
            }

            iconView.startAnimation(anim)

            val framePulse = AlphaAnimation(0.55f, 1.0f).apply {
                duration = 800
                repeatMode = Animation.REVERSE
                repeatCount = Animation.INFINITE
            }
            frameView?.startAnimation(framePulse)

        } else {
            val successColor = ChatThemeColors.success(context)
            iconView.setImageResource(R.drawable.ic_work_check)
            iconView.imageTintList = ColorStateList.valueOf(successColor)
            frameView?.background = frameDrawable(context, successColor)

            val popAnim = ScaleAnimation(
                0.5f, 1.0f, 0.5f, 1.0f,
                Animation.RELATIVE_TO_SELF, 0.5f,
                Animation.RELATIVE_TO_SELF, 0.5f
            ).apply {
                duration = 350
                interpolator = OvershootInterpolator(2.2f)
            }
            iconView.startAnimation(popAnim)
        }
    }

    private fun frameDrawable(context: Context, color: Int) =
        ChatThemeColors.circleDrawable(
            context = context,
            fillColor = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(context)) 32 else 28),
            strokeColor = ColorUtils.setAlphaComponent(color, 110),
            strokeWidthDp = 1f
        )
}
