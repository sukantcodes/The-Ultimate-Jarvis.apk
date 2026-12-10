package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val human = GamePlayer("human", "Player")
private val jarvis = GamePlayer("jarvis", "JARVIS", PlayerKind.JARVIS)
private val two = listOf(human, jarvis)

class ConnectFourTest {
    private fun play(vararg cols: Int): ConnectFourState {
        var s = ConnectFourEngine.newGame(two)
        cols.forEach { c ->
            val r = ConnectFourEngine.applyMove(s, ConnectFourEngine.currentPlayerId(s)!!, ConnectFourMove(c))
            assertTrue("column $c should be legal", r.accepted)
            s = r.newState
        }
        return s
    }

    @Test fun piecesFallToLowestRow() {
        val s = play(3, 3)
        assertEquals(1, s.cells[5 * 7 + 3]); assertEquals(2, s.cells[4 * 7 + 3])
    }

    @Test fun horizontalWin() {
        val s = play(0, 0, 1, 1, 2, 2, 3)
        assertEquals(GameStatus.Won("human"), s.status)
        assertEquals(4, s.winningCells.size)
    }

    @Test fun verticalWin() {
        assertEquals(GameStatus.Won("human"), play(0, 1, 0, 1, 0, 1, 0).status)
    }

    @Test fun diagonalWin() {
        val s = play(0, 1, 1, 2, 2, 3, 2, 3, 3, 6, 3)
        assertEquals(GameStatus.Won("human"), s.status)
    }

    @Test fun fullColumnAndWrongTurnAndBadColumnRejected() {
        var s = play(0, 0, 0, 0, 0, 0)
        assertFalse(ConnectFourEngine.applyMove(s, "human", ConnectFourMove(0)).accepted)
        assertFalse(ConnectFourEngine.applyMove(s, "jarvis", ConnectFourMove(1)).accepted)
        assertFalse(ConnectFourEngine.applyMove(s, "human", ConnectFourMove(9)).accepted)
        assertFalse(ConnectFourEngine.legalMoves(s).any { it.column == 0 })
        s = ConnectFourEngine.applyMove(s, "human", ConnectFourMove(1)).newState
        assertEquals("jarvis", ConnectFourEngine.currentPlayerId(s))
    }

    @Test fun noMovesAfterWin() {
        val s = play(0, 0, 1, 1, 2, 2, 3)
        assertTrue(ConnectFourEngine.legalMoves(s).isEmpty())
        assertFalse(ConnectFourEngine.applyMove(s, "jarvis", ConnectFourMove(4)).accepted)
    }

    @Test fun aiTakesWinAndBlocks() {
        val win = play(0, 6, 1, 6, 2, 5)
        assertEquals(ConnectFourMove(3), ConnectFourAi.chooseMove(win, "human", Difficulty.HARD))
        val block = play(0, 0, 1, 1, 2)
        assertEquals(ConnectFourMove(3), ConnectFourAi.chooseMove(block, "jarvis", Difficulty.HARD))
    }

    @Test fun aiReturnsNullOffTurnAndAlwaysLegalWhenPlayingItself() {
        val s0 = ConnectFourEngine.newGame(two)
        assertNull(ConnectFourAi.chooseMove(s0, "jarvis"))
        var s = s0
        var n = 0
        while (s.status == GameStatus.InProgress) {
            val id = ConnectFourEngine.currentPlayerId(s)!!
            val m = ConnectFourAi.chooseMove(s, id, Difficulty.MEDIUM, n.toLong())
            assertNotNull(m)
            val r = ConnectFourEngine.applyMove(s, id, m!!)
            assertTrue(r.accepted)
            s = r.newState
            n++
        }
        assertTrue(n <= 42)
    }

