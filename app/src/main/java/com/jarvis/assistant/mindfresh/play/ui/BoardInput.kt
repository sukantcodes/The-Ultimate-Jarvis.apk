package com.jarvis.assistant.mindfresh.play.ui

import com.jarvis.assistant.mindfresh.play.CheckersMove
import com.jarvis.assistant.mindfresh.play.ChessMove
import com.jarvis.assistant.mindfresh.play.ConnectFourMove
import com.jarvis.assistant.mindfresh.play.DotsAndBoxesMove
import com.jarvis.assistant.mindfresh.play.GameSession
import com.jarvis.assistant.mindfresh.play.LudoMove
import com.jarvis.assistant.mindfresh.play.MemoryMatchMove
import com.jarvis.assistant.mindfresh.play.ReversiMove
import com.jarvis.assistant.mindfresh.play.SnakeMove
import com.jarvis.assistant.mindfresh.core.TicTacToeMove

/** What the player did on the board; the view never decides what a tap means. */
sealed interface BoardTap {
    data class Cell(val row: Int, val col: Int) : BoardTap
    data class Edge(val edge: Int) : BoardTap
    data class LudoToken(val token: Int) : BoardTap
}

/** Interaction state drawn on top of the position: selection, legal targets, hints and temporarily revealed cards. */
data class BoardOverlay(
    val selected: Int? = null,
    val targets: Set<Int> = emptySet(),
    val hintFrom: Int? = null,
    val hintTo: Int? = null,
    val hintEdge: Int? = null,
    val reveal: Set<Int> = emptySet()
)

/** Outcome of one tap. At most one of [move] and [choices] is set; otherwise only the selection changed. */
data class TapResult(
    val move: Any? = null,
    /** Several legal moves share this tap (chess promotion): the UI asks which one. */
    val choices: List<Any> = emptyList(),
    val selected: Int? = null,
    val targets: Set<Int> = emptySet()
)

/**
 * Turns taps into legal moves using only the session's own legal-move list, so the board can never offer or play
 * something the engine would reject. Pure Kotlin so every game's input is unit tested without a device.
 */
object BoardInput {
    fun memoryColumns(cardCount: Int): Int = if (cardCount <= 16) 4 else 6

    /** Legal destinations/targets to show right now for the player to move, given an optional selected square. */
    fun overlayFor(session: GameSession<*, *>, selected: Int?): BoardOverlay {
        val moves = session.legalMoves()
        return when (session.game.id) {
            "ludo" -> BoardOverlay(targets = moves.filterIsInstance<LudoMove.MoveToken>().map { it.token }.toSet())
            "reversi" -> BoardOverlay(targets = moves.filterIsInstance<ReversiMove>().map { it.cell }.toSet())
            "chess", "checkers" -> {
                val sel = selected?.takeIf { s -> moves.any { fromOf(it) == s } }
                BoardOverlay(selected = sel, targets = if (sel == null) emptySet() else moves.filter { fromOf(it) == sel }.mapNotNull { toOf(it) }.toSet())
            }
            else -> BoardOverlay()
        }
    }

    fun resolve(session: GameSession<*, *>, tap: BoardTap, selected: Int?): TapResult {
        val moves = session.legalMoves()
        if (moves.isEmpty()) return TapResult()
        when (tap) {
            is BoardTap.Edge -> return TapResult(move = moves.firstOrNull { it is DotsAndBoxesMove && it.edge == tap.edge })
            is BoardTap.LudoToken -> return TapResult(move = moves.firstOrNull { it is LudoMove.MoveToken && it.token == tap.token })
            is BoardTap.Cell -> Unit
        }
        val cell = tap as BoardTap.Cell
        return when (session.game.id) {
            "tic_tac_toe" -> TapResult(move = moves.firstOrNull { it is TicTacToeMove && it.cell == cell.row * 3 + cell.col })
            "connect_four" -> TapResult(move = moves.firstOrNull { it is ConnectFourMove && it.column == cell.col })
            "reversi" -> TapResult(move = moves.firstOrNull { it is ReversiMove && it.cell == cell.row * 8 + cell.col })
            "memory_match" -> {
                val columns = memoryColumnsOf(session)
                TapResult(move = moves.firstOrNull { it is MemoryMatchMove && it.card == cell.row * columns + cell.col })
            }
            "chess", "checkers" -> selectOrMove(moves, cell.row * 8 + cell.col, selected)
            else -> TapResult()
        }
    }

    private fun selectOrMove(moves: List<Any?>, square: Int, selected: Int?): TapResult {
        if (selected != null) {
            val matching = moves.filter { fromOf(it) == selected && toOf(it) == square }
            if (matching.size == 1) return TapResult(move = matching.first())
            if (matching.size > 1) {
                // Chess promotions offer four pieces; checkers paths to one square are equivalent, so take the first.
                return if (matching.all { it is ChessMove }) TapResult(choices = matching.filterNotNull())
                else TapResult(move = matching.first())
            }
        }
        val own = moves.filter { fromOf(it) == square }
        if (own.isEmpty()) return TapResult()
        return TapResult(selected = square, targets = own.mapNotNull { toOf(it) }.toSet())
    }

    private fun memoryColumnsOf(session: GameSession<*, *>): Int =
        memoryColumns((session.state as? com.jarvis.assistant.mindfresh.play.MemoryMatchState)?.faces?.size ?: 16)

    private fun fromOf(move: Any?): Int? = when (move) {
        is ChessMove -> move.from
        is CheckersMove -> move.from
        else -> null
    }

    private fun toOf(move: Any?): Int? = when (move) {
        is ChessMove -> move.to
        is CheckersMove -> move.to
        else -> null
    }

    /** Where to point a hint for [move] on this game's board. */
    fun hintOverlay(session: GameSession<*, *>, move: Any?): BoardOverlay = when (move) {
        is TicTacToeMove -> BoardOverlay(hintTo = move.cell)
        is ConnectFourMove -> BoardOverlay(hintTo = move.column)
        is ReversiMove -> BoardOverlay(hintTo = move.cell)
        is MemoryMatchMove -> BoardOverlay(hintTo = move.card)
        is DotsAndBoxesMove -> BoardOverlay(hintEdge = move.edge)
        is LudoMove.MoveToken -> BoardOverlay(hintTo = move.token)
        is ChessMove -> BoardOverlay(hintFrom = move.from, hintTo = move.to)
        is CheckersMove -> BoardOverlay(hintFrom = move.from, hintTo = move.to)
        is SnakeMove, is LudoMove.Roll, null -> BoardOverlay()
        else -> BoardOverlay()
    }
}
