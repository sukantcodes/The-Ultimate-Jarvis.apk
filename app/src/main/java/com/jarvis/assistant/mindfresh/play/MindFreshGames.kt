package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/** Language-neutral reasons a move is good or notable; rendered in the player's language by [MindFreshPhrases]. */
enum class ExplainKind {
    WINS, CAPTURE, CAPTURE_PIECE, CHECK, CASTLE, PROMOTE, CROWN, FLIPS, CORNER, BOX, MATCH, MISMATCH,
    FOOD, CENTER, BLOCK, EXTEND, HOME, LEAVE_BASE, SAFE, ADVANCE, GENERIC, STEP
}

/** [count] is the number of things affected (discs flipped, boxes closed) or a chess piece type for captures. */
data class Explanation(val kind: ExplainKind, val count: Int = 0)

data class MoveAnalysis(val moment: Moment, val explanation: Explanation)

/** Everything the session layer needs to know about one game, independent of how it is drawn. */
data class GameSetup(
    val gameId: String,
    val players: List<GamePlayer>,
    val difficulty: Difficulty = Difficulty.MEDIUM,
    val seed: Long = 0L,
    val options: Map<String, Int> = emptyMap()
)

interface MindFreshGame<S, M> {
    val id: String
    val title: String
    val tagline: String
    /** Key the UI maps to a drawn icon; no Android types here. */
    val iconKey: String
    val engine: MindFreshGameEngine<S, M>
    val ai: MindFreshAi<S, M>
    /** True when a move only advances on a UI timer (Snake). */
    val realtime: Boolean get() = false
    val coachable: Boolean get() = true

    fun create(setup: GameSetup): S
    fun encode(move: M): String
    fun decode(text: String): M?
    /** Short, language-neutral label for [move] played from [state]. */
    fun label(state: S, move: M): String
    /** Plain-text description of the position: this is how JARVIS "sees" the board. */
    fun summary(state: S): String
    fun analyze(before: S, move: M, after: S): MoveAnalysis
    /** Why [move] is allowed by the rules, in plain words (used by the Game Coach to teach legality). */
    fun whyLegal(state: S, move: M): L3
    fun drills(): List<CoachDrill<S, M>>
}

private fun requirePlayers(game: MindFreshGame<*, *>, setup: GameSetup) {
    require(setup.players.size in game.engine.minimumPlayers..game.engine.maximumPlayers) {
        "${game.title} needs ${game.engine.minimumPlayers}-${game.engine.maximumPlayers} players."
    }
}

private val TTT_LINES = listOf(
    listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8),
    listOf(0, 3, 6), listOf(1, 4, 7), listOf(2, 5, 8),
    listOf(0, 4, 8), listOf(2, 4, 6)
)

private fun squareLabel(sq: Int) = "${'a' + sq % 8}${8 - sq / 8}"

object TicTacToeGame : MindFreshGame<TicTacToeState, TicTacToeMove> {
    override val id = "tic_tac_toe"; override val title = "Tic-Tac-Toe"; override val iconKey = "tic_tac_toe"
    override val tagline = "Three in a row. JARVIS never blunders on Hard."
    override val engine = TicTacToeEngine
    override val ai: MindFreshAi<TicTacToeState, TicTacToeMove> = TicTacToeAiAdapter
    override fun create(setup: GameSetup): TicTacToeState { requirePlayers(this, setup); return TicTacToeEngine.newGame(setup.players) }
    override fun encode(move: TicTacToeMove) = move.cell.toString()
    override fun decode(text: String) = text.toIntOrNull()?.takeIf { it in 0..8 }?.let(::TicTacToeMove)
    override fun label(state: TicTacToeState, move: TicTacToeMove) = "${'A' + move.cell % 3}${move.cell / 3 + 1}"
    override fun summary(state: TicTacToeState): String =
        (0..2).joinToString("/") { r -> (0..2).joinToString("") { c -> state.cells[r * 3 + c] ?: "." } } +
            " (X=${state.players[0].displayName}, O=${state.players[1].displayName})"

