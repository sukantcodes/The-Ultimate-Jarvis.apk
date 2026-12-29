package com.jarvis.assistant.ui.kyraa

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The backdrop of the Jarvis/Kyraa switch. Colour floods out from the centre in the new persona's palette while shock-wave
 * rings roll outward and a burst of particles flies: hearts and petals that drift up for Kyraa, sparks and data squares that
 * shoot outward for Jarvis. It draws one frame for a progress value from 0 to 1; the overlay drives that value.
 */
class PersonaTransitionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private class Look(val old: Int, val mid: Int, val deep: Int, val c1: Int, val c2: Int, val c3: Int)

    private val kyraaLook = Look(0xFF140819.toInt(), 0xFF4A1560.toInt(), 0xFF1C0A27.toInt(), 0xFFFF5FA2.toInt(), 0xFFFFB48A.toInt(), 0xFFB38CFF.toInt())
    private val jarvisLook = Look(0xFF040C18.toInt(), 0xFF0D3556.toInt(), 0xFF050E1B.toInt(), 0xFF35D6FF.toInt(), 0xFF7C9CFF.toInt(), 0xFF5CF2C8.toInt())
    private val ultronLook = Look(0xFF080604.toInt(), 0xFF3A2000.toInt(), 0xFF0D0803.toInt(), 0xFFFFB000.toInt(), 0xFFFF3D00.toInt(), 0xFFFF6D00.toInt())

    private var from = jarvisLook
    private var to = kyraaLook
    private var toKyraa = true
    private var toUltron = false
    private var progress = 0f

    private class Particle(val angle: Float, val speed: Float, val size: Float, val delay: Float, val sway: Float, val colorIndex: Int, val shape: Int, val spin: Float)

    private var particles: List<Particle> = emptyList()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heart = Path()
    private val petal = Path()
    private val triPath = Path()
    private val shaderMatrix = android.graphics.Matrix()
    private var revealShader: RadialGradient? = null
    private var glowShader: RadialGradient? = null
    private var cachedW = 0f
    private var cachedH = 0f
    private var cachedToMid = 0
    private var cachedToC1 = 0

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** Sets which way the switch goes and prepares a fresh burst. */
    fun prepare(toKyraa: Boolean) {
        this.toKyraa = toKyraa
        this.toUltron = false
        to = if (toKyraa) kyraaLook else jarvisLook
        from = if (toKyraa) jarvisLook else kyraaLook
        cachedW = 0f
        val rnd = Random(System.nanoTime())
        particles = List(if (toKyraa) 36 else 42) {
            Particle(
                angle = rnd.nextFloat() * 2f * PI.toFloat(),
                speed = 0.35f + rnd.nextFloat() * 0.75f,
                size = 0.6f + rnd.nextFloat() * 1.1f,
                delay = rnd.nextFloat() * 0.22f,
                sway = rnd.nextFloat() * 2f * PI.toFloat(),
                colorIndex = rnd.nextInt(3),
                shape = rnd.nextInt(3),
                spin = (rnd.nextFloat() - 0.5f) * 540f
            )
        }
        progress = 0f
        invalidate()
    }

    fun preparePersona(from: com.jarvis.assistant.persona.PersonaMode.Persona, toP: com.jarvis.assistant.persona.PersonaMode.Persona) {
        toUltron = toP == com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON
        toKyraa = toP == com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA
        fun look(p: com.jarvis.assistant.persona.PersonaMode.Persona) = when (p) {
            com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA -> kyraaLook
            com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON -> ultronLook
            com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS -> jarvisLook
            else -> {
                val pal = com.jarvis.assistant.identity.AIIdentityRegistry.palette(p.toIdentityId())
                Look(
                    old = pal.background,
                    mid = pal.surface,
                    deep = pal.cardBg,
                    c1 = pal.primary,
                    c2 = pal.secondary,
                    c3 = pal.accent
                )
            }
        }
        to = look(toP)
        this.from = look(from)
        cachedW = 0f
        val rnd = Random(System.nanoTime())
        particles = List(if (toP == com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA) 36 else if (toP == com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON) 46 else 42) {
            Particle(
                angle = rnd.nextFloat() * 2f * PI.toFloat(),
                speed = 0.35f + rnd.nextFloat() * 0.9f,
                size = 0.6f + rnd.nextFloat() * (if (toUltron) 1.3f else 1.1f),
                delay = rnd.nextFloat() * 0.22f,
                sway = rnd.nextFloat() * 2f * PI.toFloat(),
                colorIndex = rnd.nextInt(3),
                shape = rnd.nextInt(3),
                spin = (rnd.nextFloat() - 0.5f) * (if (toUltron) 720f else 540f)
            )
        }
        progress = 0f
        invalidate()
    }

    fun render(p: Float) {
        progress = p.coerceIn(0f, 1f)
        invalidate()
    }

    private fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }

    private fun colorOf(look: Look, i: Int) = when (i) { 0 -> look.c1; 1 -> look.c2; else -> look.c3 }

    private fun withAlpha(c: Int, a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    private fun ensureShaders(w: Float, h: Float, cx: Float, cy: Float, maxR: Float) {
        if (cachedW == w && cachedH == h && cachedToMid == to.mid && cachedToC1 == to.c1 && revealShader != null && glowShader != null) return
        cachedW = w; cachedH = h; cachedToMid = to.mid; cachedToC1 = to.c1
        revealShader = RadialGradient(
            cx, cy, max(1f, maxR),
            intArrayOf(to.mid, to.mid, to.deep, to.deep),
            floatArrayOf(0f, 0.35f, 0.8f, 1f),
            Shader.TileMode.CLAMP
        )
        val gr = max(1f, min(w, h) * 0.55f)
        glowShader = RadialGradient(
            cx, cy, gr,
            intArrayOf(withAlpha(to.c1, 0.55f), withAlpha(to.c3, 0.2f), Color.TRANSPARENT),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h * 0.42f
        val maxR = hypot(w, h)
        val density = resources.displayMetrics.density
        ensureShaders(w, h, cx, cy, maxR)

        // the old persona's colour, then the new one flooding out from the centre (cached shader + matrix scale)
        canvas.drawColor(from.old)
        val reveal = easeOut(progress / 0.5f)
        if (reveal > 0f) {
            val s = reveal.coerceAtLeast(0.01f)
            shaderMatrix.setScale(s, s, cx, cy)
            revealShader?.setLocalMatrix(shaderMatrix)
            fill.shader = revealShader
            fill.alpha = 255
            canvas.drawCircle(cx, cy, max(1f, maxR * reveal), fill)
            fill.shader = null
        }

        // soft glow behind the logo (cached shader modulated by paint alpha)
        val glow = sin(PI.toFloat() * ((progress - 0.1f) / 0.8f).coerceIn(0f, 1f))
        if (glow > 0f) {
            val gr = min(w, h) * 0.55f
            fill.shader = glowShader
            fill.alpha = (glow * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, gr, fill)
            fill.shader = null
            fill.alpha = 255
        }

        // shock-wave rings
        for (i in 0 until 3) {
            val t = ((progress - 0.06f - i * 0.07f) / 0.5f)
            if (t <= 0f || t >= 1f) continue
            ring.strokeWidth = (3.5f - i) * density
            ring.color = withAlpha(colorOf(to, i), (1f - t) * 0.85f)
            canvas.drawCircle(cx, cy, maxR * 0.6f * easeOut(t), ring)
        }

        // particles (zero per-frame allocations)
        val unit = min(w, h) / 360f
        for (pt in particles) {
            val t = ((progress - 0.12f - pt.delay) / 0.78f)
            if (t <= 0f || t >= 1f) continue
            val e = easeOut(t)
            val dist = pt.speed * min(w, h) * 0.75f * e
            var x = cx + cos(pt.angle) * dist
            var y = cy + sin(pt.angle) * dist
            if (toKyraa) {
                y -= t * t * h * 0.22f
                x += sin(pt.sway + t * 6f) * 14f * unit
            }
            val alpha = sin(PI.toFloat() * t).coerceIn(0f, 1f)
            val col = withAlpha(colorOf(to, pt.colorIndex), alpha * 0.95f)
            val size = pt.size * 9f * unit
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(pt.spin * t)
            dot.color = col
            if (toKyraa) {
                if (pt.shape == 0) drawHeart(canvas, size) else drawPetal(canvas, size)
            } else if (toUltron) {
                if (pt.shape == 0) {
                    triPath.reset()
                    triPath.moveTo(0f, -size * 0.9f)
                    triPath.lineTo(size * 0.7f, size * 0.6f)
                    triPath.lineTo(-size * 0.7f, size * 0.6f)
                    triPath.close()
                    canvas.drawPath(triPath, dot)
                } else if (pt.shape == 1) canvas.drawRect(-size * 1.6f, -size * 0.14f, size * 1.6f, size * 0.14f, dot)
                else canvas.drawRect(-size * 0.5f, -size * 0.5f, size * 0.5f, size * 0.5f, dot)
            } else {
                if (pt.shape == 0) canvas.drawRect(-size * 0.5f, -size * 0.5f, size * 0.5f, size * 0.5f, dot)
                else if (pt.shape == 1) canvas.drawRect(-size * 1.6f, -size * 0.14f, size * 1.6f, size * 0.14f, dot)
                else canvas.drawCircle(0f, 0f, size * 0.32f, dot)
            }
            canvas.restore()
        }
    }

    private fun drawHeart(canvas: Canvas, size: Float) {
        heart.reset()
        val h = size * 0.5f
        heart.moveTo(0f, h * 0.9f)
        heart.cubicTo(-h * 1.6f, -h * 0.2f, -h * 0.7f, -h * 1.2f, 0f, -h * 0.4f)
        heart.cubicTo(h * 0.7f, -h * 1.2f, h * 1.6f, -h * 0.2f, 0f, h * 0.9f)
        heart.close()
        canvas.drawPath(heart, dot)
    }

    private fun drawPetal(canvas: Canvas, size: Float) {
        petal.reset()
        val s = size * 0.6f
        petal.moveTo(0f, -s)
        petal.cubicTo(s * 0.7f, -s * 0.4f, s * 0.7f, s * 0.4f, 0f, s)
        petal.cubicTo(-s * 0.7f, s * 0.4f, -s * 0.7f, -s * 0.4f, 0f, -s)
        petal.close()
        canvas.drawPath(petal, dot)
    }
}
