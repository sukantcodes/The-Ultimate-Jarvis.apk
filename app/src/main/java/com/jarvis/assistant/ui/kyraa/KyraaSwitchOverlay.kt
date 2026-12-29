package com.jarvis.assistant.ui.kyraa

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.ceil

/**
 * The full-screen moment when the call moves between Jarvis and Kyraa. One timeline of about 3 seconds:
 * the old mark spins away and shrinks, colour floods out from the centre with rings and a burst of hearts (Kyraa) or sparks
 * (Jarvis), the new mark spins in with a bounce, the name types itself out, a line fades up, and the whole thing dissolves.
 */
object KyraaSwitchOverlay {

    private const val TAG = "kyraa_switch_overlay"
    private const val DURATION_MS = 3200L

    /** The switch that is on screen right now, so a new one can replace it cleanly. */
    private var running: ValueAnimator? = null
    private var lastTo: com.jarvis.assistant.persona.PersonaMode.Persona = com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS

    private fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }
    private fun seg(p: Float, from: Float, to: Float): Float = ((p - from) / (to - from)).coerceIn(0f, 1f)

    fun show(activity: Activity, target: com.jarvis.assistant.persona.PersonaMode.Persona, fromOverride: com.jarvis.assistant.persona.PersonaMode.Persona? = null) {
        showPersona(activity, target, fromOverride)
    }

    fun show(activity: Activity, toKyraa: Boolean) {
        showPersona(activity, if (toKyraa) com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA else com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS, null)
    }

    private fun isHindiFamilyLanguage(): Boolean {
        val lang = try {
            com.jarvis.assistant.JarvisApp.instance.preferences.language.lowercase(java.util.Locale.ROOT)
        } catch (_: Throwable) { "" }
        return lang.contains("hinglish") || lang.contains("hindi")
    }

    private fun showPersona(
        activity: Activity,
        target: com.jarvis.assistant.persona.PersonaMode.Persona,
        fromOverride: com.jarvis.assistant.persona.PersonaMode.Persona?
    ) {
        val from = fromOverride ?: lastTo
        lastTo = target
        if (activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        running?.cancel()
        content.findViewWithTag<View>(TAG)?.let { content.removeView(it) }
        val density = activity.resources.displayMetrics.density
        val logoSize = (230 * density).toInt()

        val root = FrameLayout(activity).apply {
            tag = TAG
            isClickable = true
            alpha = 0f
        }
        val backdrop = PersonaTransitionView(activity).apply { preparePersona(from, target) }
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        // Drive both logos from the single overlay animator so we never run 3 competing animators.
        val stage = FrameLayout(activity)
        val oldLogo = KyraaLogoView(activity).apply {
            setPersona(from)
            setExternalPhaseDriven(true)
        }
        val newLogo = KyraaLogoView(activity).apply {
            setPersona(target)
            setExternalPhaseDriven(true)
            alpha = 0f
            scaleX = 0.2f
            scaleY = 0.2f
        }
        stage.addView(oldLogo, FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER))
        stage.addView(newLogo, FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER))

        val name = target.display.uppercase()
        val targetPalette = com.jarvis.assistant.identity.AIIdentityRegistry.palette(target.toIdentityId())
        val hindiMode = isHindiFamilyLanguage()
        val title = TextView(activity).apply {
            text = ""
            setTextColor(targetPalette.textPrimary)
            textSize = 30f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.5f
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(activity).apply {
            text = when (target) {
                com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA -> if (hindiMode) "Aa gayi main" else "Right here with you"
                com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON -> "There is no rest for the weak."
                com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS -> "Back with you, sir"
                else -> com.jarvis.assistant.identity.AIIdentityRegistry.get(target.toIdentityId()).roleTitle
            }
            setTextColor(targetPalette.textSecondary)
            textSize = 15f
            typeface = JarvisFonts.displayMedium
            gravity = Gravity.CENTER
            alpha = 0f
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        column.addView(stage, LinearLayout.LayoutParams(logoSize, logoSize))
        column.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (22 * density).toInt() })
        column.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (8 * density).toInt() })
        root.addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = (activity.resources.displayMetrics.heightPixels * 0.42f - logoSize / 2f).toInt().coerceAtLeast(0)
        })
        content.addView(root, ViewGroup.LayoutParams(-1, -1))
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

        val overshoot = OvershootInterpolator(1.55f)
        var buzzed = false
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DURATION_MS
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                backdrop.render(p)
                val sharedPhase = (p * 0.28f) % 1f
                if (oldLogo.alpha > 0.01f) oldLogo.setPhase(sharedPhase)
                if (newLogo.alpha > 0.01f) newLogo.setPhase(sharedPhase)

                val fadeIn = easeOut(seg(p, 0f, 0.10f))
                val fadeOut = 1f - seg(p, 0.86f, 1f)
                root.alpha = fadeIn * fadeOut
                val grow = 1f + 0.06f * seg(p, 0.86f, 1f)
                column.scaleX = grow; column.scaleY = grow

                val leave = easeOut(seg(p, 0.02f, 0.36f))
                oldLogo.scaleX = 1f - 0.85f * leave
                oldLogo.scaleY = oldLogo.scaleX
                oldLogo.rotation = -180f * leave
                oldLogo.alpha = 1f - leave

                val arrive = seg(p, 0.20f, 0.64f)
                val s = 0.2f + 0.8f * overshoot.getInterpolation(arrive)
                newLogo.scaleX = s
                newLogo.scaleY = s
                newLogo.rotation = 180f * (1f - easeOut(arrive))
                newLogo.alpha = easeOut(seg(p, 0.20f, 0.38f))

                if (!buzzed && p > 0.3f) {
                    buzzed = true
                    root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                }

                val typed = seg(p, 0.46f, 0.72f)
                val count = ceil(name.length * typed).toInt().coerceIn(0, name.length)
                title.text = name.substring(0, count)
                title.letterSpacing = 0.5f - 0.32f * easeOut(typed)
                title.alpha = if (count == 0) 0f else 1f

                val line = easeOut(seg(p, 0.62f, 0.80f))
                subtitle.alpha = line
                subtitle.translationY = (1f - line) * 14f * density
            }
            start()
        }
        running = animator
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) {
                column.setLayerType(View.LAYER_TYPE_NONE, null)
                (root.parent as? ViewGroup)?.removeView(root)
                if (running === animator) running = null
            }
            override fun onAnimationCancel(a: android.animation.Animator) {
                column.setLayerType(View.LAYER_TYPE_NONE, null)
                (root.parent as? ViewGroup)?.removeView(root)
                if (running === animator) running = null
            }
        })
    }
}
