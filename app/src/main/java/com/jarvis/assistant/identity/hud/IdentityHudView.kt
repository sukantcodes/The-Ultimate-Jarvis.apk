package com.jarvis.assistant.identity.hud

import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIIdentityState
import com.jarvis.assistant.identity.AnimationIntensity
import com.jarvis.assistant.identity.AudioSignalFrame
import com.jarvis.assistant.identity.HudQuality
import com.jarvis.assistant.identity.ui.ModeUiPrimitives
import kotlin.math.abs
import kotlin.math.min

/**
 * Hardware-accelerated interactive 3D View hosting any identity's [AIHUDRenderer].
 *
 * Key engineering invariants:
 * - Zero allocations in [onDraw].
 * - True 3D depth sandwich: [HudDepthOverlay3D.drawBackLayer] behind a Camera-perspective-tilted
 *   [AIHUDRenderer], wrapped by [HudDepthOverlay3D.drawFrontLayer] with specular optics & shockwaves.
 * - Real spring-damper rigid-body physics ([HudPhysics3DEngine]) responding to finger orbit drag,
 *   fling momentum, tap impulse shockwaves, and low-pass hardware gravity/tilt parallax.
 * - Choreographer-paced adaptive frame throttling (60 FPS HIGH/BALANCED, 30 FPS PERFORMANCE).
 * - Immediately stops scheduling frames & unregisters sensors when paused/detached/invisible.
 * - Reacts strictly to REAL audio frames supplied via [submitAudioSignal]; decays to zero when silent.
 */
