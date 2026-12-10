package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/**
 * Ludo for 2-4 players, four tokens each.
 *
 * Each token tracks its own *progress*: -1 = in base, 0..50 = on the shared 52-square ring (progress 0 is the
 * player's start square), 51..55 = the private home column, 56 = home. With two players the seats are opposite
 * each other. A 6 releases a token; 6s, captures and reaching home grant another roll; a third 6 in a row forfeits
 * the turn. Landing exactly on home is required. Start squares and the star squares eight steps after them are safe.
 * Dice come from a seeded generator stored in the state, so every game is reproducible.
 */
sealed interface LudoMove {
    data object Roll : LudoMove
    data class MoveToken(val token: Int) : LudoMove {
        init { require(token in 0..3) { "Token must be 0..3." } }
    }
}

data class LudoState(
    val players: List<GamePlayer>,
    /** tokens[playerIndex][tokenIndex] = progress. */
    val tokens: List<List<Int>> = players.map { List(4) { LudoEngine.IN_BASE } },
    val nextPlayerIndex: Int = 0,
    val dice: Int? = null,
    val consecutiveSixes: Int = 0,
    val rng: Long = 1L,
    val status: GameStatus = GameStatus.InProgress,
    /** Human-readable fact about the last action, for the UI and JARVIS commentary. */
    val lastEvent: LudoEvent? = null
) {
    init {
        require(players.size in 2..4) { "Ludo supports 2 to 4 players." }
        require(tokens.size == players.size && tokens.all { it.size == 4 })
    }
}

sealed interface LudoEvent {
    data class Rolled(val playerIndex: Int, val value: Int, val noMoves: Boolean) : LudoEvent
    data class Moved(val playerIndex: Int, val token: Int, val from: Int, val to: Int, val captured: Int, val reachedHome: Boolean) : LudoEvent
    data class ForfeitedThreeSixes(val playerIndex: Int) : LudoEvent
}

object LudoEngine : MindFreshGameEngine<LudoState, LudoMove> {
    const val IN_BASE = -1
    const val HOME = 56
    const val RING = 52
    override val gameId = "ludo"
    override val minimumPlayers = 2
    override val maximumPlayers = 4

    private val safeSquares = setOf(0, 8, 13, 21, 26, 34, 39, 47)

    override fun newGame(players: List<GamePlayer>): LudoState = newGame(players, 1L)

    fun newGame(players: List<GamePlayer>, seed: Long): LudoState {
        require(players.size in 2..4) { "Ludo supports 2 to 4 players." }
        require(players.map { it.id }.distinct().size == players.size) { "Player ids must be unique." }
        return LudoState(players, rng = seed)
    }

    fun seatOf(playerCount: Int, playerIndex: Int): Int = if (playerCount == 2) playerIndex * 2 else playerIndex

    /** Absolute ring square (0..51) for a token on the shared ring, or -1 when it is in base, in the home column or home. */
    fun ringSquare(state: LudoState, playerIndex: Int, progress: Int): Int =
        if (progress in 0..50) (seatOf(state.players.size, playerIndex) * 13 + progress) % RING else -1

    fun isSafe(ringSquare: Int): Boolean = ringSquare in safeSquares

    private fun nextRng(rng: Long): Long = rng * 6364136223846793005L + 1442695040888963407L
    private fun diceFrom(rng: Long): Int = (((rng ushr 33) % 6).toInt()) + 1

    override fun currentPlayerId(state: LudoState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    /** Tokens that can move with the pending dice value. */
    fun movableTokens(state: LudoState): List<Int> {
        val d = state.dice ?: return emptyList()
        return state.tokens[state.nextPlayerIndex].indices.filter { canMove(state.tokens[state.nextPlayerIndex][it], d) }
    }

    private fun canMove(progress: Int, dice: Int): Boolean = when {
        progress == IN_BASE -> dice == 6
        progress == HOME -> false
        else -> progress + dice <= HOME
    }

    override fun legalMoves(state: LudoState): List<LudoMove> = when {
        state.status != GameStatus.InProgress -> emptyList()
        state.dice == null -> listOf(LudoMove.Roll)
        else -> movableTokens(state).map { LudoMove.MoveToken(it) }
    }

    override fun applyMove(state: LudoState, playerId: String, move: LudoMove): GameMoveResult<LudoState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        return when (move) {
            LudoMove.Roll -> roll(state)
            is LudoMove.MoveToken -> moveToken(state, move.token)
        }
    }

