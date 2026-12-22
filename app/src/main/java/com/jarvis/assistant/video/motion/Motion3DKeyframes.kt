package com.jarvis.assistant.video.motion

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A single timed keyframe with an easing curve describing how it transitions *into* the next keyframe. */
data class Keyframe<T>(
    val timeMs: Long,
    val value: T,
    val easingToNext: EasingCurve = EasingCurve.EaseOut
)

/**
 * Piecewise keyframe track evaluated in continuous floating-point milliseconds (`Double`)
 * so 30 FPS and 60 FPS animations advance smoothly with zero frame-stepping or judder.
 */
class KeyframeTrack<T>(
    keyframes: List<Keyframe<T>>,
    private val defaultValue: T,
    private val interpolator: (start: T, end: T, easedT: Float) -> T
) {
    private val sorted: List<Keyframe<T>> = keyframes.sortedBy { it.timeMs }

    val isEmpty: Boolean get() = sorted.isEmpty()
    val size: Int get() = sorted.size

    fun evaluate(timeMs: Double): T {
        if (sorted.isEmpty()) return defaultValue
        if (sorted.size == 1 || timeMs <= sorted.first().timeMs.toDouble()) return sorted.first().value
        if (timeMs >= sorted.last().timeMs.toDouble()) return sorted.last().value

        // Binary search for the segment containing timeMs
        var lo = 0
        var hi = sorted.lastIndex - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val tStart = sorted[mid].timeMs.toDouble()
            val tEnd = sorted[mid + 1].timeMs.toDouble()
            when {
                timeMs < tStart -> hi = mid - 1
                timeMs > tEnd -> lo = mid + 1
                else -> {
                    val span = tEnd - tStart
                    if (span <= 0.0) return sorted[mid + 1].value
                    val rawFrac = ((timeMs - tStart) / span).toFloat().coerceIn(0f, 1f)
                    val eased = sorted[mid].easingToNext.sample(rawFrac)
                    return interpolator(sorted[mid].value, sorted[mid + 1].value, eased)
                }
            }
        }
        return sorted.last().value
    }

    companion object {
        fun constant(value: Float): KeyframeTrack<Float> =
            KeyframeTrack(listOf(Keyframe(0L, value)), value) { a, b, t -> a + (b - a) * t }

        fun floatTrack(defaultValue: Float, vararg frames: Keyframe<Float>): KeyframeTrack<Float> =
            KeyframeTrack(frames.toList(), defaultValue) { a, b, t -> a + (b - a) * t }

        fun floatTrack(defaultValue: Float, frames: List<Keyframe<Float>>): KeyframeTrack<Float> =
            KeyframeTrack(frames, defaultValue) { a, b, t -> a + (b - a) * t }

        fun colorTrack(
            defaultColor: Int,
            perceptualHsl: Boolean = true,
            frames: List<Keyframe<Int>>
        ): KeyframeTrack<Int> = KeyframeTrack(frames, defaultColor) { a, b, t ->
            if (perceptualHsl) MotionColorMath.lerpHsl(a, b, t) else MotionColorMath.lerpArgb(a, b, t)
        }
    }
}

/** Evaluated 3D spatial, size, color, and opacity state for one frame. */
data class Transform3DState(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val rotationXDeg: Float = 0f,
    val rotationYDeg: Float = 0f,
    val rotationZDeg: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val width: Float = 0f,
    val height: Float = 0f,
    val pivotOffsetX: Float = 0f,
    val pivotOffsetY: Float = 0f,
    val opacity: Float = 1f,
    val cameraDistancePx: Float = DEFAULT_CAMERA_DISTANCE_PX,
    val fillColor: Int = 0xFFFFFFFF.toInt(),
    val glowColor: Int = 0xFFFFFFFF.toInt(),
    val glowIntensity: Float = 0f,
    val brightnessBoost: Float = 0f,
    val hueShiftDeg: Float = 0f,
    val saturationScale: Float = 1f
) {
    /** Effective fill color after brightness flash, hue shift, saturation, and opacity. */
    fun effectiveFillColor(): Int {
        val shifted = MotionColorMath.transformColor(fillColor, brightnessBoost, hueShiftDeg, saturationScale)
        return MotionColorMath.withAlpha(shifted, opacity)
    }

    /** Effective glow color scaled by opacity and brightness flash. */
    fun effectiveGlowColor(): Int {
        val shifted = MotionColorMath.transformColor(glowColor, brightnessBoost * 0.6f, hueShiftDeg, saturationScale)
        return MotionColorMath.withAlpha(shifted, opacity)
    }

    companion object {
        const val DEFAULT_CAMERA_DISTANCE_PX: Float = 1800f
    }
}