    override fun analyze(before: TicTacToeState, move: TicTacToeMove, after: TicTacToeState): MoveAnalysis {
        if (after.status is GameStatus.Won) return MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.WINS))
        val opponentMark = if (before.nextPlayerIndex == 0) "O" else "X"
        val blocked = TTT_LINES.any { line ->
            move.cell in line && line.filter { it != move.cell }.all { before.cells[it] == opponentMark }
        }
        return when {
            blocked -> MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.BLOCK))
            move.cell == 4 -> MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.CENTER))
            else -> MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.GENERIC))
        }
    }

    override fun whyLegal(state: TicTacToeState, move: TicTacToeMove) = WhyLegal.ticTacToe()
    override fun drills() = CoachDrills.ticTacToe()
}

private object TicTacToeAiAdapter : MindFreshAi<TicTacToeState, TicTacToeMove> {
    override fun chooseMove(state: TicTacToeState, playerId: String, difficulty: Difficulty, seed: Long): TicTacToeMove? {
        val best = TicTacToeAi.chooseMove(state, playerId) ?: return null
        val choice = SeededChoice(seed)
        if (choice.percent() < difficulty.blunderPercent) {
            return choice.pick(TicTacToeEngine.legalMoves(state))
        }
        return best
    }
}

object ConnectFourGame : MindFreshGame<ConnectFourState, ConnectFourMove> {
    override val id = "connect_four"; override val title = "Connect Four"; override val iconKey = "connect_four"
    override val tagline = "Drop discs and line up four."
    override val engine = ConnectFourEngine; override val ai = ConnectFourAi
    override fun create(setup: GameSetup): ConnectFourState { requirePlayers(this, setup); return ConnectFourEngine.newGame(setup.players) }
    override fun encode(move: ConnectFourMove) = move.column.toString()
    override fun decode(text: String) = text.toIntOrNull()?.takeIf { it in 0 until ConnectFourEngine.COLS }?.let(::ConnectFourMove)
    override fun label(state: ConnectFourState, move: ConnectFourMove) = "col ${move.column + 1}"
    override fun summary(state: ConnectFourState): String =
        (0 until ConnectFourEngine.ROWS).joinToString("/") { r ->
            (0 until ConnectFourEngine.COLS).joinToString("") { c -> when (state.cells[r * ConnectFourEngine.COLS + c]) { 1 -> "X"; 2 -> "O"; else -> "." } }
        } + " (X=${state.players[0].displayName}, O=${state.players[1].displayName})"

    override fun analyze(before: ConnectFourState, move: ConnectFourMove, after: ConnectFourState): MoveAnalysis {
        if (after.status is GameStatus.Won) return MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.WINS))
        val opp = 2 - before.nextPlayerIndex // the other player's slot (1-based)
        val row = ConnectFourEngine.landingRow(before.cells, move.column)
        val trial = before.cells.toMutableList().also { it[row * ConnectFourEngine.COLS + move.column] = opp }
        if (ConnectFourEngine.winningLine(trial, row, move.column, opp).isNotEmpty()) {
            return MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.BLOCK))
        }
        return if (move.column == 3) MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.CENTER))
        else MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.EXTEND))
    }

    override fun whyLegal(state: ConnectFourState, move: ConnectFourMove) = WhyLegal.connectFour()
    override fun drills() = CoachDrills.connectFour()
}

