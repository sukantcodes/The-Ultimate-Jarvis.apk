package com.jarvis.assistant.ui.call.lipsync

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.chat.ChatThemeColors

/**
 * Full-card 60fps speaking mouth overlay locked 1:1 onto the Jolly pet's real face/mouth.
 *
 * Key architectural upgrades fixing the "belly mouth" & "double mouth" bugs:
 * - Sized identically to [JollyPetView] so normalized `(0..1)` coordinates from [PetFaceTracker]
 *   map 1:1 with zero offset drift across 448x768 CALL_IDLE and 480x480 WORKING/MAKING clips.
 * - Paints a soft feathered face-skin radial mask directly over the video's static drawn-in smile
 *   using the **dynamically sampled cream face pixel color** (zero static hex codes!).
 * - Renders a matching illustration-style curved smile when closed/MBP and a cute dark cavity
 *   with upper teeth (`fv`/`sz`/`ee`) and lower tongue (`aa`/`th`/`rl`) when open & speaking.
 * - Zero per-frame heap allocations in [onDraw] (caches `RadialGradient` until anchor/skin changes).
 */
class MouthOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var open = Viseme.SILENCE.open
    private var mouthWidth = Viseme.SILENCE.width
    private var round = Viseme.SILENCE.round
    private var teeth = 0f
    private var tongue = 0f
    private var activeAlpha = 0f

    private var anchor = PetFaceTrackerMath.CALL_IDLE_DEFAULT
    private var fallbackSkinColor = 0
    private var cavityColor = 0
    private var rimColor = 0
    private var teethColor = 0
    private var tongueColor = 0

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val smilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val teethPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tonguePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val mouthPath = Path()
    private val detailRect = RectF()
    private val density = resources.displayMetrics.density

    private var cachedMaskColor = 0
    private var cachedMaskRadius = -1f
    private var cachedMaskShader: RadialGradient? = null

    init {
        refreshTheme()
    }

    fun refreshTheme() {
        val textPrimary = ChatThemeColors.textPrimary(context)
        val accent = ChatThemeColors.accent(context)
        val error = ChatThemeColors.error(context)
        val isLight = ChatThemeColors.isLight(context)
        val bg = ChatThemeColors.opaqueThemeBase(context)

        // Zero static hex colors: every tone derives cleanly from theme + sampled live face pixel color.
        fallbackSkinColor = if (isLight) {
            ColorUtils.blendARGB(bg, textPrimary, 0.06f)
        } else {
            ColorUtils.blendARGB(textPrimary, error, 0.10f)
        }
        cavityColor = ColorUtils.blendARGB(
            if (isLight) textPrimary else bg,
            error,
            0.22f
        )
        rimColor = ColorUtils.blendARGB(
            if (isLight) textPrimary else bg,
            accent,
            0.12f
        )
        teethColor = if (isLight) {
            ColorUtils.blendARGB(bg, accent, 0.04f)
        } else {
            ColorUtils.blendARGB(textPrimary, accent, 0.05f)
        }
        tongueColor = ColorUtils.blendARGB(error, teethColor, 0.32f)

        cachedMaskShader = null
        invalidate()
    }

    fun setFaceAnchor(next: MouthAnchor) {
        anchor = next
        invalidate()
    }

    fun setMouth(
        open: Float,
        width: Float,
        round: Float,
        teeth: Float = 0f,
        tongue: Float = 0f
    ) {
        this.open = open.coerceIn(0f, 1f)
        this.mouthWidth = width.coerceIn(0f, 1f)
        this.round = round.coerceIn(0f, 1f)
        this.teeth = teeth.coerceIn(0f, 1f)
        this.tongue = tongue.coerceIn(0f, 1f)
        invalidate()
    }

    fun setActiveAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(0f, 1f)
        if (clamped == activeAlpha) return
        activeAlpha = clamped
        visibility = if (clamped <= 0.01f) INVISIBLE else VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (activeAlpha <= 0.01f || width <= 0 || height <= 0) return

        val cx = anchor.centerXNorm * width
        val cy = anchor.centerYNorm * height
        val eyeDistPx = (anchor.eyeDistanceNorm * width).coerceAtLeast(18f * density)

        // Expressive proportions locked directly to the pet's real eye spacing so every syllable reads clearly.
        val baseW = eyeDistPx * 0.30f
        val baseH = eyeDistPx * 0.35f
        val w = baseW * (0.48f + 0.52f * mouthWidth) * (1f - 0.42f * round)
        val h = baseH * open

        val maskColor = if (anchor.skinColorArgb != 0) anchor.skinColorArgb else fallbackSkinColor
        val maskRx = (eyeDistPx * 0.44f).coerceAtLeast(11f * density)

        val save = canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(anchor.tiltDeg)

        // 1. Seamless feathered skin patch masking the video's static black smile (prevents double-mouth!).
        val shader = ensureMaskShader(maskColor, maskRx)
        maskPaint.shader = shader
        maskPaint.alpha = (activeAlpha * 255f).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.scale(1f, 0.72f)
        canvas.drawCircle(0f, 0f, maskRx, maskPaint)
        canvas.restore()

        // 2. Draw native illustration-style closed smile when silent/MBP, or expressive cavity when speaking!
        if (open < 0.11f) {
            val smileW = baseW * (0.72f + 0.22f * mouthWidth)
            val curveDrop = baseH * (0.28f - 0.18f * round).coerceAtLeast(0.06f)
            mouthPath.reset()
            mouthPath.moveTo(-smileW, -curveDrop * 0.22f)
            mouthPath.quadTo(0f, curveDrop * 1.15f, smileW, -curveDrop * 0.22f)

            smilePaint.color = rimColor
            smilePaint.strokeWidth = (eyeDistPx * 0.055f).coerceIn(1.8f * density, 3.6f * density)
            smilePaint.alpha = (activeAlpha * 235f).toInt().coerceIn(0, 255)
            canvas.drawPath(mouthPath, smilePaint)
        } else {
            val topLift = h * 0.38f
            val bottomDrop = h * 1.15f
            mouthPath.reset()
            mouthPath.moveTo(-w, -topLift * 0.2f)
            mouthPath.quadTo(0f, bottomDrop, w, -topLift * 0.2f)
            mouthPath.quadTo(0f, -topLift, -w, -topLift * 0.2f)
            mouthPath.close()

            mouthPaint.color = cavityColor
            mouthPaint.alpha = (activeAlpha * 242f).toInt().coerceIn(0, 255)
            canvas.drawPath(mouthPath, mouthPaint)

            // Inner clipped tongue & subtle upper teeth for clear readable words.
            val clipSave = canvas.save()
            canvas.clipPath(mouthPath)
            if (tongue > 0.20f || open > 0.45f) {
                val tAlpha = maxOf(tongue, ((open - 0.42f) / 0.58f).coerceIn(0f, 0.85f))
                tonguePaint.color = tongueColor
                tonguePaint.alpha = (activeAlpha * tAlpha * 225f).toInt().coerceIn(0, 255)
                detailRect.set(-w * 0.58f, h * 0.18f, w * 0.58f, bottomDrop * 1.15f)
                canvas.drawOval(detailRect, tonguePaint)
            }
            if (teeth > 0.22f) {
                teethPaint.color = teethColor
                teethPaint.alpha = (activeAlpha * teeth * 230f).toInt().coerceIn(0, 255)
                detailRect.set(-w * 0.72f, -topLift * 0.9f, w * 0.72f, h * 0.08f)
                canvas.drawRoundRect(detailRect, 2.5f * density, 2.5f * density, teethPaint)
            }
            canvas.restoreToCount(clipSave)

            rimPaint.color = rimColor
            rimPaint.strokeWidth = (eyeDistPx * 0.042f).coerceIn(1.3f * density, 2.8f * density)
            rimPaint.alpha = (activeAlpha * 215f).toInt().coerceIn(0, 255)
            canvas.drawPath(mouthPath, rimPaint)
        }

        canvas.restoreToCount(save)
    }

    private fun ensureMaskShader(color: Int, radius: Float): RadialGradient {
        val existing = cachedMaskShader
        if (existing != null && cachedMaskColor == color && kotlin.math.abs(cachedMaskRadius - radius) < 1.5f) {
            return existing
        }
        val solid = ColorUtils.setAlphaComponent(color, 248)
        val mid = ColorUtils.setAlphaComponent(color, 210)
        val clear = ColorUtils.setAlphaComponent(color, 0)
        val created = RadialGradient(
            0f, 0f, radius,
            intArrayOf(solid, mid, clear),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedMaskShader = created
        cachedMaskColor = color
        cachedMaskRadius = radius
        return created
    }
}