/**
 * Alight Motion–style 3D Layer holding keyframed transform, size, color, glow, and optional parent layer link.
 */
class Motion3DLayer(
    val id: String = "layer",
    var parent: Motion3DLayer? = null,
    var pivotOffsetX: Float = 0f,
    var pivotOffsetY: Float = 0f,
    var cameraDistancePx: Float = Transform3DState.DEFAULT_CAMERA_DISTANCE_PX,
    var x: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var y: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var z: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var rotationXDeg: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var rotationYDeg: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var rotationZDeg: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var scaleX: KeyframeTrack<Float> = KeyframeTrack.constant(1f),
    var scaleY: KeyframeTrack<Float> = KeyframeTrack.constant(1f),
    var width: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var height: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var opacity: KeyframeTrack<Float> = KeyframeTrack.constant(1f),
    var fillColor: KeyframeTrack<Int> = KeyframeTrack.colorTrack(0xFFFFFFFF.toInt(), true, emptyList()),
    var glowColor: KeyframeTrack<Int> = KeyframeTrack.colorTrack(0xFFFFFFFF.toInt(), true, emptyList()),
    var glowIntensity: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var brightnessBoost: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var hueShiftDeg: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var saturationScale: KeyframeTrack<Float> = KeyframeTrack.constant(1f)
) {
    /** Evaluates this layer's own local transform (without parent composition). */
    fun evaluateLocal(timeMs: Double): Transform3DState = Transform3DState(
        x = x.evaluate(timeMs),
        y = y.evaluate(timeMs),
        z = z.evaluate(timeMs),
        rotationXDeg = rotationXDeg.evaluate(timeMs),
        rotationYDeg = rotationYDeg.evaluate(timeMs),
        rotationZDeg = rotationZDeg.evaluate(timeMs),
        scaleX = scaleX.evaluate(timeMs),
        scaleY = scaleY.evaluate(timeMs),
        width = width.evaluate(timeMs),
        height = height.evaluate(timeMs),
        pivotOffsetX = pivotOffsetX,
        pivotOffsetY = pivotOffsetY,
        opacity = opacity.evaluate(timeMs).coerceIn(0f, 1f),
        cameraDistancePx = cameraDistancePx,
        fillColor = fillColor.evaluate(timeMs),
        glowColor = glowColor.evaluate(timeMs),
        glowIntensity = glowIntensity.evaluate(timeMs).coerceAtLeast(0f),
        brightnessBoost = brightnessBoost.evaluate(timeMs).coerceIn(-1f, 1f),
        hueShiftDeg = hueShiftDeg.evaluate(timeMs),
        saturationScale = saturationScale.evaluate(timeMs).coerceIn(0f, 2f)
    )

    /** Evaluates world state, inheriting parent 3D position, scale, rotation, and opacity recursively. */
    fun evaluateWorld(timeMs: Double, visited: MutableSet<String> = HashSet()): Transform3DState {
        val local = evaluateLocal(timeMs)
        val p = parent ?: return local
        if (!visited.add(id)) return local // Guard against accidental parent cycles
        val pState = p.evaluateWorld(timeMs, visited)
        return local.copy(
            x = pState.x + local.x * pState.scaleX,
            y = pState.y + local.y * pState.scaleY,
            z = pState.z + local.z,
            rotationXDeg = pState.rotationXDeg + local.rotationXDeg,
            rotationYDeg = pState.rotationYDeg + local.rotationYDeg,
            rotationZDeg = pState.rotationZDeg + local.rotationZDeg,
            scaleX = pState.scaleX * local.scaleX,
            scaleY = pState.scaleY * local.scaleY,
            opacity = (pState.opacity * local.opacity).coerceIn(0f, 1f)
        )
    }
}

