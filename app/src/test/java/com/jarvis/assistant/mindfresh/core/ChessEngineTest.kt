package com.jarvis.assistant.mindfresh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessEngineTest {
    private val white = GamePlayer("white", "White")
    private val black = GamePlayer("black", "Black")

    @Test fun openingHasTwentyLegalMovesAndTurnChangesAfterE4() {
        var state = ChessEngine.newGame(listOf(white, black))
        assertEquals(20, ChessEngine.legalMoves(state).size)
        val result = ChessEngine.applyMove(state, white.id, ChessMove(52, 36))
        assertTrue(result.accepted)
        state = result.newState
        assertEquals(44, state.enPassantTarget)
        assertEquals(black.id, ChessEngine.currentPlayerId(state))
        assertFalse(ChessEngine.applyMove(state, white.id, ChessMove(12, 28)).accepted)
    }

    @Test fun pawnPromotionOffersAllFourPieceChoices() {
        val board = MutableList<ChessPiece?>(64) { null }
        board[60] = ChessPiece(ChessColor.WHITE, ChessPieceType.KING)
        board[4] = ChessPiece(ChessColor.BLACK, ChessPieceType.KING)
        board[8] = ChessPiece(ChessColor.WHITE, ChessPieceType.PAWN)
        val state = ChessState(listOf(white, black), board)
        val promotions = ChessEngine.legalMoves(state).filter { it.from == 8 && it.to == 0 }
        assertEquals(
            setOf(ChessPieceType.QUEEN, ChessPieceType.ROOK, ChessPieceType.BISHOP, ChessPieceType.KNIGHT),
            promotions.mapNotNull { it.promotion }.toSet()
        )
        val promoted = ChessEngine.applyMove(state, white.id, promotions.first { it.promotion == ChessPieceType.KNIGHT })
        assertTrue(promoted.accepted)
        assertEquals(ChessPiece(ChessColor.WHITE, ChessPieceType.KNIGHT), promoted.newState.board[0])
    }

    @Test fun castlingIsLegalOnlyWhenPathIsClearAndSafe() {
        val board = MutableList<ChessPiece?>(64) { null }
        board[60] = ChessPiece(ChessColor.WHITE, ChessPieceType.KING)
        board[63] = ChessPiece(ChessColor.WHITE, ChessPieceType.ROOK)
        board[56] = ChessPiece(ChessColor.WHITE, ChessPieceType.ROOK)
        board[4] = ChessPiece(ChessColor.BLACK, ChessPieceType.KING)
        val state = ChessState(listOf(white, black), board)
        val castles = ChessEngine.legalMoves(state).filter { it.from == 60 && kotlin.math.abs(it.to - 60) == 2 }
        assertEquals(setOf(58, 62), castles.map { it.to }.toSet())
        val kingSide = ChessEngine.applyMove(state, white.id, ChessMove(60, 62))
        assertTrue(kingSide.accepted)
        assertEquals(ChessPiece(ChessColor.WHITE, ChessPieceType.ROOK), kingSide.newState.board[61])
        assertEquals(false, kingSide.newState.castling.whiteKingSide)
        assertEquals(null, kingSide.newState.board[63])
    }

    @Test fun pinnedPieceCannotExposeItsKingToCheck() {
        val board = MutableList<ChessPiece?>(64) { null }
        board[60] = ChessPiece(ChessColor.WHITE, ChessPieceType.KING)
        board[52] = ChessPiece(ChessColor.WHITE, ChessPieceType.ROOK)
        board[4] = ChessPiece(ChessColor.BLACK, ChessPieceType.KING)
        board[12] = ChessPiece(ChessColor.BLACK, ChessPieceType.ROOK)
        val state = ChessState(listOf(white, black), board)
        assertFalse(ChessEngine.legalMoves(state).any { it.from == 52 && it.to == 53 })
        assertTrue(ChessEngine.legalMoves(state).any { it.from == 52 && it.to == 44 })
    }
}
