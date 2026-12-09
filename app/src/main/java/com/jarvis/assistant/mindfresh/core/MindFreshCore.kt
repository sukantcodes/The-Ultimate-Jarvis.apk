package com.jarvis.assistant.mindfresh.core

/**
 * MindFresh's platform-independent game foundation.
 *
 * Keep rules and state transitions here, separate from Android UI, voice, and network code.
 * A game must remain playable when every remote service is unavailable.
 */

enum class PlayerKind { HUMAN, JARVIS }

data class GamePlayer(
    val id: String,
    val displayName: String,
    val kind: PlayerKind = PlayerKind.HUMAN
) {
    init {
        require(id.isNotBlank()) { "Player id cannot be blank." }
        require(displayName.isNotBlank()) { "Player name cannot be blank." }
    }
}

sealed interface GameStatus {
    data object InProgress : GameStatus
    data class Won(val playerId: String) : GameStatus
    data object Draw : GameStatus
}

data class GameMoveResult<S>(
    val newState: S,
    val accepted: Boolean,
    val message: String? = null
)

interface MindFreshGameEngine<S, M> {
    val gameId: String
    val minimumPlayers: Int
    val maximumPlayers: Int

    fun newGame(players: List<GamePlayer>): S
    fun currentPlayerId(state: S): String?
    fun legalMoves(state: S): List<M>
    fun applyMove(state: S, playerId: String, move: M): GameMoveResult<S>
    fun status(state: S): GameStatus
}

/** Immutable Tic-Tac-Toe state; safe to render and inspect from any UI layer. */
data class TicTacToeState(
    val players: List<GamePlayer>,
    val cells: List<String?> = List(9) { null },
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress
) {
    init {
        require(players.size == 2) { "Tic-Tac-Toe requires exactly two players." }
        require(cells.size == 9) { "Tic-Tac-Toe board must contain 9 cells." }
        require(nextPlayerIndex in players.indices)
    }
}

data class TicTacToeMove(val cell: Int) {
    init { require(cell in 0..8) { "Cell must be between 0 and 8." } }
}

object TicTacToeEngine : MindFreshGameEngine<TicTacToeState, TicTacToeMove> {
    override val gameId: String = "tic_tac_toe"
    override val minimumPlayers: Int = 2
    override val maximumPlayers: Int = 2

    private val winningLines = listOf(
        listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8),
        listOf(0, 3, 6), listOf(1, 4, 7), listOf(2, 5, 8),
        listOf(0, 4, 8), listOf(2, 4, 6)
    )

    override fun newGame(players: List<GamePlayer>): TicTacToeState {
        require(players.size == 2) { "Tic-Tac-Toe supports two players." }
        require(players.map { it.id }.distinct().size == 2) { "Player ids must be unique." }
        return TicTacToeState(players = players)
    }

    override fun status(state: TicTacToeState): GameStatus = state.status

    override fun currentPlayerId(state: TicTacToeState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    override fun legalMoves(state: TicTacToeState): List<TicTacToeMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else state.cells.indices.filter { state.cells[it] == null }.map(::TicTacToeMove)

    override fun applyMove(
        state: TicTacToeState,
        playerId: String,
        move: TicTacToeMove
    ): GameMoveResult<TicTacToeState> {
        if (state.status != GameStatus.InProgress) {
            return GameMoveResult(state, false, "The game has already finished.")
        }
        if (playerId != currentPlayerId(state)) {
            return GameMoveResult(state, false, "It is not this player's turn.")
        }
        if (move.cell !in 0..8 || state.cells[move.cell] != null) {
            return GameMoveResult(state, false, "That cell is not available.")
        }

        val mark = if (state.nextPlayerIndex == 0) "X" else "O"
        val updatedCells = state.cells.toMutableList().also { it[move.cell] = mark }
        val winningLine = winningLines.firstOrNull { line ->
            line.all { updatedCells[it] == mark }
        }
        val nextIndex = (state.nextPlayerIndex + 1) % state.players.size
        val updatedStatus = when {
            winningLine != null -> GameStatus.Won(playerId)
            updatedCells.none { it == null } -> GameStatus.Draw
            else -> GameStatus.InProgress
        }
        val updatedState = state.copy(
            cells = updatedCells,
            nextPlayerIndex = nextIndex,
            status = updatedStatus
        )
        return GameMoveResult(updatedState, true)
    }

    fun markForPlayer(state: TicTacToeState, playerId: String): String? {
        val index = state.players.indexOfFirst { it.id == playerId }
        return when (index) { 0 -> "X"; 1 -> "O"; else -> null }
    }
}

/** Only register engines that are implemented and playable; never advertise placeholder games. */
object MindFreshGameCatalog {
    val engines: List<MindFreshGameEngine<*, *>> = listOf(
        TicTacToeEngine,
        ConnectFourEngine,
        ReversiEngine,
        MemoryMatchEngine,
        SnakeEngine,
        DotsBoxesEngine,
        CheckersEngine,
        ChessEngine,
        LudoEngine
    )

    fun contains(gameId: String): Boolean = engines.any { it.gameId == gameId }
}
