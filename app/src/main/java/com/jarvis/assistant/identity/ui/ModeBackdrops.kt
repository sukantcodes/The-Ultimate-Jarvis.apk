package com.jarvis.assistant.identity.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.hud.HudMath
import kotlin.math.cos
import kotlin.math.max
import kotlin.random.Random

/**
 * Factory for the 8 bespoke, richly illustrated edge-to-edge window backdrops matching
 * (and extending) the craft of UltronBackdropDrawable and KyraaBackdropDrawable.
 *
 * Every color resolves dynamically from AIIdentityRegistry.palette(id) — zero static hex literals.
 */
object ModeBackdrops {
    fun forIdentity(id: AIIdentityId): Drawable = when (id) {
        AIIdentityId.JARVIS -> JarvisBackdrop(AIIdentityRegistry.palette(id))
        AIIdentityId.VISION -> VisionBackdrop(AIIdentityRegistry.palette(id))
        AIIdentityId.EDITH -> EdithBackdrop(AIIdentityRegistry.palette(id))
        AIIdentityId.ARES -> AresBackdrop(AIIdentityRegistry.palette(id))
        AIIdentityId.FRIDAY -> FridayBackdrop(AIIdentityRegistry.palette(id))
        AIIdentityId.K2 -> K2Backdrop(AIIdentityRegistry.palette(id))
        AIIdentityId.HAL -> HalBackdrop(AIIdentityRegistry.palette(id))
        AIIdentityId.VENOM -> VenomBackdrop(AIIdentityRegistry.palette(id))
        else -> JarvisBackdrop(AIIdentityRegistry.palette(id))
    }
}

private abstract class BaseModeBackdrop(protected val pal: AIIdentityPalette) : Drawable() {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    protected val path = Path()
    protected val rect = RectF()