object ReversiGame : MindFreshGame<ReversiState, ReversiMove> {
    override val id = "reversi"; override val title = "Reversi"; override val iconKey = "reversi"
    override val tagline = "Outflank to flip discs. Corners decide games."
    override val engine = ReversiEngine; override val ai = ReversiAi
    override fun create(setup: GameSetup): ReversiState { requirePlayers(this, setup); return ReversiEngine.newGame(setup.players) }
    override fun encode(move: ReversiMove) = move.cell.toString()
    override fun decode(text: String) = text.toIntOrNull()?.takeIf { it in 0..63 }?.let(::ReversiMove)
    override fun label(state: ReversiState, move: ReversiMove) = squareLabel(move.cell)
    override fun summary(state: ReversiState): String =
        (0..7).joinToString("/") { r -> (0..7).joinToString("") { c -> when (state.cells[r * 8 + c]) { 1 -> "B"; 2 -> "W"; else -> "." } } } +
            " (B=${state.players[0].displayName} ${state.count(1)}, W=${state.players[1].displayName} ${state.count(2)})"

    override fun analyze(before: ReversiState, move: ReversiMove, after: ReversiState): MoveAnalysis {
        val flipped = ReversiEngine.flips(before.cells, move.cell, before.nextPlayerIndex + 1).size
        return when {
            move.cell in intArrayOf(0, 7, 56, 63) -> MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.CORNER, flipped))
            flipped >= 4 -> MoveAnalysis(Moment.CAPTURE, Explanation(ExplainKind.FLIPS, flipped))
            else -> MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.FLIPS, flipped))
        }
    }

    override fun whyLegal(state: ReversiState, move: ReversiMove) =
        WhyLegal.reversi(ReversiEngine.flips(state.cells, move.cell, state.nextPlayerIndex + 1).size)
    override fun drills() = CoachDrills.reversi()
}

object CheckersGame : MindFreshGame<CheckersState, CheckersMove> {
    override val id = "checkers"; override val title = "Checkers"; override val iconKey = "checkers"
    override val tagline = "Jump to capture. King your men."
    override val engine = CheckersEngine; override val ai = CheckersAi
    override fun create(setup: GameSetup): CheckersState { requirePlayers(this, setup); return CheckersEngine.newGame(setup.players) }
    override fun encode(move: CheckersMove) = move.path.joinToString("-")
    override fun decode(text: String): CheckersMove? {
        val path = text.split('-').map { it.toIntOrNull() ?: return null }
        return if (path.size >= 2 && path.all { it in 0..63 }) CheckersMove(path) else null
    }
    override fun label(state: CheckersState, move: CheckersMove) = move.path.joinToString("→") { squareLabel(it) }
    override fun summary(state: CheckersState): String =
        (0..7).joinToString("/") { r -> (0..7).joinToString("") { c -> when (state.cells[r * 8 + c]) { 1 -> "x"; 2 -> "X"; 3 -> "o"; 4 -> "O"; else -> "." } } } +
            " (x=${state.players[0].displayName} moves up, o=${state.players[1].displayName}; capital = king)"

    override fun analyze(before: CheckersState, move: CheckersMove, after: CheckersState): MoveAnalysis {
        val captures = CheckersEngine.capturedSquares(move).size
        val crowned = before.cells[move.from] in 1..3 && before.cells[move.from] % 2 == 1 && after.cells[move.to] == before.cells[move.from] + 1
        return when {
            captures > 0 -> MoveAnalysis(Moment.CAPTURE, Explanation(ExplainKind.CAPTURE, captures))
            crowned -> MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.CROWN))
            else -> MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.ADVANCE))
        }
    }

    override fun whyLegal(state: CheckersState, move: CheckersMove) =
        CheckersEngine.capturedSquares(move).let { if (it.isNotEmpty()) WhyLegal.checkersCapture(it.size) else WhyLegal.checkersStep() }
    override fun drills() = CoachDrills.checkers()
}

