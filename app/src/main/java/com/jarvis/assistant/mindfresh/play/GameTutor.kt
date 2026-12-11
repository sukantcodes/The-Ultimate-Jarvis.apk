package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.GamePlayer
import com.jarvis.assistant.mindfresh.core.PlayerKind
import com.jarvis.assistant.mindfresh.core.TicTacToeState

/** A tutor reply: [text] to show and say, how it feels, and an optional [move] the board should point at. */
data class TutorAnswer(val text: String, val emotion: Emotion = Emotion.CALM, val move: Any? = null)

/**
 * Answers a learner's doubts about the live position, in English, Hindi or Hinglish, from the real game engine only:
 * why a move is or is not allowed, what is under attack, who is ahead, the best move, how pieces move and what the
 * rules mean. Nothing here guesses: every claim is computed from the position, so the answers are correct even offline.
 * Anything it cannot answer returns null so a conversational model can take over with the same facts.
 */
class GameTutor(private val language: MindFreshLanguage) {
    private fun t(en: String, hi: String, hing: String, vararg args: Any): String = L3(en, hi, hing).fill(language, *args)

    fun answer(session: GameSession<*, *>, question: String, explainLast: () -> String?): TutorAnswer? {
        val q = normalize(question)
        if (q.isBlank()) return null
        val squares = TutorText.squares(q)
        val state = session.state

        if (squares.size >= 2) squareQuestion(session, squares[0], squares[1])?.let { return it }
        if (TutorText.isJoke(q)) return null // jokes are handled by the companion/conversational layer
        if (state is ChessState) chessGlossary(q)?.let { return TutorAnswer(it.get(language), Emotion.CALM) }
        if (state is ChessState) TutorText.pieceOf(q)?.let { piece -> if (TutorText.asksHowItMoves(q)) return TutorAnswer(ChessTutor.pieceRule(piece).get(language), Emotion.CALM) }
        if (TutorText.isRules(q)) return TutorAnswer(TutorRules.overview(session.game.id).get(language), Emotion.CALM)
        if (TutorText.isWhyLast(q)) explainLast()?.let { return TutorAnswer(it, Emotion.PLAYFUL) }
        if (TutorText.isBest(q)) return best(session)
        if (TutorText.isThreats(q)) return threats(session)
        if (TutorText.isEvaluate(q)) return evaluate(session)
        if (squares.size == 1) singleSquare(session, squares[0])?.let { return it }
        columnOrCellQuestion(session, q)?.let { return it }
        return null
    }

    /** Plain-text facts about the position for a conversational model to stay truthful with. */
    fun facts(session: GameSession<*, *>, maxMoves: Int = 40): String {
        val sb = StringBuilder()
        sb.append("Game: ").append(session.game.title).append('\n')
        sb.append(runCatching { positionSummary(session) }.getOrDefault("")).append('\n')
        val turn = session.currentPlayer()
        if (turn != null && !session.isFinished) sb.append("To move: ").append(turn.displayName).append('\n')
        sb.append("Players: ").append(session.players.joinToString { "${it.displayName} (${if (it.kind == PlayerKind.JARVIS) "JARVIS" else "human"})" }).append('\n')
        sb.append("Status: ").append(session.status()).append('\n')
        val moves = runCatching { session.legalMoves().take(maxMoves).map { describeMove(session, it) } }.getOrDefault(emptyList())
        if (moves.isNotEmpty()) sb.append("Legal moves for the side to move (these are the ONLY legal moves): ").append(moves.joinToString(", ")).append('\n')
        (session.state as? ChessState)?.let { sb.append(ChessTutor.facts(it)) }
        return sb.toString().trim()
    }

    private fun <S, M> positionSummary(s: GameSession<S, M>): String = s.game.summary(s.state)

    private fun <S, M> describeMove(s: GameSession<S, M>, move: Any?): String {
        @Suppress("UNCHECKED_CAST")
        return s.game.label(s.state, move as M)
    }

    // ---- intents ------------------------------------------------------------------------------------------------

    private fun best(session: GameSession<*, *>): TutorAnswer {
        val turn = session.currentPlayer()
        if (session.isFinished || turn == null || turn.kind != PlayerKind.HUMAN) {
            return TutorAnswer(t("It is not your turn, so wait for my move first. Then ask me again and I will point out the best idea.", "अभी आपकी बारी नहीं है। मेरी चाल के बाद फिर पूछिए, मैं सबसे अच्छा विचार बताऊँगा।", "Abhi tumhari baari nahi hai. Meri chaal ke baad phir pooch, main best idea bataunga."), Emotion.CALM)
        }
        val hint = session.hint() ?: return TutorAnswer(t("I cannot find a clear best move here.", "यहाँ मुझे साफ़ सबसे अच्छी चाल नहीं दिख रही।", "Yahan mujhe clear best move nahi dikh rahi."), Emotion.CALM)
        val reason = MindFreshPhrases.explain(hint.explanation, language)
        return TutorAnswer(t("I would play {0}. {1}", "मैं {0} खेलूँगा। {1}", "Main {0} khelunga. {1}", hint.label, reason), Emotion.WARM, hint.move)
    }

    private fun humanIsWhite(state: ChessState, players: List<GamePlayer>): Boolean {
        val humans = players.withIndex().filter { it.value.kind == PlayerKind.HUMAN }.map { it.index }
        return when {
            humans.size == 1 -> humans[0] == 0
            else -> state.nextPlayerIndex == 0
        }
    }

