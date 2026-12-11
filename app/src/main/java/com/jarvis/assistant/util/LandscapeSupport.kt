package com.jarvis.assistant.util

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import java.util.WeakHashMap

/**
 * App-wide landscape behaviour shared by every screen (installed once per window from [com.jarvis.assistant.JarvisApp]).
 *
 * Landscape keyboards normally switch to the full-screen "extract" editor, which hides the whole app behind a single
 * text line. Every text field gets IME_FLAG_NO_EXTRACT_UI while the phone is held sideways so the keyboard stays a
 * normal bottom panel and the chat or form stays visible above it. Portrait is not touched.
 */
object LandscapeSupport {

    private val installed = WeakHashMap<View, Boolean>()

    fun isLandscape(activity: Activity): Boolean =
        activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** Screens that are full-bleed (camera, lock, overlay, orb host) must never get side margins. */
    private val FULL_BLEED = setOf(
        "MainActivity", "CameraScanActivity", "FaceLockActivity", "ScreenUnlockActivity", "AppLockActivity",
        "OverlayAvatarActivity", "HandsFreeActivity", "ChatAttachmentPreviewActivity", "VoiceEnrollmentActivity"
    )
    private const val READABLE_MAX_DP = 720
    private const val READABLE_THRESHOLD_DP = 840

    /**
     * On tablets, unfolded foldables and landscape phones wider than 840dp, forms and settings read badly when stretched
     * edge to edge. Content is centred in a column of at most 720dp (the same idea as the Gemini / ChatGPT / Claude apps);
     * the window background still fills the sides.
     */
    private fun applyReadableWidth(activity: Activity) {
        if (activity.javaClass.simpleName in FULL_BLEED) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val density = activity.resources.displayMetrics.density
        content.addOnLayoutChangeListener { v, left, _, right, _, _, _, _, _ ->
            val widthDp = (right - left) / density
            val side = if (widthDp >= READABLE_THRESHOLD_DP) (((widthDp - READABLE_MAX_DP) / 2f) * density).toInt() else 0
            if (v.paddingLeft != side || v.paddingRight != side) {
                v.setPadding(side, v.paddingTop, side, v.paddingBottom)
            }
        }
    }

    fun install(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        if (installed.put(decor, true) != null) return
        applyReadableWidth(activity)
        decor.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            if (newFocus is EditText && isLandscape(activity)) {
                if (newFocus.imeOptions and EditorInfo.IME_FLAG_NO_EXTRACT_UI == 0) {
                    newFocus.imeOptions = newFocus.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                }
            }
        }
    }
}
