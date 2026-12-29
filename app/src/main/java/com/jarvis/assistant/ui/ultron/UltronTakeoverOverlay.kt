package com.jarvis.assistant.ui.ultron

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.ui.kyraa.KyraaLogoView
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ultron's arrival is a hostile takeover, and it is different depending on who he takes the phone from:
 *  - from JARVIS: "System Breach" ([UltronBreachView]), loud, mechanical, violent.
 *  - from KYRAA: "Corruption" ([UltronCorruptionView]), quiet and creeping, then violent.
 * Each has its own score ([TakeoverSynth]), its own haptic pattern, its own status text and its own way for the old
 * mark to die, and both slam at the same instant: [SLAM_AT_MS] after the start, which is when his greeting is allowed to begin.
 */
object UltronTakeoverOverlay {

    private const val TAG = "ultron_takeover_overlay"
    const val BREACH_MS = 6000L
    const val CORRUPTION_MS = 5600L
    /** Both scores land their boom here. */
    const val SLAM_AT_MS = 3600L

    private var running: ValueAnimator? = null
    private var vibrator: Vibrator? = null

    private fun seg(p: Float, from: Float, to: Float): Float = ((p - from) / (to - from)).coerceIn(0f, 1f)
    private fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }
    private fun easeIn(t: Float): Float = t * t * t
    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    fun show(activity: Activity, from: PersonaMode.Persona) {
        if (activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        running?.cancel()
        content.findViewWithTag<View>(TAG)?.let { content.removeView(it) }
        content.findViewWithTag<View>("kyraa_switch_overlay")?.let { content.removeView(it) }

        val corruption = from == PersonaMode.Persona.KYRAA
        val totalMs = if (corruption) CORRUPTION_MS else BREACH_MS
        val slam = SLAM_AT_MS.toFloat() / totalMs
        val density = activity.resources.displayMetrics.density
        val logoSize = (250 * density).toInt()
        val rnd = Random(System.nanoTime())

        val root = FrameLayout(activity).apply {
            tag = TAG
            isClickable = true
            alpha = 0f
        }
        val backdrop: TakeoverBackdropView = if (corruption) UltronCorruptionView(activity) else UltronBreachView(activity)
        backdrop.prepare()
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        val status = TextView(activity).apply {
            text = if (corruption) "KYRAA ONLINE" else "UNAUTHORIZED ACCESS"
            setTextColor(if (corruption) 0xFFFF8AC0.toInt() else 0xFFFF6D5A.toInt())
            textSize = 13f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.42f
            gravity = Gravity.CENTER
        }
        root.addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = (54 * density).toInt()
        })

        val stage = FrameLayout(activity)
        val oldLogo = KyraaLogoView(activity).apply {
            setPersona(from)
            setExternalPhaseDriven(true)
        }
        val newLogo = KyraaLogoView(activity).apply {
            setPersona(PersonaMode.Persona.ULTRON)
            setExternalPhaseDriven(true)
            alpha = 0f
        }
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
        }
        val subtitle = TextView(activity).apply {
            text = if (corruption) "Sweetness was never going to save you." else "There is no rest for the weak."
            setTextColor(0xFFD2C5B4.toInt())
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
        column.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (24 * density).toInt() })
        column.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (8 * density).toInt() })
        root.addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = (activity.resources.displayMetrics.heightPixels * 0.42f - logoSize / 2f).toInt().coerceAtLeast(0)
        })
        content.addView(root, ViewGroup.LayoutParams(-1, -1))

        TakeoverSfx.play(if (corruption) TakeoverSynth.Style.CORRUPTION else TakeoverSynth.Style.BREACH)
        startHaptics(activity, corruption)

        val desat = Paint()
        var lastSat = 1f
        var buzzedImpact = false
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = totalMs
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                backdrop.render(p)
                val sharedPhase = (p * 0.45f) % 1f
                if (oldLogo.alpha > 0.01f) oldLogo.setPhase(sharedPhase)
                if (newLogo.alpha > 0.01f) newLogo.setPhase(sharedPhase)

                root.alpha = seg(p, 0f, 0.04f) * (1f - seg(p, 0.94f, 1f))

                // the screen shakes and so does everything on it
                val shake = backdrop.shakeAt(p)
                column.translationX = (rnd.nextFloat() - 0.5f) * 2f * shake * 10f * density
                column.translationY = (rnd.nextFloat() - 0.5f) * 2f * shake * 8f * density

                // status line
                if (corruption) {
                    val st = when {
                        p < 0.16f -> "KYRAA ONLINE"
                        p < 0.42f -> "SOMETHING IS WRONG"
                        p < slam -> "KYRAA CORRUPTED"
                        else -> "ULTRON ONLINE"
                    }
                    if (status.text != st) status.text = st
                    status.setTextColor(
                        when {
                            p >= slam -> 0xFFFFB000.toInt()
                            else -> blend(0xFFFF8AC0.toInt(), 0xFFFF2D3D.toInt(), seg(p, 0.12f, 0.45f))
                        }
                    )
                    status.alpha = (if (p in 0.42f..slam && rnd.nextFloat() < 0.25f) 0.4f else 1f) * (1f - seg(p, 0.82f, 0.92f))
                } else {
                    val st = when {
                        p < 0.30f -> "UNAUTHORIZED ACCESS"
                        p < slam -> "JARVIS OVERRIDDEN"
                        else -> "ULTRON ONLINE"
                    }
                    if (status.text != st) status.text = st
                    status.setTextColor(if (p >= slam) 0xFFFFB000.toInt() else 0xFFFF6D5A.toInt())
                    status.alpha = (if (p < slam && rnd.nextFloat() < 0.28f) 0.35f else 1f) * (1f - seg(p, 0.78f, 0.9f))
                }

                if (corruption) {
                    // Kyraa's mark: loses its colour, droops, then crumbles away
                    val sat = 1f - 0.92f * easeOut(seg(p, 0.12f, 0.42f))
                    if (kotlin.math.abs(sat - lastSat) > 0.02f) {
                        lastSat = sat
                        desat.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(sat) })
                        oldLogo.setLayerType(View.LAYER_TYPE_HARDWARE, desat)
                    }
                    val droop = easeOut(seg(p, 0.14f, 0.42f))
                    val crumble = easeIn(seg(p, 0.42f, slam - 0.03f))
                    val tremble = if (p > 0.42f && crumble < 1f) (rnd.nextFloat() - 0.5f) * 8f * density * crumble else 0f
                    oldLogo.translationX = tremble
                    oldLogo.translationY = 10f * density * droop + 60f * density * crumble
                    oldLogo.rotation = -4f * droop + 10f * crumble
                    val sc = 1f - 0.12f * droop - 0.3f * crumble
                    oldLogo.scaleX = sc
                    oldLogo.scaleY = sc
                    oldLogo.alpha = (1f - crumble)
                } else {
                    // Jarvis's mark: holds, glitches hard, then is torn down
                    val glitch = seg(p, 0.12f, 0.40f)
                    val tear = seg(p, 0.40f, slam - 0.02f)
                    val tearE = easeIn(tear)
                    oldLogo.translationX = if (glitch > 0f && tear < 1f) (rnd.nextFloat() - 0.5f) * 14f * density * glitch else 0f
                    oldLogo.rotation = -38f * tearE + (if (glitch > 0f && tear < 1f) (rnd.nextFloat() - 0.5f) * 7f * glitch else 0f)
                    val s = 1f - 0.92f * tearE
                    oldLogo.scaleX = s
                    oldLogo.scaleY = s
                    oldLogo.alpha = (1f - tear) * (if (glitch > 0f && tear < 1f && rnd.nextFloat() < 0.3f) 0.45f else 1f)
                }

                // Ultron arrives on the slam
                val arrive = seg(p, slam, slam + 0.18f)
                if (arrive > 0f) {
                    val e = easeOut(arrive)
                    if (corruption) {
                        val s = 0.15f + 0.85f * e + 0.3f * sin(PI.toFloat() * e) * (1f - e)
                        newLogo.scaleX = s
                        newLogo.scaleY = s
                        newLogo.rotation = 12f * (1f - e)
                        newLogo.alpha = e * (if (arrive < 0.3f && rnd.nextFloat() < 0.35f) 0.4f else 1f)
                    } else {
                        val s = 2.3f - 1.3f * e
                        newLogo.scaleX = s
                        newLogo.scaleY = s
                        newLogo.rotation = -16f * (1f - e)
                        newLogo.translationX = if (arrive in 0.05f..0.7f) (rnd.nextFloat() - 0.5f) * 10f * density * (1f - arrive) else 0f
                        newLogo.alpha = e * (if (arrive < 0.25f && rnd.nextFloat() < 0.45f) 0.25f else if (arrive < 0.6f && rnd.nextFloat() < 0.2f) 0.6f else 1f)
                    }
                    if (!buzzedImpact && arrive > 0.05f) {
                        buzzedImpact = true
                        root.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
                    }
                }
                val ignite = seg(p, slam + 0.14f, slam + 0.32f)
                if (ignite > 0f) {
                    val pulse = 1f + 0.045f * sin(p * 40f) * ignite
                    newLogo.scaleX = pulse
                    newLogo.scaleY = pulse
                }

                // his name and his line
                val nameT = easeOut(seg(p, slam + 0.08f, slam + 0.26f))
                title.alpha = nameT * (if (nameT < 0.6f && rnd.nextFloat() < 0.3f) 0.4f else 1f)
                title.scaleX = 1.7f - 0.7f * nameT
                title.scaleY = title.scaleX
                title.letterSpacing = 0.62f - 0.34f * nameT
                val line = easeOut(seg(p, slam + 0.24f, slam + 0.36f))
                subtitle.alpha = line
                subtitle.translationY = (1f - line) * 10f * density
            }
            start()
        }
        running = animator
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) {
                oldLogo.setLayerType(View.LAYER_TYPE_NONE, null)
                column.setLayerType(View.LAYER_TYPE_NONE, null)
                (root.parent as? ViewGroup)?.removeView(root)
                if (running === animator) running = null
            }

            override fun onAnimationCancel(a: android.animation.Animator) {
                oldLogo.setLayerType(View.LAYER_TYPE_NONE, null)
                column.setLayerType(View.LAYER_TYPE_NONE, null)
                (root.parent as? ViewGroup)?.removeView(root)
                TakeoverSfx.stop()
                try { vibrator?.cancel() } catch (_: Exception) {}
                if (running === animator) running = null
            }
        })
    }

    // ---------------------------------------------------------------------------------------------------------
    // Haptics: the same story as the sound, felt in the hand
    // ---------------------------------------------------------------------------------------------------------

    private class Buzz(val startMs: Long, val durMs: Long, val amp: Int)

    private fun startHaptics(activity: Activity, corruption: Boolean) {
        try {
            val v = activity.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!v.hasVibrator()) return
            vibrator = v
            val events = ArrayList<Buzz>()
            if (corruption) {
                // the heartbeat races, goes flat, then the slam
                for (b in TakeoverSynth.HEARTBEATS_S) {
                    events += Buzz((b * 1000f).toLong(), 55, 140)
                    events += Buzz((b * 1000f).toLong() + 170, 45, 90)
                }
                events += Buzz((TakeoverSynth.FLATLINE_AT_S * 1000f).toLong(), 800, 35)
            } else {
                // alarm taps, then glass cracking
                for (k in 0 until 4) events += Buzz(450L + k * 200L, 30, 110)
                events += Buzz(1500, 70, 190)
                events += Buzz(1950, 70, 190)
                events += Buzz(2450, 90, 230)
                events += Buzz(2800, 90, 230)
            }
            events += Buzz(SLAM_AT_MS, 450, 255)

            val times = ArrayList<Long>()
            val amps = ArrayList<Int>()
            var cursor = 0L
            for (e in events.sortedBy { it.startMs }) {
                val st = max(e.startMs, cursor + 15L)
                times += st - cursor
                amps += 0
                times += e.durMs
                amps += e.amp
                cursor = st + e.durMs
            }
            val effect = if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(times.toLongArray(), amps.toIntArray(), -1)
            else VibrationEffect.createWaveform(times.toLongArray(), -1)
            v.vibrate(effect)
        } catch (_: Exception) {
            // no vibration: the animation and sound carry it
        }
    }
}
