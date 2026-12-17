package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * JARVIS the pet, Muse-style: the plush panda living inside a circular
 * glass medallion — standing, upper half (ears, face, chest, glowing
 * heart) filling the circle, feet cropped by its lower edge.
 *
 * Life, all spring-driven so nothing ever snaps. The BODY IS ANCHORED
 * inside the circle — he does not bob, sway or travel around it. Only
 * his face lives:
 *  - Eyes: he looks here and there while you work — left, right, up,
 *    back to you — a 1–2% micro-shift with natural pauses, plus soft
 *    blinks and expression melts (happy / thinking / talking mouth),
 *    via the mascot's FACE_ONLY motion mode. Thinking looks up and
 *    away, listening looks straight at you, talking keeps eye contact.
 *  - Ring: a theme-gradient ring (accent to secondary, success while
 *    listening) slowly rotating with a travelling shine bead; it spins
 *    faster while thinking and pulses while listening / talking.
 *  - Touch: tap pops with a spring and he waves or smiles (a parent
 *    click listener still fires via [performClick]); long-press is left
 *    entirely to the parent for its menu.
 *
 * Colours come only from [ChatThemeColors] (zero static hex, per
 * AGENTS.md) and refresh when the theme signature changes. Motion
 * respects [GlassMotion.animationsOn]: with system animations off he
 * sits still in a calm static pose inside a still ring. Animation runs
 * only while attached and visible.
 *
 * Placement: give it a square size — 96dp is the chat header medallion,
 * 104–128dp suits a welcome hero. It owns its own scaleX/scaleY (tap /
 * celebrate pop), so parents should not animate those.
 */
class PetCircleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** The panda inside the circle; exposed for advanced wiring. */
    val mascotView: JarvisMascotView = JarvisMascotView(context)

    private enum class Mode { IDLE, THINKING, TALKING, LISTENING }

    private var mode = Mode.IDLE
    val isThinking: Boolean get() = mode == Mode.THINKING
    val isTalking: Boolean get() = mode == Mode.TALKING
    val isListening: Boolean get() = mode == Mode.LISTENING

    private val density = resources.displayMetrics.density

    // ---- Theme-derived paints (rebuilt when the signature changes) ----
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val beadPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var themeSignature: String? = null
    private var shaderSize = 0
    private var ringShader: SweepGradient? = null
    private var ringMode: Mode? = null
    private val ringMatrix = Matrix()
    private var successColor = 0
    private var accentColor = 0

    // ---- Motion state ----
    private var running = false
    private var lastFrameNanos = 0L
    private var elapsed = 0f
    private var ringAngle = -35f
    private var ringSpeed = RING_SPEED_IDLE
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
    private var burstStart = -10f
    private var beadAlpha = 150f // smoothed; never snaps between modes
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
        clipChildren = true
        clipToPadding = false
        isClickable = true
        isFocusable = true
        // Circular clip for the pet, glass and ripple alike; the oval
        // outline also gives the medallion its soft elevation shadow.
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val d = min(view.width, view.height)
                val left = (view.width - d) / 2
                val top = (view.height - d) / 2
                outline.setOval(left, top, left + d, top + d)
            }
        }
        clipToOutline = true
        if (elevation == 0f) elevation = 5f * density
        // Anchored body, face-only life: eyes/expressions, no travel.
        mascotView.motionMode = JarvisMascotView.MotionMode.FACE_ONLY
        mascotView.isClickable = false
        mascotView.isFocusable = false
        addView(mascotView, LayoutParams(0, 0))
        if (contentDescription.isNullOrEmpty()) {
            contentDescription = "JARVIS pet. Tap to say hello."
        }
        refreshTheme()
    }

    // ------------------------------------------------------------------
    // Public state API
    // ------------------------------------------------------------------

    /** Thinking/working: thoughtful poses, gaze up and away, ring spins up. */
    fun setThinking(value: Boolean) {
        if (value) setTask(JarvisMascotView.PetTask.ASK)
        else if (mascotView.task == JarvisMascotView.PetTask.ASK) setTask(JarvisMascotView.PetTask.IDLE)
    }

    /** Drop-in alias for the old header mascot's setExcited. */
    fun setExcited(value: Boolean) = setThinking(value)

    /** Talking: speech-rhythm mouth, soft eye contact, ring pulses. */
    fun setTalking(value: Boolean) {
        if (value) setTask(JarvisMascotView.PetTask.TALKING)
        else if (mascotView.task == JarvisMascotView.PetTask.TALKING) setTask(JarvisMascotView.PetTask.IDLE)
    }

    /** Listening: looks straight at you, leans in, success ring pulses. */
    fun setListening(value: Boolean) {
        if (value) setTask(JarvisMascotView.PetTask.LISTENING)
        else if (mascotView.task == JarvisMascotView.PetTask.LISTENING) setTask(JarvisMascotView.PetTask.IDLE)
    }

    /**
     * Every task/state animation inside the circle too, chest-to-head
     * and exactly centred: thinking, coding, developing/writing,
     * debugging, searching, talking, listening, happy, error,
     * sleeping, idle, wave. Face/eyes + expression melts only.
     */
    fun setTask(task: JarvisMascotView.PetTask) {
        mascotView.setTask(task)
        setMode(when (task) {
            JarvisMascotView.PetTask.TALKING -> Mode.TALKING
            JarvisMascotView.PetTask.LISTENING -> Mode.LISTENING
            JarvisMascotView.PetTask.IDLE, JarvisMascotView.PetTask.WELCOME,
            JarvisMascotView.PetTask.WAVE, JarvisMascotView.PetTask.HAPPY,
            JarvisMascotView.PetTask.ERROR, JarvisMascotView.PetTask.SLEEPING -> Mode.IDLE
            else -> Mode.THINKING
        })
        // setMode forwards excited/talking; restore the exact task pose.
        mascotView.setTask(task)
    }

    /** A happy expression melt with a ring burst — task done. */
    fun celebrate() {
        mascotView.happyOnce()
        gazeTargetX = 0f
        gazeTargetY = 0f
        nextGazeAt = elapsed + 1.6f
        if (GlassMotion.animationsOn(this)) {
            popVel += 1.1f
            burstStart = elapsed
            startLoop()
        }
        invalidate()
    }

    /** One friendly wave, without a tap. */
    fun waveOnce() = mascotView.waveOnce()

    /** One happy smile and hop, without a tap. */
    fun happyOnce() = mascotView.happyOnce()

    /** Re-read theme colours now (also done automatically on change). */
    fun refreshTheme() {
        themeSignature = ChatThemeColors.signature()
        shaderSize = 0
        ringMode = null
        accentColor = ChatThemeColors.accent(context)
        successColor = ChatThemeColors.success(context)
        val rippleMask = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ChatThemeColors.textPrimary(context))
        }
        foreground = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(accentColor, 64)),
            null,
            rippleMask
        )
        invalidate()
    }

    private fun setMode(next: Mode) {
        if (mode == next) return
        mode = next
        // Ring/gaze mode only: the exact task animation is owned by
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
            popVel += 0.8f
            startLoop()
        }
        // Alternate the greeting so repeated taps stay alive.
        if (tapCount % 3 == 2) mascotView.happyOnce() else mascotView.waveOnce()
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
    // Layout: square medallion, pet scaled so his upper half fills it.
    // ------------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = (DEFAULT_SIZE_DP * density).toInt()
        val w = resolveSize(desired, widthMeasureSpec)
        val h = resolveSize(desired, heightMeasureSpec)
        val size = min(w, h).coerceAtLeast(1)
        setMeasuredDimension(size, size)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val d = min(width, height).toFloat()
        if (d <= 0f) return
        val petSize = (d * PET_SCALE).toInt()
        val petLeft = ((width - petSize) / 2f).toInt()
        val petTop = ((height - d) / 2f + d * PET_TOP_FRACTION).toInt()
        mascotView.measure(
            MeasureSpec.makeMeasureSpec(petSize, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(petSize, MeasureSpec.EXACTLY)
        )
        mascotView.layout(petLeft, petTop, petLeft + petSize, petTop + petSize)
        // Turn around the face, not the cropped feet.
        mascotView.pivotX = petSize / 2f
        mascotView.pivotY = d * 0.36f - petTop
        applyGaze()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shaderSize = 0
        invalidateOutline()
    }

    // ------------------------------------------------------------------
    // Lifecycle: animate only while attached and visible.
    // ------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (themeSignature != ChatThemeColors.signature()) refreshTheme()
        if (visibility == VISIBLE) startLoop() else settleStill()
    }

    override fun onDetachedFromWindow() {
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

    /** Animations off / hidden: calm, centred, still ring. */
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

        // Ring rotation eases between state speeds.
        val targetSpeed = when (mode) {
            Mode.IDLE -> RING_SPEED_IDLE
            Mode.THINKING -> RING_SPEED_THINKING
            Mode.TALKING -> RING_SPEED_TALKING
            Mode.LISTENING -> RING_SPEED_LISTENING
        }
        ringSpeed += (targetSpeed - ringSpeed) * min(1f, dt * 3f)
        ringAngle = (ringAngle + ringSpeed * dt) % 360f

        // Pop spring (bouncier than the gaze) + press squash + lean-in.
        val popStiffness = 190f
        val popDamping = 2f * 0.42f * kotlin.math.sqrt(popStiffness)
        popVel += (popStiffness * (1f - popScale) - popDamping * popVel) * dt
        popScale = (popScale + popVel * dt).coerceIn(0.86f, 1.20f)
        val pressTarget = if (isPressed) 0.94f else 1f
        pressScale += (pressTarget - pressScale) * min(1f, dt * 14f)
        // No lean-in scale: the body stays anchored even listening;
        // attention is shown by eye contact and the ring alone.
        val leanTarget = 1f
        leanScale += (leanTarget - leanScale) * min(1f, dt * 5f)
        val beadTarget = when (mode) {
            Mode.IDLE -> 150f; Mode.THINKING -> 235f
            Mode.TALKING -> 200f; Mode.LISTENING -> 220f
        }
        beadAlpha += (beadTarget - beadAlpha) * min(1f, dt * 4f)
        scaleX = popScale * pressScale
        scaleY = popScale * pressScale
        mascotView.scaleX = leanScale
        mascotView.scaleY = leanScale
    }

    private fun applyGaze() {
        // Anchored body: NO translation/rotation of the panda inside
        // the circle. Only the gaze is forwarded; the mascot turns it
        // into a 1–2% face micro-shift, blinks and expression melts.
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
                1.1f + Random.nextFloat() * 1.2f
            } else {
                1.5f + Random.nextFloat() * 1.7f
            }
            Mode.THINKING -> 1.8f + Random.nextFloat() * 1.4f
            Mode.TALKING -> 0.9f + Random.nextFloat() * 0.8f
            Mode.LISTENING -> 2.4f + Random.nextFloat() * 1.2f
        }
        nextGazeAt = elapsed + hold
    }

    // ------------------------------------------------------------------
    // Drawing: glass disc under the pet, gradient ring over him.
    // ------------------------------------------------------------------

    private fun ensureShaders(d: Float, cx: Float, cy: Float) {
        if (shaderSize == d.toInt() && ringMode == mode && ringShader != null) return
        shaderSize = d.toInt()
        ringMode = mode
        val light = ChatThemeColors.isLight(context)
        val accent = ChatThemeColors.accent(context)
        val secondary = ChatThemeColors.secondary(context)
        accentColor = accent
        successColor = ChatThemeColors.success(context)

        val top = ColorUtils.blendARGB(
            ChatThemeColors.sheetCardFillColor(context), accent, if (light) 0.10f else 0.18f
        )
        val mid = ChatThemeColors.sheetSurfaceColor(context)
        val bottom = ColorUtils.blendARGB(
            ChatThemeColors.opaqueThemeBase(context), secondary, 0.22f
        )
        bgPaint.shader = RadialGradient(
            cx, cy - d * 0.20f, d * 0.74f,
            // Opaque glass inside the circle: messages dissolving behind the
            // header must never show through the pet's disc.
            intArrayOf(
                ColorUtils.setAlphaComponent(top, 252),
                ColorUtils.setAlphaComponent(mid, 252),
                ColorUtils.setAlphaComponent(bottom, 255)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        glowPaint.shader = RadialGradient(
            cx, cy + d * 0.44f, d * 0.56f,
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, if (light) 56 else 76),
                ColorUtils.setAlphaComponent(accent, 0)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        hairlinePaint.color = ColorUtils.setAlphaComponent(
            ChatThemeColors.cardBorder(context), if (light) 150 else 110
        )
        hairlinePaint.strokeWidth = maxOf(1f, 0.75f * density)
        specularPaint.color = ColorUtils.setAlphaComponent(
            if (light) accent else ChatThemeColors.textPrimary(context),
            if (light) 70 else 84
        )
        specularPaint.strokeWidth = maxOf(1.5f, 1.6f * density)

        val ringA: Int
        val ringB: Int
        when (mode) {
            Mode.LISTENING -> { ringA = successColor; ringB = accent }
            Mode.TALKING -> { ringA = secondary; ringB = accent }
            else -> { ringA = accent; ringB = secondary }
        }
        val shine = ColorUtils.blendARGB(ringA, ChatThemeColors.textPrimary(context), 0.35f)
        ringShader = SweepGradient(
            cx, cy,
            intArrayOf(ringA, shine, ringB, ColorUtils.blendARGB(ringA, ringB, 0.5f), ringA),
            floatArrayOf(0f, 0.18f, 0.48f, 0.78f, 1f)
        )
        ringPaint.shader = ringShader
        beadPaint.color = shine
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = min(width, height).toFloat()
        if (d <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        ensureShaders(d, cx, cy)
        val radius = d / 2f
        canvas.drawCircle(cx, cy, radius, bgPaint)
        canvas.drawCircle(cx, cy, radius, glowPaint)
        // Fine inner hairline just inside the ring.
        canvas.drawCircle(cx, cy, maxOf(0f, radius - ringWidth(d) - 1.5f * density), hairlinePaint)
        // Glass specular arc along the top.
        val specInset = ringWidth(d) + 3.5f * density
        canvas.drawArc(
            RectF(cx - radius + specInset, cy - radius + specInset,
                cx + radius - specInset, cy + radius - specInset),
            -155f, 130f, false, specularPaint
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val d = min(width, height).toFloat()
        if (d <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        ensureShaders(d, cx, cy)
        val radius = d / 2f
        val ringW = ringWidth(d)

        // Listening: soft success pulses breathing inward from the ring.
        // Talking: a gentler accent pulse in speech rhythm.
        if (running && (mode == Mode.LISTENING || mode == Mode.TALKING || mode == Mode.THINKING)) {
            val phase = (elapsed * if (mode == Mode.LISTENING) 0.85f else 1.25f) % 1f
            pulsePaint.color = ColorUtils.setAlphaComponent(
                if (mode == Mode.LISTENING) successColor else accentColor,
                ((1f - phase) * 110f).toInt().coerceIn(0, 255)
            )
            pulsePaint.strokeWidth = maxOf(1.5f, 1.8f * density)
            canvas.drawCircle(cx, cy, maxOf(0f, radius - ringW - d * 0.03f - phase * d * 0.10f), pulsePaint)
        }

        // Celebrate burst: one bright ring expanding and fading.
        val burstP = (elapsed - burstStart) / 0.65f
        if (running && burstP in 0f..1f) {
            pulsePaint.color = ColorUtils.setAlphaComponent(
                accentColor, ((1f - burstP) * 170f).toInt().coerceIn(0, 255)
            )
            pulsePaint.strokeWidth = maxOf(2f, 2.4f * density)
            canvas.drawCircle(
                cx, cy,
                maxOf(0f, radius - ringW - d * 0.02f - (1f - burstP) * d * 0.16f),
                pulsePaint
            )
        }

        // The gradient ring itself, slowly rotating; it breathes a
        // touch wider while talking / listening.
        val breathe = if (running && mode != Mode.IDLE) {
            1f + 0.16f * (0.5f + 0.5f * sin(elapsed * 6.4f))
        } else 1f
        ringPaint.strokeWidth = ringW * breathe
        ringMatrix.setRotate(ringAngle, cx, cy)
        ringShader?.setLocalMatrix(ringMatrix)
        canvas.drawCircle(cx, cy, maxOf(0f, radius - ringW / 2f - 0.5f * density), ringPaint)

        // Travelling shine bead riding the ring.
        if (running) {
            val beadAngle = Math.toRadians((ringAngle - 90f).toDouble())
            val beadR = radius - ringW / 2f - 0.5f * density
            beadPaint.alpha = beadAlpha.toInt().coerceIn(0, 255)
            canvas.drawCircle(
                cx + (cos(beadAngle) * beadR).toFloat(),
                cy + (sin(beadAngle) * beadR).toFloat(),
                maxOf(1.6f * density, ringW * 0.62f),
                beadPaint
            )
        }
    }

    private fun ringWidth(d: Float): Float =
        (d * 0.038f).coerceIn(2f * density, 3.6f * density)

    companion object {
        /** Chat header size; welcome heroes can go 104–128dp. */
        const val DEFAULT_SIZE_DP = 96f

        /**
         * Pet view size as a multiple of the circle diameter: exactly
         * 1.0, centred, because JarvisMascotView now frames every
         * animated scene itself (per-scene focus + zoom) so the pet
         * sits chest-to-head, exactly centred, in all 12 states.
         * Any extra scale/offset here would push the face off-centre.
         */
        private const val PET_SCALE = 1.0f

        /** Pet top edge, as a fraction of the diameter from circle top. */
        private const val PET_TOP_FRACTION = 0.0f

        private const val RING_SPEED_IDLE = 24f       // deg/s, 15s a turn
        private const val RING_SPEED_THINKING = 72f
        private const val RING_SPEED_TALKING = 38f
        private const val RING_SPEED_LISTENING = 46f

        // Gaze targets (x left..right, y up..down), picked without repeats.
        private val IDLE_GAZES = arrayOf(
            floatArrayOf(0f, 0f), floatArrayOf(-0.85f, -0.10f),
            floatArrayOf(0.85f, -0.05f), floatArrayOf(0f, 0f),
            floatArrayOf(-0.55f, 0.35f), floatArrayOf(0.60f, 0.30f),
            floatArrayOf(0f, -0.55f), floatArrayOf(-0.90f, 0.15f),
            floatArrayOf(0.90f, 0.20f), floatArrayOf(-0.35f, -0.45f),
            floatArrayOf(0.40f, -0.40f)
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
