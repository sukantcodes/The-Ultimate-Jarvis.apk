package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val me = GamePlayer("human", "Asha")
private val ai = GamePlayer("jarvis", "JARVIS", PlayerKind.JARVIS)

private fun setup(id: String, n: Int = 2, d: Difficulty = Difficulty.MEDIUM, seed: Long = 5L): GameSetup {
    val extra = listOf(GamePlayer("p3", "Chirag"), GamePlayer("p4", "Dev"))
    val players = when (id) {
        "snake" -> listOf(me)
        else -> (listOf(me, ai) + extra).take(n)
    }
    return GameSetup(id, players, d, seed)
}

class RegistryTest {
    @Test fun everyCatalogEngineHasAGameAndNothingExtra() {
        assertEquals(9, MindFreshGames.all.size)
        assertEquals(
            setOf("ludo", "tic_tac_toe", "chess", "checkers", "connect_four", "snake", "memory_match", "reversi", "dots_and_boxes"),
            MindFreshGames.all.map { it.id }.toSet()
        )
        assertEquals(9, MindFreshGames.all.map { it.id }.toSet().size)
    }

    @Test fun playerCountLimitsAreEnforced() {
        assertTrue(runCatching { MindFreshGames.start(setup("chess", 3)) }.isFailure)
        assertTrue(runCatching { MindFreshGames.start(GameSetup("snake", listOf(me, ai))) }.isFailure)
        assertTrue(runCatching { MindFreshGames.start(GameSetup("nope", listOf(me, ai))) }.isFailure)
        listOf("ludo", "dots_and_boxes", "memory_match").forEach { id ->
            (2..4).forEach { n -> assertNotNull(MindFreshGames.start(setup(id, n))) }
        }
    }

    @Test fun everyGameRunsToTheEndAgainstTheLocalAi() {
        MindFreshGames.all.filter { it.id != "chess" }.forEach { game ->
            val session = MindFreshGames.start(setup(game.id, 2, Difficulty.EASY, 11L))
            driveToEnd(session, 60_000)
            assertTrue("${game.id} should finish", session.isFinished)
        }
    }

    private fun <S, M> driveToEnd(session: GameSession<S, M>, limit: Int) {
        var guard = 0
        while (!session.isFinished && guard++ < limit) {
            val player = session.currentPlayer()!!
            val result = if (player.kind == PlayerKind.JARVIS) session.jarvisMove() else {
                // the "human" is also driven by the engine AI so the loop is deterministic
                val m = session.game.ai.chooseMove(session.state, player.id, Difficulty.EASY, guard.toLong())!!
                session.submit(player.id, m)
            }
            assertTrue("move must be accepted: ${result?.message}", result!!.accepted)
        }
    }
}

private fun <S, M> playPlies(session: GameSession<S, M>, plies: Int) {
    var n = 0
    while (!session.isFinished && n++ < plies) {
        val p = session.currentPlayer()!!
        val m = session.game.ai.chooseMove(session.state, p.id, Difficulty.EASY, n.toLong())!!
        assertTrue(session.submit(p.id, m).accepted)
    }
}

class GameSessionTest {
    @Test fun rejectedMoveLeavesNoTrace() {
        val s = MindFreshGames.start(setup("tic_tac_toe")) as GameSession<TicTacToeState, TicTacToeMove>
        val before = s.state
        assertFalse(s.submit("jarvis", TicTacToeMove(4)).accepted)
        assertEquals(before, s.state); assertEquals(0, s.moveCount)
    }

    @Test fun jarvisOnlyMovesOnItsOwnTurnAndIsOffline() {
        val s = MindFreshGames.start(setup("connect_four")) as GameSession<ConnectFourState, ConnectFourMove>
        assertNull(s.jarvisMove())
        assertTrue(s.submit("human", ConnectFourMove(3)).accepted)
        assertTrue(s.isJarvisTurn())
        assertTrue(s.jarvisMove()!!.accepted)
        assertEquals(2, s.moveCount)
    }

    @Test fun pauseBlocksMovesAndResumeRestoresThem() {
        val s = MindFreshGames.start(setup("tic_tac_toe")) as GameSession<TicTacToeState, TicTacToeMove>
        s.pause()
        assertFalse(s.submit("human", TicTacToeMove(0)).accepted)
        assertTrue(s.legalMoves().isEmpty()); assertFalse(s.isJarvisTurn())
        s.resume()
        assertTrue(s.submit("human", TicTacToeMove(0)).accepted)
    }

