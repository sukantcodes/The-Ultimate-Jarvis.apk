package com.jarvis.assistant.mindfresh.core

/**
 * Offline, immutable rules engines used by MindFresh. These engines contain no Android,
 * network, clock, or random-service dependencies; callers provide explicit moves.
 */

data class ConnectFourState(
    val players: List<GamePlayer>,
    val cells: List<Int?> = List(42) { null },
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress
)

data class ConnectFourMove(val column: Int)

object ConnectFourEngine : MindFreshGameEngine<ConnectFourState, ConnectFourMove> {
    override val gameId = "connect_four"
    override val minimumPlayers = 2
    override val maximumPlayers = 2

    override fun newGame(players: List<GamePlayer>): ConnectFourState {
        require(players.size == 2 && players.map { it.id }.distinct().size == 2)
        return ConnectFourState(players)
    }
    override fun currentPlayerId(state: ConnectFourState) =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null
    override fun legalMoves(state: ConnectFourState): List<ConnectFourMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else (0..6).filter { state.cells[it] == null }.map(::ConnectFourMove)
    override fun applyMove(state: ConnectFourState, playerId: String, move: ConnectFourMove): GameMoveResult<ConnectFourState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId || move.column !in 0..6) {
            return GameMoveResult(state, false, "Move is not allowed.")
        }
        val row = (5 downTo 0).firstOrNull { state.cells[it * 7 + move.column] == null }
            ?: return GameMoveResult(state, false, "That column is full.")
        val mark = state.nextPlayerIndex + 1
        val cells = state.cells.toMutableList().also { it[row * 7 + move.column] = mark }
        val won = hasFour(cells, row, move.column, mark)
        val next = (state.nextPlayerIndex + 1) % 2
        val status = when {
            won -> GameStatus.Won(playerId)
            cells.none { it == null } -> GameStatus.Draw
            else -> GameStatus.InProgress
        }
        return GameMoveResult(state.copy(cells = cells, nextPlayerIndex = next, status = status), true)
    }
    override fun status(state: ConnectFourState) = state.status

    private fun hasFour(cells: List<Int?>, row: Int, col: Int, mark: Int): Boolean {
        val directions = listOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)
        return directions.any { (dr, dc) ->
            1 + count(cells, row, col, dr, dc, mark) + count(cells, row, col, -dr, -dc, mark) >= 4
        }
    }
    private fun count(cells: List<Int?>, row: Int, col: Int, dr: Int, dc: Int, mark: Int): Int {
        var r = row + dr; var c = col + dc; var n = 0
        while (r in 0..5 && c in 0..6 && cells[r * 7 + c] == mark) { n++; r += dr; c += dc }
        return n
    }
}

data class ReversiState(
    val players: List<GamePlayer>,
    val cells: List<Int> = initialReversiBoard(),
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress
)
data class ReversiMove(val row: Int, val column: Int)

