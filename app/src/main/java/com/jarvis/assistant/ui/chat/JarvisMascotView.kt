package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.ColorUtils
import android.util.Base64
import kotlin.math.min
import kotlin.math.sin

/**
 * Jarvis himself: a premium 3D-rendered plush panda, recreated in the
 * Muse style — his own character, animated like Muse's animal.
 *
 * Eleven rendered frames (idle, blink, happy, wave, look, jump,
 * thinking, two working, two talking) are crossfaded at full display
 * refresh rate with springy plush physics — breathing bob, soft
 * squash, tilt, sway — so he feels alive with no lag or popping:
 *  - Idle: breathes, blinks, and rotates behaviours (happy smile,
 *    wave, curious look, jump) every ~9 seconds.
 *  - Working ([setExcited]): thoughtful paw-on-chin blends into
 *    paws alternating typing, energetic bounce.
 *  - Talking ([setTalking]): mouth opens/closes in an irregular
 *    speech rhythm with head nods and a gesturing paw.
 *
 * Animates only while attached and visible; a single static idle
 * frame when system animations are off.
 */
class JarvisMascotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isDither = true
        isFilterBitmap = true
    }
    private var startTimeNanos = 0L
    private var running = false
    private var excited = false
    private var talking = false
    private var excitedBlend = 0f
    private var talkingBlend = 0f

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (startTimeNanos == 0L) startTimeNanos = frameTimeNanos
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Thinking/working: thoughtful, then paws typing, energetic. */
    fun setExcited(value: Boolean) {
        excited = value
        if (value) talking = false
        invalidate()
    }

    /** Talking: mouth in speech rhythm, head nods, paw gesturing. */
    fun setTalking(value: Boolean) {
        talking = value
        if (value) excited = false
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) start() else stop()
    }

    private fun start() {
        if (running || !GlassMotion.animationsOn(this)) {
            invalidate()
            return
        }
        running = true
        startTimeNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun shadowColor(alpha: Int): Int =
        ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(context), alpha)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val bitmaps = MascotBitmaps.get(context)
        val cx = width / 2f
        val idleScale = min(size / bitmaps.idle.width, size / bitmaps.idle.height)
        val idleH = bitmaps.idle.height * idleScale

        // System animations off: one calm static frame.
        if (!GlassMotion.animationsOn(this)) {
            drawShadow(canvas, cx, size, bob = 0f)
            val top = height / 2f - idleH / 2f
            drawPose(canvas, bitmaps.idle, 1f, cx, size, sway = 0f, top = top, referenceH = idleH)
            return
        }

        val t = if (startTimeNanos == 0L) 0f
        else (System.nanoTime() - startTimeNanos) / 1_000_000_000f

        // ---- Pose weights, crossfaded so nothing ever pops ----
        val blinkPhase = t % 3.4f
        val blinkWeight = when {
            excited || talking -> 0f
            blinkPhase < 0.05f -> blinkPhase / 0.05f
            blinkPhase < 0.20f -> 1f
            blinkPhase < 0.32f -> 1f - (blinkPhase - 0.20f) / 0.12f
            else -> 0f
        }.coerceIn(0f, 1f)

        // State changes blend in over ~250ms instead of switching hard.
        excitedBlend = (excitedBlend +
            ((if (excited) 1f else 0f) - excitedBlend) * 0.08f).coerceIn(0f, 1f)
        talkingBlend = (talkingBlend +
            ((if (talking) 1f else 0f) - talkingBlend) * 0.08f).coerceIn(0f, 1f)

        // Working: thoughtful paw-on-chin share, paws alternate typing.
        val thinkingShare = 0.35f * (0.5f + 0.5f * sin(t * 1.8f))
        val thinkingWeight = excitedBlend * thinkingShare
        val pawCycle = 0.5f + 0.5f * sin(t * 11f)
        val pawShare = excitedBlend * (1f - thinkingShare)
        val excitedWeight = pawShare * (1f - pawCycle)
        val working2Weight = pawShare * pawCycle

        // Talking: mouth opens/closes irregularly, with natural pauses.
        val mouthCycle = (0.5f + 0.5f * sin(t * 10f) * sin(t * 3.1f + 0.7f))
            .coerceIn(0f, 1f)
        val talkingWeight = talkingBlend * (1f - mouthCycle)
        val talking2Weight = talkingBlend * mouthCycle

        // Idle life: rotating behaviour every ~9s — happy smile, wave,
        // curious look-around, excited jump.
        val cycle = (t / 9f).toInt() % 4
        val phase = t % 9f
        val behaviour = if (excited || talking) 0f else when {
            phase < 7.4f -> 0f
            phase < 7.8f -> (phase - 7.4f) / 0.4f
            phase < 8.6f -> 1f
            else -> 1f - (phase - 8.6f) / 0.4f
        }.coerceIn(0f, 1f)
        val happyWeight = if (cycle == 0) behaviour else 0f
        val waveWeight = if (cycle == 1) behaviour else 0f
        val lookWeight = if (cycle == 2) behaviour else 0f
        val jumpWeight = if (cycle == 3) behaviour else 0f

        val idleWeight = ((1f - blinkWeight) * (1f - excitedBlend) *
            (1f - talkingBlend) * (1f - behaviour)).coerceIn(0f, 1f)

        // ---- Springy plush body motion ----
        val speed = if (excited) 2.4f else if (talking) 1.5f else 1f
        var bob = (sin(t * 2.2f * speed) * 0.75f + sin(t * 4.4f * speed + 0.6f) * 0.25f) *
            size * (if (excited) 0.045f else 0.020f)
        bob -= jumpWeight * size * 0.07f * (0.5f + 0.5f * sin(t * 6f))
        val squash = 1f + sin(t * 2.2f * speed) * (if (excited) 0.025f else 0.013f)
        val tilt = if (talking) sin(t * 5.2f) * 2.2f
        else sin(t * 1.5f * speed) * (if (excited) 3.2f else 1.4f)
        val sway = sin(t * 0.55f) * size * 0.012f

        drawShadow(canvas, cx, size, bob)
        val top = height / 2f - idleH / 2f + bob

        canvas.save()
        canvas.rotate(tilt, cx, height / 2f + idleH * 0.32f)
        canvas.translate(cx, top + idleH)
        canvas.scale(2f - squash, squash)
        canvas.translate(-cx, -(top + idleH))
        drawPose(canvas, bitmaps.idle, idleWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.blink, blinkWeight * (1f - behaviour), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.happy, happyWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.wave, waveWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.look, lookWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.jump, jumpWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.thinking, thinkingWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.excited, excitedWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.working2, working2Weight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.talking, talkingWeight, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.talking2, talking2Weight, cx, size, sway, top, idleH)
        canvas.restore()
    }

    private fun drawShadow(canvas: Canvas, cx: Float, size: Float, bob: Float) {
        val shadowY = height / 2f + size * 0.47f
        val shadowScale = (1f - (bob / size) * 1.5f).coerceIn(0.6f, 1.2f)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, shadowY, size * 0.34f * shadowScale,
            intArrayOf(shadowColor(64), shadowColor(0)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawOval(
            RectF(
                cx - size * 0.34f * shadowScale, shadowY - size * 0.04f,
                cx + size * 0.34f * shadowScale, shadowY + size * 0.04f
            ),
            paint
        )
        paint.shader = null
    }

    private fun drawPose(
        canvas: Canvas, bitmap: Bitmap, weight: Float,
        cx: Float, size: Float, sway: Float, top: Float, referenceH: Float
    ) {
        if (weight <= 0.01f) return
        val poseScale = min(size / bitmap.width, size / bitmap.height)
        val poseW = bitmap.width * poseScale
        val poseH = bitmap.height * poseScale
        val poseLeft = cx - poseW / 2f + sway
        // Bottom-align every frame so feet stay planted between poses.
        val poseTop = top + (referenceH - poseH)
        paint.alpha = (weight.coerceIn(0f, 1f) * 255).toInt()
        canvas.drawBitmap(
            bitmap, null,
            RectF(poseLeft, poseTop, poseLeft + poseW, poseTop + poseH), paint
        )
        paint.alpha = 255
    }

    /** Decoded once, shared by every mascot on screen. */
    private object MascotBitmaps {
        class Set(
            val idle: Bitmap, val blink: Bitmap, val happy: Bitmap,
            val wave: Bitmap, val look: Bitmap, val jump: Bitmap,
            val thinking: Bitmap, val excited: Bitmap, val working2: Bitmap,
            val talking: Bitmap, val talking2: Bitmap
        )

        @Volatile
        private var cached: Set? = null

        fun get(context: Context): Set {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                // Frames ship as base64 text assets (mascot/*.b64) so the
                // character survives text-only tooling; decoded once here.
                val assets = context.applicationContext.assets
                val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                fun decode(name: String): Bitmap {
                    val text = assets.open("mascot/$name.b64")
                        .bufferedReader().use { it.readText() }
                    val bytes = Base64.decode(text, Base64.DEFAULT)
                    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                }
                val set = Set(
                    decode("jarvis_mascot_idle"),
                    decode("jarvis_mascot_blink"),
                    decode("jarvis_mascot_happy"),
                    decode("jarvis_mascot_wave"),
                    decode("jarvis_mascot_look"),
                    decode("jarvis_mascot_jump"),
                    decode("jarvis_mascot_thinking"),
                    decode("jarvis_mascot_excited"),
                    decode("jarvis_mascot_working2"),
                    decode("jarvis_mascot_talking"),
                    decode("jarvis_mascot_talking2")
                )
                cached = set
                return set
            }
        }
    }
}
