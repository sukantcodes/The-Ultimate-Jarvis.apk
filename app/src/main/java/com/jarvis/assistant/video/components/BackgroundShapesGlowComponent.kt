package com.jarvis.assistant.video.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState
import kotlin.math.cos
import kotlin.math.sin

/**
 * Layered, palette-disciplined atmospheric backdrop guaranteeing no frame ever looks like
 * a flat empty black screen or a cheap lone circle:
 *
 * 1. Tonal palette depth wash (gentle top/bottom luminance shift using ONLY palette colors).
 * 2. Two slowly drifting soft radial glow halos (accent + secondary tint).
 * 3. Subtle drifting light arcs / delicate orbital ring (optional).
 * 4. Drifting micro-dust light motes for continuous gentle life (`> 0` movement every frame).
 * 5. Cached tileable procedural film-grain overlay (zero per-frame Bitmap allocations).
 * 6. Gentle edge vignette framing typography cleanly inside the 72px safe margins.
 */
class BackgroundShapesGlowComponent(
    override val id: String,
    private val accentColor: Int,
    private val secondaryTintColor: Int,
    private val startMs: Long = 0L,
    private val endMs: Long,
    private val intensity: Float = 0.22f,
    private val showSubtleGridRing: Boolean = true,
    private val isLightBackground: Boolean = false,
    private val grainOpacity: Float = 0.045f,
    private val showVignette: Boolean = true,
    private val dustMoteCount: Int = 18
) : VideoComponent {

    private val transform = Canvas3DTransform()
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
    }
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val motePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val grainPaint = Paint().apply {
        isFilterBitmap = false
    }
    private val grainMatrix = Matrix()
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var lastW = -1
    private var lastH = -1
    private var cachedVignette: Shader? = null
    private var cachedWash: Shader? = null

    private data class MoteSeed(val xFrac: Float, val yFrac: Float, val radius: Float, val speed: Float, val phase: Float, val alpha: Float)

    private val motes: List<MoteSeed> = List(dustMoteCount.coerceIn(0, 36)) { idx ->
        val h1 = hashUnit(idx * 17 + 3)
        val h2 = hashUnit(idx * 31 + 11)
        val h3 = hashUnit(idx * 47 + 19)
        MoteSeed(
            xFrac = 0.06f + h1 * 0.88f,
            yFrac = 0.05f + h2 * 0.90f,
            radius = 1.6f + h3 * 3.4f,
            speed = 0.16f + hashUnit(idx * 13 + 7) * 0.28f,
            phase = hashUnit(idx * 23 + 5) * 6.28318f,
            alpha = 0.10f + hashUnit(idx * 29 + 2) * 0.24f
        )
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        val env = TextLayoutHelper.fadeEnvelope(
            timeMs = frame.timeMs.toDouble(),
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = MotionSpec.COMPONENT_ENTER_MIN_MS,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (env <= 0.001f) return

        ensureDimensionCaches(frame.width, frame.height)
        val sec = frame.timeMs / 1000.0
        val effectiveAlpha = (intensity * env).coerceIn(0f, 0.42f)

        // 1. Subtle directional tonal wash strictly using palette hues (never generic purple-blue)
        cachedWash?.let { shader ->
            washPaint.shader = shader
            washPaint.alpha = (env * 255f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, frame.width.toFloat(), frame.height.toFloat(), washPaint)
            washPaint.shader = null
        }

        // 2. Two drifting soft radial glow halos (slow continuous life)
        val orb1X = frame.width * (0.26f + 0.08f * sin(sec * 0.46).toFloat())
        val orb1Y = frame.height * (0.24f + 0.05f * cos(sec * 0.34).toFloat())
        val orb1Radius = frame.width * 0.72f
        drawRadialOrb(canvas, orb1X, orb1Y, orb1Radius, accentColor, effectiveAlpha)

        val orb2X = frame.width * (0.76f - 0.07f * cos(sec * 0.41).toFloat())
        val orb2Y = frame.height * (0.79f - 0.06f * sin(sec * 0.31).toFloat())
        val orb2Radius = frame.width * 0.64f
        drawRadialOrb(
            canvas,
            orb2X,
            orb2Y,
            orb2Radius,
            if (isLightBackground) accentColor else secondaryTintColor,
            effectiveAlpha * (if (isLightBackground) 0.45f else 0.52f)
        )

        // 3. Soft diagonal light ribbon + delicate geometric orbital arcs
        val ribbonDrift = (sin(sec * 0.28) * frame.width * 0.12).toFloat()
        ribbonPaint.strokeWidth = frame.width * 0.26f
        ribbonPaint.color = MotionColorMath.withAlpha(
            if (isLightBackground) secondaryTintColor else accentColor,
            env * (if (isLightBackground) 0.025f else 0.032f)
        )
        canvas.drawLine(
            -frame.width * 0.2f + ribbonDrift,
            frame.height * 0.72f,
            frame.width * 1.15f + ribbonDrift,
            frame.height * 0.18f,
            ribbonPaint
        )

        if (showSubtleGridRing) {
            val ringRadius = frame.width * 0.45f
            val rx = 28f + 5f * sin(sec * 0.42).toFloat()
            val ry = -18f + 7f * cos(sec * 0.30).toFloat()
            val rz = ((sec * 4.5) % 360.0).toFloat()
            transform.withTransform(
                canvas = canvas,
                anchorX = frame.width * 0.5f,
                anchorY = frame.height * 0.48f,
                state = Transform3DState(
                    rotationXDeg = rx,
                    rotationYDeg = ry,
                    rotationZDeg = rz,
                    opacity = env
                ),
                cameraRigState = cameraState
            ) {
                ringPaint.strokeWidth = 2.2f
                ringPaint.color = MotionColorMath.withAlpha(
                    if (isLightBackground) secondaryTintColor else accentColor,
                    env * (if (isLightBackground) 0.07f else 0.11f)
                )
                canvas.drawCircle(frame.width * 0.5f, frame.height * 0.48f, ringRadius, ringPaint)

                // Secondary subtle concentric hair-ring for crafted depth
                ringPaint.strokeWidth = 1.2f
                ringPaint.color = MotionColorMath.withAlpha(
                    secondaryTintColor,
                    env * (if (isLightBackground) 0.05f else 0.06f)
                )
                canvas.drawCircle(frame.width * 0.5f, frame.height * 0.48f, ringRadius * 0.74f, ringPaint)
            }
        }

        // 4. Slow drifting ambient dust motes (gentle cinematic depth)
        for (m in motes) {
            val driftX = sin(sec * m.speed + m.phase).toFloat() * 18f
            val driftY = (-(sec * 16.0 * m.speed).toFloat() + m.phase * 40f)
            val wrappedY = ((m.yFrac * frame.height + driftY) % frame.height + frame.height) % frame.height
            val px = (m.xFrac * frame.width + driftX).coerceIn(0f, frame.width.toFloat())
            val twinkle = 0.65f + 0.35f * sin(sec * (m.speed * 3.1f) + m.phase).toFloat()
            val moteColor = if (m.phase > 3.14f) accentColor else secondaryTintColor
            motePaint.color = MotionColorMath.withAlpha(
                moteColor,
                env * m.alpha * twinkle * (if (isLightBackground) 0.55f else 0.85f)
            )
            canvas.drawCircle(px, wrappedY, m.radius, motePaint)
        }

        // 5. Subtle edge vignette anchoring focus on typography
        if (showVignette) {
            cachedVignette?.let { shader ->
                vignettePaint.shader = shader
                vignettePaint.alpha = (env * 255f).toInt().coerceIn(0, 255)
                canvas.drawRect(0f, 0f, frame.width.toFloat(), frame.height.toFloat(), vignettePaint)
                vignettePaint.shader = null
            }
        }

        // 6. Cached tileable film grain shifted softly across frames (zero allocation)
        if (grainOpacity > 0.002f) {
            val shader = SharedGrainCache.getShader()
            if (shader != null) {
                val shiftStep = (frame.frameIndex / 2)
                val dx = ((shiftStep * 37) % GRAIN_TILE_SIZE).toFloat()
                val dy = ((shiftStep * 73) % GRAIN_TILE_SIZE).toFloat()
                grainMatrix.setTranslate(dx, dy)
                shader.setLocalMatrix(grainMatrix)
                grainPaint.shader = shader
                grainPaint.alpha = (grainOpacity.coerceIn(0f, 0.14f) * env * 255f).toInt().coerceIn(0, 255)
                canvas.drawRect(0f, 0f, frame.width.toFloat(), frame.height.toFloat(), grainPaint)
                grainPaint.shader = null
            }
        }
    }

    private fun ensureDimensionCaches(w: Int, h: Int) {
        if (w == lastW && h == lastH) return
        lastW = w
        lastH = h

        val topWash = MotionColorMath.withAlpha(accentColor, if (isLightBackground) 0.06f else 0.08f)
        val midWash = MotionColorMath.withAlpha(accentColor, 0f)
        val botWash = MotionColorMath.withAlpha(secondaryTintColor, if (isLightBackground) 0.04f else 0.05f)
        cachedWash = LinearGradient(
            0f, 0f, w.toFloat() * 0.4f, h.toFloat(),
            intArrayOf(topWash, midWash, botWash),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        val vigEdgeColor = if (isLightBackground) {
            MotionColorMath.withAlpha(secondaryTintColor, 0.10f)
        } else {
            Color.argb(92, 0, 0, 0)
        }
        cachedVignette = RadialGradient(
            w * 0.5f,
            h * 0.48f,
            maxOf(w, h) * 0.72f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, vigEdgeColor),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun drawRadialOrb(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        alpha: Float
    ) {
        val centerColor = MotionColorMath.withAlpha(color, alpha)
        val midColor = MotionColorMath.withAlpha(color, alpha * 0.35f)
        val edgeColor = MotionColorMath.withAlpha(color, 0f)
        glowPaint.shader = RadialGradient(
            cx,
            cy,
            radius.coerceAtLeast(1f),
            intArrayOf(centerColor, midColor, edgeColor),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, glowPaint)
        glowPaint.shader = null
    }

    private fun hashUnit(seed: Int): Float {
        var x = seed * 747796405 + 2891336453.toInt()
        x = ((x ushr ((x ushr 28) + 4)) xor x) * 277803737
        x = (x ushr 22) xor x
        return (x and 0x7FFFFFFF).toFloat() / Int.MAX_VALUE.toFloat()
    }

    companion object {
        private const val GRAIN_TILE_SIZE = 192
    }

    /** Process-wide cached tileable monochrome grain shader — zero per-frame memory churn. */
    private object SharedGrainCache {
        @Volatile
        private var bitmap: Bitmap? = null

        @Volatile
        private var shader: BitmapShader? = null

        fun getShader(): BitmapShader? {
            shader?.let { return it }
            return synchronized(this) {
                shader?.let { return it }
                runCatching {
                    val pixels = IntArray(GRAIN_TILE_SIZE * GRAIN_TILE_SIZE)
                    var state = 0x5A3C9E17
                    for (i in pixels.indices) {
                        state = state * 1664525 + 1013904223
                        val v = (state ushr 24) and 0xFF
                        pixels[i] = Color.argb(255, v, v, v)
                    }
                    val bmp = Bitmap.createBitmap(pixels, GRAIN_TILE_SIZE, GRAIN_TILE_SIZE, Bitmap.Config.ARGB_8888)
                    val sh = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    bitmap = bmp
                    shader = sh
                    sh
                }.getOrNull()
            }
        }
    }
}
