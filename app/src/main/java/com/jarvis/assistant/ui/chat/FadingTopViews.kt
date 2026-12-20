package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView

/**
 * True alpha fade at the top of a scrolling surface.
 *
 * The content itself is drawn into an off-screen layer and then masked with a
 * [PorterDuff.Mode.DST_IN] alpha gradient: fully transparent at the very top,
 * easing to fully opaque [topFadeHeightDp] below it. Nothing is painted over
 * the content — no theme-coloured strip, no black band — so whatever sits
 * behind the list (the theme background and, while working, the aurora fog)
 * shows through exactly where the messages dissolve. That makes the fade
 * correct in light and dark themes alike, with zero static colours: the mask
 * carries alpha only, its RGB is never composited.
 *
 * The whole view is masked, so the view must not paint its own opaque
 * background (both chat surfaces are transparent over the fog by design).
 */
private class TopAlphaFade(context: Context) {

    /** Height of the dissolve, in dp. Content below this is fully opaque. */
    var topFadeHeightDp: Float = DEFAULT_FADE_DP
        set(value) {
            field = value.coerceAtLeast(0f)
            shaderHeightPx = -1f
        }

    /**
     * Top part of the fade (the header / pet zone) that stays at a faint, constant alpha instead
     * of fully invisible, so a full-screen list blends softly behind the pet. 0 = the classic fade.
     */
    var topHoldDp: Float = 0f
        set(value) {
            field = value.coerceAtLeast(0f)
            shaderHeightPx = -1f
        }

    private val density = context.resources.displayMetrics.density
    private val maskPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private var shaderHeightPx = -1f

    /** Draws [drawContent] into a layer and dissolves its top edge. */
    fun draw(canvas: Canvas, width: Int, height: Int, drawContent: (Canvas) -> Unit) {
        val fadePx = (topFadeHeightDp * density).coerceAtMost(height.toFloat())
        if (width <= 0 || height <= 0 || fadePx <= 0f) {
            drawContent(canvas)
            return
        }
        if (shaderHeightPx != fadePx) {
            shaderHeightPx = fadePx
            // Strong alpha ramp (12220 video: chat text stayed
            // readable behind the top pet): fully invisible
            // through the whole pet zone (top ~55% of the fade),
            // then a smooth dissolve to solid only below the
            // header/steps reserve, so no text is ever readable
            // behind or beside the pet and nothing pops in.
            val holdFraction = (topHoldDp * density / fadePx).coerceIn(0f, 0.95f)
            maskPaint.shader = if (holdFraction > 0f) {
                // Blend mode: faint through the pet zone, then a smooth rise to solid.
                val rest = 1f - holdFraction
                LinearGradient(
                    0f, 0f, 0f, fadePx,
                    intArrayOf(
                        Color.argb(HOLD_ALPHA, 0, 0, 0),
                        Color.argb(HOLD_ALPHA, 0, 0, 0),
                        Color.argb(120, 0, 0, 0),
                        Color.argb(215, 0, 0, 0),
                        Color.argb(255, 0, 0, 0)
                    ),
                    floatArrayOf(0f, holdFraction, holdFraction + rest * 0.35f, holdFraction + rest * 0.7f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    0f, 0f, 0f, fadePx,
                    intArrayOf(
                        Color.argb(0, 0, 0, 0),
                        Color.argb(0, 0, 0, 0),
                        Color.argb(70, 0, 0, 0),
                        Color.argb(190, 0, 0, 0),
                        Color.argb(255, 0, 0, 0)
                    ),
                    floatArrayOf(0f, 0.3f, 0.62f, 0.85f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        drawContent(canvas)
        // DST_IN keeps destination alpha * mask alpha; CLAMP keeps everything
        // below the fade fully opaque, so one full-bounds rect is enough.
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
        canvas.restoreToCount(layer)
    }

    companion object {
        /** Clears the centred 140dp pet before going solid; steps sit below. */
        const val DEFAULT_FADE_DP = 30f

        /** Alpha (0-255) of messages scrolling behind the pet zone in blend mode. */
        private const val HOLD_ALPHA = 46
    }
}

/** Chat message list whose top dissolves into the fog instead of hitting a band. */
class FadingTopRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : RecyclerView(context, attrs, defStyleAttr) {

    private val fade = TopAlphaFade(context)

    var topFadeHeightDp: Float
        get() = fade.topFadeHeightDp
        set(value) {
            fade.topFadeHeightDp = value
            invalidate()
        }

    /** Faint-alpha zone at the very top (behind the header and pet); see [TopAlphaFade.topHoldDp]. */
    var topHoldDp: Float
        get() = fade.topHoldDp
        set(value) {
            fade.topHoldDp = value
            invalidate()
        }

    override fun draw(canvas: Canvas) {
        fade.draw(canvas, width, height) { super.draw(it) }
    }
}

/** Welcome scroller with the same true top dissolve as the message list. */
class FadingTopNestedScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : NestedScrollView(context, attrs, defStyleAttr) {

    private val fade = TopAlphaFade(context)

    var topFadeHeightDp: Float
        get() = fade.topFadeHeightDp
        set(value) {
            fade.topFadeHeightDp = value
            invalidate()
        }

    override fun draw(canvas: Canvas) {
        fade.draw(canvas, width, height) { super.draw(it) }
    }
}