class IdentityHudView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private var profile: AIIdentityProfile = AIIdentityRegistry.get(AIIdentityId.VISION)
    private var renderer: AIHUDRenderer = AIHudRendererFactory.create(profile.id)
    private val controller = AIAnimationController()
    private val renderState = HudRenderState()

    // Real 3D physics & volumetric depth wrapper (zero per-frame allocations)
    private val physics = HudPhysics3DEngine()
    private var physicsProfile: Physics3DProfile = Physics3DProfile.forIdentity(profile.id)
    private val depthOverlay = HudDepthOverlay3D(profile.id, profile.palette)
    private val camera3D = Camera()
    private val matrix3D = Matrix()

    private var interactive3D = false
    private var motionTiltEnabled = false
    private var preserveLongClick = true
    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var isOrbitDragging = false
    private var longClickFired = false
    private val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val longPressRunnable = Runnable {
        if (interactive3D && !isOrbitDragging && preserveLongClick && isLongClickable) {
            longClickFired = true
            performLongClick()
        }
    }
    private val tiltListener = ModeUiPrimitives.SensorTiltBus.Listener { tx, ty ->
        physics.setGravityTilt(tx, ty)
    }

    private var targetState: AIIdentityState = AIIdentityState.IDLE
    private var quality: HudQuality = HudQuality.BALANCED
    private var intensity: AnimationIntensity = AnimationIntensity.STANDARD
    private var isPreviewMode: Boolean = false
    private var audioReactiveEnabled: Boolean = true

    private var rawAmp = 0f
    private var rawBass = 0f
    private var rawMid = 0f
    private var rawHigh = 0f
    private var lastRealAudioAtMs = 0L

    private var pendingSwitchId: AIIdentityId? = null
    private var pendingSwitchPlayActivation: Boolean = true
    private var frameLoopActive = false
    private var sensorRegistered = false
    private var lastFrameNanos = 0L
    private var lastDrawMs = 0L
    private val choreographer = Choreographer.getInstance()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        renderState.quality = quality
        renderState.intensity = intensity.scale
        renderState.isPreview = isPreviewMode
    }

    /**
     * Enables real 3D touch orbit/fling/tap-shockwave physics and optional device tilt parallax.
     * Safe to use inside a ScrollView (scrolls vertically cleanly until horizontal/orbit drag begins)
     * and preserves click + long-click listeners.
     */
    fun setInteractive3D(
        enabled: Boolean,
        enableMotionTilt: Boolean = enabled,
        preserveLongClick: Boolean = true
    ) {
        this.interactive3D = enabled
        this.motionTiltEnabled = enabled && enableMotionTilt
        this.preserveLongClick = preserveLongClick
        isClickable = enabled || isClickable
        if (enabled && motionTiltEnabled && isAttachedToWindow && visibility == VISIBLE) {
            registerSensorIfNeeded()
        } else {
            unregisterSensorIfNeeded()
        }
        invalidate()
    }

    /** Fires a physical 3D angular recoil + expanding shockwave ring (e.g. on trait swap or CTA tap). */
    fun applyKineticImpulse(
        velPitch: Float = -1.6f,
        velYaw: Float = 2.8f,
        waveOriginX: Float = 0f,
        waveOriginY: Float = 0f,
        strength: Float = 1.0f
    ) {
        physics.applyImpulse(velPitch, velYaw, waveOriginX, waveOriginY, strength)
        if (frameLoopActive) invalidate()
    }

    fun setIdentity(id: AIIdentityId, playActivation: Boolean = true) {
        pendingSwitchId = null
        if (profile.id == id && targetState != AIIdentityState.DORMANT && targetState != AIIdentityState.DEACTIVATING) return
        swapRendererNow(id, playActivation)
    }

    /** Plays the outgoing identity's reverse dissolution first, then swaps & assembles [nextId]. */
    fun transitionToIdentity(nextId: AIIdentityId, playDeactivation: Boolean, playActivation: Boolean) {
        if (profile.id == nextId && targetState != AIIdentityState.DORMANT && targetState != AIIdentityState.DEACTIVATING) return
        if (playDeactivation && visibility == VISIBLE && isAttachedToWindow && renderState.activation > 0.25f) {
            pendingSwitchId = nextId
            pendingSwitchPlayActivation = playActivation
            targetState = AIIdentityState.DEACTIVATING
            physics.applyImpulse(-1.2f, 2.2f, 0f, 0f, 0.9f)
            clearAudioSignal()
            invalidate()
        } else {
            pendingSwitchId = null
            swapRendererNow(nextId, playActivation)
        }
    }

    fun replayActivation() {
        pendingSwitchId = null
        targetState = AIIdentityState.ACTIVATING
        controller.reset(AIIdentityState.ACTIVATING)
        physics.applyImpulse(-2.1f, 3.0f, 0f, 0f, 1.15f)
        clearAudioSignal()
        invalidate()
    }

    private fun swapRendererNow(id: AIIdentityId, playActivation: Boolean) {
        renderer.release()
        profile = AIIdentityRegistry.get(id)
        renderer = AIHudRendererFactory.create(id)
        physicsProfile = Physics3DProfile.forIdentity(id)
        depthOverlay.setIdentity(id, profile.palette)
        if (width > 0 && height > 0) {
            renderer.onSizeChanged(width, height, resources.displayMetrics.density)
        }
        val startState = if (playActivation) AIIdentityState.ACTIVATING else AIIdentityState.IDLE
        targetState = startState
        controller.reset(startState)
        if (playActivation) {
            physics.applyImpulse(-1.5f, 2.6f, 0f, 0f, 1.0f)
        } else {
            physics.reset()
        }
        clearAudioSignal()
        invalidate()
    }

    fun setIdentityState(state: AIIdentityState) {
        targetState = state
        if (state == AIIdentityState.INTERRUPTED) {
            physics.applyImpulse(2.4f, -3.2f, 0f, 0f, 1.1f)
        } else if (state == AIIdentityState.IDLE || state == AIIdentityState.DORMANT || state == AIIdentityState.DEACTIVATING) {
            clearAudioSignal()
        }
        if (frameLoopActive) invalidate()
    }

    fun configure(
        quality: HudQuality = this.quality,
        intensity: AnimationIntensity = this.intensity,
        audioReactiveEnabled: Boolean = this.audioReactiveEnabled,
        preview: Boolean = this.isPreviewMode
    ) {
        this.quality = quality
        this.intensity = intensity
        this.audioReactiveEnabled = audioReactiveEnabled
        this.isPreviewMode = preview
        renderState.quality = quality
        renderState.intensity = intensity.scale
        renderState.isPreview = preview
        if (!audioReactiveEnabled) clearAudioSignal()
        invalidate()
    }

    /** Feeds real microphone or playback audio metrics into the active HUD renderer. */
    fun submitAudioSignal(frame: AudioSignalFrame) {
        if (!audioReactiveEnabled || frame.source == AudioSignalFrame.Source.NONE) {
            clearAudioSignal()
            return
        }
        if (frame.identityId != null && frame.identityId != profile.id) return
        rawAmp = frame.amplitude.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        rawBass = frame.bass.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        rawMid = frame.mid.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        rawHigh = frame.high.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        renderState.pitchHz = frame.pitchHz
        lastRealAudioAtMs = SystemClock.uptimeMillis()
    }

    fun clearAudioSignal() {
        rawAmp = 0f; rawBass = 0f; rawMid = 0f; rawHigh = 0f
        renderState.pitchHz = 0f
        lastRealAudioAtMs = 0L
    }

    fun pauseRendering() {
        stopFrameLoop()
        unregisterSensorIfNeeded()
        removeCallbacks(longPressRunnable)
    }

    fun resumeRendering() {
        if (isAttachedToWindow && visibility == VISIBLE) {
            startFrameLoop()
            if (interactive3D && motionTiltEnabled) registerSensorIfNeeded()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive3D) return super.onTouchEvent(event)
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = (min(w, h) * 0.5f).coerceAtLeast(1f)
        val normX = (event.x - cx) / r
        val normY = (event.y - cy) / r

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                downX = event.x; downY = event.y
                lastX = event.x; lastY = event.y
                isOrbitDragging = false
                longClickFired = false
                physics.beginTouch(normX, normY)
                if (preserveLongClick && isLongClickable) {
                    removeCallbacks(longPressRunnable)
                    postDelayed(longPressRunnable, longPressTimeoutMs)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val totalDx = event.x - downX
                val totalDy = event.y - downY
                if (!isOrbitDragging && (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop)) {
                    isOrbitDragging = true
                    removeCallbacks(longPressRunnable)
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (isOrbitDragging) {
                    val dxNorm = (event.x - lastX) / r
                    val dyNorm = (event.y - lastY) / r
                    physics.dragBy(dxNorm, dyNorm, normX, normY, physicsProfile)
                }
                lastX = event.x; lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                parent?.requestDisallowInterceptTouchEvent(false)
                val vt = velocityTracker
                vt?.addMovement(event)
                vt?.computeCurrentVelocity(1000)
                val vxNorm = ((vt?.xVelocity ?: 0f) / r).coerceIn(-12f, 12f)
                val vyNorm = ((vt?.yVelocity ?: 0f) / r).coerceIn(-12f, 12f)
                vt?.recycle()
                velocityTracker = null

                physics.endTouch(vxNorm, vyNorm, physicsProfile)
                if (!isOrbitDragging && !longClickFired) {
                    // Crisp physical tap recoil + expanding 3D shockwave from exact finger spot
                    physics.applyImpulse(-normY * 3.0f, normX * 3.0f, normX, normY, 1.05f, scaleKick = -0.85f)
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    performClick()
                }
                isOrbitDragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.recycle()
                velocityTracker = null
                physics.endTouch(0f, 0f, physicsProfile)
                isOrbitDragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        renderer.onSizeChanged(w, h, resources.displayMetrics.density)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val d = resources.displayMetrics.density
        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = min(w, h) * 0.5f

        val show3D = !isPreviewMode || interactive3D
        if (show3D) {
            // 1. Back half of 3D volumetric orbital geometry (behind core HUD)
            depthOverlay.drawBackLayer(canvas, cx, cy, radius, d, physics, renderState)

            // 2. Real 3D perspective camera transform around the bespoke 5-layer core HUD
            val pitchDeg = Math.toDegrees(physics.pitchRad.toDouble()).toFloat()
            val yawDeg = Math.toDegrees(physics.yawRad.toDouble()).toFloat()
            val rollDeg = Math.toDegrees(physics.rollRad.toDouble()).toFloat()
            camera3D.save()
            camera3D.setLocation(0f, 0f, -13.5f * d)
            camera3D.rotateX(pitchDeg)
            camera3D.rotateY(yawDeg)
            camera3D.rotateZ(rollDeg)
            camera3D.getMatrix(matrix3D)
            camera3D.restore()
            matrix3D.preTranslate(-cx, -cy)
            matrix3D.postScale(physics.scale, physics.scale)
            matrix3D.postTranslate(cx, cy)

            canvas.save()
            canvas.concat(matrix3D)
            renderer.draw(canvas, w, h, d, renderState)
            canvas.restore()

            // 3. Front half of 3D geometry + specular lens gloss + expanding 3D shockwaves
            depthOverlay.drawFrontLayer(canvas, cx, cy, radius, d, physics, renderState)
        } else {
            renderer.draw(canvas, w, h, d, renderState)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!frameLoopActive) return
        val nowMs = SystemClock.uptimeMillis()
        val minInterval = if (isPreviewMode && !interactive3D) maxOf(quality.minFrameIntervalMs, 26L) else quality.minFrameIntervalMs
        if (lastDrawMs == 0L || nowMs - lastDrawMs >= minInterval) {
            val dtMs = if (lastFrameNanos == 0L) 16L else ((frameTimeNanos - lastFrameNanos) / 1_000_000L).coerceIn(1L, 80L)
            lastFrameNanos = frameTimeNanos
            lastDrawMs = nowMs

            // Auto-expire stale audio frames after 260ms so waveform never freezes high
            val hasRealAudio = audioReactiveEnabled && lastRealAudioAtMs > 0L && (nowMs - lastRealAudioAtMs) < 260L
            controller.step(
                dtMs = dtMs,
                state = targetState,
                profile = profile,
                rawAmp = rawAmp,
                rawBass = rawBass,
                rawMid = rawMid,
                rawHigh = rawHigh,
                hasRealAudio = hasRealAudio,
                out = renderState
            )
            // Step real 3D spring-damper rotational physics & magnetic particles
            if (!isPreviewMode || interactive3D) {
                val dtSec = dtMs / 1000f
                physics.step(dtSec, physicsProfile)
                depthOverlay.stepParticles(dtSec, physics, renderState.timeSec)
            }

            // Automatically settle ACTIVATING -> IDLE once its sequence finishes
            if (targetState == AIIdentityState.ACTIVATING && renderState.stateProgress >= 1f) {
                targetState = AIIdentityState.IDLE
            } else if (targetState == AIIdentityState.DEACTIVATING && renderState.stateProgress >= 1f) {
                val next = pendingSwitchId
                if (next != null) {
                    val playAct = pendingSwitchPlayActivation
                    pendingSwitchId = null
                    swapRendererNow(next, playAct)
                }
            }
            invalidate()
        }
        choreographer.postFrameCallback(this)
    }

    private fun registerSensorIfNeeded() {
        if (sensorRegistered || !motionTiltEnabled) return
        ModeUiPrimitives.SensorTiltBus.register(context, tiltListener)
        sensorRegistered = true
    }

    private fun unregisterSensorIfNeeded() {
        if (!sensorRegistered) return
        ModeUiPrimitives.SensorTiltBus.unregister(tiltListener)
        sensorRegistered = false
    }

    private fun startFrameLoop() {
        if (frameLoopActive) return
        frameLoopActive = true
        lastFrameNanos = 0L
        lastDrawMs = 0L
        choreographer.postFrameCallback(this)
    }

    private fun stopFrameLoop() {
        if (!frameLoopActive) return
        frameLoopActive = false
        choreographer.removeFrameCallback(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) {
            startFrameLoop()
            if (interactive3D && motionTiltEnabled) registerSensorIfNeeded()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        velocityTracker?.recycle()
        velocityTracker = null
        unregisterSensorIfNeeded()
        stopFrameLoop()
        renderer.release()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && visibility == VISIBLE) {
            startFrameLoop()
            if (interactive3D && motionTiltEnabled) registerSensorIfNeeded()
        } else {
            stopFrameLoop()
            unregisterSensorIfNeeded()
        }
    }
}
