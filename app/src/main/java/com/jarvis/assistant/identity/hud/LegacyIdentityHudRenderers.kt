package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Unified preview/HUD renderers for the three preserved legacy identities (JARVIS, ULTRON, KYRAA),
 * ensuring all nine identities show genuinely distinct live HUD previews in the Identity Selector
 * while keeping existing Home orbs, UltronModeActivity, and KyraaModeActivity 100% intact.
 */
class JarvisHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {
    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var glow: Shader? = null
    private var cachedR = -1f

    override fun onSizeChanged(width: Int, height: Int, density: Float) { cachedR = -1f }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f; val cy = height * 0.5f
        val r = min(width, height) * 0.43f
        if (r <= 4f) return
        if (cachedR != r) {
            cachedR = r
            glow = RadialGradient(cx, cy, r, intArrayOf(HudMath.withAlpha(palette.secondary, 0.4f), HudMath.withAlpha(palette.primary, 0.12f), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        val act = state.activation; val t = state.timeSec; val amp = state.amplitude
        fill.shader = glow; fill.alpha = (255 * act).toInt()
        canvas.drawCircle(cx, cy, r, fill); fill.shader = null

        val ar1 = r * 0.84f * act
        rect.set(cx - ar1, cy - ar1, cx + ar1, cy + ar1)
        ring.strokeWidth = density * 2.2f; ring.color = HudMath.withAlpha(palette.primary, 0.78f * act)
        for (i in 0 until 3) canvas.drawArc(rect, t * 28f + i * 120f, 72f, false, ring)

        val ar2 = r * 0.60f * act
        rect.set(cx - ar2, cy - ar2, cx + ar2, cy + ar2)
        ring.strokeWidth = density * 1.6f; ring.color = HudMath.withAlpha(palette.secondary, 0.9f * act)
        for (i in 0 until 4) canvas.drawArc(rect, -t * 40f + i * 90f, 52f, false, ring)

        fill.color = HudMath.withAlpha(palette.accent, 0.92f * act)
        canvas.drawCircle(cx, cy, r * (0.20f + amp * 0.08f) * act, fill)
        fill.color = HudMath.withAlpha(palette.textPrimary, act)
        canvas.drawCircle(cx, cy, r * 0.09f * act, fill)
    }
}

class UltronHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {
    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shard = Path()

    override fun onSizeChanged(width: Int, height: Int, density: Float) = Unit

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f; val cy = height * 0.5f
        val r = min(width, height) * 0.43f
        if (r <= 4f) return
        val act = state.activation; val t = state.timeSec; val amp = state.amplitude
        canvas.save(); canvas.translate(cx, cy); canvas.rotate(-t * 16f)
        for (i in 0 until 8) {
            canvas.save(); canvas.rotate(i * 45f)
            shard.reset()
            shard.moveTo(0f, -r * 0.34f * act)
            shard.lineTo(r * 0.14f * act, -r * 0.62f * act)
            shard.lineTo(r * 0.04f * act, -r * 0.90f * act)
            shard.lineTo(-r * 0.14f * act, -r * 0.60f * act)
            shard.close()
            paint.color = HudMath.withAlpha(if (i % 2 == 0) palette.primary else palette.secondary, 0.85f * act)
            canvas.drawPath(shard, paint); canvas.restore()
        }
        canvas.restore()
        paint.color = HudMath.withAlpha(palette.cardBg, 0.96f * act)
        canvas.drawCircle(cx, cy, r * 0.44f * act, paint)
        ring.strokeWidth = density * 2.2f; ring.color = HudMath.withAlpha(palette.primary, 0.92f * act)
        canvas.drawCircle(cx, cy, r * (0.44f + amp * 0.06f) * act, ring)
        paint.color = HudMath.withAlpha(palette.secondary, (0.75f + amp * 0.25f) * act)
        canvas.drawCircle(cx, cy, r * (0.14f + amp * 0.06f) * act, paint)
    }
}

class KyraaHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {
    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onSizeChanged(width: Int, height: Int, density: Float) = Unit

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f; val cy = height * 0.5f
        val r = min(width, height) * 0.43f
        if (r <= 4f) return
        val act = state.activation; val t = state.timeSec; val amp = state.amplitude
        for (i in 0 until 3) {
            val petalR = r * (0.50f + i * 0.14f + amp * 0.05f) * act
            ring.strokeWidth = density * (2.2f - i * 0.4f)
            ring.color = HudMath.withAlpha(if (i % 2 == 0) palette.primary else palette.secondary, (0.82f - i * 0.18f) * act)
            canvas.drawCircle(cx, cy, petalR, ring)
        }
        val orbitN = 8
        for (i in 0 until orbitN) {
            val a = (i.toFloat() / orbitN) * HudMath.TWO_PI + t * 0.7f
            val dist = r * (0.70f + 0.05f * sin(t * 2f + i)) * act
            paint.color = HudMath.withAlpha(if (i % 2 == 0) palette.accent else palette.primary, 0.85f * act)
            canvas.drawCircle(cx + cos(a) * dist, cy + sin(a) * dist, density * (2.6f + amp * 1.4f), paint)
        }
        paint.color = HudMath.withAlpha(palette.primary, 0.92f * act)
        canvas.drawCircle(cx, cy, r * (0.24f + amp * 0.08f) * act, paint)
        paint.color = HudMath.withAlpha(palette.textPrimary, 0.92f * act)
        canvas.drawCircle(cx, cy, r * 0.10f * act, paint)
    }
}
