package com.jarvis.assistant.ui.kyraa

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Kyraa's logo: a glowing lotus of eight petals around a glass disc with a "K", a slowly turning ring and four sparkles
 * orbiting it. It breathes gently. The same view draws the Jarvis mark in cool colours for the "back to Jarvis" animation.
 * The animation only runs while the view is on screen.
 */
class KyraaLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private class Palette(val letter: String, val a: Int, val b: Int, val c: Int, val deep: Int, val jagged: Boolean = false)

    private val kyraaPalette = Palette("K", 0xFFFF5FA2.toInt(), 0xFFFFB48A.toInt(), 0xFFB38CFF.toInt(), 0xFF2A0F33.toInt())
    private val jarvisPalette = Palette("J", 0xFF35D6FF.toInt(), 0xFF7C9CFF.toInt(), 0xFF5CF2C8.toInt(), 0xFF07162B.toInt())
    private val ultronPalette = Palette("U", 0xFFFFB000.toInt(), 0xFFFF3D00.toInt(), 0xFFFF6D00.toInt(), 0xFF140A00.toInt(), jagged = true)
    private var palette = kyraaPalette

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val petalPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE }
    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heartPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val petal = Path()
    private val shard = Path()
    private val spark = Path()
    private val heart = Path()
    private val arc = RectF()
    private var petalShaderEven: Shader? = null
    private var petalShaderOdd: Shader? = null
    private var ringShader: Shader? = null

    private var phase = 0f
    private var externalDriven = false
    private var animator: ValueAnimator? = null

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** When true, an enclosing overlay drives [setPhase] from its single ValueAnimator. */
    fun setExternalPhaseDriven(enabled: Boolean) {
        externalDriven = enabled
        if (enabled) {
            animator?.cancel()
            animator = null
        } else if (isAttachedToWindow && visibility == VISIBLE) {
            startAnimation()
        }
    }

    fun setPhase(p: Float) {
        phase = p
        invalidate()
    }

    /** Draws the Kyraa mark ([kyraa] true) or the Jarvis mark. */
    fun setKyraa(kyraa: Boolean) {
        palette = if (kyraa) kyraaPalette else jarvisPalette
        rebuild()
        invalidate()
    }

    /** Draws a monogram mark for any of the ten AI identities. */
    fun setPersona(persona: com.jarvis.assistant.persona.PersonaMode.Persona) {
        palette = when (persona) {
            com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA -> kyraaPalette
            com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON -> ultronPalette
            com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS -> jarvisPalette
            else -> {
                val p = com.jarvis.assistant.identity.AIIdentityRegistry.palette(persona.toIdentityId())
                Palette(
                    letter = persona.display.first().toString(),
                    a = p.primary,
                    b = p.secondary,
                    c = p.accent,
                    deep = p.background,
                    jagged = persona == com.jarvis.assistant.persona.PersonaMode.Persona.ARES ||
                        persona == com.jarvis.assistant.persona.PersonaMode.Persona.VENOM
                )
            }
        }
        rebuild()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun rebuild() {
        val r = min(width, height) / 2f
        if (r <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        glowPaint.shader = RadialGradient(cx, cy, r, intArrayOf(withAlpha(palette.a, 0.55f), withAlpha(palette.c, 0.18f), Color.TRANSPARENT), floatArrayOf(0.25f, 0.65f, 1f), Shader.TileMode.CLAMP)
        discPaint.shader = LinearGradient(cx - r * 0.5f, cy - r * 0.5f, cx + r * 0.5f, cy + r * 0.55f,
            intArrayOf(blend(palette.deep, palette.a, 0.55f), blend(palette.deep, palette.c, 0.25f), palette.deep), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        petalShaderEven = LinearGradient(0f, -r * 0.3f, 0f, -r * 0.9f, withAlpha(palette.a, 0.12f), withAlpha(palette.b, 0.80f), Shader.TileMode.CLAMP)
        petalShaderOdd = LinearGradient(0f, -r * 0.3f, 0f, -r * 0.9f, withAlpha(palette.a, 0.20f), withAlpha(palette.c, 0.80f), Shader.TileMode.CLAMP)
        ringShader = SweepGradient(cx, cy, intArrayOf(palette.a, palette.b, palette.c, palette.a), null)
        ringPaint.shader = ringShader
        ringPaint.strokeWidth = r * 0.028f
        shinePaint.strokeWidth = r * 0.03f
        letterPaint.typeface = JarvisFonts.displayBold
        letterPaint.textSize = r * 0.62f
        petal.reset()
        petal.moveTo(0f, -r * 0.30f)
        petal.cubicTo(r * 0.20f, -r * 0.52f, r * 0.17f, -r * 0.80f, 0f, -r * 0.90f)
        petal.cubicTo(-r * 0.17f, -r * 0.80f, -r * 0.20f, -r * 0.52f, 0f, -r * 0.30f)
        petal.close()
        shard.reset()
        shard.moveTo(0f, -r * 0.30f)
        shard.lineTo(r * 0.16f, -r * 0.62f)
        shard.lineTo(r * 0.05f, -r * 0.78f)
        shard.lineTo(r * 0.20f, -r * 0.92f)
        shard.lineTo(-r * 0.05f, -r * 0.88f)
        shard.lineTo(-r * 0.18f, -r * 0.60f)
        shard.close()
        spark.reset()
        val s = r * 0.075f
        spark.moveTo(0f, -s * 2f); spark.quadTo(s * 0.25f, -s * 0.25f, s * 2f, 0f)
        spark.quadTo(s * 0.25f, s * 0.25f, 0f, s * 2f); spark.quadTo(-s * 0.25f, s * 0.25f, -s * 2f, 0f)
        spark.quadTo(-s * 0.25f, -s * 0.25f, 0f, -s * 2f); spark.close()
        heart.reset()
        val h = r * 0.05f
        heart.moveTo(0f, h * 0.9f)
        heart.cubicTo(-h * 1.6f, -h * 0.2f, -h * 0.7f, -h * 1.2f, 0f, -h * 0.4f)
        heart.cubicTo(h * 0.7f, -h * 1.2f, h * 1.6f, -h * 0.2f, 0f, h * 0.9f)
        heart.close()
    }

    override fun onDraw(canvas: Canvas) {
        val r = min(width, height) / 2f
        if (r <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val breathe = 1f + 0.025f * sin(phase * 2f * PI.toFloat() * 3f)

        canvas.save()
        canvas.scale(breathe, breathe, cx, cy)

        // soft glow
        canvas.drawCircle(cx, cy, r, glowPaint)

        // petals or jagged iron shards, slowly turning (zero per-frame allocations)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(phase * 360f * 0.25f)
        val drawPath = if (palette.jagged) shard else petal
        for (i in 0 until 8) {
            petalPaint.shader = if (i % 2 == 0) petalShaderEven else petalShaderOdd
            canvas.save()
            canvas.rotate(i * 45f)
            canvas.drawPath(drawPath, petalPaint)
            canvas.restore()
        }
        canvas.restore()

        // turning ring (cached SweepGradient)
        canvas.save()
        canvas.rotate(-phase * 360f, cx, cy)
        canvas.drawCircle(cx, cy, r * 0.62f, ringPaint)
        canvas.restore()

        // glass disc
        canvas.drawCircle(cx, cy, r * 0.5f, discPaint)
        shinePaint.color = withAlpha(Color.WHITE, 0.55f)
        arc.set(cx - r * 0.44f, cy - r * 0.44f, cx + r * 0.44f, cy + r * 0.44f)
        canvas.drawArc(arc, 200f, 70f, false, shinePaint)
        shinePaint.color = withAlpha(Color.WHITE, 0.18f)
        canvas.drawArc(arc, 20f, 50f, false, shinePaint)

        // crisp hardware-friendly monogram letter (no software shadow blur)
        val baseline = cy - (letterPaint.descent() + letterPaint.ascent()) / 2f
        canvas.drawText(palette.letter, cx, baseline, letterPaint)

        // orbiting sparkles
        for (i in 0 until 4) {
            val ang = (phase * 2f * PI.toFloat()) + i * (PI.toFloat() / 2f)
            val orbit = r * (0.80f + 0.07f * sin(phase * 2f * PI.toFloat() * 2f + i))
            val sx = cx + cos(ang) * orbit
            val sy = cy + sin(ang) * orbit
            sparklePaint.color = withAlpha(if (i % 2 == 0) Color.WHITE else palette.b, 0.55f + 0.4f * ((sin(phase * 2f * PI.toFloat() * 4f + i * 1.7f) + 1f) / 2f))
            canvas.save()
            canvas.translate(sx, sy)
            canvas.rotate(phase * 360f)
            canvas.drawPath(spark, sparklePaint)
            canvas.restore()
        }

        // Jagged personas (Ultron/Ares/Venom) wear a reactor diamond shard — never a heart.
        heartPaint.color = withAlpha(palette.b, 0.95f)
        canvas.save()
        canvas.translate(cx + r * 0.30f, cy - r * 0.50f)
        if (palette.jagged) {
            canvas.rotate(45f)
            val s2 = r * 0.09f
            canvas.drawRect(-s2, -s2, s2, s2, heartPaint)
        } else {
            canvas.rotate(14f)
            canvas.drawPath(heart, heartPaint)
        }
        canvas.restore()

        canvas.restore()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!externalDriven) startAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && !externalDriven) startAnimation() else { animator?.cancel(); animator = null }
    }

    private fun startAnimation() {
        if (externalDriven || animator != null || !isAttachedToWindow) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 12_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun withAlpha(color: Int, a: Float): Int =
        Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )
}
