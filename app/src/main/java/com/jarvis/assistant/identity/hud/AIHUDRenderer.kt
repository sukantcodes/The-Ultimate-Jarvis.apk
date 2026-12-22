package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Color
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIIdentityState
import com.jarvis.assistant.identity.HudQuality
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** Immutable per-frame visual snapshot fed into every [AIHUDRenderer]. Zero allocations per frame. */
class HudRenderState {
    var timeSec: Float = 0f
    var stateTimeSec: Float = 0f        // Elapsed seconds in the current state
    var state: AIIdentityState = AIIdentityState.IDLE
    var stateProgress: Float = 1f       // 0..1 within ACTIVATING / DEACTIVATING / INTERRUPTED
    var activation: Float = 1f          // 0 = dormant/collapsed, 1 = fully formed
    var deactivation: Float = 0f        // 0 = active, 1 = fully dissolved
    var interrupted: Float = 0f         // 0 = calm, 1 = sharp interruption recoil peak
    var amplitude: Float = 0f           // Real smoothed microphone/playback RMS 0..1
    var bass: Float = 0f                // Real low-band energy 0..1
    var mid: Float = 0f                 // Real mid-band energy 0..1
    var high: Float = 0f                // Real high-band energy 0..1
    var pitchHz: Float = 0f             // Real estimated pitch Hz
    var audioActive: Boolean = false    // True ONLY while real mic capture or real audio playback is feeding signal
    var quality: HudQuality = HudQuality.BALANCED
    var intensity: Float = 1.0f         // AnimationIntensity.scale
    var isPreview: Boolean = false      // Compact card preview mode
}

/**
 * Contract for every identity's completely distinct HUD renderer.
 * Implementations MUST pre-allocate Paints/Paths/Arrays and perform zero allocations in [draw].
 */
interface AIHUDRenderer {
    val identityId: AIIdentityId
    val palette: AIIdentityPalette
    fun onSizeChanged(width: Int, height: Int, density: Float)
    fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState)
    fun release() {}
}

/** Factory returning the dedicated [AIHUDRenderer] for each of the ten identities. */
object AIHudRendererFactory {
    fun create(id: AIIdentityId): AIHUDRenderer {
        val profile = AIIdentityRegistry.get(id)
        return when (id) {
            AIIdentityId.VISION -> VisionHudRenderer(profile)
            AIIdentityId.EDITH -> EdithHudRenderer(profile)
            AIIdentityId.ARES -> AresHudRenderer(profile)
            AIIdentityId.FRIDAY -> FridayHudRenderer(profile)
            AIIdentityId.K2 -> K2HudRenderer(profile)
            AIIdentityId.HAL -> HalHudRenderer(profile)
            AIIdentityId.VENOM -> VenomHudRenderer(profile)
            AIIdentityId.JARVIS -> JarvisHudRenderer(profile)
            AIIdentityId.ULTRON -> UltronHudRenderer(profile)
            AIIdentityId.KYRAA -> KyraaHudRenderer(profile)
        }
    }
}

/** Pure, zero-allocation math & color helpers shared across renderers. */
internal object HudMath {
    const val TWO_PI = (PI * 2.0).toFloat()

    fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb(
            (alpha.coerceIn(0f, 1f) * 255f).toInt(),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )

    fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    fun easeOutCubic(t: Float): Float {
        val x = 1f - t.coerceIn(0f, 1f)
        return 1f - x * x * x
    }

    fun easeInOutCubic(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
    }

    /** Slight overshoot lock-in easing ideal for mechanical latches, prisms, and armor segments. */
    fun easeOutBack(t: Float, overshoot: Float = 1.35f): Float {
        val x = t.coerceIn(0f, 1f) - 1f
        return (1f + x * x * ((overshoot + 1f) * x + overshoot)).coerceIn(0f, 1.18f)
    }

