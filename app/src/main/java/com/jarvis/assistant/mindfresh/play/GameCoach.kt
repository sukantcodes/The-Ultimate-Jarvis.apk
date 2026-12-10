package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/** A practice position played on the real board and judged by the real engine. */
data class CoachDrill<S, M>(
    val id: String,
    val level: Int,
    val title: L3,
    val instruction: L3,
    val humanId: String,
    val start: () -> S,
    /** True when [move] (played from [before], giving [after]) achieves the drill's goal. */
    val isSolution: (before: S, move: M, after: S) -> Boolean
)

enum class Verdict { ILLEGAL, SOLVED, NOT_THE_GOAL, EXCELLENT, GOOD, OKAY, RISKY, MISSED_WIN }

data class CoachFeedback<M>(
    val verdict: Verdict,
    val message: String,
    val suggestion: M? = null
)

data class MoveHighlight<M>(val move: M, val label: String, val reason: String)

/**
 * Teaches through the live game: every highlight, explanation and judgement below comes from the same engine
 * and AI that run the game, so the coach can never disagree with the rules.
 */
class GameCoach<S, M>(
    private val game: MindFreshGame<S, M>,
    private val language: MindFreshLanguage
) {
    val drills: List<CoachDrill<S, M>> get() = game.drills().sortedBy { it.level }

    /** Next unfinished drill, easiest first; null when every drill has been completed. */
    fun nextDrill(completed: Set<String>): CoachDrill<S, M>? = drills.firstOrNull { it.id !in completed }

    /** Every legal move for the current player with the rule that makes it legal. */
    fun highlights(state: S): List<MoveHighlight<M>> =
        game.engine.legalMoves(state).map { MoveHighlight(it, game.label(state, it), game.whyLegal(state, it).get(language)) }

    /** The moves that satisfy [drill], computed by the engine from its start position. */
    fun solutions(drill: CoachDrill<S, M>, state: S = drill.start()): List<M> =
        game.engine.legalMoves(state).filter { m ->
            val r = game.engine.applyMove(state, drill.humanId, m)
            r.accepted && drill.isSolution(state, m, r.newState)
        }

    /** A beginner-friendly demonstration: the first solution and why it works. */
    fun demonstrate(drill: CoachDrill<S, M>, state: S = drill.start()): MoveHighlight<M>? {
        val move = solutions(drill, state).firstOrNull() ?: return null
        val after = game.engine.applyMove(state, drill.humanId, move).newState
        return MoveHighlight(move, game.label(state, move), MindFreshPhrases.explain(game.analyze(state, move, after).explanation, language))
    }

    /** Judges [move] against [drill]'s goal. */
    fun judgeDrill(drill: CoachDrill<S, M>, state: S, move: M): CoachFeedback<M> {
        val result = game.engine.applyMove(state, drill.humanId, move)
        if (!result.accepted) return illegal(result.message)
        if (drill.isSolution(state, move, result.newState)) {
            val why = MindFreshPhrases.explain(game.analyze(state, move, result.newState).explanation, language)
            return CoachFeedback(Verdict.SOLVED, "${T.solved.get(language)} $why")
        }
        val suggestion = solutions(drill, state).firstOrNull()
        val hint = suggestion?.let { game.label(state, it) }.orEmpty()
        return CoachFeedback(Verdict.NOT_THE_GOAL, T.notGoal.fill(language, drill.instruction.get(language), hint), suggestion)
    }

    /** Free-play review of [move]: missed wins, moves that lose at once, or agreement with the engine's best move. */
    fun judge(state: S, humanId: String, move: M): CoachFeedback<M> {
        val engine = game.engine
        val result = engine.applyMove(state, humanId, move)
        if (!result.accepted) return illegal(result.message)

        val analysis = game.analyze(state, move, result.newState)
        val why = MindFreshPhrases.explain(analysis.explanation, language)
        if (isWin(result.newState, humanId)) return CoachFeedback(Verdict.EXCELLENT, "${T.wins.get(language)} $why")

        val winning = engine.legalMoves(state).firstOrNull { m ->
            engine.applyMove(state, humanId, m).let { it.accepted && isWin(it.newState, humanId) }
        }
        if (winning != null) {
            return CoachFeedback(Verdict.MISSED_WIN, T.missedWin.fill(language, game.label(state, winning)), winning)
        }
        val replyId = engine.currentPlayerId(result.newState)
        if (replyId != null && replyId != humanId) {
            val reply = engine.legalMoves(result.newState).firstOrNull { m ->
                engine.applyMove(result.newState, replyId, m).let { it.accepted && isWin(it.newState, replyId) }
            }
            if (reply != null) {
                val best = game.ai.chooseMove(state, humanId, Difficulty.HARD, 0L)
                return CoachFeedback(
                    Verdict.RISKY,
                    T.risky.fill(language, game.label(result.newState, reply), best?.let { game.label(state, it) }.orEmpty()),
                    best
                )
            }
        }
        val best = game.ai.chooseMove(state, humanId, Difficulty.HARD, 0L)
        if (best == null || game.encode(best) == game.encode(move)) {
            return CoachFeedback(Verdict.GOOD, "${T.good.get(language)} $why")
        }
        val bestAfter = engine.applyMove(state, humanId, best).newState
        val bestWhy = MindFreshPhrases.explain(game.analyze(state, best, bestAfter).explanation, language)
        return CoachFeedback(Verdict.OKAY, T.okay.fill(language, game.label(state, best), bestWhy), best)
    }

    /**
     * A quick, search-free tactical read used for banter: [Verdict.MISSED_WIN] when a winning move was available and
     * not played, [Verdict.RISKY] when the move lets the opponent win at once, otherwise null.
     */
    fun tactical(state: S, humanId: String, move: M): Verdict? {
        val engine = game.engine
        val result = engine.applyMove(state, humanId, move)
        if (!result.accepted || isWin(result.newState, humanId)) return null
        val hadWin = engine.legalMoves(state).any { m ->
            engine.applyMove(state, humanId, m).let { it.accepted && isWin(it.newState, humanId) }
        }
        if (hadWin) return Verdict.MISSED_WIN
        val replyId = engine.currentPlayerId(result.newState)
        if (replyId != null && replyId != humanId) {
            val losesAtOnce = engine.legalMoves(result.newState).any { m ->
                engine.applyMove(result.newState, replyId, m).let { it.accepted && isWin(it.newState, replyId) }
            }
            if (losesAtOnce) return Verdict.RISKY
        }
        return null
    }

    private fun isWin(state: S, playerId: String) = game.engine.status(state).let { it is GameStatus.Won && it.playerId == playerId }

    private fun illegal(reason: String?): CoachFeedback<M> =
        CoachFeedback(Verdict.ILLEGAL, "${T.illegal.get(language)} ${reason.orEmpty()}".trim())

    private object T {
        val solved = L3("Correct!", "सही!", "Sahi!")
        val wins = L3("That wins the game!", "इस चाल से खेल जीत गए!", "Is chaal se game jeet gaye!")
        val good = L3("Good move, it matches what I would play.", "अच्छी चाल, मैं भी यही चलता।", "Achhi chaal, main bhi yahi chalta.")
        val illegal = L3("That move is not allowed.", "यह चाल मान्य नहीं है।", "Yeh chaal valid nahi hai.")
        val notGoal = L3("That is legal, but the goal here is: {0} Try {1}.", "यह चाल मान्य है, पर लक्ष्य है: {0} {1} आज़माइए।", "Yeh chaal valid hai, par goal hai: {0} {1} try kijiye.")
        val missedWin = L3("You had a winning move: {0}.", "आपके पास जीतने वाली चाल थी: {0}।", "Aapke paas jeetne wali chaal thi: {0}.")
        val risky = L3("Careful: that lets your opponent win at once with {0}. {1} was safer.", "सावधान: इससे विरोधी {0} खेलकर तुरंत जीत जाएगा। {1} ज़्यादा सुरक्षित था।", "Dhyaan dijiye: isse samne wala {0} khel kar turant jeet jayega. {1} zyada safe tha.")
        val okay = L3("Legal, but I would prefer {0}. {1}", "मान्य है, पर मैं {0} पसंद करता। {1}", "Valid hai, par main {0} pasand karta. {1}")
    }
}