    @Test fun eventsAreRecordedAndBounded() {
        val ctx = MindFreshSessionContext(capacity = 5)
        val s = GameSession(TicTacToeGame, setup("tic_tac_toe"), ctx)
        s.submit("human", TicTacToeMove(0)); s.submit("jarvis", TicTacToeMove(4)); s.submit("human", TicTacToeMove(1))
        assertTrue(ctx.size <= 5)
        assertTrue(ctx.recent().any { it is MindFreshEvent.MovePlayed })
    }

    @Test fun winRecordsEventAndAnalysis() {
        val ctx = MindFreshSessionContext()
        val s = GameSession(TicTacToeGame, setup("tic_tac_toe"), ctx)
        listOf(0 to "human", 3 to "jarvis", 1 to "human", 4 to "jarvis", 2 to "human").forEach { (c, p) -> s.submit(p, TicTacToeMove(c)) }
        assertTrue(ctx.recent().any { it is MindFreshEvent.GameWon && it.winnerId == "human" })
        assertEquals(ExplainKind.WINS, s.lastAnalysis!!.explanation.kind)
    }

    @Test fun plannedJarvisMoveIsAppliedOnlyIfNothingChanged() {
        val s = MindFreshGames.start(setup("connect_four")) as GameSession<ConnectFourState, ConnectFourMove>
        assertNull(s.planJarvisMove())
        s.submit("human", ConnectFourMove(3))
        val plan = s.planJarvisMove()!!
        s.pause()
        assertNull(s.applyPlanned(plan))
        s.resume()
        assertTrue(s.applyPlanned(plan)!!.accepted)
        assertNull(s.applyPlanned(plan)) // stale: the move count changed
    }

    @Test fun customStartSessionsUseThePreparedPositionAndExposeEvents() {
        val prepared = ChessEngine.fromFen(listOf(me, ai), "6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1")
        val s = GameSession(ChessGame, setup("chess"), initialState = prepared)
        assertTrue(s.isCustomStart)
        s.submit("human", ChessMove(ChessEngine.squareOf("a1"), ChessEngine.squareOf("a8")))
        assertTrue(s.lastEvents.any { it is MindFreshEvent.GameWon })
        assertTrue(s.isFinished)
    }

    @Test fun hintIsLegalAndDoesNotChangeTheGame() {
        val s = MindFreshGames.start(setup("chess")) as GameSession<ChessState, ChessMove>
        val before = s.state
        val hint = s.hint()!!
        assertTrue(hint.move in ChessEngine.legalMoves(before))
        assertEquals(before, s.state)
    }

    @Test fun snapshotRestoreReproducesEveryGameExactly() {
        MindFreshGames.all.forEach { game ->
            val s = MindFreshGames.start(setup(game.id, 2, Difficulty.MEDIUM, 21L))
            playPlies(s, 14)
            val text = SessionCodec.encode(s.snapshot())
            val back = SessionCodec.decode(text)
            assertNotNull("${game.id} codec", back)
            val restored = GameSession.restoreAny(back!!)
            assertNotNull("${game.id} restore", restored)
            assertEquals("${game.id} state must match", s.state, restored!!.state)
        }
    }

    @Test fun pausedFlagAndOptionsSurviveARoundTrip() {
        val s = MindFreshGames.start(GameSetup("dots_and_boxes", listOf(me, ai, GamePlayer("p3", "Tab\tName")), Difficulty.HARD, 9L, mapOf("cols" to 3, "rows" to 2)))
        s.pause()
        val back = SessionCodec.decode(SessionCodec.encode(s.snapshot()))!!
        assertTrue(back.paused); assertEquals(mapOf("cols" to 3, "rows" to 2), back.setup.options)
        assertEquals("Tab\tName", back.setup.players[2].displayName)
        val restored = GameSession.restoreAny(back)!!
        assertTrue(restored.paused)
    }

