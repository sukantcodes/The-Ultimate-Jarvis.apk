package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LudoTest {
    private val ps = listOf(
        GamePlayer("a", "Asha"), GamePlayer("b", "JARVIS", PlayerKind.JARVIS),
        GamePlayer("c", "Chirag"), GamePlayer("d", "Dev")
    )

    private fun rolled(state: LudoState, value: Int) = state.copy(dice = value)
    private fun withTokens(state: LudoState, vararg rows: List<Int>) = state.copy(tokens = rows.toList())

    @Test fun supportsTwoToFourPlayersOnly() {
        assertTrue(runCatching { LudoEngine.newGame(ps.take(1)) }.isFailure)
        assertTrue(runCatching { LudoEngine.newGame(ps + GamePlayer("e", "E")) }.isFailure)
        (2..4).forEach { assertEquals(it, LudoEngine.newGame(ps.take(it), 3L).players.size) }
    }

    @Test fun diceAreDeterministicPerSeedAndInRange() {
        fun rolls(seed: Long): List<Int> {
            var s = LudoEngine.newGame(ps.take(2), seed)
            val out = mutableListOf<Int>()
            repeat(40) {
                val r = LudoEngine.applyMove(s, LudoEngine.currentPlayerId(s)!!, LudoMove.Roll).newState
                out += (r.lastEvent as? LudoEvent.Rolled)?.value ?: (if (r.lastEvent is LudoEvent.ForfeitedThreeSixes) 6 else 0)
                s = r.copy(dice = null)
            }
            return out
        }
        assertEquals(rolls(5), rolls(5))
        assertTrue(rolls(5).all { it in 1..6 })
        assertTrue(rolls(5).toSet().size >= 4)
    }

    @Test fun mustRollFirstAndCannotRollTwice() {
        val s = LudoEngine.newGame(ps.take(2), 1L)
        assertEquals(listOf<LudoMove>(LudoMove.Roll), LudoEngine.legalMoves(s))
        assertFalse(LudoEngine.applyMove(s, "a", LudoMove.MoveToken(0)).accepted)
        assertFalse(LudoEngine.applyMove(rolled(s, 3), "a", LudoMove.Roll).accepted)
        assertFalse(LudoEngine.applyMove(s, "b", LudoMove.Roll).accepted)
    }

    @Test fun tokenLeavesBaseOnlyOnSixAndGetsBonusRoll() {
        val s = LudoEngine.newGame(ps.take(2))
        val noSix = LudoEngine.applyMove(rolled(s, 3), "a", LudoMove.MoveToken(0))
        assertFalse(noSix.accepted)
        val out = LudoEngine.applyMove(rolled(s, 6), "a", LudoMove.MoveToken(0)).newState
        assertEquals(0, out.tokens[0][0])
        assertEquals("a", LudoEngine.currentPlayerId(out)) // bonus roll
    }

    @Test fun noMovableTokenPassesTurnAutomatically() {
        var s = LudoEngine.newGame(ps.take(2), 1L)
        var guard = 0
        // keep rolling until a non-six lands: all tokens in base so the turn must pass
        while (guard++ < 50) {
            val r = LudoEngine.applyMove(s, LudoEngine.currentPlayerId(s)!!, LudoMove.Roll)
            s = r.newState
            if (s.nextPlayerIndex == 1) break
        }
        assertEquals(1, s.nextPlayerIndex)
        assertNull(s.dice)
    }

    @Test fun nonSixMoveAdvancesAndPassesTurn() {
        val s = withTokens(LudoEngine.newGame(ps.take(2)), listOf(10, -1, -1, -1), listOf(-1, -1, -1, -1))
        val r = LudoEngine.applyMove(rolled(s, 4), "a", LudoMove.MoveToken(0)).newState
        assertEquals(14, r.tokens[0][0]); assertEquals(1, r.nextPlayerIndex)
    }

    @Test fun landingOnOpponentCapturesOnUnsafeSquare() {
        // Two players sit opposite: player 1's seat starts at ring square 26. Their progress 5 => ring 31.
        val base = LudoEngine.newGame(ps.take(2))
        val s = withTokens(base, listOf(27, -1, -1, -1), listOf(5, -1, -1, -1))
        val r = LudoEngine.applyMove(rolled(s, 4), "a", LudoMove.MoveToken(0)).newState
        assertEquals(31, LudoEngine.ringSquare(r, 0, r.tokens[0][0]))
        assertEquals(-1, r.tokens[1][0])
        assertEquals("a", LudoEngine.currentPlayerId(r)) // capture grants a bonus roll
    }

    @Test fun safeSquaresProtectTokens() {
        val base = LudoEngine.newGame(ps.take(2))
        // Player 1 token on its own start square (ring 26) is safe.
        val s = withTokens(base, listOf(22, -1, -1, -1), listOf(0, -1, -1, -1))
        val r = LudoEngine.applyMove(rolled(s, 4), "a", LudoMove.MoveToken(0)).newState
        assertEquals(26, LudoEngine.ringSquare(r, 0, r.tokens[0][0]))
        assertEquals(0, r.tokens[1][0])
    }

    @Test fun exactRollRequiredToReachHome() {
        val base = LudoEngine.newGame(ps.take(2))
        val s = withTokens(base, listOf(54, -1, -1, -1), listOf(-1, -1, -1, -1))
        assertFalse(LudoEngine.applyMove(rolled(s, 3), "a", LudoMove.MoveToken(0)).accepted)
        val ok = LudoEngine.applyMove(rolled(s, 2), "a", LudoMove.MoveToken(0)).newState
        assertEquals(LudoEngine.HOME, ok.tokens[0][0])
        assertEquals("a", LudoEngine.currentPlayerId(ok)) // reaching home grants a bonus roll
    }

    @Test fun threeSixesForfeitTheTurn() {
        val s0 = LudoEngine.newGame(ps.take(2))
        // find a seed whose first rolls are 6,6,6 by search to keep the test honest without hardcoding RNG internals
        var found: LudoState? = null
        for (seed in 0L..5000L) {
            var s = withTokens(LudoEngine.newGame(ps.take(2), seed), listOf(0, 0, 0, 0), listOf(-1, -1, -1, -1))
            var sixes = 0
            while (sixes < 3 && s.nextPlayerIndex == 0) {
                val r = LudoEngine.applyMove(s, "a", LudoMove.Roll).newState
                if ((r.lastEvent as? LudoEvent.Rolled)?.value == 6) {
                    sixes++
                    s = LudoEngine.applyMove(r, "a", LudoMove.MoveToken(0)).newState
                } else break
            }
            if (sixes == 2) {
                val third = LudoEngine.applyMove(s, "a", LudoMove.Roll).newState
                if (third.lastEvent is LudoEvent.ForfeitedThreeSixes) { found = third; break }
            }
        }
        assertNotNull(found)
        assertEquals(1, found!!.nextPlayerIndex)
        assertNull(found.dice)
        assertEquals(s0.players.size, found.players.size)
    }

    @Test fun allTokensHomeWins() {
        val base = LudoEngine.newGame(ps.take(3))
        val s = withTokens(base, listOf(56, 56, 56, 55), listOf(-1, -1, -1, -1), listOf(-1, -1, -1, -1))
        val r = LudoEngine.applyMove(rolled(s, 1), "a", LudoMove.MoveToken(3)).newState
        assertEquals(GameStatus.Won("a"), r.status)
        assertTrue(LudoEngine.legalMoves(r).isEmpty())
        assertFalse(LudoEngine.applyMove(r, "a", LudoMove.Roll).accepted)
    }

    @Test fun threeAndFourPlayerSeatsAreEvenlySpaced() {
        assertEquals(listOf(0, 2), listOf(0, 1).map { LudoEngine.seatOf(2, it) })
        assertEquals(listOf(0, 1, 2, 3), (0..3).map { LudoEngine.seatOf(4, it) })
    }

    @Test fun aiPlaysCompleteFourPlayerGameLegallyAndReachesAWinner() {
        var s = LudoEngine.newGame(ps, 42L)
        var steps = 0
        while (s.status == GameStatus.InProgress && steps++ < 20_000) {
            val id = LudoEngine.currentPlayerId(s)!!
            val m = LudoAi.chooseMove(s, id, Difficulty.HARD, steps.toLong())
            assertNotNull(m)
            val r = LudoEngine.applyMove(s, id, m!!)
            assertTrue("AI move must be accepted: ${r.message}", r.accepted)
            s = r.newState
        }
        assertTrue("game should finish, steps=$steps", s.status is GameStatus.Won)
        val winner = (s.status as GameStatus.Won).playerId
        assertTrue(s.tokens[s.players.indexOfFirst { it.id == winner }].all { it == LudoEngine.HOME })
    }

    @Test fun aiCapturesWhenPossible() {
        val base = LudoEngine.newGame(ps.take(2))
        val s = withTokens(base, listOf(27, 3, -1, -1), listOf(5, -1, -1, -1)).copy(dice = 4)
        assertEquals(LudoMove.MoveToken(0), LudoAi.chooseMove(s, "a", Difficulty.HARD))
        assertNull(LudoAi.chooseMove(s, "b", Difficulty.HARD))
    }
}