/** Scene-wide Alight Motion 3D Camera rig supporting pans, dolly Z zoom, and cinematic tilt. */
class Camera3DRig(
    var x: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var y: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var z: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var pitchDeg: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var yawDeg: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var rollDeg: KeyframeTrack<Float> = KeyframeTrack.constant(0f),
    var zoom: KeyframeTrack<Float> = KeyframeTrack.constant(1f),
    val focalDistancePx: Float = Transform3DState.DEFAULT_CAMERA_DISTANCE_PX
) {
    fun evaluate(timeMs: Double): Transform3DState = Transform3DState(
        x = -x.evaluate(timeMs),
        y = -y.evaluate(timeMs),
        z = -z.evaluate(timeMs),
        rotationXDeg = -pitchDeg.evaluate(timeMs),
        rotationYDeg = -yawDeg.evaluate(timeMs),
        rotationZDeg = -rollDeg.evaluate(timeMs),
        scaleX = zoom.evaluate(timeMs).coerceAtLeast(0.05f),
        scaleY = zoom.evaluate(timeMs).coerceAtLeast(0.05f),
        cameraDistancePx = focalDistancePx
    )
}

/** Pure-JVM 3D perspective & surface shading helpers for deterministic tests and rendering. */
object Motion3DMath {

    data class ProjectedPoint(
        val screenX: Float,
        val screenY: Float,
        val perspectiveScale: Float,
        val rotatedZ: Float
    )

    /** Projects a local 3D offset `(lx, ly, lz)` around `(originX, originY)` using Euler XYZ rotation and Z perspective. */
    fun projectPoint(
        lx: Float,
        ly: Float,
        lz: Float,
        originX: Float,
        originY: Float,
        state: Transform3DState
    ): ProjectedPoint {
        val sx = lx * state.scaleX
        val sy = ly * state.scaleY
        val sz = lz

        val rx = state.rotationXDeg * (PI / 180.0)
        val ry = state.rotationYDeg * (PI / 180.0)
        val rz = state.rotationZDeg * (PI / 180.0)

        // Rz
        val cosZ = cos(rz); val sinZ = sin(rz)
        val x1 = sx * cosZ - sy * sinZ
        val y1 = sx * sinZ + sy * cosZ
        val z1 = sz.toDouble()

        // Ry
        val cosY = cos(ry); val sinY = sin(ry)
        val x2 = x1 * cosY + z1 * sinY
        val y2 = y1
        val z2 = -x1 * sinY + z1 * cosY

        // Rx
        val cosX = cos(rx); val sinX = sin(rx)
        val xr = x2
        val yr = y2 * cosX - z2 * sinX
        val zr = y2 * sinX + z2 * cosX

        val focal = state.cameraDistancePx.coerceAtLeast(300f).toDouble()
        val depthZ = zr + state.z
        val denom = (focal + depthZ).coerceAtLeast(focal * 0.2)
        val pScale = (focal / denom).toFloat()

        return ProjectedPoint(
            screenX = originX + state.x + (xr.toFloat() * pScale),
            screenY = originY + state.y + (yr.toFloat() * pScale),
            perspectiveScale = pScale,
            rotatedZ = depthZ.toFloat()
        )
    }

    /**
     * Computes realistic specular highlight multiplier (`0.75f..1.18f`) based on the layer's 3D orientation
     * relative to a top-left virtual studio key light (`[-0.32, -0.55, 0.77]`).
     */
    fun surfaceLightingGain(rotationXDeg: Float, rotationYDeg: Float): Float {
        val rx = rotationXDeg * (PI / 180.0)
        val ry = rotationYDeg * (PI / 180.0)
        // Normal starts as (0, 0, 1); apply Ry then Rx
        val nx = sin(ry)
        val ny = -cos(ry) * sin(rx)
        val nz = cos(ry) * cos(rx)
        val lx = -0.32; val ly = -0.55; val lz = 0.77
        val norm = sqrt(lx * lx + ly * ly + lz * lz)
        val dot = ((nx * lx + ny * ly + nz * lz) / norm).coerceIn(-1.0, 1.0)
        return (0.88 + 0.30 * dot).toFloat().coerceIn(0.70f, 1.18f)
    }
}

