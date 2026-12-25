package com.jarvis.assistant.ui

import android.view.View

/** Runs only the last action submitted within [delayMs]. Use one per search box, on the main thread. */
class Debouncer(private val view: View, private val delayMs: Long = 250L) {
    private var pending: Runnable? = null

    fun submit(action: () -> Unit) {
        pending?.let(view::removeCallbacks)
        pending = Runnable(action).also { view.postDelayed(it, delayMs) }
    }
}