    /**
     * Staggered layer activation progress: returns 0 before [start], smoothly eases to 1 at [end].
     * Ensures progressive multi-stage HUD assembly rather than a flat uniform scale/fade.
     */
    fun layerPhase(activation: Float, start: Float, end: Float): Float {
        if (end <= start) return if (activation >= end) 1f else 0f
        return easeOutCubic(((activation - start) / (end - start)).coerceIn(0f, 1f))
    }

    /** Staggered reverse dissolution factor (1 while active, dissolving to 0 between [start]..[end]). */
    fun deactLayer(deactivation: Float, start: Float, end: Float): Float {
        if (deactivation <= 0.001f) return 1f
        if (end <= start) return if (deactivation >= end) 0f else 1f
        return 1f - easeInOutCubic(((deactivation - start) / (end - start)).coerceIn(0f, 1f))
    }

    /** Combined effective layer visibility across both assembly and reverse dissolution. */
    fun stage(state: HudRenderState, actStart: Float, actEnd: Float, deactStart: Float = 1f - actEnd, deactEnd: Float = 1f - actStart): Float {
        val a = if (state.state == AIIdentityState.ACTIVATING || state.activation < 0.999f) {
            layerPhase(state.activation, actStart, actEnd)
        } else 1f
        val d = deactLayer(state.deactivation, deactStart.coerceIn(0f, 0.95f), deactEnd.coerceIn(deactStart + 0.05f, 1f))
        return (a * d).coerceIn(0f, 1f)
    }

    /** Crisp mechanical stepped servo angle progression with slight settle detent (for K2 gears). */
    fun servoStep(phase: Float, steps: Int): Float {
        val scaled = phase * steps
        val whole = floor(scaled)
        val frac = scaled - whole
        // Rapid mechanical snap over the first 24% of each tick, micro settle, then dead-stop hold
        val snapped = when {
            frac < 0.24f -> easeOutBack(frac / 0.24f, 0.85f)
            frac < 0.34f -> 1f + (1f - (frac - 0.24f) / 0.10f) * 0.02f
            else -> 1f
        }
        return (whole + snapped) / steps.toFloat()
    }

    /** Safe restrained glitch gate: <= 5 Hz brief impulses only during active peak/error states. */
    fun glitchPulse(timeSec: Float, seed: Float): Float {
        val bucket = floor(timeSec * 4.5f)
        val pseudo = abs(sin((bucket + seed) * 12.9898f) * 43758.5453f)
        val frac = pseudo - floor(pseudo)
        return if (frac > 0.84f) (frac - 0.84f) / 0.16f else 0f
    }

    /** Adaptive particle budget based on quality tier (OPPO K10 4G tuned). */
    fun particleBudget(baseCount: Int, quality: HudQuality, isPreview: Boolean): Int {
        val q = (baseCount * quality.particleScale).toInt()
        return (if (isPreview) (q * 0.45f).toInt() else q).coerceAtLeast(if (baseCount == 0) 0 else 4)
    }
}

/** Smooth lifecycle envelope controller for activation/deactivation/audio reactivity. */
class AIAnimationController {
    var timeSec: Float = 0f
        private set
    var activation: Float = 1f
        private set
    var deactivation: Float = 0f
        private set
    var interrupted: Float = 0f
        private set
    var stateProgress: Float = 1f
        private set
    private var stateElapsedMs: Long = 0L
    private var lastState: AIIdentityState = AIIdentityState.IDLE
    private var smoothedAmp: Float = 0f
    private var smoothedBass: Float = 0f
    private var smoothedMid: Float = 0f
    private var smoothedHigh: Float = 0f

    fun reset(initialState: AIIdentityState) {
        lastState = initialState
        stateElapsedMs = 0L
        stateProgress = if (initialState == AIIdentityState.ACTIVATING || initialState == AIIdentityState.DEACTIVATING) 0f else 1f
        activation = when (initialState) {
            AIIdentityState.DORMANT, AIIdentityState.ACTIVATING -> 0f
            else -> 1f
        }
        deactivation = if (initialState == AIIdentityState.DORMANT) 1f else 0f
        interrupted = if (initialState == AIIdentityState.INTERRUPTED) 1f else 0f
        smoothedAmp = 0f
        smoothedBass = 0f
        smoothedMid = 0f
        smoothedHigh = 0f
    }

