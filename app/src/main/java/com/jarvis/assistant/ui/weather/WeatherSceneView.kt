package com.jarvis.assistant.ui.weather

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.jarvis.assistant.util.Sky
import kotlin.math.*
import kotlin.random.Random

/**
 * Premium animated sky. Every weather condition has its own scene, drawn live on a canvas:
 * sun with rays and lens flare, moon with its real phase, twinkling stars and shooting stars,
 * parallax clouds, layered rain with ripples, storms with lightning, snowfall, drifting fog.
 * Colours follow dawn / day / dusk / night and cross-fade when the weather changes.
 */
class WeatherSceneView(ctx: Context) : View(ctx) {
    enum class Phase { DAWN, DAY, DUSK, NIGHT }

    var animationsEnabled: Boolean = true
        set(v) { field = v; invalidate() }

    private var sky = Sky.CLEAR
    private var phase = Phase.DAY
    private var moonPhase = 0.5
    private var hot = false
    private val rnd = Random(11)
    private var time = 0f
    private var last = 0L
    private var scrollPx = 0f
    private var running = true

    // ------------------------------------------------------------------ palette
    private val eval = ArgbEvaluator()
    private var cur = intArrayOf(0xFF0F172A.toInt(), 0xFF16213A.toInt(), 0xFF1E2B4A.toInt())
    private var fromPal = cur.copyOf()
    private var toPal = cur.copyOf()
    private var fadeAnim: ValueAnimator? = null
    private val skyPaint = Paint()

    private fun pal(a: Long, b: Long, c: Long) = intArrayOf(a.toInt(), b.toInt(), c.toInt())
    private fun mix(a: IntArray, b: IntArray, f: Float) = IntArray(3) { eval.evaluate(f, a[it], b[it]) as Int }

    private fun palette(s: Sky, ph: Phase): IntArray {
        val day = when (s) {
            Sky.CLEAR -> pal(0xFF1565C0, 0xFF3F9BEA, 0xFF9BD0F7)
            Sky.PARTLY -> pal(0xFF2F6DB5, 0xFF5B9BD5, 0xFFA6C8E8)
            Sky.CLOUDY -> pal(0xFF56657A, 0xFF7B8CA3, 0xFFA9B6C6)
            Sky.RAIN -> pal(0xFF2B3A4F, 0xFF3F5470, 0xFF5E7390)
            Sky.DRIZZLE -> pal(0xFF39506B, 0xFF5A7490, 0xFF8197AD)
            Sky.STORM -> pal(0xFF141B2B, 0xFF273247, 0xFF3D4A60)
            Sky.SNOW -> pal(0xFF6C819B, 0xFF9DB1C7, 0xFFD0DCE9)
            Sky.FOG -> pal(0xFF70808F, 0xFF9AA7B3, 0xFFC3CCD4)
        }
        return when (ph) {
            Phase.DAY -> day
            Phase.DAWN -> mix(day, pal(0xFF40407F, 0xFFE58AA5, 0xFFFFD08A), if (s == Sky.CLEAR || s == Sky.PARTLY) 0.85f else 0.35f)
            Phase.DUSK -> mix(day, pal(0xFF2D2A6B, 0xFFD2566F, 0xFFFF9A5A), if (s == Sky.CLEAR || s == Sky.PARTLY) 0.85f else 0.35f)
            Phase.NIGHT -> when (s) {
                Sky.CLEAR -> pal(0xFF02040F, 0xFF0B1B45, 0xFF1D3A7A)
                Sky.PARTLY -> pal(0xFF050A1A, 0xFF14254F, 0xFF2A416E)
                Sky.CLOUDY -> pal(0xFF0B111D, 0xFF182235, 0xFF2A364B)
                Sky.RAIN -> pal(0xFF060A12, 0xFF111B2B, 0xFF22324A)
                Sky.DRIZZLE -> pal(0xFF080D17, 0xFF162234, 0xFF2A3B54)
                Sky.STORM -> pal(0xFF030509, 0xFF0C121D, 0xFF1B2636)
                Sky.SNOW -> pal(0xFF121B2A, 0xFF2A3A52, 0xFF51647F)
                Sky.FOG -> pal(0xFF141A24, 0xFF2A3341, 0xFF454F5E)
            }
        }
    }

