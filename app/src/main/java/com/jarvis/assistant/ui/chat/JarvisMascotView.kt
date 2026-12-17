package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import java.io.File
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import android.util.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Sukant's own pet, original scenes intact — NO background cutout.
 * Outside the circle every state plays inside a premium rounded glass
 * card (theme border, soft shadow, rounded clip); inside the top
 * circle the same scenes show chest-to-head, exactly centred.
 * EVERY state is a truly animated 24fps VP9 video loop at native
 * resolution, highest quality (paw taps, magnifier scans,
 * typing, gestures, grooves, jumps, droops, sleeping breath), with
 * long crossfade melts between states — never a cut. Still poses
 * remain only as the animations-off / API<28 fallback.
 */
class JarvisMascotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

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
    /** How much of the pet is allowed to move. See class doc. */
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

    /** Full-screen welcome: scene fills edge-to-edge, no card/border. */
    var fullBleed: Boolean = false
        set(value) { field = value; invalidate() }

    /** Welcome surface: play Sukant's own animated-WebP wave loop. */
    var useAnimatedScene: Boolean = false
        set(value) { field = value; if (value) setTask(PetTask.WELCOME); invalidate() }

    /** Distinct animation per task/state, inside the circle and outside. */
    enum class PetTask {
        IDLE, WELCOME, ASK, DEBUG, CODE, DEVELOP, SEARCH,
        TALKING, LISTENING, HAPPY, ERROR, SLEEPING, WAVE
    }

    var task: PetTask = PetTask.IDLE
        private set
    private var prevTask: PetTask = PetTask.IDLE
    private var taskMix = 1f // 0..1 crossfade prevTask -> task, eased in advance()
    private var idleSec = 0f // long idle melts into the sleeping scene

    private var pendingTask: PetTask? = null

    fun setTask(next: PetTask) {
        if (next == task) { pendingTask = null; return }
        // Never change in the middle: queue until the current loop is
        // about to restart, then slow-crossfade into the next scene.
        // First-ever / no-video switches happen immediately.
        val front = slots[frontSlot]
        val playing = useVideo && front?.ready == true && front.rendering &&
            front.player?.let { runCatching { it.isPlaying && it.duration > 0 }.getOrDefault(false) } == true
        if (playing && taskMix > 0.95f) { pendingTask = next; return }
        applyTask(next)
    }

    private fun applyTask(next: PetTask) {
        pendingTask = null
        prevTask = task
        task = next
        taskMix = 0f
        idleSec = 0f
        excited = next in setOf(PetTask.ASK, PetTask.DEBUG, PetTask.CODE, PetTask.DEVELOP, PetTask.SEARCH)
        talking = next == PetTask.TALKING
        syncVideo()
        invalidate()
    }

    /** At loop boundary (or if playback stalled), release queued task. */
    private fun releasePendingAtLoopBoundary() {
        val next = pendingTask ?: return
        val front = slots[frontSlot]
        val mp = front?.player
        if (mp == null || front.ready != true) { applyTask(next); return }
        val remaining = runCatching { mp.duration - mp.currentPosition }.getOrDefault(0)
        if (remaining in 0..1500 || remaining < 0) applyTask(next)
    }

    // VP9 video slots: two TextureViews crossfaded for state melts.
    private class VideoSlot(val view: TextureView) {
        var player: MediaPlayer? = null
        var name: String? = null
        var surface: Surface? = null
        var vw = 0; var vh = 0; var ready = false; var rendering = false
    }
    private val slots = arrayOfNulls<VideoSlot>(2)
    private var frontSlot = 0
    private var videoFailed = false
    private val useVideo: Boolean
        get() = !videoFailed && motionMode != MotionMode.SUBTLE && GlassMotion.animationsOn(this)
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
        if (task == PetTask.IDLE && motionMode != MotionMode.SUBTLE) {
            idleSec += dt
            if (idleSec > 45f) setTask(PetTask.SLEEPING)
        }
        val energyTarget = if (excited) 1f else if (talking) 0.55f else 0f
        energy = approach(energy, energyTarget, dt, 0.60f)
        // Slow state melts (~1.2s to settle): entering/leaving working
        // or talking is a flow, never a scene change.
        excitedBlend = approach(excitedBlend, if (excited) 1f else 0f, dt, 0.45f)
        talkingBlend = approach(talkingBlend, if (talking) 1f else 0f, dt, 0.45f)
        releasePendingAtLoopBoundary()
        taskMix = approach(taskMix, 1f, dt, 0.55f) // slow ~1.6s melt
        updateVideoAlphas()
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
     * a fully-working/talking pet is solid (not a transparent ghost of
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
        setWillNotDraw(false)
        clipChildren = true
        for (i in 0..1) {
            val tv = TextureView(context).apply {
                isOpaque = false
                alpha = 0f
                visibility = GONE
            }
            val slot = VideoSlot(tv)
            slots[i] = slot
            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    slot.surface = Surface(st)
                    // ROOT BLANK FIX: if the player was created before the
                    // surface existed, attach it now or frames never show.
                    slot.player?.runCatching { setSurface(slot.surface) }
                    syncVideo()
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { applyTransform(slot) }
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    releaseSlot(slot); slot.surface = null; return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
            addView(tv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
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
        if (value) {
            if (!excited) setTask(PetTask.DEVELOP)
        } else if (excited) setTask(PetTask.IDLE)
        excited = value
        if (value) talking = false
        invalidate()
    }

    /** Talking: mouth in speech rhythm, head nods, paw gesturing. */
    fun setTalking(value: Boolean) {
        if (value) setTask(PetTask.TALKING)
        else if (talking) setTask(PetTask.IDLE)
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
            oneShotTask(PetTask.WAVE, 3400L)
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
            oneShotTask(PetTask.HAPPY, 3000L)
            if (isAttachedToWindow && visibility == VISIBLE) start()
        } else {
            showStaticPose("happy")
        }
        invalidate()
    }

    /** Play a one-shot scene (wave/happy), then melt back to before. */
    private fun oneShotTask(next: PetTask, holdMs: Long) {
        if (task == next) return
        val restore = task
        setTask(next)
        postDelayed({ if (task == next) setTask(restore) }, holdMs)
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
        slots.forEach { it?.let(::releaseSlot) }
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
        syncVideo()
        // Keep elapsedSec/phases: resuming continues the same flow.
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stop() {
        slots.forEach { it?.player?.runCatching { if (isPlaying) pause() } }
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun shadowColor(alpha: Int): Int =
        ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(context), alpha)

    /**
     * 24fps original-scene animated-WebP loop for EVERY task/state:
     * welcome wave, idle, ask thinking (paw taps chin, head tilts),
     * debug (magnifier scans), code (paws alternate typing), develop
     * writing, search (shades eyes, finds it), talking (mouth +
     * gestures), listening (headphones groove), happy (jump/dance),
     * error (droop, tear, shrug), sleeping (breathing, Zzz).
     * Still poses below remain the fallback when animations are off,
     * on API < 28, or if an asset fails to decode.
     */
    private fun taskAnimName(t: PetTask): String = when (t) {
        PetTask.WELCOME, PetTask.WAVE -> "pet_wave"
        PetTask.IDLE -> "pet_idle"
        PetTask.ASK -> "pet_ask"
        PetTask.DEBUG -> "pet_debug"
        PetTask.CODE -> "pet_code"
        PetTask.DEVELOP -> "pet_develop"
        PetTask.SEARCH -> "pet_search"
        PetTask.TALKING -> "pet_talking"
        PetTask.LISTENING -> "pet_listening"
        PetTask.HAPPY -> "pet_happy"
        PetTask.ERROR -> "pet_error"
        PetTask.SLEEPING -> "pet_sleeping"
    }

    /**
     * Circle framing per scene: focus point (fraction of the scene
     * that must sit exactly at the circle centre) + zoom over
     * cover-fill, so the pet shows chest-to-head, exactly centred,
     * in every state — including off-centre scenes (search globe,
     * code laptop, sleeping pillow).
     */
    private fun circleFraming(name: String): FloatArray = when (name) {
        "pet_wave" -> floatArrayOf(0.36f, 0.36f, 1.35f)
        "pet_idle" -> floatArrayOf(0.50f, 0.32f, 1.50f)
        "pet_ask" -> floatArrayOf(0.50f, 0.30f, 1.75f)
        "pet_debug" -> floatArrayOf(0.50f, 0.32f, 1.65f)
        "pet_code" -> floatArrayOf(0.52f, 0.38f, 1.60f)
        "pet_develop" -> floatArrayOf(0.50f, 0.36f, 1.35f)
        "pet_search" -> floatArrayOf(0.48f, 0.30f, 1.70f)
        "pet_talking" -> floatArrayOf(0.50f, 0.32f, 1.70f)
        "pet_listening" -> floatArrayOf(0.50f, 0.33f, 1.70f)
        "pet_happy" -> floatArrayOf(0.50f, 0.30f, 1.65f)
        "pet_error" -> floatArrayOf(0.50f, 0.34f, 1.70f)
        "pet_sleeping" -> floatArrayOf(0.38f, 0.58f, 1.55f)
        else -> floatArrayOf(0.50f, 0.35f, 1.50f)
    }

    // ---- VP9 highest-quality video engine ----
    // Assets ship as base64 text (connector is text-only); decoded once
    // to cache files shared by every instance, then MediaPlayer plays
    // native-resolution VP9 (720x720 / 960x720, crf18) — no downscale,
    // no blur. Two slots crossfade so state changes melt, never cut.
    private fun videoFile(name: String): File? = runCatching {
        synchronized(VideoFiles) {
            val dir = File(context.applicationContext.cacheDir, "pet-vp9").apply { mkdirs() }
            val f = File(dir, "$name.webm")
            val valid = f.isFile && f.length() > 1024 && runCatching {
                f.inputStream().use { val h = ByteArray(4); it.read(h)
                    h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() }
            }.getOrDefault(false)
            if (!valid) {
                val text = context.assets.open("mascot/$name.b64").bufferedReader().use { it.readText() }
                val bytes = Base64.decode(text, Base64.DEFAULT)
                val tmp = File(dir, "$name.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(f)) { f.writeBytes(bytes); tmp.delete() }
            }
            f
        }
    }.getOrNull()

    private object VideoFiles

    private fun releaseSlot(slot: VideoSlot) {
        slot.player?.runCatching { stop() }
        slot.player?.release()
        slot.player = null; slot.name = null; slot.ready = false; slot.rendering = false
        slot.view.alpha = 0f; slot.view.visibility = GONE
    }

    private fun loadSlot(slot: VideoSlot, name: String) {
        if (slot.name == name && slot.player != null) return
        releaseSlot(slot)
        val file = videoFile(name) ?: run { videoFailed = true; return }
        slot.name = name
        slot.view.visibility = VISIBLE
        val mp = MediaPlayer()
        slot.player = mp
        runCatching {
            mp.setDataSource(file.absolutePath)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            slot.surface?.let { mp.setSurface(it) }
            mp.setOnVideoSizeChangedListener { _, w, h ->
                slot.vw = w; slot.vh = h; applyTransform(slot)
            }
            mp.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    slot.rendering = true; updateVideoAlphas(); invalidate()
                }
                true
            }
            mp.setOnPreparedListener {
                slot.surface?.let { sfc -> runCatching { it.setSurface(sfc) } }
                slot.ready = true
                slot.vw = it.videoWidth; slot.vh = it.videoHeight
                applyTransform(slot)
                if (running && isAttachedToWindow && visibility == VISIBLE) it.start()
                updateVideoAlphas()
            }
            mp.setOnErrorListener { _, _, _ ->
                videoFailed = true; releaseSlot(slot); invalidate(); true
            }
            mp.prepareAsync()
        }.onFailure { videoFailed = true; releaseSlot(slot) }
    }

    /** Cover-fill transform; circle zooms to centred chest-to-head focus. */
    private fun applyTransform(slot: VideoSlot) {
        if (width <= 0 || height <= 0 || slot.vw <= 0 || slot.vh <= 0) return
        val name = slot.name ?: return
        // FULL VIEW, never zoomed/cropped in circle or reply avatar:
        // whole scene fits inside, centred, highest quality.
        val fitInside = faceOnly || motionMode == MotionMode.SUBTLE
        val sc = if (fitInside) min(width.toFloat() / slot.vw, height.toFloat() / slot.vh)
            else max(width.toFloat() / slot.vw, height.toFloat() / slot.vh)
        val dw = slot.vw * sc; val dh = slot.vh * sc
        val left = (width - dw) / 2f
        val top = (height - dh) / 2f
        val m = Matrix()
        m.setScale(dw / width, dh / height)
        m.postTranslate(left, top)
        slot.view.setTransform(m)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        slots.forEach { it?.let(::applyTransform) }
    }

    /** Ensure front slot plays current task, back slot previous during melt. */
    private fun syncVideo() {
        if (!useVideo || !isAttachedToWindow) return
        val curName = taskAnimName(task)
        val front = slots[frontSlot] ?: return
        if (front.name != curName) {
            // Rotate: current front becomes the fading-out back slot.
            frontSlot = 1 - frontSlot
            loadSlot(slots[frontSlot]!!, curName)
        } else if (front.player == null) {
            loadSlot(front, curName)
        }
        if (taskMix < 0.99f) {
            val back = slots[1 - frontSlot]!!
            val prevName = taskAnimName(prevTask)
            if (back.name != prevName) loadSlot(back, prevName)
        }
        slots.forEach { slot ->
            slot?.player?.let { mp ->
                if (slot.ready && running && visibility == VISIBLE)
                    runCatching { if (!mp.isPlaying) mp.start() }
            }
            slot?.let(::applyTransform)
        }
        updateVideoAlphas()
    }

    private fun updateVideoAlphas() {
        if (!useVideo) {
            slots.forEach { it?.view?.alpha = 0f }
            return
        }
        val mix = smooth(taskMix)
        val front = slots[frontSlot]; val back = slots[1 - frontSlot]
        front?.view?.alpha = if (front.ready && front.rendering) max(mix, 0.01f) else 0f
        back?.view?.alpha = if (back.ready && back.rendering && mix < 0.99f) 1f - mix else 0f
        if (mix >= 0.99f && back?.player != null && back.name != front?.name) {
            // Melt complete: free the decoder, keep only current playing.
            releaseSlot(back)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (faceOnly || fullBleed) {
            // Still pose ALWAYS underneath instantly; video melts over
            // it only once frames truly render — never a blank pet.
            onDrawContent(canvas)
            super.dispatchDraw(canvas)
            return
        }
        // Premium rounded glass card around the original scene:
        // soft shadow, rounded clip, theme-aware hairline border.
        val density = resources.displayMetrics.density
        val inset = 2f * density
        val rect = RectF(inset, inset, width - inset, height - inset)
        val radius = if (motionMode == MotionMode.SUBTLE) min(width, height) / 2f
            else min(width, height) * 0.20f
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = shadowColor(36)
        canvas.drawRoundRect(RectF(rect.left, rect.top + 3f * density, rect.right, rect.bottom + 3f * density), radius, radius, paint)
        canvas.save()
        val path = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        canvas.clipPath(path)
        onDrawContent(canvas)
        super.dispatchDraw(canvas)
        canvas.restore()
        paint.style = Paint.Style.FILL // borderless premium card
    }

    private fun onDrawContent(canvas: Canvas) {
        // Still-pose fallback (animations off / SUBTLE avatar / video error).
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
                else -> taskPose(bitmaps, task) ?: when {
                    talking -> bitmaps.talking
                    else -> bitmaps.idle
                }
            }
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
        val blinkPhase = t % 4.8f // slow, natural blink
        val blinkRaw = when {
            blinkPhase < 0.38f -> smooth(blinkPhase / 0.38f)
            blinkPhase < 0.58f -> 1f
            blinkPhase < 1.12f -> smooth(1f - (blinkPhase - 0.58f) / 0.54f)
            else -> 0f
        }.coerceIn(0f, 1f)
        val blinkWeight = blinkRaw * (1f - excitedBlend) * (1f - talkingBlend)

        // Task pose melts in over ~0.9s (taskMix) while the previous
        // task pose melts out: state changes flow, never cut. In the
        // circle the same poses show chest-to-head, face/eyes only.
        val mix = smooth(taskMix)
        val curTaskPose = taskPose(bitmaps, task)
        val prevTaskPose = if (mix < 0.99f) taskPose(bitmaps, prevTask) else null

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
        val behaviour = behaviourRaw * (1f - excitedBlend) * (1f - talkingBlend) *
            if (task == PetTask.IDLE || task == PetTask.WELCOME) 1f else 0f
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
        // look here and there, the pet does not travel.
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
        var sway = sin(swayPhase) * size * 0.010f * amp +
            gazeX * size * (if (faceOnly) 0.008f else 0.018f)
        // Each task moves in its own rhythm (face-only: micro version).
        val taskAmp = if (faceOnly) 0.25f else 1f
        when (task) {
            PetTask.DEBUG -> sway += sin(t * 1.35f) * size * 0.014f * taskAmp // magnifier scan
            PetTask.SEARCH -> sway += sin(t * 0.85f) * size * 0.012f * taskAmp // looking around
            PetTask.CODE -> bob += kotlin.math.abs(sin(pawPhase * 1.6f)) * size * 0.006f * taskAmp // typing
            PetTask.DEVELOP -> bob += sin(pawPhase) * size * 0.005f * taskAmp // writing
            PetTask.ASK -> bob += sin(t * 0.8f) * size * 0.004f * taskAmp // pondering
            PetTask.LISTENING -> bob += sin(breathPhase * 1.4f) * size * 0.005f * taskAmp
            PetTask.ERROR -> bob += size * 0.010f * taskAmp // droop
            PetTask.SLEEPING -> bob += sin(breathPhase * 0.55f) * size * 0.008f * taskAmp
            else -> Unit
        }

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
        if (prevTaskPose != null && prevTaskPose !== curTaskPose)
            drawPose(canvas, prevTaskPose, boost(1f - mix, 1f - mix), cx, size, sway, top, idleH)
        if (curTaskPose != null) {
            // Face exactly centred in the circle even for laptop/notebook poses.
            val faceShift = if (faceOnly) when (task) {
                PetTask.CODE -> -size * 0.045f
                PetTask.DEVELOP -> -size * 0.055f
                else -> 0f
            } else 0f
            drawPose(canvas, curTaskPose, boost(mix, mix), cx + faceShift, size, sway, top, idleH)
        }
        drawPose(canvas, bitmaps.talking, boost(talkingWeight, talkingBlend), cx, size, sway, top, idleH)
        drawPose(canvas, bitmaps.talking2, boost(talking2Weight, talkingBlend), cx, size, sway, top, idleH)
        canvas.restore()
    }

    /** Pose frame for a task/state; null = idle base / talking melts. */
    private fun taskPose(b: MascotBitmaps.Set, t: PetTask): Bitmap? = when (t) {
        PetTask.ASK -> b.thinking
        PetTask.DEBUG -> b.debug
        PetTask.CODE -> b.code
        PetTask.DEVELOP -> b.develop
        PetTask.SEARCH -> b.search
        PetTask.LISTENING -> b.listening
        PetTask.HAPPY -> b.happy
        PetTask.ERROR -> b.error
        PetTask.SLEEPING -> b.sleeping
        PetTask.WELCOME, PetTask.WAVE -> b.wave
        PetTask.IDLE, PetTask.TALKING -> null
    }

    private fun drawPose(
        canvas: Canvas, bitmap: Bitmap, weight: Float,
        cx: Float, size: Float, sway: Float, top: Float, referenceH: Float
    ) {
        if (weight <= 0.003f) return
        // Scene overscan so procedural motion never reveals a card edge.
        val poseScale = if (faceOnly || motionMode == MotionMode.SUBTLE)
            min(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        else max(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height) * 1.02f
        val poseW = bitmap.width * poseScale
        val poseH = bitmap.height * poseScale
        val poseLeft = cx - poseW / 2f + sway
        // Bottom-align every frame so feet stay planted between poses.
        val poseTop = height / 2f - poseH / 2f + (top - (height / 2f - referenceH / 2f))
        paint.alpha = (weight.coerceIn(0f, 1f) * 255).toInt()
        canvas.drawBitmap(
            bitmap, null,
            RectF(poseLeft, poseTop, poseLeft + poseW, poseTop + poseH), paint
        )
        paint.alpha = 255
    }

    companion object {
        /**
         * Pick the pet animation for a work mode + what Jarvis is doing
         * right now: searching/researching, writing files/code, or the
         * mode's own animation (ask thinking, debug magnifier, code
         * laptop, develop writing).
         */
        fun taskFor(modeKey: String?, activityLabel: String?): PetTask {
            val label = activityLabel?.lowercase().orEmpty()
            return when {
                listOf("search", "research", "brows", "look up", "fetch", "web")
                    .any { it in label } -> PetTask.SEARCH
                listOf("writ", "creat", "edit", "code", "build", "compil", "file")
                    .any { it in label } ->
                    if (modeKey == "code") PetTask.CODE else PetTask.DEVELOP
                else -> when (modeKey) {
                    "ask" -> PetTask.ASK
                    "debug" -> PetTask.DEBUG
                    "code" -> PetTask.CODE
                    else -> PetTask.DEVELOP
                }
            }
        }
    }

    /** Decoded once, shared by every mascot on screen. */
    private object MascotBitmaps {
        class Set(
            val idle: Bitmap, val blink: Bitmap, val happy: Bitmap,
            val wave: Bitmap, val look: Bitmap, val jump: Bitmap,
            val thinking: Bitmap, val excited: Bitmap, val working2: Bitmap,
            val talking: Bitmap, val talking2: Bitmap,
            val debug: Bitmap, val search: Bitmap, val code: Bitmap,
            val develop: Bitmap, val error: Bitmap, val listening: Bitmap,
            val sleeping: Bitmap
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
                val options = BitmapFactory.Options() // full resolution: zero blur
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
                    decode("jarvis_mascot_talking2"),
                    decode("jarvis_mascot_debug"),
                    decode("jarvis_mascot_search"),
                    decode("jarvis_mascot_code"),
                    decode("jarvis_mascot_develop"),
                    decode("jarvis_mascot_error"),
                    decode("jarvis_mascot_listening"),
                    decode("jarvis_mascot_sleeping")
                )
                cached = set
                return set
            }
        }
    }
}
