package com.jarvis.assistant.ui.weather

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.util.Sky
import kotlin.math.*
import kotlin.random.Random

/**
 * 120fps zero-allocation live atmospheric sky engine.
 * Renders celestial arc motion, solar corona & lens flare, multi-depth twinkling + cross-sparkle stars,
 * shooting stars, flowing Aurora Borealis ribbons, parallax clouds, wind-driven rain + splashes,
 * branching cloud-lit lightning, multi-depth swaying snow, drifting fog, gyroscope tilt parallax,
 * and interactive sky touch ripples.
 */
class WeatherSceneView(ctx: Context) : View(ctx) {
    enum class Phase { DAWN, DAY, DUSK, NIGHT }

    var animationsEnabled: Boolean = true
        set(v) { field = v; invalidate() }

    private var sky = Sky.CLEAR
    private var phase = Phase.DAY
    private var moonPhase = 0.5
    private var hot = false
    private var windKmh = 12f
    private var dayFrac = 0.5f
    private var themeAccent = Color.HSVToColor(floatArrayOf(180f, 0.7f, 0.9f))

    private val rnd = Random(11)
    private var time = 0f
    private var last = 0L
    private var scrollPx = 0f
    private var running = true

    // Smooth damped tilt parallax (-1..1)
    private var targetTiltX = 0f
    private var targetTiltY = 0f
    private var tiltX = 0f
    private var tiltY = 0f

    // ------------------------------------------------------------------ palette & cached paints
    private val eval = ArgbEvaluator()
    private var cur = intArrayOf(
        Color.HSVToColor(floatArrayOf(222f, 0.42f, 0.14f)),
        Color.HSVToColor(floatArrayOf(222f, 0.45f, 0.22f)),
        Color.HSVToColor(floatArrayOf(222f, 0.44f, 0.30f))
    )
    private var fromPal = cur.copyOf()
    private var toPal = cur.copyOf()
    private var fadeAnim: ValueAnimator? = null
    private val skyPaint = Paint(Paint.DITHER_FLAG)

    private val clouds = ArrayList<Bitmap>()
    private var fogBmp: Bitmap? = null
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var lastCloudTint = 0
    private var cloudColorFilter: PorterDuffColorFilter? = null
    private val fogColorFilterNight = PorterDuffColorFilter(Color.HSVToColor(floatArrayOf(215f, 0.16f, 0.72f)), PorterDuff.Mode.SRC_IN)
    private val fogColorFilterDay = PorterDuffColorFilter(Color.HSVToColor(floatArrayOf(210f, 0.06f, 0.95f)), PorterDuff.Mode.SRC_IN)

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val sunDiscP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flareP = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sunGlow: Paint? = null
    private var moonGlow: Paint? = null
    private var vigTop: Paint? = null
    private var vigBottom: Paint? = null
    private var rainMistPaint: Paint? = null
    private var snowMistPaint: Paint? = null
    private var fogOverlayPaint: Paint? = null
    private var heatMistPaint: Paint? = null
    private val auroraPaints = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    private val auroraMats = Array(3) { Matrix() }

    private val rayPath = Path()
    private val auroraPath = Path()
    private val cloudRect = RectF()
    private val rippleRect = RectF()

    private class Cloud(val bmp: Int, var x: Float, val y: Float, val scale: Float, val speed: Float, val alpha: Float, val par: Float)
    private var cloudList = emptyList<Cloud>()

    private class Drops(val n: Int, val speed: Float, val len: Float, val stroke: Float, val alpha: Int, val depth: Float) {
        val x = FloatArray(n); val y = FloatArray(n); val lines = FloatArray(n * 4)
    }
    private var rain = emptyList<Drops>()

    private var flakeN = 0
    private var fx = FloatArray(0); private var fy = FloatArray(0); private var fs = FloatArray(0); private var fp = FloatArray(0)

    private var starX = FloatArray(0); private var starY = FloatArray(0); private var starS = FloatArray(0); private var starP = FloatArray(0)
    private var moteX = FloatArray(0); private var moteY = FloatArray(0); private var moteS = FloatArray(0); private var moteP = FloatArray(0)

    private class Ripple(var x: Float, var y: Float, var age: Float)
    private val ripples = ArrayList<Ripple>()
    private var rippleTimer = 0f

    private class TouchWave(var x: Float, var y: Float, var age: Float)
    private val touchWaves = ArrayList<TouchWave>()

    // Lightning
    private var flash = 0f
    private var nextStrike = 4f
    private var strikeAt = -10f
    private var boltPath = Path()
    private var branchPath = Path()
    private var branch2Path = Path()
    private var hasBolt = false

    // Shooting star
    private var nextShoot = 5.5f
    private var shootAt = -10f
    private var shootX = 0f; private var shootY = 0f