/** Plain-language rule reasons used when the coach highlights legal moves. */
object WhyLegal {
    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)

    fun ticTacToe() = l("Any empty square is a legal move.", "कोई भी खाली खाना चुना जा सकता है।", "Koi bhi khaali khana chuna ja sakta hai.")
    fun connectFour() = l("Discs fall to the lowest free slot, and this column is not full.", "गोटी सबसे नीचे के खाली खाने में गिरती है, और यह कॉलम भरा नहीं है।", "Goti sabse neeche ke khaali khane mein girti hai, aur yeh column bhara nahi hai.")
    fun reversi(flips: Int) = l(
        "It outflanks $flips opposing disc(s) in a straight line; every move must flip at least one.",
        "यह सीधी रेखा में $flips विरोधी गोटी घेरता है; हर चाल में कम से कम एक पलटनी चाहिए।",
        "Yeh seedhi line mein $flips samne wali goti gherta hai; har chaal mein kam se kam ek palatni chahiye."
    )
    fun checkersCapture(n: Int) = l(
        "A capture is available and captures are mandatory; this jump takes $n piece(s).",
        "पकड़ना उपलब्ध है और पकड़ना अनिवार्य है; यह छलांग $n मोहरे पकड़ती है।",
        "Pakadna available hai aur pakadna zaroori hai; yeh jump $n mohre pakadti hai."
    )
    fun checkersStep() = l(
        "A man steps one square diagonally forward onto an empty dark square; kings may also step backward.",
        "साधारण मोहरा तिरछा एक खाना आगे खाली गहरे खाने पर जाता है; राजा पीछे भी जा सकता है।",
        "Saadharan mohra tirchha ek khana aage khaali dark khane par jaata hai; king peeche bhi ja sakta hai."
    )
    fun dots() = l("Any line that has not been drawn yet is legal.", "कोई भी न खींची गई रेखा चुनी जा सकती है।", "Koi bhi na khinchi gayi line chuni ja sakti hai.")
    fun memoryFirst() = l("Any face-down card can be flipped first.", "कोई भी उल्टा पत्ता पहले पलटा जा सकता है।", "Koi bhi ulta patta pehle palta ja sakta hai.")
    fun memorySecond() = l("Flip a second face-down card; if it matches the first you keep the pair.", "दूसरा उल्टा पत्ता पलटिए; पहले से मेल खाए तो जोड़ी आपकी।", "Doosra ulta patta paltiye; pehle se match kare toh jodi aapki.")
    fun ludoRoll() = l("Roll the dice to begin your turn.", "बारी शुरू करने के लिए पासा फेंकिए।", "Baari shuru karne ke liye dice phenkiye.")
    fun ludoRelease() = l("A six releases a token from base.", "छह आने पर गोटी बेस से बाहर आती है।", "Chhe aane par goti base se bahar aati hai.")
    fun ludoAdvance(d: Int) = l("It moves the token $d steps and does not overshoot home.", "यह गोटी को $d कदम चलाता है और घर से आगे नहीं जाता।", "Yeh goti ko $d kadam chalata hai aur ghar se aage nahi jaata.")
    fun snake() = l("The snake can turn or go straight, but never reverse onto itself.", "साँप मुड़ सकता है या सीधा चल सकता है, पर पीछे नहीं।", "Saanp mud sakta hai ya seedha chal sakta hai, par peeche nahi.")
    fun chess(piece: Int, castle: Boolean, promotion: Boolean, enPassant: Boolean): L3 = when {
        castle -> l("Castling is legal: king and rook have not moved, the squares between are empty, and the king crosses no attacked square.", "रोक-चाल मान्य है: राजा और हाथी नहीं चले, बीच के खाने खाली हैं और राजा किसी हमले वाले खाने से नहीं गुज़रता।", "Castling valid hai: raja aur haathi nahi chale, beech ke khane khaali hain aur raja kisi attacked khane se nahi guzarta.")
        promotion -> l("A pawn reaching the last rank must promote to a queen, rook, bishop or knight.", "आखिरी पंक्ति पर पहुँचा प्यादा वज़ीर, हाथी, ऊँट या घोड़े में बदलना चाहिए।", "Aakhri rank par pahuncha pyada wazir, haathi, oont ya ghode mein badalna chahiye.")
        enPassant -> l("En passant: a pawn may capture a pawn that just advanced two squares, as if it had moved one.", "एन पासां: जो प्यादा अभी दो खाने चला, उसे ऐसे पकड़ा जा सकता है जैसे वह एक ही चला हो।", "En passant: jo pyada abhi do khane chala, use aise pakda ja sakta hai jaise woh ek hi chala ho.")
        else -> when (piece) {
            ChessPiece.PAWN -> l("A pawn steps forward one square (two from its start) and captures diagonally.", "प्यादा एक खाना आगे चलता है (शुरुआत से दो) और तिरछा पकड़ता है।", "Pyada ek khana aage chalta hai (shuruaat se do) aur tirchha pakadta hai.")
            ChessPiece.KNIGHT -> l("A knight moves in an L shape and may jump over pieces.", "घोड़ा ढाई घर, यानी L आकार में चलता है और बीच के मोहरों पर से कूद सकता है।", "Ghoda dhai ghar, yaani L shape mein chalta hai aur beech ke mohron par se kood sakta hai.")
            ChessPiece.BISHOP -> l("A bishop slides any distance diagonally until blocked.", "ऊँट तिरछा जितना चाहे चलता है, जब तक रुकावट न हो।", "Oont tirchha jitna chahe chalta hai, jab tak rukaavat na ho.")
            ChessPiece.ROOK -> l("A rook slides any distance in a straight line until blocked.", "हाथी सीधी रेखा में जितना चाहे चलता है, जब तक रुकावट न हो।", "Haathi seedhi line mein jitna chahe chalta hai, jab tak rukaavat na ho.")
            ChessPiece.QUEEN -> l("A queen slides any distance straight or diagonally until blocked.", "वज़ीर सीधा या तिरछा जितना चाहे चलता है, जब तक रुकावट न हो।", "Wazir seedha ya tirchha jitna chahe chalta hai, jab tak rukaavat na ho.")
            else -> l("A king steps one square in any direction onto a square that is not attacked.", "राजा किसी भी दिशा में एक खाना चलता है, पर हमले वाले खाने पर नहीं।", "Raja kisi bhi disha mein ek khana chalta hai, par attacked khane par nahi.")
        }
    }
}

