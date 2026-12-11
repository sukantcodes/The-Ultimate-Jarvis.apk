package com.jarvis.assistant.mindfresh.play

import kotlin.math.abs
import kotlin.math.max

/** Rules-exact explanations of chess positions. Every statement is derived from the engine's own move generator. */
internal object ChessTutor {
    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)

    fun pieceName(piece: Int): L3 = when (abs(piece)) {
        ChessPiece.PAWN -> l("pawn", "प्यादा", "pyada")
        ChessPiece.KNIGHT -> l("knight", "घोड़ा", "ghoda")
        ChessPiece.BISHOP -> l("bishop", "ऊँट", "oont")
        ChessPiece.ROOK -> l("rook", "हाथी", "haathi")
        ChessPiece.QUEEN -> l("queen", "वज़ीर", "queen")
        else -> l("king", "राजा", "raja")
    }

    fun pieceRule(piece: Int): L3 = when (abs(piece)) {
        ChessPiece.PAWN -> l(
            "A pawn moves one square straight forward, or two squares from its starting row if both squares are empty. It never moves backwards and it captures one square diagonally forward. On reaching the last row it promotes.",
            "प्यादा सीधा एक खाना आगे चलता है, या अपनी शुरुआती कतार से दो खाने अगर दोनों खाली हों। वह कभी पीछे नहीं चलता और तिरछा एक खाना आगे काटता है। आख़िरी कतार पर पहुँचे तो प्रमोट होता है।",
            "Pyada seedha ek khaana aage chalta hai, ya apni shuruaati row se do khaane agar dono khaali hon. Woh kabhi peeche nahi chalta aur tirchha ek khaana aage kaat'ta hai. Aakhri row pe pahunche toh promote hota hai."
        )
        ChessPiece.KNIGHT -> l(
            "A knight moves in an L: two squares in one direction and one square sideways. It is the only piece that can jump over other pieces.",
            "घोड़ा L आकार में चलता है: एक दिशा में दो खाने और बगल में एक खाना। वही अकेला मोहरा है जो दूसरे मोहरों के ऊपर से कूद सकता है।",
            "Ghoda L shape mein chalta hai: ek direction mein do khaane aur side mein ek khaana. Wahi akela mohra hai jo doosre mohron ke upar se kood sakta hai."
        )
        ChessPiece.BISHOP -> l(
            "A bishop moves any number of empty squares diagonally, so it always stays on the same colour of square. It cannot jump over pieces.",
            "ऊँट तिरछा जितने चाहे खाली खाने चलता है, इसलिए वह हमेशा एक ही रंग के खानों पर रहता है। वह मोहरों के ऊपर से कूद नहीं सकता।",
            "Oont tirchha jitne chahe khaali khaane chalta hai, isliye woh hamesha ek hi rang ke khaanon pe rehta hai. Woh mohron ke upar se kood nahi sakta."
        )
        ChessPiece.ROOK -> l(
            "A rook moves any number of empty squares in a straight line, along a row or a column. It cannot jump over pieces. It also takes part in castling.",
            "हाथी सीधी रेखा में, कतार या कॉलम पर, जितने चाहे खाली खाने चलता है। वह मोहरों के ऊपर से कूद नहीं सकता। कैसलिंग में भी वही भाग लेता है।",
            "Haathi seedhi line mein, row ya column pe, jitne chahe khaali khaane chalta hai. Woh mohron ke upar se kood nahi sakta. Castling mein bhi wahi hissa leta hai."
        )
        ChessPiece.QUEEN -> l(
            "The queen is the strongest piece: she moves any number of empty squares in a straight line or diagonally, like a rook and a bishop combined.",
            "वज़ीर सबसे ताक़तवर मोहरा है: वह सीधी रेखा या तिरछा जितने चाहे खाली खाने चलता है, यानी हाथी और ऊँट दोनों की चाल।",
            "Queen sabse taqatwar mohra hai: woh seedhi line ya tirchha jitne chahe khaali khaane chalti hai, yaani haathi aur oont dono ki chaal."
        )
        else -> l(
            "The king moves one square in any direction, but never onto a square that an enemy piece attacks. Protect it: if it is trapped in check, you lose. It can also castle.",
            "राजा किसी भी दिशा में एक खाना चलता है, पर कभी ऐसे खाने पर नहीं जहाँ दुश्मन का हमला हो। उसे बचाइए: शह में फँस गया तो हार। वह कैसलिंग भी कर सकता है।",
            "Raja kisi bhi direction mein ek khaana chalta hai, par kabhi aise khaane pe nahi jahan dushman ka attack ho. Use bacha: check mein phans gaya toh haar. Woh castling bhi kar sakta hai."
        )
    }

    private fun value(piece: Int): Int = when (abs(piece)) { ChessPiece.PAWN -> 1; ChessPiece.KNIGHT, ChessPiece.BISHOP -> 3; ChessPiece.ROOK -> 5; ChessPiece.QUEEN -> 9; else -> 0 }
    private fun sq(i: Int) = ChessEngine.squareName(i)

    /** A position where [white] is the side to move, for analysing either side's pieces whoever's turn it is. */
    private fun posFor(state: ChessState, white: Boolean): ChessPos {
        val base = ChessPos.from(state)
        return if (base.white == white) base else ChessPos(base.b, white, base.castle, -1, base.half, base.full)
    }

    fun explainMove(state: ChessState, from: Int, to: Int, lang: MindFreshLanguage): TutorAnswer {
        val base = ChessPos.from(state)
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        fun pn(p: Int) = pieceName(p).get(lang)
        fun say(text: String, move: Any? = null) = TutorAnswer(text, Emotion.CALM, move)

        val piece = base.b[from]
        if (piece == 0) return say(f("There is no piece on {0}, so there is nothing to move from there.", "{0} पर कोई मोहरा नहीं है, इसलिए वहाँ से कुछ चल नहीं सकता।", "{0} pe koi mohra nahi hai, isliye wahan se kuch chal nahi sakta.", sq(from)))
        val white = piece > 0
        val pos = posFor(state, white)
        val type = abs(piece)
        val me = pn(piece)
        val target = pos.b[to]
        val sideNote = if (white != base.white) " " + f("(It is the other side's turn right now, but this is how it works.)", "(अभी दूसरे पक्ष की बारी है, पर नियम यही हैं।)", "(Abhi doosre side ki baari hai, par rule yahi hai.)") else ""

        if (from == to) return say(f("A piece has to actually move to a different square.", "मोहरे को किसी दूसरे खाने पर जाना होता है।", "Mohre ko kisi doosre khaane pe jaana padta hai."))
        val castleTry = abs(piece) == ChessPiece.KING && from == (if (white) 60 else 4) && abs(to - from) == 2 && pos.legalMoves().none { it.from == from && it.to == to }
        if (castleTry) return say(castlingReason(pos, from, to, white, lang))
        if (target != 0 && (target > 0) == white) return say(f("Your own {0} is standing on {1}. You cannot capture your own piece, and you cannot land on it.", "{1} पर आपका अपना {0} खड़ा है। अपने ही मोहरे को काट नहीं सकते और उस पर उतर भी नहीं सकते।", "{1} pe tera apna {0} khada hai. Apne hi mohre ko kaat nahi sakta aur us pe utar bhi nahi sakta.", pn(target), sq(to)))

        val legal = pos.legalMoves().filter { it.from == from && it.to == to }
        if (legal.isNotEmpty()) return legalAnswer(pos, legal.firstOrNull { it.promotion == ChessPiece.QUEEN } ?: legal.first(), piece, lang, sideNote)

        val pseudo = pos.pseudoMoves().filter { it.from == from && it.to == to }
        if (pseudo.isNotEmpty()) return kingSafety(pos, pseudo.first(), piece, white, lang)

        val r0 = from / 8; val c0 = from % 8; val r1 = to / 8; val c1 = to % 8
        val dr = r1 - r0; val dc = c1 - c0; val adr = abs(dr); val adc = abs(dc)
        val pattern = f("A {0} cannot go from {1} to {2}. ", "{0} {1} से {2} नहीं जा सकता। ", "{0} {1} se {2} nahi ja sakta. ", me, sq(from), sq(to)) + pieceRule(piece).get(lang)
        val geometric = when (type) {
            ChessPiece.KNIGHT -> (adr == 1 && adc == 2) || (adr == 2 && adc == 1)
            ChessPiece.BISHOP -> adr == adc
            ChessPiece.ROOK -> dr == 0 || dc == 0
            ChessPiece.QUEEN -> adr == adc || dr == 0 || dc == 0
            ChessPiece.KING -> max(adr, adc) == 1 || (dr == 0 && adc == 2 && from == (if (white) 60 else 4))
            else -> true
        }
        if (!geometric) return say(pattern)

        when (type) {
            ChessPiece.BISHOP, ChessPiece.ROOK, ChessPiece.QUEEN -> {
                val sr = Integer.signum(dr); val sc = Integer.signum(dc)
                var r = r0 + sr; var c = c0 + sc
                while (r != r1 || c != c1) {
                    val at = pos.b[r * 8 + c]
                    if (at != 0) return say(f("The {0} on {1} is in the way. Only a knight can jump over pieces, so the {2} cannot pass it.", "{1} पर {0} रास्ते में है। सिर्फ़ घोड़ा कूद सकता है, इसलिए {2} उसके पार नहीं जा सकता।", "{1} pe {0} raaste mein hai. Sirf ghoda kood sakta hai, isliye {2} uske paar nahi ja sakta.", pn(at), sq(r * 8 + c), me))
                    r += sr; c += sc
                }
            }
            ChessPiece.KING -> if (adc == 2) return say(castlingReason(pos, from, to, white, lang))
            ChessPiece.PAWN -> return say(pawnReason(pos, from, to, white, lang))
        }
        return say(f("That move is not legal here.", "यहाँ यह चाल वैध नहीं है।", "Yahan yeh chaal legal nahi hai."))
    }

    private fun legalAnswer(pos: ChessPos, move: ChessMove, piece: Int, lang: MindFreshLanguage, sideNote: String): TutorAnswer {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        fun pn(p: Int) = pieceName(p).get(lang)
        val white = piece > 0
        val type = abs(piece)
        val captured = pos.b[move.to]
        val enPassant = type == ChessPiece.PAWN && move.to == pos.ep && captured == 0 && move.from % 8 != move.to % 8
        val castle = type == ChessPiece.KING && abs(move.to - move.from) == 2
        val promo = type == ChessPiece.PAWN && (move.to / 8 == (if (white) 0 else 7))
        val head = when {
            castle -> {
                val rookTo = if (move.to > move.from) move.from + 1 else move.from - 1
                f("Yes, that is castling: the king goes to {0} and the rook jumps over to {1}.", "हाँ, यह कैसलिंग है: राजा {0} पर जाएगा और हाथी कूदकर {1} पर आएगा।", "Haan, yeh castling hai: raja {0} pe jayega aur haathi kood kar {1} pe aayega.", sq(move.to), sq(rookTo))
            }
            enPassant -> f("Yes, that is en passant: your pawn captures the enemy pawn that just moved two squares past it.", "हाँ, यह एन पासाँ है: आपका प्यादा उस दुश्मन प्यादे को काटता है जो अभी दो खाने चलकर बगल से गुज़रा।", "Haan, yeh en passant hai: tera pyada us dushman pyade ko kaat'ta hai jo abhi do khaane chal kar bagal se guzra.")
            promo && captured != 0 -> f("Yes, your pawn captures the {0} on {1} and promotes: it becomes a queen, rook, bishop or knight.", "हाँ, आपका प्यादा {1} पर {0} को काटकर प्रमोट होता है: वह वज़ीर, हाथी, ऊँट या घोड़ा बन सकता है।", "Haan, tera pyada {1} pe {0} ko kaat kar promote hota hai: woh queen, haathi, oont ya ghoda ban sakta hai.", pn(captured), sq(move.to))
            promo -> f("Yes, your pawn reaches the last row on {0} and promotes: it becomes a queen, rook, bishop or knight.", "हाँ, आपका प्यादा {0} पर आख़िरी कतार में पहुँचकर प्रमोट होता है: वह वज़ीर, हाथी, ऊँट या घोड़ा बन सकता है।", "Haan, tera pyada {0} pe aakhri row mein pahunch kar promote hota hai: woh queen, haathi, oont ya ghoda ban sakta hai.", sq(move.to))
            captured != 0 -> f("Yes, your {0} can capture the {1} on {2}.", "हाँ, आपका {0} {2} पर {1} को काट सकता है।", "Haan, tera {0} {2} pe {1} ko kaat sakta hai.", pn(piece), pn(captured), sq(move.to))
            else -> f("Yes, your {0} can go from {1} to {2}.", "हाँ, आपका {0} {1} से {2} जा सकता है।", "Haan, tera {0} {1} se {2} ja sakta hai.", pn(piece), sq(move.from), sq(move.to))
        }
        val after = pos.make(move)
        val check = after.inCheck()
        val replies = after.legalMoves()
        val tail = when {
            check && replies.isEmpty() -> " " + f("And it is checkmate, you win!", "और यह शह-मात है, आप जीत गए!", "Aur yeh checkmate hai, tu jeet gaya!")
            check -> " " + f("It also gives check.", "इससे शह भी लगती है।", "Isse check bhi lagta hai.")
            replies.isEmpty() -> " " + f("Careful: after this the opponent has no legal move and is not in check, which is stalemate, a draw.", "सावधान: इसके बाद विरोधी के पास कोई वैध चाल नहीं बचेगी और वह शह में भी नहीं है, यानी स्टेलमेट, बराबरी।", "Savdhaan: iske baad opponent ke paas koi legal chaal nahi bachegi aur woh check mein bhi nahi hai, yaani stalemate, draw.")
            castle -> ""
            else -> safetyNote(after, move, piece, lang)
        }
        return TutorAnswer(head + tail + sideNote, Emotion.CALM, move)
    }

    private fun safetyNote(after: ChessPos, move: ChessMove, piece: Int, lang: MindFreshLanguage): String {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        val takers = after.legalMoves().filter { it.to == move.to }
        if (takers.isEmpty()) return ""
        val cheapest = takers.minByOrNull { value(after.b[it.from]) } ?: return ""
        val takerPiece = after.b[cheapest.from]
        val defended = after.make(cheapest).legalMoves().any { it.to == move.to }
        val taker = pieceName(takerPiece).get(lang)
        return when {
            !defended -> " " + f("Warning: the {0} on {1} could capture it and you could not take back, so you would just lose it.", "चेतावनी: {1} का {0} उसे काट सकता है और आप वापस नहीं काट पाएँगे, यानी वह मोहरा मुफ़्त में चला जाएगा।", "Warning: {1} ka {0} use kaat sakta hai aur tu wapas nahi kaat paayega, yaani woh mohra free mein chala jayega.", taker, sq(cheapest.from))
            value(piece) > value(takerPiece) -> " " + f("The {0} on {1} could capture it. You could take back, but you would lose the more valuable piece in that trade.", "{1} का {0} उसे काट सकता है। आप वापस काट सकते हैं, पर इस अदला-बदली में कीमती मोहरा आपका जाएगा।", "{1} ka {0} use kaat sakta hai. Tu wapas kaat sakta hai, par is exchange mein keemti mohra tera jayega.", taker, sq(cheapest.from))
            else -> " " + f("It can be captured by the {0} on {1}, but you could take back, so it is not a free loss.", "{1} का {0} उसे काट सकता है, पर आप वापस काट सकते हैं, इसलिए यह मुफ़्त का नुक़सान नहीं।", "{1} ka {0} use kaat sakta hai, par tu wapas kaat sakta hai, isliye free ka nuksaan nahi.", taker, sq(cheapest.from))
        }
    }

    private fun kingSafety(pos: ChessPos, move: ChessMove, piece: Int, white: Boolean, lang: MindFreshLanguage): TutorAnswer {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        fun pn(p: Int) = pieceName(p).get(lang)
        val after = pos.make(move)
        val myKing = after.kingSquare(white)
        val attacker = if (myKing >= 0) after.pseudoMoves().firstOrNull { it.to == myKing }?.from else null
        val attackerText = attacker?.let { pn(after.b[it]) to sq(it) }
        val text = when {
            abs(piece) == ChessPiece.KING && attackerText != null -> f("You cannot move the king to {0}: the {1} on {2} attacks that square. A king can never step into check.", "राजा को {0} पर नहीं ले जा सकते: {2} का {1} उस खाने पर हमला कर रहा है। राजा कभी शह में नहीं जा सकता।", "Raja ko {0} pe nahi le ja sakte: {2} ka {1} us khaane pe attack kar raha hai. Raja kabhi check mein nahi ja sakta.", sq(move.to), attackerText.first, attackerText.second)
            pos.inCheck(white) -> {
                val opp = ChessPos(pos.b, !white, 0, -1, 0, 1)
                val k = pos.kingSquare(white)
                val checker = opp.pseudoMoves().firstOrNull { it.to == k }?.from
                val who = checker?.let { f("the {0} on {1}", "{1} का {0}", "{1} ka {0}", pn(pos.b[it]), sq(it)) } ?: f("an enemy piece", "दुश्मन का मोहरा", "dushman ka mohra")
                f("Your king is in check from {0}. You must remove the check first: capture the attacker, block its line, or move the king. This move does none of those.", "आपका राजा {0} से शह में है। पहले शह हटानी होगी: हमलावर को काटिए, उसकी रेखा रोकिए या राजा को हटाइए। यह चाल इनमें से कुछ नहीं करती।", "Tera raja {0} se check mein hai. Pehle check hatana padega: attacker ko kaato, uski line roko ya raja ko hatao. Yeh chaal inme se kuch nahi karti.", who)
            }
            attackerText != null -> f("Your {0} on {1} is pinned. It is shielding your king from the {2} on {3}, so if it moved your king would be in check, and that is never allowed.", "{1} पर आपका {0} पिन है। वह आपके राजा को {3} के {2} से बचा रहा है, इसलिए चला तो राजा शह में आ जाएगा, और यह कभी वैध नहीं।", "{1} pe tera {0} pinned hai. Woh tere raja ko {3} ke {2} se bacha raha hai, isliye chala toh raja check mein aa jayega, aur yeh kabhi legal nahi.", pn(piece), sq(move.from), attackerText.first, attackerText.second)
            else -> f("That move would leave your king in check, so it is not allowed.", "इस चाल से आपका राजा शह में रह जाएगा, इसलिए यह मना है।", "Is chaal se tera raja check mein reh jayega, isliye yeh mana hai.")
        }
        return TutorAnswer(text, Emotion.CALM)
    }

    private fun castlingReason(pos: ChessPos, from: Int, to: Int, white: Boolean, lang: MindFreshLanguage): String {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        val kingSide = to > from
        val bit = if (white) (if (kingSide) 1 else 2) else (if (kingSide) 4 else 8)
        val rookSq = if (kingSide) from + 3 else from - 4
        val rook = if (white) ChessPiece.ROOK else -ChessPiece.ROOK
        if (pos.castle and bit == 0 || pos.b[rookSq] != rook) return f("You cannot castle that way any more: the king or that rook has already moved (or the rook was captured).", "अब इस तरफ़ कैसलिंग नहीं हो सकती: राजा या वह हाथी पहले चल चुका है (या हाथी कट चुका है)।", "Ab is taraf castling nahi ho sakti: raja ya woh haathi pehle chal chuka hai (ya haathi kat chuka hai).")
        val between = if (kingSide) listOf(from + 1, from + 2) else listOf(from - 1, from - 2, from - 3)
        between.firstOrNull { pos.b[it] != 0 }?.let { return f("The {0} on {1} is between your king and the rook. Castling needs every square between them to be empty.", "{1} पर {0} राजा और हाथी के बीच है। कैसलिंग के लिए बीच के सारे खाने खाली होने चाहिए।", "{1} pe {0} raja aur haathi ke beech hai. Castling ke liye beech ke saare khaane khaali hone chahiye.", pieceName(pos.b[it]).get(lang), sq(it)) }
        if (pos.isAttacked(from, !white)) return f("You cannot castle while your king is in check.", "शह में रहते हुए कैसलिंग नहीं कर सकते।", "Check mein rehte hue castling nahi kar sakte.")
        val crossed = if (kingSide) listOf(from + 1, from + 2) else listOf(from - 1, from - 2)
        crossed.firstOrNull { pos.isAttacked(it, !white) }?.let { return f("The king cannot castle through or onto {0}, because an enemy piece attacks that square.", "राजा {0} से गुज़रकर या वहाँ उतरकर कैसलिंग नहीं कर सकता, क्योंकि उस खाने पर दुश्मन का हमला है।", "Raja {0} se guzar kar ya wahan utar kar castling nahi kar sakta, kyunki us khaane pe dushman ka attack hai.", sq(it)) }
        return f("Castling is not possible right now.", "अभी कैसलिंग संभव नहीं है।", "Abhi castling possible nahi hai.")
    }

    private fun pawnReason(pos: ChessPos, from: Int, to: Int, white: Boolean, lang: MindFreshLanguage): String {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        val dir = if (white) -1 else 1
        val startRow = if (white) 6 else 1
        val dr = to / 8 - from / 8; val dc = to % 8 - from % 8
        if (dc == 0) {
            if (dr == dir) return f("A pawn cannot capture straight ahead: the {0} on {1} blocks it. Pawns only capture diagonally.", "प्यादा सीधा आगे नहीं काट सकता: {1} पर {0} उसका रास्ता रोक रहा है। प्यादा सिर्फ़ तिरछा काटता है।", "Pyada seedha aage nahi kaat sakta: {1} pe {0} uska raasta rok raha hai. Pyada sirf tirchha kaat'ta hai.", pieceName(pos.b[to]).get(lang), sq(to))
            if (dr == 2 * dir) {
                if (from / 8 != startRow) return f("A pawn can move two squares only on its very first move, from its starting row.", "प्यादा दो खाने सिर्फ़ अपनी पहली चाल में, शुरुआती कतार से चल सकता है।", "Pyada do khaane sirf apni pehli chaal mein, shuruaati row se chal sakta hai.")
                val mid = from + dir * 8
                val blocker = if (pos.b[mid] != 0) mid else to
                return f("The {0} on {1} is in the way. A pawn cannot jump, and both squares ahead must be empty for a two-square move.", "{1} पर {0} रास्ते में है। प्यादा कूद नहीं सकता, और दो खाने चलने के लिए दोनों खाने खाली होने चाहिए।", "{1} pe {0} raaste mein hai. Pyada kood nahi sakta, aur do khaane chalne ke liye dono khaane khaali hone chahiye.", pieceName(pos.b[blocker]).get(lang), sq(blocker))
            }
            return if (dr * dir < 0) f("Pawns never move backwards.", "प्यादा कभी पीछे नहीं चलता।", "Pyada kabhi peeche nahi chalta.")
            else f("A pawn moves one square forward, or two on its first move. That is too far.", "प्यादा एक खाना आगे चलता है, या पहली चाल में दो। यह बहुत दूर है।", "Pyada ek khaana aage chalta hai, ya pehli chaal mein do. Yeh bahut door hai.")
        }
        if (abs(dc) == 1 && dr == dir) return f("A pawn captures diagonally only when an enemy piece stands there (or by en passant). {0} is empty, so the pawn cannot go there.", "प्यादा तिरछा तभी जाता है जब वहाँ दुश्मन का मोहरा हो (या एन पासाँ)। {0} खाली है, इसलिए प्यादा वहाँ नहीं जा सकता।", "Pyada tirchha tabhi jaata hai jab wahan dushman ka mohra ho (ya en passant). {0} khaali hai, isliye pyada wahan nahi ja sakta.", sq(to))
        return f("A pawn goes straight forward and captures one square diagonally forward. {0} to {1} is neither.", "प्यादा सीधा आगे चलता है और तिरछा एक खाना आगे काटता है। {0} से {1} इनमें से कुछ नहीं।", "Pyada seedha aage chalta hai aur tirchha ek khaana aage kaat'ta hai. {0} se {1} inme se kuch nahi.", sq(from), sq(to))
    }

    fun describeSquare(state: ChessState, square: Int, lang: MindFreshLanguage): TutorAnswer {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        val base = ChessPos.from(state)
        val piece = base.b[square]
        if (piece == 0) return TutorAnswer(f("{0} is an empty square.", "{0} खाली खाना है।", "{0} khaali khaana hai.", sq(square)), Emotion.CALM)
        val pos = posFor(state, piece > 0)
        val dests = pos.legalMoves().filter { it.from == square }.map { sq(it.to) }.distinct()
        val name = pieceName(piece).get(lang)
        return if (dests.isEmpty()) TutorAnswer(f("The {0} on {1} has no legal move right now (it may be blocked or pinned).", "{1} के {0} के पास अभी कोई वैध चाल नहीं (वह रुका या पिन हो सकता है)।", "{1} ke {0} ke paas abhi koi legal chaal nahi (woh blocked ya pinned ho sakta hai).", name, sq(square)), Emotion.CALM)
        else TutorAnswer(f("The {0} on {1} can legally go to: {2}.", "{1} का {0} इन खानों पर जा सकता है: {2}।", "{1} ka {0} in khaanon pe ja sakta hai: {2}.", name, sq(square), dests.joinToString(", ")), Emotion.CALM)
    }

    fun threats(state: ChessState, humanWhite: Boolean, lang: MindFreshLanguage): String {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        val base = ChessPos.from(state)
        val opp = if (base.white != humanWhite) base else ChessPos(base.b, !humanWhite, base.castle, -1, base.half, base.full)
        val mine = posFor(state, humanWhite)
        val inCheck = mine.inCheck(humanWhite)
        val captures = opp.legalMoves().filter { opp.b[it.to] != 0 }
        val real = captures.mapNotNull { c ->
            val victim = opp.b[c.to]; val attacker = opp.b[c.from]
            val recapture = opp.make(c).legalMoves().any { it.to == c.to }
            if (!recapture || value(victim) > value(attacker)) Triple(c, victim, recapture) else null
        }.sortedByDescending { value(it.second) }.take(3)
        val sb = StringBuilder()
        if (inCheck) sb.append(f("Your king is in check right now, so deal with that first. ", "आपका राजा अभी शह में है, पहले उसे संभालिए। ", "Tera raja abhi check mein hai, pehle use sambhal. "))
        if (real.isEmpty()) {
            sb.append(if (captures.isEmpty()) f("None of your pieces is under attack right now.", "अभी आपका कोई मोहरा हमले में नहीं है।", "Abhi tera koi mohra attack mein nahi hai.")
            else f("Some of your pieces are attacked, but each is defended or the trade would be even, so nothing is lost for free.", "आपके कुछ मोहरों पर हमला है, पर सब सुरक्षित हैं या अदला-बदली बराबर की होगी, इसलिए कुछ मुफ़्त में नहीं जाएगा।", "Tere kuch mohron pe attack hai, par sab safe hain ya exchange barabar ka hoga, isliye kuch free mein nahi jayega."))
        } else {
            sb.append(f("Watch out: ", "ध्यान दीजिए: ", "Dhyaan de: "))
            sb.append(real.joinToString(" ") { (c, victim, recapture) ->
                val a = pieceName(opp.b[c.from]).get(lang); val v = pieceName(victim).get(lang)
                if (!recapture) f("The {0} on {1} can take your {2} on {3} for free.", "{1} का {0} आपके {3} के {2} को मुफ़्त में काट सकता है।", "{1} ka {0} tere {3} ke {2} ko free mein kaat sakta hai.", a, sq(c.from), v, sq(c.to))
                else f("The {0} on {1} can take your {2} on {3}, and even if you take back you lose more.", "{1} का {0} आपके {3} के {2} को काट सकता है, और वापस काटने पर भी आपका नुक़सान ज़्यादा है।", "{1} ka {0} tere {3} ke {2} ko kaat sakta hai, aur wapas kaatne pe bhi tera nuksaan zyada hai.", a, sq(c.from), v, sq(c.to))
            })
        }
        return sb.toString().trim()
    }

    private fun material(state: ChessState, white: Boolean) = state.cells.sumOf { if ((it > 0) == white && it != 0) value(it) else 0 }

    fun evaluate(state: ChessState, humanWhite: Boolean, lang: MindFreshLanguage): String {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        val mine = material(state, humanWhite); val theirs = material(state, !humanWhite)
        val diff = mine - theirs
        val head = when {
            diff > 0 -> f("You are ahead: {0} points of material against {1}, so you are up {2}.", "आप आगे हैं: आपके {0} अंक के मोहरे बनाम {1}, यानी {2} का फ़ायदा।", "Tu aage hai: tere {0} points ke mohre vs {1}, yaani {2} ka fayda.", mine, theirs, diff)
            diff < 0 -> f("You are behind: {0} points of material against {1}, so you are down {2}.", "आप पीछे हैं: आपके {0} अंक के मोहरे बनाम {1}, यानी {2} का नुक़सान।", "Tu peeche hai: tere {0} points ke mohre vs {1}, yaani {2} ka nuksaan.", mine, theirs, -diff)
            else -> f("Material is even: {0} points each.", "मोहरे बराबर हैं: दोनों के {0} अंक।", "Mohre barabar hain: dono ke {0} points.", mine)
        }
        val tail = f(" Points are pawn 1, knight and bishop 3, rook 5, queen 9. But king safety and activity matter too, so it is not the whole story.", " अंक: प्यादा 1, घोड़ा और ऊँट 3, हाथी 5, वज़ीर 9। पर राजा की सुरक्षा और मोहरों की सक्रियता भी मायने रखती है, इसलिए यही पूरी कहानी नहीं।", " Points: pyada 1, ghoda aur oont 3, haathi 5, queen 9. Par raja ki safety aur mohron ki activity bhi matter karti hai, isliye yahi poori kahani nahi.")
        return head + tail
    }

    fun facts(state: ChessState): String {
        val sb = StringBuilder()
        sb.append("FEN: ").append(ChessEngine.toFen(state)).append('\n')
        sb.append("Side to move: ").append(if (state.nextPlayerIndex == 0) "White" else "Black").append(if (state.inCheck) " (in check)" else "").append('\n')
        sb.append("Material (pawn=1, minor=3, rook=5, queen=9): White ").append(material(state, true)).append(", Black ").append(material(state, false)).append('\n')
        state.lastMove?.let { sb.append("Last move: ").append(ChessEngine.squareName(it.from)).append('-').append(ChessEngine.squareName(it.to)).append('\n') }
        return sb.toString()
    }
}

