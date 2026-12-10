package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/**
 * American checkers (English draughts) on an 8x8 board, dark squares only ((row + col) odd).
 * Cells: 0 empty, 1 man of player 0, 2 king of player 0, 3 man of player 1, 4 king of player 1.
 * Player 0 starts at the bottom (rows 5-7) and moves up; player 1 starts at the top and moves down.
 * Captures are mandatory and multi-jumps must be completed; a man crowned mid-jump ends its turn.
 */
data class CheckersState(
    val players: List<GamePlayer>,
    val cells: List<Int> = CheckersEngine.initialCells(),
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress,
    /** Plies since the last capture or man move; 80 plies (40 moves each) without progress is a draw. */
    val quietPlies: Int = 0,
    /** Square currently mid-chain is never exposed: moves are always full paths. */
    val lastMove: CheckersMove? = null
) {
    init {
        require(players.size == 2) { "Checkers requires exactly two players." }
        require(cells.size == 64)
    }
}

/** A full move: [path] starts at the origin square and lists every landing square. */
data class CheckersMove(val path: List<Int>) {
    init { require(path.size >= 2) { "A move needs an origin and at least one destination." } }
    val from: Int get() = path.first()
    val to: Int get() = path.last()
}

object CheckersEngine : MindFreshGameEngine<CheckersState, CheckersMove> {
    override val gameId = "checkers"
    override val minimumPlayers = 2
    override val maximumPlayers = 2
    const val DRAW_QUIET_PLIES = 80

    fun initialCells(): List<Int> {
        val cells = MutableList(64) { 0 }
        for (r in 0..7) for (c in 0..7) if ((r + c) % 2 == 1) {
            if (r < 3) cells[r * 8 + c] = 3
            if (r > 4) cells[r * 8 + c] = 1
        }
        return cells
    }

    override fun newGame(players: List<GamePlayer>): CheckersState {
        require(players.size == 2) { "Checkers supports two players." }
        require(players.map { it.id }.distinct().size == 2) { "Player ids must be unique." }
        return CheckersState(players)
    }

