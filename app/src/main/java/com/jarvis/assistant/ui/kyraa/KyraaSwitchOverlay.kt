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
    private const val DURATION_MS = 3000L

    /** The switch that is on screen right now, so a new one can replace it cleanly. */
    private var running: ValueAnimator? = null
    private var lastTo: com.jarvis.assistant.persona.PersonaMode.Persona = com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS
    private val lastFrom: com.jarvis.assistant.persona.PersonaMode.Persona get() = lastTo

    private fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }
    private fun seg(p: Float, from: Float, to: Float): Float = ((p - from) / (to - from)).coerceIn(0f, 1f)

    fun show(activity: Activity, target: com.jarvis.assistant.persona.PersonaMode.Persona) {
        showPersona(activity, target)
    }

    fun show(activity: Activity, toKyraa: Boolean) {
        showPersona(activity, if (toKyraa) com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA else com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS)
    }

    private fun showPersona(activity: Activity, target: com.jarvis.assistant.persona.PersonaMode.Persona) {
        val from = lastFrom
        lastTo = target
        val toKyraa = target == com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA
        val toUltron = target == com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON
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

        // the logos sit in the same spot; one leaves while the other arrives
        val stage = FrameLayout(activity)
        val oldLogo = KyraaLogoView(activity).apply { setPersona(from) }
        val newLogo = KyraaLogoView(activity).apply { setPersona(target); alpha = 0f; scaleX = 0.2f; scaleY = 0.2f }
        stage.addView(oldLogo, FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER))
        stage.addView(newLogo, FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER))

        val name = when (target) {
            com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA -> "KYRAA"
            com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON -> "ULTRON"
            com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS -> "JARVIS"
        }
        val title = TextView(activity).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 30f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.5f
            gravity = Gravity.CENTER
            setShadowLayer(14f * density, 0f, 0f, when (target) {
                com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA -> 0xFFFF5FA2.toInt()
                com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON -> 0xFFFFB000.toInt()
                com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS -> 0xFF35D6FF.toInt()
            })
        }
        val subtitle = TextView(activity).apply {
            text = when (target) {
                com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA -> "Aa gayi main, jaan"
                com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON -> "There is no rest for the weak."
                com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS -> "Back with you, sir"
            }
            setTextColor(when (target) {
                com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA -> 0xFFFFC2DB.toInt()
                com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON -> 0xFFFFCC80.toInt()
                com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS -> 0xFFA8EAFF.toInt()
            })
            textSize = 15f
            typeface = JarvisFonts.displayMedium
            gravity = Gravity.CENTER
            alpha = 0f
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        column.addView(stage, LinearLayout.LayoutParams(logoSize, logoSize))
        column.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (22 * density).toInt() })
        column.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (8 * density).toInt() })
        root.addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            // the logo centre matches the backdrop's focal point
            topMargin = (activity.resources.displayMetrics.heightPixels * 0.42f - logoSize / 2f).toInt().coerceAtLeast(0)
        })
        content.addView(root, ViewGroup.LayoutParams(-1, -1))
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

        val overshoot = OvershootInterpolator(1.7f)
        var buzzed = false
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DURATION_MS
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                backdrop.render(p)

                // fade the whole scene in at the start and dissolve it at the end
                val fadeIn = seg(p, 0f, 0.08f)
                val fadeOut = 1f - seg(p, 0.88f, 1f)
                root.alpha = fadeIn * fadeOut
                val grow = 1f + 0.07f * seg(p, 0.88f, 1f)
                column.scaleX = grow; column.scaleY = grow

                // old mark spins away and shrinks
                val leave = easeOut(seg(p, 0.02f, 0.38f))
                oldLogo.scaleX = 1f - 0.85f * leave
                oldLogo.scaleY = oldLogo.scaleX
                oldLogo.rotation = -200f * leave
                oldLogo.alpha = 1f - leave

                // new mark spins in with a bounce
                val arrive = seg(p, 0.22f, 0.66f)
                val s = 0.2f + 0.8f * overshoot.getInterpolation(arrive)
                newLogo.scaleX = s
                newLogo.scaleY = s
                newLogo.rotation = 220f * (1f - easeOut(arrive))
                newLogo.alpha = easeOut(seg(p, 0.22f, 0.4f))

                if (!buzzed && p > 0.3f) {
                    buzzed = true
                    root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                }

                // the name types itself out and the spacing tightens
                val typed = seg(p, 0.5f, 0.76f)
                val count = ceil(name.length * typed).toInt().coerceIn(0, name.length)
                title.text = name.substring(0, count)
                title.letterSpacing = 0.5f - 0.32f * easeOut(typed)
                title.alpha = if (count == 0) 0f else 1f

                // the line fades up
                val line = easeOut(seg(p, 0.66f, 0.84f))
                subtitle.alpha = line
                subtitle.translationY = (1f - line) * 14f * density
            }
            start()
        }
        running = animator
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) {
                (root.parent as? ViewGroup)?.removeView(root)
                if (running === animator) running = null
            }
            override fun onAnimationCancel(a: android.animation.Animator) {
                (root.parent as? ViewGroup)?.removeView(root)
            }
        })
    }
}