    @Test fun corruptSnapshotsAreRejectedNotCrashed() {
        assertNull(SessionCodec.decode("garbage"))
        assertNull(SessionCodec.decode("MF1\ngame\ttic_tac_toe\ndiff\tNOPE"))
        val bad = SessionSnapshot(setup("tic_tac_toe"), listOf(LoggedMove("human", "4"), LoggedMove("human", "4")), false)
        assertNull(GameSession.restoreAny(bad))
        val unknown = SessionSnapshot(setup("tic_tac_toe").copy(gameId = "ghost"), emptyList(), false)
        assertNull(GameSession.restoreAny(unknown))
    }

    @Test fun movesCodecsRoundTripForEveryGame() {
        assertEquals(ChessMove(52, 36), ChessGame.decode(ChessGame.encode(ChessMove(52, 36))))
        assertEquals(ChessMove(8, 0, 5), ChessGame.decode("a7a8q"))
        assertNull(ChessGame.decode("zz99"))
        assertEquals(CheckersMove(listOf(40, 33)), CheckersGame.decode("40-33"))
        assertEquals(LudoMove.MoveToken(2), LudoGame.decode("T2")); assertEquals(LudoMove.Roll, LudoGame.decode("R"))
        assertNull(LudoGame.decode("T9"))
        assertEquals(SnakeMove(SnakeDirection.UP), SnakeGame.decode("UP"))
    }
}

class CompanionTest {
    private val ids = setOf("jarvis")

    @Test fun staysSilentOnQuietMovesButReactsToNotableOnes() {
        val c = MindFreshCompanion(MindFreshLanguage.ENGLISH, ids, 1L, smalltalkEvery = 5)
        fun quiet() = MindFreshEvent.MovePlayed("chess", "human", "Asha", "e2→e4", Moment.NORMAL)
        assertNull(c.react(quiet(), "Asha")); assertNull(c.react(quiet(), "Asha"))
        assertNotNull(c.react(MindFreshEvent.MovePlayed("chess", "jarvis", "JARVIS", "x", Moment.CAPTURE), "Asha"))
        assertNull(c.react(MindFreshEvent.TurnChanged("chess", "human", "Asha"), "Asha"))
    }

    @Test fun neverRepeatsALineBackToBackInAnyLanguage() {
        MindFreshLanguage.entries.forEach { lang ->
            val c = MindFreshCompanion(lang, ids, 3L)
            Chatter.entries.forEach { kind ->
                val pool = MindFreshLines.pools.getValue(kind)
                if (pool.size > 1) {
                    val lines = List(pool.size * 3) { c.say(kind, "Asha") }
                    lines.zipWithNext().forEach { (a, b) -> assertTrue("$kind repeated in $lang", a != b) }
                }
            }
        }
    }

    @Test fun everyChatterPoolHasAllThreeLanguagesFilledIn() {
        MindFreshLines.pools.forEach { (kind, pool) ->
            assertTrue("$kind needs variety", pool.size >= 2)
            pool.forEach { l -> assertTrue(l.en.isNotBlank() && l.hi.isNotBlank() && l.hinglish.isNotBlank()) }
        }
        assertTrue(MindFreshLines.pools.values.flatten().any { l -> l.hi.any { it in 'ऀ'..'ॿ' } })
    }

    @Test fun nameIsSubstitutedAndExplanationUsesRealAnalysis() {
        val c = MindFreshCompanion(MindFreshLanguage.HINGLISH, ids, 2L)
        assertTrue(c.react(MindFreshEvent.GameStarted("chess", listOf("Asha", "JARVIS")), "Asha")!!.isNotBlank())
        val text = c.explainLastMove("e2→e4", MoveAnalysis(Moment.CHECK, Explanation(ExplainKind.CHECK)))
        assertTrue(text.contains("e2→e4") && text.contains("check"))
        assertTrue(c.explainLastMove(null, null).isNotBlank())
        assertEquals("Hindi piece", "घोड़ा", MindFreshPhrases.pieceName(ChessPiece.KNIGHT, MindFreshLanguage.HINDI))
    }

    @Test fun languageSettingMapsToSupportedLanguages() {
        assertEquals(MindFreshLanguage.HINDI, MindFreshLanguage.fromSetting("Hindi"))
        assertEquals(MindFreshLanguage.HINGLISH, MindFreshLanguage.fromSetting("hinglish"))
        assertEquals(MindFreshLanguage.ENGLISH, MindFreshLanguage.fromSetting("Auto"))
        assertEquals(MindFreshLanguage.HINDI, MindFreshLanguage.detect("चलो खेलें", "English"))
    }
}