    protected fun glow(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, alpha: Float) {
        paint.shader = RadialGradient(
            cx, cy, r.coerceAtLeast(1f),
            intArrayOf(HudMath.withAlpha(color, alpha), 0),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** JARVIS: sapphire arc-reactor vault with geodesic rings and blueprint axes. */
private class JarvisBackdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    private var specks: FloatArray = FloatArray(0)
    override fun onBoundsChange(bounds: Rect) {
        val rnd = Random(17)
        specks = FloatArray(42 * 3) { i ->
            when (i % 3) {
                0 -> rnd.nextFloat()
                1 -> rnd.nextFloat()
                else -> 0.5f + rnd.nextFloat() * 1.4f
            }
        }
    }
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.shader = LinearGradient(
            0f, 0f, w * 0.4f, h,
            intArrayOf(pal.surface, pal.background, pal.cardBg, pal.background),
            floatArrayOf(0f, 0.34f, 0.72f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        glow(canvas, w * 0.5f, h * 0.16f, w * 0.92f, pal.secondary, 0.22f)
        glow(canvas, w * 0.92f, h * 0.65f, w * 0.68f, pal.primary, 0.18f)
        glow(canvas, w * 0.08f, h * 0.92f, w * 0.72f, pal.accent, 0.16f)

        line.strokeWidth = 1.1f * u
        val cx = w * 0.5f; val cy = h * 0.22f
        for (i in 1..5) {
            line.color = HudMath.withAlpha(if (i % 2 == 0) pal.secondary else pal.primary, 0.10f - i * 0.014f)
            canvas.drawCircle(cx, cy, w * (0.20f + i * 0.14f), line)
        }
        line.color = HudMath.withAlpha(pal.primary, 0.08f)
        canvas.drawLine(0f, cy, w, cy, line)
        canvas.drawLine(cx, 0f, cx, h, line)

        var i = 0
        while (i + 2 < specks.size) {
            paint.color = HudMath.withAlpha(if (i % 6 == 0) pal.secondary else pal.textPrimary, 0.22f)
            canvas.drawCircle(specks[i] * w, specks[i + 1] * h, 1.5f * u * specks[i + 2], paint)
            i += 3
        }
    }
}

/** VISION: pearl-silver crystalline gallery with diagonal light shafts & faceted tessellation. */
private class VisionBackdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(pal.cardBg, pal.background, pal.surface, pal.background),
            floatArrayOf(0f, 0.36f, 0.70f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        glow(canvas, w * 0.5f, h * 0.14f, w * 0.85f, pal.primary, 0.20f)
        glow(canvas, w * 0.88f, h * 0.28f, w * 0.58f, pal.accent, 0.14f)
        glow(canvas, w * 0.12f, h * 0.78f, w * 0.75f, pal.secondary, 0.14f)

        // Subtle refractive diagonal light shafts
        paint.shader = LinearGradient(
            0f, 0f, w * 0.65f, h * 0.55f,
            intArrayOf(HudMath.withAlpha(pal.textPrimary, 0.07f), 0),
            null, Shader.TileMode.CLAMP
        )
        path.reset()
        path.moveTo(w * 0.08f, 0f); path.lineTo(w * 0.34f, 0f); path.lineTo(w * 0.92f, h); path.lineTo(w * 0.58f, h); path.close()
        canvas.drawPath(path, paint)
        paint.shader = null

        // Subtle diamond facet lattice
        line.strokeWidth = 0.9f * u
        val step = w / 4f
        var y = 0f
        while (y < h + step) {
            var x = 0f
            while (x < w + step) {
                line.color = HudMath.withAlpha(pal.secondary, 0.065f)
                path.reset()
                path.moveTo(x, y - step * 0.5f)
                path.lineTo(x + step * 0.5f, y)
                path.lineTo(x, y + step * 0.5f)
                path.lineTo(x - step * 0.5f, y)
                path.close()
                canvas.drawPath(path, line)
                x += step
            }
            y += step
        }
    }
}

/** EDITH: midnight-navy satellite theater with perspective horizon grid & cyan limb arc. */
private class EdithBackdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(pal.background, pal.surface, pal.background),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        glow(canvas, w * 0.5f, h * 0.12f, w * 0.95f, pal.primary, 0.22f)
        glow(canvas, w * 0.1f, h * 0.6f, w * 0.55f, pal.accent, 0.12f)

        // Subtle tactical orthogonal micro-grid
        line.strokeWidth = 0.8f * u
        line.color = HudMath.withAlpha(pal.primary, 0.06f)
        val g = w / 8f
        var x = g
        while (x < w) { canvas.drawLine(x, 0f, x, h, line); x += g }
        var y = g
        while (y < h) { canvas.drawLine(0f, y, w, y, line); y += g }

        // Sweeping planetary atmospheric limb arc
        line.strokeWidth = 2.0f * u
        line.color = HudMath.withAlpha(pal.secondary, 0.18f)
        val arcR = w * 1.45f
        rect.set(w * 0.5f - arcR, h * 0.82f, w * 0.5f + arcR, h * 0.82f + arcR * 2f)
        canvas.drawOval(rect, line)

        // Corner coordinate ticks
        line.strokeWidth = 1.6f * u
        line.color = HudMath.withAlpha(pal.primary, 0.30f)
        val m = 18f * u; val l = 22f * u
        canvas.drawLine(m, m, m + l, m, line); canvas.drawLine(m, m, m, m + l, line)
        canvas.drawLine(w - m, m, w - m - l, m, line); canvas.drawLine(w - m, m, w - m, m + l, line)
    }
}

