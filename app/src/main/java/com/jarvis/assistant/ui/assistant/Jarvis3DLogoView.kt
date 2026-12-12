package com.jarvis.assistant.ui.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.util.ResponsiveMotionMetrics
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Premium multi-color 3D Jarvis logo inspired by Gemini's 4-point astral spark fused with
 * a sculpted 3D faceted crystal medallion, tilted orbital gyroscope ring, and glowing arc core.
 *
 * All colors come dynamically from [GeminiPalette] (synchronized with ThemeManager) with zero
 * static hex color literals and zero per-frame allocations in [onDraw].
 */
class Jarvis3DLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class LogoState { IDLE, LISTENING, THINKING, READY_BADGE }

    private var palette = GeminiPalette.resolve(context)
    private val motionScale = ResponsiveMotionMetrics.scaleFactor(context)

    private var state: LogoState = LogoState.IDLE
    private var rawAmplitude = 0f
    private var smoothAmplitude = 0f
    private var phase = 0f
    private var lastFrameNanos = 0L
    private var running = false

    // Paints
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val orbitDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val facetPaints = Array(8) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val ridgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val coreRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val coreFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    // Cached geometry
    private val discArc = RectF()
    private val orbitRect = RectF()
    private val facetPaths = Array(8) { Path() }
    private val starOutline = Path()
    private val sweepMatrix = Matrix()
    private var rimShader: SweepGradient? = null
    private var orbitShader: SweepGradient? = null
    private var cachedRadius = 0f

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastFrameNanos == 0L) 0.016f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameNanos = frameTimeNanos

            val animEnabled = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
            if (animEnabled) {
                val baseSpeed = when (state) {
                    LogoState.THINKING -> 0.42f
                    LogoState.LISTENING -> 0.24f
                    LogoState.READY_BADGE -> 0.16f
                    LogoState.IDLE -> 0.10f
                }
                phase = (phase + dt * baseSpeed * (0.85f + 0.15f * motionScale)) % 1f
            }
            smoothAmplitude += (rawAmplitude - smoothAmplitude) * min(1f, dt * 12f)
            invalidate()
            if (running) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun refreshTheme() {
        palette = GeminiPalette.resolve(context)
        rebuildGeometry(width, height)
        invalidate()
    }

    fun setState(newState: LogoState) {
        if (state != newState) {
            state = newState
            invalidate()
        }
    }

    fun setVoiceAmplitude(amplitude: Float) {
        rawAmplitude = if (amplitude.isFinite()) amplitude.coerceIn(0f, 1.5f) else 0f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimIfVisible()
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) startAnimIfVisible() else stopAnim()
    }

    private fun startAnimIfVisible() {
        if (!isAttachedToWindow || visibility != VISIBLE) return
        if (!running) {
            running = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun stopAnim() {
        if (running) {
            running = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
        lastFrameNanos = 0L
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGeometry(w, h)
    }

    private fun rebuildGeometry(w: Int, h: Int) {
        val minDim = min(w, h).toFloat()
        if (minDim <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = minDim * 0.39f
        cachedRadius = r

        val p = palette
        val c0 = p.spectralColors[0] // Sapphire
        val c1 = p.spectralColors[1] // Cyan
        val c2 = p.spectralColors[2] // Violet
        val c3 = p.spectralColors[3] // Magenta-Rose
        val c4 = p.spectralColors[4] // Gold-Coral
        val c5 = p.spectralColors[5] // Teal-Mint

        // Outer luminous ambient halo
        auraPaint.shader = RadialGradient(
            cx, cy, minDim * 0.50f,
            intArrayOf(
                ColorUtils.setAlphaComponent(c0, 120),
                ColorUtils.setAlphaComponent(c2, 62),
                ColorUtils.setAlphaComponent(c3, 18),
                ColorUtils.setAlphaComponent(c3, 0)
            ),
            floatArrayOf(0.32f, 0.62f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )

        // 3D drop shadow under medallion
        shadowPaint.shader = RadialGradient(
            cx, cy + r * 0.14f, r * 1.15f,
            intArrayOf(
                ColorUtils.setAlphaComponent(Color.BLACK, if (p.isLight) 75 else 150),
                ColorUtils.setAlphaComponent(Color.BLACK, if (p.isLight) 28 else 64),
                ColorUtils.setAlphaComponent(Color.BLACK, 0)
            ),
            floatArrayOf(0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )

        // Convex 3D crystal medallion body (light source top-left)
        val domeLight = if (p.isLight) {
            ColorUtils.blendARGB(Color.WHITE, c1, 0.10f)
        } else {
            ColorUtils.blendARGB(p.bgBase, c0, 0.24f)
        }
        val domeMid = if (p.isLight) {
            ColorUtils.blendARGB(p.bgBase, c0, 0.08f)
        } else {
            ColorUtils.blendARGB(p.bgBase, Color.BLACK, 0.45f)
        }
        val domeRim = if (p.isLight) {
            ColorUtils.blendARGB(p.bgBase, c2, 0.16f)
        } else {
            ColorUtils.blendARGB(p.bgBase, Color.BLACK, 0.78f)
        }
        discPaint.shader = RadialGradient(
            cx - r * 0.28f, cy - r * 0.30f, r * 1.35f,
            intArrayOf(domeLight, domeMid, domeRim),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )

        // Rim bevel & orbital ellipse
        rimShader = SweepGradient(cx, cy, p.sweepColors, null)
        rimPaint.strokeWidth = maxOf(1.4f, r * 0.085f)
        sheenPaint.strokeWidth = maxOf(1f, r * 0.05f)
        discArc.set(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f)

        orbitShader = SweepGradient(0f, 0f, p.sweepColors, null)
        orbitPaint.strokeWidth = maxOf(1f, r * 0.048f)
        orbitRect.set(-r * 0.88f, -r * 0.33f, r * 0.88f, r * 0.33f)

        // Sculpted 3D 4-point Gemini astral star geometry (centered at origin for clean scaling)
        val tip = r * 0.66f
        val waist = r * 0.19f
        val ctrl = r * 0.12f

        starOutline.reset()
        starOutline.moveTo(0f, -tip)
        starOutline.cubicTo(ctrl, -ctrl, ctrl, -ctrl, tip, 0f)
        starOutline.cubicTo(ctrl, ctrl, ctrl, ctrl, 0f, tip)
        starOutline.cubicTo(-ctrl, ctrl, -ctrl, ctrl, -tip, 0f)
        starOutline.cubicTo(-ctrl, -ctrl, -ctrl, -ctrl, 0f, -tip)
        starOutline.close()

        // 8 faceted 3D triangles/wedges meeting at center (0, 0)
        // Tips: Top(0,-tip), Right(tip,0), Bottom(0,tip), Left(-tip,0)
        // Waists: TR(w,-w), BR(w,w), BL(-w,w), TL(-w,-w)
        fun setFacet(idx: Int, x1: Float, y1: Float, cx1: Float, cy1: Float, x2: Float, y2: Float) {
            facetPaths[idx].apply {
                reset()
                moveTo(0f, 0f)
                lineTo(x1, y1)
                quadTo(cx1, cy1, x2, y2)
                close()
            }
        }
        // Top-Right arm facets
        setFacet(0, 0f, -tip, ctrl, -ctrl, waist, -waist)   // Top -> TR waist
        setFacet(1, waist, -waist, ctrl, -ctrl, tip, 0f)    // TR waist -> Right
        // Bottom-Right arm facets
        setFacet(2, tip, 0f, ctrl, ctrl, waist, waist)      // Right -> BR waist
        setFacet(3, waist, waist, ctrl, ctrl, 0f, tip)      // BR waist -> Bottom
        // Bottom-Left arm facets
        setFacet(4, 0f, tip, -ctrl, ctrl, -waist, waist)    // Bottom -> BL waist
        setFacet(5, -waist, waist, -ctrl, ctrl, -tip, 0f)   // BL waist -> Left
        // Top-Left arm facets
        setFacet(6, -tip, 0f, -ctrl, -ctrl, -waist, -waist) // Left -> TL waist
        setFacet(7, -waist, -waist, -ctrl, -ctrl, 0f, -tip) // TL waist -> Top

        // 3D directional facet shaders (lit top-left highlights -> rich jewel-cut contrast!)
        val facetPairs = arrayOf(
            ColorUtils.blendARGB(c1, Color.WHITE, 0.42f) to c0,     // 0: Top-Right upper (bright cyan-sapphire)
            c0 to ColorUtils.blendARGB(c2, Color.BLACK, 0.14f),     // 1: Top-Right lower (sapphire-violet)
            ColorUtils.blendARGB(c2, Color.WHITE, 0.20f) to c3,     // 2: Bottom-Right upper (violet-rose)
            c3 to ColorUtils.blendARGB(c4, Color.BLACK, 0.12f),     // 3: Bottom-Right lower (rose-coral)
            ColorUtils.blendARGB(c4, Color.WHITE, 0.25f) to c3,     // 4: Bottom-Left right (warm coral-rose)
            c5 to ColorUtils.blendARGB(c0, Color.BLACK, 0.15f),     // 5: Bottom-Left left (teal-sapphire)
            ColorUtils.blendARGB(c5, Color.WHITE, 0.46f) to c1,     // 6: Top-Left lower (luminous mint-cyan)
            ColorUtils.blendARGB(c1, Color.WHITE, 0.56f) to c0      // 7: Top-Left upper (brightest diamond facet)
        )
        val facetTargets = arrayOf(
            floatArrayOf(0f, 0f, waist, -tip),
            floatArrayOf(0f, 0f, tip, -waist),
            floatArrayOf(0f, 0f, tip, waist),
            floatArrayOf(0f, 0f, waist, tip),
            floatArrayOf(0f, 0f, -waist, tip),
            floatArrayOf(0f, 0f, -tip, waist),
            floatArrayOf(0f, 0f, -tip, -waist),
            floatArrayOf(0f, 0f, -waist, -tip)
        )
        for (i in 0 until 8) {
            val (startCol, endCol) = facetPairs[i]
            val pts = facetTargets[i]
            facetPaints[i].shader = LinearGradient(
                pts[0], pts[1], pts[2], pts[3],
                startCol, endCol, Shader.TileMode.CLAMP
            )
        }

        ridgePaint.strokeWidth = maxOf(0.8f, r * 0.032f)
        ridgePaint.color = ColorUtils.setAlphaComponent(Color.WHITE, 175)

        coreRingPaint.strokeWidth = maxOf(1f, r * 0.042f)
        coreRingPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, 210)
        coreFillPaint.shader = RadialGradient(
            0f, 0f, r * 0.15f,
            intArrayOf(
                Color.WHITE,
                ColorUtils.blendARGB(c1, Color.WHITE, 0.35f),
                ColorUtils.setAlphaComponent(c0, 0)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )

        badgePaint.color = p.success
        badgeStrokePaint.strokeWidth = maxOf(1.2f, r * 0.07f)
        badgeStrokePaint.color = if (p.isLight) Color.WHITE else p.bgBase
    }

    override fun onDraw(canvas: Canvas) {
        val r = cachedRadius
        if (r <= 0f) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val twoPi = (2.0 * PI).toFloat()

        val breathe = 1f + 0.032f * sin(phase * twoPi * 2f) + smoothAmplitude * 0.09f
        val starPulse = 1f + 0.045f * sin(phase * twoPi * 3f) + smoothAmplitude * 0.11f

        // 1. Ambient aura glow
        val auraAlpha = when (state) {
            LogoState.THINKING -> 235
            LogoState.LISTENING -> (185 + smoothAmplitude * 70f).toInt().coerceIn(185, 255)
            LogoState.READY_BADGE -> 215
            LogoState.IDLE -> 175
        }
        auraPaint.alpha = auraAlpha
        canvas.save()
        canvas.scale(breathe, breathe, cx, cy)
        canvas.drawCircle(cx, cy, width.coerceAtMost(height) * 0.49f, auraPaint)
        canvas.restore()

        // 2. Drop shadow & convex 3D medallion disc
        canvas.drawCircle(cx, cy + r * 0.12f, r * 1.12f, shadowPaint)
        canvas.save()
        canvas.scale(breathe, breathe, cx, cy)
        canvas.drawCircle(cx, cy, r, discPaint)

        // 3. Rotating multi-color prismatic bevel rim
        rimShader?.let { shader ->
            sweepMatrix.setRotate(phase * 360f, cx, cy)
            shader.setLocalMatrix(sweepMatrix)
            rimPaint.shader = shader
            canvas.drawCircle(cx, cy, r - rimPaint.strokeWidth * 0.5f, rimPaint)
            rimPaint.shader = null
        }

        // Top-left specular highlight & bottom-right caustic rim
        sheenPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, if (palette.isLight) 215 else 140)
        canvas.drawArc(discArc, 200f, 75f, false, sheenPaint)
        sheenPaint.color = ColorUtils.setAlphaComponent(palette.spectralColors[1], 110)
        canvas.drawArc(discArc, 20f, 65f, false, sheenPaint)

        // 4. Tilted 3D orbital ring & orbiting starlight bead
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(-26f)
        orbitShader?.let { shader ->
            sweepMatrix.setRotate(-phase * 360f, 0f, 0f)
            shader.setLocalMatrix(sweepMatrix)
            orbitPaint.shader = shader
            orbitPaint.alpha = 185
            canvas.drawOval(orbitRect, orbitPaint)
            orbitPaint.shader = null
        }
        val orbAngle = phase * twoPi
        val ox = orbitRect.width() * 0.5f * cos(orbAngle)
        val oy = orbitRect.height() * 0.5f * sin(orbAngle)
        orbitDotPaint.color = Color.WHITE
        canvas.drawCircle(ox, oy, maxOf(1.8f, r * 0.068f), orbitDotPaint)
        canvas.restore()

        // 5. 3D Faceted Gemini-inspired 4-Point Astral Star + Jarvis Core
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(starPulse, starPulse)
        val microTilt = 5f * sin(phase * twoPi)
        canvas.rotate(microTilt)

        for (i in 0 until 8) {
            canvas.drawPath(facetPaths[i], facetPaints[i])
        }

        // Crisp 3D star ridge spines
        val tip = r * 0.66f
        canvas.drawLine(0f, -tip * 0.88f, 0f, tip * 0.88f, ridgePaint)
        canvas.drawLine(-tip * 0.88f, 0f, tip * 0.88f, 0f, ridgePaint)

        // Central luminous Jarvis core jewel
        canvas.drawCircle(0f, 0f, r * 0.145f, coreFillPaint)
        canvas.drawCircle(0f, 0f, r * 0.095f, coreRingPaint)
        canvas.restore()

        // 6. Unread reply indicator badge when minimized and answer arrived
        if (state == LogoState.READY_BADGE) {
            val bx = cx + r * 0.72f
            val by = cy - r * 0.72f
            val br = maxOf(4f, r * 0.18f)
            canvas.drawCircle(bx, by, br, badgePaint)
            canvas.drawCircle(bx, by, br, badgeStrokePaint)
        }

        canvas.restore()
    }
}