object DotsAndBoxesGame : MindFreshGame<DotsAndBoxesState, DotsAndBoxesMove> {
    override val id = "dots_and_boxes"; override val title = "Dots and Boxes"; override val iconKey = "dots_and_boxes"
    override val tagline = "Close boxes, earn extra turns. 2 to 4 players."
    override val engine = DotsAndBoxesEngine; override val ai = DotsAndBoxesAi
    override fun create(setup: GameSetup): DotsAndBoxesState {
        requirePlayers(this, setup)
        return DotsAndBoxesEngine.newGame(setup.players, setup.options["cols"] ?: 4, setup.options["rows"] ?: 4)
    }
    override fun encode(move: DotsAndBoxesMove) = move.edge.toString()
    override fun decode(text: String) = text.toIntOrNull()?.takeIf { it >= 0 }?.let(::DotsAndBoxesMove)
    override fun label(state: DotsAndBoxesState, move: DotsAndBoxesMove) = "line ${move.edge + 1}"
    override fun summary(state: DotsAndBoxesState): String =
        "${state.boxCols}x${state.boxRows} boxes, ${state.drawnEdges.size}/${state.edgeCount} lines drawn; scores " +
            state.players.indices.joinToString(", ") { "${state.players[it].displayName}=${state.scoreOf(it)}" }

    override fun analyze(before: DotsAndBoxesState, move: DotsAndBoxesMove, after: DotsAndBoxesState): MoveAnalysis {
        val closed = after.boxOwners.indices.count { before.boxOwners[it] == -1 && after.boxOwners[it] != -1 }
        if (closed > 0) return MoveAnalysis(Moment.SCORE, Explanation(ExplainKind.BOX, closed))
        val gift = DotsAndBoxesEngine.boxesTouching(before, move.edge).any {
            DotsAndBoxesEngine.sidesDrawn(after, it) == 3
        }
        return if (gift) MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.GENERIC))
        else MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.SAFE))
    }

    override fun whyLegal(state: DotsAndBoxesState, move: DotsAndBoxesMove) = WhyLegal.dots()
    override fun drills() = CoachDrills.dotsAndBoxes()
}

object MemoryMatchGame : MindFreshGame<MemoryMatchState, MemoryMatchMove> {
    override val id = "memory_match"; override val title = "Memory Match"; override val iconKey = "memory_match"
    override val tagline = "Flip pairs and remember where everything is."
    override val engine = MemoryMatchEngine; override val ai = MemoryMatchAi
    override fun create(setup: GameSetup): MemoryMatchState {
        requirePlayers(this, setup)
        return MemoryMatchEngine.newGame(setup.players, setup.options["pairs"] ?: MemoryMatchEngine.DEFAULT_PAIRS, setup.seed)
    }
    override fun encode(move: MemoryMatchMove) = move.card.toString()
    override fun decode(text: String) = text.toIntOrNull()?.takeIf { it >= 0 }?.let(::MemoryMatchMove)
    override fun label(state: MemoryMatchState, move: MemoryMatchMove) = "card ${move.card + 1}"
    override fun summary(state: MemoryMatchState): String =
        "${state.matched.size / 2}/${state.faces.size / 2} pairs matched; scores " +
            state.players.indices.joinToString(", ") { "${state.players[it].displayName}=${state.scores[it]}" } +
            "; ${state.seenUnmatched.size} unmatched cards have been seen"

    override fun analyze(before: MemoryMatchState, move: MemoryMatchMove, after: MemoryMatchState): MoveAnalysis {
        val first = before.firstPick ?: return MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.GENERIC))
        return if (before.faces[first] == before.faces[move.card]) MoveAnalysis(Moment.SCORE, Explanation(ExplainKind.MATCH))
        else MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.MISMATCH))
    }

    override fun whyLegal(state: MemoryMatchState, move: MemoryMatchMove) =
        if (state.firstPick == null) WhyLegal.memoryFirst() else WhyLegal.memorySecond()
    override fun drills() = CoachDrills.memoryMatch()
}