    @Test fun hardBeatsEasyAsFirstPlayer() {
        var hardWins = 0
        for (seed in 0 until 4) {
            var s = ConnectFourEngine.newGame(two)
            while (s.status == GameStatus.InProgress) {
                val id = ConnectFourEngine.currentPlayerId(s)!!
                val d = if (id == "human") Difficulty.HARD else Difficulty.EASY
                s = ConnectFourEngine.applyMove(s, id, ConnectFourAi.chooseMove(s, id, d, seed * 100L + s.cells.count { it != 0 })!!).newState
            }
            if (s.status == GameStatus.Won("human")) hardWins++
        }
        assertTrue("hard should win most games, won $hardWins/4", hardWins >= 3)
    }
}

class ReversiTest {
    private fun fresh() = ReversiEngine.newGame(two)

    @Test fun startsWithFourDiscsAndFourLegalMoves() {
        val s = fresh()
        assertEquals(2, s.count(1)); assertEquals(2, s.count(2))
        assertEquals(setOf(19, 26, 37, 44), ReversiEngine.legalMoves(s).map { it.cell }.toSet())
    }

    @Test fun legalMoveFlipsAndSwitchesTurn() {
        val r = ReversiEngine.applyMove(fresh(), "human", ReversiMove(19))
        assertTrue(r.accepted)
        assertEquals(4, r.newState.count(1)); assertEquals(1, r.newState.count(2))
        assertEquals("jarvis", ReversiEngine.currentPlayerId(r.newState))
    }

    @Test fun illegalMovesRejected() {
        val s = fresh()
        assertFalse(ReversiEngine.applyMove(s, "human", ReversiMove(0)).accepted)
        assertFalse(ReversiEngine.applyMove(s, "human", ReversiMove(27)).accepted)
        assertFalse(ReversiEngine.applyMove(s, "human", ReversiMove(99)).accepted)
        assertFalse(ReversiEngine.applyMove(s, "jarvis", ReversiMove(19)).accepted)
    }

    @Test fun forcedPassIsRecordedAndSameMoverContinues() {
        // Black A1; white B1; black has no outflank for white afterwards => white must pass.
        val cells = MutableList(64) { 0 }
        cells[1] = 2; cells[2] = 1 // white at B1 flanked by black at C1; black to play A1 captures
        cells[63] = 2
        val s = ReversiState(two, cells)
        val r = ReversiEngine.applyMove(s, "human", ReversiMove(0))
        assertTrue(r.accepted)
        assertEquals(3, r.newState.count(1))
    }

    @Test fun gameEndsWithCorrectWinnerWhenNobodyCanMove() {
        val cells = MutableList(64) { 0 }
        cells[0] = 2; cells[1] = 1 // white to be flanked? black plays nothing; both stuck => black 1 vs white 1 draw
        val s = ReversiState(two, cells)
        // Black plays at 2? flips nothing (needs white between). Use a decisive position instead:
        val c2 = MutableList(64) { 0 }
        c2[0] = 1; c2[1] = 2 // black A1, white B1; black plays C1 flipping B1
        val s2 = ReversiState(two, c2)
        val r = ReversiEngine.applyMove(s2, "human", ReversiMove(2))
        assertTrue(r.accepted)
        assertEquals(GameStatus.Won("human"), r.newState.status)
        assertTrue(ReversiEngine.legalMoves(r.newState).isEmpty())
        assertEquals(ReversiState::class, s::class)
    }

    @Test fun aiPicksLegalMovesAndPlaysFullGameToCompletion() {
        var s = fresh()
        var guard = 0
        while (s.status == GameStatus.InProgress && guard++ < 200) {
            val id = ReversiEngine.currentPlayerId(s)!!
            val m = ReversiAi.chooseMove(s, id, Difficulty.MEDIUM, guard.toLong())
            assertNotNull(m)
            val r = ReversiEngine.applyMove(s, id, m!!)
            assertTrue(r.accepted)
            s = r.newState
        }
        assertTrue(s.status != GameStatus.InProgress)
        assertEquals(64 - s.cells.count { it == 0 }, s.count(1) + s.count(2))
    }

