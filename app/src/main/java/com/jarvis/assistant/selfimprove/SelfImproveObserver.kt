package com.jarvis.assistant.selfimprove

import android.content.Context

/**
 * Lets JARVIS notice its own failures. When a tool fails for the owner, a short redacted note is kept so JARVIS can raise
 * it in conversation. It is installed once at start-up and does nothing until then (and for anyone but the owner).
 */
object SelfImproveObserver {
    @Volatile private var log: ObservationLog? = null

    /** The shared notebook, created on first use. */
    fun install(context: Context): ObservationLog {
        log?.let { return it }
        return synchronized(this) {
            log ?: run {
                val prefs = context.applicationContext.getSharedPreferences("self_improve_notes", Context.MODE_PRIVATE)
                ObservationLog(
                    read = { prefs.getString(KEY, null) },
                    write = { prefs.edit().putString(KEY, it).apply() }
                ).also { log = it }
            }
        }
    }

    fun current(): ObservationLog? = log

    /** Called with text that is already redacted. Ignores everything unless the owner is signed in. */
    fun onToolError(tool: String, message: String) {
        val target = log ?: return
        if (tool.startsWith("self_improve_") || !SelfImproveAccess.isOwner()) return
        target.add("tool:$tool", "The tool $tool failed: ${message.lineSequence().firstOrNull().orEmpty()}")
    }

    /** What to add to the system prompt: nothing at all unless the owner is signed in. */
    fun promptSection(): String {
        if (!SelfImproveAccess.isOwner()) return ""
        return SelfImprovePrompt.section(log?.list().orEmpty())
    }

    private const val KEY = "observations"
}
