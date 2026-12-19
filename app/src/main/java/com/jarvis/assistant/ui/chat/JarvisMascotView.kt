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
 * Sukant's pet, Muse-style placement with his own pet (no Muse
 * assets), per-state framing:
 *  - IDLE inside a circular card (top pet, big reply-side pet,
 *    overlay): HALF body only — hands-to-head fills the circle,
 *    standing, looking at the user / glancing here and there,
 *    blinking (the idle loop itself), belly cut by the circle's
 *    bottom rim, no legs/feet, hands and head never cut.
 *  - WORKING and every other state (ask/debug/code/develop/
 *    search/talking/listening/happy/error/wave, and sleeping —
 *    a wide scene with props, so it stays full body too): the
 *    FULL body, synced animation per task, no card/disc/glow/
 *    halo behind him, transparent on the chat background.
 *  - WELCOME hero ([fullBleed]): full-screen, very large, full
 *    body, transparent, no circle/card/square at all.
 * Framing between half and full is one shared animated parameter
 * (scale + vertical shift) applied to both playback slots, so
 * entering/leaving idle is a smooth zoom, never a jump.
 *
 * Playback: alpha animated WebP via [AnimatedImageDrawable]
 * (ImageDecoder, API 28+), two slots with a FADE-THROUGH
 * transition: the old animation fades fully out in the first
 * half while the new one is still invisible, then the new fades
 * in — the two characters are never visible together (the old
 * crossfade ghosted a second pet on top of the previous one).
 * Changes are released at the loop boundary when it is near, or
 * after a short bounded wait so the animation stays synced to
 * the task instead of lagging a whole loop behind. Asset naming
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
     * Welcome hero: full-screen, very large, FULL body, fully
     * transparent — no circle clip, no card, no half-body idle
     * framing, no square/disc. Sized by ChatFragment; the pet
     * geometry still matches the circle placements exactly (same
     * diameter maths) so the first-send traveller clone lands
     * with no size step.
     */
    var fullBleed: Boolean = false
        set(value) {
            field = value
            if (value) idleFraming = 0f
            invalidate()
        }

    /**
     * Circular-card placement (top / reply-side / overlay /
     * traveller): idle shows the half-body bust inside a subtle
     * theme circular card, clipped to the circle; every other
     * state is full body with the card faded away.
     */
    var circleCard: Boolean = true
        set(value) { field = value; invalidate() }

    /** Half-body idle framing applies only in the circular card. */
    private val halfBodyIdle: Boolean get() = circleCard && !fullBleed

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
        set(value) { field = value.coerceIn(0.5f, 1f); invalidate() }

    /** Distinct animation per task/state, always inside the circle. */
    enum class PetTask {
        IDLE, WELCOME, ASK, DEBUG, CODE, DEVELOP, SEARCH,
        TALKING, LISTENING, HAPPY, ERROR, SLEEPING, WAVE
    }

    var task: PetTask = PetTask.IDLE
        private set
    private var prevTask: PetTask = PetTask.IDLE
    private var taskMix = 1f // 0..1 fade-through prevTask -> task, advanced in advance()
    private var idleSec = 0f // long idle melts into sleeping
    private var pendingTask: PetTask? = null
    private var pendingSinceSec = 0f

    /**
     * 0 = full-body framing, 1 = idle half-body (hands-to-head)
     * framing. One shared value for BOTH slots, eased in
     * advance(), so a state change zooms smoothly between the
     * bust and the full body instead of jumping, and the two
     * slots can never sit at different sizes (ghost duplicate).
     * Starts at the idle value: a freshly bound top/reply pet is
     * already the bust, with no entrance zoom on every bind.
     */
    private var idleFraming = 1f
    private val idleFramingTarget: Float
        get() = if (task == PetTask.IDLE && halfBodyIdle) 1f else 0f

    /**
     * Switch the synced task animation. Normally the change is
     * released at the current loop's boundary when that is near
     * (pose-matched, never mid-pose), but the wait is bounded
     * ([MAX_PENDING_WAIT_MS]) so the pet reacts to the task
     * promptly instead of finishing a 4-5s loop first; either
     * way the visible change is the fade-through in
     * [drawPetSlots], never a sudden swap and never two
     * characters at once. [immediateTransition] skips the queue
     * (traveller clone greeting / hurrying to the reply pet /
     * returning home) but still fade-throughs smoothly.
     */
    fun setTask(next: PetTask, immediateTransition: Boolean = false) {
        // Any explicit task claim cancels a pending one-shot
        // restore, so wave/happy can never override working.
        if (next != PetTask.WAVE && next != PetTask.HAPPY) oneShotToken++
        if (next == task) { pendingTask = null; return }
        val front = slots[frontSlot]
        // Queue while a fade-through is still running as well as
        // while the loop is mid-flight: applying mid-transition
        // discards the fading back slot in one frame (visible
        // pop / ghost character), which is the glitch Sukant saw.
        if (!immediateTransition && running && front?.isAnimated == true &&
            (taskMix < 0.99f || loopRemainingMs(front) > LOOP_RELEASE_WINDOW_MS)
        ) {
            if (pendingTask == null) pendingSinceSec = elapsedSec
            pendingTask = next
            return
        }
        if (taskMix < 0.99f && running && GlassMotion.animationsOn(this)) {
            // Even an immediate request must not discard a slot
            // that is still fading: finish this fade-through
            // first (<= TRANSITION_MS), then apply.
            if (pendingTask == null) pendingSinceSec = elapsedSec
            pendingTask = next
            return
        }
        applyTask(next)
    }

    private fun applyTask(next: PetTask) {
        pendingTask = null
        // Same underlying animation (WELCOME <-> WAVE share "wave"):
        // never crossfade — syncSlots would load a SECOND copy of
        // the same loop out of phase and melt between the two,
        // showing a duplicated ghost pet.
        val sameAnimation = stateName(next) == stateName(task)
        prevTask = task
        task = next
        idleSec = 0f
        excited = next in setOf(
            PetTask.ASK, PetTask.DEBUG, PetTask.CODE, PetTask.DEVELOP, PetTask.SEARCH
        )
        talking = next == PetTask.TALKING
        val animations = GlassMotion.animationsOn(this)
        taskMix = if (animations && isAttachedToWindow && !sameAnimation) 0f else 1f
        // Off-screen / animations-off: framing snaps with the
        // task, so a recycled reply pet never zooms on bind.
        if (!animations || !isAttachedToWindow) idleFraming = idleFramingTarget
        syncSlots()
        if (sameAnimation) releaseBackSlot()
        invalidate()
    }

    /**
     * Release the queued task at the loop boundary, or after the
     * bounded wait so the animation stays synced to the task.
     * Never while a fade-through is still running.
     */
    private fun releasePendingAtLoopBoundary() {
        val next = pendingTask ?: return
        if (taskMix < 0.99f) return
        val front = slots[frontSlot]
        val waitedMs = ((elapsedSec - pendingSinceSec) * 1000f).toLong()
        if (front?.isAnimated != true ||
            loopRemainingMs(front) <= LOOP_RELEASE_WINDOW_MS ||
            waitedMs >= MAX_PENDING_WAIT_MS
        ) {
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
    // Ground shadow only. There is deliberately no disc, glow,
    // shade, specular or ring paint in this view at all.
    private val groundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    // No card/disc/glow/ring paint exists in any state (12220
    // video: the faint idle disc is gone for good). The circle
    // is an invisible clip only; outside it is transparent and
    // the only grounding is the soft shadow under him.
    private val circleClipPath = Path()
    /** Alpha-only DST_IN dissolve for the idle bust's lower rim. */
    private val bustFadePaint = Paint().apply {
        xfermode = android.graphics.PorterDuffXfermode(
            android.graphics.PorterDuff.Mode.DST_IN
        )
    }
    private var groundShaderLight: Boolean? = null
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
                    // Settle off-screen: a fade-through or framing
                    // zoom frozen mid-way would resume as a ghost
                    // dip / size jump when scrolled back into view.
                    taskMix = 1f
                    releaseBackSlot()
                    idleFraming = idleFramingTarget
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
            groundShaderLight = null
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
        // Linear fade-through clock (not an exponential approach,
        // whose long tail kept both slots faintly visible): the
        // old pet is fully gone by the midpoint, the new one
        // fully arrived at the end. See drawPetSlots alphas.
        if (taskMix < 1f) {
            taskMix = min(1f, taskMix + dt * 1000f / TRANSITION_MS)
            if (taskMix >= 0.99f) releaseBackSlot()
        }
        // Half-body <-> full-body zoom, synced with the fade.
        idleFraming = approach(idleFraming, idleFramingTarget, dt, 0.15f)
        if (kotlin.math.abs(idleFraming - idleFramingTarget) < 0.002f) {
            idleFraming = idleFramingTarget
        }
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
     * tiny parallax drift of the pet, so callers may retarget freely.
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

    private var oneShotToken = 0

    private fun oneShotTask(next: PetTask, holdMs: Long) {
        if (task == next) return
        val restore = task
        val token = ++oneShotToken
        setTask(next)
        postDelayed({
            // Only restore if nothing else claimed the pet since:
            // a stale restore overriding a working animation was
            // a state-mismatch / ghost source.
            if (token == oneShotToken && task == next) setTask(restore)
        }, holdMs)
    }

    // ------------------------------------------------------------------
    // Lifecycle: animate only while attached, visible, animations on.
    // ------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (themeSignature != ChatThemeColors.signature()) {
            themeSignature = ChatThemeColors.signature()
            groundShaderLight = null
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
            idleFraming = idleFramingTarget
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
        PetTask.WELCOME -> "welcome"
        PetTask.WAVE -> "wave"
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
            slots[frontSlot]?.startElapsedSec = elapsedSec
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
        // NOTE: do not restamp startElapsedSec here — syncSlots runs
        // on attach/start too, and resetting the loop anchor made
        // loopRemainingMs() wrong, releasing queued task changes
        // mid-animation (another glitch source).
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
        "welcome" -> PetTask.WELCOME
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
    // Drawing: ground shadow + transparent alpha pet only.
    // No disc/glow/halo/ring paint exists in this view.
    // ------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val diameter = min(width, height).toFloat() * discFraction
        if (diameter <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = diameter / 2f
        ensureGroundShader()
        // Circular-card placements clip to the circle: that rim
        // is what cuts the idle bust at the belly (no legs), and
        // full-body states are normalised inside ~92% of the
        // radius so the clip never touches them. The welcome
        // hero is unclipped and card-free: full body, transparent.
        val clipToCircle = circleCard && !fullBleed
        // Soft ground shadow only, in every state: under the
        // full-body feet while working, under the bust rim at
        // idle. No disc, glow, ring or border is ever painted.
        drawGroundShadow(canvas, cx, cy, radius)
        if (clipToCircle) {
            canvas.save()
            circleClipPath.reset()
            circleClipPath.addCircle(cx, cy, radius, Path.Direction.CW)
            canvas.clipPath(circleClipPath)
            if (idleFraming > 0.01f) {
                // Idle half-body: he stands behind the circular
                // card's lower edge — belly/legs dissolve into
                // the rim instead of showing feet in the circle's
                // bottom corners (which read as a small full
                // body). Hands-to-head stays fully solid; the
                // dissolve deepens with idleFraming and is gone
                // in every full-body working state.
                val layer = canvas.saveLayer(
                    cx - radius, cy - radius, cx + radius, cy + radius, null
                )
                drawPetSlots(canvas, cx, cy, radius)
                val fadeTop = cy + radius * (1.15f - 0.55f * idleFraming)
                bustFadePaint.shader = android.graphics.LinearGradient(
                    0f, fadeTop, 0f, cy + radius,
                    intArrayOf(
                        android.graphics.Color.argb(255, 0, 0, 0),
                        android.graphics.Color.argb(0, 0, 0, 0)
                    ),
                    floatArrayOf(0f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRect(
                    cx - radius, cy - radius, cx + radius, cy + radius, bustFadePaint
                )
                canvas.restoreToCount(layer)
            } else {
                drawPetSlots(canvas, cx, cy, radius)
            }
            canvas.restore()
        } else {
            drawPetSlots(canvas, cx, cy, radius)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        // No children (playback is drawable-based): onDraw paints the
        // circle, and nothing else may paint outside it.
    }

    /** Ground-shadow shader only (unit radial, scaled per draw). */
    private fun ensureGroundShader() {
        val light = ChatThemeColors.isLight(context)
        if (groundShaderLight == light) return
        groundShaderLight = light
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
        groundPaint.alpha = ((1f - 0.45f * idleFraming) * 255f).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(shadowCx, shadowCy)
        canvas.scale(rx, ry)
        // Unit radial gradient scaled into an ellipse.
        canvas.drawCircle(0f, 0f, 1f, groundPaint)
        canvas.restore()
        groundPaint.alpha = 255
    }

    /**
     * The alpha pet, full body standing, filling the circle: fit
     * inside a [PET_FIT] box, feet planted near the ground shadow,
     * breathing scale + gaze parallax for depth. Back slot melts out
     * under the front slot on a state change.
     */
    private fun drawPetSlots(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val back = slots[1 - frontSlot]
        val front = slots[frontSlot]
        // FADE-THROUGH, never a crossfade: the old animation
        // fades out over the first 55% while the new one is
        // still invisible, then the new fades in over the last
        // 55%. In the small overlap both alphas are <3%, so two
        // characters are NEVER visible together — a plain
        // crossfade (and worse, an opaque back under a
        // semi-transparent front) is exactly the second-pet
        // ghost Sukant saw. The shared idleFraming zoom and the
        // card/shadow continuity carry the eye through the dip,
        // so it reads as one smooth melt, not a sudden swap.
        // No legacy-pose overlays are drawn on top either: a
        // blink/talking pose painted over the front slot was
        // another second character; alpha loops carry their own
        // blink/gaze, and the legacy still is only a static
        // fallback for a missing asset.
        // Zero overlap: the old character is fully gone at the
        // midpoint before the new one starts arriving, so two
        // characters can never be visible together at any alpha.
        val backAlpha = 1f - smooth(taskMix / 0.5f)
        val frontAlpha = smooth((taskMix - 0.5f) / 0.5f)
        if (back != null && taskMix < 0.99f && backAlpha > 0.004f) {
            drawSlot(canvas, back, cx, cy, radius, backAlpha * 255f)
        }
        if (front != null && frontAlpha > 0.004f) {
            drawSlot(canvas, front, cx, cy, radius, frontAlpha * 255f)
        }
    }

    private fun petRect(slot: Slot, cx: Float, cy: Float, radius: Float): RectF {
        val diameter = radius * 2f
        // Per-state normalisation (see fitFor): standing body
        // ~84% of the circle, wide scenes shifted up inside 92%
        // of the radius. Legacy opaque stills cover-fill instead.
        val (stateScale, stateDy, _) = fitFor(slot.stateName)
        // Idle half-body framing (shared by both slots, eased):
        // zoom in and shift down so hands-to-head fills the
        // circle and the rim cuts the belly — measured on the
        // idle asset (head top y87, hands x125..452 / bottom
        // ~y405 on the 576 canvas, all animation extremes):
        // scale 1.28 -> 1.47, dy -0.007 -> +0.095 keeps hands
        // and head complete with margin and shows no legs.
        val frameScale = 1f + (IDLE_FRAME_SCALE - 1f) * idleFraming
        val box = diameter * PET_FIT *
            (if (slot.isLegacyStill) 1f else stateScale) * frameScale
        // Alpha pet: fit inside, full body. Legacy opaque still
        // (interim): cover-fill so no square scene edges show.
        val scale = if (slot.isLegacyStill) {
            max(diameter / slot.intrinsicW, diameter / slot.intrinsicH) * frameScale
        } else {
            min(box / slot.intrinsicW, box / slot.intrinsicH)
        }
        // Calmer procedural motion in the bust framing, where
        // hands/head sit near the rim and must never be cut.
        val frameCalm = 1f - 0.6f * idleFraming
        val breathScale = 1f + sin(breathPhase) * 0.004f * bodyAmp *
            (1f + energy * 0.7f) * frameCalm
        val petW = slot.intrinsicW * scale * breathScale
        val petH = slot.intrinsicH * scale * breathScale
        // Parallax: pet drifts with the gaze and a slow sway,
        // which is what reads as depth (no disc/highlight paint).
        // Kept tiny: normalised alpha already reaches 92% of the
        // radius, so parallax + bob + breathing together must stay
        // well inside the remaining margin — nothing ever clips.
        // Anchored exactly centred in every circular placement
        // (top, reply-side, traveller): no parallax, sway or bob
        // may displace him from the circle centre in any state,
        // working included. Only the welcome hero (fullBleed,
        // no circle) keeps the gentle depth drift.
        val anchored = circleCard && !fullBleed
        val parallaxX = if (anchored) 0f else
            (gazeX * diameter * (if (faceOnly) 0.005f else 0.008f) +
                sin(swayPhase) * diameter * 0.002f * bodyAmp) * frameCalm
        val bob = if (anchored) 0f else
            (sin(breathPhase) * diameter * 0.003f * bodyAmp +
                gazeY * diameter * 0.003f) * frameCalm
        val left = cx - petW / 2f + parallaxX
        // Centre-anchor the canvas in the circle plus the state's
        // vertical shift and the idle-framing shift; body
        // height/centre consistent across states.
        val shiftY = (if (slot.isLegacyStill) 0f else stateDy * diameter) +
            IDLE_FRAME_DY * diameter * idleFraming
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

    companion object {
        /** Base canvas fit; per-state scale lives in [fitFor]. */
        private const val PET_FIT = 1f

        /** Fade-through length: old fully out, then new fully in. */
        private const val TRANSITION_MS = 640L

        /**
         * Release a queued task this long before the loop
         * restarts, so the fade-through lands the new animation
         * right at the boundary (pose-matched switch).
         */
        private const val LOOP_RELEASE_WINDOW_MS = 520L

        /**
         * Longest a task change may wait for a loop boundary
         * before the fade-through starts anyway — the animation
         * must stay synced to the task, not lag a whole loop.
         */
        private const val MAX_PENDING_WAIT_MS = 750L

        /**
         * Idle bust zoom vs full-body fit. Solved on the idle
         * asset's measured extremes (head top y87, hands
         * x125..452 / bottom ~y405, feet y490 on the 576
         * canvas) for a total canvas scale of 1.37x diameter:
         * head top 0.06D below the rim, hands complete and
         * tangent-unclipped at the circle chord, belly/legs
         * cut by the rim — a true hands-to-head half body
         * standing and looking at the user. The previous
         * 1.47x pushed the hands past the chord (rim-clipped,
         * 12220 video) and dropped the head too low, so he
         * read as a small full body inside a disc.
         */
        private const val IDLE_FRAME_SCALE = 1.181f

        /** Idle bust downward shift, fraction of diameter. */
        private const val IDLE_FRAME_DY = 0.045f

        /** Assumed loop length when the asset reports none. */
        private const val DEFAULT_LOOP_MS = 2600L

        /**
         * True baked loop length per state (24fps alpha WebP), so a
         * queued task change is released at the animation's natural
         * end even before the first Animatable2 loop callback.
         */
        fun loopDurationMs(state: String): Long = when (state) {
            // Sukant's own BG-removed videos, full original loops
            // at 24fps: duration = frame count / 24.
            "ask", "code", "error", "listening", "sleeping",
            "talking" -> 6000L
            "debug" -> 8000L
            "develop", "idle", "welcome" -> 10000L
            "happy", "search", "wave" -> 5000L
            else -> DEFAULT_LOOP_MS
        }

        /**
         * Per-state normalisation of the 576 alpha canvas onto the
         * circle: (canvas scale vs circle diameter, vertical shift
         * as a fraction of diameter, ground-shadow Y as a fraction
         * of radius). Sukant's BG-removed assets: 640 canvas,
         * alpha union normalised to 80% of canvas, centred.
         * Standing poses scale 1.015 so the body is ~81% of the
         * circle with clear transparent margin at motion
         * extremes. Wide scenes (code/develop/search/sleeping)
         * have props in the bottom corners already near
         * the rim, so they scale ~0.89 and shift up: props stay
         * within 92% of the radius, margins >=35px, nothing clips
         * at motion extremes. Body centre/height stay consistent
         * across states; the preview uses this exact table.
         */
        fun fitFor(state: String): Triple<Float, Float, Float> = when (state) {
            // Padded fits (12220 video: side pet clipped at the
            // rim): every state's measured alpha union stays
            // inside ~86% of the radius at motion extremes, so
            // the full pet is always unclipped with a clear
            // transparent margin in top and reply circles alike.
            "code" -> Triple(0.893f, -0.059f, 0.56f)
            "develop" -> Triple(0.897f, -0.056f, 0.60f)
            "search" -> Triple(0.893f, -0.035f, 0.67f)
            "sleeping" -> Triple(0.910f, -0.059f, 0.58f)
            "debug" -> Triple(1.015f, -0.014f, 0.80f)
            "wave" -> Triple(1.015f, 0f, 0.80f)
            else -> Triple(1.015f, -0.007f, 0.80f)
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
        private const val MAX_CACHED_BYTES = 48 * 1024 * 1024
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
                // Oversize animations ship split into numbered
                // parts (<name>.part1.b64, .part2.b64, ...) so
                // every push batch stays under the connector
                // size limit without dropping asset quality.
                // Parts first: a stale single file from an older
                // release must never shadow the split asset.
                val text = runCatching {
                    val sb = StringBuilder()
                    var part = 1
                    while (true) {
                        val chunk = runCatching {
                            read("mascot/$name.part$part.b64")
                        }.getOrNull() ?: break
                        sb.append(chunk)
                        part++
                    }
                    check(sb.isNotEmpty()) { "no parts for $name" }
                    sb.toString()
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
