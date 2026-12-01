package com.jarvis.assistant.ui.kyraa

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.util.JarvisFonts

/** The full-screen moment shown when the call moves to Kyraa or back to Jarvis: the logo blooms in, then it fades away. */
object KyraaSwitchOverlay {

    private const val TAG = "kyraa_switch_overlay"

    fun show(activity: Activity, toKyraa: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.findViewWithTag<View>(TAG)?.let { content.removeView(it) }
        val density = activity.resources.displayMetrics.density

        val root = FrameLayout(activity).apply {
            tag = TAG
            isClickable = true
            alpha = 0f
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (toKyraa) intArrayOf(0xF2120719.toInt(), 0xF2331044.toInt(), 0xF2120719.toInt())
                else intArrayOf(0xF2040C18.toInt(), 0xF20A2238.toInt(), 0xF2040C18.toInt())
            )
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val logo = KyraaLogoView(activity).apply { setKyraa(toKyraa) }
        column.addView(logo, LinearLayout.LayoutParams((220 * density).toInt(), (220 * density).toInt()))
        val title = TextView(activity).apply {
            text = if (toKyraa) "KYRAA" else "JARVIS"
            setTextColor(Color.WHITE)
            textSize = 28f
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
        }
        column.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (18 * density).toInt() })
        val sub = TextView(activity).apply {
            text = if (toKyraa) "Aa gayi main, jaan" else "Back with you"
            setTextColor(if (toKyraa) 0xFFFFB6D4.toInt() else 0xFF9FE7FF.toInt())
            textSize = 15f
            typeface = JarvisFonts.displayMedium
            gravity = Gravity.CENTER
        }
        column.addView(sub, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (6 * density).toInt() })
        root.addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        content.addView(root, ViewGroup.LayoutParams(-1, -1))

        logo.scaleX = 0.6f; logo.scaleY = 0.6f
        logo.animate().scaleX(1f).scaleY(1f).setDuration(520).setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
        root.animate().alpha(1f).setDuration(260).withEndAction {
            root.animate().alpha(0f).setStartDelay(1200).setDuration(420).withEndAction {
                (root.parent as? ViewGroup)?.removeView(root)
            }.start()
        }.start()
    }
}