object SnakeGame : MindFreshGame<SnakeState, SnakeMove> {
    override val id = "snake"; override val title = "Snake"; override val iconKey = "snake"
    override val tagline = "Eat, grow, and never touch yourself."
    override val engine = SnakeEngine; override val ai = SnakeAi
    override val realtime = true
    override val coachable = false
    override fun create(setup: GameSetup): SnakeState {
        requirePlayers(this, setup)
        return SnakeEngine.newGame(setup.players, setup.options["rows"] ?: SnakeEngine.DEFAULT_ROWS, setup.options["cols"] ?: SnakeEngine.DEFAULT_COLS, setup.seed)
    }
    override fun encode(move: SnakeMove) = move.direction.name
    override fun decode(text: String) = SnakeDirection.entries.firstOrNull { it.name == text }?.let(::SnakeMove)
    override fun label(state: SnakeState, move: SnakeMove) = when (move.direction) {
        SnakeDirection.UP -> "↑"; SnakeDirection.DOWN -> "↓"; SnakeDirection.LEFT -> "←"; SnakeDirection.RIGHT -> "→"
    }
    override fun summary(state: SnakeState) =
        "Snake length ${state.snake.size}, score ${state.score}, heading ${state.heading.name.lowercase()}" + if (state.crashed) ", crashed" else ""

    override fun analyze(before: SnakeState, move: SnakeMove, after: SnakeState): MoveAnalysis =
        if (after.score > before.score) MoveAnalysis(Moment.SCORE, Explanation(ExplainKind.FOOD))
        else MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.STEP))

    override fun whyLegal(state: SnakeState, move: SnakeMove) = WhyLegal.snake()
    override fun drills(): List<CoachDrill<SnakeState, SnakeMove>> = emptyList()
}

object ChessGame : MindFreshGame<ChessState, ChessMove> {
    override val id = "chess"; override val title = "Chess"; override val iconKey = "chess"
    override val tagline = "Full rules, real engine. Check, castle, promote."
    override val engine = ChessEngine; override val ai = ChessAi
    override fun create(setup: GameSetup): ChessState { requirePlayers(this, setup); return ChessEngine.newGame(setup.players) }
    override fun encode(move: ChessMove) = ChessEngine.describe(move)
    override fun decode(text: String): ChessMove? = runCatching {
        val promo = if (text.length == 5) when (text[4]) { 'n' -> 2; 'b' -> 3; 'r' -> 4; 'q' -> 5; else -> return null } else 0
        ChessMove(ChessEngine.squareOf(text.substring(0, 2)), ChessEngine.squareOf(text.substring(2, 4)), promo)
    }.getOrNull()
    override fun label(state: ChessState, move: ChessMove) = "${ChessEngine.squareName(move.from)}→${ChessEngine.squareName(move.to)}"
    override fun summary(state: ChessState) = "FEN ${ChessEngine.toFen(state)}" + if (state.inCheck) " (check)" else ""

    override fun analyze(before: ChessState, move: ChessMove, after: ChessState): MoveAnalysis {
        val mover = kotlin.math.abs(before.cells[move.from])
        val victim = kotlin.math.abs(before.cells[move.to])
        val enPassant = mover == ChessPiece.PAWN && move.to == before.enPassantSquare && victim == 0 && move.from % 8 != move.to % 8
        return when {
            after.status is GameStatus.Won -> MoveAnalysis(Moment.CHECK, Explanation(ExplainKind.WINS))
            after.inCheck -> MoveAnalysis(Moment.CHECK, Explanation(ExplainKind.CHECK))
            victim != 0 -> MoveAnalysis(Moment.CAPTURE, Explanation(ExplainKind.CAPTURE_PIECE, victim))
            enPassant -> MoveAnalysis(Moment.CAPTURE, Explanation(ExplainKind.CAPTURE_PIECE, ChessPiece.PAWN))
            move.promotion != 0 -> MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.PROMOTE, move.promotion))
            mover == ChessPiece.KING && kotlin.math.abs(move.to - move.from) == 2 -> MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.CASTLE))
            else -> MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.GENERIC, mover))
        }
    }

    override fun whyLegal(state: ChessState, move: ChessMove): L3 {
        val piece = kotlin.math.abs(state.cells[move.from])
        val castle = piece == ChessPiece.KING && kotlin.math.abs(move.to - move.from) == 2
        val enPassant = piece == ChessPiece.PAWN && move.to == state.enPassantSquare && state.cells[move.to] == 0 && move.from % 8 != move.to % 8
        return WhyLegal.chess(piece, castle, move.promotion != 0, enPassant)
    }
    override fun drills() = CoachDrills.chess()
}