object ReversiEngine : MindFreshGameEngine<ReversiState, ReversiMove> {
    override val gameId = "reversi"
    override val minimumPlayers = 2
    override val maximumPlayers = 2
    override fun newGame(players: List<GamePlayer>): ReversiState {
        require(players.size == 2 && players.map { it.id }.distinct().size == 2)
        return ReversiState(players)
    }
    override fun currentPlayerId(state: ReversiState) =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null
    override fun legalMoves(state: ReversiState): List<ReversiMove> =
        if (state.status != GameStatus.InProgress) emptyList()
        else (0..7).flatMap { r -> (0..7).mapNotNull { c ->
            ReversiMove(r, c).takeIf { flips(state.cells, r, c, state.nextPlayerIndex + 1).isNotEmpty() }
        } }
    override fun applyMove(state: ReversiState, playerId: String, move: ReversiMove): GameMoveResult<ReversiState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId ||
            move.row !in 0..7 || move.column !in 0..7) return GameMoveResult(state, false, "Move is not allowed.")
        val mark = state.nextPlayerIndex + 1
        val flipped = flips(state.cells, move.row, move.column, mark)
        if (flipped.isEmpty()) return GameMoveResult(state, false, "That square is not a legal move.")
        val cells = state.cells.toMutableList()
        cells[move.row * 8 + move.column] = mark
        flipped.forEach { cells[it] = mark }
        val opponent = 3 - mark
        val nextIndex = 1 - state.nextPlayerIndex
        val hasNext = hasAnyMove(cells, opponent)
        val hasCurrent = hasAnyMove(cells, mark)
        val finalStatus = if (!hasNext && !hasCurrent) {
            val a = cells.count { it == 1 }; val b = cells.count { it == 2 }
            when { a == b -> GameStatus.Draw; a > b -> GameStatus.Won(state.players[0].id); else -> GameStatus.Won(state.players[1].id) }
        } else GameStatus.InProgress
        val actualNext = if (hasNext) nextIndex else state.nextPlayerIndex
        return GameMoveResult(state.copy(cells = cells, nextPlayerIndex = actualNext, status = finalStatus), true)
    }
    override fun status(state: ReversiState) = state.status

    private fun hasAnyMove(cells: List<Int>, mark: Int) =
        (0..7).any { r -> (0..7).any { c -> flips(cells, r, c, mark).isNotEmpty() } }
    private fun flips(cells: List<Int>, row: Int, col: Int, mark: Int): List<Int> {
        if (row !in 0..7 || col !in 0..7 || cells[row * 8 + col] != 0) return emptyList()
        val result = mutableListOf<Int>()
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            var r = row + dr; var c = col + dc
            val line = mutableListOf<Int>()
            while (r in 0..7 && c in 0..7 && cells[r * 8 + c] == 3 - mark) {
                line += r * 8 + c; r += dr; c += dc
            }
            if (line.isNotEmpty() && r in 0..7 && c in 0..7 && cells[r * 8 + c] == mark) result += line
        }
        return result
    }
}
private fun initialReversiBoard(): List<Int> = List(64) { index ->
    val r = index / 8; val c = index % 8
    when {
        r == 3 && c == 3 || r == 4 && c == 4 -> 1
        r == 3 && c == 4 || r == 4 && c == 3 -> 2
        else -> 0
    }
}

data class MemoryMatchState(
    val players: List<GamePlayer>,
    val cards: List<Int>,
    val matched: Set<Int> = emptySet(),
    val revealed: List<Int> = emptyList(),
    val scores: List<Int> = List(players.size) { 0 },
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress
)
data class MemoryMatchMove(val cardIndex: Int)

