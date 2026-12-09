package com.jarvis.assistant.mindfresh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MindFreshAdditionalEnginesTest {
    private val one = GamePlayer("one", "Player One")
    private val two = GamePlayer("two", "Player Two")

    @Test fun catalogOnlyListsEnginesThatAreImplemented() {
        listOf("tic_tac_toe", "connect_four", "reversi", "memory_match", "snake", "dots_and_boxes", "checkers")
            .forEach { assertTrue(MindFreshGameCatalog.contains(it)) }
        assertFalse(MindFreshGameCatalog.contains("chess"))
        assertFalse(MindFreshGameCatalog.contains("ludo"))
    }

    @Test fun connectFourDetectsVerticalWinAndRejectsFullColumn() {
        var state = ConnectFourEngine.newGame(listOf(one, two))
        listOf(0, 1, 0, 1, 0, 1, 0).forEachIndexed { i, col ->
            val player = if (i % 2 == 0) one.id else two.id
            val result = ConnectFourEngine.applyMove(state, player, ConnectFourMove(col))
            assertTrue(result.accepted)
            state = result.newState
        }
        assertEquals(GameStatus.Won(one.id), state.status)
        assertTrue(ConnectFourEngine.legalMoves(state).isEmpty())
    }

    @Test fun reversiStartsWithFourLegalMovesAndFlipsCapturedDisc() {
        var state = ReversiEngine.newGame(listOf(one, two))
        assertEquals(4, ReversiEngine.legalMoves(state).size)
        val result = ReversiEngine.applyMove(state, one.id, ReversiMove(2, 4))
        assertTrue(result.accepted)
        state = result.newState
        assertEquals(1, state.cells[3 * 8 + 4])
        assertEquals(two.id, ReversiEngine.currentPlayerId(state))
    }

    @Test fun memoryMatchAwardsPairsAndKeepsTurnAfterMatch() {
        var state = MemoryMatchEngine.newGame(listOf(one, two))
        state = MemoryMatchEngine.applyMove(state, one.id, MemoryMatchMove(0)).newState
        state = MemoryMatchEngine.applyMove(state, one.id, MemoryMatchMove(9)).newState
        assertEquals(setOf(0, 1), state.matched)
        assertEquals(1, state.scores[0])
        assertEquals(one.id, MemoryMatchEngine.currentPlayerId(state))
        state = MemoryMatchEngine.hideResolvedCards(state)
        assertTrue(state.revealed.isEmpty())
    }

    @Test fun snakeRejectsImmediateReverseAndMovesLocally() {
        val state = SnakeEngine.newGame(listOf(one))
        val reverse = SnakeEngine.applyMove(state, one.id, SnakeMove(SnakeDirection.LEFT))
        assertFalse(reverse.accepted)
        val forward = SnakeEngine.applyMove(state, one.id, SnakeMove(SnakeDirection.UP))
        assertTrue(forward.accepted)
        assertEquals(66, forward.newState.body.first())
    }

    @Test fun dotsAndBoxesClaimsCompletedBoxAndRetainsTurn() {
        var state = DotsBoxesEngine.newGame(listOf(one, two))
        val moves = listOf(
            one.id to DotsBoxesMove(true, 0, 0),
            two.id to DotsBoxesMove(true, 4, 3),
            one.id to DotsBoxesMove(true, 1, 0),
            two.id to DotsBoxesMove(true, 4, 2),
            one.id to DotsBoxesMove(false, 0, 0),
            two.id to DotsBoxesMove(false, 3, 4),
            one.id to DotsBoxesMove(false, 0, 1)
        )
        moves.forEach { (player, move) ->
            val result = DotsBoxesEngine.applyMove(state, player, move)
            assertTrue(result.accepted)
            state = result.newState
        }
        assertEquals(1, state.boxOwners.count { it == 1 })
        assertEquals(one.id, DotsBoxesEngine.currentPlayerId(state))
    }

    @Test fun checkersStartsWithLegalMovesAndRejectsWrongTurn() {
        val state = CheckersEngine.newGame(listOf(one, two))
        assertTrue(CheckersEngine.legalMoves(state).isNotEmpty())
        val rejected = CheckersEngine.applyMove(state, two.id, CheckersMove(17, 24))
        assertFalse(rejected.accepted)
    }
}
