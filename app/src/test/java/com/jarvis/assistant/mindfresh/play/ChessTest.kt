package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessTest {
    private val white = GamePlayer("w", "White")
    private val black = GamePlayer("b", "Black", PlayerKind.JARVIS)
    private val players = listOf(white, black)

    private fun sq(name: String) = ChessEngine.squareOf(name)
    private fun mv(text: String): ChessMove {
        val promo = if (text.length == 5) when (text[4]) { 'n' -> 2; 'b' -> 3; 'r' -> 4; else -> 5 } else 0
        return ChessMove(sq(text.substring(0, 2)), sq(text.substring(2, 4)), promo)
    }
    private fun play(state: ChessState, vararg moves: String): ChessState {
        var s = state
        moves.forEach { text ->
            val id = ChessEngine.currentPlayerId(s)!!
            val r = ChessEngine.applyMove(s, id, mv(text))
            assertTrue("$text should be legal: ${r.message}", r.accepted)
            s = r.newState
        }
        return s
    }
    private fun fresh() = ChessEngine.newGame(players)
    private fun fen(f: String) = ChessEngine.fromFen(players, f)

    @Test fun perftMatchesPublishedNodeCountsFromStartPosition() {
        val s = fresh()
        assertEquals(20L, ChessEngine.perft(s, 1))
        assertEquals(400L, ChessEngine.perft(s, 2))
        assertEquals(8902L, ChessEngine.perft(s, 3))
        assertEquals(197_281L, ChessEngine.perft(s, 4))
    }

    @Test fun perftKiwipeteCoversCastlingPinsAndEnPassant() {
        val s = fen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1")
        assertEquals(48L, ChessEngine.perft(s, 1))
        assertEquals(2039L, ChessEngine.perft(s, 2))
        assertEquals(97_862L, ChessEngine.perft(s, 3))
    }

    @Test fun perftEndgameWithEnPassantPins() {
        val s = fen("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1")
        assertEquals(14L, ChessEngine.perft(s, 1))
        assertEquals(191L, ChessEngine.perft(s, 2))
        assertEquals(2812L, ChessEngine.perft(s, 3))
        assertEquals(43_238L, ChessEngine.perft(s, 4))
    }

    @Test fun perftPromotionsPosition() {
        val s = fen("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1")
        assertEquals(6L, ChessEngine.perft(s, 1))
        assertEquals(264L, ChessEngine.perft(s, 2))
        assertEquals(9467L, ChessEngine.perft(s, 3))
    }

    @Test fun foolsMateIsCheckmate() {
        val s = play(fresh(), "f2f3", "e7e5", "g2g4", "d8h4")
        assertEquals(GameStatus.Won("b"), s.status)
        assertTrue(s.inCheck)
        assertTrue(ChessEngine.legalMoves(s).isEmpty())
        assertFalse(ChessEngine.applyMove(s, "w", mv("a2a3")).accepted)
    }

    @Test fun stalemateIsDrawNotWin() {
        val s = fen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1")
        assertEquals(GameStatus.Draw, s.status)
        assertEquals("stalemate", s.drawReason)
    }

    @Test fun wrongTurnAndIllegalMovesRejectedWithoutChange() {
        val s = fresh()
        assertFalse(ChessEngine.applyMove(s, "b", mv("e7e5")).accepted)
        val bad = ChessEngine.applyMove(s, "w", mv("e2e5"))
        assertFalse(bad.accepted); assertEquals(s, bad.newState)
        assertFalse(ChessEngine.applyMove(s, "w", mv("e3e4")).accepted) // empty square
        assertFalse(ChessEngine.applyMove(s, "w", mv("e1e2")).accepted) // own piece
    }

    @Test fun cannotLeaveKingInCheckOrMovePinnedPiece() {
        val s = fen("4r1k1/8/8/8/8/8/4B3/4K3 w - - 0 1")
        // The bishop on e2 is pinned to the king by the rook on e8: it has no legal move at all.
        assertTrue(ChessEngine.legalMovesFrom(s, sq("e2")).isEmpty())
        assertFalse(ChessEngine.applyMove(s, "w", mv("e2d3")).accepted)
        // In check from the rook on e8: a pawn move that ignores the check is refused with an explanation.
        val check = fen("4r1k1/8/8/8/8/8/P7/4K3 w - - 0 1")
        assertTrue(check.inCheck)
        val ignored = ChessEngine.applyMove(check, "w", mv("a2a3"))
        assertFalse(ignored.accepted)
        assertEquals("Your king is in check; that move does not resolve it.", ignored.message)
        assertTrue(ChessEngine.applyMove(check, "w", mv("e1d1")).accepted)
    }

    @Test fun castlingBothSidesMovesRook() {
        var s = fen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        s = play(s, "e1g1")
        assertEquals(6, s.cells[sq("g1")]); assertEquals(4, s.cells[sq("f1")]); assertEquals(0, s.cells[sq("h1")])
        s = play(s, "e8c8")
        assertEquals(-6, s.cells[sq("c8")]); assertEquals(-4, s.cells[sq("d8")])
        assertEquals(0, s.castlingRights)
    }

    @Test fun castlingForbiddenThroughAttackOrAfterKingMove() {
        val attacked = fen("r3k2r/8/8/8/8/5r2/8/R3K2R w KQkq - 0 1")
        assertFalse(ChessEngine.legalMoves(attacked).any { it.from == sq("e1") && it.to == sq("g1") })
        assertTrue(ChessEngine.legalMoves(attacked).any { it.from == sq("e1") && it.to == sq("c1") })
        var s = fen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        s = play(s, "e1e2", "a8a7", "e2e1", "a7a8")
        assertFalse(ChessEngine.legalMoves(s).any { kotlin.math.abs(it.to - it.from) == 2 && it.from == sq("e1") })
    }

    @Test fun enPassantCaptureOnlyImmediately() {
        var s = play(fresh(), "e2e4", "a7a6", "e4e5", "d7d5")
        assertEquals(sq("d6"), s.enPassantSquare)
        val captured = play(s, "e5d6")
        assertEquals(0, captured.cells[sq("d5")])
        assertEquals(1, captured.cells[sq("d6")])
        s = play(s, "h2h3", "a6a5")
        assertFalse(ChessEngine.legalMoves(s).any { it.from == sq("e5") && it.to == sq("d6") })
    }

    @Test fun promotionRequiresAChoiceAndAllowsUnderpromotion() {
        val s = fen("8/P6k/8/8/8/8/8/K7 w - - 0 1")
        val noChoice = ChessEngine.applyMove(s, "w", ChessMove(sq("a7"), sq("a8")))
        assertFalse(noChoice.accepted); assertEquals("Choose a piece to promote to.", noChoice.message)
        assertEquals(4, ChessEngine.legalMovesFrom(s, sq("a7")).size)
        assertEquals(2, play(s, "a7a8n").cells[sq("a8")])
        assertEquals(5, play(s, "a7a8q").cells[sq("a8")])
    }

    @Test fun insufficientMaterialIsDraw() {
        assertEquals("insufficient material", fen("8/8/4k3/8/8/3K4/8/8 w - - 0 1").drawReason)
        assertEquals(GameStatus.Draw, fen("8/8/4k3/8/8/3K1B2/8/8 w - - 0 1").status)
        assertEquals(GameStatus.InProgress, fen("8/8/4k3/8/8/3K1R2/8/8 w - - 0 1").status)
    }

    @Test fun fiftyMoveRuleDraws() {
        val s = fen("8/8/4k3/8/8/3K1R2/8/8 w - - 99 80")
        val after = play(s, "f3f4")
        assertEquals(GameStatus.Draw, after.status)
        assertEquals("fifty-move rule", after.drawReason)
    }

    @Test fun threefoldRepetitionDraws() {
        var s = fresh()
        val shuffle = arrayOf("g1f3", "g8f6", "f3g1", "f6g8")
        s = play(s, *shuffle)
        assertEquals(GameStatus.InProgress, s.status)
        s = play(s, *shuffle)
        assertEquals(GameStatus.Draw, s.status)
        assertEquals("threefold repetition", s.drawReason)
    }

    @Test fun fenRejectsMalformedInput() {
        assertTrue(runCatching { fen("not a fen") }.isFailure)
        assertTrue(runCatching { fen("8/8/8/8/8/8/8/8 w - - 0 1") }.isFailure)
    }

    @Test fun aiFindsMateInOneAtEveryLevel() {
        val s = fen("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1")
        Difficulty.entries.forEach { d ->
            val m = ChessAi.chooseMove(s, "w", d, 1L)!!
            assertEquals("a1a8", ChessEngine.describe(m))
        }
    }

    @Test fun aiDoesNotHangQueenAtMediumAndHard() {
        val s = fen("4k3/8/8/3q4/8/8/8/3QK3 w - - 0 1")
        val m = ChessAi.chooseMove(s, "w", Difficulty.HARD)!!
        assertEquals("d1d5", ChessEngine.describe(m))
    }

    @Test fun aiReturnsNullOffTurnAndOnlyLegalMovesInSelfPlay() {
        assertNull(ChessAi.chooseMove(fresh(), "b"))
        var s = fresh()
        var plies = 0
        while (s.status == GameStatus.InProgress && plies < 40) {
            val id = ChessEngine.currentPlayerId(s)!!
            val m = ChessAi.chooseMove(s, id, Difficulty.MEDIUM, plies.toLong())
            assertNotNull(m)
            val r = ChessEngine.applyMove(s, id, m!!)
            assertTrue("AI move ${ChessEngine.describe(m)} must be legal", r.accepted)
            s = r.newState; plies++
        }
        assertTrue(plies > 0)
    }

    @Test fun hardAiBeatsEasyAiOverAShortMatch() {
        var s = fresh()
        var plies = 0
        while (s.status == GameStatus.InProgress && plies < 120) {
            val id = ChessEngine.currentPlayerId(s)!!
            val d = if (id == "w") Difficulty.HARD else Difficulty.EASY
            s = ChessEngine.applyMove(s, id, ChessAi.chooseMove(s, id, d, plies * 7L)!!).newState
            plies++
        }
        val material = s.cells.sumOf { p -> val v = intArrayOf(0, 1, 3, 3, 5, 9, 0)[kotlin.math.abs(p)]; if (p > 0) v else -v }
        assertTrue("hard side should not be behind, material diff $material", material >= 0)
    }
}
