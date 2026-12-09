package com.jarvis.assistant.mindfresh.core

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MindFreshCoachTest {
    @Test fun chessCoachAlwaysRecommendsAnEngineLegalMoveDuringPlay() {
        val players = listOf(GamePlayer("white", "White"), GamePlayer("black", "Black"))
        val state = ChessEngine.newGame(players)
        val advice = MindFreshCoach.chess(state)
        assertNotNull(advice)
        assertTrue(ChessEngine.legalMoves(state).any { it.from == advice!!.from && it.to == advice.to })
    }

    @Test fun chessCoachReturnsNullAfterTheGameHasEnded() {
        val players = listOf(GamePlayer("white", "White"), GamePlayer("black", "Black"))
        val state = ChessEngine.newGame(players).copy(status = GameStatus.Draw)
        assertTrue(MindFreshCoach.chess(state) == null)
    }
}
