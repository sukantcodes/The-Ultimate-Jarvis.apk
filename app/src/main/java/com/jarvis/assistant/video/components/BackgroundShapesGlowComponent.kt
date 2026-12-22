package com.jarvis.assistant.video.components

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Palette-disciplined ambient background shapes & subtle glow halos animated smoothly in 3D space.
 * Never introduces off-palette rainbow colors; uses strictly the selected template's accent/text colors.
 */
class BackgroundShapesGlowComponent(
    override val id: String,
    private val accentColor: Int,
    private val secondaryTintColor: Int,
    private val startMs: Long = 0L,
    private val endMs: Long,
    private val intensity: Float = 0.22f,
    private val showSubtleGridRing: Boolean = true
) : VideoComponent {

    private val transform = Canvas3DTransform()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        val env = TextLayoutHelper.fadeEnvelope(
            timeMs = frame.timeMs.toDouble(),
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = MotionSpec.COMPONENT_ENTER_MAX_MS,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (env <= 0.001f) return

        val sec = frame.timeMs / 1000.0
        val effectiveAlpha = (intensity * env).coerceIn(0f, 0.45f)

        // Primary ambient orb drifting softly behind the composition
        val orb1X = frame.width * (0.28f + 0.06f * sin(sec * 0.55).toFloat())
        val orb1Y = frame.height * (0.26f + 0.04f * cos(sec * 0.42).toFloat())
        val orb1Radius = frame.width * 0.62f
        drawRadialOrb(canvas, orb1X, orb1Y, orb1Radius, accentColor, effectiveAlpha)

        // Counter-balanced lower accent glow
        val orb2X = frame.width * (0.74f - 0.05f * cos(sec * 0.48).toFloat())
        val orb2Y = frame.height * (0.78f - 0.04f * sin(sec * 0.37).toFloat())
        val orb2Radius = frame.width * 0.55f
        drawRadialOrb(canvas, orb2X, orb2Y, orb2Radius, secondaryTintColor, effectiveAlpha * 0.72f)

        if (showSubtleGridRing) {
            val ringRadius = frame.width * 0.46f
            val rx = 24f + 6f * sin(sec * 0.5).toFloat()
            val ry = -16f + 8f * cos(sec * 0.35).toFloat()
            val rz = (sec * 6.0 % 360.0).toFloat()
            ringPaint.color = MotionColorMath.withAlpha(accentColor, env * 0.12f)
            transform.withTransform(
                canvas = canvas,
                anchorX = frame.width * 0.5f,
                anchorY = frame.height * 0.5f,
                state = Transform3DState(
                    rotationXDeg = rx,
                    rotationYDeg = ry,
                    rotationZDeg = rz,
                    opacity = env
                ),
                cameraRigState = cameraState
            ) {
                canvas.drawCircle(frame.width * 0.5f, frame.height * 0.5f, ringRadius, ringPaint)
            }
        }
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
        val edgeColor = MotionColorMath.withAlpha(color, 0f)
        glowPaint.shader = RadialGradient(
            cx,
            cy,
            radius.coerceAtLeast(1f),
            centerColor,
            edgeColor,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, glowPaint)
        glowPaint.shader = null
    }
}