    private fun threats(session: GameSession<*, *>): TutorAnswer {
        val state = session.state
        if (state is ChessState) return TutorAnswer(ChessTutor.threats(state, humanIsWhite(state, session.players), language), Emotion.CALM)
        return TutorAnswer(t("In this game nothing can be taken by surprise: look at the highlighted legal moves and ask me for the best move.", "इस खेल में कुछ अचानक छिनता नहीं। हाइलाइट हुई चालें देखिए और मुझसे सबसे अच्छी चाल पूछिए।", "Is game mein kuch achanak chhinta nahi. Highlight hui chaalein dekh aur mujhse best move pooch."), Emotion.CALM)
    }

    private fun evaluate(session: GameSession<*, *>): TutorAnswer {
        val state = session.state
        if (state is ChessState) return TutorAnswer(ChessTutor.evaluate(state, humanIsWhite(state, session.players), language), Emotion.PLAYFUL)
        val scores = scoreLine(session)
        return TutorAnswer(scores ?: t("It is still open. Keep playing carefully.", "अभी मुक़ाबला खुला है। ध्यान से खेलते रहिए।", "Abhi muqabla khula hai. Dhyaan se khelte reh."), Emotion.PLAYFUL)
    }

    private fun scoreLine(session: GameSession<*, *>): String? = when (val st = session.state) {
        is ReversiState -> {
            val black = st.cells.count { it == 1 }; val white = st.cells.count { it == 2 }
            t("Discs on the board: {0} has {1}, {2} has {3}.", "बोर्ड पर गोटियाँ: {0} की {1}, {2} की {3}।", "Board pe discs: {0} ke {1}, {2} ke {3}.", session.players[0].displayName, black, session.players[1].displayName, white)
        }
        is DotsAndBoxesState -> session.players.mapIndexed { i, p -> "${p.displayName}: ${st.boxOwners.count { it == i }}" }.joinToString(", ").let {
            t("Boxes so far: {0}.", "अब तक के डिब्बे: {0}।", "Ab tak ke boxes: {0}.", it)
        }
        is MemoryMatchState -> session.players.mapIndexed { i, p -> "${p.displayName}: ${st.scores[i]}" }.joinToString(", ").let {
            t("Pairs so far: {0}.", "अब तक की जोड़ियाँ: {0}।", "Ab tak ki jodiyan: {0}.", it)
        }
        is CheckersState -> {
            val a = st.cells.count { it == 1 || it == 2 }; val b = st.cells.count { it == 3 || it == 4 }
            t("Pieces left: {0} has {1}, {2} has {3}.", "बचे मोहरे: {0} के {1}, {2} के {3}।", "Bache mohre: {0} ke {1}, {2} ke {3}.", session.players[0].displayName, a, session.players[1].displayName, b)
        }
        else -> null
    }

    private fun chessGlossary(q: String): L3? = ChessGlossary.lookup(q)

    private fun squareQuestion(session: GameSession<*, *>, from: Int, to: Int): TutorAnswer? {
        val st = session.state
        return when (st) {
            is ChessState -> ChessTutor.explainMove(st, from, to, language)
            is CheckersState -> CheckersTutor.explainMove(st, session.players, from, to, language)
            is ReversiState -> ReversiTutor.explain(st, session, from, language)
            else -> null
        }
    }

    private fun singleSquare(session: GameSession<*, *>, sq: Int): TutorAnswer? = when (val st = session.state) {
        is ReversiState -> ReversiTutor.explain(st, session, sq, language)
        is ChessState -> ChessTutor.describeSquare(st, sq, language)
        else -> null
    }

    private fun columnOrCellQuestion(session: GameSession<*, *>, q: String): TutorAnswer? {
        val st = session.state
        if (st is ConnectFourState) {
            val col = TutorText.number(q, listOf("column", "col", "कॉलम", "कालम", "line")) ?: return null
            if (col !in 1..ConnectFourEngine.COLS) return TutorAnswer(t("There are only {0} columns, numbered 1 to {0}.", "सिर्फ़ {0} कॉलम हैं, 1 से {0} तक।", "Sirf {0} columns hain, 1 se {0} tak.", ConnectFourEngine.COLS), Emotion.CALM)
            val c = col - 1
            val free = (0 until ConnectFourEngine.ROWS).count { st.cells[it * ConnectFourEngine.COLS + c] == 0 }
            return if (free == 0) TutorAnswer(t("Column {0} is full, so no disc can go there.", "कॉलम {0} भरा है, वहाँ गोटी नहीं डाल सकते।", "Column {0} full hai, wahan gotti nahi daal sakte.", col), Emotion.CALM)
            else TutorAnswer(t("Yes, column {0} is open. A disc dropped there falls to the lowest free slot; {1} free.", "हाँ, कॉलम {0} खुला है। वहाँ डाली गोटी सबसे नीचे की खाली जगह पर गिरेगी। {1} जगह खाली।", "Haan, column {0} open hai. Wahan daali gotti sabse neeche khaali jagah pe girti hai. {1} jagah khaali.", col, free), Emotion.CALM, ConnectFourMove(c))
        }
        if (st is TicTacToeState) {
            val cell = TutorText.ticTacToeCell(q) ?: return null
            val mark = st.cells[cell]
            val name = TutorText.cellName(cell).get(language)
            return if (mark == null) TutorAnswer(t("Yes, the {0} square is free.", "हाँ, {0} का खाना खाली है।", "Haan, {0} ka khaana khaali hai.", name), Emotion.CALM, com.jarvis.assistant.mindfresh.core.TicTacToeMove(cell))
            else TutorAnswer(t("The {0} square already has an {1}, so you cannot play there.", "{0} के खाने में पहले से {1} है, वहाँ नहीं खेल सकते।", "{0} ke khaane mein pehle se {1} hai, wahan nahi khel sakte.", name, mark), Emotion.CALM)
        }
        return null
    }

    private fun normalize(text: String): String = text.lowercase().replace(Regex("\\s+"), " ").trim()
}
