package com.jarvis.assistant.mindfresh.play

/** Understanding what a learner typed or said, in English, Hindi (Devanagari) and Hinglish. */
object TutorText {
    private fun any(q: String, vararg words: String) = words.any { q.contains(it) }

    private val SQUARE = Regex("(?<![a-z0-9])([a-h])([1-8])(?![a-z0-9])")

    /** Board squares mentioned in [q] (like e2 or g8) as indexes, in the order they were said. */
    fun squares(q: String): List<Int> = SQUARE.findAll(q).map { ChessEngine.squareOf(it.value) }.toList()

    fun isJoke(q: String) = any(q, "joke", "chutkul", "hasao", "hansao", "funny", "mazak", "mazaak", "मज़ाक", "मजाक", "चुटकुला", "हँसा", "हंसा")
    fun isRules(q: String) = any(q, "rules", "how to play", "how do i play", "kaise khel", "niyam", "नियम", "खेलते कैसे", "खेलना सिखा", "explain the game", "game kya hai", "game samjha")
    fun isBest(q: String) = any(q, "best move", "best chaal", "hint", "suggest", "what should i", "what do i play", "what to play", "kya khelun", "kya chalun", "kaunsi chaal", "kaun si chaal", "konsi chal", "next move", "sujhao", "sujhav", "help me", "क्या चलूँ", "क्या खेलूँ", "संकेत", "सुझाव", "अगली चाल")
    fun isThreats(q: String) = any(q, "threat", "danger", "safe", "attack", "hanging", "khatra", "khatre", "bachao", "surakshit", "protected", "defended", "ख़तरा", "खतरा", "सुरक्षित")
    fun isEvaluate(q: String) = any(q, "winning", "who is ahead", "who's ahead", "who is winning", "am i losing", "am i ahead", "jeet raha", "jeet rahe", "kaun aage", "kaun jeet", "kon jeet", "haar raha", "evaluate", "material", "कौन जीत", "कौन आगे")
    fun isWhyLast(q: String) = any(q, "why did you", "why you", "tumne kyun", "tune kyun", "aapne kyun", "kyun khela", "kyun chala", "why that move", "तुमने क्यों", "क्यों खेला", "क्यों चला")

    fun pieceOf(q: String): Int? = when {
        any(q, "pawn", "pyada", "pyade", "प्यादा", "प्यादे") -> ChessPiece.PAWN
        any(q, "knight", "horse", "ghoda", "ghode", "घोड़ा", "घोड़े", "घोडा") -> ChessPiece.KNIGHT
        any(q, "bishop", "oont", "ऊँट", "ऊंट", "camel") -> ChessPiece.BISHOP
        any(q, "rook", "haathi", "hathi", "हाथी", "elephant", "castle") -> ChessPiece.ROOK
        any(q, "queen", "wazir", "vazir", "rani", "वज़ीर", "वजीर", "रानी") -> ChessPiece.QUEEN
        any(q, "king", "raja", "राजा") -> ChessPiece.KING
        else -> null
    }

    fun asksHowItMoves(q: String) = any(q, "move", "chalta", "chalte", "chalti", "kaise", "how", "चलता", "चलते", "कैसे", "jata", "jaata", "जा सकता")

    /** The number after one of [keywords], such as "column 4". */
    fun number(q: String, keywords: List<String>): Int? {
        for (k in keywords) {
            Regex(Regex.escape(k) + "\\s*#?(\\d+)").find(q)?.let { return it.groupValues[1].toIntOrNull() }
            Regex("(\\d+)\\s*(?:st|nd|rd|th|wa|wi|vi)?\\s*" + Regex.escape(k)).find(q)?.let { return it.groupValues[1].toIntOrNull() }
        }
        return null
    }

