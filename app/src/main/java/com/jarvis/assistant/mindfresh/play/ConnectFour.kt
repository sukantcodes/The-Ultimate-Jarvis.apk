package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/** Connect Four: 7 columns x 6 rows. Row 0 is the top. Cells hold 0 (empty) or the 1-based player slot. */
data class ConnectFourState(
    val players: List<GamePlayer>,
    val cells: List<Int> = List(ConnectFourEngine.COLS * ConnectFourEngine.ROWS) { 0 },
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress,
    val winningCells: List<Int> = emptyList(),
    val lastCell: Int? = null
) {
    init {
        require(players.size == 2) { "Connect Four requires exactly two players." }
        require(cells.size == ConnectFourEngine.COLS * ConnectFourEngine.ROWS)
    }
}

data class ConnectFourMove(val column: Int)

object ConnectFourEngine : MindFreshGameEngine<ConnectFourState, ConnectFourMove> {
    const val COLS = 7
    const val ROWS = 6
    override val gameId = "connect_four"
    override val minimumPlayers = 2
    override val maximumPlayers = 2

    private val directions = listOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)

    override fun newGame(players: List<GamePlayer>): ConnectFourState {
        require(players.size == 2) { "Connect Four supports two players." }
        require(players.map { it.id }.distinct().size == 2) { "Player ids must be unique." }
        return ConnectFourState(players)
    }

    override fun currentPlayerId(state: ConnectFourState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    /** Lowest empty row in [column], or -1 when the column is full or out of range. */
    fun landingRow(cells: List<Int>, column: Int): Int {
        if (column !in 0 until COLS) return -1
        for (row in ROWS - 1 downTo 0) if (cells[row * COLS + column] == 0) return row
        return -1
    }

    override fun legalMoves(state: ConnectFourState): List<ConnectFourMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else (0 until COLS).filter { landingRow(state.cells, it) >= 0 }.map(::ConnectFourMove)

    override fun applyMove(state: ConnectFourState, playerId: String, move: ConnectFourMove): GameMoveResult<ConnectFourState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        val row = landingRow(state.cells, move.column)
        if (row < 0) return GameMoveResult(state, false, "That column is full or does not exist.")

        val slot = state.nextPlayerIndex + 1
        val cells = state.cells.toMutableList().also { it[row * COLS + move.column] = slot }
        val line = winningLine(cells, row, move.column, slot)
        val status = when {
            line.isNotEmpty() -> GameStatus.Won(playerId)
            cells.none { it == 0 } -> GameStatus.Draw
            else -> GameStatus.InProgress
        }
        return GameMoveResult(
            state.copy(
                cells = cells,
                nextPlayerIndex = 1 - state.nextPlayerIndex,
                status = status,
                winningCells = line,
                lastCell = row * COLS + move.column
            ),
            true
        )
    }

    override fun status(state: ConnectFourState): GameStatus = state.status

    internal fun winningLine(cells: List<Int>, row: Int, col: Int, slot: Int): List<Int> {
        for ((dr, dc) in directions) {
            val line = mutableListOf(row * COLS + col)
            for (sign in intArrayOf(1, -1)) {
                var r = row + dr * sign
                var c = col + dc * sign
                while (r in 0 until ROWS && c in 0 until COLS && cells[r * COLS + c] == slot) {
                    line += r * COLS + c
                    r += dr * sign
                    c += dc * sign
                }
            }
            if (line.size >= 4) return line.sorted()
        }
        return emptyList()
    }
}

object ConnectFourAi : MindFreshAi<ConnectFourState, ConnectFourMove> {
    private val columnOrder = listOf(3, 2, 4, 1, 5, 0, 6)

    override fun chooseMove(state: ConnectFourState, playerId: String, difficulty: Difficulty, seed: Long): ConnectFourMove? {
        if (ConnectFourEngine.currentPlayerId(state) != playerId) return null
        val legal = ConnectFourEngine.legalMoves(state)
        if (legal.isEmpty()) return null
        val me = state.players.indexOfFirst { it.id == playerId } + 1
        val choice = SeededChoice(seed)

        // Easy mode occasionally plays a random legal move, but never skips a win or a forced block.
        val forced = immediateWin(state, me) ?: immediateWin(state, 3 - me)
        if (forced != null) return ConnectFourMove(forced)
        if (choice.percent() < difficulty.blunderPercent) return choice.pick(legal)

        val ordered = columnOrder
        val (best, _) = AlphaBeta.best(
            state = state,
            depth = difficulty.searchDepth + 1,
            moves = { s -> ordered.filter { ConnectFourEngine.landingRow(s.cells, it) >= 0 && s.status == GameStatus.InProgress }.map(::ConnectFourMove) },
            apply = { s, m -> ConnectFourEngine.applyMove(s, ConnectFourEngine.currentPlayerId(s)!!, m).newState },
            terminalScore = { s, depth ->
                when (val st = s.status) {
                    is GameStatus.Won -> if (s.players.indexOfFirst { it.id == st.playerId } + 1 == me) AlphaBeta.winScore(depth) else -AlphaBeta.winScore(depth)
                    GameStatus.Draw -> 0
                    GameStatus.InProgress -> null
                }
            },
            evaluate = { s -> evaluate(s.cells, me) },
            maximizing = { s -> s.nextPlayerIndex + 1 == me }
        )
        return best ?: legal.first()
    }

    /** Column where [slot] would win immediately, if any. */
    private fun immediateWin(state: ConnectFourState, slot: Int): Int? {
        for (col in columnOrder) {
            val row = ConnectFourEngine.landingRow(state.cells, col)
            if (row < 0) continue
            val trial = state.cells.toMutableList().also { it[row * ConnectFourEngine.COLS + col] = slot }
            if (ConnectFourEngine.winningLine(trial, row, col, slot).isNotEmpty()) return col
        }
        return null
    }

    private fun evaluate(cells: List<Int>, me: Int): Int {
        val cols = ConnectFourEngine.COLS
        val rows = ConnectFourEngine.ROWS
        var score = 0
        for (r in 0 until rows) if (cells[r * cols + 3] == me) score += 3 else if (cells[r * cols + 3] == 3 - me) score -= 3
        val dirs = listOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)
        for (r in 0 until rows) for (c in 0 until cols) for ((dr, dc) in dirs) {
            val er = r + dr * 3
            val ec = c + dc * 3
            if (er !in 0 until rows || ec !in 0 until cols) continue
            var mine = 0
            var theirs = 0
            for (i in 0..3) when (cells[(r + dr * i) * cols + c + dc * i]) { me -> mine++; 0 -> {}; else -> theirs++ }
            if (mine > 0 && theirs > 0) continue
            score += windowScore(mine) - windowScore(theirs)
        }
        return score
    }

    private fun windowScore(count: Int) = when (count) { 2 -> 4; 3 -> 25; else -> 0 }
}
