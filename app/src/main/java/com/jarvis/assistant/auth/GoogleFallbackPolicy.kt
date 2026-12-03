package com.jarvis.assistant.auth

/**
 * Google closes its in-app account picker without an error when the app's Android client (package name and SHA-1) is not
 * registered in Google Cloud, and Android reports that as "cancelled". A real cancel looks identical, so a second tap on
 * Google shortly after a cancel goes straight to the browser sign-in. The user is never stuck on a picker that does nothing.
 */
object GoogleFallbackPolicy {
    const val WINDOW_MS = 5L * 60L * 1000L

    fun useBrowser(lastCancelledAtMs: Long, nowMs: Long): Boolean =
        lastCancelledAtMs > 0L && nowMs - lastCancelledAtMs in 0..WINDOW_MS
}