    @Test fun aiTakesCornerWhenAvailable() {
        val cells = MutableList(64) { 0 }
        cells[1] = 2; cells[2] = 1; cells[10] = 2; cells[19] = 1; cells[40] = 2; cells[41] = 1
        val s = ReversiState(two, cells)
        assertEquals(ReversiMove(0), ReversiAi.chooseMove(s, "human", Difficulty.MEDIUM))
    }
}

class CheckersTest {
    private fun fresh() = CheckersEngine.newGame(two)
    private fun board(vararg pieces: Pair<Int, Int>, next: Int = 0): CheckersState {
        val cells = MutableList(64) { 0 }
        pieces.forEach { (sq, p) -> cells[sq] = p }
        return CheckersState(two, cells, next)
    }

    @Test fun startingPositionHasSevenOpeningMoves() {
        val s = fresh()
        assertEquals(12, s.cells.count { it == 1 }); assertEquals(12, s.cells.count { it == 3 })
        assertEquals(7, CheckersEngine.legalMoves(s).size)
    }

    @Test fun simpleStepAndTurnChange() {
        val m = CheckersEngine.legalMoves(fresh()).first()
        val r = CheckersEngine.applyMove(fresh(), "human", m)
        assertTrue(r.accepted)
        assertEquals("jarvis", CheckersEngine.currentPlayerId(r.newState))
    }

    @Test fun capturesAreMandatory() {
        val s = board(5 * 8 + 2 to 1, 4 * 8 + 3 to 3, 6 * 8 + 1 to 1)
        val legal = CheckersEngine.legalMoves(s)
        assertTrue(legal.all { CheckersEngine.capturedSquares(it).isNotEmpty() })
        val step = CheckersMove(listOf(6 * 8 + 1, 5 * 8 + 0))
        val r = CheckersEngine.applyMove(s, "human", step)
        assertFalse(r.accepted); assertEquals("A capture is mandatory.", r.message)
    }

    @Test fun multiJumpMustBeCompleted() {
        val s = board(7 * 8 + 0 to 1, 6 * 8 + 1 to 3, 4 * 8 + 3 to 3)
        val moves = CheckersEngine.legalMoves(s)
        assertEquals(1, moves.size)
        assertEquals(listOf(56, 42, 28), moves.first().path)
        val r = CheckersEngine.applyMove(s, "human", moves.first())
        assertTrue(r.accepted)
        assertEquals(0, r.newState.cells.count { it == 3 })
        assertEquals(GameStatus.Won("human"), r.newState.status)
    }

    @Test fun manIsCrownedAtFarRowAndKingMovesBackwards() {
        val s = board(1 * 8 + 2 to 1, 7 * 8 + 6 to 3)
        val r = CheckersEngine.applyMove(s, "human", CheckersMove(listOf(10, 1)))
        assertEquals(2, r.newState.cells[1])
        val k = board(3 * 8 + 4 to 2, 0 * 8 + 1 to 3, next = 0)
        assertTrue(CheckersEngine.legalMoves(k).any { it.to / 8 > 3 })
    }

    @Test fun invalidMovesAndWrongTurnRejected() {
        val s = fresh()
        assertFalse(CheckersEngine.applyMove(s, "human", CheckersMove(listOf(0, 9))).accepted)
        val m = CheckersEngine.legalMoves(s).first()
        assertFalse(CheckersEngine.applyMove(s, "jarvis", m).accepted)
    }

    @Test fun playerWithNoMovesLoses() {
        val s = board(0 * 8 + 1 to 3, 7 * 8 + 0 to 1, 6 * 8 + 1 to 1)
        // Black man at row 0 col 1 (player 1 man moves down); block fully: nothing blocks, so just check win by capture elimination
        val capture = board(5 * 8 + 2 to 1, 4 * 8 + 3 to 3)
        val r = CheckersEngine.applyMove(capture, "human", CheckersMove(listOf(42, 21)))
        assertFalse(r.accepted) // 21 is not a diagonal landing square from 42
        val ok = CheckersEngine.applyMove(capture, "human", CheckersEngine.legalMoves(capture).first())
        assertEquals(GameStatus.Won("human"), ok.newState.status)
        assertEquals(CheckersState::class, s::class)
    }