    override fun currentPlayerId(state: CheckersState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    private fun owner(piece: Int) = when (piece) { 1, 2 -> 0; 3, 4 -> 1; else -> -1 }
    private fun isKing(piece: Int) = piece == 2 || piece == 4

    private fun directions(piece: Int): List<Pair<Int, Int>> = when {
        isKing(piece) -> listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
        owner(piece) == 0 -> listOf(-1 to -1, -1 to 1)
        else -> listOf(1 to -1, 1 to 1)
    }

    private fun crownRow(playerIndex: Int) = if (playerIndex == 0) 0 else 7

    /** All legal moves for [playerIndex]; captures are mandatory when any exist. */
    fun movesFor(cells: List<Int>, playerIndex: Int): List<CheckersMove> {
        val jumps = mutableListOf<CheckersMove>()
        val steps = mutableListOf<CheckersMove>()
        for (sq in 0..63) {
            val piece = cells[sq]
            if (owner(piece) != playerIndex) continue
            collectJumps(cells, sq, piece, playerIndex, listOf(sq), emptySet(), jumps)
            if (jumps.isEmpty()) {
                for ((dr, dc) in directions(piece)) {
                    val r = sq / 8 + dr
                    val c = sq % 8 + dc
                    if (r in 0..7 && c in 0..7 && cells[r * 8 + c] == 0) steps += CheckersMove(listOf(sq, r * 8 + c))
                }
            }
        }
        // jumps may have been collected for an earlier piece while steps were collected before; captures win.
        return if (jumps.isNotEmpty()) jumps else steps
    }

    private fun collectJumps(
        cells: List<Int>, square: Int, piece: Int, playerIndex: Int,
        path: List<Int>, captured: Set<Int>, out: MutableList<CheckersMove>
    ) {
        var extended = false
        for ((dr, dc) in directions(piece)) {
            val mr = square / 8 + dr
            val mc = square % 8 + dc
            val lr = mr + dr
            val lc = mc + dc
            if (lr !in 0..7 || lc !in 0..7 || mr !in 0..7 || mc !in 0..7) continue
            val mid = mr * 8 + mc
            val land = lr * 8 + lc
            if (mid in captured) continue
            if (owner(cells[mid]) != 1 - playerIndex) continue
            // The origin square counts as empty once the piece has left it.
            val landFree = cells[land] == 0 || land == path.first()
            if (!landFree) continue
            extended = true
            val newPath = path + land
            val crowned = !isKing(piece) && lr == crownRow(playerIndex)
            if (crowned) {
                out += CheckersMove(newPath)
            } else {
                collectJumps(cells, land, piece, playerIndex, newPath, captured + mid, out)
            }
        }
        if (!extended && path.size > 1) out += CheckersMove(path)
    }

    /** Squares captured by [move] on [cells]. */
    fun capturedSquares(move: CheckersMove): List<Int> =
        move.path.zipWithNext().mapNotNull { (a, b) ->
            val dr = b / 8 - a / 8
            if (kotlin.math.abs(dr) == 2) ((a / 8 + b / 8) / 2) * 8 + (a % 8 + b % 8) / 2 else null
        }

    override fun legalMoves(state: CheckersState): List<CheckersMove> =
        if (state.status != GameStatus.InProgress) emptyList() else movesFor(state.cells, state.nextPlayerIndex)

    override fun applyMove(state: CheckersState, playerId: String, move: CheckersMove): GameMoveResult<CheckersState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        val legal = legalMoves(state)
        if (move !in legal) {
            val mustCapture = legal.any { capturedSquares(it).isNotEmpty() }
            return GameMoveResult(state, false, if (mustCapture) "A capture is mandatory." else "That move is not legal.")
        }
        val cells = state.cells.toMutableList()
        val piece = cells[move.from]
        val captured = capturedSquares(move)
        cells[move.from] = 0
        captured.forEach { cells[it] = 0 }
        val crowns = !isKing(piece) && move.to / 8 == crownRow(state.nextPlayerIndex)
        cells[move.to] = if (crowns) piece + 1 else piece

        val quiet = if (captured.isNotEmpty() || !isKing(piece)) 0 else state.quietPlies + 1
        val next = 1 - state.nextPlayerIndex
        val status = when {
            movesFor(cells, next).isEmpty() -> GameStatus.Won(playerId)
            quiet >= DRAW_QUIET_PLIES -> GameStatus.Draw
            else -> GameStatus.InProgress
        }
        return GameMoveResult(state.copy(cells = cells, nextPlayerIndex = next, status = status, quietPlies = quiet, lastMove = move), true)
    }

    override fun status(state: CheckersState): GameStatus = state.status
}

object CheckersAi : MindFreshAi<CheckersState, CheckersMove> {
    override fun chooseMove(state: CheckersState, playerId: String, difficulty: Difficulty, seed: Long): CheckersMove? {
        if (CheckersEngine.currentPlayerId(state) != playerId) return null
        val legal = CheckersEngine.legalMoves(state)
        if (legal.isEmpty()) return null
        val me = state.players.indexOfFirst { it.id == playerId }
        val choice = SeededChoice(seed)
        if (choice.percent() < difficulty.blunderPercent) return choice.pick(legal)

        val (best, _) = AlphaBeta.best(
            state = state,
            depth = difficulty.searchDepth + 1,
            moves = { s -> CheckersEngine.legalMoves(s) },
            apply = { s, m -> CheckersEngine.applyMove(s, CheckersEngine.currentPlayerId(s)!!, m).newState },
            terminalScore = { s, depth ->
                when (val st = s.status) {
                    is GameStatus.Won -> if (s.players.indexOfFirst { it.id == st.playerId } == me) AlphaBeta.winScore(depth) else -AlphaBeta.winScore(depth)
                    GameStatus.Draw -> 0
                    GameStatus.InProgress -> null
                }
            },
            evaluate = { s -> evaluate(s.cells, me) },
            maximizing = { s -> s.nextPlayerIndex == me }
        )
        return best ?: legal.first()
    }

    private fun evaluate(cells: List<Int>, me: Int): Int {
        var score = 0
        for (sq in 0..63) {
            val piece = cells[sq]
            if (piece == 0) continue
            val owner = if (piece <= 2) 0 else 1
            val king = piece == 2 || piece == 4
            val row = sq / 8
            val advance = if (owner == 0) 7 - row else row
            val value = if (king) 175 else 100 + advance * 3
            val centre = if (sq % 8 in 2..5 && row in 2..5) 4 else 0
            score += if (owner == me) value + centre else -(value + centre)
        }
        return score
    }
}
