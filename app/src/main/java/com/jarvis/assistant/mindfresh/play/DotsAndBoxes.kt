package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/**
 * Dots and Boxes for 2-4 players on a [boxCols] x [boxRows] grid of boxes.
 * Horizontal edges are numbered first (row-major, (boxRows+1) x boxCols), then vertical edges (boxRows x (boxCols+1)).
 * Completing a box scores it and grants another turn.
 */
data class DotsAndBoxesState(
    val players: List<GamePlayer>,
    val boxCols: Int = DotsAndBoxesEngine.DEFAULT_COLS,
    val boxRows: Int = DotsAndBoxesEngine.DEFAULT_ROWS,
    val drawnEdges: Set<Int> = emptySet(),
    /** Owner player index per box, or -1 while unclaimed. Box index = row * boxCols + col. */
    val boxOwners: List<Int> = List(boxCols * boxRows) { -1 },
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress,
    val lastEdge: Int? = null
) {
    init {
        require(players.size in 2..4) { "Dots and Boxes supports 2 to 4 players." }
        require(boxCols in 1..8 && boxRows in 1..8) { "Grid must be between 1x1 and 8x8 boxes." }
        require(boxOwners.size == boxCols * boxRows)
    }

    val edgeCount: Int get() = (boxRows + 1) * boxCols + boxRows * (boxCols + 1)
    fun scoreOf(playerIndex: Int): Int = boxOwners.count { it == playerIndex }
}

data class DotsAndBoxesMove(val edge: Int)

object DotsAndBoxesEngine : MindFreshGameEngine<DotsAndBoxesState, DotsAndBoxesMove> {
    const val DEFAULT_COLS = 4
    const val DEFAULT_ROWS = 4
    override val gameId = "dots_and_boxes"
    override val minimumPlayers = 2
    override val maximumPlayers = 4

    override fun newGame(players: List<GamePlayer>): DotsAndBoxesState = newGame(players, DEFAULT_COLS, DEFAULT_ROWS)

    fun newGame(players: List<GamePlayer>, cols: Int, rows: Int): DotsAndBoxesState {
        require(players.size in 2..4) { "Dots and Boxes supports 2 to 4 players." }
        require(players.map { it.id }.distinct().size == players.size) { "Player ids must be unique." }
        return DotsAndBoxesState(players, boxCols = cols, boxRows = rows)
    }

    /** The four edge ids around the box at ([row], [col]): top, bottom, left, right. */
    fun boxEdges(state: DotsAndBoxesState, row: Int, col: Int): List<Int> {
        val horizontalCount = (state.boxRows + 1) * state.boxCols
        return listOf(
            row * state.boxCols + col,
            (row + 1) * state.boxCols + col,
            horizontalCount + row * (state.boxCols + 1) + col,
            horizontalCount + row * (state.boxCols + 1) + col + 1
        )
    }

    /** Boxes (as indices) that touch [edge]. */
    fun boxesTouching(state: DotsAndBoxesState, edge: Int): List<Int> {
        val horizontalCount = (state.boxRows + 1) * state.boxCols
        val result = mutableListOf<Int>()
        if (edge < horizontalCount) {
            val r = edge / state.boxCols
            val c = edge % state.boxCols
            if (r > 0) result += (r - 1) * state.boxCols + c
            if (r < state.boxRows) result += r * state.boxCols + c
        } else {
            val e = edge - horizontalCount
            val r = e / (state.boxCols + 1)
            val c = e % (state.boxCols + 1)
            if (c > 0) result += r * state.boxCols + (c - 1)
            if (c < state.boxCols) result += r * state.boxCols + c
        }
        return result
    }

    fun sidesDrawn(state: DotsAndBoxesState, box: Int, edges: Set<Int> = state.drawnEdges): Int =
        boxEdges(state, box / state.boxCols, box % state.boxCols).count { it in edges }

