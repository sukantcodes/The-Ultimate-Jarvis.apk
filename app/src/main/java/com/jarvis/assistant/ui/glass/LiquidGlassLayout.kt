package com.jarvis.assistant.ui.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Liquid glass container (native port of the ReactBits "Glass Surface" prism look).
 *
 * The glass is painted as THIS view's own background (onDraw runs before the children are drawn), so your content
 * (text, icons, buttons) is always on top of it and is never covered. Only thin rim strokes are drawn after the
 * children, and they sit on the very edge.
 *
 *  - live capture of what is behind the view, downscaled (= blur)
 *  - API 33+: AGSL shader adds a 5/9-tap blur, edge refraction and the per-channel (R/G/B) dispersion
 *  - below 33: frosted capture + veil
 */
class LiquidGlassLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var cornerRadiusPx = 28f * density
    private var blurDp = 10f
    private var distortion = -220f
    private var redOffset = 0f
    private var greenOffset = 28f
    private var blueOffset = 56f
    private var refractionDp = 14f
    private var bezelDp = 18f
    private var veil = 0.10f
    private var prism = true
    private var autoRefresh = true
    private var refreshFps = 30
    private var sourceId = View.NO_ID

    private var source: View? = null

    /** True when Liquid Glass is off in Settings and this layout is not the locked dock: it is then just a plain container. */
    private var plain = false

    /** The locked dock bar never changes with the theme. */
    private var lockedGlass = false

    /** True = transparent lens glass (magnifies and refracts what is behind it). The Chatbox surfaces turn this off. */
    private var lens = true

    /** True for the Chatbox surfaces: they keep the classic glass and ignore the new optics. */
    private var classic = false

    // capture: three rotating buffers. The render thread may still be reading the previous frame's capture while the next one is
    // being drawn; writing into the same bitmap (erase, then redraw) is what made the glass flash. Each capture goes to its own buffer.
    private val bmps = arrayOfNulls<Bitmap>(BUFFERS)
    private val canvases = arrayOfNulls<Canvas>(BUFFERS)
    private val glassShaders = arrayOfNulls<Shader>(BUFFERS)
    private var cur = 0
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mine = IntArray(2)
    private val theirs = IntArray(2)
    private var hasShader = false

    /** Smoothed cost (ms) of one backdrop capture. The refresh rate backs off when the screen behind is expensive to draw. */
    private var captureCostMs = 0f

    // The selected-tab lens (see setLens): a region inside the pane that magnifies and bends the backdrop on its own.
    private var lensCx = 0f
    private var lensCy = 0f
    private var lensHw = 1f
    private var lensHh = 1f
    private var lensAmount = 0f
    private var lensZoomValue = 1f

    // decoration
    private val innerRect = RectF()
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimRect = RectF()
    private val fullRect = RectF()
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val veilPaint = Paint()
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fringePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.LiquidGlassLayout)
        cornerRadiusPx = a.getDimension(R.styleable.LiquidGlassLayout_lgCornerRadius, cornerRadiusPx)
        blurDp = a.getFloat(R.styleable.LiquidGlassLayout_lgBlur, blurDp)
        distortion = a.getFloat(R.styleable.LiquidGlassLayout_lgDistortionScale, distortion)
        redOffset = a.getFloat(R.styleable.LiquidGlassLayout_lgRedOffset, redOffset)
        greenOffset = a.getFloat(R.styleable.LiquidGlassLayout_lgGreenOffset, greenOffset)
        blueOffset = a.getFloat(R.styleable.LiquidGlassLayout_lgBlueOffset, blueOffset)
        refractionDp = a.getFloat(R.styleable.LiquidGlassLayout_lgRefraction, refractionDp)
        bezelDp = a.getFloat(R.styleable.LiquidGlassLayout_lgBezel, bezelDp)
        veil = a.getFloat(R.styleable.LiquidGlassLayout_lgVeil, veil)
        prism = a.getBoolean(R.styleable.LiquidGlassLayout_lgPrism, prism)
        autoRefresh = a.getBoolean(R.styleable.LiquidGlassLayout_lgAutoRefresh, autoRefresh)
        refreshFps = a.getInt(R.styleable.LiquidGlassLayout_lgRefreshFps, refreshFps)
        sourceId = a.getResourceId(R.styleable.LiquidGlassLayout_lgSource, View.NO_ID)
        val locked = a.getBoolean(R.styleable.LiquidGlassLayout_lgLocked, false)
        lens = a.getBoolean(R.styleable.LiquidGlassLayout_lgLens, true)
        classic = a.getBoolean(R.styleable.LiquidGlassLayout_lgClassic, false)
        val plainBg = a.getResourceId(R.styleable.LiquidGlassLayout_lgPlainBackground, 0)
        val plainElevation = a.getDimension(R.styleable.LiquidGlassLayout_lgPlainElevation, 0f)
        a.recycle()
        lockedGlass = locked
        plain = !locked && GlassMode.plain()

        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false

        if (plain) {
            if (plainBg != 0) background = androidx.core.content.ContextCompat.getDrawable(context, plainBg)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            elevation = plainElevation
        } else {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                }
            }
            elevation = 4f * density
            if (Build.VERSION.SDK_INT >= 28) {
                // A faint, cool shadow: clear glass must not sit in a dark frame.
                outlineSpotShadowColor = 0x40203048
                outlineAmbientShadowColor = 0x26203048
            }
        }
    }

    // While one glass layout captures the screen, no glass layout draws itself (avoids recursion).
    override fun draw(canvas: Canvas) {
        if (capturing) return
        super.draw(canvas)
    }

    /** Runs BEFORE the children: the glass is the background of the content, never in front of it. */
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (plain || capturing || width == 0 || height == 0) return
        val next = (cur + 1) % BUFFERS
        val b = bmps[next]
        val bc = canvases[next]
        val src = source
        val r = min(cornerRadiusPx, min(width, height) / 2f)

        if (b != null && bc != null && src != null) {
            val t0 = System.nanoTime()
            captureBackdrop(src, b, bc)
            captureCostMs = captureCostMs * 0.7f + ((System.nanoTime() - t0) / 1_000_000f) * 0.3f
            cur = next
            if (Build.VERSION.SDK_INT >= 33 && hasShader) {
                glassPaint.shader = glassShaders[next]
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glassPaint)
            } else {
                val save = canvas.save()
                val clip = android.graphics.Path().apply { addRoundRect(fullRect, r, r, android.graphics.Path.Direction.CW) }
                canvas.clipPath(clip)
                canvas.drawBitmap(b, null, fullRect, bmpPaint)
                canvas.restoreToCount(save)
                canvas.drawRoundRect(fullRect, r, r, veilPaint)
            }
        } else {
            // No backdrop yet (first frame): a deep, theme-tinted frosted pane — never an empty hole or black box.
            fallbackPaint.color = com.jarvis.assistant.ui.chat.ChatThemeColors.opaqueThemeBase(context)
            fallbackPaint.alpha = 228
            canvas.drawRoundRect(fullRect, r, r, fallbackPaint)
            veilPaint.alpha = 60
            canvas.drawRoundRect(fullRect, r, r, veilPaint)
        }
        // soft light across the upper half - still behind the content
        canvas.drawRoundRect(rimRect, r, r, sheenPaint)
    }

    /** Runs AFTER the children: only hairline strokes on the very edge. */
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (plain || width == 0 || height == 0) return
        val r = min(cornerRadiusPx, min(width, height) / 2f)
        if (lockedGlass) {
            // The glass has crystal thickness: a soft inner band plus a subtle accent refraction glow just inside the bright rim.
            val ri = max(0f, r - 2.6f * density)
            canvas.drawRoundRect(innerRect, ri, ri, auraPaint)
            canvas.drawRoundRect(innerRect, ri, ri, innerPaint)
        }
        canvas.drawRoundRect(rimRect, r, r, edgePaint)
    }

    /** Rebuilds the crystal rim/aura/shader tints immediately when the app theme changes. */
    fun refreshTheme() {
        if (plain || width <= 0 || height <= 0) return
        applyCrystalShaders(width, height)
        invalidate()
    }

    /**
     * Places a crystal lens inside the pane. [cx], [cy], [halfW], [halfH] are in this view's pixels; [amount] is 0 (off) to 1 (full).
     * The backdrop inside it is magnified by [zoom] and bent at the lens rim. Needs Android 13+; below that it is ignored.
     */
    fun setLens(cx: Float, cy: Float, halfW: Float, halfH: Float, amount: Float, zoom: Float) {
        lensCx = cx; lensCy = cy
        lensHw = max(1f, halfW); lensHh = max(1f, halfH)
        lensAmount = amount.coerceIn(0f, 1f)
        lensZoomValue = zoom.coerceIn(1f, 2f)
        if (Build.VERSION.SDK_INT >= 33 && hasShader) {
            for (s in glassShaders) applyLens(s)
        }
    }

    @RequiresApi(33)
    private fun applyLens(s: Shader?) {
        val sh = s as? RuntimeShader ?: return
        val m = min(lensHw, lensHh)
        sh.setFloatUniform("lensBox", lensCx, lensCy, lensHw, lensHh)
        sh.setFloatUniform("lensRadius", m)
        sh.setFloatUniform("lensAmt", lensAmount)
        sh.setFloatUniform("lensZoom", lensZoomValue)
        sh.setFloatUniform("lensBezel", m * 0.5f)
        sh.setFloatUniform("lensStrength", m * 0.5f)
    }

    private fun captureBackdrop(src: View, b: Bitmap, bc: Canvas) {
        getLocationOnScreen(mine)
        src.getLocationOnScreen(theirs)
        // Prefill with the opaque theme canvas: the fragment root behind the glass is
        // transparent, so an erased-transparent bitmap composites as a pure-black slab.
        b.eraseColor(com.jarvis.assistant.ui.chat.ChatThemeColors.opaqueThemeBase(context))
        bc.save()
        bc.scale(b.width / width.toFloat(), b.height / height.toFloat())
        bc.translate((theirs[0] - mine[0]).toFloat(), (theirs[1] - mine[1]).toFloat())
        capturing = true
        try { src.draw(bc) } catch (_: Throwable) { } finally { capturing = false }
        bc.restore()
    }

    // Default: refresh the backdrop at ~30 fps from a timer (cheap; 90/120 Hz phones would otherwise capture twice as often).
    private val tick = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            val visible = isShown
            if (autoRefresh && visible && !capturing && !AuroraClock.quiet && onScreen()) invalidate()
            // 30 fps normally; when each capture is expensive (a busy chat streaming and animating) it spaces them out so the
            // list keeps its frames. The backdrop is heavily blurred, so a lower refresh there is not visible.
            val gap = if (visible) maxOf(33L, (captureCostMs * 6f).toLong()).coerceAtMost(130L) else 250L
            postDelayed(this, gap)
        }
    }

    // Locked refresh (lgRefreshFps above 30, used by the dock): one capture per display frame on 60 and 90 Hz
    // screens, and every second frame on faster ones, so the glass always updates at a steady 60 or 90 and never at 30.
    private var frameStep = 1
    private var frameCount = 0
    private val frameTick = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isAttachedToWindow) return
            if (!isShown) {
                // Off screen: stop spending frames, look again shortly.
                postDelayed({ if (isAttachedToWindow) startLockedRefresh() }, 250L)
                return
            }
            // The dock keeps a full-rate backdrop unless capturing it gets costly; then it halves, never lower than ~22 fps.
            val step = maxOf(frameStep, Math.ceil((captureCostMs / 5f).toDouble()).toInt()).coerceAtMost(4 * frameStep)
            if (frameCount++ % step == 0 && autoRefresh && !capturing && !AuroraClock.quiet && onScreen()) invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val visibleRect = android.graphics.Rect()

    /** False while the pane is slid fully off screen or faded out (the tucked dock): capturing then changes no pixel. */
    private fun onScreen(): Boolean = alpha > 0f && getGlobalVisibleRect(visibleRect)

    private fun startLockedRefresh() {
        val displayHz = display?.refreshRate ?: 60f
        // 60 Hz -> every frame (60); 90 Hz -> every frame (90); 120 Hz -> every second frame (60); 144 Hz -> every second (72).
        frameStep = max(1, Math.ceil((displayHz / 90f - 0.05f).toDouble()).toInt())
        frameCount = 0
        Choreographer.getInstance().removeFrameCallback(frameTick)
        Choreographer.getInstance().postFrameCallback(frameTick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (plain) return
        source = if (sourceId != View.NO_ID) rootView.findViewById(sourceId) else rootView
        removeCallbacks(tick)
        if (refreshFps > 30) startLockedRefresh() else post(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        Choreographer.getInstance().removeFrameCallback(frameTick)
        source = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (plain || w <= 0 || h <= 0) return
        fullRect.set(0f, 0f, w.toFloat(), h.toFloat())
        val inset = 0.6f * density
        rimRect.set(inset, inset, w - inset, h - inset)

        // Sharper than before (a clear lens shows detail): about 130k pixels per capture, never below the old 0.15 scale.
        val scale = kotlin.math.sqrt(130_000f / (w.toFloat() * h.toFloat())).coerceIn(BACKDROP_SCALE, 0.40f)
        for (i in 0 until BUFFERS) {
            try {
                val nb = Bitmap.createBitmap(
                    max(1, (w * scale).toInt()), max(1, (h * scale).toInt()), Bitmap.Config.ARGB_8888
                )
                bmps[i] = nb
                canvases[i] = Canvas(nb)
            } catch (_: OutOfMemoryError) {
                // Low memory: keep the frosted pane (no live backdrop) instead of crashing.
                bmps[i] = null
                canvases[i] = null
            }
            glassShaders[i] = null
        }
        cur = 0

        applyCrystalShaders(w, h)
    }

    private fun applyCrystalShaders(w: Int, h: Int) {
        val accent = runCatching { ThemeManager.getThemeAccentColor() }.getOrDefault(Color.WHITE)
        val secondary = runCatching { ThemeManager.getThemeSecondaryColor() }.getOrDefault(accent)
        if (lockedGlass) {
            // Crystal dock: crisp multi-corner prism specular rim, internal accent refraction scatter, and subtle edge luminance.
            sheenPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.62f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(Color.WHITE, 0x28),
                    ColorUtils.setAlphaComponent(accent, 0x10),
                    0x00FFFFFF
                ),
                floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP
            )
            edgePaint.strokeWidth = 1.65f * density
            edgePaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    0xFAFFFFFF.toInt(),
                    ColorUtils.setAlphaComponent(accent, 0x8C),
                    0x2AFFFFFF,
                    ColorUtils.setAlphaComponent(secondary, 0x7A),
                    0xDCFFFFFF.toInt()
                ),
                floatArrayOf(0f, 0.28f, 0.50f, 0.72f, 1f), Shader.TileMode.CLAMP
            )
            auraPaint.strokeWidth = 5.5f * density
            auraPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 0x42),
                    ColorUtils.setAlphaComponent(Color.WHITE, 0x14),
                    ColorUtils.setAlphaComponent(secondary, 0x38)
                ),
                floatArrayOf(0f, 0.50f, 1f), Shader.TileMode.CLAMP
            )
            innerPaint.strokeWidth = 3.0f * density
            innerPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(0x4CFFFFFF, 0x10FFFFFF, 0x04FFFFFF, 0x10FFFFFF, 0x3CFFFFFF),
                floatArrayOf(0f, 0.30f, 0.50f, 0.72f, 1f), Shader.TileMode.CLAMP
            )
            val ii = 2.6f * density
            innerRect.set(ii, ii, w - ii, h - ii)
            if (Build.VERSION.SDK_INT >= 28) {
                outlineSpotShadowColor = ColorUtils.setAlphaComponent(accent, 0x55)
                outlineAmbientShadowColor = ColorUtils.setAlphaComponent(secondary, 0x33)
            }
        } else {
            sheenPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.5f,
                intArrayOf(0x16FFFFFF, 0x06FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            edgePaint.strokeWidth = 1.1f * density
            edgePaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(0xD8FFFFFF.toInt(), 0x22FFFFFF, 0x10FFFFFF, 0x70FFFFFF),
                floatArrayOf(0f, 0.38f, 0.62f, 1f), Shader.TileMode.CLAMP
            )
        }
        veilPaint.color = Color.argb(((if (lockedGlass) effectiveVeil() else maxOf(effectiveVeil(), GlassStyle.frost() * 1.4f)) * 255).toInt().coerceIn(0, 255), 255, 255, 255)
        fringePaint.strokeWidth = 1f * density

        hasShader = false
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                for (i in 0 until BUFFERS) glassShaders[i] = buildGlassShader(bmps[i]!!, w, h)
                hasShader = true
            } catch (_: Throwable) { hasShader = false }
        }
    }

    @RequiresApi(33)
    private fun effectiveVeil(): Float = if (lens) veil * LENS_VEIL_FACTOR else veil

    /** Glass refracts at its edge but never magnifies what is behind it. */
    @Suppress("UNUSED_PARAMETER")
    /** White frost: every pane (except the locked dock) carries the same clear white glass tone. */
    private fun frostAmount(): Float =
        if (lockedGlass) effectiveVeil() * 0.42f else maxOf(effectiveVeil() * 0.25f, GlassStyle.frost())

    private fun lensZoom(crystal: Boolean): Float = 1f

    @RequiresApi(33)
    private fun buildGlassShader(b: Bitmap, w: Int, h: Int): Shader {
        val content = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(w / b.width.toFloat(), h / b.height.toFloat()) })
        }
        val shader = GlassOptics.compile(classic, lockedGlass).shader
        shader.setInputShader("content", content)
        val ds = if (distortion == 0f) -1f else distortion
        val norm = abs(ds)
        shader.setFloatUniform("size", w.toFloat(), h.toFloat())
        shader.setFloatUniform("radius", min(cornerRadiusPx, min(w, h) / 2f))
        shader.setFloatUniform("bezel", min(bezelDp * density, min(w, h) / 2f))
        shader.setFloatUniform("strength", refractionDp * density * (if (lens) LENS_REFRACTION_BOOST else 1f))
        // Clear crystal glass: crisp sampling + subtle chromatic dispersion along beveled edges.
        shader.setFloatUniform("blur", (if (lockedGlass) min(blurDp, 3.5f) * 0.14f else 0.7f) * density)
        if (lockedGlass) {
            val rOff = (1f - redOffset / norm * 0.16f).coerceIn(0.88f, 1.14f)
            val gOff = (1f - greenOffset / norm * 0.16f).coerceIn(0.88f, 1.14f)
            val bOff = (1f - blueOffset / norm * 0.16f).coerceIn(0.88f, 1.14f)
            shader.setFloatUniform("chroma", rOff, gOff, bOff)
        } else {
            shader.setFloatUniform("chroma", 1.0f, 0.97f, 0.94f)
        }
        val accent = runCatching { ThemeManager.getThemeAccentColor() }.getOrDefault(Color.WHITE)
        shader.setFloatUniform("glowBoost", if (lockedGlass) 1f else 0f)
        shader.setFloatUniform("glowColor", Color.red(accent) / 255f, Color.green(accent) / 255f, Color.blue(accent) / 255f)
        // Transparent lens glass everywhere except the Chatbox: almost no veil, a magnified view and stronger edge refraction.
        val crystalHere = !lockedGlass && CrystalTheme.active()
        shader.setFloatUniform("veil", frostAmount())
        shader.setFloatUniform("zoom", lensZoom(crystalHere))
        applyLens(shader)
        return shader
    }

    companion object {
        /** Backdrop is captured at ~1/7 size: cheap, and already most of the blur. */
        private const val BACKDROP_SCALE = 0.15f

        private const val BUFFERS = 3

        /** Lens glass: how much it magnifies, how much of the white veil is kept, extra edge bend, and how much blur is kept. */
        internal const val LENS_ZOOM = 1.22f
        internal const val LENS_VEIL_FACTOR = 0.3f
        internal const val LENS_REFRACTION_BOOST = 1.3f
        internal const val LENS_BLUR_FACTOR = 0.6f

        @Volatile private var capturing = false

        /** True while a glass layout is copying the screen behind it; overlays use it to stay out of that copy. */
        internal fun isCapturing(): Boolean = capturing

        /** Runs [block] with every glass layout switched off, so a snapshot of the screen never contains nested glass captures. */
        internal fun <T> whileCapturing(block: () -> T): T {
            val before = capturing
            capturing = true
            try { return block() } finally { capturing = before }
        }
    }
}