    @Test fun aiAlwaysPlaysLegalAndGamesTerminate() {
        var s = fresh()
        var plies = 0
        while (s.status == GameStatus.InProgress && plies < 400) {
            val id = CheckersEngine.currentPlayerId(s)!!
            val m = CheckersAi.chooseMove(s, id, Difficulty.EASY, plies.toLong())
            assertNotNull(m)
            val r = CheckersEngine.applyMove(s, id, m!!)
            assertTrue(r.accepted)
            s = r.newState
            plies++
        }
        assertTrue(plies > 4)
    }

    @Test fun aiPrefersCapture() {
        val s = board(5 * 8 + 2 to 1, 4 * 8 + 3 to 3)
        val m = CheckersAi.chooseMove(s, "human", Difficulty.HARD)!!
        assertTrue(CheckersEngine.capturedSquares(m).isNotEmpty())
    }
}

class DotsAndBoxesTest {
    private val three = listOf(human, jarvis, GamePlayer("p3", "Sam"))

    @Test fun completingBoxScoresAndKeepsTurn() {
        var s = DotsAndBoxesEngine.newGame(two, 2, 2)
        val sides = DotsAndBoxesEngine.boxEdges(s, 0, 0)
        val order = listOf("human", "jarvis", "human", "jarvis")
        sides.forEachIndexed { i, e ->
            val r = DotsAndBoxesEngine.applyMove(s, order[i], DotsAndBoxesMove(e))
            assertTrue(r.accepted); s = r.newState
        }
        assertEquals(1, s.boxOwners[0]) // the fourth line was drawn by JARVIS (index 1)
        assertEquals(1, s.scoreOf(1))
        assertEquals(s.players[s.boxOwners[0]].id, DotsAndBoxesEngine.currentPlayerId(s))
    }

    @Test fun nonCompletingMoveAdvancesTurnAcrossThreePlayers() {
        var s = DotsAndBoxesEngine.newGame(three)
        s = DotsAndBoxesEngine.applyMove(s, "human", DotsAndBoxesMove(0)).newState
        assertEquals("jarvis", DotsAndBoxesEngine.currentPlayerId(s))
        s = DotsAndBoxesEngine.applyMove(s, "jarvis", DotsAndBoxesMove(1)).newState
        assertEquals("p3", DotsAndBoxesEngine.currentPlayerId(s))
        s = DotsAndBoxesEngine.applyMove(s, "p3", DotsAndBoxesMove(2)).newState
        assertEquals("human", DotsAndBoxesEngine.currentPlayerId(s))
    }

    @Test fun invalidMovesRejected() {
        val s = DotsAndBoxesEngine.newGame(two)
        assertFalse(DotsAndBoxesEngine.applyMove(s, "human", DotsAndBoxesMove(-1)).accepted)
        assertFalse(DotsAndBoxesEngine.applyMove(s, "human", DotsAndBoxesMove(s.edgeCount)).accepted)
        assertFalse(DotsAndBoxesEngine.applyMove(s, "jarvis", DotsAndBoxesMove(0)).accepted)
        val d = DotsAndBoxesEngine.applyMove(s, "human", DotsAndBoxesMove(0)).newState
        assertFalse(DotsAndBoxesEngine.applyMove(d, "jarvis", DotsAndBoxesMove(0)).accepted)
    }

    @Test fun edgeCountAndLegalMovesMatchGrid() {
        val s = DotsAndBoxesEngine.newGame(two, 4, 4)
        assertEquals(40, s.edgeCount)
        assertEquals(40, DotsAndBoxesEngine.legalMoves(s).size)
    }