object MemoryMatchEngine : MindFreshGameEngine<MemoryMatchState, MemoryMatchMove> {
    override val gameId = "memory_match"
    override val minimumPlayers = 1
    override val maximumPlayers = 4
    override fun newGame(players: List<GamePlayer>): MemoryMatchState {
        require(players.size in 1..4 && players.map { it.id }.distinct().size == players.size)
        val deck = listOf(0, 1, 2, 3, 4, 5, 6, 7, 3, 0, 6, 1, 5, 2, 7, 4)
        return MemoryMatchState(players, deck)
    }
    override fun currentPlayerId(state: MemoryMatchState) =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null
    override fun legalMoves(state: MemoryMatchState): List<MemoryMatchMove> =
        if (state.status != GameStatus.InProgress || state.revealed.size >= 2) emptyList()
        else state.cards.indices.filter { it !in state.matched && it !in state.revealed }.map(::MemoryMatchMove)
    override fun applyMove(state: MemoryMatchState, playerId: String, move: MemoryMatchMove): GameMoveResult<MemoryMatchState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId ||
            move.cardIndex !in state.cards.indices || move.cardIndex in state.matched ||
            move.cardIndex in state.revealed || state.revealed.size >= 2) return GameMoveResult(state, false, "Card cannot be flipped.")
        val revealed = state.revealed + move.cardIndex
        if (revealed.size == 1) return GameMoveResult(state.copy(revealed = revealed), true)
        val match = state.cards[revealed[0]] == state.cards[revealed[1]]
        val nextScores = state.scores.toMutableList()
        val nextMatched = if (match) state.matched + revealed else state.matched
        if (match) nextScores[state.nextPlayerIndex]++
        val finished = nextMatched.size == state.cards.size
        val nextIndex = if (match || finished) state.nextPlayerIndex else (state.nextPlayerIndex + 1) % state.players.size
        val status = if (!finished) GameStatus.InProgress else {
            val high = nextScores.maxOrNull() ?: 0
            val winners = nextScores.indices.filter { nextScores[it] == high }
            if (winners.size == 1) GameStatus.Won(state.players[winners.single()].id) else GameStatus.Draw
        }
        return GameMoveResult(state.copy(matched = nextMatched, revealed = revealed, scores = nextScores,
            nextPlayerIndex = nextIndex, status = status), true)
    }
    fun hideResolvedCards(state: MemoryMatchState): MemoryMatchState =
        if (state.revealed.size == 2 && state.revealed.none { it in state.matched }) state.copy(revealed = emptyList())
        else if (state.revealed.size == 2) state.copy(revealed = emptyList()) else state
    override fun status(state: MemoryMatchState) = state.status
}

enum class SnakeDirection { UP, DOWN, LEFT, RIGHT }
data class SnakeState(
    val players: List<GamePlayer>,
    val width: Int = 12,
    val height: Int = 12,
    val body: List<Int> = listOf(78, 77, 76),
    val direction: SnakeDirection = SnakeDirection.RIGHT,
    val food: Int = 65,
    val score: Int = 0,
    val status: GameStatus = GameStatus.InProgress
)
data class SnakeMove(val direction: SnakeDirection)

object SnakeEngine : MindFreshGameEngine<SnakeState, SnakeMove> {
    override val gameId = "snake"
    override val minimumPlayers = 1
    override val maximumPlayers = 1
    override fun newGame(players: List<GamePlayer>): SnakeState {
        require(players.size == 1)
        return SnakeState(players)
    }
    override fun currentPlayerId(state: SnakeState) = if (state.status == GameStatus.InProgress) state.players.first().id else null
    override fun legalMoves(state: SnakeState): List<SnakeMove> =
        if (state.status != GameStatus.InProgress) emptyList() else SnakeDirection.entries
            .filter { !isReverse(state.direction, it) }.map(::SnakeMove)
    override fun applyMove(state: SnakeState, playerId: String, move: SnakeMove): GameMoveResult<SnakeState> {
        if (state.status != GameStatus.InProgress || playerId != state.players.first().id ||
            move.direction !in SnakeDirection.entries || isReverse(state.direction, move.direction)) {
            return GameMoveResult(state, false, "Direction is not allowed.")
        }
        val head = state.body.first()
        val row = head / state.width; val col = head % state.width
        val (nr, nc) = when (move.direction) {
            SnakeDirection.UP -> row - 1 to col
            SnakeDirection.DOWN -> row + 1 to col
            SnakeDirection.LEFT -> row to col - 1
            SnakeDirection.RIGHT -> row to col + 1
        }
        if (nr !in 0 until state.height || nc !in 0 until state.width) return GameMoveResult(state.copy(status = GameStatus.Draw), true, "Wall collision.")
        val nextHead = nr * state.width + nc
        val ate = nextHead == state.food
        val collisionBody = if (ate) state.body else state.body.dropLast(1)
        if (nextHead in collisionBody) return GameMoveResult(state.copy(status = GameStatus.Draw), true, "Self collision.")
        val body = listOf(nextHead) + if (ate) state.body else state.body.dropLast(1)
        val free = (0 until state.width * state.height).filter { it !in body }
        val food = if (ate) free.firstOrNull() ?: -1 else state.food
        val status = if (food == -1) GameStatus.Won(playerId) else GameStatus.InProgress
        return GameMoveResult(state.copy(body = body, direction = move.direction, food = food,
            score = state.score + if (ate) 1 else 0, status = status), true)
    }
    override fun status(state: SnakeState) = state.status
    private fun isReverse(a: SnakeDirection, b: SnakeDirection) =
        a == SnakeDirection.UP && b == SnakeDirection.DOWN || a == SnakeDirection.DOWN && b == SnakeDirection.UP ||
            a == SnakeDirection.LEFT && b == SnakeDirection.RIGHT || a == SnakeDirection.RIGHT && b == SnakeDirection.LEFT
}

