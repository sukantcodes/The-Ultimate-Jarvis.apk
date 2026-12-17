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
            // Alpha-only ramp with a soft shoulder: invisible at the top edge,
            // most of the way back by two-thirds down, solid at the bottom of
            // the fade so text under the pet header is fully readable.
            maskPaint.shader = LinearGradient(
                0f, 0f, 0f, fadePx,
                intArrayOf(
                    Color.argb(0, 0, 0, 0),
                    Color.argb(64, 0, 0, 0),
                    Color.argb(178, 0, 0, 0),
                    Color.argb(255, 0, 0, 0)
                ),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        drawContent(canvas)
        // DST_IN keeps destination alpha * mask alpha; CLAMP keeps everything
        // below the fade fully opaque, so one full-bounds rect is enough.
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
        canvas.restoreToCount(layer)
    }

    companion object {
        /** Clears the centred pet (96dp) plus its steps pill before going solid. */
        const val DEFAULT_FADE_DP = 148f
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