class SmartPlayTest {
    private val en = MindFreshLanguage.ENGLISH

    @Test fun boredomGetsOneSuggestionThenCooldown() {
        val sp = SmartPlay()
        val first = sp.interpret("I'm bored", en)
        assertTrue(first is SmartPlayIntent.Suggest)
        assertEquals(SmartPlayIntent.None, sp.interpret("so bored honestly", en).let { if (it is SmartPlayIntent.Suggest) it else SmartPlayIntent.None })
    }

    @Test fun yesStartsTheOfferedGameAndNoSilencesSuggestions() {
        val sp = SmartPlay()
        val offer = sp.interpret("i am bored", en) as SmartPlayIntent.Suggest
        assertEquals(SmartPlayIntent.Start(offer.gameId), sp.interpret("yes please", en))
        val sp2 = SmartPlay(cooldownMessages = 3)
        sp2.interpret("bore ho raha hoon", MindFreshLanguage.HINGLISH)
        assertTrue(sp2.interpret("nahi", MindFreshLanguage.HINGLISH) is SmartPlayIntent.Reply)
        assertEquals(SmartPlayIntent.None, sp2.interpret("i'm bored", en))
    }

    @Test fun seriousMessagesNeverGetEntertainmentAndQuietTheFeature() {
        val sp = SmartPlay(seriousQuietMessages = 10)
        assertEquals(SmartPlayIntent.None, sp.interpret("My father is in the hospital and I am bored of waiting", en))
        repeat(5) { assertEquals(SmartPlayIntent.None, sp.interpret("i'm bored", en)) }
        assertEquals(SmartPlayIntent.None, sp.interpret("मैं बहुत परेशान हूँ, अस्पताल में हूँ", MindFreshLanguage.HINDI))
    }

    @Test fun longMessagesAndNormalChatAreNotInterrupted() {
        val sp = SmartPlay()
        assertEquals(SmartPlayIntent.None, sp.interpret("What's the weather like tomorrow in Delhi?", en))
        val long = "I was bored in class today so I decided to write a very long message about my homework schedule and the exams coming up next month"
        assertEquals(SmartPlayIntent.None, sp.interpret(long, en))
        assertEquals(SmartPlayIntent.None, sp.interpret("I find chess boring", en).let { if (it is SmartPlayIntent.Start) it else SmartPlayIntent.None })
    }

    @Test fun explicitCommandsWorkInEveryLanguage() {
        val sp = SmartPlay()
        assertEquals(SmartPlayIntent.Start("chess"), sp.interpret("let's play chess", en))
        assertEquals(SmartPlayIntent.Start("ludo"), sp.interpret("ludo khelte hain", MindFreshLanguage.HINGLISH))
        assertEquals(SmartPlayIntent.Start("ludo"), sp.interpret("लूडो खेलते हैं", MindFreshLanguage.HINDI))
        assertEquals(SmartPlayIntent.Start("connect_four"), sp.interpret("play connect 4", en))
        assertEquals(SmartPlayIntent.Pause, sp.interpret("pause the game", en))
        assertEquals(SmartPlayIntent.Resume, sp.interpret("resume the game", en))
        assertEquals(SmartPlayIntent.Exit, sp.interpret("quit the game", en))
        assertEquals(SmartPlayIntent.OpenLauncher, sp.interpret("open games", en))
        assertEquals(SmartPlayIntent.None, sp.interpret("how do I exit vim", en))
        assertEquals(SmartPlayIntent.None, sp.interpret("how do I play chess", en))
        assertEquals(SmartPlayIntent.None, sp.interpret("what are the rules of ludo", en))
        assertEquals(SmartPlayIntent.Start("chess"), sp.interpret("let's play chess", en))
    }

    @Test fun recentGamesAreNotOfferedAgainImmediately() {
        val sp = SmartPlay(cooldownMessages = 1)
        val seen = mutableListOf<String>()
        repeat(5) { i ->
            val r = sp.interpret("i'm bored", en)
            if (r is SmartPlayIntent.Suggest) { seen += r.gameId; sp.interpret("no thanks", en) }
        }
        assertTrue(seen.size >= 3)
        seen.zipWithNext().forEach { (a, b) -> assertTrue(a != b) }
    }

