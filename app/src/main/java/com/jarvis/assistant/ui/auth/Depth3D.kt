package com.jarvis.assistant.ui.auth

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import androidx.core.graphics.ColorUtils

/**
 * A solid, raised "key" look for buttons and cards: a lit face sitting on a darker edge with a drop shadow. Every raised
 * element is its own separate block. Pressing one pushes its face down into the edge, like a physical key. This is a flat
 * 3D style, not glass: no blur and no transparency.
 */
object Depth3D {

    fun lighten(color: Int, amount: Float): Int = ColorUtils.blendARGB(color, Color.WHITE, amount)

    fun darken(color: Int, amount: Float): Int = ColorUtils.blendARGB(color, Color.BLACK, amount)

    /**
     * Raises [view] off the screen. [interactive] adds the press-down motion; leave it false for a card that only displays.
     * The view's content stays centred on the face because the edge thickness is added to its bottom padding.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun raise(view: View, face: Int, depthDp: Float = 6f, radiusDp: Float = 18f, interactive: Boolean = true) {
        val density = view.resources.displayMetrics.density
        val depth = (depthDp * density).toInt().coerceAtLeast(1)
        val radius = radiusDp * density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        val edge = GradientDrawable().apply {
            cornerRadius = radius
            setColor(darken(face, 0.5f))
        }
        val top = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(lighten(face, 0.2f), face, darken(face, 0.1f))
        ).apply {
            cornerRadius = radius
            setStroke(strokePx, lighten(face, 0.36f))
        }
        val layers = LayerDrawable(arrayOf(edge, top)).apply { setLayerInset(1, 0, 0, 0, depth) }

        view.background = layers
        view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom + depth)
        view.elevation = 7f * density
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radius)
            }
        }
        view.clipToOutline = false

        if (!interactive) return
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    edge.alpha = 0
                    v.animate().cancel()
                    v.animate().translationY(depth.toFloat()).setDuration(70L).start()
                    v.elevation = 2f * density
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().translationY(0f).setDuration(140L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(2.2f))
                        .withEndAction { edge.alpha = 255 }
                        .start()
                    edge.alpha = 255
                    v.elevation = 7f * density
                }
            }
            // Never consume the touch, so clicks and accessibility actions still reach the view.
            false
        }
    }
}
