package com.jarvis.assistant.mindfresh.core

/**
 * Deterministic, offline-perfect Tic-Tac-Toe opponent.
 *
 * This is deliberately separate from the rules engine: the engine remains the sole authority
 * for accepting moves, while this class only recommends a legal move.
 */
object TicTacToeAi {
    private val preferredCells = listOf(4, 0, 2, 6, 8, 1, 3, 5, 7)
    private val winningLines = listOf(
        listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8),
        listOf(0, 3, 6), listOf(1, 4, 7), listOf(2, 5, 8),
        listOf(0, 4, 8), listOf(2, 4, 6)
    )

    /**
     * Returns the best legal move for [playerId], or null when it is not that player's turn
     * or the game has ended. Never performs network or Android operations.
     */
    fun chooseMove(state: TicTacToeState, playerId: String): TicTacToeMove? {
        if (state.status != GameStatus.InProgress) return null
        if (TicTacToeEngine.currentPlayerId(state) != playerId) return null

        val aiMark = TicTacToeEngine.markForPlayer(state, playerId) ?: return null
        val opponentMark = if (aiMark == "X") "O" else "X"
        val board = state.cells.toMutableList()
        var bestMove: Int? = null
        var bestScore = Int.MIN_VALUE

        for (cell in preferredCells) {
            if (board[cell] != null) continue
            board[cell] = aiMark
            val score = minimax(board, opponentMark, aiMark, opponentMark, 1)
            board[cell] = null
            if (score > bestScore) {
                bestScore = score
                bestMove = cell
            }
        }
        return bestMove?.let(::TicTacToeMove)
    }

    private fun minimax(
        board: MutableList<String?>,
        turn: String,
        aiMark: String,
        opponentMark: String,
        depth: Int
    ): Int {
        val winner = winnerOf(board)
        if (winner == aiMark) return 10 - depth
        if (winner == opponentMark) return depth - 10
        if (board.none { it == null }) return 0

        val maximizing = turn == aiMark
        var best = if (maximizing) Int.MIN_VALUE else Int.MAX_VALUE
        for (cell in preferredCells) {
            if (board[cell] != null) continue
            board[cell] = turn
            val nextTurn = if (turn == aiMark) opponentMark else aiMark
            val score = minimax(board, nextTurn, aiMark, opponentMark, depth + 1)
            board[cell] = null
            best = if (maximizing) maxOf(best, score) else minOf(best, score)
        }
        return best
    }

    private fun winnerOf(board: List<String?>): String? =
        winningLines.firstNotNullOfOrNull { line ->
            val mark = board[line[0]]
            if (mark != null && line.all { board[it] == mark }) mark else null
        }
}
