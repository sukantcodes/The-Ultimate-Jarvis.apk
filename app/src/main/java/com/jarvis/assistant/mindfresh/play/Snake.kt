package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

enum class SnakeDirection(val dRow: Int, val dCol: Int) {
    UP(-1, 0), DOWN(1, 0), LEFT(0, -1), RIGHT(0, 1);

    fun opposite(): SnakeDirection = when (this) { UP -> DOWN; DOWN -> UP; LEFT -> RIGHT; RIGHT -> LEFT }
}

/**
 * Single-player Snake. Each accepted move advances the snake exactly one cell in [SnakeMove.direction]
 * (the UI drives it from a timer, so nothing runs in the background when the game is paused).
 * Hitting a wall or the snake ends the run: [crashed] is true and the status is [GameStatus.Draw]
 * (finished without a winner; the score is what counts). Filling the whole board is a win.
 * [snake] lists cells head-first as row * cols + col. Food placement is seeded and therefore reproducible.
 */
data class SnakeState(
    val player: GamePlayer,
    val rows: Int = SnakeEngine.DEFAULT_ROWS,
    val cols: Int = SnakeEngine.DEFAULT_COLS,
    val snake: List<Int>,
    val food: Int?,
    val heading: SnakeDirection = SnakeDirection.RIGHT,
    val score: Int = 0,
    val crashed: Boolean = false,
    val seed: Long = 0L,
    val ticks: Int = 0,
    val status: GameStatus = GameStatus.InProgress
) {
    val isFinished: Boolean get() = status != GameStatus.InProgress
}

data class SnakeMove(val direction: SnakeDirection)

object SnakeEngine : MindFreshGameEngine<SnakeState, SnakeMove> {
    const val DEFAULT_ROWS = 16
    const val DEFAULT_COLS = 12
    override val gameId = "snake"
    override val minimumPlayers = 1
    override val maximumPlayers = 1

    override fun newGame(players: List<GamePlayer>): SnakeState = newGame(players, DEFAULT_ROWS, DEFAULT_COLS, 0L)

    fun newGame(players: List<GamePlayer>, rows: Int, cols: Int, seed: Long): SnakeState {
        require(players.size == 1) { "Snake is a single-player game." }
        require(rows >= 5 && cols >= 5) { "Board must be at least 5x5." }
        val head = (rows / 2) * cols + cols / 2
        val snake = listOf(head, head - 1, head - 2)
        return SnakeState(
            player = players.first(), rows = rows, cols = cols, snake = snake,
            food = placeFood(rows, cols, snake, seed, 0), seed = seed
        )
    }

    private fun placeFood(rows: Int, cols: Int, snake: List<Int>, seed: Long, salt: Int): Int? {
        val occupied = snake.toHashSet()
        val free = (0 until rows * cols).filter { it !in occupied }
        if (free.isEmpty()) return null
        return free[java.util.Random(seed * 31 + salt).nextInt(free.size)]
    }

    override fun currentPlayerId(state: SnakeState): String? =
        if (state.status == GameStatus.InProgress) state.player.id else null

    /** Directions that do not reverse straight into the neck. */
    override fun legalMoves(state: SnakeState): List<SnakeMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else SnakeDirection.entries.filter { it != state.heading.opposite() }.map(::SnakeMove)

    override fun applyMove(state: SnakeState, playerId: String, move: SnakeMove): GameMoveResult<SnakeState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        if (move.direction == state.heading.opposite()) return GameMoveResult(state, false, "The snake cannot reverse into itself.")

        val head = state.snake.first()
        val r = head / state.cols + move.direction.dRow
        val c = head % state.cols + move.direction.dCol
        if (r !in 0 until state.rows || c !in 0 until state.cols) {
            return GameMoveResult(state.copy(crashed = true, status = GameStatus.Draw, heading = move.direction), true, "Hit the wall.")
        }
        val newHead = r * state.cols + c
        val eating = newHead == state.food
        // The tail cell frees up this tick unless the snake grows.
        val body = if (eating) state.snake else state.snake.dropLast(1)
        if (newHead in body) {
            return GameMoveResult(state.copy(crashed = true, status = GameStatus.Draw, heading = move.direction), true, "Hit itself.")
        }
        val snake = listOf(newHead) + body
        val score = state.score + if (eating) 1 else 0
        val food = if (eating) placeFood(state.rows, state.cols, snake, state.seed, score) else state.food
        val status: GameStatus = if (food == null) GameStatus.Won(playerId) else GameStatus.InProgress
        return GameMoveResult(
            state.copy(snake = snake, food = food, heading = move.direction, score = score, ticks = state.ticks + 1, status = status),
            true
        )
    }

    override fun status(state: SnakeState): GameStatus = state.status
}

/** Autopilot used for hints and demos: steers toward the food without trapping itself where avoidable. */
object SnakeAi : MindFreshAi<SnakeState, SnakeMove> {
    override fun chooseMove(state: SnakeState, playerId: String, difficulty: Difficulty, seed: Long): SnakeMove? {
        if (SnakeEngine.currentPlayerId(state) != playerId) return null
        val safe = SnakeEngine.legalMoves(state).filter { survives(state, it) }
        if (safe.isEmpty()) return SnakeEngine.legalMoves(state).firstOrNull()
        val food = state.food ?: return safe.first()
        val fr = food / state.cols
        val fc = food % state.cols
        val head = state.snake.first()
        return safe.minByOrNull {
            kotlin.math.abs(head / state.cols + it.direction.dRow - fr) + kotlin.math.abs(head % state.cols + it.direction.dCol - fc)
        }
    }

    private fun survives(state: SnakeState, move: SnakeMove): Boolean {
        val result = SnakeEngine.applyMove(state, state.player.id, move)
        return result.accepted && !result.newState.crashed
    }
}