    private fun roll(state: LudoState): GameMoveResult<LudoState> {
        if (state.dice != null) return GameMoveResult(state, false, "Move a token; the dice has already been rolled.")
        val rng = nextRng(state.rng)
        val value = diceFrom(rng)
        val sixes = if (value == 6) state.consecutiveSixes + 1 else 0
        val me = state.nextPlayerIndex
        if (sixes >= 3) {
            return GameMoveResult(
                passTurn(state.copy(rng = rng, lastEvent = LudoEvent.ForfeitedThreeSixes(me))), true, "Three sixes in a row: turn forfeited."
            )
        }
        val rolled = state.copy(rng = rng, dice = value, consecutiveSixes = sixes)
        if (movableTokens(rolled).isEmpty()) {
            return GameMoveResult(passTurn(rolled.copy(lastEvent = LudoEvent.Rolled(me, value, true))), true, "No token can move.")
        }
        return GameMoveResult(rolled.copy(lastEvent = LudoEvent.Rolled(me, value, false)), true)
    }

    private fun moveToken(state: LudoState, token: Int): GameMoveResult<LudoState> {
        val dice = state.dice ?: return GameMoveResult(state, false, "Roll the dice first.")
        if (token !in movableTokens(state)) return GameMoveResult(state, false, "That token cannot move ${dice} steps.")
        val me = state.nextPlayerIndex
        val from = state.tokens[me][token]
        val to = if (from == IN_BASE) 0 else from + dice
        val tokens = state.tokens.map { it.toMutableList() }
        tokens[me][token] = to

        var captured = 0
        val square = ringSquare(state, me, to)
        if (square >= 0 && !isSafe(square)) {
            for (other in state.players.indices) {
                if (other == me) continue
                for (t in 0..3) if (ringSquare(state, other, tokens[other][t]) == square) { tokens[other][t] = IN_BASE; captured++ }
            }
        }
        val reachedHome = to == HOME
        val won = tokens[me].all { it == HOME }
        val bonus = dice == 6 || captured > 0 || reachedHome
        val event = LudoEvent.Moved(me, token, from, to, captured, reachedHome)
        val updated = state.copy(tokens = tokens, dice = null, lastEvent = event)
        return when {
            won -> GameMoveResult(updated.copy(status = GameStatus.Won(state.players[me].id)), true)
            bonus -> GameMoveResult(updated, true)
            else -> GameMoveResult(passTurn(updated), true)
        }
    }

    private fun passTurn(state: LudoState): LudoState =
        state.copy(nextPlayerIndex = (state.nextPlayerIndex + 1) % state.players.size, dice = null, consecutiveSixes = 0)

    override fun status(state: LudoState): GameStatus = state.status
}

/** Heuristic one-ply opponent: scores each token move by captures, safety, progress and exposure. */
object LudoAi : MindFreshAi<LudoState, LudoMove> {
    override fun chooseMove(state: LudoState, playerId: String, difficulty: Difficulty, seed: Long): LudoMove? {
        if (LudoEngine.currentPlayerId(state) != playerId) return null
        val legal = LudoEngine.legalMoves(state)
        if (legal.isEmpty()) return null
        if (legal.first() == LudoMove.Roll) return LudoMove.Roll
        val choice = SeededChoice(seed)
        if (choice.percent() < difficulty.blunderPercent) return choice.pick(legal)
        val me = state.nextPlayerIndex
        return legal.maxByOrNull { move -> score(state, me, (move as LudoMove.MoveToken).token) }
    }

    private fun score(state: LudoState, me: Int, token: Int): Int {
        val dice = state.dice ?: return 0
        val from = state.tokens[me][token]
        val to = if (from == LudoEngine.IN_BASE) 0 else from + dice
        val after = LudoEngine.applyMove(state, state.players[me].id, LudoMove.MoveToken(token)).newState
        var s = to * 2
        val ev = after.lastEvent as? LudoEvent.Moved
        if (ev != null) {
            s += ev.captured * 300
            if (ev.reachedHome) s += 250
        }
        if (from == LudoEngine.IN_BASE) s += 120
        if (to in 51..55) s += 60
        val square = LudoEngine.ringSquare(state, me, to)
        if (square >= 0) {
            if (LudoEngine.isSafe(square)) s += 70 else s -= exposure(state, me, square) * 55
        }
        val fromSquare = LudoEngine.ringSquare(state, me, from)
        if (fromSquare >= 0 && !LudoEngine.isSafe(fromSquare)) s += exposure(state, me, fromSquare) * 40
        return s
    }

    /** Opponent tokens within one dice roll behind [square]. */
    private fun exposure(state: LudoState, me: Int, square: Int): Int {
        var n = 0
        for (o in state.players.indices) {
            if (o == me) continue
            for (p in state.tokens[o]) {
                val sq = LudoEngine.ringSquare(state, o, p)
                if (sq < 0) continue
                val gap = (square - sq + LudoEngine.RING) % LudoEngine.RING
                if (gap in 1..6) n++
            }
        }
        return n
    }
}