private val you = GamePlayer("you", "You")
private val jarvisPlayer = GamePlayer("jarvis", "JARVIS", PlayerKind.JARVIS)
private val duo = listOf(you, jarvisPlayer)

/** The drill curriculum. Every position is an ordinary engine state; nothing here is a scripted animation. */
object CoachDrills {
    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)

    private fun <S> opponentCannotWinNext(engine: MindFreshGameEngine<S, *>, after: S, opponentId: String): Boolean {
        @Suppress("UNCHECKED_CAST") val e = engine as MindFreshGameEngine<S, Any?>
        return e.legalMoves(after).none { m ->
            e.applyMove(after, opponentId, m).let { it.accepted && e.status(it.newState).let { st -> st is GameStatus.Won && st.playerId == opponentId } }
        }
    }

    fun ticTacToe(): List<CoachDrill<TicTacToeState, TicTacToeMove>> = listOf(
        CoachDrill("ttt_win", 1,
            l("Win in one move", "एक चाल में जीतिए", "Ek chaal mein jeetiye"),
            l("You are X. Complete three in a row.", "आप X हैं। लगातार तीन पूरे कीजिए।", "Aap X hain. Lagaatar teen poore kijiye."),
            "you", { TicTacToeState(duo, listOf("X", "X", null, "O", "O", null, null, null, null)) },
            { _, _, after -> after.status == GameStatus.Won("you") }),
        CoachDrill("ttt_block", 2,
            l("Block the threat", "ख़तरा रोकिए", "Khatra rokiye"),
            l("O threatens to win. Stop it.", "O जीतने वाला है। उसे रोकिए।", "O jeetne wala hai. Use rokiye."),
            "you", { TicTacToeState(duo, listOf("O", "O", null, null, "X", null, null, null, "X")) },
            { _, _, after -> opponentCannotWinNext(TicTacToeEngine, after, "jarvis") })
    )

    fun connectFour(): List<CoachDrill<ConnectFourState, ConnectFourMove>> {
        fun board(vararg cells: Pair<Int, Int>) = MutableList(42) { 0 }.also { c -> cells.forEach { (i, v) -> c[i] = v } }
        return listOf(
            CoachDrill("c4_win", 1,
                l("Connect four", "चार जोड़िए", "Chaar jodiye"),
                l("Three of yours are in a row. Finish the four.", "आपकी तीन गोटियाँ एक पंक्ति में हैं। चार पूरे कीजिए।", "Aapki teen goti ek row mein hain. Chaar poore kijiye."),
                "you", { ConnectFourState(duo, board(35 to 1, 36 to 1, 37 to 1, 39 to 2, 40 to 2, 28 to 2)) },
                { _, _, after -> after.status == GameStatus.Won("you") }),
            CoachDrill("c4_block", 2,
                l("Block the four", "चार रोकिए", "Chaar rokiye"),
                l("JARVIS has three in a row. Block the open end.", "JARVIS की तीन गोटियाँ एक पंक्ति में हैं। खुला सिरा रोकिए।", "JARVIS ki teen goti ek row mein hain. Khula sira rokiye."),
                "you", { ConnectFourState(duo, board(35 to 2, 36 to 2, 37 to 2, 39 to 1, 40 to 1, 32 to 1)) },
                { _, _, after -> opponentCannotWinNext(ConnectFourEngine, after, "jarvis") })
        )
    }

    fun chess(): List<CoachDrill<ChessState, ChessMove>> {
        fun fen(f: String) = { ChessEngine.fromFen(duo, f) }
        return listOf(
            CoachDrill("chess_escape", 1,
                l("Escape check", "शह से बचिए", "Check se bachiye"),
                l("Your king is attacked by a rook. Move it to safety.", "आपके राजा पर हाथी का हमला है। उसे सुरक्षित जगह ले जाइए।", "Aapke raja par haathi ka attack hai. Use safe jagah le jaiye."),
                "you", fen("4k3/8/8/8/8/8/8/r3K3 w - - 0 1"),
                { before, move, _ -> before.cells[move.from] == ChessPiece.KING }),
            CoachDrill("chess_capture", 2,
                l("Win a free queen", "मुफ़्त वज़ीर जीतिए", "Muft wazir jeetiye"),
                l("Capture the unprotected queen.", "बिना सुरक्षा वाले वज़ीर को पकड़िए।", "Bina suraksha wale wazir ko pakadiye."),
                "you", fen("4k3/8/8/3q4/8/8/8/3QK3 w - - 0 1"),
                { before, move, _ -> before.cells[move.to] == -ChessPiece.QUEEN }),
            CoachDrill("chess_mate", 3,
                l("Checkmate in one", "एक चाल में मात", "Ek chaal mein maat"),
                l("Find the move that checkmates the king.", "राजा को मात देने वाली चाल खोजिए।", "Raja ko maat dene wali chaal khojiye."),
                "you", fen("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1"),
                { _, _, after -> after.status == GameStatus.Won("you") }),
            CoachDrill("chess_castle", 4,
                l("Castle king side", "राजा की ओर रोक-चाल", "Raja ki taraf castling"),
                l("Castle to tuck your king away and activate the rook.", "राजा को सुरक्षित करने और हाथी को सक्रिय करने के लिए रोक-चाल कीजिए।", "Raja ko safe karne aur haathi ko active karne ke liye castling kijiye."),
                "you", fen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"),
                { before, move, _ -> before.cells[move.from] == ChessPiece.KING && kotlin.math.abs(move.to - move.from) == 2 }),
            CoachDrill("chess_promote", 5,
                l("Promote the pawn", "प्यादे को पदोन्नत कीजिए", "Pyade ko promote kijiye"),
                l("Push the pawn to the last rank and choose a piece.", "प्यादे को आखिरी पंक्ति तक ले जाइए और मोहरा चुनिए।", "Pyade ko aakhri rank tak le jaiye aur mohra chuniye."),
                "you", fen("8/P6k/8/8/8/8/8/K7 w - - 0 1"),
                { _, move, _ -> move.promotion != 0 }),
            CoachDrill("chess_enpassant", 6,
                l("En passant", "एन पासां", "En passant"),
                l("Black's pawn just jumped two squares. Capture it en passant.", "काले प्यादे ने अभी दो खाने छलांग लगाई। उसे एन पासां से पकड़िए।", "Kaale pyade ne abhi do khane chhalaang lagayi. Use en passant se pakadiye."),
                "you", fen("k7/8/8/3pP3/8/8/8/K7 w - d6 0 1"),
                { before, move, _ -> before.cells[move.from] == ChessPiece.PAWN && move.to == before.enPassantSquare })
        )
    }

    fun checkers(): List<CoachDrill<CheckersState, CheckersMove>> {
        fun board(vararg p: Pair<Int, Int>) = { CheckersState(duo, MutableList(64) { 0 }.also { c -> p.forEach { (i, v) -> c[i] = v } }) }
        return listOf(
            CoachDrill("ck_capture", 1,
                l("Captures are mandatory", "पकड़ना अनिवार्य है", "Pakadna zaroori hai"),
                l("A capture is available. In checkers you must take it.", "एक पकड़ उपलब्ध है। चेकर्स में उसे लेना ही पड़ता है।", "Ek pakad available hai. Checkers mein use lena hi padta hai."),
                "you", board(42 to 1, 35 to 3, 49 to 1),
                { _, move, _ -> CheckersEngine.capturedSquares(move).isNotEmpty() }),
            CoachDrill("ck_multi", 2,
                l("Double jump", "दोहरी छलांग", "Double jump"),
                l("Keep jumping until no capture is left.", "जब तक पकड़ बची रहे, छलांग लगाते रहिए।", "Jab tak pakad bachi rahe, jump lagate rahiye."),
                "you", board(56 to 1, 49 to 3, 35 to 3),
                { _, move, _ -> CheckersEngine.capturedSquares(move).size >= 2 }),
            CoachDrill("ck_king", 3,
                l("Make a king", "राजा बनाइए", "King banaiye"),
                l("Move your man to the far row to crown it.", "अपने मोहरे को आखिरी पंक्ति तक ले जाकर राजा बनाइए।", "Apne mohre ko aakhri row tak le jaakar king banaiye."),
                "you", board(10 to 1, 62 to 4),
                { _, move, _ -> move.to / 8 == 0 })
        )
    }

    fun reversi(): List<CoachDrill<ReversiState, ReversiMove>> = listOf(
        CoachDrill("rv_flip", 1,
            l("Your first outflank", "आपका पहला घेराव", "Aapka pehla gherav"),
            l("Place a disc so that it traps opposing discs in a line.", "ऐसी जगह गोटी रखिए कि विरोधी गोटियाँ एक रेखा में घिर जाएँ।", "Aisi jagah goti rakhiye ki samne wali goti ek line mein ghir jaayein."),
            "you", { ReversiEngine.newGame(duo) },
            { before, _, after -> after.count(1) > before.count(1) + 1 }),
        CoachDrill("rv_corner", 2,
            l("Take the corner", "कोना लीजिए", "Corner lijiye"),
            l("Corners can never be flipped. Grab one.", "कोने कभी नहीं पलटते। एक ले लीजिए।", "Corners kabhi nahi palatte. Ek le lijiye."),
            "you", { ReversiState(duo, MutableList(64) { 0 }.also { c -> c[1] = 2; c[2] = 1; c[10] = 2; c[19] = 1; c[40] = 2; c[41] = 1 }) },
            { _, move, _ -> move.cell in intArrayOf(0, 7, 56, 63) })
    )

    fun dotsAndBoxes(): List<CoachDrill<DotsAndBoxesState, DotsAndBoxesMove>> {
        fun start(sides: (DotsAndBoxesState) -> Set<Int>) = {
            val s = DotsAndBoxesEngine.newGame(duo, 2, 2)
            s.copy(drawnEdges = sides(s))
        }
        return listOf(
            CoachDrill("db_box", 1,
                l("Close a box", "डिब्बा बंद कीजिए", "Box band kijiye"),
                l("One box has three sides. Draw the fourth to score and go again.", "एक डिब्बे की तीन भुजाएँ हैं। चौथी खींचकर अंक पाइए और फिर खेलिए।", "Ek box ki teen sides hain. Chauthi kheench kar point paiye aur phir khelein."),
                "you", start { s -> DotsAndBoxesEngine.boxEdges(s, 0, 0).take(3).toSet() },
                { before, _, after -> after.boxOwners.indices.any { before.boxOwners[it] == -1 && after.boxOwners[it] != -1 } }),
            CoachDrill("db_safe", 2,
                l("Do not give a box away", "डिब्बा मुफ़्त मत दीजिए", "Box muft mat dijiye"),
                l("Draw a line that does not leave any box with three sides.", "ऐसी रेखा खींचिए जिससे किसी डिब्बे की तीन भुजाएँ पूरी न हों।", "Aisi line kheenchiye jisse kisi box ki teen sides poori na hon."),
                "you", start { s -> DotsAndBoxesEngine.boxEdges(s, 0, 0).take(2).toSet() },
                { _, _, after -> after.boxOwners.indices.none { after.boxOwners[it] == -1 && DotsAndBoxesEngine.sidesDrawn(after, it) == 3 } })
        )
    }

    fun memoryMatch(): List<CoachDrill<MemoryMatchState, MemoryMatchMove>> = listOf(
        CoachDrill("mm_remember", 1,
            l("Use what you remember", "जो याद है उसका इस्तेमाल कीजिए", "Jo yaad hai uska istemaal kijiye"),
            l("You flipped card 1 and already saw its twin earlier. Find the match.", "आपने पत्ता 1 पलटा है और उसका जोड़ीदार पहले देखा था। मेल ढूँढिए।", "Aapne patta 1 palta hai aur uska jodidar pehle dekha tha. Match dhoondhiye."),
            "you", { MemoryMatchState(duo, faces = listOf(0, 1, 2, 0, 1, 2), firstPick = 0, seenUnmatched = setOf(0, 1, 3)) },
            { _, _, after -> after.matched.size == 2 })
    )

    fun ludo(): List<CoachDrill<LudoState, LudoMove>> {
        fun state(mine: List<Int>, theirs: List<Int>, dice: Int) =
            { LudoState(duo, tokens = listOf(mine, theirs), dice = dice, rng = 3L) }
        return listOf(
            CoachDrill("ld_release", 1,
                l("A six releases a token", "छह से गोटी बाहर आती है", "Chhe se goti bahar aati hai"),
                l("You rolled a six. Bring a token out of base.", "आपका छह आया है। एक गोटी बेस से बाहर लाइए।", "Aapka chhe aaya hai. Ek goti base se bahar laiye."),
                "you", state(listOf(-1, -1, -1, -1), listOf(-1, -1, -1, -1), 6),
                { _, _, after -> after.tokens[0].any { it == 0 } }),
            CoachDrill("ld_capture", 2,
                l("Send a rival home", "प्रतिद्वंदी को घर भेजिए", "Pratidwandi ko ghar bhejiye"),
                l("One move lands exactly on an unsafe rival token. Capture it.", "एक चाल ठीक असुरक्षित विरोधी गोटी पर पहुँचती है। उसे पकड़िए।", "Ek chaal theek unsafe virodhi goti par pahunchti hai. Use pakadiye."),
                "you", state(listOf(27, 3, -1, -1), listOf(5, -1, -1, -1), 4),
                { _, _, after -> (after.lastEvent as? LudoEvent.Moved)?.captured?.let { it > 0 } == true }),
            CoachDrill("ld_home", 3,
                l("Exact roll to finish", "घर पहुँचने के लिए सटीक पासा", "Ghar pahunchne ke liye exact dice"),
                l("Only an exact roll reaches home. Use it.", "घर केवल सटीक अंक से पहुँचा जाता है। उसका उपयोग कीजिए।", "Ghar sirf exact number se pahuncha jaata hai. Uska upyog kijiye."),
                "you", state(listOf(54, 20, -1, -1), listOf(-1, -1, -1, -1), 2),
                { _, _, after -> (after.lastEvent as? LudoEvent.Moved)?.reachedHome == true })
        )
    }
}