/** Convenient builder helpers for common Alight Motion presets (3D pop, 3D flip-in, word pop, slide rise). */
object Motion3DPresets {

    /** Written spec word pop: 180ms ease-out scale 0.85 -> 1.0 with optional 3D tilt settle & brightness flash. */
    fun wordPop(
        startMs: Long,
        baseColor: Int,
        glowColor: Int = baseColor,
        subtle3DTiltDeg: Float = 0f
    ): Motion3DLayer {
        val endMs = startMs + MotionSpec.WORD_POP_DURATION_MS
        return Motion3DLayer(
            id = "word_pop_$startMs",
            scaleX = KeyframeTrack.floatTrack(
                1f,
                Keyframe(startMs, MotionSpec.WORD_POP_SCALE_START, EasingCurve.EaseOut),
                Keyframe(endMs, MotionSpec.WORD_POP_SCALE_END)
            ),
            scaleY = KeyframeTrack.floatTrack(
                1f,
                Keyframe(startMs, MotionSpec.WORD_POP_SCALE_START, EasingCurve.EaseOut),
                Keyframe(endMs, MotionSpec.WORD_POP_SCALE_END)
            ),
            opacity = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L.coerceAtMost(startMs), 0f, EasingCurve.Hold),
                Keyframe(startMs, 0.25f, EasingCurve.EaseOut),
                Keyframe(endMs, 1f)
            ),
            rotationXDeg = KeyframeTrack.floatTrack(
                0f,
                Keyframe(startMs, subtle3DTiltDeg, EasingCurve.EaseOut),
                Keyframe(endMs, 0f)
            ),
            z = KeyframeTrack.floatTrack(
                0f,
                Keyframe(startMs, 140f, EasingCurve.EaseOut),
                Keyframe(endMs, 0f)
            ),
            fillColor = KeyframeTrack.colorTrack(baseColor, true, listOf(Keyframe(startMs, baseColor))),
            glowColor = KeyframeTrack.colorTrack(glowColor, true, listOf(Keyframe(startMs, glowColor))),
            brightnessBoost = KeyframeTrack.floatTrack(
                0f,
                Keyframe(startMs, 0.55f, EasingCurve.EaseOut),
                Keyframe(endMs, 0f)
            ),
            glowIntensity = KeyframeTrack.floatTrack(
                1f,
                Keyframe(startMs, 1.45f, EasingCurve.EaseOut),
                Keyframe(endMs, 1f)
            )
        )
    }

    /** Alight Motion 3D card/pill entrance (350-450ms spring with slight overshoot + 3D pitch settle). */
    fun componentEnter3D(
        startMs: Long,
        durationMs: Long = MotionSpec.COMPONENT_ENTER_DEFAULT_MS,
        risePx: Float = 36f,
        pitchStartDeg: Float = 18f,
        easing: EasingCurve = EasingCurve.Spring.PillOvershoot
    ): Motion3DLayer {
        val safeDur = durationMs.coerceIn(MotionSpec.COMPONENT_ENTER_MIN_MS, MotionSpec.COMPONENT_ENTER_MAX_MS)
        val endMs = startMs + safeDur
        return Motion3DLayer(
            id = "enter3d_$startMs",
            y = KeyframeTrack.floatTrack(0f, Keyframe(startMs, risePx, easing), Keyframe(endMs, 0f)),
            z = KeyframeTrack.floatTrack(0f, Keyframe(startMs, 180f, easing), Keyframe(endMs, 0f)),
            rotationXDeg = KeyframeTrack.floatTrack(0f, Keyframe(startMs, pitchStartDeg, easing), Keyframe(endMs, 0f)),
            scaleX = KeyframeTrack.floatTrack(1f, Keyframe(startMs, 0.90f, easing), Keyframe(endMs, 1f)),
            scaleY = KeyframeTrack.floatTrack(1f, Keyframe(startMs, 0.90f, easing), Keyframe(endMs, 1f)),
            opacity = KeyframeTrack.floatTrack(
                1f,
                Keyframe(startMs, 0f, EasingCurve.EaseOut),
                Keyframe(startMs + (safeDur * 0.55f).toLong(), 1f)
            )
        )
    }
}