    fun step(
        dtMs: Long,
        state: AIIdentityState,
        profile: AIIdentityProfile,
        rawAmp: Float,
        rawBass: Float,
        rawMid: Float,
        rawHigh: Float,
        hasRealAudio: Boolean,
        out: HudRenderState
    ) {
        val clampedDt = dtMs.coerceIn(1L, 80L)
        timeSec += clampedDt / 1000f

        if (state != lastState) {
            lastState = state
            stateElapsedMs = 0L
        } else {
            stateElapsedMs += clampedDt
        }

        val durationMs = when (state) {
            AIIdentityState.ACTIVATING -> profile.animationConfig.activationDurationMs.coerceAtLeast(350L)
            AIIdentityState.DEACTIVATING -> profile.animationConfig.deactivationDurationMs.coerceAtLeast(250L)
            AIIdentityState.INTERRUPTED -> 520L
            else -> 650L
        }
        stateProgress = (stateElapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

        activation = when (state) {
            AIIdentityState.DORMANT -> (activation - clampedDt / 280f).coerceAtLeast(0f)
            AIIdentityState.ACTIVATING -> stateProgress
            AIIdentityState.DEACTIVATING -> 1f
            else -> (activation + clampedDt / 220f).coerceAtMost(1f)
        }
        deactivation = when (state) {
            AIIdentityState.DEACTIVATING -> stateProgress
            AIIdentityState.DORMANT -> 1f
            else -> 0f
        }
        interrupted = when (state) {
            AIIdentityState.INTERRUPTED -> (1f - HudMath.easeOutCubic(stateProgress)).coerceIn(0f, 1f)
            else -> (interrupted - clampedDt / 260f).coerceAtLeast(0f)
        }

        // Strict real-audio rule: if no real audio source is active, smoothly decay to exact zero.
        val sensitivity = profile.visualizerSensitivity
        val targetAmp = if (hasRealAudio) (rawAmp * sensitivity).coerceIn(0f, 1f) else 0f
        val targetBass = if (hasRealAudio) (rawBass * sensitivity).coerceIn(0f, 1f) else 0f
        val targetMid = if (hasRealAudio) (rawMid * sensitivity).coerceIn(0f, 1f) else 0f
        val targetHigh = if (hasRealAudio) (rawHigh * sensitivity).coerceIn(0f, 1f) else 0f

        smoothedAmp = smoothSignal(smoothedAmp, targetAmp, clampedDt)
        smoothedBass = smoothSignal(smoothedBass, targetBass, clampedDt)
        smoothedMid = smoothSignal(smoothedMid, targetMid, clampedDt)
        smoothedHigh = smoothSignal(smoothedHigh, targetHigh, clampedDt)

        out.timeSec = timeSec
        out.stateTimeSec = stateElapsedMs / 1000f
        out.state = state
        out.stateProgress = stateProgress
        out.activation = activation
        out.deactivation = deactivation
        out.interrupted = interrupted
        out.amplitude = smoothedAmp
        out.bass = smoothedBass
        out.mid = smoothedMid
        out.high = smoothedHigh
        out.audioActive = hasRealAudio && smoothedAmp > 0.01f
    }

    private fun smoothSignal(current: Float, target: Float, dtMs: Long): Float {
        // Fast attack for responsive audio peaks, graceful decay for visual polish
        val rate = if (target > current) 0.42f else 0.16f
        val factor = (rate * (dtMs / 16f)).coerceIn(0f, 1f)
        val next = current + (target - current) * factor
        return if (next < 0.004f && target == 0f) 0f else next
    }
}
