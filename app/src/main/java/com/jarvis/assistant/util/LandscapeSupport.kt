package com.jarvis.assistant.util

import android.app.Activity
import android.content.res.Configuration
import android.view.View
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

    fun install(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        if (installed.put(decor, true) != null) return
        decor.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            if (newFocus is EditText && isLandscape(activity)) {
                if (newFocus.imeOptions and EditorInfo.IME_FLAG_NO_EXTRACT_UI == 0) {
                    newFocus.imeOptions = newFocus.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                }
            }
        }
    }
}