    /** A Tic-Tac-Toe cell (0..8) named as "center", "top left", "cell 5" or "b2". */
    fun ticTacToeCell(q: String): Int? {
        when {
            any(q, "top left", "upper left", "upar left", "ऊपर बाएँ") -> return 0
            any(q, "top right", "upper right", "upar right", "ऊपर दाएँ") -> return 2
            any(q, "bottom left", "lower left", "neeche left", "नीचे बाएँ") -> return 6
            any(q, "bottom right", "lower right", "neeche right", "नीचे दाएँ") -> return 8
            any(q, "top middle", "top center", "top centre", "upar beech") -> return 1
            any(q, "bottom middle", "bottom center", "bottom centre", "neeche beech") -> return 7
            any(q, "middle left", "left middle", "center left") -> return 3
            any(q, "middle right", "right middle", "center right") -> return 5
            any(q, "center", "centre", "middle", "beech", "बीच", "madhya") -> return 4
        }
        Regex("(?<![a-z0-9])([abc])([1-3])(?![a-z0-9])").find(q)?.let { return (it.groupValues[2][0] - '1') * 3 + (it.groupValues[1][0] - 'a') }
        number(q, listOf("cell", "square", "box", "खाना", "khana"))?.let { if (it in 1..9) return it - 1 }
        return null
    }

    fun cellName(cell: Int): L3 = when (cell) {
        0 -> L3("top-left", "ऊपर-बाएँ", "upar-baayen")
        1 -> L3("top-middle", "ऊपर-बीच", "upar-beech")
        2 -> L3("top-right", "ऊपर-दाएँ", "upar-daayen")
        3 -> L3("middle-left", "बीच-बाएँ", "beech-baayen")
        4 -> L3("center", "बीच", "beech")
        5 -> L3("middle-right", "बीच-दाएँ", "beech-daayen")
        6 -> L3("bottom-left", "नीचे-बाएँ", "neeche-baayen")
        7 -> L3("bottom-middle", "नीचे-बीच", "neeche-beech")
        else -> L3("bottom-right", "नीचे-दाएँ", "neeche-daayen")
    }
}

