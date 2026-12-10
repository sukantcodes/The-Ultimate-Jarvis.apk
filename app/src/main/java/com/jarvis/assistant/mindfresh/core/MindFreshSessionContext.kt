package com.jarvis.assistant.mindfresh.core

/**
 * Structured game facts that the optional JARVIS conversation layer can react to.
 * These are observations, not generated dialogue. The game engine remains authoritative.
 */
sealed interface MindFreshEvent {
    val gameId: String

    data class GameStarted(
        override val gameId: String,
        val playerNames: List<String>
    ) : MindFreshEvent

    data class MovePlayed(
        override val gameId: String,
        val playerId: String,
        val playerName: String,
        val moveLabel: String,
        val moment: Moment = Moment.NORMAL
    ) : MindFreshEvent

    data class GameWon(
        override val gameId: String,
        val winnerId: String,
        val winnerName: String
    ) : MindFreshEvent

    data class GameDrawn(
        override val gameId: String
    ) : MindFreshEvent

    data class TurnChanged(
        override val gameId: String,
        val nextPlayerId: String,
        val nextPlayerName: String
    ) : MindFreshEvent
}

/**
 * Small in-memory context for the current play session.
 * Keeps only a bounded number of structured game events; it does not persist chat or personal data.
 */
class MindFreshSessionContext(private val capacity: Int = DEFAULT_CAPACITY) {
    init {
        require(capacity > 0) { "Session event capacity must be positive." }
    }

    private val events = ArrayDeque<MindFreshEvent>()

    val size: Int
        get() = events.size

    fun record(event: MindFreshEvent) {
        if (events.size == capacity) events.removeFirst()
        events.addLast(event)
    }

    fun recent(limit: Int = capacity): List<MindFreshEvent> {
        require(limit >= 0) { "Limit cannot be negative." }
        return events.toList().takeLast(limit)
    }

    fun clear() = events.clear()

    companion object {
        const val DEFAULT_CAPACITY = 24
    }
}