    @Test fun contextHintsSteerTheChoice() {
        val quick = SmartPlay().interpret("i'm bored, something quick", en) as SmartPlayIntent.Suggest
        assertTrue(quick.gameId in listOf("tic_tac_toe", "snake", "memory_match", "connect_four"))
        val group = SmartPlay().interpret("bored, want a game with friends", en) as SmartPlayIntent.Suggest
        assertTrue(group.gameId in listOf("ludo", "dots_and_boxes", "memory_match"))
    }
}

class CoachTest {
    private val lang = MindFreshLanguage.ENGLISH

    @Test fun everyCoachableGameHasDrillsAndEveryDrillHasASolution() {
        MindFreshGames.all.forEach { game -> checkDrills(game) }
        assertTrue(SnakeGame.drills().isEmpty() && !SnakeGame.coachable)
    }

    private fun <S, M> checkDrills(game: MindFreshGame<S, M>) {
        if (!game.coachable) return
        val coach = GameCoach(game, lang)
        assertTrue("${game.id} needs drills", coach.drills.isNotEmpty())
        coach.drills.forEach { d ->
            val start = d.start()
            assertEquals(d.humanId, game.engine.currentPlayerId(start))
            val sols = coach.solutions(d, start)
            assertTrue("${game.id}/${d.id} must have a solution", sols.isNotEmpty())
            assertTrue("${game.id}/${d.id} must not be trivially solved by every move", sols.size < game.engine.legalMoves(start).size || game.engine.legalMoves(start).size <= 3 || d.id in setOf("rv_flip", "chess_escape", "ld_release"))
            val demo = coach.demonstrate(d, start)!!
            assertTrue(demo.reason.isNotBlank())
            val fb = coach.judgeDrill(d, start, sols.first())
            assertEquals("${d.id} correct move should be accepted", Verdict.SOLVED, fb.verdict)
            assertTrue(d.title.hi.isNotBlank() && d.instruction.hinglish.isNotBlank())
        }
    }

    @Test fun wrongButLegalMoveIsExplainedWithTheGoal() {
        val coach = GameCoach(TicTacToeGame, lang)
        val d = coach.drills.first { it.id == "ttt_win" }
        val fb = coach.judgeDrill(d, d.start(), TicTacToeMove(8))
        assertEquals(Verdict.NOT_THE_GOAL, fb.verdict)
        assertEquals(TicTacToeMove(2), fb.suggestion)
    }

    @Test fun illegalMoveIsReportedWithTheEnginesReason() {
        val coach = GameCoach(TicTacToeGame, lang)
        val d = coach.drills.first()
        val fb = coach.judgeDrill(d, d.start(), TicTacToeMove(0))
        assertEquals(Verdict.ILLEGAL, fb.verdict)
        assertTrue(fb.message.contains("not available"))
    }

    @Test fun freePlayFlagsMissedWinsAndImmediateLosses() {
        val coach = GameCoach(TicTacToeGame, lang)
        val state = TicTacToeState(listOf(me, ai), listOf("X", "X", null, "O", "O", null, null, null, null))
        assertEquals(Verdict.EXCELLENT, coach.judge(state, "human", TicTacToeMove(2)).verdict)
        val missed = coach.judge(state, "human", TicTacToeMove(8))
        assertEquals(Verdict.MISSED_WIN, missed.verdict); assertEquals(TicTacToeMove(2), missed.suggestion)

        val threatened = TicTacToeState(listOf(me, ai), listOf("O", "O", null, null, "X", null, null, null, "X"))
        val risky = coach.judge(threatened, "human", TicTacToeMove(6))
        assertEquals(Verdict.RISKY, risky.verdict)
        assertEquals(TicTacToeMove(2), risky.suggestion)
        assertEquals(Verdict.GOOD, coach.judge(threatened, "human", TicTacToeMove(2)).verdict.let { if (it == Verdict.GOOD || it == Verdict.OKAY) Verdict.GOOD else it })
    }

