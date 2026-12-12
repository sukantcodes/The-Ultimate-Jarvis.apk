package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorTest {
    private val me = GamePlayer("human", "Asha")
    private val ai = GamePlayer("jarvis", "JARVIS", PlayerKind.JARVIS)
    private val players = listOf(me, ai)

    private fun chess(fen: String): GameSession<ChessState, ChessMove> {
        val setup = GameSetup("chess", players, Difficulty.EASY, 1L)
        return GameSession(ChessGame, setup, MindFreshSessionContext(), ChessEngine.fromFen(players, fen))
    }

    private fun ask(s: GameSession<*, *>, q: String, lang: MindFreshLanguage = MindFreshLanguage.ENGLISH) =
        GameTutor(lang).answer(s, q) { null }

    @Test fun legalOpeningMoveIsExplained() {
        val s = chess("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
        val a = ask(s, "can my knight go from g1 to f3?")!!
        assertTrue(a.text, a.text.startsWith("Yes"))
        assertNotNull(a.move)
    }

    @Test fun blockedBishopSaysWhoBlocks() {
        val s = chess("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
        val a = ask(s, "why can't c1 go to h6")!!
        assertTrue(a.text, a.text.contains("pawn") && a.text.contains("in the way"))
    }

    @Test fun pawnCannotCaptureStraight() {
        val s = chess("rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2")
        val a = ask(s, "can e4 go to e5?")!!
        assertTrue(a.text, a.text.contains("blocks it") || a.text.contains("diagonally"))
    }

    @Test fun pinnedPieceIsExplained() {
        // White knight e2 pinned by rook e8 against king e1.
        val s = chess("4r2k/8/8/8/8/8/4N3/4K3 w - - 0 1")
        val a = ask(s, "why can't e2 go to g3")!!
        assertTrue(a.text, a.text.contains("pinned"))
    }

    @Test fun kingCannotStepIntoCheck() {
        val s = chess("4r2k/8/8/8/8/8/8/3K4 w - - 0 1")
        val a = ask(s, "can d1 go to e1")!!
        assertTrue(a.text, a.text.contains("attacks that square"))
    }

    @Test fun mustAnswerCheck() {
        val s = chess("4r2k/8/8/8/8/8/P7/4K3 w - - 0 1")
        val a = ask(s, "can a2 go to a3?")!!
        assertTrue(a.text, a.text.contains("in check"))
    }

    @Test fun castlingBlockedByPiece() {
        val s = chess("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
        val a = ask(s, "can e1 go to g1")!!
        assertTrue(a.text, a.text.contains("between your king and the rook"))
    }

    @Test fun castlingLegalDescribed() {
        val s = chess("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        val a = ask(s, "can e1 go to g1")!!
        assertTrue(a.text, a.text.contains("castling"))
    }

    @Test fun hangingPieceWarning() {
        val s = chess("4k3/8/8/3p4/8/8/8/3QK3 w - - 0 1")
        val a = ask(s, "can d1 go to d4")!!
        assertTrue(a.text, a.text.startsWith("Yes"))
    }

    @Test fun stalemateWarning() {
        val s = chess("7k/5Q2/8/8/8/8/8/K7 w - - 0 1")
        val a = ask(s, "can f7 go to g6")!!
        assertTrue(a.text, a.text.contains("stalemate"))
    }

    @Test fun glossaryAndRulesAndPieces() {
        val s = chess("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
        assertTrue(ask(s, "what is en passant")!!.text.lowercase().contains("pawn"))
        assertTrue(ask(s, "what is stalemate")!!.text.lowercase().contains("draw"))
        assertTrue(ask(s, "how does the knight move")!!.text.contains("L"))
        assertTrue(ask(s, "rules batao", MindFreshLanguage.HINGLISH)!!.text.isNotBlank())
        assertTrue(ask(s, "घोड़ा कैसे चलता है", MindFreshLanguage.HINDI)!!.text.contains("L"))
    }

    @Test fun threatsAndEvaluate() {
        val s = chess("4k3/8/8/8/3q4/8/8/3RK3 w - - 0 1")
        assertNotNull(ask(s, "am i safe?"))
        val e = ask(s, "who is winning?")!!
        assertTrue(e.text, e.text.contains("behind") || e.text.contains("ahead") || e.text.contains("even"))
    }

    @Test fun unrelatedQuestionFallsThrough() {
        val s = chess("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
        assertNull(ask(s, "tell me about your day"))
    }

    @Test fun otherGamesAnswerRulesAndNeverCrash() {
        MindFreshGames.all.forEach { g ->
            val setup = GameSetup(g.id, if (g.id == "snake") listOf(me) else players, Difficulty.EASY, 3L)
            val s = MindFreshGames.start(setup)
            val tutor = GameTutor(MindFreshLanguage.ENGLISH)
            assertTrue(g.id, tutor.answer(s, "what are the rules") { null }!!.text.isNotBlank())
            tutor.answer(s, "best move?") { null }
            tutor.answer(s, "am I safe") { null }
            tutor.answer(s, "who is winning") { null }
            assertTrue(g.id, tutor.facts(s).isNotBlank())
        }
    }

    @Test fun checkersAndReversiReasons() {
        val c = MindFreshGames.start(GameSetup("checkers", players, Difficulty.EASY, 2L))
        val a = ask(c, "can a3 go to a4")!!
        assertTrue(a.text.isNotBlank())
        val r = MindFreshGames.start(GameSetup("reversi", players, Difficulty.EASY, 2L))
        assertTrue(ask(r, "can i play a1")!!.text.contains("cannot play") )
    }
}

class GameChatPromptTest {
    @Test fun parsesMoodTagAndStripsMarkdown() {
        val a = GameChatPrompt.parse("[teasing] **Arre** yaar, `ye` kya kiya?")!!
        assertEquals(Emotion.TEASING, a.emotion)
        assertEquals("Arre yaar, ye kya kiya?", a.text)
    }

    @Test fun unknownTagFallsBackAndEmptyIsNull() {
        assertNull(GameChatPrompt.parse("[bogus] hi"))
        assertNull(GameChatPrompt.parse("no tag at all"))
        assertNull(GameChatPrompt.parse("   "))
        assertNull(GameChatPrompt.parse("[calm]"))
    }

    @Test fun promptsCarryFactsLanguageAndMoods() {
        val sys = GameChatPrompt.system(MindFreshLanguage.HINGLISH, "Asha", "Chess")
        assertTrue(sys.contains("Hinglish") && sys.contains("Chess") && sys.contains("[teasing]"))
        assertTrue(GameChatPrompt.system(MindFreshLanguage.HINDI, "Asha", "Chess").contains("Devanagari"))
        val user = GameChatPrompt.user("FEN: x", listOf(ChatTurn(true, "hi"), ChatTurn(false, "yo")), "why?", "Asha")
        assertTrue(user.contains("FEN: x") && user.contains("Asha: hi") && user.contains("JARVIS: yo") && user.endsWith("why?"))
    }

    @Test fun offlineMessageExistsInAllLanguages() {
        MindFreshLanguage.values().forEach { assertTrue(GameChatPrompt.offline(it).length > 30) }
    }
}

class VoiceMappingTest {
    @Test fun shownHinglishIsVoicedAsDevanagariWithMood() {
        val c = MindFreshCompanion(MindFreshLanguage.HINGLISH, setOf("jarvis"), 4L)
        val shown = c.say(Chatter.JARVIS_CAPTURE, "Asha")
        val (voiced, mood) = c.voiceFor("Move ok. $shown")
        assertTrue(voiced, voiced.any { it in 'ऀ'..'ॿ' })
        assertEquals(Emotion.SMUG, mood)
        assertEquals("plain text", c.voiceFor("plain text").first)
    }

    @Test fun englishStaysEnglish() {
        val c = MindFreshCompanion(MindFreshLanguage.ENGLISH, setOf("jarvis"), 4L)
        val shown = c.say(Chatter.JOKE, "Asha")
        assertEquals(shown, c.voiceFor(shown).first)
    }
}

class LiveCommentaryTest {
    @Test fun commentaryPromptCarriesEventFactsAndStockIdea() {
        val p = GameChatPrompt.commentary("FEN: x", "JARVIS just played Nf3.", "Asha", "Arre waah")
        assertTrue(p.contains("FEN: x") && p.contains("JARVIS just played Nf3.") && p.contains("Asha") && p.contains("Arre waah"))
        assertTrue(!GameChatPrompt.commentary("f", "e", "Asha", null).contains("stock line"))
    }

    @Test fun companionTalksOnEveryQuietMoveWhenAsked() {
        val c = MindFreshCompanion(MindFreshLanguage.HINGLISH, setOf("jarvis"), 3L, smalltalkEvery = 1)
        val moves = (1..6).map { c.react(MindFreshEvent.MovePlayed("chess", "jarvis", "JARVIS", "e4", Moment.NORMAL), "Asha") }
        assertTrue(moves.all { !it.isNullOrBlank() })
    }
}

class ReasoningLeakTest {
    @Test fun leakedThinkingIsDroppedOrRejected() {
        val leaked = "The user wants me to react as JARVIS. Let me analyze the position:\nBoard: O.X\n[teasing] Arre yaar, draw? Boring!"
        val a = GameChatPrompt.parse(leaked)!!
        assertEquals("Arre yaar, draw? Boring!", a.text)
        assertNull(GameChatPrompt.parse("The user wants me to react as JARVIS playing Tic-Tac-Toe. Let me analyze the position: Board: O.X"))
        assertNull(GameChatPrompt.parse("[calm] The user wants me to explain, let me think."))
    }
}

class GameLivePromptTest {
    @Test fun matchesForgivingly() {
        val labels = listOf("e2-e4", "g1-f3", "e2-e3")
        assertEquals("e2-e4", GameLivePrompt.matchLabel("e2 e4", labels))
        assertEquals("g1-f3", GameLivePrompt.matchLabel("G1→F3", labels))
        assertNull(GameLivePrompt.matchLabel("e2", labels))
        assertNull(GameLivePrompt.matchLabel("a1-a2", labels))
        assertNull(GameLivePrompt.matchLabel("  ", labels))
        assertEquals("col 3", GameLivePrompt.matchLabel("col3", listOf("col 1", "col 3")))
    }

    @Test fun promptsAreComplete() {
        val sys = GameLivePrompt.system(MindFreshLanguage.HINGLISH, "Sukant", "Chess", Difficulty.HARD, "RULES")
        assertTrue(sys.contains("Sukant") && sys.contains("play_move") && sys.contains("explain") && sys.contains("Hinglish") && sys.contains("RULES"))
        assertTrue(sys.lowercase().contains("angry") && sys.lowercase().contains("sad") && sys.lowercase().contains("excited") && sys.lowercase().contains("laugh"))
        val turn = GameLivePrompt.humanMoved("Sukant", "e2-e4", "FACTS", "e7-e5", true, false, null)
        assertTrue(turn.contains("YOUR turn") && turn.contains("e7-e5") && turn.contains("FACTS"))
        assertTrue(GameLivePrompt.humanMoved("Sukant", "x", "F", null, false, true, null).contains("game is over"))
        assertTrue(GameLivePrompt.yourTurn("F", "a", "You start.").contains("play_move"))
    }
}