internal object CheckersTutor {
    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)
    private fun sq(i: Int) = ChessEngine.squareName(i)

    fun explainMove(state: CheckersState, players: List<com.jarvis.assistant.mindfresh.core.GamePlayer>, from: Int, to: Int, lang: MindFreshLanguage): TutorAnswer {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        fun say(t: String, m: Any? = null) = TutorAnswer(t, Emotion.CALM, m)
        val piece = state.cells[from]
        if (piece == 0) return say(f("There is no piece on {0}.", "{0} पर कोई मोहरा नहीं है।", "{0} pe koi mohra nahi hai.", sq(from)))
        val owner = if (piece <= 2) 0 else 1
        val king = piece == 2 || piece == 4
        val view = state.copy(nextPlayerIndex = owner)
        val legal = CheckersEngine.legalMoves(view)
        legal.firstOrNull { it.from == from && it.to == to }?.let { m ->
            val jumps = m.path.zipWithNext().count { (a, b) -> abs(a / 8 - b / 8) == 2 }
            return say(if (jumps > 0) f("Yes, that is a capture: it jumps over {0} enemy piece(s).", "हाँ, यह काटना है: यह दुश्मन के {0} मोहरे के ऊपर से कूदता है।", "Haan, yeh capture hai: yeh dushman ke {0} mohre ke upar se koodta hai.", jumps)
            else f("Yes, that is a normal diagonal step.", "हाँ, यह सामान्य तिरछा कदम है।", "Haan, yeh normal tirchha kadam hai."), m)
        }
        legal.firstOrNull { it.path.size > 2 && it.path[0] == from && it.path[1] == to }?.let { m ->
            return say(f("Yes, that is the first jump of a chain. You must keep jumping while you can, so the full move ends on {0}.", "हाँ, यह कूदों की कड़ी की पहली कूद है। कूद सकते हों तो लगातार कूदना पड़ता है, इसलिए पूरी चाल {0} पर ख़त्म होती है।", "Haan, yeh kooden ki kadi ki pehli kood hai. Kood sakte ho toh lagataar koodna padta hai, isliye poori chaal {0} pe khatam hoti hai.", sq(m.to)), m)
        }
        val r0 = from / 8; val c0 = from % 8; val r1 = to / 8; val c1 = to % 8
        val dr = r1 - r0; val dc = c1 - c0
        if ((r1 + c1) % 2 != 1) return say(f("Pieces only move on the dark squares, and {0} is a light one.", "मोहरे सिर्फ़ गहरे खानों पर चलते हैं, और {0} हल्का खाना है।", "Mohre sirf dark khaanon pe chalte hain, aur {0} light khaana hai.", sq(to)))
        if (state.cells[to] != 0) return say(f("{0} is already occupied by a piece.", "{0} पर पहले से मोहरा है।", "{0} pe pehle se mohra hai.", sq(to)))
        if (!(abs(dr) == 1 && abs(dc) == 1) && !(abs(dr) == 2 && abs(dc) == 2)) return say(f("Checkers pieces move diagonally: one square, or two squares when jumping over an enemy piece.", "चेकर्स के मोहरे तिरछे चलते हैं: एक खाना, या दुश्मन के ऊपर से कूदते समय दो खाने।", "Checkers ke mohre tirchhe chalte hain: ek khaana, ya dushman ke upar se koodte waqt do khaane."))
        val forward = if (owner == 0) -1 else 1
        if (!king && dr * forward < 0) return say(f("An ordinary piece can only move forward. Only a king may move backwards.", "साधारण मोहरा सिर्फ़ आगे चल सकता है। पीछे सिर्फ़ राजा चल सकता है।", "Normal mohra sirf aage chal sakta hai. Peeche sirf king chal sakta hai."))
        if (abs(dr) == 2) {
            val mid = ((r0 + r1) / 2) * 8 + (c0 + c1) / 2
            val m = state.cells[mid]
            val enemy = m != 0 && (if (m <= 2) 0 else 1) != owner
            if (!enemy) return say(f("To jump, there must be an enemy piece on the square in between ({0}).", "कूदने के लिए बीच के खाने ({0}) पर दुश्मन का मोहरा होना चाहिए।", "Koodne ke liye beech ke khaane ({0}) pe dushman ka mohra hona chahiye.", sq(mid)))
        }
        val mustCapture = legal.any { it.path.zipWithNext().any { (a, b) -> abs(a / 8 - b / 8) == 2 } }
        if (mustCapture) return say(f("A capture is compulsory this turn, so you have to jump with a piece that can; a plain step is not allowed.", "इस बारी में काटना ज़रूरी है, इसलिए जो मोहरा कूद सकता है उसे कूदना होगा; सादा कदम मना है।", "Is baari mein kaatna zaroori hai, isliye jo mohra kood sakta hai use koodna padega; saada kadam mana hai."))
        return say(f("That move is not legal here.", "यहाँ यह चाल वैध नहीं है।", "Yahan yeh chaal legal nahi hai."))
    }

    private fun abs(v: Int) = if (v < 0) -v else v
}

