package com.jarvis.assistant.mindfresh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TicTacToeEngineTest {
    private val human = GamePlayer("human", "Player")
    private val jarvis = GamePlayer("jarvis", "JARVIS", PlayerKind.JARVIS)

    private fun fresh() = TicTacToeEngine.newGame(listOf(human, jarvis))

    @Test fun newGameStartsEmptyAndOnFirstPlayer() {
        val state = fresh()
        assertEquals(List(9) { null }, state.cells)
        assertEquals("human", TicTacToeEngine.currentPlayerId(state))
        assertEquals(9, TicTacToeEngine.legalMoves(state).size)
        assertEquals(GameStatus.InProgress, state.status)
    }

    @Test fun acceptsLegalMovesAndAlternatesTurns() {
        val first = TicTacToeEngine.applyMove(fresh(), "human", TicTacToeMove(0))
        assertTrue(first.accepted)
        assertEquals("X", first.newState.cells[0])
        assertEquals("jarvis", TicTacToeEngine.currentPlayerId(first.newState))
        val second = TicTacToeEngine.applyMove(first.newState, "jarvis", TicTacToeMove(4))
        assertTrue(second.accepted)
        assertEquals("O", second.newState.cells[4])
        assertEquals("human", TicTacToeEngine.currentPlayerId(second.newState))
    }

    @Test fun rejectsOccupiedCellWithoutChangingState() {
        val first = TicTacToeEngine.applyMove(fresh(), "human", TicTacToeMove(0)).newState
        val rejected = TicTacToeEngine.applyMove(first, "jarvis", TicTacToeMove(0))
        assertFalse(rejected.accepted)
        assertEquals(first, rejected.newState)
    }

    @Test fun rejectsWrongPlayerWithoutChangingState() {
        val state = fresh()
        val rejected = TicTacToeEngine.applyMove(state, "jarvis", TicTacToeMove(4))
        assertFalse(rejected.accepted)
        assertEquals(state, rejected.newState)
    }

    @Test fun detectsHorizontalVerticalAndDiagonalWins() {
        val winningSequences = listOf(
            listOf(0, 3, 1, 4, 2), // top row
            listOf(0, 1, 3, 2, 6), // left column
            listOf(0, 1, 4, 2, 8), // main diagonal
            listOf(2, 0, 4, 1, 6)  // opposite diagonal
        )
        winningSequences.forEach { moves ->
            var state = fresh()
            moves.forEachIndexed { index, cell ->
                val player = if (index % 2 == 0) "human" else "jarvis"
                val result = TicTacToeEngine.applyMove(state, player, TicTacToeMove(cell))
                assertTrue("Move $cell should be legal", result.accepted)
                state = result.newState
            }
            assertEquals(GameStatus.Won("human"), state.status)
            assertNull(TicTacToeEngine.currentPlayerId(state))
            assertTrue(TicTacToeEngine.legalMoves(state).isEmpty())
        }
    }

    @Test fun detectsDrawAndStopsAcceptingMoves() {
        var state = fresh()
        val sequence = listOf(0, 1, 2, 4, 3, 5, 7, 6, 8)
        sequence.forEachIndexed { index, cell ->
            val player = if (index % 2 == 0) "human" else "jarvis"
            val result = TicTacToeEngine.applyMove(state, player, TicTacToeMove(cell))
            assertTrue(result.accepted)
            state = result.newState
        }
        assertEquals(GameStatus.Draw, state.status)
        val rejected = TicTacToeEngine.applyMove(state, "human", TicTacToeMove(8))
        assertFalse(rejected.accepted)
        assertEquals(state, rejected.newState)
    }

    @Test fun rejectsMovesAfterWin() {
        var state = fresh()
        listOf(0, 3, 1, 4, 2).forEachIndexed { index, cell ->
            state = TicTacToeEngine.applyMove(
                state,
                if (index % 2 == 0) "human" else "jarvis",
                TicTacToeMove(cell)
            ).newState
        }
        val rejected = TicTacToeEngine.applyMove(state, "jarvis", TicTacToeMove(5))
        assertFalse(rejected.accepted)
        assertEquals(state, rejected.newState)
    }

    @Test fun rejectsInvalidPlayerConfiguration() {
        val exception = runCatching {
            TicTacToeEngine.newGame(listOf(human, human))
        }.exceptionOrNull()
        assertNotNull(exception)
    }

    @Test fun perfectAiAlwaysReturnsAnAvailableMoveOnItsTurn() {
        var state = fresh()
        state = TicTacToeEngine.applyMove(state, "human", TicTacToeMove(0)).newState
        val move = TicTacToeAi.chooseMove(state, "jarvis")
        assertNotNull(move)
        assertTrue(TicTacToeEngine.legalMoves(state).contains(move))
    }

    @Test fun aiNeverReturnsAMoveForWrongTurnOrFinishedGame() {
        val initial = fresh()
        assertNull(TicTacToeAi.chooseMove(initial, "jarvis"))

        var state = initial
        listOf(0, 3, 1, 4, 2).forEachIndexed { index, cell ->
            state = TicTacToeEngine.applyMove(
                state,
                if (index % 2 == 0) "human" else "jarvis",
                TicTacToeMove(cell)
            ).newState
        }
        assertNull(TicTacToeAi.chooseMove(state, "jarvis"))
    }


    @Test fun aiTakesAnImmediateWinningMove() {
        var state = fresh()
        listOf(0, 3, 1, 4).forEachIndexed { index, cell ->
            state = TicTacToeEngine.applyMove(
                state,
                if (index % 2 == 0) "human" else "jarvis",
                TicTacToeMove(cell)
            ).newState
        }
        val move = TicTacToeAi.chooseMove(state, "human")
        assertEquals(TicTacToeMove(2), move)
    }

    @Test fun aiBlocksAnImmediateOpponentWin() {
        var state = fresh()
        listOf(0, 4, 1).forEachIndexed { index, cell ->
            state = TicTacToeEngine.applyMove(
                state,
                if (index % 2 == 0) "human" else "jarvis",
                TicTacToeMove(cell)
            ).newState
        }
        val move = TicTacToeAi.chooseMove(state, "jarvis")
        assertEquals(TicTacToeMove(2), move)
    }

    @Test fun aiNeverLosesAgainstAnyHumanMoveSequence() {
        fun explore(state: TicTacToeState): Boolean {
            if (state.status is GameStatus.Won) return state.status.playerId != "human"
            if (state.status == GameStatus.Draw) return true

            val current = TicTacToeEngine.currentPlayerId(state) ?: return true
            val moves = if (current == "jarvis") {
                listOf(TicTacToeAi.chooseMove(state, "jarvis") ?: return false)
            } else {
                TicTacToeEngine.legalMoves(state)
            }
            return moves.all { move ->
                val next = TicTacToeEngine.applyMove(state, current, move).newState
                explore(next)
            }
        }
        assertTrue(explore(fresh()))
    }
}
