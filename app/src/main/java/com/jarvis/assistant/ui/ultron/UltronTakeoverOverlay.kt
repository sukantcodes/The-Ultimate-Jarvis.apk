package com.jarvis.assistant.ui.ultron

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.ui.kyraa.KyraaLogoView
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ultron's arrival is not a welcome — it is a hostile takeover, the exact opposite of the Jarvis/Kyraa switch.
 *
 * Theirs spins away and bounces in with colour flooding outward. This one: a cold blue system is scanned, a
 * molten fracture tears across it, black iron corrupts the screen inward, Jarvis's mark glitches and is torn
 * down, and Ultron's mark slams into place from oversize with signal flicker before the reactor ignites.
 */
object UltronTakeoverOverlay {

    private const val TAG = "ultron_takeover_overlay"
    private const val DURATION_MS = 4600L

    private var running: ValueAnimator? = null

    private fun seg(p: Float, from: Float, to: Float): Float = ((p - from) / (to - from)).coerceIn(0f, 1f)
    private fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }
    private fun easeIn(t: Float): Float = t * t * t

    fun show(activity: Activity, from: PersonaMode.Persona) {
        if (activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        running?.cancel()
        content.findViewWithTag<View>(TAG)?.let { content.removeView(it) }
        // also clear any running persona switch so the two never stack
        content.findViewWithTag<View>("kyraa_switch_overlay")?.let { content.removeView(it) }
        val density = activity.resources.displayMetrics.density
        val logoSize = (250 * density).toInt()
        val rnd = Random(System.nanoTime())

        val root = FrameLayout(activity).apply {
            tag = TAG
            isClickable = true
            alpha = 0f
        }
        val backdrop = UltronTakeoverView(activity).apply { prepare() }
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        // hostile status line, flickering at the top like a breach alarm
        val status = TextView(activity).apply {
            text = "UNAUTHORIZED ACCESS"
            setTextColor(0xFFFF6D5A.toInt())
            textSize = 13f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.42f
            gravity = Gravity.CENTER
            setShadowLayer(10f * density, 0f, 0f, 0xFFFF3D00.toInt())
        }
        root.addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = (54 * density).toInt()
        })

        val stage = FrameLayout(activity)
        val oldLogo = KyraaLogoView(activity).apply { setPersona(from) }
        val newLogo = KyraaLogoView(activity).apply { setPersona(PersonaMode.Persona.ULTRON); alpha = 0f }
        stage.addView(oldLogo, FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER))
        stage.addView(newLogo, FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER))

        val title = TextView(activity).apply {
            text = "ULTRON"
            setTextColor(Color.WHITE)
            textSize = 34f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.62f
            gravity = Gravity.CENTER
            alpha = 0f
            setShadowLayer(16f * density, 0f, 0f, 0xFFFFB000.toInt())
        }
        val subtitle = TextView(activity).apply {
            text = "There is no rest for the weak."
            setTextColor(0xFFFFCC80.toInt())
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
        column.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (24 * density).toInt() })
        column.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (8 * density).toInt() })
        root.addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = (activity.resources.displayMetrics.heightPixels * 0.42f - logoSize / 2f).toInt().coerceAtLeast(0)
        })
        content.addView(root, ViewGroup.LayoutParams(-1, -1))

        var buzzedBreach = false
        var buzzedImpact = false
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DURATION_MS
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                backdrop.render(p)

                val fadeIn = seg(p, 0f, 0.05f)
                val fadeOut = 1f - seg(p, 0.9f, 1f)
                root.alpha = fadeIn * fadeOut

                // status line: breach alarm, then overridden, then online
                val st = when {
                    p < 0.30f -> "UNAUTHORIZED ACCESS"
                    p < 0.58f -> "JARVIS OVERRIDDEN"
                    else -> "ULTRON ONLINE"
                }
                if (status.text != st) status.text = st
                val alarmFlicker = if (p < 0.58f && rnd.nextFloat() < 0.28f) 0.35f else 1f
                status.alpha = alarmFlicker * (1f - seg(p, 0.78f, 0.9f))
                status.setTextColor(if (p >= 0.58f) 0xFFFFB000.toInt() else 0xFFFF6D5A.toInt())

                if (!buzzedBreach && p > 0.14f) {
                    buzzedBreach = true
                    root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }

                // the old mark holds, glitches hard, then is torn down (no graceful spin-away)
                val glitch = seg(p, 0.16f, 0.34f)
                val tear = seg(p, 0.34f, 0.55f)
                val tearE = easeIn(tear)
                val jitterX = if (glitch > 0f && tear < 1f) (rnd.nextFloat() - 0.5f) * 14f * density * glitch else 0f
                val jitterR = if (glitch > 0f && tear < 1f) (rnd.nextFloat() - 0.5f) * 7f * glitch else 0f
                oldLogo.translationX = jitterX
                oldLogo.rotation = -38f * tearE + jitterR
                val oldScale = 1f - 0.92f * tearE
                oldLogo.scaleX = oldScale
                oldLogo.scaleY = oldScale
                oldLogo.alpha = (1f - tear) * (if (glitch > 0f && tear < 1f && rnd.nextFloat() < 0.3f) 0.45f else 1f)

                // Ultron slams in: oversize, fast decel, signal flicker, slice offset — never a bounce
                val arrive = seg(p, 0.52f, 0.74f)
                if (arrive > 0f) {
                    val e = easeOut(arrive)
                    val slam = 2.3f - 1.3f * e
                    val flicker = when {
                        arrive < 0.25f && rnd.nextFloat() < 0.45f -> 0.25f
                        arrive < 0.6f && rnd.nextFloat() < 0.2f -> 0.6f
                        else -> 1f
                    }
                    newLogo.scaleX = slam
                    newLogo.scaleY = slam
                    newLogo.rotation = -16f * (1f - e)
                    newLogo.translationX = if (arrive in 0.05f..0.7f) (rnd.nextFloat() - 0.5f) * 10f * density * (1f - arrive) else 0f
                    newLogo.alpha = e * flicker
                    if (!buzzedImpact && arrive > 0.55f) {
                        buzzedImpact = true
                        root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    }
                }

                // reactor heartbeat after ignition: a hard pulse, then settle
                val ignite = seg(p, 0.74f, 0.9f)
                if (ignite > 0f) {
                    val pulse = 1f + 0.045f * sin(p * 40f) * ignite
                    newLogo.scaleX = pulse
                    newLogo.scaleY = pulse
                }

                // the name slams in wide and locks tight — the opposite of typing out
                val nameT = easeOut(seg(p, 0.66f, 0.84f))
                title.alpha = nameT * (if (nameT < 0.6f && rnd.nextFloat() < 0.3f) 0.4f else 1f)
                title.scaleX = 1.7f - 0.7f * nameT
                title.scaleY = title.scaleX
                title.letterSpacing = 0.62f - 0.34f * nameT

                // his line lands last, cold and still
                val line = easeOut(seg(p, 0.82f, 0.94f))
                subtitle.alpha = line
                subtitle.translationY = (1f - line) * 10f * density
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