data class DotsBoxesState(
    val players: List<GamePlayer>,
    val horizontalEdges: Set<Int> = emptySet(),
    val verticalEdges: Set<Int> = emptySet(),
    val boxOwners: List<Int?> = List(16) { null },
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress
)
data class DotsBoxesMove(val horizontal: Boolean, val row: Int, val column: Int)

object DotsBoxesEngine : MindFreshGameEngine<DotsBoxesState, DotsBoxesMove> {
    override val gameId = "dots_and_boxes"
    override val minimumPlayers = 2
    override val maximumPlayers = 2
    override fun newGame(players: List<GamePlayer>): DotsBoxesState {
        require(players.size == 2 && players.map { it.id }.distinct().size == 2)
        return DotsBoxesState(players)
    }
    override fun currentPlayerId(state: DotsBoxesState) =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null
    override fun legalMoves(state: DotsBoxesState): List<DotsBoxesMove> {
        if (state.status != GameStatus.InProgress) return emptyList()
        val result = mutableListOf<DotsBoxesMove>()
        for (r in 0..4) for (c in 0..3) if (r * 4 + c !in state.horizontalEdges) result += DotsBoxesMove(true, r, c)
        for (r in 0..3) for (c in 0..4) if (r * 5 + c !in state.verticalEdges) result += DotsBoxesMove(false, r, c)
        return result
    }
    override fun applyMove(state: DotsBoxesState, playerId: String, move: DotsBoxesMove): GameMoveResult<DotsBoxesState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId) return GameMoveResult(state, false, "Not your turn.")
        val valid = if (move.horizontal) move.row in 0..4 && move.column in 0..3
            else move.row in 0..3 && move.column in 0..4
        if (!valid) return GameMoveResult(state, false, "Edge is outside the board.")
        val key = if (move.horizontal) move.row * 4 + move.column else move.row * 5 + move.column
        if (if (move.horizontal) key in state.horizontalEdges else key in state.verticalEdges) return GameMoveResult(state, false, "Edge already exists.")
        val h = state.horizontalEdges.toMutableSet()
        val v = state.verticalEdges.toMutableSet()
        if (move.horizontal) h += key else v += key
        val owners = state.boxOwners.toMutableList()
        var claimed = 0
        for (r in 0..3) for (c in 0..3) {
            val index = r * 4 + c
            if (owners[index] == null && (r * 4 + c) in h && ((r + 1) * 4 + c) in h &&
                (r * 5 + c) in v && (r * 5 + c + 1) in v) {
                owners[index] = state.nextPlayerIndex + 1
                claimed++
            }
        }
        val done = owners.all { it != null }
        val next = if (claimed > 0) state.nextPlayerIndex else 1 - state.nextPlayerIndex
        val scores = listOf(owners.count { it == 1 }, owners.count { it == 2 })
        val status = if (!done) GameStatus.InProgress else when {
            scores[0] == scores[1] -> GameStatus.Draw
            scores[0] > scores[1] -> GameStatus.Won(state.players[0].id)
            else -> GameStatus.Won(state.players[1].id)
        }
        return GameMoveResult(state.copy(horizontalEdges = h, verticalEdges = v, boxOwners = owners,
            nextPlayerIndex = next, status = status), true)
    }
    override fun status(state: DotsBoxesState) = state.status
}