    @Test fun highlightsMatchTheEngineAndExplainWhy() {
        val state = ChessEngine.newGame(listOf(me, ai))
        val h = GameCoach(ChessGame, lang).highlights(state)
        assertEquals(ChessEngine.legalMoves(state).size, h.size)
        assertTrue(h.all { it.reason.isNotBlank() })
        assertTrue(h.first { it.label.startsWith("g1") }.reason.contains("L shape"))
        val hindi = GameCoach(ChessGame, MindFreshLanguage.HINDI).highlights(state).first()
        assertTrue(hindi.reason.any { it in 'ऀ'..'ॿ' })
    }

    @Test fun progressionAdvancesThroughDrillsInOrder() {
        val coach = GameCoach(ChessGame, lang)
        val first = coach.nextDrill(emptySet())!!
        assertEquals(1, first.level)
        val second = coach.nextDrill(setOf(first.id))!!
        assertTrue(second.level > first.level)
        assertNull(coach.nextDrill(coach.drills.map { it.id }.toSet()))
    }

    @Test fun chessPromotionDrillAcceptsAnyPromotionAndCastleDrillOnlyCastling() {
        val coach = GameCoach(ChessGame, lang)
        val castle = coach.drills.first { it.id == "chess_castle" }
        val sols = coach.solutions(castle)
        assertEquals(2, sols.size) // both rooks are available for the white king
        val promote = coach.drills.first { it.id == "chess_promote" }
        assertEquals(4, coach.solutions(promote).size)
    }
}

class DrillRunTest {
    @org.junit.Test fun everyCoachableGameServesADrillThatItsOwnDemonstrationSolves() {
        for (game in MindFreshGames.all.filter { it.coachable }) {
            val run = CoachDrillRuns.next(game.id, emptySet(), MindFreshLanguage.ENGLISH)
            org.junit.Assert.assertNotNull("${game.id} should have a drill", run)
            run!!
            val demo = run.demonstrate()
            org.junit.Assert.assertNotNull("${game.id} drill ${run.drillId} should be demonstrable", demo)
            val feedback = run.judge(demo!!.move)
            org.junit.Assert.assertEquals("${game.id}: ${feedback.message}", Verdict.SOLVED, feedback.verdict)
            org.junit.Assert.assertTrue(run.play(demo.move))
        }
    }

    @org.junit.Test fun completedDrillsAreSkippedAndSnakeHasNone() {
        val first = CoachDrillRuns.next("tic_tac_toe", emptySet(), MindFreshLanguage.HINGLISH)!!
        val second = CoachDrillRuns.next("tic_tac_toe", setOf(first.drillId), MindFreshLanguage.HINGLISH)!!
        org.junit.Assert.assertNotEquals(first.drillId, second.drillId)
        org.junit.Assert.assertNull(CoachDrillRuns.next("tic_tac_toe", setOf(first.drillId, second.drillId), MindFreshLanguage.ENGLISH))
        org.junit.Assert.assertNull(CoachDrillRuns.next("snake", emptySet(), MindFreshLanguage.ENGLISH))
    }

    @org.junit.Test fun aWrongMoveIsExplainedAndNotPlayed() {
        val run = CoachDrillRuns.next("tic_tac_toe", emptySet(), MindFreshLanguage.ENGLISH)!!
        val wrong = run.session.legalMoves().first { m -> run.judge(m).verdict != Verdict.SOLVED }
        val fb = run.judge(wrong)
        org.junit.Assert.assertTrue(fb.message.isNotBlank())
        org.junit.Assert.assertEquals(0, run.session.moveCount)
    }
}

class BanterTest {
    private val langs = MindFreshLanguage.values()

    @org.junit.Test fun everyKindHasManyDistinctLinesInEveryLanguage() {
        for (kind in Chatter.values()) {
            val pool = MindFreshLines.pools.getValue(kind)
            org.junit.Assert.assertTrue("$kind has only ${pool.size}", pool.size >= 2)
            for (lang in langs) {
                val texts = pool.map { it.get(lang) }
                org.junit.Assert.assertTrue("$kind/$lang has blank", texts.none { it.isBlank() })
                org.junit.Assert.assertEquals("$kind/$lang duplicates", texts.size, texts.toSet().size)
            }
        }
        for (kind in listOf(Chatter.BLUNDER, Chatter.JARVIS_CAPTURE, Chatter.HUMAN_SMALLTALK, Chatter.WIN_JARVIS, Chatter.START)) {
            org.junit.Assert.assertTrue("$kind needs variety", MindFreshLines.pools.getValue(kind).size >= 8)
        }
    }