    // ------------------------------------------------------------------ assets
    private val clouds = ArrayList<Bitmap>()
    private var fogBmp: Bitmap? = null
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sunGlow: Paint? = null
    private var moonGlow: Paint? = null
    private var vigTop: Paint? = null
    private var vigBottom: Paint? = null

    private class Cloud(val bmp: Int, var x: Float, val y: Float, val scale: Float, val speed: Float, val alpha: Float, val par: Float)
    private var cloudList = emptyList<Cloud>()

    private class Drops(val n: Int, val speed: Float, val len: Float, val stroke: Float, val alpha: Int) {
        val x = FloatArray(n); val y = FloatArray(n); val lines = FloatArray(n * 4)
    }
    private var rain = emptyList<Drops>()

    private var flakeN = 0
    private var fx = FloatArray(0); private var fy = FloatArray(0); private var fs = FloatArray(0); private var fp = FloatArray(0)

    private var starX = FloatArray(0); private var starY = FloatArray(0); private var starS = FloatArray(0); private var starP = FloatArray(0)

    private class Ripple(var x: Float, var y: Float, var age: Float)
    private val ripples = ArrayList<Ripple>()
    private var rippleTimer = 0f

    // ambient motes (day) and aurora (clear night)
    private var moteX = FloatArray(0); private var moteY = FloatArray(0); private var moteS = FloatArray(0); private var moteP = FloatArray(0)
    private var flash = 0f

    // lightning
    private var nextStrike = 4f
    private var strikeAt = -10f
    private var boltPath: Path? = null
    private var branchPath: Path? = null

    // shooting star
    private var nextShoot = 6f
    private var shootAt = -10f
    private var shootX = 0f; private var shootY = 0f