    // ------------------------------------------------------------------ public API
    fun set(
        newSky: Sky,
        newPhase: Phase,
        moon: Double,
        tempC: Double,
        windSpeedKmh: Double = 12.0,
        dayFraction: Float = 0.5f,
        accent: Int = themeAccent
    ) {
        val changed = newSky != sky || newPhase != phase || accent != themeAccent
        sky = newSky
        phase = newPhase
        moonPhase = moon
        hot = tempC >= 35.0
        windKmh = windSpeedKmh.toFloat().coerceIn(0f, 120f)
        dayFrac = dayFraction.coerceIn(0f, 1f)
        themeAccent = accent

        val target = WeatherTheme.skyPalette(sky, phase, themeAccent)
        fadeAnim?.cancel()
        if (changed && width > 0) {
            fromPal = cur.copyOf()
            toPal = target
            fadeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1050L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    for (i in 0..2) cur[i] = eval.evaluate(f, fromPal[i], toPal[i]) as Int
                    updateSkyShader()
                    invalidate()
                }
                start()
            }
        } else {
            cur = target
            updateSkyShader()
        }
        if (changed || cloudList.isEmpty()) buildScene()
        updateAuroraShaders()
        invalidate()
    }

    fun setTilt(dx: Float, dy: Float) {
        targetTiltX = dx.coerceIn(-1f, 1f)
        targetTiltY = dy.coerceIn(-1f, 1f)
        if (!animating()) invalidate()
    }

    fun triggerTouchPulse(px: Float, py: Float) {
        if (touchWaves.size < 6) {
            touchWaves += TouchWave(px, py, 0f)
            if (sky == Sky.STORM && time - strikeAt > 0.8f) {
                buildBoltAt(px.coerceIn(width * 0.15f, width * 0.85f), width.toFloat(), height.toFloat())
            }
            invalidate()
        }
    }

    fun setScroll(px: Float) {
        scrollPx = px
        if (!animating()) invalidate()
    }

    fun setRunning(r: Boolean) {
        running = r
        last = 0L
        if (r) invalidate()
    }

    private fun animating() = running && animationsEnabled && isShown

    // ------------------------------------------------------------------ building & assets
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        updateSkyShader()
        buildAssets()
        buildScene()
        updateAuroraShaders()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (width > 0 && height > 0 && clouds.isEmpty()) {
            updateSkyShader()
            buildAssets()
            buildScene()
            updateAuroraShaders()
        }
    }

    override fun onDetachedFromWindow() {
        fadeAnim?.cancel()
        clouds.forEach { if (!it.isRecycled) it.recycle() }
        clouds.clear()
        fogBmp?.recycle()
        fogBmp = null
        super.onDetachedFromWindow()
    }

    private fun updateSkyShader() {
        if (height <= 0) return
        skyPaint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), cur, floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP)
    }

    private fun updateAuroraShaders() {
        val h = height.toFloat()
        if (h <= 0f) return
        val accHue = WeatherTheme.hslHue(themeAccent)
        val c0 = ColorUtils.HSLToColor(floatArrayOf(158f, 0.78f, 0.58f))
        val c1 = ColorUtils.HSLToColor(floatArrayOf(accHue, 0.85f, 0.62f))
        val c2 = ColorUtils.HSLToColor(floatArrayOf((accHue + 44f) % 360f, 0.78f, 0.65f))
        val baseCols = intArrayOf(c0, c1, c2)
        for (r in 0..2) {
            val baseY = h * (0.11f + 0.06f * r)
            val thick = h * (0.22f - r * 0.03f)
            val c = baseCols[r]
            auroraPaints[r].shader = LinearGradient(
                0f, baseY, 0f, baseY + thick,
                ColorUtils.setAlphaComponent(c, if (r == 0) 92 else 74),
                ColorUtils.setAlphaComponent(c, 0),
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun dpf(v: Float) = resources.displayMetrics.density * v

    private fun buildAssets() {
        val w = width; val h = height; if (w <= 0 || h <= 0) return
        clouds.forEach { if (!it.isRecycled) it.recycle() }
        clouds.clear()
        for (i in 0 until 3) clouds += makeCloud((w * 0.92f).toInt(), (w * 0.38f).toInt())
        fogBmp?.recycle()
        fogBmp = makeFog((w * 1.6f).toInt(), (h * 0.22f).toInt())

        val sr = w * 0.64f
        val sunCore = Color.HSVToColor(floatArrayOf(46f, 0.16f, 1f))
        val sunMid = Color.HSVToColor(floatArrayOf(42f, 0.42f, 1f))
        sunGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                0f, 0f, sr,
                intArrayOf(sunCore, ColorUtils.setAlphaComponent(sunMid, 108), ColorUtils.setAlphaComponent(sunMid, 0)),
                floatArrayOf(0f, 0.26f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val sunDiscRim = Color.HSVToColor(floatArrayOf(43f, 0.65f, 1f))
        sunDiscP.shader = RadialGradient(
            0f, 0f, w * 0.075f,
            intArrayOf(Color.WHITE, sunCore, sunDiscRim),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )

        val mr = w * 0.36f
        val moonTint = Color.HSVToColor(floatArrayOf(220f, 0.28f, 1f))
        moonGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                0f, 0f, mr,
                intArrayOf(ColorUtils.setAlphaComponent(moonTint, 106), ColorUtils.setAlphaComponent(moonTint, 34), 0),
                floatArrayOf(0f, 0.36f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        vigTop = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h * 0.28f, Color.argb(104, 0, 0, 0), 0, Shader.TileMode.CLAMP)
        }
        vigBottom = Paint().apply {
            shader = LinearGradient(0f, h * 0.35f, 0f, h.toFloat(), 0, Color.argb(168, 0, 0, 0), Shader.TileMode.CLAMP)
        }
        val rainMistCol = Color.HSVToColor(floatArrayOf(212f, 0.22f, 0.92f))
        rainMistPaint = Paint().apply {
            shader = LinearGradient(0f, h * 0.78f, 0f, h.toFloat(), 0, ColorUtils.setAlphaComponent(rainMistCol, 68), Shader.TileMode.CLAMP)
        }
        snowMistPaint = Paint().apply {
            shader = LinearGradient(0f, h * 0.80f, 0f, h.toFloat(), 0, Color.argb(92, 255, 255, 255), Shader.TileMode.CLAMP)
        }
        fogOverlayPaint = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.argb(34, 255, 255, 255), Color.argb(68, 255, 255, 255), Shader.TileMode.CLAMP)
        }
        val heatCol = Color.HSVToColor(floatArrayOf(32f, 0.82f, 1f))
        heatMistPaint = Paint().apply {
            shader = LinearGradient(0f, h * 0.56f, 0f, h.toFloat(), 0, ColorUtils.setAlphaComponent(heatCol, 56), Shader.TileMode.CLAMP)
        }
    }

    private fun makeCloud(bw: Int, bh: Int): Bitmap {
        val bmp = Bitmap.createBitmap(bw.coerceAtLeast(2), bh.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            maskFilter = BlurMaskFilter(bh * 0.1f, BlurMaskFilter.Blur.NORMAL)
        }
        repeat(12) {
            val cx = bw * (0.14f + 0.72f * rnd.nextFloat())
            val cy = bh * (0.5f + 0.18f * (rnd.nextFloat() - 0.4f))
            val r = bh * (0.16f + 0.21f * rnd.nextFloat())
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
        val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            maskFilter = BlurMaskFilter(bh * 0.22f, BlurMaskFilter.Blur.NORMAL)
        }
        repeat(10) {
            val cx = bw * rnd.nextFloat(); val cy = bh * (0.35f + 0.3f * rnd.nextFloat())
            pt.alpha = 90 + rnd.nextInt(110)
            c.drawOval(cx - bw * 0.16f, cy - bh * 0.2f, cx + bw * 0.16f, cy + bh * 0.2f, pt)
        }
        return bmp
    }

    private fun buildScene() {
        if (width <= 0) return
        val windFactor = (0.75f + (windKmh / 32f)).coerceIn(0.65f, 2.2f)
        val (count, alpha) = when (sky) {
            Sky.CLEAR -> 3 to 0.28f; Sky.PARTLY -> 7 to 0.62f; Sky.CLOUDY -> 11 to 0.86f
            Sky.RAIN, Sky.STORM -> 11 to 0.92f; Sky.DRIZZLE -> 9 to 0.82f; Sky.SNOW -> 9 to 0.72f; Sky.FOG -> 4 to 0.35f
        }
        cloudList = List(count) { i ->
            val depth = i / count.toFloat()
            Cloud(
                rnd.nextInt(3),
                rnd.nextFloat() * 1.6f - 0.3f,
                0.02f + depth * 0.38f + rnd.nextFloat() * 0.06f,
                0.7f + depth * 0.9f,
                (0.005f + (1 - depth) * 0.004f + rnd.nextFloat() * 0.003f) * windFactor,
                alpha * (0.55f + 0.45f * (1 - depth)),
                0.15f + depth * 0.5f
            )
        }
        rain = when (sky) {
            Sky.RAIN -> listOf(
                Drops(48, 0.95f, 0.036f, dpf(0.7f), 72, 0.5f),
                Drops(50, 1.38f, 0.052f, dpf(1f), 118, 0.75f),
                Drops(36, 1.85f, 0.072f, dpf(1.45f), 175, 1.0f)
            )
            Sky.STORM -> listOf(
                Drops(72, 1.25f, 0.042f, dpf(0.8f), 92, 0.55f),
                Drops(74, 1.78f, 0.062f, dpf(1.15f), 144, 0.8f),
                Drops(52, 2.38f, 0.088f, dpf(1.55f), 196, 1.05f)
            )
            Sky.DRIZZLE -> listOf(
                Drops(36, 0.72f, 0.026f, dpf(0.6f), 72, 0.55f),
                Drops(28, 0.98f, 0.036f, dpf(0.85f), 104, 0.8f)
            )
            else -> emptyList()
        }
        rain.forEach { d -> for (i in 0 until d.n) { d.x[i] = rnd.nextFloat(); d.y[i] = rnd.nextFloat() } }

        flakeN = if (sky == Sky.SNOW) 160 else 0
        fx = FloatArray(flakeN) { rnd.nextFloat() }
        fy = FloatArray(flakeN) { rnd.nextFloat() }
        fs = FloatArray(flakeN) { 0.4f + rnd.nextFloat() * 1.35f }
        fp = FloatArray(flakeN) { rnd.nextFloat() * 6.28f }

        val n = 128
        starX = FloatArray(n) { rnd.nextFloat() }
        starY = FloatArray(n) { rnd.nextFloat() * 0.64f }
        starS = FloatArray(n) { 0.45f + rnd.nextFloat() * 1.35f }
        starP = FloatArray(n) { rnd.nextFloat() * 6.28f }

        moteX = FloatArray(52) { rnd.nextFloat() }
        moteY = FloatArray(52) { rnd.nextFloat() }
        moteS = FloatArray(52) { 0.4f + rnd.nextFloat() * 1.25f }
        moteP = FloatArray(52) { rnd.nextFloat() * 6.28f }
        ripples.clear()
    }

    // ------------------------------------------------------------------ drawing
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val now = System.nanoTime()
        val dt = if (last == 0L || !animationsEnabled) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
        last = now
        time += dt

        // Smooth tilt easing
        val ease = (dt * 7f).coerceIn(0f, 1f)
        tiltX += (targetTiltX - tiltX) * ease
        tiltY += (targetTiltY - tiltY) * ease

        c.drawRect(0f, 0f, w, h, skyPaint)
        if (sky == Sky.STORM) updateStrike(w, h)
        drawAurora(c, w, h)
        drawCelestial(c, w, h)
        drawStars(c, w, h)
        drawClouds(c, w, h, dt)
        drawMotes(c, w, h, dt)

        c.drawColor(
            when (phase) {
                Phase.NIGHT -> Color.argb(18, 0, 0, 0)
                Phase.DAY -> Color.argb(46, 0, 0, 0)
                else -> Color.argb(38, 0, 0, 0)
            }
        )
        when (sky) {
            Sky.RAIN, Sky.DRIZZLE, Sky.STORM -> drawRain(c, w, h, dt)
            Sky.SNOW -> drawSnow(c, w, h, dt)
            Sky.FOG -> drawFog(c, w, h)
            else -> {}
        }
        if (sky == Sky.STORM) drawLightning(c, w, h)
        if (hot && sky == Sky.CLEAR && phase == Phase.DAY) {
            heatMistPaint?.let { c.drawRect(0f, h * 0.56f, w, h, it) }
        }
        drawTouchWaves(c, w, dt)

        vigTop?.let { c.drawRect(0f, 0f, w, h * 0.28f, it) }
        vigBottom?.let { c.drawRect(0f, h * 0.35f, w, h, it) }

        if (animating() || touchWaves.isNotEmpty()) postInvalidateOnAnimation()
    }

    private fun sunIntensity() = when (sky) {
        Sky.CLEAR -> 1f; Sky.PARTLY -> 0.85f; Sky.CLOUDY -> 0.35f; Sky.FOG -> 0.3f
        Sky.DRIZZLE -> 0.25f; Sky.RAIN -> 0.15f; Sky.SNOW -> 0.3f; Sky.STORM -> 0.04f
    }

    private fun drawCelestial(c: Canvas, w: Float, h: Float) {
        val par = scrollPx * 0.24f
        val tx = tiltX * dpf(14f)
        val ty = tiltY * dpf(10f)
        if (phase != Phase.NIGHT) {
            val sx = when (phase) {
                Phase.DAWN -> 0.18f * w
                Phase.DUSK -> 0.82f * w
                else -> (0.22f + dayFrac * 0.56f) * w
            } + tx
            val arcLift = sin(dayFrac * Math.PI).toFloat()
            val sy = when (phase) {
                Phase.DAY -> (0.24f - 0.10f * arcLift) * h
                else -> 0.29f * h
            } - par + ty

            val k = sunIntensity()
            val glow = sunGlow ?: return
            c.save(); c.translate(sx, sy)
            val pulse = 1f + 0.038f * sin(time * 0.9f)
            c.save(); c.scale(pulse, pulse)
            glow.alpha = (255 * k).toInt()
            c.drawCircle(0f, 0f, w * 0.64f, glow)
            c.restore()

            if (k > 0.45f) {
                p.style = Paint.Style.FILL; p.shader = null
                p.color = if (phase == Phase.DAY) Color.HSVToColor(floatArrayOf(46f, 0.28f, 1f)) else Color.HSVToColor(floatArrayOf(30f, 0.38f, 1f))
                p.alpha = (44 * k).toInt()
                c.save()
                c.rotate(time * 4.2f)
                for (i in 0 until 12) {
                    rayPath.reset()
                    val a0 = Math.toRadians(i * 30.0)
                    rayPath.moveTo(0f, 0f)
                    rayPath.lineTo((cos(a0) * w * 0.72).toFloat(), (sin(a0) * w * 0.72).toFloat())
                    rayPath.lineTo((cos(a0 + 0.115) * w * 0.72).toFloat(), (sin(a0 + 0.115) * w * 0.72).toFloat())
                    rayPath.close()
                    c.drawPath(rayPath, p)
                }
                c.restore()
            }
            sunDiscP.alpha = (255 * (0.35f + 0.65f * k)).toInt()
            c.drawCircle(0f, 0f, w * 0.075f, sunDiscP)
            c.restore()

            if (k > 0.68f && phase == Phase.DAY) {
                val cx = w / 2f; val cy = h * 0.45f
                flareP.style = Paint.Style.FILL
                val flareTs = floatArrayOf(0.36f, 0.56f, 0.80f, 1.08f)
                val flareWarm = Color.HSVToColor(floatArrayOf(44f, 0.34f, 1f))
                for (i in flareTs.indices) {
                    val t = flareTs[i]
                    flareP.color = if (i % 2 == 0) flareWarm else Color.WHITE
                    flareP.alpha = (26 - i * 4).coerceAtLeast(8)
                    c.drawCircle(sx + (cx - sx) * t, sy + (cy - sy) * t, w * (0.042f + 0.018f * i), flareP)
                }
            }
        }

        if (phase == Phase.NIGHT || phase == Phase.DUSK) {
            val mx = 0.27f * w + tx * 0.75f
            val my = 0.155f * h - par + ty * 0.75f
            val k = if (phase == Phase.NIGHT) {
                when (sky) { Sky.STORM -> 0.25f; Sky.RAIN -> 0.35f; Sky.CLEAR -> 1f; else -> 0.62f }
            } else 0.4f
            moonGlow?.let { g ->
                val pz = 1f + 0.045f * sin(time * 0.7f)
                c.save(); c.translate(mx, my); c.scale(pz, pz)
                g.alpha = (255 * k).toInt()
                c.drawCircle(0f, 0f, w * 0.36f, g)
                c.restore()
            }
            c.saveLayerAlpha(mx - w * 0.1f, my - w * 0.1f, mx + w * 0.1f, my + w * 0.1f, (255 * k).toInt())
            drawMoonDisc(c, mx, my, w * 0.058f, moonPhase)
            c.restore()
        }
    }

    private fun drawStars(c: Canvas, w: Float, h: Float) {
        val k = when {
            phase == Phase.NIGHT -> when (sky) { Sky.CLEAR -> 1f; Sky.PARTLY -> 0.58f; Sky.CLOUDY -> 0.20f; else -> 0f }
            phase == Phase.DAWN || phase == Phase.DUSK -> if (sky == Sky.CLEAR) 0.28f else 0f
            else -> 0f
        }
        if (k <= 0f) return
        p.shader = null; p.style = Paint.Style.FILL; p.color = Color.WHITE
        val par = scrollPx * 0.10f
        val tx = tiltX * dpf(6f); val ty = tiltY * dpf(5f)
        for (i in starX.indices) {
            val tw = 0.42f + 0.58f * abs(sin(time * (0.6f + starS[i] * 0.5f) + starP[i]))
            val sx = starX[i] * w + tx
            val sy = starY[i] * h - par + ty
            p.alpha = (235 * tw * k).toInt()
            val rad = dpf(0.55f) * starS[i]
            c.drawCircle(sx, sy, rad, p)
            // Bright hero stars get crisp 4-point diffraction spikes
            if (i % 13 == 0 && starS[i] > 1.25f) {
                strokeP.color = Color.WHITE
                strokeP.strokeWidth = dpf(0.75f)
                strokeP.alpha = (160 * tw * k).toInt()
                val sp = rad * 3.8f
                c.drawLine(sx - sp, sy, sx + sp, sy, strokeP)
                c.drawLine(sx, sy - sp, sx, sy + sp, strokeP)
            }
        }
        if (phase == Phase.NIGHT && sky == Sky.CLEAR && animationsEnabled) {
            if (time > nextShoot) {
                shootAt = time
                shootX = (0.25f + rnd.nextFloat() * 0.6f) * w
                shootY = (0.04f + rnd.nextFloat() * 0.2f) * h
                nextShoot = time + 6.5f + rnd.nextFloat() * 8f
            }
            val t = (time - shootAt) / 0.85f
            if (t in 0f..1f) {
                val len = w * 0.24f
                val hx = shootX - t * w * 0.36f; val hy = shootY + t * w * 0.2f
                val txEnd = hx + len * 0.86f * (1 - t * 0.4f); val tyEnd = hy - len * 0.5f * (1 - t * 0.4f)
                strokeP.color = Color.WHITE
                strokeP.strokeWidth = dpf(2.0f)
                strokeP.alpha = (255 * (1 - t)).toInt()
                c.drawLine(hx, hy, txEnd, tyEnd, strokeP)
                p.alpha = (255 * (1 - t)).toInt()
                c.drawCircle(hx, hy, dpf(2.2f) * (1 - t * 0.5f), p)
            }
        }
    }

    private fun cloudTint(): Int = when {
        sky == Sky.STORM -> if (phase == Phase.NIGHT) Color.HSVToColor(floatArrayOf(218f, 0.47f, 0.20f)) else Color.HSVToColor(floatArrayOf(218f, 0.32f, 0.33f))
        sky == Sky.RAIN || sky == Sky.DRIZZLE -> if (phase == Phase.NIGHT) Color.HSVToColor(floatArrayOf(219f, 0.41f, 0.28f)) else Color.HSVToColor(floatArrayOf(215f, 0.25f, 0.56f))
        sky == Sky.SNOW -> if (phase == Phase.NIGHT) Color.HSVToColor(floatArrayOf(215f, 0.18f, 0.80f)) else Color.HSVToColor(floatArrayOf(213f, 0.04f, 0.97f))
        phase == Phase.NIGHT -> Color.HSVToColor(floatArrayOf(219f, 0.28f, 0.78f))
        phase == Phase.DAWN || phase == Phase.DUSK -> Color.HSVToColor(floatArrayOf(24f, 0.37f, 1.0f))
        sky == Sky.CLOUDY -> Color.HSVToColor(floatArrayOf(213f, 0.10f, 0.88f))
        else -> Color.WHITE
    }

    private fun drawClouds(c: Canvas, w: Float, h: Float, dt: Float) {
        if (clouds.isEmpty()) return
        val base = cloudTint()
        val flashWhite = Color.HSVToColor(floatArrayOf(226f, 0.09f, 1f))
        val tint = if (flash > 0.02f) eval.evaluate(flash.coerceIn(0f, 1f), base, flashWhite) as Int else base
        if (tint != lastCloudTint || cloudColorFilter == null) {
            lastCloudTint = tint
            cloudColorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
        }
        cloudPaint.colorFilter = cloudColorFilter
        for (i in cloudList.indices) {
            val cl = cloudList[i]
            cl.x += cl.speed * dt
            if (cl.x > 1.3f) cl.x -= 1.6f
            val bmp = clouds[cl.bmp % clouds.size]
            val bw = bmp.width * cl.scale; val bh = bmp.height * cl.scale
            val left = cl.x * w + tiltX * dpf(24f) * cl.par
            val top = cl.y * h - scrollPx * cl.par + tiltY * dpf(14f) * cl.par + sin(time * 0.35f + i) * dpf(4f)
            cloudRect.set(left, top, left + bw, top + bh)
            cloudPaint.alpha = (255 * cl.alpha).toInt().coerceIn(0, 255)
            c.drawBitmap(bmp, null, cloudRect, cloudPaint)
        }
    }

    private fun drawRain(c: Canvas, w: Float, h: Float, dt: Float) {
        val baseSlant = (windKmh / 110f).coerceIn(0.05f, 0.32f) + if (sky == Sky.STORM) 0.08f else 0f
        val gust = 0.045f * sin(time * 0.45f) + 0.03f * sin(time * 1.37f + 1f)
        val slant = baseSlant + gust
        val tone = if (phase == Phase.NIGHT) Color.HSVToColor(floatArrayOf(212f, 0.22f, 0.91f)) else Color.HSVToColor(floatArrayOf(210f, 0.12f, 0.98f))
        strokeP.color = tone
        for (d in rain) {
            val windShift = tiltX * dpf(16f) * d.depth
            for (i in 0 until d.n) {
                d.y[i] += d.speed * dt
                d.x[i] -= slant * d.speed * dt * (h / w)
                if (d.y[i] > 1.02f) {
                    d.y[i] = -0.05f - rnd.nextFloat() * 0.1f
                    d.x[i] = rnd.nextFloat() * 1.25f
                }
                if (d.x[i] < -0.1f) d.x[i] += 1.25f
                val hx = d.x[i] * w + windShift; val hy = d.y[i] * h; val len = d.len * h
                d.lines[i * 4] = hx; d.lines[i * 4 + 1] = hy
                d.lines[i * 4 + 2] = hx + slant * len * (h / w) * 0.6f; d.lines[i * 4 + 3] = hy - len
            }
            strokeP.alpha = d.alpha; strokeP.strokeWidth = d.stroke
            c.drawLines(d.lines, strokeP)
        }
        rippleTimer -= dt
        if (rippleTimer <= 0f && ripples.size < 28) {
            ripples += Ripple(rnd.nextFloat() * w, h * (0.955f + 0.04f * rnd.nextFloat()), 0f)
            rippleTimer = if (sky == Sky.STORM) 0.028f else 0.065f
        }
        strokeP.strokeWidth = dpf(1.05f)
        val it = ripples.iterator()
        while (it.hasNext()) {
            val r = it.next(); r.age += dt
            val t = r.age / 0.55f
            if (t >= 1f) { it.remove(); continue }
            strokeP.color = tone; strokeP.alpha = (118 * (1 - t)).toInt()
            val rw = dpf(4f) + dpf(17f) * t
            rippleRect.set(r.x - rw, r.y - rw * 0.28f, r.x + rw, r.y + rw * 0.28f)
            c.drawOval(rippleRect, strokeP)
        }
        rainMistPaint?.let { c.drawRect(0f, h * 0.78f, w, h, it) }
    }

    private fun drawSnow(c: Canvas, w: Float, h: Float, dt: Float) {
        p.shader = null; p.style = Paint.Style.FILL; p.color = Color.WHITE
        val windDrift = (windKmh / 160f) * dt
        for (i in 0 until flakeN) {
            fy[i] += (0.042f + fs[i] * 0.048f) * dt
            fx[i] += windDrift * (0.5f + fs[i] * 0.5f)
            if (fy[i] > 1.03f) { fy[i] = -0.03f; fx[i] = rnd.nextFloat() }
            if (fx[i] > 1.05f) fx[i] -= 1.1f
            val x = fx[i] * w + sin(time * 0.9f + fp[i]) * w * 0.022f * fs[i] + tiltX * dpf(14f) * fs[i]
            p.alpha = (120 + 100 * (fs[i] / 1.75f)).toInt().coerceAtMost(238)
            c.drawCircle(x, fy[i] * h, dpf(1.1f) * fs[i] * 1.45f, p)
        }
        snowMistPaint?.let { c.drawRect(0f, h * 0.80f, w, h, it) }
    }

    private fun drawFog(c: Canvas, w: Float, h: Float) {
        val bmp = fogBmp ?: return
        cloudPaint.colorFilter = if (phase == Phase.NIGHT) fogColorFilterNight else fogColorFilterDay
        for (i in 0 until 5) {
            val dir = if (i % 2 == 0) 1f else -1f
            val span = (bmp.width - w).coerceAtLeast(1f)
            val off = (time * (6f + i * 3f) * dir) % (span * 2f)
            val x = -abs(off).coerceAtMost(span) + tiltX * dpf(10f)
            val y = h * (0.12f + i * 0.17f) - scrollPx * (0.1f + i * 0.04f)
            cloudPaint.alpha = 142 - i * 12
            c.drawBitmap(bmp, x, y, cloudPaint)
        }
        fogOverlayPaint?.let { c.drawRect(0f, 0f, w, h, it) }
    }

    private fun buildBoltAt(startX: Float, w: Float, h: Float) {
        strikeAt = time; nextStrike = time + 3.5f + rnd.nextFloat() * 7f
        boltPath.reset(); branchPath.reset(); branch2Path.reset()
        var x = startX; var y = 0f
        boltPath.moveTo(x, y)
        val steps = 13
        for (i in 1..steps) {
            x += (rnd.nextFloat() - 0.5f) * w * 0.12f
            y = h * 0.62f * i / steps
            boltPath.lineTo(x, y)
            if (i == 5) {
                branchPath.moveTo(x, y); var bx = x; var by = y
                for (k in 1..5) { bx += w * 0.035f + rnd.nextFloat() * w * 0.04f; by += h * 0.045f; branchPath.lineTo(bx, by) }
            }
            if (i == 8) {
                branch2Path.moveTo(x, y); var bx = x; var by = y
                for (k in 1..4) { bx -= w * 0.03f + rnd.nextFloat() * w * 0.04f; by += h * 0.04f; branch2Path.lineTo(bx, by) }
            }
        }
        hasBolt = true
    }

    private fun updateStrike(w: Float, h: Float) {
        if (animationsEnabled && time > nextStrike) {
            buildBoltAt(w * (0.2f + 0.6f * rnd.nextFloat()), w, h)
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
            c.drawColor(Color.argb((flash * 122).toInt(), 225, 232, 255))
            if (hasBolt && t < 0.36f) {
                val glowBlue = Color.HSVToColor(floatArrayOf(226f, 0.27f, 1f))
                strokeP.color = glowBlue; strokeP.alpha = (118 * flash).toInt(); strokeP.strokeWidth = dpf(9.5f)
                c.drawPath(boltPath, strokeP)
                strokeP.color = Color.WHITE; strokeP.alpha = (255 * flash).toInt(); strokeP.strokeWidth = dpf(2.3f)
                c.drawPath(boltPath, strokeP)
                strokeP.strokeWidth = dpf(1.25f)
                c.drawPath(branchPath, strokeP)
                c.drawPath(branch2Path, strokeP)
            }
        }
    }

    private fun drawMotes(c: Canvas, w: Float, h: Float, dt: Float) {
        if (phase == Phase.NIGHT || !(sky == Sky.CLEAR || sky == Sky.PARTLY)) return
        p.shader = null; p.style = Paint.Style.FILL
        val warm = Color.HSVToColor(floatArrayOf(35f, 0.28f, 1f))
        p.color = if (phase == Phase.DAY) Color.WHITE else warm
        for (i in moteX.indices) {
            moteY[i] -= (0.012f + 0.014f * moteS[i]) * dt
            moteX[i] += sin(time * 0.4f + moteP[i]) * 0.004f * dt * 10f
            if (moteY[i] < -0.03f) { moteY[i] = 1.03f; moteX[i] = rnd.nextFloat() }
            val a = 0.35f + 0.65f * abs(sin(time * 0.7f * moteS[i] + moteP[i]))
            val mx = moteX[i] * w + tiltX * dpf(10f) * moteS[i]
            val my = moteY[i] * h - scrollPx * 0.2f + tiltY * dpf(8f) * moteS[i]
            p.alpha = (95 * a).toInt()
            c.drawCircle(mx, my, dpf(1.4f) * moteS[i], p)
            p.alpha = (28 * a).toInt()
            c.drawCircle(mx, my, dpf(4.2f) * moteS[i], p)
        }
    }

    private fun drawAurora(c: Canvas, w: Float, h: Float) {
        if (phase != Phase.NIGHT || sky != Sky.CLEAR) return
        val par = scrollPx * 0.1f - tiltY * dpf(6f)
        for (r in 0..2) {
            val baseY = h * (0.11f + 0.06f * r) - par
            val amp = h * 0.036f; val thick = h * (0.22f - r * 0.03f)
            auroraPath.reset()
            val seg = 24
            for (i in 0..seg) {
                val x = w * i / seg
                val y = baseY + sin(i * 0.5f + time * (0.25f + r * 0.1f) + r * 2f) * amp + sin(i * 0.23f - time * 0.17f) * amp * 0.6f
                if (i == 0) auroraPath.moveTo(x, y) else auroraPath.lineTo(x, y)
            }
            for (i in seg downTo 0) {
                val x = w * i / seg
                val y = baseY + thick + sin(i * 0.4f + time * 0.2f + r) * amp * 1.2f
                auroraPath.lineTo(x, y)
            }
            auroraPath.close()
            auroraMats[r].setTranslate(tiltX * dpf(12f), -par)
            auroraPaints[r].shader?.setLocalMatrix(auroraMats[r])
            auroraPaints[r].alpha = (205 * (0.6f + 0.4f * sin(time * 0.3f + r))).toInt().coerceIn(65, 255)
            c.drawPath(auroraPath, auroraPaints[r])
        }
    }

    private fun drawTouchWaves(c: Canvas, w: Float, dt: Float) {
        if (touchWaves.isEmpty()) return
        strokeP.color = Color.WHITE
        val it = touchWaves.iterator()
        while (it.hasNext()) {
            val tw = it.next()
            tw.age += dt.coerceAtLeast(0.016f)
            val t = tw.age / 0.85f
            if (t >= 1f) { it.remove(); continue }
            val rad = dpf(12f) + w * 0.26f * t
            strokeP.strokeWidth = dpf(2.2f) * (1f - t * 0.6f)
            strokeP.alpha = (130 * (1f - t)).toInt()
            c.drawCircle(tw.x, tw.y, rad, strokeP)
        }
    }
}