    @org.junit.Test fun placeholdersAreAlwaysFilled() {
        for (lang in langs) {
            val c = MindFreshCompanion(lang, setOf("jarvis"), 3L)
            for (kind in Chatter.values()) repeat(12) {
                val line = if (kind == Chatter.STREAK_LOSS) c.lossStreak(3) else c.say(kind, "Sukant")
                org.junit.Assert.assertFalse("$kind/$lang left a placeholder: $line", line.contains("{"))
            }
        }
    }

    @org.junit.Test fun aLongEveningDoesNotRepeatTheSameLineBackToBack() {
        val c = MindFreshCompanion(MindFreshLanguage.HINGLISH, setOf("jarvis"), 11L)
        val said = (1..200).map { c.blunder(false, "Sukant") }
        org.junit.Assert.assertTrue(said.zipWithNext().none { (a, b) -> a == b })
        // within any window of 5 the lines differ
        org.junit.Assert.assertTrue(said.windowed(5).all { w -> w.toSet().size == 5 })
    }

    @org.junit.Test fun newGamesDoNotOpenWithTheSameLineAsTheLastOne() {
        val openers = (1..30).map { MindFreshCompanion(MindFreshLanguage.ENGLISH, setOf("jarvis"), it.toLong()).say(Chatter.START, "Sukant") }
        org.junit.Assert.assertTrue("openers repeat back to back", openers.zipWithNext().none { (a, b) -> a == b })
    }

    @org.junit.Test fun tacticalReadSpotsMissedWinsAndGiftedWins() {
        val you = com.jarvis.assistant.mindfresh.core.GamePlayer("you", "You")
        val jv = com.jarvis.assistant.mindfresh.core.GamePlayer("jarvis", "JARVIS", com.jarvis.assistant.mindfresh.core.PlayerKind.JARVIS)
        val start = com.jarvis.assistant.mindfresh.core.TicTacToeState(listOf(you, jv), listOf("X", "X", null, "O", "O", null, null, null, null))
        val coach = GameCoach(TicTacToeGame, MindFreshLanguage.ENGLISH)
        // 2 wins; 8 does not win and leaves O's win at 5 open
        org.junit.Assert.assertNull(coach.tactical(start, "you", com.jarvis.assistant.mindfresh.core.TicTacToeMove(2)))
        org.junit.Assert.assertEquals(Verdict.MISSED_WIN, coach.tactical(start, "you", com.jarvis.assistant.mindfresh.core.TicTacToeMove(8)))
        val danger = com.jarvis.assistant.mindfresh.core.TicTacToeState(listOf(you, jv), listOf("O", "O", null, null, "X", null, null, null, "X"))
        org.junit.Assert.assertEquals(Verdict.RISKY, coach.tactical(danger, "you", com.jarvis.assistant.mindfresh.core.TicTacToeMove(3)))
        org.junit.Assert.assertNull(coach.tactical(danger, "you", com.jarvis.assistant.mindfresh.core.TicTacToeMove(2)))
    }

    @org.junit.Test fun historyNoticesStreaksAndComebacks() {
        val h = MatchHistory()
        org.junit.Assert.assertEquals(MatchHistory.Note.NONE, h.record(humanWon = false, humanLost = true))
        org.junit.Assert.assertEquals(MatchHistory.Note.LOSS_STREAK, h.record(false, true))
        org.junit.Assert.assertEquals(2, h.lossStreak)
        org.junit.Assert.assertEquals(MatchHistory.Note.COMEBACK, h.record(true, false))
        org.junit.Assert.assertEquals(0, h.lossStreak)
        org.junit.Assert.assertEquals(MatchHistory.Note.NONE, h.record(true, false))
        org.junit.Assert.assertEquals(MatchHistory.Note.NONE, h.record(false, false))
    }

    @org.junit.Test fun rotatorNeverRepeatsImmediately() {
        val opts = listOf(L3("a", "a", "a"), L3("b", "b", "b"), L3("c", "c", "c"))
        val seq = (1..100).map { MindFreshRotator.next("k", opts).en }
        org.junit.Assert.assertTrue(seq.zipWithNext().none { (x, y) -> x == y })
    }
}
