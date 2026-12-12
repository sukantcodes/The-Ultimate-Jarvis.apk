package com.jarvis.assistant.ui.clay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.core.graphics.ColorUtils
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A real clay surface.
 *
 * Clay is a soft, inflated, matte material: it casts a wide soft shadow on one side and catches a soft glow on the other,
 * and its own edges are rounded so the lit side is bright and the far side is shaded. This drawable paints exactly that:
 *
 *  1. a soft dark shadow down-right and a soft light glow up-left (outer, dual shadow),
 *  2. a gently graded matte body,
 *  3. a bright inner edge on the lit side and a shaded inner edge on the far side (the puffy, inflated look),
 *  4. a faint top sheen and a hairline rim so the shape stays crisp.
 *
 * A pressed surface sinks: the outer shadows shrink and the inner light flips, so a tap feels like pushing into clay.
 * A well ([Role.INSET]) is the opposite of a raised surface and is used for text fields.
 *
 * The finished picture is rendered once per size and cached, so scrolling lists and chat bubbles cost one bitmap blit.
 * The shapes are drawn inside the view bounds (the shadow lives in a small margin around the body), so nothing is clipped
 * by a parent and no layout changes.
 */
class ClayDrawable(
    private val density: Float,
    private val role: Role,
    private val radiusPx: Float,
    private val tint: Int = 0,
    private val bleedBottom: Boolean = false,
    private val palette: ClayMode.Palette = ClayMode.palette() ?: ClayMode.paletteFor(ClayMode.Look.CLEAN_DARK)
) : Drawable() {

    /** How tall the clay stands. Sizes are dp for a 56dp tall surface and shrink for smaller ones. */
    enum class Role(
        val padDp: Float, val offsetDp: Float, val blurDp: Float, val innerOffsetDp: Float, val innerBlurDp: Float
    ) {
        /** Big cards and panels: the tallest clay. */
        RAISED(7f, 3.6f, 6f, 3f, 5f),
        /** Cards inside cards, rows, list items. */
        SOFT(5f, 2.5f, 4.2f, 2f, 3.4f),
        /** Buttons, chips, icon pods, badges: small, very puffy clay. */
        BUTTON(4.2f, 2.2f, 3.6f, 2.1f, 3f),
        /** Coloured pillow (primary buttons, user chat bubble). */
        ACCENT(5f, 2.6f, 4.2f, 2.4f, 3.4f),
        /** A pressed-in well: text fields, tracks. */
        INSET(1.5f, 0f, 1f, 3f, 4.6f)
    }

    /** True for the tallest clay (big cards and panels), so nested surfaces know to use softer clay. */
    val isRaised: Boolean get() = role == Role.RAISED

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = Rect()
    private var alphaValue = 255
    private var pressed = false
    private var enabledState = true

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() < 2 || b.height() < 2) return
        val bmp = bitmapFor(b.width(), b.height(), pressed && role != Role.INSET) ?: return
        paint.alpha = if (enabledState) alphaValue else alphaValue / 2
        dst.set(b)
        canvas.drawBitmap(bmp, null, dst, paint)
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        var nowPressed = false
        var nowEnabled = state.isEmpty() // before the view has given a state the surface counts as enabled
        for (s in state) {
            if (s == android.R.attr.state_pressed) nowPressed = true
            if (s == android.R.attr.state_enabled) nowEnabled = true
        }
        val changed = nowPressed != pressed || nowEnabled != enabledState
        pressed = nowPressed
        enabledState = nowEnabled
        return changed
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radiusPx)
        outline.alpha = 0f // the clay paints its own shadow, so the system must not add a second one
    }

    override fun setAlpha(alpha: Int) { alphaValue = alpha.coerceIn(0, 255); invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    // ---- rendering --------------------------------------------------------------------------------------------------

    private data class Key(
        val w: Int, val h: Int, val role: Role, val radius: Int, val tint: Int,
        val pressed: Boolean, val look: ClayMode.Look, val bleed: Boolean, val density: Int
    )

    private object Cache {
        private const val MAX_BYTES = 16 * 1024 * 1024
        val lru = object : LruCache<Key, Bitmap>(MAX_BYTES) {
            override fun sizeOf(key: Key, value: Bitmap): Int = value.allocationByteCount
        }
    }

    private fun bitmapFor(w: Int, h: Int, pressed: Boolean): Bitmap? {
        val key = Key(w, h, role, radiusPx.roundToInt(), tint, pressed, palette.look, bleedBottom, (density * 100).roundToInt())
        Cache.lru.get(key)?.let { return it }
        val made = try { render(w, h, pressed) } catch (_: Throwable) { null } ?: return null
        Cache.lru.put(key, made)
        return made
    }

    private fun render(w: Int, h: Int, pressed: Boolean): Bitmap? {
        // Very large surfaces are painted at half size: the shadows are soft, so nothing visible is lost.
        val s = if (w.toLong() * h > 1_100_000L) 0.5f else 1f
        val bw = max(1, (w * s).roundToInt())
        val bh = max(1, (h * s).roundToInt())
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        // Small surfaces get proportionally smaller effects, so a 40dp icon pod is not smothered in shadow.
        val ratio = min(1f, min(w, h) / (56f * density)).coerceAtLeast(0.55f)
        val k = density * s * ratio
        val pad = role.padDp * k
        val off = role.offsetDp * k
        val blur = max(1f, role.blurDp * k)
        val ioff = role.innerOffsetDp * k
        val iblur = max(1f, role.innerBlurDp * k)

        val body = RectF(pad, pad, bw - pad, bh - pad)
        val radius: Float
        if (bleedBottom) {
            // A bottom sheet: the body runs past the bottom edge so only the top corners show.
            radius = min(radiusPx * s, body.width() / 2f)
            body.bottom = bh + radius * 2f
        } else {
            radius = min(radiusPx * s, min(body.width(), body.height()) / 2f).coerceAtLeast(0f)
        }

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val inset = role == Role.INSET

        // 1. outer dual shadow
        if (!inset) {
            val o = if (pressed) off * 0.35f else off
            val b2 = if (pressed) blur * 0.6f else blur
            p.maskFilter = BlurMaskFilter(max(1f, b2), BlurMaskFilter.Blur.NORMAL)
            p.color = shadowColor()
            c.drawRoundRect(shifted(body, o, o), radius, radius, p)
            p.color = palette.outerLight
            c.drawRoundRect(shifted(body, -o, -o), radius, radius, p)
            p.maskFilter = null
        }

        // 2. body
        val (top0, bottom0) = bodyColors()
        val top = if (pressed) ColorUtils.blendARGB(top0, 0xFF000000.toInt(), if (palette.isLight) 0.04f else 0.10f) else top0
        val bottom = if (pressed) ColorUtils.blendARGB(bottom0, 0xFF000000.toInt(), if (palette.isLight) 0.03f else 0.10f) else bottom0
        p.shader = LinearGradient(body.left, body.top, body.left + body.width() * 0.35f, body.bottom, top, bottom, Shader.TileMode.CLAMP)
        c.drawRoundRect(body, radius, radius, p)
        p.shader = null

        // 3. inner light and shade, sheen: drawn on a layer and masked by the body shape so the edge stays anti-aliased
        val layer = c.saveLayer(0f, 0f, bw.toFloat(), bh.toFloat(), null)
        val sunk = pressed || inset
        p.maskFilter = BlurMaskFilter(iblur, BlurMaskFilter.Blur.NORMAL)
        val far = max(bw, bh).toFloat() * 2f
        val frame = Path()
        fun innerEdge(dx: Float, dy: Float, color: Int) {
            frame.reset()
            frame.fillType = Path.FillType.EVEN_ODD
            frame.addRect(-far, -far, far, far, Path.Direction.CW)
            frame.addRoundRect(shifted(body, dx, dy), radius, radius, Path.Direction.CW)
            p.color = color
            c.drawPath(frame, p)
        }
        if (!sunk) {
            innerEdge(ioff, ioff, palette.innerLight)                       // lit edge, top left
            innerEdge(-ioff, -ioff, palette.innerDark)                      // shaded edge, bottom right
        } else {
            innerEdge(ioff, ioff, palette.innerDark)                        // pushed in: the shade is on the lit side
            innerEdge(-ioff, -ioff, ColorUtils.setAlphaComponent(palette.innerLight, (android.graphics.Color.alpha(palette.innerLight) * 0.55f).toInt()))
        }
        p.maskFilter = null
        if (!sunk && android.graphics.Color.alpha(palette.sheen) > 0) {
            p.shader = LinearGradient(0f, body.top, 0f, body.top + min(body.height(), 4000f) * 0.5f, palette.sheen, 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawRoundRect(body, radius, radius, p)
            p.shader = null
        }
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        p.color = 0xFF000000.toInt()
        c.drawRoundRect(body, radius, radius, p)
        p.xfermode = null
        c.restoreToCount(layer)

        // 4. hairline rim
        if (!inset && android.graphics.Color.alpha(palette.rim) > 0) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = max(1f, 0.8f * density * s)
            p.color = palette.rim
            val half = p.strokeWidth / 2f
            c.drawRoundRect(RectF(body.left + half, body.top + half, body.right - half, body.bottom - half), max(0f, radius - half), max(0f, radius - half), p)
            p.style = Paint.Style.FILL
        }
        return bmp
    }

    private fun shifted(r: RectF, dx: Float, dy: Float) = RectF(r.left + dx, r.top + dy, r.right + dx, r.bottom + dy)

    private fun bodyColors(): Pair<Int, Int> = when {
        tint != 0 -> ClayMode.pillow(tint)
        role == Role.INSET -> palette.wellTop to palette.wellBottom
        else -> palette.bodyTop to palette.bodyBottom
    }

    /** Neutral clay casts the palette's shadow; coloured clay on a light theme casts a shadow of its own colour. */
    private fun shadowColor(): Int {
        if (tint == 0 || !palette.isLight) return palette.outerDark
        val deep = ColorUtils.blendARGB(tint, 0xFF000000.toInt(), 0.35f)
        return ColorUtils.setAlphaComponent(deep, 0x70)
    }

    companion object {
        /** A clay surface for [context]'s screen. Returns null when no clay theme is active. */
        fun of(
            context: Context,
            role: Role,
            radiusDp: Float,
            tint: Int = 0,
            bleedBottom: Boolean = false
        ): ClayDrawable? {
            val palette = ClayMode.palette() ?: return null
            val d = context.resources.displayMetrics.density
            return ClayDrawable(d, role, radiusDp * d, tint, bleedBottom, palette)
        }
    }
}
