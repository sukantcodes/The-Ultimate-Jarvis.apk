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
import com.jarvis.assistant.R
import android.util.Base64
import kotlin.math.min
import kotlin.math.sin

/**
 * Jarvis himself: a premium 3D-rendered plush panda, recreated in the
 * Muse style — his own character, animated like Muse's animal.
 *
 * Rendered frames flow into each other as ONE continuous animation,
 * never a photo slideshow or a scene change: the idle frame is always
 * drawn fully opaque underneath and every other pose melts in and out
 * over it with very long (900–1200ms) smoothstep crossfades, held for
 * seconds, while gentle procedural motion runs underneath on phase
 * accumulators. If a hand moves, it flows there — nothing ever cuts.
 *
 * Motion modes ([MotionMode], XML `app:motionMode`):
 *  - [MotionMode.FACE_ONLY] (pet circle): the body is ANCHORED inside
 *    the circle and does not travel, bob or sway. Only the face lives:
 *    eyes look here and there (a 1–2% micro-shift), blink, and
 *    expressions melt (happy / thinking / talking mouth).
 *  - [MotionMode.FLOW] (welcome, overlay): full-body continuous flow —
 *    breathing, bob, sway, tilt under slow pose melts. Idle behaviours
 *    (smile, wave, curious look) are rare (~every 16s) and melt slowly.
 *  - [MotionMode.SUBTLE] (small reply avatar): flow at half amplitude.
 *  - Working ([setExcited]): paw-on-chin melts into paws typing on a
 *    slow sine. Talking ([setTalking]): mouth melts in speech rhythm.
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
    // Continuous clock: accumulated frame time that NEVER resets, so
    // detaching/reattaching or switching state can never restart the
    // animation and cut the pose. Phase accumulators advance by dt at
    // a smoothed rate, so frequency changes glide instead of jumping.
    private var lastFrameNanos = 0L
    private var elapsedSec = 0f
    private var breathPhase = 0f
    private var swayPhase = 0f
    private var pawPhase = 0f
    private var mouthPhase = 0f
    private var energy = 0f // smoothed 0 idle .. 0.55 talking .. 1 working
    /** How much of the panda is allowed to move. See class doc. */
    enum class MotionMode { FLOW, FACE_ONLY, SUBTLE }

    var motionMode: MotionMode = MotionMode.FLOW
        set(value) {
            field = value
            invalidate()
        }

    private val faceOnly: Boolean get() = motionMode == MotionMode.FACE_ONLY

    /** Body-motion amplitude: anchored face, half for small avatars. */
    private val bodyAmp: Float
        get() = when (motionMode) {
            MotionMode.FACE_ONLY -> 0f
            MotionMode.SUBTLE -> 0.45f
            MotionMode.FLOW -> 1f
        }

    private var running = false
    private var excited = false
    private var talking = false
    private var excitedBlend = 0f
    private var talkingBlend = 0f

    // Gaze direction in -1..1 (x: left..right, y: up..down), smoothed
    // in onDraw so the head turns like a plush toy, never snaps.
    private var gazeTargetX = 0f
    private var gazeTargetY = 0f
    private var gazeX = 0f
    private var gazeY = 0f

    // One-shot reactions (wave / happy), timed in the same seconds
    // domain as the draw clock; -1 means inactive. A trigger raised
    // before the next frame is stamped on that frame.
    private var waveStartT = -1f
    private var happyStartT = -1f
    private var wavePending = false
    private var happyPending = false
    // Static pose shown for a one-shot when animations are off.
    private var staticPose: String? = null
    private val clearStaticPose = Runnable {
        staticPose = null
        invalidate()
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastFrameNanos == 0L) 0.016f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameNanos = frameTimeNanos
            advance(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Advance every continuous-motion accumulator by one frame. */
    private fun advance(dt: Float) {
        elapsedSec += dt
        val energyTarget = if (excited) 1f else if (talking) 0.55f else 0f
        energy = approach(energy, energyTarget, dt, 0.60f)
        // Slow state melts (~1.2s to settle): entering/leaving working
        // or talking is a flow, never a scene change.
        excitedBlend = approach(excitedBlend, if (excited) 1f else 0f, dt, 0.45f)
        talkingBlend = approach(talkingBlend, if (talking) 1f else 0f, dt, 0.45f)
        // Eyes glide to their look target; in the circle this micro-
        // shift is the main motion, so it stays slow and smooth.
        gazeX = approach(gazeX, gazeTargetX, dt, if (faceOnly) 0.38f else 0.28f)
        gazeY = approach(gazeY, gazeTargetY, dt, if (faceOnly) 0.38f else 0.28f)
        breathPhase += dt * (1.7f + energy * 1.6f)
        swayPhase += dt * (0.45f + energy * 0.55f)
        // Paws/mouth melt on slow sines (~2s / ~1.5s cycles), not swaps.
        pawPhase += dt * 3.1f
        mouthPhase += dt * 4.2f
    }

    /** Frame-rate independent exponential approach with time constant [tau]s. */
    private fun approach(current: Float, target: Float, dt: Float, tau: Float): Float =
        current + (target - current) * (1f - kotlin.math.exp(-dt / tau))

    /**
     * Strengthen a melting pose's alpha as its state blend completes, so
     * a fully-working/talking panda is solid (not a transparent ghost of
     * three frames) while the melt ratio between frames is preserved.
     */
    private fun boost(weight: Float, blend: Float): Float {
        val w = weight.coerceIn(0f, 1f)
        return 1f - Math.pow((1f - w).toDouble(), (1f + 2f * blend).toDouble()).toFloat()
    }

    /** Smoothstep 0..1: zero slope at both ends, so blends melt, never cut. */
    private fun smooth(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (attrs != null) {
            val a = context.obtainStyledAttributes(attrs, R.styleable.JarvisMascotView)
            motionMode = when (a.getInt(R.styleable.JarvisMascotView_motionMode, 0)) {
                1 -> MotionMode.FACE_ONLY
                2 -> MotionMode.SUBTLE
                else -> MotionMode.FLOW
            }
            a.recycle()
        }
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

    /**
     * Look toward ([x], [y]), each in -1..1 (x left..right, y up..down).
     * Eased internally: sway, bob and tilt lean into the look, so a
     * caller (e.g. PetCircleView's gaze spring) can retarget freely.
     */
    fun setGaze(x: Float, y: Float) {
        gazeTargetX = x.coerceIn(-1f, 1f)
        gazeTargetY = y.coerceIn(-1f, 1f)
        if (!running) {
            gazeX = gazeTargetX
            gazeY = gazeTargetY
            invalidate()
        }
    }

    /** One friendly wave: hand flows up over ~1s, holds, flows back. */
    fun waveOnce() {
        if (GlassMotion.animationsOn(this)) {
            wavePending = true
            if (isAttachedToWindow && visibility == VISIBLE) start()
        } else {
            showStaticPose("wave")
        }
        invalidate()
    }

    /** One happy smile, melting in and out over ~2.8s. */
    fun happyOnce() {
        if (GlassMotion.animationsOn(this)) {
            happyPending = true
            if (isAttachedToWindow && visibility == VISIBLE) start()
        } else {
            showStaticPose("happy")
        }
        invalidate()
    }

    private fun showStaticPose(pose: String) {
        staticPose = pose
        removeCallbacks(clearStaticPose)
        postDelayed(clearStaticPose, 1100L)
    }

    /** Smooth 0..1 envelope: long smoothstep melt-in, hold, melt-out. */
    private fun oneShotEnvelope(startT: Float, t: Float, duration: Float): Float {
        if (startT < 0f) return 0f
        val p = (t - startT) / duration
        if (p < 0f || p >= 1f) return 0f
        // ~1.05s melt in, ~1.15s melt out: a hand flows, never cuts.
        val rise = 1.05f / duration
        val fall = 1.15f / duration
        return when {
            p < rise -> smooth(p / rise)
            p > 1f - fall -> smooth((1f - p) / fall)
            else -> 1f
        }.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        removeCallbacks(clearStaticPose)
        wavePending = false
        happyPending = false
        waveStartT = -1f
        happyStartT = -1f
        staticPose = null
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
        // Keep elapsedSec/phases: resuming continues the same flow.
        lastFrameNanos = 0L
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

        // System animations off: one calm static frame, still honest
        // about state (thinking / talking / a tapped wave or smile).
        if (!GlassMotion.animationsOn(this)) {
            val pose = when (staticPose) {
                "wave" -> bitmaps.wave
                "happy" -> bitmaps.happy
                else -> when {
                    excited -> bitmaps.thinking
                    talking -> bitmaps.talking
                    else -> bitmaps.idle
                }
            }
            if (!faceOnly) drawShadow(canvas, cx, size, bob = 0f)
            // Face-only: anchored body, only a 1% eye-look micro-shift.
            val lookAmp = if (faceOnly) 0.008f else 0.018f
            val top = height / 2f - idleH / 2f + gazeY * size * lookAmp * 0.75f
            drawPose(
                canvas, pose, 1f, cx, size,
                sway = gazeX * size * lookAmp, top = top, referenceH = idleH
            )
            return
        }

        val t = elapsedSec

        if (wavePending) { wavePending = false; waveStartT = t }
        if (happyPending) { happyPending = false; happyStartT = t }
        val waveOnceWeight = oneShotEnvelope(waveStartT, t, 3.4f)
        val happyOnceWeight = oneShotEnvelope(happyStartT, t, 3.0f)
        val happyHop = if (happyStartT >= 0f && !faceOnly) {
            val p = ((t - happyStartT) / 3.0f).coerceIn(0f, 1f)
            sin(p * Math.PI.toFloat()) * happyOnceWeight
        } else 0f

        // ---- Pose weights: long smoothstep crossfades over an always-
        // opaque idle base, so total opacity never dips and no frame
        // ever cuts in or out like a photo. ----
        // Blink melts closed over 240ms, rests, melts open over 340ms;
        // it fades out smoothly (not by boolean) while working/talking.
        // In the circle this eye motion is a main event, so it is soft.
        val blinkPhase = t % 3.9f
        val blinkRaw = when {
            blinkPhase < 0.24f -> smooth(blinkPhase / 0.24f)
            blinkPhase < 0.38f -> 1f
            blinkPhase < 0.72f -> smooth(1f - (blinkPhase - 0.38f) / 0.34f)
            else -> 0f
        }.coerceIn(0f, 1f)
        val blinkWeight = blinkRaw * (1f - excitedBlend) * (1f - talkingBlend)

        // Working: thoughtful paw-on-chin share, paws alternate typing.
        val thinkingShare = 0.35f * (0.5f + 0.5f * sin(t * 0.7f))
        val thinkingWeight = excitedBlend * thinkingShare
        // Paws melt between the two typing frames on a sine, so each
        // frame is always partly present — a flow, not a flip-book.
        val pawCycle = 0.5f + 0.5f * sin(pawPhase)
        val pawShare = excitedBlend * (1f - thinkingShare)
        val excitedWeight = pawShare * (1f - pawCycle)
        val working2Weight = pawShare * pawCycle

        // Talking: mouth opens/closes irregularly, with natural pauses.
        val mouthCycle = (0.5f + 0.5f * sin(mouthPhase) * sin(t * 1.5f + 0.7f))
            .coerceIn(0f, 1f)
        val talkingWeight = talkingBlend * (1f - mouthCycle)
        val talking2Weight = talkingBlend * mouthCycle

        // Idle life, deliberately rare and slow so it never reads as a
        // scene change: one behaviour (happy smile, wave, curious look
        // — no jump) per ~16s, melting in over 1.1s, held ~1.8s,
        // melting out over 1.1s. In the circle, wave/look body poses
        // are skipped entirely: only the happy expression melts.
        val cycle = (t / 16f).toInt() % 3
        val phase = t % 16f
        val behaviourRaw = when {
            phase < 12f -> 0f
            phase < 13.1f -> smooth((phase - 12f) / 1.1f)
            phase < 14.9f -> 1f
            else -> smooth(1f - (phase - 14.9f) / 1.1f)
        }.coerceIn(0f, 1f)
        val behaviour = behaviourRaw * (1f - excitedBlend) * (1f - talkingBlend)
        val oneShot = maxOf(waveOnceWeight, happyOnceWeight) *
            (1f - excitedBlend) * (1f - talkingBlend)
        val behaviourTotal = maxOf(behaviour, oneShot)
        val happyWeight = maxOf(
            if (cycle == 0 || faceOnly) behaviour else 0f,
            happyOnceWeight * (1f - excitedBlend) * (1f - talkingBlend)
        )
        val waveWeight = maxOf(
            if (cycle == 1 && !faceOnly) behaviour else 0f,
            waveOnceWeight * (1f - excitedBlend) * (1f - talkingBlend)
        )
        val lookWeight = if (cycle == 2 && !faceOnly) behaviour else 0f
        // Jump pose retired: it read as a scene change, not a flow.
        val jumpWeight = 0f

        // ---- Continuous plush body motion, always running underneath
        // every pose. Phase accumulators + smoothed energy mean the
        // breathing/bob/tilt glide between idle, talking and working
        // tempos with no phase jump and no still moment. ----
        // FACE_ONLY: bodyAmp is 0, so bob/squash/tilt/sway vanish and
        // the body stays anchored; only the gaze micro-shift below
        // (1–2% of the circle) plus expression melts move — the eyes
        // look here and there, the panda does not travel.
        val amp = bodyAmp
        var bob = (sin(breathPhase) * 0.75f + sin(breathPhase * 2f + 0.6f) * 0.25f) *
            size * (0.016f + energy * 0.016f) * amp
        bob -= happyHop * size * 0.030f * amp
        bob += gazeY * size * (if (faceOnly) 0.006f else 0.013f)
        val squash = 1f + (sin(breathPhase) * (0.011f + energy * 0.009f) +
            happyHop * 0.014f) * amp +
            if (faceOnly) sin(breathPhase) * 0.0018f else 0f
        val tilt = (sin(swayPhase * 2.2f) * (1.0f + energy * 1.2f) +
            talkingBlend * sin(mouthPhase * 0.62f) * 1.1f) * amp +
            gazeX * (if (faceOnly) 0.55f else 2.0f)
        val sway = sin(swayPhase) * size * 0.010f * amp +
            gazeX * size * (if (faceOnly) 0.008f else 0.018f)

        if (!faceOnly) drawShadow(canvas, cx, size, bob)
        val top = height / 2f - idleH / 2f + bob

        canvas.save()
        canvas.rotate(tilt, cx, height / 2f + idleH * 0.32f)
        canvas.translate(cx, top + idleH)
        canvas.scale(2f - squash, squash)
        canvas.translate(-cx, -(top + idleH))
        // Idle base is ALWAYS fully opaque; every pose melts over it.
        drawPose(canvas, bitmaps.idle, 1f, cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.blink, blinkWeight * (1f - behaviourTotal), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.happy, boost(happyWeight, behaviourTotal), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.wave, boost(waveWeight, behaviourTotal), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.look, boost(lookWeight, behaviourTotal), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.jump, boost(jumpWeight, behaviourTotal), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.thinking, boost(thinkingWeight, excitedBlend), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.excited, boost(excitedWeight, excitedBlend), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.working2, boost(working2Weight, excitedBlend), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.talking, boost(talkingWeight, talkingBlend), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.talking2, boost(talking2Weight, talkingBlend), cx, size, sway, top, idleH)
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
        if (weight <= 0.003f) return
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
