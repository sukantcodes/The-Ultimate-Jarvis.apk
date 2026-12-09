package com.jarvis.assistant.mindfresh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LudoEngineTest {
    private val players = listOf(
        GamePlayer("red", "Red"), GamePlayer("blue", "Blue"),
        GamePlayer("green", "Green"), GamePlayer("yellow", "Yellow")
    )

    @Test fun catalogIncludesChessAndLudoOnlyAfterEnginesExist() {
        assertTrue(MindFreshGameCatalog.contains("chess"))
        assertTrue(MindFreshGameCatalog.contains("ludo"))
    }

    @Test fun tokensLeaveYardOnlyOnSixAndSixKeepsTurn() {
        var state = LudoEngine.newGame(players.take(2))
        var roll = LudoEngine.rollDice(state, "red", 5)
        assertTrue(roll.accepted)
        assertTrue(roll.newState.pendingDice == null)
        assertEquals("blue", LudoEngine.currentPlayerId(roll.newState))

        state = roll.newState
        roll = LudoEngine.rollDice(state, "blue", 6)
        assertTrue(roll.accepted)
        assertEquals(listOf(LudoMove(0), LudoMove(1), LudoMove(2), LudoMove(3)), LudoEngine.legalMoves(roll.newState))
        val moved = LudoEngine.applyMove(roll.newState, "blue", LudoMove(2))
        assertTrue(moved.accepted)
        assertEquals(0, moved.newState.tokenProgress[1][2])
        assertEquals("blue", LudoEngine.currentPlayerId(moved.newState))
    }

    @Test fun exactRollRequiredToFinishAndOvershootPassesTurn() {
        val base = LudoEngine.newGame(players.take(2))
        // Keep all other tokens out of the yard so a six cannot make a different token movable.
        val nearFinish = base.copy(tokenProgress = listOf(
            listOf(56, 57, 57, 57), listOf(57, 57, 57, 57)
        ))

        val overshoot = LudoEngine.rollDice(nearFinish, "red", 2)
        assertTrue(overshoot.accepted)
        assertTrue(LudoEngine.legalMoves(overshoot.newState).isEmpty())
        assertEquals(null, overshoot.newState.pendingDice)
        assertEquals("blue", LudoEngine.currentPlayerId(overshoot.newState))

        val exactFinish = LudoEngine.rollDice(nearFinish, "red", 1)
        assertTrue(exactFinish.accepted)
        assertEquals(listOf(LudoMove(0)), LudoEngine.legalMoves(exactFinish.newState))
        val finished = LudoEngine.applyMove(exactFinish.newState, "red", LudoMove(0))
        assertTrue(finished.accepted)
        assertEquals(57, finished.newState.tokenProgress[0][0])
        assertEquals(GameStatus.Won("red"), finished.newState.status)
    }

    @Test fun landingOnUnsafeOpponentSquareCapturesAndGrantsExtraTurn() {
        val base = LudoEngine.newGame(players.take(2))
        // Red starts at global 0. Blue starts at global 13; blue progress 39 also lands on 0.
        val prepared = base.copy(tokenProgress = listOf(
            listOf(0, -1, -1, -1),
            listOf(40, -1, -1, -1)
        ), nextPlayerIndex = 0)
        val rolled = LudoEngine.rollDice(prepared, "red", 1)
        val result = LudoEngine.applyMove(rolled.newState, "red", LudoMove(0))
        assertTrue(result.accepted)
        assertEquals(-1, result.newState.tokenProgress[1][0])
        assertEquals("red", LudoEngine.currentPlayerId(result.newState))
    }

    @Test fun safeSquaresDoNotCapture() {
        val base = LudoEngine.newGame(players.take(2))
        // Both tokens occupy global safe square 8: red progress 8, blue progress 47.
        val prepared = base.copy(tokenProgress = listOf(
            listOf(7, -1, -1, -1), listOf(47, -1, -1, -1)
        ))
        val rolled = LudoEngine.rollDice(prepared, "red", 1)
        val result = LudoEngine.applyMove(rolled.newState, "red", LudoMove(0))
        assertTrue(result.accepted)
        assertEquals(47, result.newState.tokenProgress[1][0])
    }
}