/** ARES: brutal obsidian bunker with chamfered armor seams, electric-red rim light & embers. */
private class AresBackdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    private var shards: FloatArray = FloatArray(0)
    override fun onBoundsChange(bounds: Rect) {
        val rnd = Random(31)
        shards = FloatArray(24 * 4) { i ->
            when (i % 4) {
                0 -> rnd.nextFloat()
                1 -> rnd.nextFloat()
                2 -> 0.5f + rnd.nextFloat() * 1.5f
                else -> rnd.nextFloat() * 360f
            }
        }
    }
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.shader = LinearGradient(
            0f, 0f, w * 0.25f, h,
            intArrayOf(pal.cardBg, pal.background, pal.surface, pal.background),
            floatArrayOf(0f, 0.35f, 0.70f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        glow(canvas, w * 0.90f, h * 0.08f, w * 0.78f, pal.primary, 0.28f)
        glow(canvas, w * 0.08f, h * 0.48f, w * 0.62f, pal.accent, 0.20f)
        glow(canvas, w * 0.85f, h * 0.88f, w * 0.72f, pal.primary, 0.16f)

        // Diagonal armor bulkhead seams
        line.strokeWidth = 2.0f * u
        line.color = HudMath.withAlpha(pal.primary, 0.24f)
        path.reset()
        path.moveTo(0f, h * 0.14f); path.lineTo(w * 0.32f, h * 0.24f); path.lineTo(w * 0.68f, h * 0.20f); path.lineTo(w, h * 0.30f)
        canvas.drawPath(path, line)
        line.color = HudMath.withAlpha(pal.secondary, 0.10f)
        line.strokeWidth = 1.2f * u
        path.reset()
        path.moveTo(0f, h * 0.72f); path.lineTo(w * 0.40f, h * 0.64f); path.lineTo(w, h * 0.76f)
        canvas.drawPath(path, line)

        // Angular tactical shards
        var i = 0
        while (i + 3 < shards.size) {
            val s = 11f * u * shards[i + 2]
            canvas.save()
            canvas.translate(shards[i] * w, shards[i + 1] * h)
            canvas.rotate(shards[i + 3])
            paint.color = HudMath.withAlpha(if (i % 8 == 0) pal.secondary else pal.primary, 0.18f)
            path.reset()
            path.moveTo(0f, -s); path.lineTo(s * 0.55f, s * 0.7f); path.lineTo(-s * 0.55f, s * 0.7f); path.close()
            canvas.drawPath(path, paint)
            canvas.restore()
            i += 4
        }
    }
}

/** FRIDAY: deep-indigo liquid-glass aurora canvas with violet/cyan/lavender silk caustics. */
private class FridayBackdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    private var bokeh: FloatArray = FloatArray(0)
    override fun onBoundsChange(bounds: Rect) {
        val rnd = Random(43)
        bokeh = FloatArray(22 * 3) { i ->
            when (i % 3) {
                0 -> rnd.nextFloat()
                1 -> rnd.nextFloat()
                else -> 18f + rnd.nextFloat() * 58f
            }
        }
    }
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.shader = LinearGradient(
            0f, 0f, w * 0.55f, h,
            intArrayOf(pal.surface, pal.background, pal.cardBg, pal.background),
            floatArrayOf(0f, 0.42f, 0.75f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        glow(canvas, w * 0.14f, h * 0.08f, w * 0.85f, pal.primary, 0.30f)
        glow(canvas, w * 0.92f, h * 0.28f, w * 0.78f, pal.secondary, 0.24f)
        glow(canvas, w * 0.20f, h * 0.72f, w * 0.74f, pal.accent, 0.20f)
        glow(canvas, w * 0.86f, h * 0.92f, w * 0.72f, pal.primary, 0.22f)

        // Flowing translucent silk ribbon arcs
        line.strokeWidth = 2.6f * u
        for (k in 0 until 3) {
            line.color = HudMath.withAlpha(if (k == 1) pal.secondary else pal.accent, 0.14f)
            val yBase = h * (0.24f + k * 0.24f)
            path.reset()
            path.moveTo(0f, yBase)
            path.cubicTo(w * 0.33f, yBase - 65f * u, w * 0.66f, yBase + 65f * u, w, yBase - 18f * u)
            canvas.drawPath(path, line)
        }

        // Soft caustic bokeh orbs
        var i = 0
        while (i + 2 < bokeh.size) {
            paint.color = HudMath.withAlpha(if (i % 2 == 0) pal.secondary else pal.accent, 0.06f)
            canvas.drawCircle(bokeh[i] * w, bokeh[i + 1] * h, bokeh[i + 2] * u, paint)
            i += 3
        }
    }
}

