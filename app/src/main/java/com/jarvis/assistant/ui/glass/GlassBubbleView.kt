package com.jarvis.assistant.ui.glass

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The crystal lens that marks the selected dock tab.
 *
 * It is a drop of clear glass: it slides to the next tab like liquid (the leading edge runs ahead and overshoots, the trailing edge
 * follows, so it stretches while it travels and settles with a small wobble), and it swells when it is held or dragged.
 *
 * The refraction itself is not painted here. Every frame this view tells its parent [LiquidGlassLayout] where the lens is
 * ([LiquidGlassLayout.setLens]), and the parent's shader magnifies and bends the real backdrop inside that shape. This view only
 * paints what glass adds on top of that: a bright two-corner rim, an inner thickness band, a soft glint on each cap, a pool of
 * accent light at the bottom and a faint shadow. Everything stays clear; nothing is frosted or dome-shaded.
 *
 * Put it in the dock BEHIND the tab row, as the first child of the [LiquidGlassLayout]. It never covers the icons.
 */
class GlassBubbleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val inset = 4f * density

    private var left = 0f
    private var right = 0f
    private var restWidth = 1f
    private var shown = false
    private var target: View? = null
    private var springL: SpringF? = null
    private var springR: SpringF? = null
    private var gliding = false
    private var lastFrame = 0L
    private val frame = Runnable { step() }
    private var tint = 0

    // 0 = resting, 1 = held / being dragged: the lens swells, magnifies more and its rim brightens
    private val press = SpringF(0f, 0f, PRESS_K, SpringF.damping(PRESS_K, 0.62f))

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val caustic = Paint(Paint.ANTI_ALIAS_FLAG)
    private val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hairline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glintTop = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glintLow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private val tmp = RectF()
    private val arc = RectF()
    private val m = Matrix()

    // Unit-space shaders: built once, moved with a matrix as the lens travels.
    private var bodyShader: Shader? = null
    private var rimShader: Shader? = null
    private var bandShader: Shader? = null
    private var causticShader: Shader? = null

    /** Accent colour pooled softly at the bottom of the lens (kept faint). */
    fun setTint(color: Int) { tint = color; rebuild(); invalidate() }

    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val t = target ?: return@OnLayoutChangeListener
        if (!gliding) snapTo(t)
    }

    /** Moves the lens to [tab]. The first call places it without animation. */
    fun attachTo(tab: View?) {
        target?.removeOnLayoutChangeListener(layoutListener)
        target = tab
        if (tab == null) { hide(); return }
        tab.addOnLayoutChangeListener(layoutListener)
        if (tab.width == 0) return // placed by the layout listener once measured
        val l = edgeLeft(tab)
        val r = edgeRight(tab)
        if (!shown) snapTo(tab)
        else glideTo(l, r)
    }

    private var dragging = false

    /** The tab the lens currently marks (what it settles back on if a swipe is not completed). */
    fun currentTarget(): View? = target

    fun beginDrag() { dragging = true; grab(true) }

    fun endDrag() { dragging = false; grab(false) }

    /** The lens swells while a finger holds it (or drags it) and eases back when released. */
    fun grab(on: Boolean) {
        if (!shown) return
        press.target = if (on) 1f else 0f
        kick()
    }

    /**
     * Follows a finger: the lens centre is pulled towards [centerX] by the same two edge springs as a normal glide, so it
     * trails the finger with a liquid lag, stretches when you move fast, and keeps its speed when you let go.
     */
    fun dragTo(centerX: Float) {
        if (!shown) return
        val w = restWidth
        glideTo(centerX - w / 2f, centerX + w / 2f)
    }

    /** Glides back to the tab it marks. */
    fun settle() {
        val t = target ?: return
        glideTo(edgeLeft(t), edgeRight(t))
    }

    fun hide() {
        shown = false
        press.value = 0f; press.target = 0f; press.velocity = 0f
        pushLens(0f, 0f, 0f, 0f, 0f, 1f)
        (parent as? View)?.invalidate()
        animate().alpha(0f).setDuration(140).start()
    }

    private fun edgeLeft(t: View) = ((t.parent as? View)?.left ?: 0) + t.left + 2f * density
    private fun edgeRight(t: View) = ((t.parent as? View)?.left ?: 0) + t.right - 2f * density

    private fun snapTo(t: View) {
        left = edgeLeft(t); right = edgeRight(t); restWidth = max(1f, right - left)
        if (!shown) { shown = true; animate().cancel(); alpha = 1f }
        invalidate()
        (parent as? View)?.invalidate()
    }

    private fun glideTo(newL: Float, newR: Float) {
        val toRight = (newL + newR) > (left + right)
        restWidth = max(1f, newR - newL)
        // Two springs, one per edge: the leading edge is stiff and overshoots a little, the trailing edge is soft and
        // lags behind, so the lens stretches as it travels and then pulls itself together. A tap during a glide
        // keeps the current speed of both edges, so the motion never jerks.
        val kLead = 520f
        val kTrail = 230f
        val lead = SpringF.damping(kLead, 0.66f)
        val trail = SpringF.damping(kTrail, 0.8f)
        val oldVl = springL?.velocity ?: 0f
        val oldVr = springR?.velocity ?: 0f
        springL = SpringF(left, newL, if (toRight) kTrail else kLead, if (toRight) trail else lead).also { it.velocity = oldVl }
        springR = SpringF(right, newR, if (toRight) kLead else kTrail, if (toRight) lead else trail).also { it.velocity = oldVr }
        gliding = true
        kick()
    }

    private var running = false

    private fun kick() {
        if (running) return
        running = true
        lastFrame = SystemClock.uptimeMillis()
        postOnAnimation(frame)
    }

    private fun step() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrame) / 1000f).coerceIn(0.001f, 0.033f)
        lastFrame = now
        press.step(dt)
        var moving = false
        val l = springL
        val r = springR
        if (gliding && l != null && r != null) {
            l.step(dt); r.step(dt)
            if (l.atRest(0.05f) && r.atRest(0.05f)) {
                left = l.target; right = r.target
                gliding = false
            } else {
                left = l.value; right = r.value
                moving = true
            }
        }
        val pressing = !press.atRest(0.002f)
        if (!pressing) press.value = press.target
        invalidate()
        // The dock glass re-draws in the same frame, so the refracting lens and the painted rim never drift apart.
        (parent as? View)?.invalidate()
        if (moving || pressing) postOnAnimation(frame) else running = false
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        rebuild()
        target?.let { if (it.width > 0) snapTo(it) }
    }

    private fun rebuild() {
        if (height <= 0) return
        // With the shader (Android 13+) the lens magnifies the real backdrop, so its body stays clear. Without it the body
        // carries the glass look itself, a little milkier.
        val shaderLens = android.os.Build.VERSION.SDK_INT >= 33
        bodyShader = LinearGradient(
            0f, 0f, 0f, 1f,
            if (shaderLens) intArrayOf(0x26FFFFFF, 0x05FFFFFF, 0x1CFFFFFF) else intArrayOf(0x52FFFFFF, 0x1AFFFFFF, 0x38FFFFFF),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        // Bright top-left, a softer bounce bottom-right, clear in between: the two-corner specular of real thick glass.
        rimShader = LinearGradient(
            0f, 0f, 1f, 1f,
            intArrayOf(0xF5FFFFFF.toInt(), 0x40FFFFFF, 0x14FFFFFF, 0x40FFFFFF, 0xCCFFFFFF.toInt()),
            floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f), Shader.TileMode.CLAMP
        )
        bandShader = LinearGradient(
            0f, 0f, 1f, 1f,
            intArrayOf(0x3CFFFFFF, 0x08FFFFFF, 0x00FFFFFF, 0x08FFFFFF, 0x30FFFFFF),
            floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f), Shader.TileMode.CLAMP
        )
        val pool = if (tint != 0) Color.argb(0x78, Color.red(tint), Color.green(tint), Color.blue(tint)) else 0x55FFFFFF
        causticShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(pool, (pool and 0x00FFFFFF) or 0x2A000000, 0x00FFFFFF), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        shadowPaint.color = if (tint != 0) Color.argb(0x2A, Color.red(tint), Color.green(tint), Color.blue(tint)) else 0x18203048
        hairline.strokeWidth = 1.0f * density
        hairline.color = if (tint != 0) Color.argb(0x40, Color.red(tint), Color.green(tint), Color.blue(tint)) else 0x26203048
        rim.strokeWidth = 1.8f * density
        band.strokeWidth = 3.8f * density
        glintTop.strokeWidth = 2.4f * density
        glintTop.color = 0xECFFFFFF.toInt()
        glintLow.strokeWidth = 1.8f * density
        glintLow.color = 0x9CFFFFFF.toInt()
    }

    private fun pushLens(cx: Float, cy: Float, hw: Float, hh: Float, amount: Float, zoom: Float) {
        (parent as? LiquidGlassLayout)?.setLens(cx, cy, hw, hh, amount, zoom)
    }

    override fun onDraw(canvas: Canvas) {
        if (!shown || right <= left || height == 0) return
        val p = press.value.coerceIn(0f, 1.2f)
        val h = height - 2 * inset
        // Stretch while travelling => the blob gets thinner (volume is kept roughly constant).
        val stretch = ((right - left) / restWidth).coerceIn(0.85f, 2.0f)
        val vs = 1f / sqrt(stretch)
        val swell = 1f + 0.07f * p
        val hh = min(h * min(vs, 1.08f) * swell, height - 2f * density)
        val cy = height / 2f
        val cx = (left + right) / 2f
        val ww = (right - left) * (1f + 0.05f * p)
        rect.set(cx - ww / 2f, cy - hh / 2f, cx + ww / 2f, cy + hh / 2f)
        val r = hh / 2f
        val w = rect.width()

        // The real work: tell the dock glass where the lens is, so it magnifies and refracts the backdrop inside this shape.
        pushLens(cx, cy, w / 2f, hh / 2f, 1f, 1.22f + 0.18f * p)

        // faint shadow: the lens sits on the glass, it does not float away from it
        for (i in 3 downTo 1) {
            val g = i * 1.1f * density
            tmp.set(rect.left - g * 0.4f, rect.top + g * 0.5f, rect.right + g * 0.4f, rect.bottom + g)
            val rr = tmp.height() / 2f
            canvas.drawRoundRect(tmp, rr, rr, shadowPaint)
        }

        // clear body: a hint of light at the top and bottom, nothing in the middle
        m.reset(); m.setScale(1f, hh); m.postTranslate(0f, rect.top)
        bodyShader?.setLocalMatrix(m); body.shader = bodyShader
        canvas.drawRoundRect(rect, r, r, body)

        // pool of accent light at the bottom of the lens
        m.reset(); m.setScale(w * 0.40f, hh * 0.55f); m.postTranslate(cx, rect.bottom - hh * 0.02f)
        causticShader?.setLocalMatrix(m); caustic.shader = causticShader
        caustic.alpha = (200 + 55 * p).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, r, r, caustic)

        // inner thickness band, then the bright rim
        m.reset(); m.setScale(w, hh); m.postTranslate(rect.left, rect.top)
        bandShader?.setLocalMatrix(m); band.shader = bandShader
        rimShader?.setLocalMatrix(m); rim.shader = rimShader
        val bi = 1.6f * density + band.strokeWidth / 2f
        tmp.set(rect.left + bi, rect.top + bi, rect.right - bi, rect.bottom - bi)
        val bandR = max(0f, r - bi)
        canvas.drawRoundRect(tmp, bandR, bandR, band)

        rim.alpha = (225 + 30 * p).toInt().coerceIn(0, 255)
        val ri = rim.strokeWidth / 2f
        tmp.set(rect.left + ri, rect.top + ri, rect.right - ri, rect.bottom - ri)
        val rimR = max(0f, r - ri)
        canvas.drawRoundRect(tmp, rimR, rimR, rim)

        tmp.set(rect.left - hairline.strokeWidth / 2f, rect.top - hairline.strokeWidth / 2f, rect.right + hairline.strokeWidth / 2f, rect.bottom + hairline.strokeWidth / 2f)
        canvas.drawRoundRect(tmp, r + hairline.strokeWidth / 2f, r + hairline.strokeWidth / 2f, hairline)

        // glints: a bright crescent on the top-left cap, a small one on the bottom-right cap
        val gi = 4.2f * density
        val d = max(1f, hh - 2f * gi)
        arc.set(rect.left + gi, rect.top + gi, rect.left + gi + d, rect.bottom - gi)
        canvas.drawArc(arc, 198f, 58f, false, glintTop)
        arc.set(rect.right - gi - d, rect.top + gi, rect.right - gi, rect.bottom - gi)
        canvas.drawArc(arc, 22f, 44f, false, glintLow)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frame)
        running = false
        gliding = false
        pushLens(0f, 0f, 0f, 0f, 0f, 1f)
        target?.removeOnLayoutChangeListener(layoutListener)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val PRESS_K = 320f
    }
}
