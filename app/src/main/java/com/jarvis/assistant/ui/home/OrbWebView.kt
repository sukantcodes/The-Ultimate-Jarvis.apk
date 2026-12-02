package com.jarvis.assistant.ui.home

import android.content.Context
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.webkit.WebView

/**
 * The orb WebView. For the layered Alpha Orb it is lifted above Home's other views so the near half of the
 * orb can pass in front of text. A layer that sits on top must not steal taps meant for the buttons below it,
 * so when [hitEllipse] is set, touches that start outside the orb fall through to whatever is underneath.
 */
class OrbWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.webViewStyle
) : WebView(context, attrs, defStyleAttr) {

    /** Orb footprint in this view's own pixels, or null when the whole view should take touches. */
    var hitEllipse: RectF? = null

    // Pinch-zoom inside the page can grow the orb past its resting size, so the hit area is generous.
    private val slack = 1.28f
    private var tracking = true

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val ellipse = hitEllipse
        if (ellipse != null) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                tracking = insideOrb(ellipse, event.x, event.y)
            }
            if (!tracking) return false
        }
        return super.dispatchTouchEvent(event)
    }

    private fun insideOrb(e: RectF, x: Float, y: Float): Boolean {
        val rx = e.width() / 2f * slack
        val ry = e.height() / 2f * slack
        if (rx <= 0f || ry <= 0f) return false
        val nx = (x - e.centerX()) / rx
        val ny = (y - e.centerY()) / ry
        return nx * nx + ny * ny <= 1f
    }
}