/** Short, correct explanations of what each game is and how it is played. */
object TutorRules {
    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)

    fun overview(gameId: String): L3 = when (gameId) {
        "ludo" -> l(
            "Ludo: 2 to 4 players, four tokens each. Roll the dice; you need a 6 to bring a token out of base. Move a token that many steps around the track. Landing on an opponent's token sends it back to base, except on a safe star square. A 6, a capture or reaching home gives you another roll, but three sixes in a row lose your turn. You need the exact number to enter home. The first to bring all four tokens home wins.",
            "लूडो: 2 से 4 खिलाड़ी, हर किसी की चार गोटियाँ। पासा फेंकिए; गोटी बाहर निकालने के लिए 6 चाहिए। जितना आया उतने कदम गोटी चलाइए। विरोधी की गोटी पर पहुँचे तो वह बेस में लौट जाती है, पर सुरक्षित तारे वाले खाने पर नहीं। 6, गोटी काटना या घर पहुँचना दोबारा पासा देता है, लेकिन लगातार तीन छह आए तो बारी चली जाती है। घर में जाने के लिए ठीक संख्या चाहिए। जो पहले चारों गोटियाँ घर पहुँचाए वह जीतता है।",
            "Ludo: 2 se 4 players, sabki chaar gotiyan. Dice phenko; gotti bahar nikalne ke liye 6 chahiye. Jitna aaya utne kadam gotti chalo. Opponent ki gotti pe pahunche toh woh base mein wapas, par safe star wale khaane pe nahi. 6, gotti kaatna ya ghar pahunchna dobara dice deta hai, lekin lagataar teen chhe aaye toh baari jaati hai. Ghar mein jaane ke liye exact number chahiye. Jo pehle chaaron gotiyan ghar pahunchaye woh jeetta hai."
        )
        "tic_tac_toe" -> l(
            "Tic-Tac-Toe: take turns placing X and O on a 3 by 3 grid. The first to get three in a row, across, down or diagonally, wins. If the grid fills up with no line, it is a draw.",
            "टिक-टैक-टो: 3 गुणा 3 के खानों में बारी-बारी से X और O रखिए। जो पहले तीन को एक सीध में लाए, आड़े, खड़े या तिरछे, वह जीतता है। खाने भर जाएँ और कोई सीध न बने तो बराबरी।",
            "Tic-Tac-Toe: 3 by 3 ke khaanon mein baari-baari X aur O rakho. Jo pehle teen ko ek seedh mein laye, aade, khade ya tirchhe, woh jeetta hai. Khaane bhar jaye aur koi line na bane toh draw."
        )
        "chess" -> l(
            "Chess: each side has a king, queen, two rooks, two bishops, two knights and eight pawns. Pieces move in their own way and capture by landing on an enemy piece. The aim is checkmate: attack the enemy king so it cannot escape. Special rules are castling, en passant and pawn promotion. Ask me about any of them, or how a piece moves.",
            "शतरंज: हर पक्ष के पास राजा, वज़ीर, दो हाथी, दो ऊँट, दो घोड़े और आठ प्यादे होते हैं। हर मोहरा अपने ढंग से चलता है और दुश्मन के मोहरे पर पहुँचकर उसे काटता है। लक्ष्य शह-मात है: दुश्मन के राजा पर ऐसा हमला कि वह बच न सके। खास नियम हैं कैसलिंग, एन पासाँ और प्यादे का प्रमोशन। इनके बारे में या किसी मोहरे की चाल के बारे में पूछिए।",
            "Chess: har side ke paas raja, queen, do haathi, do oont, do ghode aur aath pyade hote hain. Har mohra apne tareeke se chalta hai aur dushman ke mohre pe pahunch kar use kaat'ta hai. Goal checkmate hai: dushman ke raja pe aisa attack ki woh bach na sake. Khaas rules hain castling, en passant aur pawn promotion. Inke baare mein ya kisi mohre ki chaal ke baare mein pooch."
        )
        "checkers" -> l(
            "Checkers: pieces move one square diagonally forward. To capture, jump over an enemy piece into the empty square behind it. Captures are compulsory and you must keep jumping if you can. A piece that reaches the far row becomes a king and may move and jump both ways. You win by capturing all enemy pieces or leaving them with no move.",
            "चेकर्स: मोहरा तिरछा आगे की ओर एक खाना चलता है। काटने के लिए दुश्मन के मोहरे के ऊपर से कूदकर पीछे के खाली खाने में उतरिए। काटना ज़रूरी है और कूद सकते हों तो लगातार कूदना पड़ता है। आख़िरी कतार तक पहुँचा मोहरा राजा बन जाता है और दोनों ओर चल व कूद सकता है। सारे दुश्मन मोहरे काटकर या उन्हें बेचाल करके जीतिए।",
            "Checkers: mohra tirchha aage ek khaana chalta hai. Kaatne ke liye dushman ke mohre ke upar se kood kar peeche ke khaali khaane mein utro. Kaatna zaroori hai aur kood sakte ho toh lagataar koodna padta hai. Aakhri row tak pahuncha mohra king ban jaata hai aur dono taraf chal aur kood sakta hai. Saare dushman mohre kaat kar ya unhe bechaal kar ke jeeto."
        )
        "connect_four" -> l(
            "Connect Four: take turns dropping a disc into one of seven columns; it falls to the lowest free slot. The first to line up four of their discs, across, down or diagonally, wins. A full board with no four is a draw.",
            "कनेक्ट फ़ोर: बारी-बारी से सात कॉलमों में से किसी एक में गोटी डालिए; वह सबसे नीचे की खाली जगह पर गिरती है। जो पहले अपनी चार गोटियाँ एक सीध में लाए, आड़ी, खड़ी या तिरछी, वह जीतता है। बोर्ड भर जाए और चार न बनें तो बराबरी।",
            "Connect Four: baari-baari saat columns mein se kisi ek mein gotti daalo; woh sabse neeche khaali jagah pe girti hai. Jo pehle apni chaar gotiyan ek seedh mein laye, aadi, khadi ya tirchhi, woh jeetta hai. Board bhar jaye aur chaar na bane toh draw."
        )
        "snake" -> l(
            "Snake: steer the snake with swipes or the arrow buttons. Eat the food to grow and score. You lose if you hit a wall or your own body. You cannot turn straight back on yourself.",
            "साँप: स्वाइप या तीर वाले बटनों से साँप को मोड़िए। खाना खाइए तो साँप बढ़ता है और अंक मिलते हैं। दीवार या अपने ही शरीर से टकराए तो खेल ख़त्म। सीधे उलटे नहीं मुड़ सकते।",
            "Snake: swipe ya arrow buttons se saanp ko modo. Khaana khao toh saanp badhta hai aur points milte hain. Deewar ya apne hi sharir se takraye toh game over. Seedha ulta nahi mud sakte."
        )
        "memory_match" -> l(
            "Memory Match: on your turn flip two cards. If they match you keep the pair and play again; if not they flip back and the turn passes. Remember where cards are. The player with the most pairs wins.",
            "मेमोरी मैच: अपनी बारी पर दो पत्ते पलटिए। मेल खाएँ तो जोड़ी आपकी और दोबारा बारी; वरना वे वापस पलट जाते हैं और बारी आगे बढ़ती है। याद रखिए कौन-सा पत्ता कहाँ है। सबसे ज़्यादा जोड़ियों वाला जीतता है।",
            "Memory Match: apni baari pe do patte palto. Match ho gaye toh jodi teri aur dobara baari; warna wapas palat jaate hain aur baari aage badhti hai. Yaad rakh kaunsa patta kahan hai. Sabse zyada jodiyon wala jeetta hai."
        )
        "reversi" -> l(
            "Reversi: place a disc so that it traps a straight line of enemy discs between your new disc and another of yours; all trapped discs flip to your colour. A move must flip at least one disc, otherwise you pass. When neither side can move, the player with more discs wins.",
            "रिवर्सी: अपनी गोटी ऐसे रखिए कि दुश्मन की गोटियों की एक सीध आपकी नई गोटी और आपकी दूसरी गोटी के बीच फँस जाए; फँसी सब गोटियाँ आपके रंग की हो जाती हैं। हर चाल में कम से कम एक गोटी पलटनी चाहिए, नहीं तो बारी छूट जाती है। दोनों न चल सकें तो ज़्यादा गोटियों वाला जीतता है।",
            "Reversi: apni gotti aise rakho ki dushman ki gotiyon ki ek seedh teri nayi gotti aur teri doosri gotti ke beech phans jaye; phansi saari gotiyan tere rang ki ho jaati hain. Har chaal mein kam se kam ek gotti palatni chahiye, warna baari chhoot jaati hai. Dono na chal sakein toh zyada gotiyon wala jeetta hai."
        )
        "dots_and_boxes" -> l(
            "Dots and Boxes: take turns drawing one line between two neighbouring dots. Completing the fourth side of a box scores it and gives you another turn. When all lines are drawn, the player with the most boxes wins. Avoid drawing the third side of a box, because that lets the opponent take it.",
            "डॉट्स एंड बॉक्स: बारी-बारी से दो पास के बिंदुओं के बीच एक रेखा खींचिए। किसी डिब्बे की चौथी भुजा पूरी करने पर वह डिब्बा आपका और दोबारा बारी। सारी रेखाएँ खिंच जाने पर ज़्यादा डिब्बों वाला जीतता है। डिब्बे की तीसरी भुजा मत खींचिए, वरना विरोधी उसे ले लेगा।",
            "Dots and Boxes: baari-baari do paas ke dots ke beech ek line kheencho. Kisi box ki chauthi side poori karne pe woh box tera aur dobara baari. Saari lines kheench jaye toh zyada boxes wala jeetta hai. Box ki teesri side mat kheench, warna opponent use le lega."
        )
        else -> l("Ask me about the rules of this game.", "इस खेल के नियम पूछिए।", "Is game ke rules pooch.")
    }
}