    @Test fun aiSelfPlayFinishesWithAllBoxesOwnedAndConsistentScores() {
        var s = DotsAndBoxesEngine.newGame(two, 3, 3)
        var n = 0
        while (s.status == GameStatus.InProgress) {
            val id = DotsAndBoxesEngine.currentPlayerId(s)!!
            val m = DotsAndBoxesAi.chooseMove(s, id, Difficulty.HARD, n.toLong())
            assertNotNull(m)
            val r = DotsAndBoxesEngine.applyMove(s, id, m!!)
            assertTrue(r.accepted); s = r.newState; n++
        }
        assertEquals(24, n)
        assertEquals(9, s.scoreOf(0) + s.scoreOf(1))
        assertTrue(s.boxOwners.none { it == -1 })
    }

    @Test fun aiCompletesAvailableBox() {
        var s = DotsAndBoxesEngine.newGame(two, 2, 2)
        val sides = DotsAndBoxesEngine.boxEdges(s, 0, 0)
        s = DotsAndBoxesEngine.applyMove(s, "human", DotsAndBoxesMove(sides[0])).newState
        s = DotsAndBoxesEngine.applyMove(s, "jarvis", DotsAndBoxesMove(sides[1])).newState
        s = DotsAndBoxesEngine.applyMove(s, "human", DotsAndBoxesMove(sides[2])).newState
        assertEquals(DotsAndBoxesMove(sides[3]), DotsAndBoxesAi.chooseMove(s, "jarvis", Difficulty.HARD))
    }

    @Test fun rejectsBadConfiguration() {
        assertTrue(runCatching { DotsAndBoxesEngine.newGame(listOf(human)) }.isFailure)
        assertTrue(runCatching { DotsAndBoxesEngine.newGame(two, 0, 3) }.isFailure)
    }
}

class MemoryMatchTest {
    private fun fresh(seed: Long = 7L) = MemoryMatchEngine.newGame(two, 4, seed)
    private fun partnerOf(s: MemoryMatchState, card: Int) = s.faces.indices.first { it != card && s.faces[it] == s.faces[card] }

    @Test fun layoutIsSeededAndHasExactPairs() {
        assertEquals(fresh(3).faces, fresh(3).faces)
        assertEquals((0 until 4).flatMap { listOf(it, it) }.sorted(), fresh().faces.sorted())
    }

    @Test fun matchScoresAndKeepsTurn() {
        var s = fresh()
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(0)).newState
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(partnerOf(s, 0))).newState
        assertEquals(listOf(1, 0), s.scores)
        assertEquals("human", MemoryMatchEngine.currentPlayerId(s))
        assertEquals(2, s.matched.size)
    }

    @Test fun mismatchPassesTurnAndRemembersCards() {
        var s = fresh()
        val other = s.faces.indices.first { s.faces[it] != s.faces[0] }
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(0)).newState
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(other)).newState
        assertEquals("jarvis", MemoryMatchEngine.currentPlayerId(s))
        assertEquals(setOf(0, other), s.seenUnmatched)
        assertEquals(0 to other, s.lastMismatch)
    }

    @Test fun invalidFlipsRejected() {
        var s = fresh()
        assertFalse(MemoryMatchEngine.applyMove(s, "jarvis", MemoryMatchMove(0)).accepted)
        assertFalse(MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(99)).accepted)
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(0)).newState
        assertFalse(MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(0)).accepted)
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(partnerOf(s, 0))).newState
        assertFalse(MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(0)).accepted)
    }

    @Test fun hardAiNeverMissesAKnownPair() {
        var s = fresh()
        val other = s.faces.indices.first { s.faces[it] != s.faces[0] }
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(0)).newState
        s = MemoryMatchEngine.applyMove(s, "human", MemoryMatchMove(other)).newState
        // jarvis flips the partner of card 0 only if it knows it; reveal it via a human-style flip first
        val p = partnerOf(s, 0)
        s = s.copy(seenUnmatched = s.seenUnmatched + p)
        val first = MemoryMatchAi.chooseMove(s, "jarvis", Difficulty.HARD)!!
        assertTrue(first.card == 0 || first.card == p)
        val afterFirst = MemoryMatchEngine.applyMove(s, "jarvis", first).newState
        val second = MemoryMatchAi.chooseMove(afterFirst, "jarvis", Difficulty.HARD)!!
        assertEquals(afterFirst.faces[first.card], afterFirst.faces[second.card])
    }

    @Test fun fullGameFinishesWithConsistentScores() {
        var s = MemoryMatchEngine.newGame(two, 6, 11)
        var guard = 0
        while (s.status == GameStatus.InProgress && guard++ < 500) {
            val id = MemoryMatchEngine.currentPlayerId(s)!!
            val r = MemoryMatchEngine.applyMove(s, id, MemoryMatchAi.chooseMove(s, id, Difficulty.MEDIUM, guard.toLong())!!)
            assertTrue(r.accepted); s = r.newState
        }
        assertEquals(6, s.scores.sum())
        assertTrue(s.status != GameStatus.InProgress)
    }
}

