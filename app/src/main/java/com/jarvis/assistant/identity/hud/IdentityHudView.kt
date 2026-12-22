package com.jarvis.assistant.identity.hud

import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIIdentityState
import com.jarvis.assistant.identity.AnimationIntensity
import com.jarvis.assistant.identity.AudioSignalFrame
import com.jarvis.assistant.identity.HudQuality

/**
 * Hardware-accelerated View hosting any identity's [AIHUDRenderer].
 *
 * Key engineering invariants:
 * - Zero allocations in [onDraw].
 * - Choreographer-paced adaptive frame throttling (60 FPS HIGH/BALANCED, 30 FPS PERFORMANCE).
 * - Immediately stops scheduling frames when detached or invisible (zero idle battery drain).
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
    private var lastFrameNanos = 0L
    private var lastDrawMs = 0L
    private val choreographer = Choreographer.getInstance()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        renderState.quality = quality
        renderState.intensity = intensity.scale
        renderState.isPreview = isPreviewMode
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
        clearAudioSignal()
        invalidate()
    }

    private fun swapRendererNow(id: AIIdentityId, playActivation: Boolean) {
        renderer.release()
        profile = AIIdentityRegistry.get(id)
        renderer = AIHudRendererFactory.create(id)
        if (width > 0 && height > 0) {
            renderer.onSizeChanged(width, height, resources.displayMetrics.density)
        }
        val startState = if (playActivation) AIIdentityState.ACTIVATING else AIIdentityState.IDLE
        targetState = startState
        controller.reset(startState)
        clearAudioSignal()
        invalidate()
    }

    fun setIdentityState(state: AIIdentityState) {
        targetState = state
        if (state == AIIdentityState.IDLE || state == AIIdentityState.DORMANT || state == AIIdentityState.DEACTIVATING) {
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
    }

    fun resumeRendering() {
        if (isAttachedToWindow && visibility == VISIBLE) startFrameLoop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        renderer.onSizeChanged(w, h, resources.displayMetrics.density)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        renderer.draw(canvas, w, h, resources.displayMetrics.density, renderState)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!frameLoopActive) return
        val nowMs = SystemClock.uptimeMillis()
        val minInterval = if (isPreviewMode) maxOf(quality.minFrameIntervalMs, 24L) else quality.minFrameIntervalMs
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
        if (visibility == VISIBLE) startFrameLoop()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        renderer.release()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && visibility == VISIBLE) startFrameLoop() else stopFrameLoop()
    }
}