/** Chess terms explained correctly in three languages. */
object ChessGlossary {
    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)

    fun lookup(q: String): L3? = when {
        q.contains("stalemate") || q.contains("स्टेलमेट") -> l(
            "Stalemate: it is your turn, you are NOT in check, but you have no legal move. The game is a draw, not a loss. It often happens when the side that is winning is careless.",
            "स्टेलमेट: आपकी बारी है, आप शह में नहीं हैं, पर कोई वैध चाल नहीं बची। खेल बराबरी पर ख़त्म होता है, हार नहीं। अक्सर तब होता है जब जीतता पक्ष लापरवाही करे।",
            "Stalemate: teri baari hai, tu check mein NAHI hai, par koi legal chaal nahi bachi. Game draw hota hai, haar nahi. Aksar tab hota hai jab jeetta hua side laparwahi kare."
        )
        q.contains("checkmate") || q.contains("शह-मात") || q.contains("शहमात") || Regex("(^|\\s)mate(\\s|$)").containsMatchIn(q) -> l(
            "Checkmate: the king is in check and nothing can stop it: it cannot move to a safe square, the attacker cannot be captured, and the check cannot be blocked. The game ends and the side giving checkmate wins.",
            "शह-मात: राजा शह में है और कुछ भी उसे बचा नहीं सकता: वह किसी सुरक्षित खाने में जा नहीं सकता, हमलावर को काटा नहीं जा सकता और बीच में कुछ रखकर रोका नहीं जा सकता। खेल ख़त्म और शह-मात देने वाला जीतता है।",
            "Checkmate: raja check mein hai aur kuch use bacha nahi sakta: woh kisi safe khaane mein ja nahi sakta, attacker ko kaata nahi ja sakta aur beech mein kuch rakh kar roka nahi ja sakta. Game khatam aur checkmate dene wala jeetta hai."
        )
        q.contains("castling") || q.contains("कैसलिंग") || q.contains("castle kar") || q.contains("castle karna") -> l(
            "Castling moves your king two squares towards a rook, and that rook jumps to the square the king crossed. It is allowed only if the king and that rook have never moved, the squares between them are empty, the king is not in check, and it does not pass through or land on an attacked square. It protects your king and brings the rook into play.",
            "कैसलिंग में राजा हाथी की ओर दो खाने चलता है और वह हाथी राजा के पार किए खाने पर आ जाता है। यह तभी हो सकता है जब राजा और वह हाथी कभी चले न हों, बीच के खाने खाली हों, राजा शह में न हो और वह किसी हमले वाले खाने से गुज़रे या वहाँ उतरे नहीं। इससे राजा सुरक्षित होता है और हाथी खेल में आता है।",
            "Castling mein raja haathi ki taraf do khaane chalta hai aur woh haathi raja ke paar kiye khaane pe aa jaata hai. Yeh tabhi ho sakta hai jab raja aur woh haathi kabhi chale na hon, beech ke khaane khaali hon, raja check mein na ho aur woh kisi attacked khaane se guzre ya wahan utre nahi. Isse raja safe hota hai aur haathi game mein aata hai."
        )
        q.contains("en passant") || q.contains("enpassant") || q.contains("en-passant") || q.contains("एन पासाँ") || q.contains("अनपासां") -> l(
            "En passant: if an enemy pawn moves two squares forward from its start and lands right beside your pawn, you may capture it as if it had moved only one square. You must do it on the very next move, or the chance is gone.",
            "एन पासाँ: अगर दुश्मन का प्यादा शुरू से दो खाने आगे बढ़कर आपके प्यादे के ठीक बगल में आ जाए, तो आप उसे ऐसे काट सकते हैं मानो वह सिर्फ़ एक खाना चला हो। यह अगली ही चाल में करना होता है, नहीं तो मौका चला जाता है।",
            "En passant: agar dushman ka pyada shuru se do khaane aage badh kar tere pyade ke theek bagal mein aa jaye, toh tu use aise kaat sakta hai jaise woh sirf ek khaana chala ho. Yeh agli hi chaal mein karna padta hai, warna mauka chala jaata hai."
        )
        q.contains("promot") || q.contains("प्रमोशन") -> l(
            "Promotion: when a pawn reaches the far end of the board it must become a queen, rook, bishop or knight of the same colour, your choice. Most players pick a queen because she is the strongest.",
            "प्रमोशन: जब प्यादा बोर्ड के दूसरे सिरे पर पहुँचता है तो उसे अपने रंग का वज़ीर, हाथी, ऊँट या घोड़ा बनना पड़ता है, चुनाव आपका। ज़्यादातर लोग वज़ीर चुनते हैं क्योंकि वह सबसे ताक़तवर है।",
            "Promotion: jab pyada board ke doosre sire pe pahunchta hai toh use apne rang ka queen, haathi, oont ya ghoda banna padta hai, choice teri. Zyadatar log queen chunte hain kyunki woh sabse taqatwar hai."
        )
        q.contains("pinned") || Regex("(^|\\s)pin(\\s|$)").containsMatchIn(q) || q.contains("पिन") -> l(
            "A pin: an enemy long-range piece attacks one of your pieces, and behind it stands something more valuable, often your king. If the piece is pinned against the king it cannot legally move at all; if it is pinned against a bigger piece, moving it loses that piece.",
            "पिन: दुश्मन का दूर तक मार करने वाला मोहरा आपके एक मोहरे पर हमला करता है और उसके पीछे ज़्यादा कीमती चीज़ खड़ी है, अक्सर आपका राजा। राजा के सामने पिन हुआ मोहरा चल ही नहीं सकता; बड़े मोहरे के सामने पिन हो तो उसे चलाने पर वह बड़ा मोहरा कट जाता है।",
            "Pin: dushman ka door tak maar karne wala mohra tere ek mohre pe attack karta hai aur uske peeche zyada keemti cheez khadi hai, aksar tera raja. Raja ke saamne pin hua mohra chal hi nahi sakta; bade mohre ke saamne pin ho toh use chalane pe woh bada mohra kat jaata hai."
        )
        q.contains("fork") || q.contains("फ़ोर्क") || q.contains("फोर्क") -> l(
            "A fork is one move that attacks two or more enemy pieces at once, so the opponent can only save one. Knights are famous for forks because they attack in an L shape that most pieces cannot answer.",
            "फ़ोर्क एक ऐसी चाल है जो एक साथ दो या ज़्यादा दुश्मन मोहरों पर हमला करती है, इसलिए विरोधी सिर्फ़ एक को बचा पाता है। घोड़ा फ़ोर्क के लिए मशहूर है क्योंकि उसका L-आकार का हमला ज़्यादातर मोहरे रोक नहीं पाते।",
            "Fork ek aisi chaal hai jo ek saath do ya zyada dushman mohron pe attack karti hai, isliye opponent sirf ek ko bacha paata hai. Ghoda fork ke liye mashhoor hai kyunki uska L-shape ka attack zyadatar mohre rok nahi paate."
        )
        q.contains("threefold") || q.contains("repetition") || q.contains("fifty") || q.contains("50 move") || q.contains("50-move") || Regex("(^|\\s)draw(\\s|$)").containsMatchIn(q) -> l(
            "A chess game is drawn by stalemate, by agreement, when neither side has enough pieces to checkmate, when the same position appears three times, or after fifty moves by each side with no pawn move and no capture.",
            "शतरंज में बराबरी तब होती है जब स्टेलमेट हो, दोनों सहमत हों, किसी के पास शह-मात देने लायक मोहरे न बचें, वही स्थिति तीन बार आ जाए, या दोनों तरफ़ से पचास चालें बिना प्यादा चले और बिना कुछ कटे बीत जाएँ।",
            "Chess mein draw tab hota hai jab stalemate ho, dono agree karein, kisi ke paas checkmate dene layak mohre na bachein, wahi position teen baar aa jaye, ya dono taraf se pachaas chaalein bina pyada chale aur bina kuch kate beet jayein."
        )
        Regex("(^|\\s)check(\\s|$|\\?)").containsMatchIn(q) || q.contains("शह") -> l(
            "Check means a king is under attack. The side in check must fix it immediately by capturing the attacker, blocking its path, or moving the king to a safe square. A move that leaves your own king in check is never allowed.",
            "शह का मतलब है राजा पर हमला हो रहा है। शह में आए पक्ष को तुरंत उसे ठीक करना पड़ता है: हमलावर को काटिए, उसका रास्ता रोकिए या राजा को सुरक्षित खाने में ले जाइए। जो चाल अपने राजा को शह में छोड़े वह कभी वैध नहीं होती।",
            "Check ka matlab hai raja pe attack ho raha hai. Check mein aaye side ko turant use theek karna padta hai: attacker ko kaato, uska raasta roko ya raja ko safe khaane mein le jao. Jo chaal apne raja ko check mein chhode woh kabhi legal nahi hoti."
        )
        else -> null
    }
}
