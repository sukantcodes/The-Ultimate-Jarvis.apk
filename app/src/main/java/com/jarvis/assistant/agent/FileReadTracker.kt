package com.jarvis.assistant.agent

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Claude Code refuses to edit a file it has not read, and refuses again if the file changed after it was read.
 * That one rule removes most "edit the wrong text" and "overwrite someone else's change" failures.
 */
object FileReadTracker {
    private val seen = ConcurrentHashMap<String, Long>()

    private fun key(f: File) = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)

    /** Call after a successful read OR write by the model: it now knows what is in the file. */
    fun markKnown(f: File) { if (f.isFile) seen[key(f)] = f.lastModified() }

    fun forget(f: File) { seen.remove(key(f)) }

    /** Null when the edit may go ahead; otherwise the message to give the model. */
    fun checkBeforeEdit(f: File, displayPath: String): String? {
        val at = seen[key(f)]
            ?: return "Read $displayPath with read_file before editing it, so the edit is based on its real current text."
        if (f.lastModified() != at) {
            return "$displayPath changed after you last read it. Read it again, then repeat the edit."
        }
        return null
    }

    fun clear() = seen.clear()
}
