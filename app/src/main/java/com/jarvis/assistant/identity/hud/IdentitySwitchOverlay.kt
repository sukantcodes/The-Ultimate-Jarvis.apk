package com.jarvis.assistant.identity.hud

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIIdentityState
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Distinct full-screen identity handoff transition overlay for the seven new AI identities.
 *
 * Every identity uses a unique transition geometry and choreography — never a recolored duplicate:
 * - VISION: Orbital plane convergence & pearl prism unfold.
 * - EDITH: Horizontal radar phosphor sweep wipe with spatial grid lock.
 * - ARES: Diagonal armored shutter slam with controlled scanline pulse.
 * - FRIDAY: Fluid violet-cyan liquid wave curtain with refraction glow.
 * - K2: Mechanical stepped iris aperture lock with segmented radial detent.
 * - HAL: Quiet concentric vignette closing to a silent crimson optical pinpoint reveal.
 * - VENOM: Sweeping organic black-crimson tendrils engulfing from corners with wet silver slash highlights.
 */
object IdentitySwitchOverlay {

    private const val TAG = "ai_identity_switch_overlay"
    private var running: ValueAnimator? = null

    fun show(activity: Activity, from: AIIdentityId, to: AIIdentityId) {
        if (activity.isFinishing || activity.isDestroyed) return
        val hudCfg = AIIdentityManager.hudSettings(activity)
        if (!hudCfg.activationEffectsEnabled) return

        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        running?.cancel()
        content.findViewWithTag<View>(TAG)?.let { content.removeView(it) }

        val targetProfile = AIIdentityRegistry.get(to)
        val fromPalette = AIIdentityRegistry.palette(from)
        val toPalette = targetProfile.palette
        val density = activity.resources.displayMetrics.density
        val hudSize = (220 * density).toInt()
        val durationMs = (targetProfile.animationConfig.transitionDurationMs / hudCfg.intensity.scale.coerceAtLeast(0.7f))
            .toLong().coerceIn(2200L, 3400L)

        val root = FrameLayout(activity).apply {
            tag = TAG
            isClickable = true
            alpha = 0f
        }

        val wipe = TransitionCanvasView(activity, fromPalette, toPalette, to).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        root.addView(wipe, FrameLayout.LayoutParams(-1, -1))

        val hudView = IdentityHudView(activity).apply {
            configure(quality = hudCfg.quality, intensity = hudCfg.intensity, audioReactiveEnabled = false, preview = false)
            setIdentity(to, playActivation = true)
            setIdentityState(AIIdentityState.ACTIVATING)
            alpha = 0f
        }

        val nameLabel = TextView(activity).apply {
            text = targetProfile.displayName
            setTextColor(toPalette.textPrimary)
            textSize = 28f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.42f
            gravity = Gravity.CENTER
            alpha = 0f
        }
        val roleLabel = TextView(activity).apply {
            text = targetProfile.roleTitle.uppercase()
            setTextColor(toPalette.textSecondary)
            textSize = 11f
            typeface = JarvisFonts.hudMedium
            letterSpacing = 0.24f
            gravity = Gravity.CENTER
            alpha = 0f
        }

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            addView(hudView, LinearLayout.LayoutParams(hudSize, hudSize))
            addView(nameLabel, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (18 * density).toInt() })
            addView(roleLabel, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (6 * density).toInt() })
        }
        root.addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        content.addView(root, ViewGroup.LayoutParams(-1, -1))
        root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                wipe.progress = p

                val fadeIn = HudMath.easeOutCubic((p / 0.14f).coerceIn(0f, 1f))
                val fadeOut = (1f - HudMath.easeInOutCubic(((p - 0.82f) / 0.18f).coerceIn(0f, 1f)))
                root.alpha = fadeIn * fadeOut

                val hudIn = HudMath.easeOutCubic(((p - 0.14f) / 0.34f).coerceIn(0f, 1f))
                hudView.alpha = hudIn
                val scale = 0.78f + 0.22f * hudIn
                hudView.scaleX = scale
                hudView.scaleY = scale

                val textIn = HudMath.easeOutCubic(((p - 0.32f) / 0.26f).coerceIn(0f, 1f))
                nameLabel.alpha = textIn
                nameLabel.letterSpacing = 0.42f - 0.20f * textIn
                roleLabel.alpha = HudMath.easeOutCubic(((p - 0.44f) / 0.24f).coerceIn(0f, 1f))
                roleLabel.translationY = (1f - roleLabel.alpha) * 10f * density
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    hudView.pauseRendering()
                    wipe.setLayerType(View.LAYER_TYPE_NONE, null)
                    column.setLayerType(View.LAYER_TYPE_NONE, null)
                    (root.parent as? ViewGroup)?.removeView(root)
                    if (running === this@apply) running = null
                }
                override fun onAnimationCancel(animation: Animator) {
                    hudView.pauseRendering()
                    wipe.setLayerType(View.LAYER_TYPE_NONE, null)
                    column.setLayerType(View.LAYER_TYPE_NONE, null)
                    (root.parent as? ViewGroup)?.removeView(root)
                    if (running === this@apply) running = null
                }
            })
            start()
        }
        running = anim
    }

    private class TransitionCanvasView(
        context: Context,
        private val fromPal: AIIdentityPalette,
        private val toPal: AIIdentityPalette,
        private val target: AIIdentityId
    ) : View(context) {
        var progress: Float = 0f
            set(value) { field = value; invalidate() }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val diag = max(w, h)
            val d = resources.displayMetrics.density
            val p = progress

            // Outgoing base wash blending into incoming identity background
            val bgMix = HudMath.blend(fromPal.background, toPal.background, HudMath.easeInOutCubic((p * 1.4f).coerceIn(0f, 1f)))
            canvas.drawColor(HudMath.withAlpha(bgMix, 0.94f))

            when (target) {
                AIIdentityId.VISION -> {
                    val ease = HudMath.easeOutCubic(p)
                    stroke.strokeWidth = d * 1.6f
                    for (i in 0 until 3) {
                        val rx = diag * 0.55f * (1f - ease * 0.55f + i * 0.08f)
                        val ry = rx * (0.28f + ease * 0.25f)
                        canvas.save()
                        canvas.translate(cx, cy)
                        canvas.rotate(-25f + i * 42f + p * 60f)
                        stroke.color = HudMath.withAlpha(if (i == 2) toPal.accent else toPal.primary, (1f - p * 0.5f) * 0.7f)
                        canvas.drawOval(-rx, -ry, rx, ry, stroke)
                        canvas.restore()
                    }
                }
                AIIdentityId.EDITH -> {
                    val sweepY = h * p
                    paint.color = HudMath.withAlpha(toPal.primary, 0.16f)
                    canvas.drawRect(0f, 0f, w, sweepY, paint)
                    stroke.strokeWidth = d * 2.5f
                    stroke.color = HudMath.withAlpha(toPal.secondary, 0.92f)
                    canvas.drawLine(0f, sweepY, w, sweepY, stroke)
                    stroke.strokeWidth = d * 0.8f
                    stroke.color = HudMath.withAlpha(toPal.primary, 0.22f)
                    val step = w / 8f
                    var x = step
                    while (x < w) { canvas.drawLine(x, 0f, x, sweepY, stroke); x += step }
                }
                AIIdentityId.ARES -> {
                    val slam = HudMath.easeOutCubic((p * 1.7f).coerceIn(0f, 1f))
                    val offset = (1f - slam) * w * 0.6f
                    paint.color = HudMath.withAlpha(toPal.primary, 0.20f)
                    path.reset()
                    path.moveTo(0f, 0f); path.lineTo(w * 0.55f - offset, 0f); path.lineTo(w * 0.35f - offset, h); path.lineTo(0f, h); path.close()
                    canvas.drawPath(path, paint)
                    path.reset()
                    path.moveTo(w, 0f); path.lineTo(w * 0.45f + offset, 0f); path.lineTo(w * 0.65f + offset, h); path.lineTo(w, h); path.close()
                    canvas.drawPath(path, paint)
                    val g = HudMath.glitchPulse(p * 3f, 1.3f)
                    if (g > 0.1f) {
                        paint.color = HudMath.withAlpha(toPal.secondary, 0.45f * g)
                        canvas.drawRect(0f, h * 0.42f, w, h * 0.42f + d * 3f, paint)
                    }
                }
                AIIdentityId.FRIDAY -> {
                    val waveY = h * (1.05f - HudMath.easeInOutCubic(p) * 1.1f)
                    path.reset()
                    path.moveTo(0f, h)
                    path.lineTo(0f, waveY)
                    path.cubicTo(w * 0.3f, waveY - sin(p * 8f) * d * 42f, w * 0.7f, waveY + cos(p * 7f) * d * 42f, w, waveY)
                    path.lineTo(w, h)
                    path.close()
                    paint.color = HudMath.withAlpha(toPal.primary, 0.26f)
                    canvas.drawPath(path, paint)
                    stroke.strokeWidth = d * 2.4f
                    stroke.color = HudMath.withAlpha(toPal.secondary, 0.78f)
                    canvas.drawPath(path, stroke)
                }
                AIIdentityId.K2 -> {
                    val detent = HudMath.servoStep((p * 1.2f).coerceIn(0f, 1f), 6)
                    val rad = min(w, h) * 0.46f * (0.4f + detent * 0.75f)
                    stroke.strokeWidth = d * 6f
                    stroke.color = HudMath.withAlpha(toPal.primary, 0.55f)
                    for (i in 0 until 8) {
                        canvas.drawArc(cx - rad, cy - rad, cx + rad, cy + rad, i * 45f + detent * 90f, 28f, false, stroke)
                    }
                }
                AIIdentityId.HAL -> {
                    val iris = min(w, h) * 0.42f * HudMath.easeOutCubic(p)
                    stroke.strokeWidth = d * 1.6f
                    stroke.color = HudMath.withAlpha(toPal.secondary, 0.55f)
                    canvas.drawCircle(cx, cy, iris, stroke)
                    paint.color = HudMath.withAlpha(toPal.primary, 0.22f * HudMath.easeOutCubic(p))
                    canvas.drawCircle(cx, cy, iris * 0.55f, paint)
                }
                AIIdentityId.VENOM -> {
                    val lunge = HudMath.easeOutCubic((p * 1.25f).coerceIn(0f, 1f))
                    val reach = diag * 0.62f * lunge
                    stroke.strokeCap = Paint.Cap.ROUND
                    for (i in 0 until 8) {
                        val a = i * (HudMath.TWO_PI / 8f) + 0.28f
                        val ox = cx + cos(a) * diag * 0.65f
                        val oy = cy + sin(a) * diag * 0.65f
                        val tx = ox - cos(a) * reach
                        val ty = oy - sin(a) * reach
                        val curl = (if (i % 2 == 0) 1f else -1f) * d * 42f * sin(p * 5f + i)
                        val mx = (ox + tx) * 0.5f - sin(a) * curl
                        val my = (oy + ty) * 0.5f + cos(a) * curl
                        path.reset()
                        path.moveTo(ox, oy)
                        path.quadTo(mx, my, tx, ty)
                        stroke.strokeWidth = d * 14f * (1f - p * 0.3f)
                        stroke.color = HudMath.withAlpha(toPal.accent, 0.42f * (1f - p * 0.25f))
                        canvas.drawPath(path, stroke)
                        stroke.strokeWidth = d * 2.2f
                        stroke.color = HudMath.withAlpha(toPal.secondary, 0.72f * (1f - p * 0.35f))
                        canvas.drawPath(path, stroke)
                    }
                    paint.color = HudMath.withAlpha(toPal.primary, 0.16f * sin(p * Math.PI.toFloat()))
                    canvas.drawRect(0f, 0f, w, h, paint)
                }
                else -> {
                    stroke.strokeWidth = d * 2f
                    stroke.color = HudMath.withAlpha(toPal.primary, 0.65f)
                    canvas.drawCircle(cx, cy, diag * 0.4f * p, stroke)
                }
            }
        }
    }
}