data class CheckersPiece(val player: Int, val king: Boolean = false)
data class CheckersState(
    val players: List<GamePlayer>,
    val cells: List<CheckersPiece?> = initialCheckersBoard(),
    val nextPlayerIndex: Int = 0,
    val status: GameStatus = GameStatus.InProgress
)
data class CheckersMove(val from: Int, val to: Int)

object CheckersEngine : MindFreshGameEngine<CheckersState, CheckersMove> {
    override val gameId = "checkers"
    override val minimumPlayers = 2
    override val maximumPlayers = 2
    override fun newGame(players: List<GamePlayer>): CheckersState {
        require(players.size == 2 && players.map { it.id }.distinct().size == 2)
        return CheckersState(players)
    }
    override fun currentPlayerId(state: CheckersState) =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null
    override fun legalMoves(state: CheckersState): List<CheckersMove> {
        if (state.status != GameStatus.InProgress) return emptyList()
        val player = state.nextPlayerIndex + 1
        val moves = state.cells.indices.flatMap { from -> legalFrom(state.cells, from, player) }
        return if (moves.any { kotlin.math.abs(it.to / 8 - it.from / 8) == 2 }) moves.filter {
            kotlin.math.abs(it.to / 8 - it.from / 8) == 2
        } else moves
    }
    override fun applyMove(state: CheckersState, playerId: String, move: CheckersMove): GameMoveResult<CheckersState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId ||
            move !in legalMoves(state)) return GameMoveResult(state, false, "Illegal checkers move.")
        val piece = state.cells[move.from]!!
        val cells = state.cells.toMutableList()
        cells[move.from] = null
        cells[move.to] = piece.copy(king = piece.king || move.to / 8 == if (piece.player == 1) 7 else 0)
        if (kotlin.math.abs(move.to / 8 - move.from / 8) == 2) cells[((move.from / 8 + move.to / 8) / 2) * 8 + (move.from % 8 + move.to % 8) / 2] = null
        val next = 1 - state.nextPlayerIndex
        val opponentMoves = cells.indices.any { legalFrom(cells, it, next + 1).isNotEmpty() }
        val opponentPieces = cells.any { it?.player == next + 1 }
        val status = if (!opponentMoves || !opponentPieces) GameStatus.Won(playerId) else GameStatus.InProgress
        return GameMoveResult(state.copy(cells = cells, nextPlayerIndex = next, status = status), true)
    }
    override fun status(state: CheckersState) = state.status

    private fun legalFrom(cells: List<CheckersPiece?>, from: Int, player: Int): List<CheckersMove> {
        val piece = cells.getOrNull(from)?.takeIf { it.player == player } ?: return emptyList()
        val r = from / 8; val c = from % 8
        val rows = if (piece.king) listOf(-1, 1) else if (player == 1) listOf(1) else listOf(-1)
        val result = mutableListOf<CheckersMove>()
        for (dr in rows) for (dc in listOf(-1, 1)) {
            val nr = r + dr; val nc = c + dc
            if (nr !in 0..7 || nc !in 0..7) continue
            val to = nr * 8 + nc
            if (cells[to] == null) result += CheckersMove(from, to)
            else if (cells[to]?.player != player) {
                val jr = nr + dr; val jc = nc + dc
                if (jr in 0..7 && jc in 0..7 && cells[jr * 8 + jc] == null) result += CheckersMove(from, jr * 8 + jc)
            }
        }
        return result
    }
}
private fun initialCheckersBoard(): List<CheckersPiece?> = List(64) { index ->
    val r = index / 8; val c = index % 8
    when {
        (r + c) % 2 == 1 && r < 3 -> CheckersPiece(1)
        (r + c) % 2 == 1 && r > 4 -> CheckersPiece(2)
        else -> null
    }
}