/** K2: dark machined gunmetal bulkhead with brushed diagonal sheen, rivets & amber vent glow. */
private class K2Backdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(pal.cardBg, pal.background, pal.surface, pal.background),
            floatArrayOf(0f, 0.38f, 0.72f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        glow(canvas, w * 0.0f, h * 0.18f, w * 0.68f, pal.primary, 0.18f)
        glow(canvas, w * 1.0f, h * 0.64f, w * 0.62f, pal.secondary, 0.16f)

        // Subtle brushed diagonal machining lines
        line.strokeWidth = 0.8f * u
        line.color = HudMath.withAlpha(pal.muted, 0.08f)
        var d = -h
        while (d < w + h) {
            canvas.drawLine(d, 0f, d + h * 0.4f, h, line)
            d += 28f * u
        }

        // Recessed industrial panel seam bars with corner bolts
        line.strokeWidth = 1.6f * u
        line.color = HudMath.withAlpha(pal.primary, 0.16f)
        val margin = 16f * u
        canvas.drawLine(margin, h * 0.28f, w - margin, h * 0.28f, line)
        canvas.drawLine(margin, h * 0.68f, w - margin, h * 0.68f, line)
        paint.color = HudMath.withAlpha(pal.primary, 0.28f)
        for (yy in floatArrayOf(h * 0.28f, h * 0.68f)) {
            canvas.drawCircle(margin + 6f * u, yy, 2.8f * u, paint)
            canvas.drawCircle(w - margin - 6f * u, yy, 2.8f * u, paint)
        }
    }
}

/** HAL: ultra-clean monolithic matte-black optical chamber with restrained crimson lens spill. */
private class HalBackdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.color = pal.background
        canvas.drawRect(0f, 0f, w, h, paint)

        glow(canvas, w * 0.5f, h * 0.24f, w * 0.86f, pal.primary, 0.20f)
        glow(canvas, w * 0.5f, h * 0.24f, w * 0.42f, pal.accent, 0.12f)

        // Quiet symmetrical monolithic framing lines
        line.strokeWidth = 1.0f * u
        line.color = HudMath.withAlpha(pal.muted, 0.18f)
        val inset = 22f * u
        canvas.drawLine(inset, 0f, inset, h, line)
        canvas.drawLine(w - inset, 0f, w - inset, h, line)
        line.color = HudMath.withAlpha(pal.secondary, 0.12f)
        canvas.drawCircle(w * 0.5f, h * 0.24f, w * 0.54f, line)
    }
}

/** VENOM: wet obsidian symbiote abyss with crimson subsurface blooms & sinuous edge tendrils. */
private class VenomBackdrop(pal: AIIdentityPalette) : BaseModeBackdrop(pal) {
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val u = max(w, h) / 900f
        paint.shader = LinearGradient(
            0f, 0f, w * 0.25f, h,
            intArrayOf(pal.cardBg, pal.background, pal.surface, pal.background),
            floatArrayOf(0f, 0.35f, 0.68f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        glow(canvas, w * 0.5f, h * 0.16f, w * 0.82f, pal.accent, 0.36f)
        glow(canvas, w * 0.06f, h * 0.42f, w * 0.65f, pal.primary, 0.22f)
        glow(canvas, w * 0.94f, h * 0.72f, w * 0.68f, pal.accent, 0.28f)

        // Glossy organic tendrils curling inward from the screen edges
        line.strokeCap = Paint.Cap.ROUND
        val seeds = floatArrayOf(0.08f, 0.26f, 0.48f, 0.70f, 0.88f)
        for (idx in seeds.indices) {
            val fromLeft = idx % 2 == 0
            val sy = h * seeds[idx]
            val sx = if (fromLeft) 0f else w
            val dir = if (fromLeft) 1f else -1f
            val reach = w * (0.28f + (idx % 3) * 0.08f)
            path.reset()
            path.moveTo(sx, sy)
            path.quadTo(sx + dir * reach * 0.55f, sy - 42f * u * dir, sx + dir * reach, sy + 24f * u * cos(idx.toFloat()))
            // Dark arterial root bleed
            line.strokeWidth = 10f * u
            line.color = HudMath.withAlpha(pal.accent, 0.30f)
            canvas.drawPath(path, line)
            // Razor wet silver edge sheen
            line.strokeWidth = 1.6f * u
            line.color = HudMath.withAlpha(pal.secondary, 0.26f)
            canvas.drawPath(path, line)
        }
        // Subtle glossy diagonal wet ridge
        line.strokeWidth = 1.4f * u
        line.color = HudMath.withAlpha(pal.secondary, 0.08f)
        path.reset()
        path.moveTo(w * 0.14f, 0f)
        path.cubicTo(w * 0.35f, h * 0.32f, w * 0.12f, h * 0.68f, w * 0.38f, h)
        canvas.drawPath(path, line)
    }
}