    override fun currentPlayerId(state: DotsAndBoxesState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    override fun legalMoves(state: DotsAndBoxesState): List<DotsAndBoxesMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else (0 until state.edgeCount).filter { it !in state.drawnEdges }.map(::DotsAndBoxesMove)

    override fun applyMove(state: DotsAndBoxesState, playerId: String, move: DotsAndBoxesMove): GameMoveResult<DotsAndBoxesState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        if (move.edge !in 0 until state.edgeCount) return GameMoveResult(state, false, "That line does not exist.")
        if (move.edge in state.drawnEdges) return GameMoveResult(state, false, "That line is already drawn.")

        val edges = state.drawnEdges + move.edge
        val owners = state.boxOwners.toMutableList()
        var completed = 0
        for (box in boxesTouching(state, move.edge)) {
            if (owners[box] == -1 && sidesDrawn(state, box, edges) == 4) {
                owners[box] = state.nextPlayerIndex
                completed++
            }
        }
        val finished = owners.none { it == -1 }
        val next = if (completed > 0 || finished) state.nextPlayerIndex else (state.nextPlayerIndex + 1) % state.players.size
        val status: GameStatus = if (finished) {
            val scores = state.players.indices.map { idx -> owners.count { it == idx } }
            val top = scores.max()
            val leaders = scores.withIndex().filter { it.value == top }
            if (leaders.size == 1) GameStatus.Won(state.players[leaders.first().index].id) else GameStatus.Draw
        } else GameStatus.InProgress
        return GameMoveResult(
            state.copy(drawnEdges = edges, boxOwners = owners, nextPlayerIndex = next, status = status, lastEdge = move.edge),
            true
        )
    }

    override fun status(state: DotsAndBoxesState): GameStatus = state.status
}

object DotsAndBoxesAi : MindFreshAi<DotsAndBoxesState, DotsAndBoxesMove> {
    override fun chooseMove(state: DotsAndBoxesState, playerId: String, difficulty: Difficulty, seed: Long): DotsAndBoxesMove? {
        if (DotsAndBoxesEngine.currentPlayerId(state) != playerId) return null
        val legal = DotsAndBoxesEngine.legalMoves(state)
        if (legal.isEmpty()) return null
        val choice = SeededChoice(seed)

        val capturing = legal.filter { completes(state, it.edge) }
        if (choice.percent() < difficulty.blunderPercent && capturing.isEmpty()) return choice.pick(legal)
        if (capturing.isNotEmpty()) return capturing.first()

        val safe = legal.filter { gives(state, it.edge) == 0 }
        if (safe.isNotEmpty()) return choice.pick(safe)

        // Every move gives something away: hand over the smallest sacrifice.
        val cheapest = legal.minOf { chainGift(state, it.edge) }
        return legal.first { chainGift(state, it.edge) == cheapest }
    }

    private fun completes(state: DotsAndBoxesState, edge: Int): Boolean =
        DotsAndBoxesEngine.boxesTouching(state, edge).any {
            state.boxOwners[it] == -1 && DotsAndBoxesEngine.sidesDrawn(state, it) == 3
        }

    /** Number of boxes that would be left with exactly three sides after drawing [edge]. */
    private fun gives(state: DotsAndBoxesState, edge: Int): Int {
        val after = state.drawnEdges + edge
        return DotsAndBoxesEngine.boxesTouching(state, edge).count {
            state.boxOwners[it] == -1 && DotsAndBoxesEngine.sidesDrawn(state, it, after) == 3
        }
    }

    /** Boxes an opponent could greedily capture in a row after [edge] is drawn. */
    private fun chainGift(state: DotsAndBoxesState, edge: Int): Int {
        var edges = state.drawnEdges + edge
        val taken = HashSet<Int>()
        var progress = true
        while (progress) {
            progress = false
            for (box in state.boxOwners.indices) {
                if (state.boxOwners[box] != -1 || box in taken) continue
                if (DotsAndBoxesEngine.sidesDrawn(state, box, edges) == 3) {
                    val row = box / state.boxCols
                    val col = box % state.boxCols
                    val missing = DotsAndBoxesEngine.boxEdges(state, row, col).first { it !in edges }
                    edges = edges + missing
                    taken += box
                    DotsAndBoxesEngine.boxesTouching(state, missing).forEach { other ->
                        if (other != box && state.boxOwners[other] == -1 && DotsAndBoxesEngine.sidesDrawn(state, other, edges) == 4) taken += other
                    }
                    progress = true
                }
            }
        }
        return taken.size
    }
}
