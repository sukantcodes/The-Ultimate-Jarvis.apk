package com.jarvis.assistant.mindfresh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MindFreshSessionContextTest {
    @Test fun retainsOnlyTheMostRecentEventsWithinCapacity() {
        val context = MindFreshSessionContext(capacity = 3)
        repeat(5) { index ->
            context.record(
                MindFreshEvent.MovePlayed(
                    gameId = "tic_tac_toe",
                    playerId = "p$index",
                    playerName = "Player $index",
                    moveLabel = "cell $index"
                )
            )
        }
        assertEquals(3, context.size)
        assertEquals(
            listOf("cell 2", "cell 3", "cell 4"),
            context.recent().map { (it as MindFreshEvent.MovePlayed).moveLabel }
        )
    }

    @Test fun clearRemovesAllSessionEvents() {
        val context = MindFreshSessionContext()
        context.record(MindFreshEvent.GameDrawn("tic_tac_toe"))
        context.clear()
        assertEquals(0, context.size)
        assertTrue(context.recent().isEmpty())
    }

    @Test fun recentReturnsOnlyRequestedTail() {
        val context = MindFreshSessionContext(capacity = 4)
        repeat(4) { context.record(MindFreshEvent.GameDrawn("game_$it")) }
        assertEquals(listOf("game_2", "game_3"), context.recent(2).map { it.gameId })
    }
}
