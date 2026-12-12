package com.jarvis.assistant.ui.assistant

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.RoundedCorner
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.util.ResponsiveMotionMetrics
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Gemini-style foggy multi-color edge waves hugging the real rounded edges of the display.
 *
 * Supports two modes:
 *  - [triggerWakePulse]: blooms smoothly around the edges when wake word is detected, swirls
 *    with voice amplitude, and dissolves out gently.
 *  - [showContinuous] / [hideSmooth]: stays alive while the Default Assistant overlay is open,
 *    intensifying subtly when listening or thinking, and fading out cleanly when minimized.
 *
 * Uses a hardware AGSL [RuntimeShader] on Android 13+ with a zero-allocation multi-lobe Canvas
 * volumetric fog fallback on Android 8–12 and software canvases.
 */
class GeminiEdgeWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onRefit: (() -> Unit)? = null

    private var palette = GeminiPalette.resolve(context)
    private val density = resources.displayMetrics.density
    private val motionScale = ResponsiveMotionMetrics.scaleFactor(context)

    private var cornerRadiusPx = 32f * density
    private var cornerResolved = false

    // Animation state
    private var running = false
    private var lastFrameNanos = 0L
    private var animTimeSec = 0f
    private var visibilityAlpha = 0f
    private var targetAlpha = 0f
    private var rawVoiceLevel = 0f
    private var smoothVoiceLevel = 0f
    private var thinkingActive = false
    private var smoothThinking = 0f

    // Wake pulse timer state
    private var pulseMode = false
    private var pulseDurationSec = 4.2f
    private var pulseElapsedSec = 0f
    private var pulseEndCallback: (() -> Unit)? = null

    // Hardware AGSL shader (API 33+)
    private var agslShader: Any? = null
    private var agslDisabled = false
    private val agslPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Canvas multi-lobe volumetric fog fallback (API 26–32 & software canvases)
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edgeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sweepMatrix = Matrix()
    private val cloudMatrix = Matrix()
    private var sweepShader: SweepGradient? = null
    private var bottomEdgeShader: LinearGradient? = null
    private var topEdgeShader: LinearGradient? = null
    private var leftEdgeShader: LinearGradient? = null
    private var rightEdgeShader: LinearGradient? = null
    private val cloudShaders = arrayOfNulls<RadialGradient>(CLOUD_COUNT)

    private val edgePath = Path()
    private val edgeMeasure = PathMeasure()
    private var perimeter = 0f
    private val pos = FloatArray(2)
    private val tan = FloatArray(2)
    private val cloudBase = FloatArray(CLOUD_COUNT) { it.toFloat() / CLOUD_COUNT }
    private val cloudSpeed = FloatArray(CLOUD_COUNT) { i -> 0.022f + (i % 4) * 0.009f }
    private val cloudPhase = FloatArray(CLOUD_COUNT) { i -> i * 1.15f }

    private val choreographerCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastFrameNanos == 0L) {
                0.016f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos
            stepSimulation(dt)
            invalidate()
            if (running) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun refreshTheme() {
        palette = GeminiPalette.resolve(context)
        rebuildShaders(width, height)
        invalidate()
    }

    fun setVoiceAmplitude(amplitude: Float) {
        val clean = if (amplitude.isFinite()) amplitude.coerceIn(0f, 1.5f) else 0f
        rawVoiceLevel = clean
    }

    fun setThinking(thinking: Boolean) {
        thinkingActive = thinking
    }

    /** Plays a single smooth Gemini wake-word pulse around the edges, then hides cleanly. */
    fun triggerWakePulse(durationMs: Long = 4_200L, onFinished: (() -> Unit)? = null) {
        pulseEndCallback = onFinished
        pulseMode = true
        pulseDurationSec = (durationMs.coerceAtLeast(1_200L) / 1000f)
        pulseElapsedSec = 0f
        visibilityAlpha = max(visibilityAlpha, 0.02f)
        targetAlpha = 1f
        visibility = VISIBLE
        startLoop()
    }

    /** Shows continuous edge waves for the active Assistant session. */
    fun showContinuous() {
        pulseMode = false
        pulseEndCallback = null
        targetAlpha = 1f
        visibility = VISIBLE
        startLoop()
    }

    /** Smoothly dissolves edge waves out (e.g. when minimizing or dismissing) and stops animating. */
    fun hideSmooth(onHidden: (() -> Unit)? = null) {
        pulseMode = false
        targetAlpha = 0f
        pulseEndCallback = onHidden
        if (visibility != VISIBLE || visibilityAlpha <= 0.01f) {
            visibilityAlpha = 0f
            stopLoop()
            visibility = GONE
            val cb = pulseEndCallback
            pulseEndCallback = null
            cb?.invoke()
            return
        }
        startLoop()
    }

    fun hideImmediate() {
        pulseMode = false
        targetAlpha = 0f
        visibilityAlpha = 0f
        stopLoop()
        visibility = GONE
        pulseEndCallback = null
    }

    private fun startLoop() {
        if (!isAttachedToWindow) return
        if (!running) {
            running = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(choreographerCallback)
        }
    }

    private fun stopLoop() {
        if (running) {
            running = false
            Choreographer.getInstance().removeFrameCallback(choreographerCallback)
        }
        lastFrameNanos = 0L
    }

    private fun stepSimulation(dt: Float) {
        val animEnabled = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
        val speedFactor = if (animEnabled) (0.90f + 0.25f * motionScale) else 0f
        animTimeSec += dt * speedFactor

        smoothVoiceLevel += (rawVoiceLevel - smoothVoiceLevel) * minOf(1f, dt * 10f)
        val targetThink = if (thinkingActive) 1f else 0f
        smoothThinking += (targetThink - smoothThinking) * minOf(1f, dt * 5f)

        if (pulseMode) {
            pulseElapsedSec += dt
            val progress = (pulseElapsedSec / pulseDurationSec).coerceIn(0f, 1f)
            val fadeIn = (progress / 0.11f).coerceIn(0f, 1f)
            val fadeOut = ((1f - progress) / 0.24f).coerceIn(0f, 1f)
            visibilityAlpha = minOf(fadeIn, fadeOut)
            if (progress >= 1f) {
                finishAndHide()
            }
        } else {
            val rate = if (targetAlpha > visibilityAlpha) 3.4f else 4.2f
            if (targetAlpha > visibilityAlpha) {
                visibilityAlpha = minOf(targetAlpha, visibilityAlpha + dt * rate)
            } else {
                visibilityAlpha = max(targetAlpha, visibilityAlpha - dt * rate)
                if (visibilityAlpha <= 0.005f && targetAlpha <= 0f) {
                    finishAndHide()
                }
            }
        }
    }

    private fun finishAndHide() {
        visibilityAlpha = 0f
        pulseMode = false
        stopLoop()
        visibility = GONE
        val cb = pulseEndCallback
        pulseEndCallback = null
        cb?.invoke()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        cornerResolved = false
        if (visibility == VISIBLE && (pulseMode || targetAlpha > 0f)) {
            startLoop()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            stopLoop()
        } else if (this.visibility == VISIBLE && (pulseMode || targetAlpha > 0f)) {
            startLoop()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        cornerResolved = false
        onRefit?.invoke()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cornerResolved = false
        rebuildShaders(w, h)
    }

    private fun resolveCornerRadius() {
        cornerResolved = true
        var radius = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val insets = rootWindowInsets
            if (insets != null) {
                val positions = intArrayOf(
                    RoundedCorner.POSITION_TOP_LEFT,
                    RoundedCorner.POSITION_TOP_RIGHT,
                    RoundedCorner.POSITION_BOTTOM_LEFT,
                    RoundedCorner.POSITION_BOTTOM_RIGHT
                )
                for (position in positions) {
                    val corner = insets.getRoundedCorner(position)
                    if (corner != null) radius = max(radius, corner.radius.toFloat())
                }
            }
        }
        cornerRadiusPx = if (radius > 0f) radius else 34f * density
        rebuildEdgePath(width, height)
    }

    private fun rebuildEdgePath(w: Int, h: Int) {
        if (w <= 0 || h <= 0) {
            perimeter = 0f
            return
        }
        edgePath.reset()
        edgePath.addRoundRect(
            RectF(0f, 0f, w.toFloat(), h.toFloat()),
            cornerRadiusPx,
            cornerRadiusPx,
            Path.Direction.CW
        )
        edgeMeasure.setPath(edgePath, true)
        perimeter = edgeMeasure.length
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val hf = h.toFloat()
        val p = palette

        sweepShader = SweepGradient(wf * 0.5f, hf * 0.5f, p.sweepColors, null)

        val bottomColor = p.spectralColors[0]
        val leftColor = p.spectralColors[2]
        val rightColor = p.spectralColors[3]
        val topColor = p.spectralColors[1]

        val bottomDepth = max(hf * 0.16f, 110f * density)
        val sideDepth = max(wf * 0.14f, 44f * density)
        val topDepth = max(hf * 0.08f, 44f * density)

        bottomEdgeShader = LinearGradient(
            0f, hf, 0f, hf - bottomDepth,
            intArrayOf(
                ColorUtils.setAlphaComponent(bottomColor, 150),
                ColorUtils.setAlphaComponent(p.spectralColors[2], 68),
                ColorUtils.setAlphaComponent(p.spectralColors[2], 0)
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        topEdgeShader = LinearGradient(
            0f, 0f, 0f, topDepth,
            intArrayOf(
                ColorUtils.setAlphaComponent(topColor, 95),
                ColorUtils.setAlphaComponent(topColor, 28),
                ColorUtils.setAlphaComponent(topColor, 0)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        leftEdgeShader = LinearGradient(
            0f, 0f, sideDepth, 0f,
            intArrayOf(
                ColorUtils.setAlphaComponent(leftColor, 115),
                ColorUtils.setAlphaComponent(leftColor, 36),
                ColorUtils.setAlphaComponent(leftColor, 0)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        rightEdgeShader = LinearGradient(
            wf, 0f, wf - sideDepth, 0f,
            intArrayOf(
                ColorUtils.setAlphaComponent(rightColor, 115),
                ColorUtils.setAlphaComponent(rightColor, 36),
                ColorUtils.setAlphaComponent(rightColor, 0)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )

        for (i in 0 until CLOUD_COUNT) {
            val c = p.spectralColors[i % p.spectralColors.size]
            cloudShaders[i] = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(c, 165),
                    ColorUtils.setAlphaComponent(c, 78),
                    ColorUtils.setAlphaComponent(c, 22),
                    ColorUtils.setAlphaComponent(c, 0)
                ),
                floatArrayOf(0f, 0.36f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        rebuildEdgePath(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (visibilityAlpha <= 0.002f || width <= 0 || height <= 0) return
        if (!cornerResolved) resolveCornerRadius()

        val intensity = (1f + smoothVoiceLevel * 0.42f + smoothThinking * 0.25f).coerceIn(0.75f, 1.65f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated && !agslDisabled) {
            if (drawWithAgsl(canvas, intensity)) return
        }
        drawWithCanvasFallback(canvas, intensity)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawWithAgsl(canvas: Canvas, intensity: Float): Boolean {
        return try {
            val shader = (agslShader as? RuntimeShader) ?: RuntimeShader(AGSL_EDGE_FOG).also {
                agslShader = it
            }
            val w = width.toFloat()
            val h = height.toFloat()
            shader.setFloatUniform("uSize", w, h)
            shader.setFloatUniform("uCornerRadius", cornerRadiusPx)
            shader.setFloatUniform("uDensity", density)
            shader.setFloatUniform("uTime", animTimeSec)
            shader.setFloatUniform("uAlpha", visibilityAlpha.coerceIn(0f, 1f))
            shader.setFloatUniform("uIntensity", intensity)

            val cols = palette.spectralColors
            setColorUniform(shader, "uC0", cols[0])
            setColorUniform(shader, "uC1", cols[1])
            setColorUniform(shader, "uC2", cols[2])
            setColorUniform(shader, "uC3", cols[3])
            setColorUniform(shader, "uC4", cols[4])
            setColorUniform(shader, "uC5", cols[5])

            agslPaint.shader = shader
            canvas.drawRect(0f, 0f, w, h, agslPaint)
            true
        } catch (_: Throwable) {
            agslDisabled = true
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun setColorUniform(shader: RuntimeShader, name: String, color: Int) {
        shader.setFloatUniform(
            name,
            Color.red(color) / 255f,
            Color.green(color) / 255f,
            Color.blue(color) / 255f,
            1f
        )
    }

    private fun drawWithCanvasFallback(canvas: Canvas, intensity: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val vis = visibilityAlpha.coerceIn(0f, 1f)
        val twoPi = (2.0 * PI).toFloat()

        // 1. Soft edge fog curtains hugging all four sides (richest along the base)
        val edgeAlpha = (vis * 215f * intensity.coerceAtMost(1.25f)).toInt().coerceIn(0, 255)
        edgeGlowPaint.alpha = edgeAlpha
        bottomEdgeShader?.let { edgeGlowPaint.shader = it; canvas.drawRect(0f, h * 0.72f, w, h, edgeGlowPaint) }
        topEdgeShader?.let { edgeGlowPaint.shader = it; canvas.drawRect(0f, 0f, w, h * 0.18f, edgeGlowPaint) }
        leftEdgeShader?.let { edgeGlowPaint.shader = it; canvas.drawRect(0f, 0f, w * 0.25f, h, edgeGlowPaint) }
        rightEdgeShader?.let { edgeGlowPaint.shader = it; canvas.drawRect(w * 0.75f, 0f, w, h, edgeGlowPaint) }
        edgeGlowPaint.shader = null

        // 2. Drifting oblong mist clouds billowing gently along the screen perimeter
        if (perimeter > 0f) {
            val cloudAlpha = (vis * 195f).toInt().coerceIn(0, 255)
            mistPaint.alpha = cloudAlpha
            for (i in 0 until CLOUD_COUNT) {
                var frac = cloudBase[i] + cloudSpeed[i] * animTimeSec
                frac -= kotlin.math.floor(frac)
                if (!edgeMeasure.getPosTan(frac * perimeter, pos, tan)) continue

                val wave = 0.5f + 0.5f * sin(animTimeSec * 1.9f + cloudPhase[i])
                val isBottomRegion = pos[1] > h * 0.68f
                val depthPx = (if (isBottomRegion) 52f else 26f) * density * intensity * (0.75f + 0.55f * wave)
                val cx = pos[0] + (-tan[1]) * (depthPx * 0.32f)
                val cy = pos[1] + tan[0] * (depthPx * 0.32f)
                val rx = (if (isBottomRegion) 128f else 96f) * density * intensity
                val ry = depthPx * 1.35f
                val angleDeg = (atan2(tan[1].toDouble(), tan[0].toDouble()) * 180.0 / PI).toFloat()

                val shader = cloudShaders[i] ?: continue
                cloudMatrix.reset()
                cloudMatrix.postScale(rx, ry)
                cloudMatrix.postRotate(angleDeg)
                cloudMatrix.postTranslate(cx, cy)
                shader.setLocalMatrix(cloudMatrix)
                mistPaint.shader = shader
                canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(angleDeg)
                canvas.drawOval(-rx, -ry, rx, ry, mistPaint)
                canvas.restore()
            }
            mistPaint.shader = null
        }

        // 3. Feathered multi-color halo band hugging the physical rounded corners
        val sweep = sweepShader ?: return
        sweepMatrix.setRotate(animTimeSec * 58f, w * 0.5f, h * 0.5f)
        sweep.setLocalMatrix(sweepMatrix)
        bandPaint.shader = sweep
        val pulse = 1f + 0.14f * sin(animTimeSec * twoPi * 0.65f)
        val layers = 7
        for (i in 0 until layers) {
            val f = i / layers.toFloat()
            bandPaint.strokeWidth = (4f + i * 7.5f) * density * pulse * intensity
            bandPaint.alpha = (vis * 255f * (1f - f) * 0.32f).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(0f, 0f, w, h, cornerRadiusPx, cornerRadiusPx, bandPaint)
        }
        bandPaint.shader = null
    }

    companion object {
        private const val CLOUD_COUNT = 10

        private const val AGSL_EDGE_FOG = """
            uniform float2 uSize;
            uniform float uCornerRadius;
            uniform float uDensity;
            uniform float uTime;
            uniform float uAlpha;
            uniform float uIntensity;
            uniform half4 uC0;
            uniform half4 uC1;
            uniform half4 uC2;
            uniform half4 uC3;
            uniform half4 uC4;
            uniform half4 uC5;

            float sdRoundRect(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + r;
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
            }

            half4 paletteColor(float t) {
                float x = fract(t) * 6.0;
                float f = fract(x);
                float s = f * f * (3.0 - 2.0 * f);
                if (x < 1.0) return mix(uC0, uC1, half(s));
                if (x < 2.0) return mix(uC1, uC2, half(s));
                if (x < 3.0) return mix(uC2, uC3, half(s));
                if (x < 4.0) return mix(uC3, uC4, half(s));
                if (x < 5.0) return mix(uC4, uC5, half(s));
                return mix(uC5, uC0, half(s));
            }

            half4 main(float2 coord) {
                float2 halfSize = max(uSize * 0.5, float2(1.0));
                float2 p = coord - halfSize;
                float sd = sdRoundRect(p, halfSize, uCornerRadius);
                float d = max(-sd, 0.0);

                float maxReach = 148.0 * uDensity * uIntensity;
                if (d > maxReach) return half4(0.0);

                float2 uv = coord / max(uSize, float2(1.0));
                float ang = atan(p.y, p.x);

                float w1 = 0.5 + 0.5 * sin(ang * 3.0 + uTime * 2.15);
                float w2 = 0.5 + 0.5 * sin(ang * 5.0 - uTime * 1.65 + 1.3);
                float w3 = 0.5 + 0.5 * sin((uv.x * 4.5 + uv.y * 2.5) + uTime * 2.6);
                float wave = w1 * 0.45 + w2 * 0.35 + w3 * 0.20;

                float bottomBias = smoothstep(0.42, 1.0, uv.y);
                float cornerBias = smoothstep(0.35, 1.0, abs(uv.x - 0.5) * 2.0) * smoothstep(0.55, 1.0, uv.y);

                float fogDepth = ((14.0 + 22.0 * wave) + bottomBias * (24.0 + 28.0 * w1) + cornerBias * 18.0) * uDensity * uIntensity;
                float outerFog = exp(-d / max(fogDepth, 1.0)) * smoothstep(fogDepth * 2.6, 0.0, d);
                float mistWave = exp(-d / max(fogDepth * 0.52, 1.0)) * (0.55 + 0.45 * w2);
                float bezelGlow = exp(-d / max(3.6 * uDensity, 1.0)) * (0.65 + 0.35 * w1);

                float colorPhase = (ang / 6.2831853) + uTime * 0.14 + 0.10 * sin(ang * 2.0 - uTime * 1.35) + 0.06 * uv.x;
                half3 col = paletteColor(colorPhase).rgb;
                half3 rimTint = mix(col, half3(1.0), half(0.35));

                float totalGlow = clamp(outerFog * 0.58 + mistWave * 0.40 + bezelGlow * 0.56, 0.0, 1.0);
                float alphaVal = totalGlow * uAlpha;
                half3 surfaceCol = mix(col, rimTint, half(clamp(bezelGlow * 0.55, 0.0, 1.0)));

                return half4(surfaceCol * half(alphaVal), half(alphaVal));
            }
        """
    }
}
