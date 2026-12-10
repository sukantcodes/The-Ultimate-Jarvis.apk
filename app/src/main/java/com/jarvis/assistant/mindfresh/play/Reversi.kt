package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/** Reversi/Othello 8x8. Cells: 0 empty, 1 = player 0 (black), 2 = player 1 (white). Index = row * 8 + col. */
data class ReversiState(
    val players: List<GamePlayer>,
    val cells: List<Int> = ReversiEngine.initialCells(),
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress,
    /** Player id who had no legal move and was skipped by the last move, if any. */
    val skippedPlayerId: String? = null,
    val lastCell: Int? = null
) {
    init {
        require(players.size == 2) { "Reversi requires exactly two players." }
        require(cells.size == 64)
    }

    fun count(slot: Int): Int = cells.count { it == slot }
}

data class ReversiMove(val cell: Int)

object ReversiEngine : MindFreshGameEngine<ReversiState, ReversiMove> {
    override val gameId = "reversi"
    override val minimumPlayers = 2
    override val maximumPlayers = 2

    private val dirs = listOf(-1 to -1, -1 to 0, -1 to 1, 0 to -1, 0 to 1, 1 to -1, 1 to 0, 1 to 1)

    fun initialCells(): List<Int> = MutableList(64) { 0 }.also {
        it[3 * 8 + 3] = 2; it[3 * 8 + 4] = 1; it[4 * 8 + 3] = 1; it[4 * 8 + 4] = 2
    }

    override fun newGame(players: List<GamePlayer>): ReversiState {
        require(players.size == 2) { "Reversi supports two players." }
        require(players.map { it.id }.distinct().size == 2) { "Player ids must be unique." }
        return ReversiState(players)
    }

    override fun currentPlayerId(state: ReversiState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    /** Cells flipped if [slot] plays [cell]; empty when the move is illegal. */
    fun flips(cells: List<Int>, cell: Int, slot: Int): List<Int> {
        if (cell !in 0..63 || cells[cell] != 0) return emptyList()
        val row = cell / 8
        val col = cell % 8
        val result = mutableListOf<Int>()
        for ((dr, dc) in dirs) {
            val run = mutableListOf<Int>()
            var r = row + dr
            var c = col + dc
            while (r in 0..7 && c in 0..7 && cells[r * 8 + c] == 3 - slot) {
                run += r * 8 + c
                r += dr; c += dc
            }
            if (run.isNotEmpty() && r in 0..7 && c in 0..7 && cells[r * 8 + c] == slot) result += run
        }
        return result
    }

    fun legalCells(cells: List<Int>, slot: Int): List<Int> = (0..63).filter { flips(cells, it, slot).isNotEmpty() }

    override fun legalMoves(state: ReversiState): List<ReversiMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else legalCells(state.cells, state.nextPlayerIndex + 1).map(::ReversiMove)

    override fun applyMove(state: ReversiState, playerId: String, move: ReversiMove): GameMoveResult<ReversiState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        val slot = state.nextPlayerIndex + 1
        val flipped = flips(state.cells, move.cell, slot)
        if (flipped.isEmpty()) return GameMoveResult(state, false, "That move does not flip any discs.")

        val cells = state.cells.toMutableList()
        cells[move.cell] = slot
        flipped.forEach { cells[it] = slot }

        var next = 1 - state.nextPlayerIndex
        var skipped: String? = null
        var status: GameStatus = GameStatus.InProgress
        if (legalCells(cells, next + 1).isEmpty()) {
            if (legalCells(cells, slot).isEmpty()) {
                val mine = cells.count { it == slot }
                val theirs = cells.count { it == 3 - slot }
                status = when {
                    mine > theirs -> GameStatus.Won(state.players[state.nextPlayerIndex].id)
                    theirs > mine -> GameStatus.Won(state.players[next].id)
                    else -> GameStatus.Draw
                }
            } else {
                skipped = state.players[next].id
                next = state.nextPlayerIndex
            }
        }
        return GameMoveResult(
            state.copy(cells = cells, nextPlayerIndex = next, status = status, skippedPlayerId = skipped, lastCell = move.cell),
            true
        )
    }

    override fun status(state: ReversiState): GameStatus = state.status
}

object ReversiAi : MindFreshAi<ReversiState, ReversiMove> {
    private val weights = intArrayOf(
        100, -20, 10, 5, 5, 10, -20, 100,
        -20, -50, -2, -2, -2, -2, -50, -20,
        10, -2, 1, 1, 1, 1, -2, 10,
        5, -2, 1, 0, 0, 1, -2, 5,
        5, -2, 1, 0, 0, 1, -2, 5,
        10, -2, 1, 1, 1, 1, -2, 10,
        -20, -50, -2, -2, -2, -2, -50, -20,
        100, -20, 10, 5, 5, 10, -20, 100
    )

    override fun chooseMove(state: ReversiState, playerId: String, difficulty: Difficulty, seed: Long): ReversiMove? {
        if (ReversiEngine.currentPlayerId(state) != playerId) return null
        val legal = ReversiEngine.legalMoves(state)
        if (legal.isEmpty()) return null
        val me = state.players.indexOfFirst { it.id == playerId } + 1
        val choice = SeededChoice(seed)
        if (choice.percent() < difficulty.blunderPercent) return choice.pick(legal)

        val (best, _) = AlphaBeta.best(
            state = state,
            depth = difficulty.searchDepth,
            moves = { s -> ReversiEngine.legalMoves(s) },
            apply = { s, m -> ReversiEngine.applyMove(s, ReversiEngine.currentPlayerId(s)!!, m).newState },
            terminalScore = { s, depth ->
                when (val st = s.status) {
                    is GameStatus.Won -> if (s.players.indexOfFirst { it.id == st.playerId } + 1 == me) AlphaBeta.winScore(depth) else -AlphaBeta.winScore(depth)
                    GameStatus.Draw -> 0
                    GameStatus.InProgress -> null
                }
            },
            evaluate = { s ->
                var total = 0
                for (i in 0..63) when (s.cells[i]) { me -> total += weights[i]; 0 -> {}; else -> total -= weights[i] }
                total + 3 * (ReversiEngine.legalCells(s.cells, me).size - ReversiEngine.legalCells(s.cells, 3 - me).size)
            },
            maximizing = { s -> s.nextPlayerIndex + 1 == me }
        )
        return best ?: legal.first()
    }
}
