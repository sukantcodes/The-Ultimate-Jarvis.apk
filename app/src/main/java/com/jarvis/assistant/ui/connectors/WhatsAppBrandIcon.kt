package com.jarvis.assistant.ui.connectors

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import com.jarvis.assistant.R

/**
 * Deterministic renderer for the WhatsApp brand badge shared by [ConnectorsActivity]
 * and [WhatsAppMcpSheet].
 *
 * Explicitly clears inherited tints, color filters, and alpha so theme overlays never hide
 * the #25D366 / #FFFFFF brand mark in light mode, dark mode, tablets, landscape, or R8 builds.
 */
object WhatsAppBrandIcon {
    @DrawableRes
    const val DRAWABLE_RES: Int = R.drawable.ic_conn_whatsapp

    fun createTile(context: Context, sizeDp: Int = 40): FrameLayout {
        val density = context.resources.displayMetrics.density
        val sizePx = (sizeDp * density).toInt().coerceAtLeast(1)
        val frame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            setPadding(0, 0, 0, 0)
            clipToOutline = false
            alpha = 1f
            background = null
        }
        val image = ImageView(context).apply {
            contentDescription = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = false
            imageTintList = null
            clearColorFilter()
            alpha = 1f
            setImageDrawable(AppCompatResources.getDrawable(context, DRAWABLE_RES)?.mutate())
        }
        frame.addView(
            image,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
        return frame
    }
}
