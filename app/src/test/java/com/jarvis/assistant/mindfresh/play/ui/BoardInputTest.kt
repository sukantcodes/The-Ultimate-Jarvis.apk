package com.jarvis.assistant.mindfresh.play.ui

import com.jarvis.assistant.mindfresh.core.GamePlayer
import com.jarvis.assistant.mindfresh.core.PlayerKind
import com.jarvis.assistant.mindfresh.core.TicTacToeMove
import com.jarvis.assistant.mindfresh.play.ChessMove
import com.jarvis.assistant.mindfresh.play.ChessState
import com.jarvis.assistant.mindfresh.play.ConnectFourMove
import com.jarvis.assistant.mindfresh.play.Difficulty
import com.jarvis.assistant.mindfresh.play.DotsAndBoxesMove
import com.jarvis.assistant.mindfresh.play.GameSession
import com.jarvis.assistant.mindfresh.play.GameSetup
import com.jarvis.assistant.mindfresh.play.LudoMove
import com.jarvis.assistant.mindfresh.play.MemoryMatchMove
import com.jarvis.assistant.mindfresh.play.MindFreshGames
import com.jarvis.assistant.mindfresh.play.ReversiMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardInputTest {
    private val you = GamePlayer("p1", "You")
    private val friend = GamePlayer("p2", "Friend")

    private fun session(id: String, players: List<GamePlayer> = listOf(you, friend), seed: Long = 7L) =
        MindFreshGames.start(GameSetup(id, players, Difficulty.EASY, seed))

    private fun play(s: GameSession<*, *>, move: Any?) {
        val r = submitAny(s, move)
        assertTrue("move should be accepted: $move", r)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <S, M> submitTyped(s: GameSession<S, M>, move: Any?): Boolean =
        s.submit(s.currentPlayer()!!.id, move as M).accepted

    private fun submitAny(s: GameSession<*, *>, move: Any?): Boolean = submitTyped(s, move)

    @Test fun ticTacToeAndConnectFourTapsMapToCells() {
        val ttt = session("tic_tac_toe")
        assertEquals(TicTacToeMove(5), BoardInput.resolve(ttt, BoardTap.Cell(1, 2), null).move)
        play(ttt, TicTacToeMove(5))
        assertNull("occupied cell is not a move", BoardInput.resolve(ttt, BoardTap.Cell(1, 2), null).move)

        val c4 = session("connect_four")
        assertEquals(ConnectFourMove(3), BoardInput.resolve(c4, BoardTap.Cell(0, 3), null).move)
    }

    @Test fun reversiTargetsMatchLegalMovesAndTapsPlay() {
        val rev = session("reversi")
        val targets = BoardInput.overlayFor(rev, null).targets
        assertEquals(4, targets.size)
        val cell = targets.first()
        assertEquals(ReversiMove(cell), BoardInput.resolve(rev, BoardTap.Cell(cell / 8, cell % 8), null).move)
        assertNull(BoardInput.resolve(rev, BoardTap.Cell(0, 0), null).move)
    }

    @Test fun chessSelectsThenMovesAndOffersPromotionChoices() {
        val chess = session("chess")
        // e2 = row 6, col 4
        val select = BoardInput.resolve(chess, BoardTap.Cell(6, 4), null)
        assertEquals(52, select.selected)
        assertEquals(setOf(44, 36), select.targets)
        assertEquals(setOf(44, 36), BoardInput.overlayFor(chess, 52).targets)
        val move = BoardInput.resolve(chess, BoardTap.Cell(4, 4), 52)
        assertEquals(ChessMove(52, 36), move.move)
        // an empty square with nothing to move there selects nothing
        val none = BoardInput.resolve(chess, BoardTap.Cell(4, 0), null)
        assertNull(none.selected); assertNull(none.move)
        // enemy piece cannot be selected
        assertNull(BoardInput.resolve(chess, BoardTap.Cell(1, 4), null).selected)

        val promo = com.jarvis.assistant.mindfresh.play.ChessEngine.fromFen(listOf(you, friend), "8/P6k/8/8/8/8/8/K7 w - - 0 1")
        val s = GameSession(com.jarvis.assistant.mindfresh.play.ChessGame, GameSetup("chess", listOf(you, friend)), initialState = promo)
        val pick = BoardInput.resolve(s, BoardTap.Cell(0, 0), 8)
        assertEquals(4, pick.choices.size)
        assertTrue(pick.choices.all { it is ChessMove && it.to == 0 })
    }

    @Test fun checkersSelectionAndJumps() {
        val ck = session("checkers")
        // player 0 pieces start at rows 5..7; (5,0) = 40 can step to 33
        val sel = BoardInput.resolve(ck, BoardTap.Cell(5, 0), null)
        assertEquals(40, sel.selected)
        assertEquals(setOf(33), sel.targets)
        val mv = BoardInput.resolve(ck, BoardTap.Cell(4, 1), 40)
        assertNotNull(mv.move)
        // switching selection to another piece
        val other = BoardInput.resolve(ck, BoardTap.Cell(5, 2), 40)
        assertEquals(42, other.selected)
    }

    @Test fun dotsMemoryAndLudoInput() {
        val dots = session("dots_and_boxes")
        assertEquals(DotsAndBoxesMove(3), BoardInput.resolve(dots, BoardTap.Edge(3), null).move)

        val mem = session("memory_match")
        assertEquals(MemoryMatchMove(5), BoardInput.resolve(mem, BoardTap.Cell(1, 1), null).move)

        val ludo = session("ludo")
        // before rolling only Roll is legal, so a token tap does nothing
        assertNull(BoardInput.resolve(ludo, BoardTap.LudoToken(0), null).move)
        assertTrue(ludo.legalMoves().contains(LudoMove.Roll))
        assertTrue(BoardInput.overlayFor(ludo, null).targets.isEmpty())
    }

    @Test fun pausedOrFinishedBoardsIgnoreTaps() {
        val ttt = session("tic_tac_toe")
        ttt.pause()
        assertNull(BoardInput.resolve(ttt, BoardTap.Cell(0, 0), null).move)
    }

    @Test fun hintsPointAtTheRightPlace() {
        val s = session("chess")
        val o = BoardInput.hintOverlay(s, ChessMove(52, 36))
        assertEquals(52, o.hintFrom); assertEquals(36, o.hintTo)
        assertEquals(4, BoardInput.hintOverlay(s, ConnectFourMove(4)).hintTo)
        assertEquals(9, BoardInput.hintOverlay(s, DotsAndBoxesMove(9)).hintEdge)
        assertEquals(4, BoardInput.memoryColumns(16)); assertEquals(6, BoardInput.memoryColumns(36))
    }
}