    // ------------------------------------------------------------------ public API
    fun set(newSky: Sky, newPhase: Phase, moon: Double, tempC: Double) {
        val changed = newSky != sky || newPhase != phase
        sky = newSky; phase = newPhase; moonPhase = moon; hot = tempC >= 36
        val target = palette(sky, phase)
        fadeAnim?.cancel()
        if (changed && width > 0) {
            fromPal = cur.copyOf(); toPal = target
            fadeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100; interpolator = DecelerateInterpolator()
                addUpdateListener { cur = mix(fromPal, toPal, it.animatedValue as Float); updateSkyShader(); invalidate() }
                start()
            }
        } else { cur = target; updateSkyShader() }
        if (changed || cloudList.isEmpty()) buildScene()
        invalidate()
    }

    fun setScroll(px: Float) { scrollPx = px; if (!animating()) invalidate() }
    fun setRunning(r: Boolean) { running = r; last = 0L; if (r) invalidate() }

    private fun animating() = running && animationsEnabled && isShown

    // ------------------------------------------------------------------ building
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        updateSkyShader(); buildAssets(); buildScene()
    }

    private fun updateSkyShader() {
        if (height <= 0) return
        skyPaint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), cur, floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }

    private fun dpf(v: Float) = resources.displayMetrics.density * v

    private fun buildAssets() {
        val w = width; val h = height; if (w <= 0 || h <= 0) return
        clouds.forEach { if (!it.isRecycled) it.recycle() }; clouds.clear()
        for (i in 0 until 3) clouds += makeCloud((w * 0.95f).toInt(), (w * 0.4f).toInt())
        fogBmp?.recycle(); fogBmp = makeFog((w * 1.6f).toInt(), (h * 0.2f).toInt())
        val sr = w * 0.62f
        sunGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, 0f, sr, intArrayOf(0xFFFFF6D5.toInt(), 0x66FFE29A, 0x00FFE29A), floatArrayOf(0f, 0.28f, 1f), Shader.TileMode.CLAMP) }
        val mr = w * 0.34f
        moonGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, 0f, mr, intArrayOf(0x66DCE6FF, 0x22AFC4FF, 0x00AFC4FF), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP) }
        vigTop = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h * 0.28f, 0x66000000, 0x00000000, Shader.TileMode.CLAMP) }
        vigBottom = Paint().apply { shader = LinearGradient(0f, h * 0.35f, 0f, h.toFloat(), 0x00000000, 0xA6000000.toInt(), Shader.TileMode.CLAMP) }
    }

    private fun makeCloud(bw: Int, bh: Int): Bitmap {
        val bmp = Bitmap.createBitmap(bw.coerceAtLeast(2), bh.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; maskFilter = BlurMaskFilter(bh * 0.1f, BlurMaskFilter.Blur.NORMAL) }
        repeat(11) {
            val cx = bw * (0.14f + 0.72f * rnd.nextFloat())
            val cy = bh * (0.5f + 0.18f * (rnd.nextFloat() - 0.4f))
            val r = bh * (0.16f + 0.2f * rnd.nextFloat())
            pt.alpha = 150 + rnd.nextInt(105)
            c.drawCircle(cx, cy, r, pt)
        }
        pt.alpha = 210
        c.drawRoundRect(bw * 0.1f, bh * 0.52f, bw * 0.9f, bh * 0.74f, bh * 0.12f, bh * 0.12f, pt)
        return bmp
    }

    private fun makeFog(bw: Int, bh: Int): Bitmap {
        val bmp = Bitmap.createBitmap(bw.coerceAtLeast(2), bh.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; maskFilter = BlurMaskFilter(bh * 0.22f, BlurMaskFilter.Blur.NORMAL) }
        repeat(9) {
            val cx = bw * rnd.nextFloat(); val cy = bh * (0.35f + 0.3f * rnd.nextFloat())
            pt.alpha = 90 + rnd.nextInt(110)
            c.drawOval(cx - bw * 0.16f, cy - bh * 0.2f, cx + bw * 0.16f, cy + bh * 0.2f, pt)
        }
        return bmp
    }

    private fun buildScene() {
        if (width <= 0) return
        // clouds
        val (count, alpha) = when (sky) {
            Sky.CLEAR -> 3 to 0.28f; Sky.PARTLY -> 7 to 0.6f; Sky.CLOUDY -> 11 to 0.85f
            Sky.RAIN, Sky.STORM -> 11 to 0.9f; Sky.DRIZZLE -> 9 to 0.8f; Sky.SNOW -> 9 to 0.7f; Sky.FOG -> 4 to 0.35f
        }
        cloudList = List(count) { i ->
            val depth = i / count.toFloat()
            Cloud(rnd.nextInt(3), rnd.nextFloat() * 1.6f - 0.3f, 0.02f + depth * 0.38f + rnd.nextFloat() * 0.06f,
                0.7f + depth * 0.9f, 0.006f + (1 - depth) * 0.004f + rnd.nextFloat() * 0.004f, alpha * (0.55f + 0.45f * (1 - depth)), 0.15f + depth * 0.5f)
        }
        // rain
        rain = when (sky) {
            Sky.RAIN -> listOf(Drops(46, 0.95f, 0.035f, dpf(0.7f), 70), Drops(48, 1.35f, 0.05f, dpf(1f), 115), Drops(34, 1.8f, 0.07f, dpf(1.4f), 170))
            Sky.STORM -> listOf(Drops(70, 1.2f, 0.04f, dpf(0.8f), 90), Drops(70, 1.7f, 0.06f, dpf(1.1f), 140), Drops(50, 2.3f, 0.085f, dpf(1.5f), 190))
            Sky.DRIZZLE -> listOf(Drops(34, 0.7f, 0.025f, dpf(0.6f), 70), Drops(26, 0.95f, 0.035f, dpf(0.8f), 100))
            else -> emptyList()
        }
        rain.forEach { d -> for (i in 0 until d.n) { d.x[i] = rnd.nextFloat(); d.y[i] = rnd.nextFloat() } }
        // snow
        flakeN = if (sky == Sky.SNOW) 150 else 0
        fx = FloatArray(flakeN) { rnd.nextFloat() }; fy = FloatArray(flakeN) { rnd.nextFloat() }
        fs = FloatArray(flakeN) { 0.4f + rnd.nextFloat() * 1.3f }; fp = FloatArray(flakeN) { rnd.nextFloat() * 6.28f }
        // stars
        val n = 110
        starX = FloatArray(n) { rnd.nextFloat() }; starY = FloatArray(n) { rnd.nextFloat() * 0.62f }
        starS = FloatArray(n) { 0.5f + rnd.nextFloat() * 1.3f }; starP = FloatArray(n) { rnd.nextFloat() * 6.28f }
        moteX = FloatArray(46) { rnd.nextFloat() }; moteY = FloatArray(46) { rnd.nextFloat() }
        moteS = FloatArray(46) { 0.4f + rnd.nextFloat() * 1.2f }; moteP = FloatArray(46) { rnd.nextFloat() * 6.28f }
        ripples.clear()
    }

    // ------------------------------------------------------------------ drawing
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f) return
        val now = System.nanoTime()
        val dt = if (last == 0L || !animationsEnabled) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
        last = now
        time += dt

        c.drawRect(0f, 0f, w, h, skyPaint)
        if (sky == Sky.STORM) updateStrike(w, h)
        drawAurora(c, w, h)
        drawCelestial(c, w, h)
        drawStars(c, w, h)
        drawClouds(c, w, h, dt)
        drawMotes(c, w, h, dt)
        // gentle scrim keeps white text readable without hiding the animation
        c.drawColor(when (phase) { Phase.NIGHT -> 0x12000000; Phase.DAY -> 0x30000000; else -> 0x28000000 })
        when (sky) {
            Sky.RAIN, Sky.DRIZZLE, Sky.STORM -> drawRain(c, w, h, dt)
            Sky.SNOW -> drawSnow(c, w, h, dt)
            Sky.FOG -> drawFog(c, w, h)
            else -> {}
        }
        if (sky == Sky.STORM) drawLightning(c, w, h)
        if (hot && sky == Sky.CLEAR && phase == Phase.DAY) drawHeat(c, w, h)
        vigTop?.let { c.drawRect(0f, 0f, w, h * 0.28f, it) }
        vigBottom?.let { c.drawRect(0f, h * 0.35f, w, h, it) }

        if (animating()) postInvalidateOnAnimation()
    }

    private fun sunIntensity() = when (sky) {
        Sky.CLEAR -> 1f; Sky.PARTLY -> 0.85f; Sky.CLOUDY -> 0.35f; Sky.FOG -> 0.3f
        Sky.DRIZZLE -> 0.25f; Sky.RAIN -> 0.15f; Sky.SNOW -> 0.3f; Sky.STORM -> 0.04f
    }

    private fun drawCelestial(c: Canvas, w: Float, h: Float) {
        val par = scrollPx * 0.25f
        if (phase != Phase.NIGHT) {
            val sx = when (phase) { Phase.DAWN -> 0.2f; Phase.DUSK -> 0.8f; else -> 0.74f } * w
            val sy = when (phase) { Phase.DAY -> 0.17f; else -> 0.3f } * h - par
            val k = sunIntensity()
            val glow = sunGlow ?: return
            c.save(); c.translate(sx, sy)
            val pulse = 1f + 0.035f * sin(time * 0.9f)
            c.save(); c.scale(pulse, pulse)
            glow.alpha = (255 * k).toInt(); c.drawCircle(0f, 0f, w * 0.62f, glow)
            c.restore()
            if (k > 0.5f) {
                // slowly rotating rays
                p.style = Paint.Style.FILL; p.shader = null
                p.color = if (phase == Phase.DAY) 0xFFFFF1B8.toInt() else 0xFFFFD2A0.toInt(); p.alpha = (46 * k).toInt()
                c.rotate(time * 4f)
                val path = Path()
                for (i in 0 until 12) {
                    path.reset(); val a0 = Math.toRadians(i * 30.0)
                    path.moveTo(0f, 0f)
                    path.lineTo((cos(a0) * w * 0.7).toFloat(), (sin(a0) * w * 0.7).toFloat())
                    path.lineTo((cos(a0 + 0.12) * w * 0.7).toFloat(), (sin(a0 + 0.12) * w * 0.7).toFloat())
                    path.close(); c.drawPath(path, p)
                }
                c.rotate(-time * 4f)
            }
            // sun disc
            p.shader = RadialGradient(0f, 0f, w * 0.075f, intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFEFA8.toInt(), 0xFFFFD25E.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            p.alpha = (255 * (0.35f + 0.65f * k)).toInt(); c.drawCircle(0f, 0f, w * 0.075f, p); p.shader = null
            c.restore()
            // lens flare toward the screen centre
            if (k > 0.7f && phase == Phase.DAY) {
                val cx = w / 2; val cy = h * 0.45f
                for ((i, t) in floatArrayOf(0.38f, 0.58f, 0.82f, 1.1f).withIndex()) {
                    p.color = if (i % 2 == 0) 0xFFFFE9A8.toInt() else 0xFFFFFFFF.toInt(); p.alpha = (26 - i * 4).coerceAtLeast(8)
                    c.drawCircle(sx + (cx - sx) * t, sy + (cy - sy) * t, w * (0.045f + 0.02f * i), p)
                }
            }
        }
        if (phase == Phase.NIGHT || phase == Phase.DUSK) {
            val mx = 0.28f * w; val my = 0.16f * h - par
            val k = if (phase == Phase.NIGHT) (if (sky == Sky.STORM) 0.25f else if (sky == Sky.RAIN) 0.35f else if (sky == Sky.CLEAR) 1f else 0.6f) else 0.4f
            moonGlow?.let { g -> val pz = 1f + 0.04f * sin(time * 0.7f); c.save(); c.translate(mx, my); c.scale(pz, pz); g.alpha = (255 * k).toInt(); c.drawCircle(0f, 0f, w * 0.34f, g); c.restore() }
            p.shader = null
            c.saveLayerAlpha(mx - w * 0.1f, my - w * 0.1f, mx + w * 0.1f, my + w * 0.1f, (255 * k).toInt())
            drawMoonDisc(c, mx, my, w * 0.058f, moonPhase)
            c.restore()
        }
    }

    private fun drawStars(c: Canvas, w: Float, h: Float) {
        if (phase != Phase.NIGHT) return
        val k = when (sky) { Sky.CLEAR -> 1f; Sky.PARTLY -> 0.55f; Sky.CLOUDY -> 0.18f; else -> 0f }
        if (k <= 0f) return
        p.shader = null; p.style = Paint.Style.FILL
        val par = scrollPx * 0.12f
        for (i in starX.indices) {
            val tw = 0.45f + 0.55f * abs(sin(time * (0.6f + starS[i] * 0.5f) + starP[i]))
            p.color = Color.WHITE; p.alpha = (230 * tw * k).toInt()
            c.drawCircle(starX[i] * w, starY[i] * h - par, dpf(0.55f) * starS[i], p)
        }
        // shooting star on clear nights
        if (sky == Sky.CLEAR && animationsEnabled) {
            if (time > nextShoot) { shootAt = time; shootX = (0.25f + rnd.nextFloat() * 0.6f) * w; shootY = (0.04f + rnd.nextFloat() * 0.2f) * h; nextShoot = time + 7f + rnd.nextFloat() * 9f }
            val t = (time - shootAt) / 0.8f
            if (t in 0f..1f) {
                val len = w * 0.22f; val hx = shootX - t * w * 0.35f; val hy = shootY + t * w * 0.2f
                val tx = hx + len * 0.86f * (1 - t * 0.4f); val ty = hy - len * 0.5f * (1 - t * 0.4f)
                p.shader = LinearGradient(hx, hy, tx, ty, 0xFFFFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
                p.style = Paint.Style.STROKE; p.strokeWidth = dpf(1.6f); p.strokeCap = Paint.Cap.ROUND
                p.alpha = (255 * (1 - t)).toInt(); c.drawLine(hx, hy, tx, ty, p)
                p.shader = null; p.style = Paint.Style.FILL
            }
        }
    }

    private fun cloudTint(): Int = when {
        sky == Sky.STORM -> if (phase == Phase.NIGHT) 0xFF1B2433.toInt() else 0xFF3A4455.toInt()
        sky == Sky.RAIN || sky == Sky.DRIZZLE -> if (phase == Phase.NIGHT) 0xFF2A3447.toInt() else 0xFF6B7A8F.toInt()
        sky == Sky.SNOW -> if (phase == Phase.NIGHT) 0xFFA8B7CC.toInt() else 0xFFEDF2F8.toInt()
        phase == Phase.NIGHT -> 0xFF8FA3C7.toInt()
        phase == Phase.DAWN || phase == Phase.DUSK -> 0xFFFFC7A0.toInt()
        sky == Sky.CLOUDY -> 0xFFCBD5E1.toInt()
        else -> Color.WHITE
    }

    private fun drawClouds(c: Canvas, w: Float, h: Float, dt: Float) {
        if (clouds.isEmpty()) return
        val base = cloudTint()
        val tint = if (flash > 0.02f) eval.evaluate(flash.coerceIn(0f, 1f), base, 0xFFE8EEFF.toInt()) as Int else base
        cloudPaint.colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
        for ((i, cl) in cloudList.withIndex()) {
            cl.x += cl.speed * dt
            if (cl.x > 1.3f) cl.x -= 1.6f
            val bmp = clouds[cl.bmp % clouds.size]
            val bw = bmp.width * cl.scale; val bh = bmp.height * cl.scale
            val left = cl.x * w; val top = cl.y * h - scrollPx * cl.par + sin(time * 0.35f + i) * dpf(4f)
            cloudPaint.alpha = (255 * cl.alpha).toInt().coerceIn(0, 255)
            c.drawBitmap(bmp, null, RectF(left, top, left + bw, top + bh), cloudPaint)
        }
    }

    private fun drawRain(c: Canvas, w: Float, h: Float, dt: Float) {
        val gust = 0.05f * sin(time * 0.45f) + 0.035f * sin(time * 1.37f + 1f)
        val slant = (if (sky == Sky.STORM) 0.22f else 0.1f) + gust
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        val tone = if (phase == Phase.NIGHT) 0xFFB6CDE8.toInt() else 0xFFDCEBFA.toInt()
        for (d in rain) {
            for (i in 0 until d.n) {
                d.y[i] += d.speed * dt
                d.x[i] -= slant * d.speed * dt * (h / w)
                if (d.y[i] > 1.02f) { d.y[i] = -0.05f - rnd.nextFloat() * 0.1f; d.x[i] = rnd.nextFloat() * 1.2f }
                if (d.x[i] < -0.1f) d.x[i] += 1.2f
                val hx = d.x[i] * w; val hy = d.y[i] * h; val len = d.len * h
                d.lines[i * 4] = hx; d.lines[i * 4 + 1] = hy
                d.lines[i * 4 + 2] = hx + slant * len * (h / w) * 0.6f; d.lines[i * 4 + 3] = hy - len
            }
            p.color = tone; p.alpha = d.alpha; p.strokeWidth = d.stroke
            c.drawLines(d.lines, p)
        }
        // ripples along the bottom edge
        rippleTimer -= dt
        if (rippleTimer <= 0f && ripples.size < 26) {
            ripples += Ripple(rnd.nextFloat() * w, h * (0.955f + 0.04f * rnd.nextFloat()), 0f)
            rippleTimer = if (sky == Sky.STORM) 0.03f else 0.07f
        }
        p.strokeWidth = dpf(1f)
        val it = ripples.iterator()
        while (it.hasNext()) {
            val r = it.next(); r.age += dt
            val t = r.age / 0.55f
            if (t >= 1f) { it.remove(); continue }
            p.color = tone; p.alpha = (110 * (1 - t)).toInt()
            val rw = dpf(4f) + dpf(16f) * t
            c.drawOval(r.x - rw, r.y - rw * 0.28f, r.x + rw, r.y + rw * 0.28f, p)
        }
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, h * 0.8f, 0f, h, 0x00BFD4EA, 0x40BFD4EA, Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.8f, w, h, p); p.shader = null
    }

    private fun drawSnow(c: Canvas, w: Float, h: Float, dt: Float) {
        p.shader = null; p.style = Paint.Style.FILL; p.color = Color.WHITE
        for (i in 0 until flakeN) {
            fy[i] += (0.045f + fs[i] * 0.05f) * dt
            if (fy[i] > 1.03f) { fy[i] = -0.03f; fx[i] = rnd.nextFloat() }
            val x = fx[i] * w + sin(time * 0.9f + fp[i]) * w * 0.02f * fs[i]
            p.alpha = (120 + 100 * (fs[i] / 1.7f)).toInt().coerceAtMost(235)
            c.drawCircle(x, fy[i] * h, dpf(1.1f) * fs[i] * 1.5f, p)
        }
        p.shader = LinearGradient(0f, h * 0.82f, 0f, h, 0x00FFFFFF, 0x55FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.82f, w, h, p); p.shader = null
    }

    private fun drawFog(c: Canvas, w: Float, h: Float) {
        val bmp = fogBmp ?: return
        cloudPaint.colorFilter = PorterDuffColorFilter(if (phase == Phase.NIGHT) 0xFF9AA7B8.toInt() else 0xFFE6ECF2.toInt(), PorterDuff.Mode.SRC_IN)
        for (i in 0 until 5) {
            val dir = if (i % 2 == 0) 1f else -1f
            val span = bmp.width - w
            val off = ((time * (6f + i * 3f) * dir) % (span.coerceAtLeast(1f) * 2f))
            val x = -abs(off).coerceAtMost(span)
            val y = h * (0.12f + i * 0.17f) - scrollPx * (0.1f + i * 0.04f)
            cloudPaint.alpha = 140 - i * 12
            c.drawBitmap(bmp, x, y, cloudPaint)
        }
        p.shader = LinearGradient(0f, 0f, 0f, h, 0x22FFFFFF, 0x44FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
    }

    private fun updateStrike(w: Float, h: Float) {
        if (animationsEnabled && time > nextStrike) {
            strikeAt = time; nextStrike = time + 3.5f + rnd.nextFloat() * 7f
            val path = Path(); val branch = Path()
            var x = w * (0.2f + 0.6f * rnd.nextFloat()); var y = 0f
            path.moveTo(x, y)
            val steps = 13
            for (i in 1..steps) {
                x += (rnd.nextFloat() - 0.5f) * w * 0.12f; y = h * 0.6f * i / steps
                path.lineTo(x, y)
                if (i == 6) { branch.moveTo(x, y); var bx = x; var by = y; for (k in 1..5) { bx += w * 0.04f + rnd.nextFloat() * w * 0.04f; by += h * 0.045f; branch.lineTo(bx, by) } }
            }
            boltPath = path; branchPath = branch
        }
        val t = time - strikeAt
        flash = when {
            t < 0f -> 0f; t < 0.07f -> 1f; t < 0.13f -> 0.15f; t < 0.2f -> 0.85f
            t < 0.7f -> 0.85f * (1f - (t - 0.2f) / 0.5f); else -> 0f
        }
    }

    private fun drawLightning(c: Canvas, w: Float, h: Float) {
        val t = time - strikeAt
        if (flash > 0f) {
            c.drawColor(Color.argb((flash * 120).toInt(), 225, 232, 255))
            val bp = boltPath
            if (bp != null && t < 0.35f) {
                p.shader = null; p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND
                p.color = 0xFFB9C9FF.toInt(); p.alpha = (110 * flash).toInt(); p.strokeWidth = dpf(9f); c.drawPath(bp, p)
                p.color = Color.WHITE; p.alpha = (255 * flash).toInt(); p.strokeWidth = dpf(2.2f); c.drawPath(bp, p)
                branchPath?.let { b -> p.strokeWidth = dpf(1.2f); c.drawPath(b, p) }
                p.style = Paint.Style.FILL
            }
        }
    }

    /** Soft drifting light motes on clear and partly cloudy days. */
    private fun drawMotes(c: Canvas, w: Float, h: Float, dt: Float) {
        if (phase == Phase.NIGHT || !(sky == Sky.CLEAR || sky == Sky.PARTLY)) return
        p.shader = null; p.style = Paint.Style.FILL
        for (i in moteX.indices) {
            moteY[i] -= (0.012f + 0.014f * moteS[i]) * dt
            moteX[i] += sin(time * 0.4f + moteP[i]) * 0.004f * dt * 10f
            if (moteY[i] < -0.03f) { moteY[i] = 1.03f; moteX[i] = rnd.nextFloat() }
            val a = (0.35f + 0.65f * abs(sin(time * 0.7f * moteS[i] + moteP[i])))
            p.color = if (phase == Phase.DAY) 0xFFFFFFFF.toInt() else 0xFFFFE2B8.toInt(); p.alpha = (90 * a).toInt()
            c.drawCircle(moteX[i] * w, moteY[i] * h - scrollPx * 0.2f, dpf(1.4f) * moteS[i], p)
            p.alpha = (28 * a).toInt(); c.drawCircle(moteX[i] * w, moteY[i] * h - scrollPx * 0.2f, dpf(4f) * moteS[i], p)
        }
    }

    /** Slow northern-lights ribbons on clear nights. */
    private fun drawAurora(c: Canvas, w: Float, h: Float) {
        if (phase != Phase.NIGHT || sky != Sky.CLEAR) return
        val cols = arrayOf(intArrayOf(0x5534D399, 0x0034D399), intArrayOf(0x4438BDF8, 0x0038BDF8), intArrayOf(0x44A78BFA, 0x00A78BFA))
        val path = Path()
        for (r in 0 until 3) {
            val baseY = h * (0.12f + 0.06f * r) - scrollPx * 0.1f; val amp = h * 0.035f; val thick = h * (0.2f - r * 0.03f)
            path.reset()
            val seg = 24
            for (i in 0..seg) {
                val x = w * i / seg
                val y = baseY + sin(i * 0.5f + time * (0.25f + r * 0.1f) + r * 2f) * amp + sin(i * 0.23f - time * 0.17f) * amp * 0.6f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            for (i in seg downTo 0) {
                val x = w * i / seg
                val y = baseY + thick + sin(i * 0.4f + time * 0.2f + r) * amp * 1.2f
                path.lineTo(x, y)
            }
            path.close()
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(0f, baseY, 0f, baseY + thick, cols[r][0], cols[r][1], Shader.TileMode.CLAMP)
            p.alpha = (200 * (0.6f + 0.4f * sin(time * 0.3f + r))).toInt().coerceIn(60, 255)
            c.drawPath(path, p)
        }
        p.shader = null
    }

    private fun drawHeat(c: Canvas, w: Float, h: Float) {
        p.shader = LinearGradient(0f, h * 0.55f, 0f, h, 0x00FF9E2C, 0x33FF9E2C, Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.55f, w, h, p); p.shader = null
    }
}