object LudoGame : MindFreshGame<LudoState, LudoMove> {
    override val id = "ludo"; override val title = "Ludo"; override val iconKey = "ludo"
    override val tagline = "Roll, race home, send rivals back. 2 to 4 players."
    override val engine = LudoEngine; override val ai = LudoAi
    override fun create(setup: GameSetup): LudoState { requirePlayers(this, setup); return LudoEngine.newGame(setup.players, setup.seed) }
    override fun encode(move: LudoMove) = when (move) { LudoMove.Roll -> "R"; is LudoMove.MoveToken -> "T${move.token}" }
    override fun decode(text: String): LudoMove? = when {
        text == "R" -> LudoMove.Roll
        text.length == 2 && text[0] == 'T' && text[1] in '0'..'3' -> LudoMove.MoveToken(text[1] - '0')
        else -> null
    }
    override fun label(state: LudoState, move: LudoMove) = when (move) { LudoMove.Roll -> "roll"; is LudoMove.MoveToken -> "token ${move.token + 1}" }
    override fun summary(state: LudoState) =
        state.players.indices.joinToString("; ") { i -> "${state.players[i].displayName}: " + state.tokens[i].joinToString(",") { if (it == -1) "base" else if (it == 56) "home" else "p$it" } } +
            (state.dice?.let { "; dice $it" } ?: "")

    override fun analyze(before: LudoState, move: LudoMove, after: LudoState): MoveAnalysis {
        if (move == LudoMove.Roll) return MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.GENERIC))
        val ev = after.lastEvent as? LudoEvent.Moved ?: return MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.GENERIC))
        return when {
            ev.captured > 0 -> MoveAnalysis(Moment.CAPTURE, Explanation(ExplainKind.CAPTURE, ev.captured))
            ev.reachedHome -> MoveAnalysis(Moment.SCORE, Explanation(ExplainKind.HOME))
            ev.from == LudoEngine.IN_BASE -> MoveAnalysis(Moment.SPECIAL, Explanation(ExplainKind.LEAVE_BASE))
            else -> MoveAnalysis(Moment.NORMAL, Explanation(ExplainKind.ADVANCE))
        }
    }

    override fun whyLegal(state: LudoState, move: LudoMove): L3 = when (move) {
        LudoMove.Roll -> WhyLegal.ludoRoll()
        is LudoMove.MoveToken -> if (state.tokens[state.nextPlayerIndex][move.token] == LudoEngine.IN_BASE) WhyLegal.ludoRelease() else WhyLegal.ludoAdvance(state.dice ?: 0)
    }
    override fun drills() = CoachDrills.ludo()
}

/** The only list of games the launcher may show; every entry is fully implemented and tested. */
object MindFreshGames {
    val all: List<MindFreshGame<*, *>> = listOf(
        LudoGame, TicTacToeGame, ChessGame, CheckersGame, ConnectFourGame,
        SnakeGame, MemoryMatchGame, ReversiGame, DotsAndBoxesGame
    )

    fun byId(id: String): MindFreshGame<*, *>? = all.firstOrNull { it.id == id }

    /** Starts a fresh session. Throws [IllegalArgumentException] for an unknown game or invalid player count. */
    fun start(setup: GameSetup, context: MindFreshSessionContext = MindFreshSessionContext()): GameSession<*, *> =
        sessionFor(requireNotNull(byId(setup.gameId)) { "Unknown game: ${setup.gameId}" }, setup, context)

    private fun <S, M> sessionFor(game: MindFreshGame<S, M>, setup: GameSetup, context: MindFreshSessionContext): GameSession<S, M> =
        GameSession(game, setup, context)
}