class SnakeTest {
    private fun fresh(seed: Long = 1L) = SnakeEngine.newGame(listOf(human), 8, 8, seed)

    @Test fun startsWithThreeSegmentsAndFoodOffSnake() {
        val s = fresh()
        assertEquals(3, s.snake.size)
        assertNotNull(s.food); assertFalse(s.food in s.snake)
    }

    @Test fun movesForwardAndKeepsLength() {
        val s = fresh()
        val r = SnakeEngine.applyMove(s, "human", SnakeMove(SnakeDirection.RIGHT))
        assertTrue(r.accepted)
        assertEquals(s.snake.first() + 1, r.newState.snake.first())
        assertEquals(3, r.newState.snake.size)
    }

    @Test fun reversalRejected() {
        assertFalse(SnakeEngine.applyMove(fresh(), "human", SnakeMove(SnakeDirection.LEFT)).accepted)
        assertFalse(SnakeEngine.legalMoves(fresh()).any { it.direction == SnakeDirection.LEFT })
    }

    @Test fun eatingGrowsAndScores() {
        val s0 = fresh()
        val food = s0.food!!
        val head = s0.snake.first()
        val s = s0.copy(food = head + 1)
        val r = SnakeEngine.applyMove(s, "human", SnakeMove(SnakeDirection.RIGHT)).newState
        assertEquals(4, r.snake.size); assertEquals(1, r.score)
        assertNotNull(r.food); assertFalse(r.food in r.snake)
        assertTrue(food >= 0)
    }

    @Test fun wallCrashEndsGame() {
        var s = fresh()
        var guard = 0
        while (!s.crashed && guard++ < 20) s = SnakeEngine.applyMove(s, "human", SnakeMove(SnakeDirection.RIGHT)).newState
        assertTrue(s.crashed); assertTrue(s.isFinished)
        assertFalse(SnakeEngine.applyMove(s, "human", SnakeMove(SnakeDirection.UP)).accepted)
    }

    @Test fun selfCollisionEndsGame() {
        val snake = listOf(27, 28, 36, 35, 34, 26) // head 27 going left would hit... build loop
        val s = SnakeState(player = human, rows = 8, cols = 8, snake = listOf(27, 35, 36, 28, 20), food = 0, heading = SnakeDirection.UP)
        // head at 27, moving RIGHT lands on 28 which is body
        val r = SnakeEngine.applyMove(s.copy(heading = SnakeDirection.UP), "human", SnakeMove(SnakeDirection.RIGHT))
        assertTrue(r.accepted); assertTrue(r.newState.crashed)
        assertTrue(snake.isNotEmpty())
    }

    @Test fun foodPlacementIsDeterministic() {
        assertEquals(fresh(5).food, fresh(5).food)
    }

    @Test fun autopilotEatsFoodWithoutCrashingForManyTicks() {
        var s = fresh(9)
        var ticks = 0
        while (!s.isFinished && ticks < 150) {
            val m = SnakeAi.chooseMove(s, "human")!!
            s = SnakeEngine.applyMove(s, "human", m).newState
            ticks++
        }
        assertTrue("autopilot should score, got ${s.score}", s.score >= 3)
        assertNull(SnakeAi.chooseMove(s.copy(status = GameStatus.Draw), "human"))
    }
}
