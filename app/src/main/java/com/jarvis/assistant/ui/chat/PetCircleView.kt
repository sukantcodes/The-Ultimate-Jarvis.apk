package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * JARVIS the pet, Muse-style placement with Sukant's own pet:
 * IDLE is the half-body bust (hands-to-head, standing, looking
 * at the user / glancing here and there, blinking) inside a
 * subtle circular card; WORKING and every other state is the
 * FULL body with its synced task animation and no card/disc/
 * glow/halo. Framing zooms smoothly between the two and state
 * changes fade through — never two characters at once (all in
 * [JarvisMascotView]; this view adds the gaze spring). Used for
 * BOTH the top-centre pet (written steps below him) and the
 * big reply-side pet.
 *
 * Life, all spring-driven so nothing ever snaps. The BODY IS ANCHORED
 * inside the circle — he does not bob, sway or travel around it. Only
 * his face lives:
 *  - Eyes: he looks here and there while you work — left, right, up,
 *    back to you — a parallax micro-shift inside the glass with
 *    natural pauses, via the mascot's FACE_ONLY motion mode. Thinking
 *    looks up and away, listening looks straight at you, talking
 *    keeps eye contact.
 *  - Ring/disc/glow: none, in any state. The transparent alpha
 *    pet stands directly on the chat background.
 *  - Touch: tap pops with a spring and he waves or smiles (a parent
 *    click listener still fires via [performClick]); long-press is left
 *    entirely to the parent for its menu.
 *
 * Colours come only from [ChatThemeColors] (zero static hex, per
 * AGENTS.md) and refresh when the theme signature changes. Motion
 * respects [GlassMotion.animationsOn]: with system animations off he
 * sits still in a calm static pose inside a still pet. Animation runs
 * only while attached and visible.
 *
 * Placement: give it a square size — the big centred chat header
 * medallion (@dimen/pet_top_size) or the big reply-side pet
 * (@dimen/pet_reply_size); the view IS the circle (no inner
 * margin), matching the welcome / reply / traveller geometry. It
 * owns its own scaleX/scaleY (tap / celebrate pop, clamped gentle
 * so it never overlaps neighbours), so parents should not animate
 * those.
 */
class PetCircleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** The panda inside the circle; exposed for advanced wiring. */
    val mascotView: JarvisMascotView = JarvisMascotView(context)

    /** Jolly video pet; replaces [mascotView] on screen while it holds a player slot. */
    private val jolly: JollyPetView = JollyPetView(context)
    private var lastTask: JarvisMascotView.PetTask = JarvisMascotView.PetTask.IDLE
    private var showingJolly = false

    /** Fired on every [setTask]; the chat header uses it for the "is working" status line. */
    var onTaskChanged: ((JarvisMascotView.PetTask) -> Unit)? = null

    private enum class Mode { IDLE, THINKING, TALKING, LISTENING }

    /** Current pet task/state animation (top and reply pets alike). */
    val task: JarvisMascotView.PetTask get() = mascotView.task

    private var mode = Mode.IDLE
    val isThinking: Boolean get() = mode == Mode.THINKING
    val isTalking: Boolean get() = mode == Mode.TALKING
    val isListening: Boolean get() = mode == Mode.LISTENING

    private val density = resources.displayMetrics.density

    private var themeSignature: String? = null

    // ---- Motion state ----
    private var running = false
    private var lastFrameNanos = 0L
    private var elapsed = 0f
    private var frameCount = 0

    // Gaze spring: position + velocity chasing a wandering target.
    private var gazeX = 0f
    private var gazeY = 0f
    private var gazeVelX = 0f
    private var gazeVelY = 0f
    private var gazeTargetX = 0f
    private var gazeTargetY = 0f
    private var nextGazeAt = 0f
    private var lastGazeIndex = -1

    // Whole-medallion pop spring (tap / celebrate) and press squash.
    private var popScale = 1f
    private var popVel = 0f
    private var pressScale = 1f
    private var leanScale = 1f
    private var tapCount = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (!isShown || !GlassMotion.animationsOn(this@PetCircleView)) {
                stopLoop()
                settleStill()
                return
            }
            val dt = if (lastFrameNanos == 0L) 0.016f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameNanos = frameTimeNanos
            elapsed += dt
            step(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        isClickable = true
        isFocusable = true
        // Oval outline for accessibility / shadow shape only.
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val d = min(view.width, view.height)
                val left = (view.width - d) / 2
                val top = (view.height - d) / 2
                outline.setOval(left, top, left + d, top + d)
            }
        }
        clipToOutline = false
        elevation = 0f // borderless, no card shadow
        // Mascot fills this view exactly (view = circle):
        // idle half-body bust in the circular card, full body
        // while working, transparent outside the circle.
        mascotView.motionMode = JarvisMascotView.MotionMode.FACE_ONLY
        mascotView.circleCard = true
        mascotView.discFraction = 1f
        mascotView.isClickable = false
        mascotView.isFocusable = false
        addView(mascotView, LayoutParams(0, 0))
        jolly.visibility = GONE
        jolly.onFailed = { post { releaseJolly() } }
        addView(jolly, LayoutParams(0, 0))
        if (contentDescription.isNullOrEmpty()) {
            contentDescription = "JARVIS pet. Tap to say hello."
        }
        refreshTheme()
    }

    // ------------------------------------------------------------------
    // Public state API
    // ------------------------------------------------------------------

    /** Thinking/working: thoughtful poses, gaze up and away. */
    fun setThinking(value: Boolean) {
        if (value) setTask(JarvisMascotView.PetTask.ASK)
        else if (mascotView.task in WORKING_TASKS) setTask(JarvisMascotView.PetTask.IDLE)
    }

    /** Drop-in alias for the old header mascot's setExcited. */
    fun setExcited(value: Boolean) = setThinking(value)

    /** Talking: speech-rhythm mouth, soft eye contact, eye contact. */
    fun setTalking(value: Boolean) {
        if (value) setTask(JarvisMascotView.PetTask.TALKING)
        else if (mascotView.task == JarvisMascotView.PetTask.TALKING) setTask(JarvisMascotView.PetTask.IDLE)
    }

    /** Listening: looks straight at you, leans in, eye contact. */
    fun setListening(value: Boolean) {
        if (value) setTask(JarvisMascotView.PetTask.LISTENING)
        else if (mascotView.task == JarvisMascotView.PetTask.LISTENING) setTask(JarvisMascotView.PetTask.IDLE)
    }

    /**
     * Every task/state alpha animation inside the circle too,
     * exactly centred: idle = half-body bust in the circular
     * card; ask/debug/code/develop/search/talking/listening/
     * happy/error/wave/sleeping = full body. Transitions fade
     * through with a smooth framing zoom, never a ghost pair.
     * [immediateTransition] is for the traveller clone only.
     */
    fun setTask(task: JarvisMascotView.PetTask, immediateTransition: Boolean = false) {
        lastTask = task
        onTaskChanged?.invoke(task)
        if (jolly.isActive) routeDisplay(JollyPetView.stateFor(task))
        mascotView.setTask(task, immediateTransition)
        setMode(when (task) {
            JarvisMascotView.PetTask.TALKING -> Mode.TALKING
            JarvisMascotView.PetTask.LISTENING -> Mode.LISTENING
            JarvisMascotView.PetTask.IDLE, JarvisMascotView.PetTask.WELCOME,
            JarvisMascotView.PetTask.WAVE, JarvisMascotView.PetTask.HAPPY,
            JarvisMascotView.PetTask.ERROR, JarvisMascotView.PetTask.SLEEPING -> Mode.IDLE
            else -> Mode.THINKING
        })
        // setMode only steers the gaze; re-assert the exact task
        // (a no-op if already applied/queued — never a second slot).
        mascotView.setTask(task, immediateTransition)
    }

    /** A happy expression melt with a gentle pop — task done. */
    fun celebrate() {
        mascotView.happyOnce()
        if (jolly.isActive) routeDisplay(JollyPetView.State.MILESTONE)
        gazeTargetX = 0f
        gazeTargetY = 0f
        nextGazeAt = elapsed + 1.6f
        if (GlassMotion.animationsOn(this)) {
            popVel += 0.55f
            startLoop()
        }
        invalidate()
    }

    /** One friendly wave, without a tap. */
    fun waveOnce() = mascotView.waveOnce()

    /** One happy smile and hop, without a tap. */
    fun happyOnce() {
        mascotView.happyOnce()
        if (jolly.isActive) routeDisplay(JollyPetView.State.MILESTONE)
    }

    /**
     * Play a specific Jolly clip (Taking Notes, Playing Music, ...) when the
     * Jolly pet is showing; does nothing otherwise.
     */
    fun setJollyState(state: JollyPetView.State) {
        if (jolly.isActive) routeDisplay(state)
    }

    /**
     * Cancel any tap-pop/press scale at once. The Hi-travel clone
     * starts exactly over this view at scale 1; if the pop spring
     * from the tap kept running under the hidden source, an early
     * return would crossfade back to a differently-sized pet.
     */
    fun settlePop() {
        popScale = 1f; popVel = 0f; pressScale = 1f; leanScale = 1f
        scaleX = 1f; scaleY = 1f
        mascotView.scaleX = 1f; mascotView.scaleY = 1f
    }

    /** Re-read theme colours now (also done automatically on change). */
    fun refreshTheme() {
        themeSignature = ChatThemeColors.signature()
        jolly.onThemeChanged()
        mascotView.invalidate()
        invalidate()
    }

    private fun setMode(next: Mode) {
        if (mode == next) return
        mode = next
        // Gaze mode only: the exact task animation is owned by
        // setTask(), never overridden here (listening must show the
        // listening scene, debug the magnifier, and so on).
        // React at once: pick a fresh look for the new state.
        nextGazeAt = elapsed
        lastGazeIndex = -1
        contentDescription = when (next) {
            Mode.IDLE -> "JARVIS pet. Tap to say hello."
            Mode.THINKING -> "JARVIS is thinking."
            Mode.TALKING -> "JARVIS is talking."
            Mode.LISTENING -> "JARVIS is listening."
        }
        if (GlassMotion.animationsOn(this)) startLoop() else settleStill()
        invalidate()
    }

    // ------------------------------------------------------------------
    // Touch: tap pops and greets; long-press belongs to the parent.
    // ------------------------------------------------------------------

    override fun performClick(): Boolean {
        if (GlassMotion.animationsOn(this)) {
            // Gentle: the parent usually starts the Hi travel on
            // this same tap, and the clone crossfades over this
            // view — a big pop would visibly mismatch the clone.
            popVel += 0.35f
            startLoop()
        }
        // Parent starts Hi travel on this tap; greeting the
        // source too showed a duplicate pet. Clone greets alone.
        tapCount++
        gazeTargetX = 0f
        gazeTargetY = 0f
        nextGazeAt = elapsed + 1.8f
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        return super.performClick()
    }

    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
        if (pressed && GlassMotion.animationsOn(this)) startLoop()
    }

    // ------------------------------------------------------------------
    // Layout: square medallion, full pet fills the inner circle.
    // ------------------------------------------------------------------

    /** Show Jolly in place of the panda when enabled and a player slot is free. */
    private fun engageJolly() {
        if (!JollyPetView.isEnabled(context)) return
        val initial = JollyPetView.stateFor(lastTask)
        if (!jolly.enable(initial ?: JollyPetView.State.IDLE)) return
        routeDisplay(initial, immediate = true)
    }

    /**
     * Decide who is on screen: a Jolly clip when [state] is not null, otherwise the original
     * panda animation for that task (Sleeping, Web Search, ...). The two crossfade over
     * 160 ms; the panda keeps tracking the task underneath so the swap is instant.
     */
    private fun routeDisplay(state: JollyPetView.State?, immediate: Boolean = false) {
        jolly.animate().cancel()
        val animate = !immediate && GlassMotion.animationsOn(this)
        if (state == null) {
            showingJolly = false
            mascotView.visibility = VISIBLE
            if (animate && jolly.visibility == VISIBLE) {
                jolly.animate().alpha(0f).setDuration(CROSSFADE_MS).withEndAction {
                    if (!showingJolly) jolly.visibility = INVISIBLE
                }.start()
            } else {
                jolly.alpha = 0f
                jolly.visibility = INVISIBLE
            }
        } else {
            val wasShowing = showingJolly && jolly.visibility == VISIBLE
            showingJolly = true
            jolly.setState(state)
            jolly.visibility = VISIBLE
            if (animate && !wasShowing) {
                jolly.alpha = 0f
                jolly.animate().alpha(1f).setDuration(CROSSFADE_MS).withEndAction {
                    if (showingJolly) mascotView.visibility = INVISIBLE
                }.start()
            } else {
                jolly.alpha = 1f
                mascotView.visibility = INVISIBLE
            }
        }
    }

    /** Give the player slot back and bring the panda back (detach, failure, switch off). */
    private fun releaseJolly() {
        jolly.animate().cancel()
        showingJolly = false
        jolly.disable()
        jolly.alpha = 1f
        jolly.visibility = GONE
        mascotView.visibility = VISIBLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = (DEFAULT_SIZE_DP * density).toInt()
        val w = resolveSize(desired, widthMeasureSpec)
        val h = resolveSize(desired, heightMeasureSpec)
        val size = min(w, h).coerceAtLeast(1)
        setMeasuredDimension(size, size)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val d = min(width, height).toFloat() * INNER_FRACTION
        if (d <= 0f) return
        val petSize = (d * PET_SCALE).toInt()
        val petLeft = ((width - petSize) / 2f).toInt()
        val petTop = ((height - petSize) / 2f).toInt()
        mascotView.measure(
            MeasureSpec.makeMeasureSpec(petSize, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(petSize, MeasureSpec.EXACTLY)
        )
        mascotView.layout(petLeft, petTop, petLeft + petSize, petTop + petSize)
        jolly.measure(
            MeasureSpec.makeMeasureSpec(petSize, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(petSize, MeasureSpec.EXACTLY)
        )
        jolly.layout(petLeft, petTop, petLeft + petSize, petTop + petSize)
        mascotView.pivotX = petSize / 2f
        mascotView.pivotY = petSize / 2f
        applyGaze()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    // ------------------------------------------------------------------
    // Lifecycle: animate only while attached and visible.
    // ------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (themeSignature != ChatThemeColors.signature()) refreshTheme()
        engageJolly()
        if (visibility == VISIBLE) startLoop() else settleStill()
    }

    override fun onDetachedFromWindow() {
        releaseJolly()
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) startLoop() else stopLoop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && isAttachedToWindow && this.visibility == VISIBLE) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    private fun startLoop() {
        if (running || !isAttachedToWindow) return
        if (!GlassMotion.animationsOn(this)) {
            settleStill()
            return
        }
        running = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    /** Animations off / hidden: calm, centred, still pet. */
    private fun settleStill() {
        gazeX = 0f; gazeY = 0f; gazeVelX = 0f; gazeVelY = 0f
        gazeTargetX = 0f; gazeTargetY = 0f
        popScale = 1f; popVel = 0f; pressScale = 1f; leanScale = 1f
        scaleX = 1f; scaleY = 1f
        mascotView.scaleX = 1f; mascotView.scaleY = 1f
        mascotView.rotation = 0f
        mascotView.translationX = 0f; mascotView.translationY = 0f
        mascotView.setGaze(0f, 0f)
        invalidate()
    }

    // ------------------------------------------------------------------
    // Motion step
    // ------------------------------------------------------------------

    private fun step(dt: Float) {
        // Theme can change under us (settings); check cheaply, not per frame.
        if (++frameCount % 30 == 0 && themeSignature != ChatThemeColors.signature()) {
            refreshTheme()
        }

        if (elapsed >= nextGazeAt) pickGazeTarget()

        // Slow, well-damped eye-look spring: eyes glide and settle,
        // the anchored body never gets dragged along.
        val stiffness = 22f
        val damping = 2f * 0.95f * kotlin.math.sqrt(stiffness)
        var remaining = dt
        while (remaining > 0f) {
            val h = min(remaining, 0.016f)
            gazeVelX += (stiffness * (gazeTargetX - gazeX) - damping * gazeVelX) * h
            gazeVelY += (stiffness * (gazeTargetY - gazeY) - damping * gazeVelY) * h
            gazeX = (gazeX + gazeVelX * h).coerceIn(-1.15f, 1.15f)
            gazeY = (gazeY + gazeVelY * h).coerceIn(-1.15f, 1.15f)
            remaining -= h
        }
        applyGaze()

        // Pop spring (bouncier than the gaze) + press squash + lean-in.
        val popStiffness = 190f
        val popDamping = 2f * 0.42f * kotlin.math.sqrt(popStiffness)
        popVel += (popStiffness * (1f - popScale) - popDamping * popVel) * dt
        // Clamped gentle: never grows into the nav/plus keys or
        // the steps below, never shrinks away from the clone.
        popScale = (popScale + popVel * dt).coerceIn(0.94f, 1.05f)
        val pressTarget = if (isPressed) 0.97f else 1f
        pressScale += (pressTarget - pressScale) * min(1f, dt * 14f)
        // No lean-in scale: attention is eye contact.
        val leanTarget = 1f
        leanScale += (leanTarget - leanScale) * min(1f, dt * 5f)
        scaleX = popScale * pressScale
        scaleY = popScale * pressScale
        mascotView.scaleX = leanScale
        mascotView.scaleY = leanScale
    }

    private fun applyGaze() {
        // No translation/rotation of the pet inside the circle. Only
        // the gaze is forwarded; the mascot turns it into parallax.
        val nod = if (mode == Mode.TALKING) sin(elapsed * 3.4f) * 0.05f else 0f
        mascotView.translationX = 0f
        mascotView.translationY = 0f
        mascotView.rotation = 0f
        mascotView.setGaze(gazeX, (gazeY + nod).coerceIn(-1f, 1f))
    }

    private fun pickGazeTarget() {
        val targets = when (mode) {
            Mode.IDLE -> IDLE_GAZES
            Mode.THINKING -> THINKING_GAZES
            Mode.TALKING -> TALKING_GAZES
            Mode.LISTENING -> LISTENING_GAZES
        }
        var index = Random.nextInt(targets.size)
        if (targets.size > 1 && index == lastGazeIndex) {
            index = (index + 1 + Random.nextInt(targets.size - 1)) % targets.size
        }
        lastGazeIndex = index
        gazeTargetX = targets[index][0]
        gazeTargetY = targets[index][1]
        val hold = when (mode) {
            Mode.IDLE -> if (gazeTargetX == 0f && gazeTargetY == 0f) {
                2.6f + Random.nextFloat() * 2.0f // long natural eye contact
            } else {
                1.4f + Random.nextFloat() * 1.0f
            }
            Mode.THINKING -> 1.8f + Random.nextFloat() * 1.4f
            Mode.TALKING -> 0.9f + Random.nextFloat() * 0.8f
            Mode.LISTENING -> 2.4f + Random.nextFloat() * 1.2f
        }
        nextGazeAt = elapsed + hold
    }

    // ------------------------------------------------------------------
    // Drawing: the mascot paints the transparent alpha pet only;
    // no disc, glow, ring or clip is added here.
    // ------------------------------------------------------------------

    override fun dispatchDraw(canvas: Canvas) {
        // No circular clip, no disc, no glow: transparent pet
        // directly on the chat background.
        super.dispatchDraw(canvas)
    }

    companion object {
        /** Big centred chat-header medallion. */
        const val DEFAULT_SIZE_DP = 140f

        /** Jolly / panda crossfade. */
        private const val CROSSFADE_MS = 160L

        /** The view is the circle: no inner margin, exact geometry. */
        private const val INNER_FRACTION = 1f

        /** Mascot fills the inner circle exactly, centred. */
        private const val PET_SCALE = 1.0f

        // Gaze targets (x left..right, y up..down), picked without repeats.
        // Idle: mostly looking naturally at the user, occasional
        // gentle glance away, always returning to eye contact.
        private val WORKING_TASKS = setOf(
            JarvisMascotView.PetTask.ASK, JarvisMascotView.PetTask.DEBUG,
            JarvisMascotView.PetTask.CODE, JarvisMascotView.PetTask.DEVELOP,
            JarvisMascotView.PetTask.SEARCH
        )

        private val IDLE_GAZES = arrayOf(
            floatArrayOf(0f, 0f), floatArrayOf(0f, 0f),
            floatArrayOf(-0.45f, -0.05f), floatArrayOf(0f, 0f),
            floatArrayOf(0.45f, 0f), floatArrayOf(0f, 0.05f),
            floatArrayOf(0f, 0f), floatArrayOf(-0.25f, 0.18f),
            floatArrayOf(0.25f, 0.15f), floatArrayOf(0f, 0f)
        )
        private val THINKING_GAZES = arrayOf(
            floatArrayOf(-0.70f, -0.75f), floatArrayOf(0.65f, -0.80f),
            floatArrayOf(0f, -0.90f), floatArrayOf(-0.85f, -0.35f),
            floatArrayOf(0.80f, -0.40f)
        )
        private val TALKING_GAZES = arrayOf(
            floatArrayOf(0f, 0f), floatArrayOf(0.35f, -0.10f),
            floatArrayOf(-0.35f, -0.05f), floatArrayOf(0f, 0.15f),
            floatArrayOf(0f, 0f)
        )
        private val LISTENING_GAZES = arrayOf(
            floatArrayOf(0f, 0.05f), floatArrayOf(0.15f, 0f),
            floatArrayOf(-0.15f, 0f), floatArrayOf(0f, 0f)
        )
    }
}
