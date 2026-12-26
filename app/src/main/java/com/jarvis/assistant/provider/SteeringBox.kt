package com.jarvis.assistant.provider

/**
 * Messages typed while a task is running. The tool loop reads them between model rounds.
 * Once closed it refuses new ones, so a late message is never accepted and then lost.
 */
class SteeringBox {
    private val pending = ArrayList<String>()
    private var closed = false

    @Synchronized fun offer(text: String): Boolean {
        val clean = text.trim()
        if (closed || clean.isEmpty()) return false
        pending += clean
        return true
    }

    @Synchronized fun drain(): List<String> = pending.toList().also { pending.clear() }

    /** Closes only when nothing is waiting; false means another round is needed. */
    @Synchronized fun closeIfEmpty(): Boolean {
        if (pending.isNotEmpty()) return false
        closed = true
        return true
    }

    /** Ends the box for a stopped or failed task and returns what was never read. */
    @Synchronized fun close(): List<String> {
        closed = true
        return drain()
    }
}