internal object ReversiTutor {
    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)

    fun explain(state: ReversiState, session: GameSession<*, *>, square: Int, lang: MindFreshLanguage): TutorAnswer {
        fun f(en: String, hi: String, hing: String, vararg a: Any) = l(en, hi, hing).fill(lang, *a)
        val name = ChessEngine.squareName(square)
        val slot = state.nextPlayerIndex + 1
        if (state.cells[square] != 0) return TutorAnswer(f("{0} already has a disc, and you can only place on empty squares.", "{0} पर पहले से गोटी है, और खाली खाने पर ही रख सकते हैं।", "{0} pe pehle se gotti hai, aur khaali khaane pe hi rakh sakte ho."), Emotion.CALM).let { TutorAnswer(it.text.replace("{0}", name).ifBlank { it.text }, Emotion.CALM) }
        val flips = ReversiEngine.flips(state.cells, square, slot)
        return if (flips.isNotEmpty()) TutorAnswer(f("Yes, you can play {0}: it traps and flips {1} enemy disc(s).", "हाँ, आप {0} पर खेल सकते हैं: इससे दुश्मन की {1} गोटी फँसकर पलट जाती है।", "Haan, tu {0} pe khel sakta hai: isse dushman ki {1} gotti phans kar palat jaati hai.", name, flips.size), Emotion.CALM, ReversiMove(square))
        else TutorAnswer(f("You cannot play {0}: a move must trap at least one line of enemy discs between your new disc and one of yours, and from there nothing is trapped.", "{0} पर नहीं खेल सकते: हर चाल में दुश्मन की कम से कम एक सीध आपकी नई और आपकी पुरानी गोटी के बीच फँसनी चाहिए, और यहाँ से कुछ नहीं फँसता।", "{0} pe nahi khel sakte: har chaal mein dushman ki kam se kam ek seedh teri nayi aur purani gotti ke beech phansni chahiye, aur yahan se kuch nahi phansta.", name), Emotion.CALM)
    }
}
