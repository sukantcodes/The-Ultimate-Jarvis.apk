package com.jarvis.assistant.mindfresh.core

/**
 * Ludo engine. Dice values are supplied by the caller so the rules remain deterministic
 * and unit-testable; the Android screen is responsible for rolling a random die.
 *
 * Token progress: -1 = yard, 0..51 = shared track, 52..56 = home lane, 57 = finished.
 */
data class LudoState(
    val players: List<GamePlayer>,
    val tokenProgress: List<List<Int>> = List(players.size) { List(4) { -1 } },
    val nextPlayerIndex: Int = 0,
    val pendingDice: Int? = null,
    val status: GameStatus = GameStatus.InProgress
)

data class LudoMove(val tokenIndex: Int)

object LudoEngine : MindFreshGameEngine<LudoState, LudoMove> {
    override val gameId = "ludo"
    override val minimumPlayers = 2
    override val maximumPlayers = 4
    private val safeSquares = setOf(0, 8, 13, 21, 26, 34, 39, 47)

    override fun newGame(players: List<GamePlayer>): LudoState {
        require(players.size in 2..4 && players.map { it.id }.distinct().size == players.size)
        return LudoState(players)
    }

    override fun currentPlayerId(state: LudoState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    /** Roll is explicit to keep the core engine deterministic and independently testable. */
    fun rollDice(state: LudoState, playerId: String, dice: Int): GameMoveResult<LudoState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId ||
            state.pendingDice != null || dice !in 1..6) {
            return GameMoveResult(state, false, "Dice roll is not allowed.")
        }
        val rolled = state.copy(pendingDice = dice)
        if (legalMoves(rolled).isEmpty()) {
            val passed = rolled.copy(pendingDice = null, nextPlayerIndex = (state.nextPlayerIndex + 1) % state.players.size)
            return GameMoveResult(passed, true, "No token can move. Turn passed.")
        }
        return GameMoveResult(rolled, true)
    }

    override fun legalMoves(state: LudoState): List<LudoMove> {
        val dice = state.pendingDice ?: return emptyList()
        if (state.status != GameStatus.InProgress) return emptyList()
        return state.tokenProgress[state.nextPlayerIndex].indices.filter { index ->
            val progress = state.tokenProgress[state.nextPlayerIndex][index]
            when {
                progress == -1 -> dice == 6
                progress >= 57 -> false
                else -> progress + dice <= 57
            }
        }.map(::LudoMove)
    }

    override fun applyMove(state: LudoState, playerId: String, move: LudoMove): GameMoveResult<LudoState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId ||
            move !in legalMoves(state)) return GameMoveResult(state, false, "Illegal Ludo move.")
        val dice = state.pendingDice ?: return GameMoveResult(state, false, "Roll the die first.")
        val playerIndex = state.nextPlayerIndex
        val oldProgress = state.tokenProgress[playerIndex][move.tokenIndex]
        val newProgress = if (oldProgress == -1) 0 else oldProgress + dice
        val tokens = state.tokenProgress.map { it.toMutableList() }.toMutableList()
        tokens[playerIndex][move.tokenIndex] = newProgress
        var captured = false
        if (newProgress in 0..51) {
            val landing = (playerIndex * 13 + newProgress) % 52
            if (landing !in safeSquares) {
                for (opponent in tokens.indices) {
                    if (opponent == playerIndex) continue
                    for (token in tokens[opponent].indices) {
                        val progress = tokens[opponent][token]
                        if (progress in 0..51 && (opponent * 13 + progress) % 52 == landing) {
                            tokens[opponent][token] = -1
                            captured = true
                        }
                    }
                }
            }
        }
        val won = tokens[playerIndex].all { it == 57 }
        val keepTurn = dice == 6 || captured
        val nextIndex = if (keepTurn) playerIndex else (playerIndex + 1) % state.players.size
        val nextStatus = if (won) GameStatus.Won(playerId) else GameStatus.InProgress
        return GameMoveResult(state.copy(
            tokenProgress = tokens.map { it.toList() },
            nextPlayerIndex = nextIndex,
            pendingDice = null,
            status = nextStatus
        ), true, if (captured) "Captured an opponent token." else null)
    }

    override fun status(state: LudoState) = state.status

    fun globalTrackSquare(playerIndex: Int, progress: Int): Int? =
        if (playerIndex !in 0..3 || progress !in 0..51) null else (playerIndex * 13 + progress) % 52

    fun isSafeSquare(square: Int): Boolean = square in safeSquares
}
