package com.jarvis.assistant.study.coding

/**
 * An in-memory registry of Live Coding sessions so the Chatbox can reopen the most recent session or
 * a specific one after the user leaves and comes back. It is thread-safe and Android-free; the
 * Android layer is responsible for persisting the latest session JSON (via [LiveCodingSessionCodec])
 * across process death and rehydrating it here on launch.
 */
object LiveCodingSessionStore {

    private val sessions = LinkedHashMap<String, LiveCodingSession>()
    private var latestId: String? = null

    @Synchronized
    fun save(session: LiveCodingSession) {
        sessions[session.sessionId] = session
        latestId = session.sessionId
    }

    @Synchronized
    fun get(id: String): LiveCodingSession? = sessions[id]

    @Synchronized
    fun latest(): LiveCodingSession? = latestId?.let { sessions[it] }

    @Synchronized
    fun size(): Int = sessions.size

    @Synchronized
    fun clear() {
        sessions.clear()
        latestId = null
    }
}
