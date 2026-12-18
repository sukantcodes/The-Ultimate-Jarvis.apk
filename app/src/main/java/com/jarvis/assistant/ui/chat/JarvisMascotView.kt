package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.util.Base64
import android.view.Choreographer
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Sukant's pet, CIRCLE ONLY. The full alpha pet stands inside a soft
 * theme-glass circle disc; outside the circle the view is fully
 * transparent — no square video card, no rounded-rect scene, no
 * full-bleed rectangle, in any state or placement (welcome hero,
 * top medallion via [PetCircleView], reply avatar, overlay, the
 * travelling / "Hi!" clone).
 *
 * Depth (he must look 3D, not pasted): a soft radial glow pooled
 * behind him that fades fully transparent by ~70% of the circle
 * radius — no hard disc edge, no rim plate, the chat shows through
 * around him — plus a soft ground-shadow ellipse under his feet
 * that breathes with him, and parallax: the pet layer drifts a few
 * px with gaze / breathing while the glow stays put, so he floats
 * in the circle instead of being printed on it. While he works, one
 * subtle ring expands INSIDE the circle (0.80 -> 0.96 of the radius,
 * behind the pet, never clipped, never overlapping neighbours);
 * idle / welcome / reply / talking / listening have no ring at all.
 *
 * Playback: alpha animated WebP via [AnimatedImageDrawable]
 * (ImageDecoder, API 28+), two slots crossfaded slowly and ONLY at
 * the current loop's boundary (never mid-animation). Asset naming
 * (base64 text, decoded once and cached process-wide):
 *   mascot/pet_<state>.b64        animated alpha WebP bytes
 *                                 (pet_<state>.webp.b64 also accepted)
 *   mascot/pet_<state>_still.b64  alpha still pose (API < 28 /
 *                                 animations off / decode failure)
 * Fallback chain per state: animated alpha -> alpha still -> first
 * frame of the animated asset -> legacy opaque still pose clipped
 * inside the circle (interim only, so the pet is never blank while
 * alpha assets land). Non-WebP bytes (e.g. the old VP9 scene videos)
 * are treated as unavailable: no square scenes ever again.
 *
 * Task mapping, gaze, blink (legacy-still path; alpha loops carry
 * their own), idle-to-sleeping, one-shot wave/happy and lifecycle
 * (animate only attached + visible + system animations on) are kept
 * from the previous engine. Colours come only from
 * [ChatThemeColors] — zero static hex (AGENTS.md).
 */
class JarvisMascotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** How much procedural life (breathing / parallax) is layered on. */
    enum class MotionMode { FLOW, FACE_ONLY, SUBTLE }

    var motionMode: MotionMode = MotionMode.FLOW
        set(value) { field = value; invalidate() }

    private val faceOnly: Boolean get() = motionMode == MotionMode.FACE_ONLY

    /** Procedural-motion amplitude: anchored in the medallion, half for avatars. */
    private val bodyAmp: Float
        get() = when (motionMode) {
            MotionMode.FACE_ONLY -> 0.35f
            MotionMode.SUBTLE -> 0.5f
            MotionMode.FLOW -> 1f
        }

    /**
     * Legacy welcome flag, kept for call-site compatibility. There is
     * no full-bleed scene any more: welcome is simply a very large
     * circle (sized by the layout / ChatFragment), transparent outside.
     */
    var fullBleed: Boolean = false
        set(value) { field = value; invalidate() }

    /** Welcome surface: play the wave greeting loop. */
    var useAnimatedScene: Boolean = false
        set(value) { field = value; if (value) setTask(PetTask.WELCOME); invalidate() }

    /**
     * Circle diameter as a fraction of the view's smaller side.
     * The view IS the circle in every placement (welcome, top,
     * reply, traveller), so this stays 1.0: identical geometry
     * everywhere is what makes travel landings exact.
     */
    var discFraction: Float = 1f
        set(value) { field = value.coerceIn(0.5f, 1f); shaderKey = 0; invalidate() }

    /** Distinct animation per task/state, always inside the circle. */
    enum class PetTask {
        IDLE, WELCOME, ASK, DEBUG, CODE, DEVELOP, SEARCH,
        TALKING, LISTENING, HAPPY, ERROR, SLEEPING, WAVE
    }

    var task: PetTask = PetTask.IDLE
        private set
    private var prevTask: PetTask = PetTask.IDLE
    private var taskMix = 1f // 0..1 crossfade prevTask -> task, eased in advance()
    private var idleSec = 0f // long idle melts into sleeping
    private var pendingTask: PetTask? = null

    fun setTask(next: PetTask) {
        if (next == task) { pendingTask = null; return }
        // Never change in the middle: queue until the current alpha
        // loop is about to restart, then slow-crossfade. Still /
        // animations-off switches happen immediately.
        val front = slots[frontSlot]
        if (running && front?.isAnimated == true && taskMix > 0.95f &&
            loopRemainingMs(front) > LOOP_RELEASE_WINDOW_MS
        ) {
            pendingTask = next
            return
        }
        applyTask(next)
    }

    private fun applyTask(next: PetTask) {
        pendingTask = null
        prevTask = task
        task = next
        idleSec = 0f
        excited = next in setOf(
            PetTask.ASK, PetTask.DEBUG, PetTask.CODE, PetTask.DEVELOP, PetTask.SEARCH
        )
        talking = next == PetTask.TALKING
        val animations = GlassMotion.animationsOn(this)
        taskMix = if (animations && isAttachedToWindow) 0f else 1f
        syncSlots()
        invalidate()
    }

    /** At the loop boundary (or if playback stalled), release the queued task. */
    private fun releasePendingAtLoopBoundary() {
        val next = pendingTask ?: return
        val front = slots[frontSlot]
        if (front?.isAnimated != true || loopRemainingMs(front) <= LOOP_RELEASE_WINDOW_MS) {
            applyTask(next)
        }
    }

    /**
     * Ms until the current loop is expected to restart.
     * AnimatedImageDrawable exposes no duration, so this uses the
     * last true loop end reported via Animatable2 callbacks when
     * available, else an estimate from when the slot started. A
     * just-ended loop (within the release window) counts as due.
     */
    private fun loopRemainingMs(slot: Slot): Long {
        val duration = slot.durationMs.coerceAtLeast(1L)
        val anchor = if (slot.lastLoopEndSec >= 0f) slot.lastLoopEndSec
            else slot.startElapsedSec
        val playedMs = ((elapsedSec - anchor) * 1000f).toLong().coerceAtLeast(0L)
        val intoLoop = playedMs % duration
        // Right at a boundary: release now rather than a full loop later.
        if (slot.lastLoopEndSec >= 0f && playedMs <= LOOP_RELEASE_WINDOW_MS) return 0L
        return duration - intoLoop
    }

    // ---- Two playback slots, crossfaded; front = current task. ----
    private class Slot(
        val stateName: String,
        val drawable: Drawable?,
        val isAnimated: Boolean,
        val isLegacyStill: Boolean,
        val durationMs: Long
    ) {
        var startElapsedSec: Float = 0f
        /** Draw-clock time of the last true loop end, -1 = none seen. */
        var lastLoopEndSec: Float = -1f
        val intrinsicW: Int get() = drawable?.intrinsicWidth?.takeIf { it > 0 } ?: 1
        val intrinsicH: Int get() = drawable?.intrinsicHeight?.takeIf { it > 0 } ?: 1
    }

    private val slots = arrayOfNulls<Slot>(2)
    private var frontSlot = 0
    private var running = false
    private var excited = false
    private var talking = false
    private var excitedBlend = 0f
    private var talkingBlend = 0f

    // Continuous clock: never resets, so detach/reattach or a state
    // switch can never restart the flow and cut the pose.
    private var lastFrameNanos = 0L
    private var elapsedSec = 0f
    private var breathPhase = 0f
    private var swayPhase = 0f
    private var mouthPhase = 0f
    private var energy = 0f // smoothed 0 idle .. 0.55 talking .. 1 working
    private var frameCount = 0

    // Gaze in -1..1, smoothed; drives pet parallax inside the glass.
    private var gazeTargetX = 0f
    private var gazeTargetY = 0f
    private var gazeX = 0f
    private var gazeY = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isDither = true
        isFilterBitmap = true
    }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val groundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val clipPath = Path()
    private var shaderKey = 0
    private var themeSignature: String? = null

    private var drawablesPausedForVisibility = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            // Animate only while actually on screen: reply avatars
            // scrolled away (or under the header) pause their
            // drawables instead of burning frames nobody can see.
            if (!isShown) {
                if (!drawablesPausedForVisibility) {
                    drawablesPausedForVisibility = true
                    stopDrawables()
                }
                lastFrameNanos = 0L
                Choreographer.getInstance().postFrameCallback(this)
                return
            }
            if (drawablesPausedForVisibility) {
                drawablesPausedForVisibility = false
                startDrawables()
            }
            val dt = if (lastFrameNanos == 0L) 0.016f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f)
                .coerceIn(0.001f, 0.05f)
            lastFrameNanos = frameTimeNanos
            advance(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun advance(dt: Float) {
        elapsedSec += dt
        if (++frameCount % 30 == 0 && themeSignature != ChatThemeColors.signature()) {
            themeSignature = ChatThemeColors.signature()
            shaderKey = 0
        }
        if (task == PetTask.IDLE && motionMode != MotionMode.SUBTLE) {
            idleSec += dt
            if (idleSec > 45f) setTask(PetTask.SLEEPING)
        }
        val energyTarget = if (excited) 1f else if (talking) 0.55f else 0f
        energy = approach(energy, energyTarget, dt, 0.60f)
        excitedBlend = approach(excitedBlend, if (excited) 1f else 0f, dt, 0.45f)
        talkingBlend = approach(talkingBlend, if (talking) 1f else 0f, dt, 0.45f)
        releasePendingAtLoopBoundary()
        taskMix = approach(taskMix, 1f, dt, 0.09f) // ~280ms melt; longer showed two characters ghosting
        if (taskMix > 0.99f) releaseBackSlot()
        gazeX = approach(gazeX, gazeTargetX, dt, if (faceOnly) 0.38f else 0.28f)
        gazeY = approach(gazeY, gazeTargetY, dt, if (faceOnly) 0.38f else 0.28f)
        breathPhase += dt * (1.7f + energy * 1.6f)
        swayPhase += dt * (0.45f + energy * 0.55f)
        mouthPhase += dt * 4.2f
    }

    private fun approach(current: Float, target: Float, dt: Float, tau: Float): Float =
        current + (target - current) * (1f - kotlin.math.exp(-dt / tau))

    private fun smooth(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        // Fully transparent outside the circle: no background, ever.
        background = null
        if (attrs != null) {
            val a = context.obtainStyledAttributes(attrs, R.styleable.JarvisMascotView)
            motionMode = when (a.getInt(R.styleable.JarvisMascotView_motionMode, 0)) {
                1 -> MotionMode.FACE_ONLY
                2 -> MotionMode.SUBTLE
                else -> MotionMode.FLOW
            }
            a.recycle()
        }
        themeSignature = ChatThemeColors.signature()
    }

    // ------------------------------------------------------------------
    // Public state API (unchanged from the scene-video engine)
    // ------------------------------------------------------------------

    /** Thinking/working. */
    fun setExcited(value: Boolean) {
        if (value) {
            if (!excited) setTask(PetTask.DEVELOP)
        } else if (excited) setTask(PetTask.IDLE)
        excited = value
        if (value) talking = false
        invalidate()
    }

    /** Talking. */
    fun setTalking(value: Boolean) {
        if (value) setTask(PetTask.TALKING)
        else if (talking) setTask(PetTask.IDLE)
        talking = value
        if (value) excited = false
        invalidate()
    }

    /**
     * Look toward ([x], [y]), each in -1..1. Eased internally into a
     * parallax drift of the pet inside the glass (the disc stays put,
     * the highlight counter-shifts), so callers may retarget freely.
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

    /** One friendly wave, then melt back to the previous state. */
    fun waveOnce() {
        oneShotTask(PetTask.WAVE, if (GlassMotion.animationsOn(this)) 3400L else 1100L)
        if (isAttachedToWindow && visibility == VISIBLE) start()
        invalidate()
    }

    /** One happy smile, then melt back. */
    fun happyOnce() {
        oneShotTask(PetTask.HAPPY, if (GlassMotion.animationsOn(this)) 3000L else 1100L)
        if (isAttachedToWindow && visibility == VISIBLE) start()
        invalidate()
    }

    private fun oneShotTask(next: PetTask, holdMs: Long) {
        if (task == next) return
        val restore = task
        setTask(next)
        postDelayed({ if (task == next) setTask(restore) }, holdMs)
    }

    // ------------------------------------------------------------------
    // Lifecycle: animate only while attached, visible, animations on.
    // ------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (themeSignature != ChatThemeColors.signature()) {
            themeSignature = ChatThemeColors.signature()
            shaderKey = 0
        }
        syncSlots()
        if (visibility == VISIBLE) start() else stopDrawables()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) start() else stop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && isAttachedToWindow && this.visibility == VISIBLE) {
            start()
        } else {
            stop()
        }
    }

    private fun start() {
        if (!GlassMotion.animationsOn(this)) {
            // Calm alpha still, honest about state; no clock running.
            running = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            stopDrawables()
            taskMix = 1f
            releaseBackSlot()
            syncSlots()
            invalidate()
            return
        }
        syncSlots()
        startDrawables()
        if (running) return
        running = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        stopDrawables()
    }

    private fun startDrawables() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        slots.forEach { slot ->
            val d = slot?.drawable as? AnimatedImageDrawable ?: return@forEach
            d.callback = this
            if (!d.isRunning) runCatching { d.start() }
        }
    }

    private fun stopDrawables() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        slots.forEach { slot ->
            (slot?.drawable as? AnimatedImageDrawable)?.let {
                runCatching { if (it.isRunning) it.stop() }
            }
        }
    }

    override fun verifyDrawable(who: Drawable): Boolean =
        slots.any { it?.drawable === who } || super.verifyDrawable(who)

    override fun invalidateDrawable(drawable: Drawable) {
        // Animated frame ready. The choreographer already redraws
        // while running; this covers the first frame after attach.
        invalidate()
    }

    // ------------------------------------------------------------------
    // Slot management + asset loading
    // ------------------------------------------------------------------

    private fun stateName(t: PetTask): String = when (t) {
        PetTask.WELCOME, PetTask.WAVE -> "wave"
        PetTask.IDLE -> "idle"
        PetTask.ASK -> "ask"
        PetTask.DEBUG -> "debug"
        PetTask.CODE -> "code"
        PetTask.DEVELOP -> "develop"
        PetTask.SEARCH -> "search"
        PetTask.TALKING -> "talking"
        PetTask.LISTENING -> "listening"
        PetTask.HAPPY -> "happy"
        PetTask.ERROR -> "error"
        PetTask.SLEEPING -> "sleeping"
    }

    /** Legacy opaque still pose per task (interim fallback only). */
    private fun legacyPoseName(t: PetTask): String = when (t) {
        PetTask.ASK -> "thinking"
        PetTask.DEBUG -> "debug"
        PetTask.CODE -> "code"
        PetTask.DEVELOP -> "develop"
        PetTask.SEARCH -> "search"
        PetTask.LISTENING -> "listening"
        PetTask.HAPPY -> "happy"
        PetTask.ERROR -> "error"
        PetTask.SLEEPING -> "sleeping"
        PetTask.WELCOME, PetTask.WAVE -> "wave"
        PetTask.IDLE, PetTask.TALKING -> "idle"
    }

    /** Ensure front slot shows [task], back slot [prevTask] mid-melt. */
    private fun syncSlots() {
        val curName = stateName(task)
        val front = slots[frontSlot]
        val animations = GlassMotion.animationsOn(this)
        if (front == null || front.stateName != curName ||
            (animations && !front.isAnimated &&
                PetAssets.hasAnimated(context, curName)) ||
            (!animations && front.isAnimated)
        ) {
            // Rotate: current front becomes the fading-out back slot.
            val oldFront = front
            frontSlot = 1 - frontSlot
            releaseSlot(slots[frontSlot])
            slots[frontSlot] = loadSlot(curName)
            slots[1 - frontSlot] = oldFront
            if (taskMix >= 0.99f) releaseBackSlot()
        }
        if (taskMix < 0.99f) {
            val prevName = stateName(prevTask)
            val back = slots[1 - frontSlot]
            if (back == null || back.stateName != prevName) {
                releaseSlot(back)
                slots[1 - frontSlot] = loadSlot(prevName)
            }
        }
        slots[frontSlot]?.startElapsedSec = elapsedSec
        if (running) startDrawables()
    }

    private fun releaseBackSlot() {
        releaseSlot(slots[1 - frontSlot])
        slots[1 - frontSlot] = null
    }

    private fun releaseSlot(slot: Slot?) {
        if (slot == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (slot.drawable as? AnimatedImageDrawable)?.let {
                runCatching { if (it.isRunning) it.stop() }
                it.callback = null
            }
        }
        slot.drawable?.callback = null
    }

    /**
     * Load one state's drawable through the fallback chain. Animated
     * alpha WebP when allowed; alpha still otherwise; legacy opaque
     * still last so the circle is never empty.
     */
    private fun loadSlot(state: String): Slot {
        val animations = GlassMotion.animationsOn(this)
        if (animations && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PetAssets.animatedDrawable(context, state)?.let { drawable ->
                val animated = drawable is AnimatedImageDrawable
                if (animated) {
                    (drawable as AnimatedImageDrawable).repeatCount =
                        AnimatedImageDrawable.REPEAT_INFINITE
                }
                drawable.callback = this
                val slot = Slot(
                    state, drawable, animated, isLegacyStill = false,
                    durationMs = loopDurationMs(state)
                )
                if (animated) {
                    // True loop-boundary signal for queued task changes.
                    (drawable as AnimatedImageDrawable).registerAnimationCallback(
                        object : Animatable2.AnimationCallback() {
                            override fun onAnimationEnd(d: Drawable?) {
                                slot.lastLoopEndSec = elapsedSec
                                releasePendingAtLoopBoundary()
                            }
                        }
                    )
                }
                return slot
            }
        }
        PetAssets.stillBitmap(context, state)?.let { bitmap ->
            val drawable = BitmapDrawable(resources, bitmap)
            drawable.callback = this
            return Slot(state, drawable, false, false, loopDurationMs(state))
        }
        val legacy = PetAssets.legacyBitmap(context, legacyPoseName(taskForState(state)))
        val drawable = legacy?.let { BitmapDrawable(resources, it) }
        drawable?.callback = this
        return Slot(state, drawable, false, true, loopDurationMs(state))
    }

    private fun taskForState(state: String): PetTask = when (state) {
        "wave" -> PetTask.WAVE
        "ask" -> PetTask.ASK
        "debug" -> PetTask.DEBUG
        "code" -> PetTask.CODE
        "develop" -> PetTask.DEVELOP
        "search" -> PetTask.SEARCH
        "talking" -> PetTask.TALKING
        "listening" -> PetTask.LISTENING
        "happy" -> PetTask.HAPPY
        "error" -> PetTask.ERROR
        "sleeping" -> PetTask.SLEEPING
        else -> PetTask.IDLE
    }

    // ------------------------------------------------------------------
    // Drawing: glass disc, ground shadow, alpha pet, rim + specular.
    // Nothing is painted outside the circle.
    // ------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val diameter = min(width, height).toFloat() * discFraction
        if (diameter <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = diameter / 2f
        ensureShaders(diameter, cx, cy)
        // NO disc, glow, ring, shade or specular plate at all:
        // on the black theme every one of those rendered as a dark
        // halo circle behind him (12208 screenshot). The alpha pet
        // stands directly on the chat background, transparent
        // everywhere around him; only a soft ground shadow under
        // his feet gives 3D presence. No circular clip either,
        // so motion extremes can never be cut by a rim.
        drawGroundShadow(canvas, cx, cy, radius)
        drawPetSlots(canvas, cx, cy, radius)
    }

    override fun dispatchDraw(canvas: Canvas) {
        // No children (playback is drawable-based): onDraw paints the
        // circle, and nothing else may paint outside it.
    }

    /**
     * One soft ring (plus a fainter echo) expanding from 0.80 to
     * 0.96 of the circle radius while working. Fully contained:
     * stroke included it never reaches the rim, so parents with
     * clipChildren, neighbours and the steps below are never touched.
     */
    private fun drawWorkingRing(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val density = resources.displayMetrics.density
        val accent = ChatThemeColors.accent(context)
        for (i in 0..1) {
            val phase = ((elapsedSec / 2.4f) + i * 0.5f) % 1f
            val r = radius * (0.80f + 0.16f * phase)
            rimPaint.shader = null
            rimPaint.color = ColorUtils.setAlphaComponent(
                accent, ((1f - phase) * if (i == 0) 96f else 54f).toInt().coerceIn(0, 255)
            )
            rimPaint.strokeWidth = max(1f, (2.2f - phase * 1.1f) * density)
            canvas.drawCircle(cx, cy, r, rimPaint)
        }
    }

    private fun ensureShaders(diameter: Float, cx: Float, cy: Float) {
        val key = (diameter.toInt() * 31 + width) * 31 + height
        if (shaderKey == key) return
        shaderKey = key
        val light = ChatThemeColors.isLight(context)
        val accent = ChatThemeColors.accent(context)
        val secondary = ChatThemeColors.secondary(context)
        val radius = diameter / 2f

        // Preview-exact saturated accent glow (never sheet white:
        // that painted an opaque white plate behind a white pet).
        val top = ColorUtils.blendARGB(accent, android.graphics.Color.WHITE, 0.30f)
        val mid = ColorUtils.blendARGB(accent, android.graphics.Color.WHITE, 0.45f)
        val bottom = mid
        // Glow, not a plate: strongest behind the body, fading to
        // fully transparent by 70% of the radius so there is no
        // visible disc edge in either theme and the chat (or fog)
        // shows through around the pet.
        discPaint.shader = RadialGradient(
            cx, cy - radius * 0.04f, radius,
            intArrayOf(
                ColorUtils.setAlphaComponent(top, if (light) 140 else 107),
                ColorUtils.setAlphaComponent(mid, if (light) 71 else 46),
                ColorUtils.setAlphaComponent(bottom, 0),
                ColorUtils.setAlphaComponent(bottom, 0)
            ),
            floatArrayOf(0f, 0.42f, 0.70f, 0.70f),
            Shader.TileMode.CLAMP
        )
        // Vignette shade gathering at the lower rim.
        val shade = ChatThemeColors.textPrimary(context)
        shadePaint.shader = RadialGradient(
            cx, cy - radius * 0.30f, radius * 1.18f,
            intArrayOf(
                ColorUtils.setAlphaComponent(shade, 0),
                ColorUtils.setAlphaComponent(shade, 0),
                ColorUtils.setAlphaComponent(shade, if (light) 6 else 12),
                ColorUtils.setAlphaComponent(shade, 0)
            ),
            floatArrayOf(0f, 0.60f, 0.78f, 0.92f),
            Shader.TileMode.CLAMP
        )
        // Ground shadow: always black, soft radial falloff.
        // Theme ink is white on dark themes and painted a grey
        // halo ellipse under him; black simply deepens the bg.
        groundPaint.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                ColorUtils.setAlphaComponent(
                    android.graphics.Color.BLACK, if (light) 42 else 90
                ),
                ColorUtils.setAlphaComponent(android.graphics.Color.BLACK, 0)
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        specularPaint.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                ColorUtils.setAlphaComponent(
                    android.graphics.Color.WHITE, if (light) 20 else 28
                ),
                ColorUtils.setAlphaComponent(android.graphics.Color.WHITE, 0)
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    /** Ellipse shadow under his feet; tightens as he breathes up. */
    private fun drawGroundShadow(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val breath = sin(breathPhase) * bodyAmp
        val rx = radius * (0.54f - 0.035f * breath)
        val ry = radius * 0.115f
        val shadowCx = cx + gazeX * radius * 0.012f
        // Shadow sits under the feet/desk of the current state
        // (wide scenes are shifted up, so their shadow rises too).
        val shadowFrac = slots[frontSlot]?.let { fitFor(it.stateName).third } ?: 0.80f
        val shadowCy = cy + radius * shadowFrac
        canvas.save()
        canvas.translate(shadowCx, shadowCy)
        canvas.scale(rx, ry)
        // Unit radial gradient scaled into an ellipse.
        canvas.drawCircle(0f, 0f, 1f, groundPaint)
        canvas.restore()
    }

    /** Specular glass highlight, counter-shifting against the gaze. */
    private fun drawSpecular(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val hx = cx - radius * 0.38f - gazeX * radius * 0.030f
        val hy = cy - radius * 0.48f - gazeY * radius * 0.020f
        canvas.save()
        canvas.translate(hx, hy)
        canvas.rotate(-24f)
        canvas.scale(radius * 0.62f, radius * 0.34f)
        canvas.drawCircle(0f, 0f, 1f, specularPaint)
        canvas.restore()
    }

    /**
     * The alpha pet, full body standing, filling the circle: fit
     * inside a [PET_FIT] box, feet planted near the ground shadow,
     * breathing scale + gaze parallax for depth. Back slot melts out
     * under the front slot on a state change.
     */
    private fun drawPetSlots(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val mix = smooth(taskMix)
        val back = slots[1 - frontSlot]
        val front = slots[frontSlot]
        // True crossfade with no alpha dip and no flash: the old
        // pose stays fully opaque underneath while the new pose
        // melts in over it (never both semi-transparent, which let
        // the background ghost through mid-change).
        if (back != null && mix < 0.99f) {
            // Back pose fades OUT as front fades in: keeping it
            // fully opaque under a semi-transparent front showed
            // two overlapping characters (the glitch Sukant saw).
            drawSlot(canvas, back, cx, cy, radius, (1f - mix) * 255f)
        }
        if (front != null) {
            drawSlot(canvas, front, cx, cy, radius, mix * 255f)
            if (front.isLegacyStill) drawLegacyLife(canvas, cx, cy, radius, mix)
        }
    }

    private fun petRect(slot: Slot, cx: Float, cy: Float, radius: Float): RectF {
        val diameter = radius * 2f
        // Per-state normalisation (see fitFor): standing body
        // ~84% of the circle, wide scenes shifted up inside 92%
        // of the radius. Legacy opaque stills cover-fill instead.
        val (stateScale, stateDy, _) = fitFor(slot.stateName)
        val box = diameter * PET_FIT * if (slot.isLegacyStill) 1f else stateScale
        // Alpha pet: fit inside, full body. Legacy opaque still
        // (interim): cover-fill so no square scene edges show.
        val scale = if (slot.isLegacyStill) {
            max(diameter / slot.intrinsicW, diameter / slot.intrinsicH)
        } else {
            min(box / slot.intrinsicW, box / slot.intrinsicH)
        }
        val breathScale = 1f + sin(breathPhase) * 0.008f * bodyAmp *
            (1f + energy * 0.7f)
        val petW = slot.intrinsicW * scale * breathScale
        val petH = slot.intrinsicH * scale * breathScale
        // Parallax: pet drifts with the gaze and a slow sway; the
        // disc/highlight stay put, which is what reads as depth.
        // Kept tiny: normalised alpha already reaches 92% of the
        // radius, so parallax + bob + breathing together must stay
        // well inside the remaining margin — nothing ever clips.
        val parallaxX = gazeX * diameter * (if (faceOnly) 0.005f else 0.008f) +
            sin(swayPhase) * diameter * 0.002f * bodyAmp
        val bob = sin(breathPhase) * diameter * 0.003f * bodyAmp +
            gazeY * diameter * 0.003f
        val left = cx - petW / 2f + parallaxX
        // Centre-anchor the canvas in the circle plus the state's
        // vertical shift; body height/centre consistent across 12.
        val shiftY = if (slot.isLegacyStill) 0f else stateDy * diameter
        val bottom = cy + petH / 2f + bob + shiftY
        return RectF(left, bottom - petH, left + petW, bottom)
    }

    private fun drawSlot(
        canvas: Canvas, slot: Slot, cx: Float, cy: Float, radius: Float, alpha: Float
    ) {
        val drawable = slot.drawable ?: return
        val rect = petRect(slot, cx, cy, radius)
        // Soft drop shadow under the pet himself (still poses get a
        // true silhouette shadow; animated frames rely on the ground
        // ellipse so we never double-draw the animation).
        if (drawable is BitmapDrawable && !slot.isLegacyStill) {
            paint.alpha = alpha.toInt().coerceIn(0, 255)
            // Black shadow only: theme ink is white on dark and
            // fringed his silhouette with a pale halo.
            paint.setShadowLayer(
                radius * 0.03f, 0f, radius * 0.02f,
                ColorUtils.setAlphaComponent(
                    android.graphics.Color.BLACK, 70
                )
            )
            canvas.drawBitmap(
                drawable.bitmap, null,
                RectF(rect.left, rect.top, rect.right, rect.bottom), paint
            )
            paint.clearShadowLayer()
            paint.alpha = 255
            return
        }
        drawable.alpha = alpha.toInt().coerceIn(0, 255)
        drawable.bounds = Rect(
            rect.left.toInt(), rect.top.toInt(),
            rect.right.toInt(), rect.bottom.toInt()
        )
        drawable.draw(canvas)
        drawable.alpha = 255
    }

    /**
     * Interim life over a legacy opaque still (only until the alpha
     * asset for this state lands): slow blink, expression melts and
     * talking mouth, all inside the circle — the same beats the old
     * engine had, minus the square scene.
     */
    private fun drawLegacyLife(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, mix: Float
    ) {
        if (!GlassMotion.animationsOn(this)) return
        val t = elapsedSec
        val blinkPhase = t % 4.8f
        val blinkRaw = when {
            blinkPhase < 0.38f -> smooth(blinkPhase / 0.38f)
            blinkPhase < 0.58f -> 1f
            blinkPhase < 1.12f -> smooth(1f - (blinkPhase - 0.58f) / 0.54f)
            else -> 0f
        }.coerceIn(0f, 1f)
        val blinkWeight = blinkRaw * (1f - excitedBlend) * (1f - talkingBlend)
        drawLegacyPose(canvas, "blink", blinkWeight * mix, cx, cy, radius)

        val mouthCycle = (0.5f + 0.5f * sin(mouthPhase) * sin(t * 1.5f + 0.7f))
            .coerceIn(0f, 1f)
        drawLegacyPose(
            canvas, "talking", talkingBlend * (1f - mouthCycle) * mix, cx, cy, radius
        )
        drawLegacyPose(
            canvas, "talking2", talkingBlend * mouthCycle * mix, cx, cy, radius
        )

        // Rare idle behaviour: happy smile melts in and out slowly.
        val phase = t % 16f
        val behaviour = when {
            phase < 12f -> 0f
            phase < 13.1f -> smooth((phase - 12f) / 1.1f)
            phase < 14.9f -> 1f
            else -> smooth(1f - (phase - 14.9f) / 1.1f)
        }.coerceIn(0f, 1f) * (1f - excitedBlend) * (1f - talkingBlend) *
            if (task == PetTask.IDLE || task == PetTask.WELCOME) 1f else 0f
        drawLegacyPose(canvas, "happy", behaviour * mix, cx, cy, radius)
    }

    private fun drawLegacyPose(
        canvas: Canvas, pose: String, weight: Float,
        cx: Float, cy: Float, radius: Float
    ) {
        if (weight <= 0.003f) return
        val bitmap = PetAssets.legacyBitmap(context, pose) ?: return
        val diameter = radius * 2f
        val scale = max(diameter / bitmap.width, diameter / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val left = cx - w / 2f + gazeX * diameter * 0.008f
        val bottom = cy + h / 2f
        paint.alpha = (weight.coerceIn(0f, 1f) * 255).toInt()
        canvas.drawBitmap(bitmap, null, RectF(left, bottom - h, left + w, bottom), paint)
        paint.alpha = 255
    }

    companion object {
        /** Base canvas fit; per-state scale lives in [fitFor]. */
        private const val PET_FIT = 1f

        /** Release a queued task this long before the loop restarts. */
        private const val LOOP_RELEASE_WINDOW_MS = 1400L

        /** Assumed loop length when the asset reports none. */
        private const val DEFAULT_LOOP_MS = 2600L

        /**
         * True baked loop length per state (24fps alpha WebP), so a
         * queued task change is released at the animation's natural
         * end even before the first Animatable2 loop callback.
         */
        fun loopDurationMs(state: String): Long = when (state) {
            // ask/code/develop/sleeping are baked ping-pong loops
            // (forward+reverse) so the seam never jumps.
            "ask" -> 3917L
            "code" -> 4750L
            "debug", "listening" -> 2416L
            "develop" -> 4500L
            "error" -> 2583L
            "happy", "search" -> 5039L
            "idle" -> 3750L
            "sleeping" -> 3583L
            "talking" -> 2166L
            "wave" -> 4800L
            else -> DEFAULT_LOOP_MS
        }

        /**
         * Per-state normalisation of the 576 alpha canvas onto the
         * circle: (canvas scale vs circle diameter, vertical shift
         * as a fraction of diameter, ground-shadow Y as a fraction
         * of radius). Standing poses scale 1.20 so the body is
         * ~84% of the circle (asset body is 403/576 = 70%) with
         * every alpha pixel within ~92% of the radius and >=39px
         * (576-scale) margins. Wide scenes (code/develop/search/
         * sleeping) have props in the bottom corners already near
         * the rim, so they scale ~1.10 and shift up: props stay
         * within 92% of the radius, margins >=35px, nothing clips
         * at motion extremes. Body centre/height stay consistent
         * across states; the preview uses this exact table.
         */
        fun fitFor(state: String): Triple<Float, Float, Float> = when (state) {
            "code" -> Triple(1.095f, -0.059f, 0.56f)
            "develop" -> Triple(1.10f, -0.056f, 0.60f)
            "search" -> Triple(1.095f, -0.035f, 0.67f)
            "sleeping" -> Triple(1.115f, -0.059f, 0.58f)
            "debug" -> Triple(1.28f, -0.014f, 0.84f)
            "wave" -> Triple(1.28f, 0f, 0.84f)
            else -> Triple(1.28f, -0.007f, 0.84f)
        }

        /**
         * Pick the pet animation for a work mode + what Jarvis is
         * doing right now: searching/researching, writing files/code,
         * or the mode's own animation.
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

    /**
     * Decoded pet assets, shared by every mascot on screen. Bytes and
     * still bitmaps are cached process-wide (bounded); animated
     * drawables are created per view (bounds/alpha/callback are
     * per-drawable) from the cached bytes.
     */
    private object PetAssets {
        private const val MAX_CACHED_BYTES = 28 * 1024 * 1024
        private val bytesCache = LinkedHashMap<String, ByteArray>()
        private var bytesCached = 0
        private val stillCache = HashMap<String, Bitmap?>()
        private val legacyCache = HashMap<String, Bitmap?>()
        private val animatedFailed = HashSet<String>()

        /** Raw decoded bytes for mascot/<name>.b64, or null if absent. */
        @Synchronized
        fun bytes(context: Context, name: String): ByteArray? {
            bytesCache[name]?.let { return it }
            val decoded = runCatching {
                val assets = context.applicationContext.assets
                fun read(asset: String): String =
                    assets.open(asset).bufferedReader().use { it.readText() }
                // Oversize animations ship as two halves
                // (<name>.part1.b64 + <name>.part2.b64) so every
                // push batch stays under the connector size limit
                // without dropping asset quality.
                // Parts first: a stale single file from an older
                // release must never shadow the split asset.
                val text = runCatching {
                    read("mascot/$name.part1.b64") +
                        read("mascot/$name.part2.b64")
                }.getOrElse { read("mascot/$name.b64") }
                Base64.decode(text, Base64.DEFAULT)
            }.getOrNull() ?: return null
            if (decoded.size <= MAX_CACHED_BYTES) {
                while (bytesCached + decoded.size > MAX_CACHED_BYTES &&
                    bytesCache.isNotEmpty()
                ) {
                    val eldest = bytesCache.entries.first()
                    bytesCached -= eldest.value.size
                    bytesCache.remove(eldest.key)
                }
                bytesCache[name] = decoded
                bytesCached += decoded.size
            }
            return decoded
        }

        private fun isWebP(bytes: ByteArray): Boolean =
            bytes.size > 12 &&
                bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()

        /** Animated asset bytes: pet_<state>.b64 (or .webp.b64), WebP only. */
        fun animatedBytes(context: Context, state: String): ByteArray? {
            for (name in listOf("pet_$state", "pet_$state.webp")) {
                val bytes = bytes(context, name) ?: continue
                if (isWebP(bytes)) return bytes
                // Present but not WebP (old VP9 scene): never shown.
                return null
            }
            return null
        }

        @Synchronized
        fun hasAnimated(context: Context, state: String): Boolean =
            state !in animatedFailed && animatedBytes(context, state) != null

        /**
         * Alpha animated WebP drawable for [state] (API 28+), or null
         * when the asset is missing / not WebP / undecodable. A
         * static WebP decodes to a plain BitmapDrawable, which is
         * still a correct alpha pose.
         */
        fun animatedDrawable(context: Context, state: String): Drawable? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
            val bytes = animatedBytes(context, state) ?: return null
            val drawable = runCatching {
                val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                ImageDecoder.decodeDrawable(source)
            }.getOrNull()
            if (drawable == null) synchronized(this) { animatedFailed.add(state) }
            return drawable
        }

        /**
         * Alpha still pose for [state]: pet_<state>_still.b64 first,
         * then the first frame of the animated asset. Null when
         * neither exists yet (caller falls back to the legacy pose).
         */
        @Synchronized
        fun stillBitmap(context: Context, state: String): Bitmap? {
            if (stillCache.containsKey(state)) return stillCache[state]
            var bitmap: Bitmap? = null
            for (name in listOf(
                "pet_${state}_still", "pet_${state}_still.webp",
                "pet_${state}_still.png"
            )) {
                val bytes = bytes(context, name) ?: continue
                bitmap = decodeBitmap(bytes)
                if (bitmap != null) break
            }
            if (bitmap == null) {
                animatedBytes(context, state)?.let { bitmap = decodeBitmap(it) }
            }
            stillCache[state] = bitmap
            return bitmap
        }

        private fun decodeBitmap(bytes: ByteArray): Bitmap? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                    return ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                }
            }
            // API 26/27: BitmapFactory handles still WebP/PNG alpha.
            return runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }

        /** Legacy opaque still (jarvis_mascot_<pose>.b64), interim only. */
        @Synchronized
        fun legacyBitmap(context: Context, pose: String): Bitmap? {
            if (legacyCache.containsKey(pose)) return legacyCache[pose]
            val bitmap = bytes(context, "jarvis_mascot_$pose")
                ?.let { decodeBitmap(it) }
            legacyCache[pose] = bitmap
            return bitmap
        }
    }
}
