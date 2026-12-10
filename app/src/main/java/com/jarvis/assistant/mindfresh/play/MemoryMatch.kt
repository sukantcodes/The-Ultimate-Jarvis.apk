package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/**
 * Memory Match for 2-4 players. Card faces are integers; each face appears exactly twice.
 * A player flips two cards per turn: a match scores and keeps the turn, a mismatch passes it.
 * [seenUnmatched] lists cards revealed earlier and still in play, which is the knowledge any player (or JARVIS) may use.
 */
data class MemoryMatchState(
    val players: List<GamePlayer>,
    val faces: List<Int>,
    val matched: Set<Int> = emptySet(),
    val firstPick: Int? = null,
    val seenUnmatched: Set<Int> = emptySet(),
    val scores: List<Int> = List(players.size) { 0 },
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress,
    /** The two cards of the most recent mismatch, so the UI can show them briefly before hiding. */
    val lastMismatch: Pair<Int, Int>? = null
) {
    init {
        require(players.size in 2..4) { "Memory Match supports 2 to 4 players." }
        require(faces.size % 2 == 0 && faces.isNotEmpty()) { "Card count must be even." }
    }
}

data class MemoryMatchMove(val card: Int)

object MemoryMatchEngine : MindFreshGameEngine<MemoryMatchState, MemoryMatchMove> {
    const val DEFAULT_PAIRS = 8
    override val gameId = "memory_match"
    override val minimumPlayers = 2
    override val maximumPlayers = 4

    override fun newGame(players: List<GamePlayer>): MemoryMatchState = newGame(players, DEFAULT_PAIRS, 0L)

    fun newGame(players: List<GamePlayer>, pairs: Int, seed: Long): MemoryMatchState {
        require(players.size in 2..4) { "Memory Match supports 2 to 4 players." }
        require(players.map { it.id }.distinct().size == players.size) { "Player ids must be unique." }
        require(pairs in 2..18) { "Pairs must be between 2 and 18." }
        val faces = (0 until pairs).flatMap { listOf(it, it) }.toMutableList()
        faces.shuffle(java.util.Random(seed))
        return MemoryMatchState(players, faces)
    }

    override fun currentPlayerId(state: MemoryMatchState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    override fun legalMoves(state: MemoryMatchState): List<MemoryMatchMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else state.faces.indices.filter { it !in state.matched && it != state.firstPick }.map(::MemoryMatchMove)

    override fun applyMove(state: MemoryMatchState, playerId: String, move: MemoryMatchMove): GameMoveResult<MemoryMatchState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        if (move.card !in state.faces.indices) return GameMoveResult(state, false, "That card does not exist.")
        if (move.card in state.matched) return GameMoveResult(state, false, "That pair is already matched.")
        if (move.card == state.firstPick) return GameMoveResult(state, false, "That card is already face up.")

        val first = state.firstPick
        if (first == null) {
            return GameMoveResult(state.copy(firstPick = move.card, lastMismatch = null, seenUnmatched = state.seenUnmatched + move.card), true)
        }
        if (state.faces[first] == state.faces[move.card]) {
            val matched = state.matched + first + move.card
            val scores = state.scores.toMutableList().also { it[state.nextPlayerIndex]++ }
            val seen = state.seenUnmatched - first - move.card
            val done = matched.size == state.faces.size
            val status: GameStatus = if (done) {
                val top = scores.max()
                val leaders = scores.withIndex().filter { it.value == top }
                if (leaders.size == 1) GameStatus.Won(state.players[leaders.first().index].id) else GameStatus.Draw
            } else GameStatus.InProgress
            return GameMoveResult(
                state.copy(matched = matched, firstPick = null, seenUnmatched = seen, scores = scores, status = status, lastMismatch = null),
                true
            )
        }
        return GameMoveResult(
            state.copy(
                firstPick = null,
                seenUnmatched = state.seenUnmatched + move.card,
                nextPlayerIndex = (state.nextPlayerIndex + 1) % state.players.size,
                lastMismatch = first to move.card
            ),
            true
        )
    }

    override fun status(state: MemoryMatchState): GameStatus = state.status
}

/**
 * JARVIS only uses information a human could also see: cards that were previously flipped.
 * Lower difficulties "forget" some of them, so the opponent stays beatable.
 */
object MemoryMatchAi : MindFreshAi<MemoryMatchState, MemoryMatchMove> {
    private fun recallPercent(difficulty: Difficulty) = when (difficulty) {
        Difficulty.EASY -> 35
        Difficulty.MEDIUM -> 70
        Difficulty.HARD -> 100
    }

    override fun chooseMove(state: MemoryMatchState, playerId: String, difficulty: Difficulty, seed: Long): MemoryMatchMove? {
        if (MemoryMatchEngine.currentPlayerId(state) != playerId) return null
        val legal = MemoryMatchEngine.legalMoves(state)
        if (legal.isEmpty()) return null
        val choice = SeededChoice(seed)
        val remembered = state.seenUnmatched.filter { it !in state.matched && choice.percent() < recallPercent(difficulty) }.toSet()
        val first = state.firstPick

        if (first != null) {
            val partner = remembered.firstOrNull { it != first && state.faces[it] == state.faces[first] }
            if (partner != null) return MemoryMatchMove(partner)
            val unknown = legal.filter { it.card !in state.seenUnmatched }
            return choice.pick(unknown.ifEmpty { legal })
        }
        val knownPair = remembered.groupBy { state.faces[it] }.values.firstOrNull { it.size >= 2 }
        if (knownPair != null) return MemoryMatchMove(knownPair.first())
        val unknown = legal.filter { it.card !in state.seenUnmatched }
        return choice.pick(unknown.ifEmpty { legal })
    }
}
