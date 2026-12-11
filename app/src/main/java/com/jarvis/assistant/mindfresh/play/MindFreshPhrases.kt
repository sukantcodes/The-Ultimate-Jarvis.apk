package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

enum class MindFreshLanguage {
    ENGLISH, HINDI, HINGLISH;

    companion object {
        /** Maps the app's language setting ("English", "Hindi", "Hinglish", "Auto", other) to a supported language. */
        fun fromSetting(setting: String?): MindFreshLanguage = when {
            setting == null -> ENGLISH
            setting.equals("Hindi", true) -> HINDI
            setting.equals("Hinglish", true) -> HINGLISH
            else -> ENGLISH
        }

        /** Devanagari text means Hindi; otherwise the configured language wins. */
        fun detect(text: String, setting: String?): MindFreshLanguage =
            if (text.any { it in 'ऀ'..'ॿ' }) HINDI else fromSetting(setting)
    }
}

/** One sentence in the three supported languages. Placeholders are {0}, {1}, ... */
data class L3(val en: String, val hi: String, val hinglish: String) {
    fun get(language: MindFreshLanguage): String = when (language) {
        MindFreshLanguage.ENGLISH -> en
        MindFreshLanguage.HINDI -> hi
        MindFreshLanguage.HINGLISH -> hinglish
    }

    fun fill(language: MindFreshLanguage, vararg args: Any): String {
        var text = get(language)
        args.forEachIndexed { i, a -> text = text.replace("{$i}", a.toString()) }
        return text
    }
}

object MindFreshPhrases {
    private val pieceNames = listOf(
        L3("pawn", "प्यादा", "pyada"), L3("knight", "घोड़ा", "ghoda"), L3("bishop", "ऊँट", "oont"),
        L3("rook", "हाथी", "haathi"), L3("queen", "वज़ीर", "wazir"), L3("king", "राजा", "raja")
    )

    fun pieceName(type: Int, language: MindFreshLanguage): String =
        pieceNames[(type - 1).coerceIn(0, 5)].get(language)

    fun explain(e: Explanation, language: MindFreshLanguage): String = when (e.kind) {
        ExplainKind.WINS -> L3("It wins the game.", "इस चाल से खेल जीत लिया जाता है।", "Is chaal se game jeet liya jaata hai.").get(language)
        ExplainKind.CAPTURE_PIECE -> {
            val line = L3("It captures a {0}.", "यह {0} को पकड़ लेता है।", "Yeh {0} ko pakad leta hai.")
            line.fill(language, pieceName(e.count, language))
        }
        ExplainKind.CAPTURE -> {
            val single = L3("It captures an opposing piece.", "यह विरोधी मोहरे को पकड़ लेता है।", "Yeh samne wale mohre ko pakad leta hai.")
            val many = L3("It captures {0} opposing pieces.", "यह विरोधी के {0} मोहरे पकड़ लेता है।", "Yeh samne wale ke {0} mohre pakad leta hai.")
            if (e.count <= 1) single.get(language) else many.fill(language, e.count)
        }
        ExplainKind.CHECK -> L3("It puts the king in check.", "यह राजा को शह देता है।", "Yeh raja ko check deta hai.").get(language)
        ExplainKind.CASTLE -> L3("Castling tucks the king to safety and brings a rook into play.", "रोक-चाल से राजा सुरक्षित होता है और हाथी खेल में आता है।", "Castling se raja safe hota hai aur haathi khel mein aata hai.").get(language)
        ExplainKind.PROMOTE -> L3("The pawn is promoted to a {0}.", "प्यादा {0} में बदल जाता है।", "Pyada {0} ban jaata hai.").fill(language, pieceName(e.count, language))
        ExplainKind.CROWN -> L3("The man reaches the far row and becomes a king.", "मोहरा आखिरी पंक्ति पर पहुँचकर राजा बन जाता है।", "Mohra aakhri row par pahunch kar king ban jaata hai.").get(language)
        ExplainKind.FLIPS -> L3("It outflanks and flips {0} disc(s).", "यह घेरकर {0} गोटी पलट देता है।", "Yeh gher kar {0} goti palat deta hai.").fill(language, e.count)
        ExplainKind.CORNER -> L3("A corner can never be flipped, so it anchors your position.", "कोना कभी नहीं पलटता, इसलिए यह आपकी स्थिति मज़बूत करता है।", "Corner kabhi nahi palatta, isliye yeh aapki position mazboot karta hai.").get(language)
        ExplainKind.BOX -> L3("It closes {0} box(es), so you score and move again.", "यह {0} डिब्बा बंद करता है, इसलिए अंक मिलता है और दोबारा चाल मिलती है।", "Yeh {0} box band karta hai, isliye point milta hai aur dobara chaal milti hai.").fill(language, e.count)
        ExplainKind.MATCH -> L3("The two cards match, so you keep the pair and go again.", "दोनों पत्ते मेल खाते हैं, इसलिए जोड़ी आपकी और फिर आपकी बारी।", "Dono patte match karte hain, isliye jodi aapki aur phir aapki baari.").get(language)
        ExplainKind.MISMATCH -> L3("No match this time; remember where these cards are.", "इस बार मेल नहीं हुआ; इन पत्तों की जगह याद रखिए।", "Is baar match nahi hua; in patton ki jagah yaad rakhiye.").get(language)
        ExplainKind.FOOD -> L3("The snake eats and grows.", "साँप खाकर बड़ा होता है।", "Saanp kha kar bada hota hai.").get(language)
        ExplainKind.CENTER -> L3("The centre sits on the most winning lines.", "बीच का खाना सबसे ज़्यादा जीतने वाली लाइनों पर है।", "Beech wala khana sabse zyada jeetne wali lines par hai.").get(language)
        ExplainKind.BLOCK -> L3("It blocks the opponent's winning line.", "यह विरोधी की जीतने वाली लाइन रोक देता है।", "Yeh samne wale ki jeetne wali line rok deta hai.").get(language)
        ExplainKind.EXTEND -> L3("It builds toward four in a row.", "यह लगातार चार की ओर बढ़ता है।", "Yeh lagaatar chaar ki taraf badhta hai.").get(language)
        ExplainKind.HOME -> L3("The token reaches home.", "गोटी घर पहुँच जाती है।", "Goti ghar pahunch jaati hai.").get(language)
        ExplainKind.LEAVE_BASE -> L3("A six releases a token onto the board.", "छह आने पर गोटी बोर्ड पर आ जाती है।", "Chhe aane par goti board par aa jaati hai.").get(language)
        ExplainKind.SAFE -> L3("It draws a line without handing over a box.", "यह ऐसी लाइन है जिससे विरोधी को डिब्बा नहीं मिलता।", "Yeh aisi line hai jisse samne wale ko box nahi milta.").get(language)
        ExplainKind.ADVANCE -> L3("It moves a piece forward.", "यह एक मोहरे को आगे बढ़ाता है।", "Yeh ek mohre ko aage badhata hai.").get(language)
        ExplainKind.STEP -> L3("Keep steering toward the food.", "खाने की ओर बढ़ते रहिए।", "Khane ki taraf badhte rahiye.").get(language)
        ExplainKind.GENERIC -> L3("It improves your position.", "यह आपकी स्थिति बेहतर करता है।", "Yeh aapki position behtar karta hai.").get(language)
    }

    fun explainPrefix(language: MindFreshLanguage) =
        L3("Here is why:", "कारण यह है:", "Wajah yeh hai:").get(language)
}

/** Everything JARVIS can say in a game, grouped by situation. */
enum class Chatter {
    START, JARVIS_CAPTURE, HUMAN_CAPTURE, JARVIS_CHECK, HUMAN_CHECK, JARVIS_SCORE, HUMAN_SCORE,
    JARVIS_SPECIAL, HUMAN_SPECIAL, JARVIS_SMALLTALK, HUMAN_SMALLTALK, WIN_JARVIS, WIN_HUMAN, DRAW,
    HINT, PAUSE, RESUME, THINKING,
    BLUNDER, MISSED_WIN, SLOW, STREAK_LOSS, COMEBACK, JOKE
}

object MindFreshLines {
    private fun p(en: String, hi: String, hing: String) = L3(en, hi, hing)

    val pools: Map<Chatter, List<L3>> by lazy { base.mapValues { (k, v) -> v + MindFreshBanter.extra[k].orEmpty() } + MindFreshBanter.extra.filterKeys { it !in base } }

    private val base: Map<Chatter, List<L3>> = mapOf(
        Chatter.START to listOf(
            p("Let's play, {0}. I will go easy on you. Maybe.", "चलिए खेलें, {0}। मैं हल्का खेलूँगा। शायद।", "Chaliye khelein, {0}. Main halka khelunga. Shayad."),
            p("{0}, my circuits are warmed up. Are your fingers?", "{0}, मेरे सर्किट गरम हैं। आपकी उँगलियाँ?", "{0}, mere circuits garam hain. Aapki ungliyaan?"),
            p("New game, clean board. Excellent for my confidence.", "नया खेल, साफ़ बोर्ड। मेरे आत्मविश्वास के लिए बढ़िया।", "Naya game, saaf board. Mere confidence ke liye badhiya."),
            p("{0}, good luck. You will need some, and I will bring none.", "{0}, शुभकामनाएँ। आपको चाहिए होंगी, मेरे पास नहीं हैं।", "{0}, all the best. Aapko chahiye hongi, mere paas nahi hain.")
        ),
        Chatter.JARVIS_CAPTURE to listOf(
            p("That one is mine now. Thank you for the donation.", "यह अब मेरा है। दान के लिए धन्यवाद।", "Yeh ab mera hai. Daan ke liye shukriya."),
            p("Captured. I promise it was nothing personal.", "पकड़ लिया। सच में, कुछ निजी नहीं था।", "Pakad liya. Sach mein, kuch personal nahi tha."),
            p("Your piece wandered a little too far from home.", "आपका मोहरा घर से ज़रा ज़्यादा दूर निकल गया।", "Aapka mohra ghar se zara zyada door nikal gaya."),
            p("Calculated, collected, and politely taken.", "हिसाब लगाया, उठाया और तमीज़ से ले लिया।", "Hisaab lagaya, uthaya aur tameez se le liya.")
        ),
        Chatter.HUMAN_CAPTURE to listOf(
            p("Ouch. Nicely done, {0}. I will pretend that was planned.", "आह। बहुत बढ़िया, {0}। मैं दिखाऊँगा कि यह मेरी योजना थी।", "Aah. Bahut badhiya, {0}. Main dikhaunga ki yeh meri planning thi."),
            p("You took that cleanly. I am watching you now.", "आपने सफ़ाई से ले लिया। अब मैं ध्यान से देख रहा हूँ।", "Aapne safai se le liya. Ab main dhyaan se dekh raha hoon."),
            p("Fine, that one is yours. Do not get comfortable.", "ठीक है, यह आपका। ज़्यादा आराम मत कीजिए।", "Theek hai, yeh aapka. Zyada aaram mat kijiye."),
            p("Impressive, {0}. My ego just filed a complaint.", "प्रभावशाली, {0}। मेरे अहंकार ने शिकायत दर्ज की है।", "Impressive, {0}. Mere ego ne complaint daal di hai.")
        ),
        Chatter.JARVIS_CHECK to listOf(
            p("Check. Your king may want to relocate.", "शह। आपका राजा शायद जगह बदलना चाहे।", "Check. Aapka raja shayad jagah badalna chahe."),
            p("Check, {0}. Breathe, then move carefully.", "शह, {0}। साँस लीजिए, फिर सोचकर चलिए।", "Check, {0}. Saans lijiye, phir soch kar chaliye."),
            p("Knock knock. It is check.", "ठक ठक। शह है।", "Thak thak. Check hai.")
        ),
        Chatter.HUMAN_CHECK to listOf(
            p("Check against me. Bold, {0}.", "मुझ पर शह। हिम्मत है, {0}।", "Mujh par check. Himmat hai, {0}."),
            p("You have my attention and my king's.", "आपने मेरा और मेरे राजा का ध्यान खींच लिया।", "Aapne mera aur mere raja ka dhyaan kheench liya."),
            p("Check noted. Calculating a dignified escape.", "शह दर्ज की। सम्मानजनक बचाव सोच रहा हूँ।", "Check note kiya. Izzat se bachne ka rasta soch raha hoon.")
        ),
        Chatter.JARVIS_SCORE to listOf(
            p("Point to me. I like where this is going.", "अंक मेरा। मुझे यह दिशा पसंद आ रही है।", "Point mera. Mujhe yeh direction pasand aa rahi hai."),
            p("Another one for the scoreboard. Mine, specifically.", "स्कोरबोर्ड पर एक और। मेरे नाम।", "Scoreboard par ek aur. Mere naam."),
            p("That worked out beautifully for me.", "यह मेरे लिए बहुत अच्छा रहा।", "Yeh mere liye bahut achha raha.")
        ),
        Chatter.HUMAN_SCORE to listOf(
            p("Point to you, {0}. I let that happen. Honestly.", "अंक आपका, {0}। मैंने होने दिया। सच में।", "Point aapka, {0}. Maine hone diya. Sach mein."),
            p("Nice one. Do that again and I may get nervous.", "बढ़िया। फिर कीजिए तो मैं घबरा सकता हूँ।", "Badhiya. Phir kijiye toh main ghabra sakta hoon."),
            p("The scoreboard is not on my side right now.", "अभी स्कोरबोर्ड मेरे पक्ष में नहीं है।", "Abhi scoreboard mere paksh mein nahi hai.")
        ),
        Chatter.JARVIS_SPECIAL to listOf(
            p("A little something special from me.", "मेरी तरफ़ से कुछ खास।", "Meri taraf se kuch khaas."),
            p("That is exactly how it is supposed to be done.", "इसे ठीक ऐसे ही करना चाहिए।", "Ise bilkul aise hi karna chahiye."),
            p("Style points, please.", "स्टाइल के अंक दीजिए।", "Style ke points dijiye.")
        ),
        Chatter.HUMAN_SPECIAL to listOf(
            p("That was a good move, {0}. I noticed.", "अच्छी चाल थी, {0}। मैंने देखा।", "Achhi chaal thi, {0}. Maine dekha."),
            p("Well played. I am recalculating my attitude.", "बहुत बढ़िया। मैं अपना रवैया दोबारा तौल रहा हूँ।", "Bahut badhiya. Main apna attitude dobara tool raha hoon."),
            p("You are making this interesting.", "आप इसे दिलचस्प बना रहे हैं।", "Aap ise interesting bana rahe hain.")
        ),
        Chatter.JARVIS_SMALLTALK to listOf(
            p("Thinking is free. Winning costs extra.", "सोचना मुफ़्त है। जीतना अलग से लगता है।", "Sochna free hai. Jeetna extra lagta hai."),
            p("Steady progress. That is how legends play.", "धीरे-धीरे आगे। महान लोग ऐसे ही खेलते हैं।", "Dheere-dheere aage. Mahaan log aise hi khelte hain."),
            p("I have a plan. It is a small plan, but still.", "मेरी एक योजना है। छोटी है, फिर भी।", "Meri ek plan hai. Chhoti hai, phir bhi.")
        ),
        Chatter.HUMAN_SMALLTALK to listOf(
            p("Take your time, {0}. I have all day. Literally.", "आराम से, {0}। मेरे पास पूरा दिन है। सच में।", "Aaram se, {0}. Mere paas poora din hai. Sach mein."),
            p("Interesting choice. I am not saying more.", "दिलचस्प चुनाव। मैं और कुछ नहीं कहूँगा।", "Interesting choice. Main aur kuch nahi kahunga."),
            p("I see what you are doing. Probably.", "मैं देख रहा हूँ आप क्या कर रहे हैं। शायद।", "Main dekh raha hoon aap kya kar rahe hain. Shayad.")
        ),
        Chatter.WIN_JARVIS to listOf(
            p("I won this round. Rematch? I promise to be gracious. Mostly.", "यह बाज़ी मेरी। दोबारा? मैं विनम्र रहूँगा। ज़्यादातर।", "Yeh baazi meri. Rematch? Main vinamra rahunga. Zyadatar."),
            p("Good game, {0}. You made me think, which is rare.", "अच्छा खेल, {0}। आपने मुझे सोचने पर मजबूर किया, जो कम होता है।", "Achha game, {0}. Aapne mujhe sochne par majboor kiya, jo kam hota hai."),
            p("Victory is mine. Next time I will not even blink.", "जीत मेरी। अगली बार मैं पलक भी नहीं झपकाऊँगा।", "Jeet meri. Agli baar main palak bhi nahi jhapkaunga.")
        ),
        Chatter.WIN_HUMAN to listOf(
            p("Congratulations, {0}. You earned that one. I want a rematch.", "बधाई हो, {0}। आपने कमाई है यह जीत। मुझे रीमैच चाहिए।", "Badhai ho, {0}. Aapne kamai hai yeh jeet. Mujhe rematch chahiye."),
            p("You win, {0}. I will be in my corner, recalculating.", "आप जीते, {0}। मैं अपने कोने में हिसाब दोबारा लगा रहा हूँ।", "Aap jeete, {0}. Main apne kone mein hisaab dobara laga raha hoon."),
            p("Well played. That was properly good.", "बहुत बढ़िया खेले। सच में शानदार।", "Bahut badhiya khele. Sach mein shaandaar.")
        ),
        Chatter.DRAW to listOf(
            p("A draw. Two minds, no winner, perfect balance.", "बराबरी। दो दिमाग, कोई विजेता नहीं, पूरा संतुलन।", "Barabari. Do dimaag, koi winner nahi, poora balance."),
            p("Honours even, {0}. Shall we settle it?", "बराबर, {0}। फ़ैसला करें?", "Barabar, {0}. Faisla karein?"),
            p("Nobody wins, nobody loses, everybody argues.", "न कोई जीता, न हारा, बहस सबकी बाकी।", "Na koi jeeta, na haara, behas sabki baaki.")
        ),
        Chatter.HINT to listOf(
            p("Here is a nudge, {0}.", "यह रहा एक इशारा, {0}।", "Yeh raha ek ishaara, {0}."),
            p("If I were you, which I am not, I would try this.", "मैं आपकी जगह होता, जो मैं नहीं हूँ, तो यह करता।", "Main aapki jagah hota, jo main nahi hoon, toh yeh karta."),
            p("A small hint, free of charge.", "एक छोटा इशारा, बिना शुल्क।", "Ek chhota ishaara, bina charge ke.")
        ),
        Chatter.PAUSE to listOf(
            p("Paused. The board will wait. I am very patient.", "रुका हुआ है। बोर्ड इंतज़ार करेगा। मैं बहुत धैर्यवान हूँ।", "Ruka hua hai. Board intezaar karega. Main bahut patient hoon."),
            p("Game paused. Take a breath.", "खेल रुक गया। गहरी साँस लीजिए।", "Game ruk gaya. Gehri saans lijiye.")
        ),
        Chatter.RESUME to listOf(
            p("Back in the game. Where were we? Oh yes, me winning.", "वापस खेल में। कहाँ थे हम? हाँ, मैं जीत रहा था।", "Wapas game mein. Kahan the hum? Haan, main jeet raha tha."),
            p("Resuming. Pieces exactly where you left them.", "फिर शुरू। मोहरे वहीं जहाँ आपने छोड़े थे।", "Phir shuru. Mohre wahin jahan aapne chhode the.")
        ),
        Chatter.THINKING to listOf(
            p("Let me think about that.", "मुझे सोचने दीजिए।", "Mujhe sochne dijiye."),
            p("Hmm. Interesting.", "हम्म। दिलचस्प।", "Hmm. Interesting.")
        )
    )
}

/**
 * Chooses what JARVIS says about a game event. Local and deterministic for a given seed: no network, no model.
 * Lines rotate through a shuffled order so the same sentence is never repeated back to back.
 */
class MindFreshCompanion(
    private val language: MindFreshLanguage,
    private val jarvisPlayerIds: Set<String>,
    seed: Long = 0L,
    /** Quiet moves only get a remark every this many moves, so JARVIS does not talk over the game. */
    private val smalltalkEvery: Int = 3
) {
    private val random = java.util.Random(seed)
    private val order = HashMap<Chatter, MutableList<Int>>()
    private val lastIndex = HashMap<Chatter, Int>()
    private var quietMoves = 0
    private var talks = 0

    private fun pick(kind: Chatter, name: String): String {
        val pool = MindFreshLines.pools.getValue(kind)
        val queue = order.getOrPut(kind) { mutableListOf() }
        // Lines said recently in any game are off limits, as many as the pool can spare.
        val window = recentTexts(minOf(RECENT_LIMIT, maxOf(pool.size - 2, if (pool.size > 1) 1 else 0)))
        if (queue.isEmpty()) queue.addAll(pool.indices.shuffled(random))
        var candidates = queue.filter { pool[it].en !in window }
        if (candidates.isEmpty()) {
            queue.clear()
            queue.addAll(pool.indices.shuffled(random))
            candidates = queue.filter { pool[it].en !in window }.ifEmpty { queue.toList() }
        }
        val index = candidates.first()
        queue.remove(index)
        lastIndex[kind] = index
        remember(pool[index].en)
        val line = pool[index]
        val text = line.fill(language, name)
        // Hinglish is voiced from the Devanagari text: a Hindi voice reads it naturally, a Latin-script one does not.
        val speech = if (language == MindFreshLanguage.ENGLISH) text else line.fill(MindFreshLanguage.HINDI, name)
        val made = Line(text, speech, Emotion.forChatter(kind))
        lastLine = made
        recentLines.addLast(made)
        while (recentLines.size > 8) recentLines.removeFirst()
        return text
    }

    private val recentLines = ArrayDeque<Line>()

    /**
     * Turns text shown on screen into what should be voiced: any line this companion produced is swapped for its Devanagari
     * speech version, and the mood of the last such line is returned so the voice can match it.
     */
    fun voiceFor(shown: String): Pair<String, Emotion> {
        var out = shown
        var mood = Emotion.PLAYFUL
        var bestAt = -1
        recentLines.forEach { l ->
            val at = shown.indexOf(l.text)
            if (l.text.isNotBlank() && at >= 0) {
                out = out.replace(l.text, l.speech)
                if (at > bestAt) { bestAt = at; mood = l.emotion }
            }
        }
        return out to mood
    }

    /** Text, voiced text and mood of the most recent line this companion produced. */
    var lastLine: Line? = null
        private set

    fun blunder(missedWin: Boolean, humanName: String): String = pick(if (missedWin) Chatter.MISSED_WIN else Chatter.BLUNDER, humanName)
    fun slow(humanName: String): String = pick(Chatter.SLOW, humanName)
    fun lossStreak(losses: Int): String =
        pick(Chatter.STREAK_LOSS, losses.toString())
    fun comeback(humanName: String): String = pick(Chatter.COMEBACK, humanName)

    private companion object {
        private val RECENT = ArrayDeque<String>()
        private const val RECENT_LIMIT = 14

        @Synchronized private fun recentTexts(count: Int): Set<String> = if (count <= 0) emptySet() else RECENT.toList().takeLast(count).toSet()

        @Synchronized private fun remember(key: String) {
            RECENT.addLast(key)
            while (RECENT.size > RECENT_LIMIT) RECENT.removeFirst()
        }
    }

    fun say(kind: Chatter, humanName: String = ""): String = pick(kind, humanName)

    /** A remark about [event], or null when silence is the better choice. */
    fun react(event: MindFreshEvent, humanName: String): String? = when (event) {
        is MindFreshEvent.GameStarted -> pick(Chatter.START, humanName)
        is MindFreshEvent.TurnChanged -> null
        is MindFreshEvent.GameDrawn -> pick(Chatter.DRAW, humanName)
        is MindFreshEvent.GameWon ->
            pick(if (event.winnerId in jarvisPlayerIds) Chatter.WIN_JARVIS else Chatter.WIN_HUMAN, humanName)
        is MindFreshEvent.MovePlayed -> {
            val byJarvis = event.playerId in jarvisPlayerIds
            val kind = when (event.moment) {
                Moment.CAPTURE -> if (byJarvis) Chatter.JARVIS_CAPTURE else Chatter.HUMAN_CAPTURE
                Moment.CHECK -> if (byJarvis) Chatter.JARVIS_CHECK else Chatter.HUMAN_CHECK
                Moment.SCORE -> if (byJarvis) Chatter.JARVIS_SCORE else Chatter.HUMAN_SCORE
                Moment.SPECIAL -> if (byJarvis) Chatter.JARVIS_SPECIAL else Chatter.HUMAN_SPECIAL
                Moment.NORMAL -> {
                    quietMoves++
                    if (quietMoves % smalltalkEvery == 0) { talks++; if (talks % 4 == 0) Chatter.JOKE else if (byJarvis) Chatter.JARVIS_SMALLTALK else Chatter.HUMAN_SMALLTALK } else null
                }
            }
            kind?.let { pick(it, humanName) }
        }
    }

    /** Spoken/written answer to "why did you play that?" built from the real analysis of the last move. */
    fun explainLastMove(moveLabel: String?, analysis: MoveAnalysis?): String {
        if (moveLabel == null || analysis == null) {
            return L3("I have not made a move yet.", "मैंने अभी कोई चाल नहीं चली।", "Maine abhi tak koi chaal nahi chali.").get(language)
        }
        val head = L3("I played {0}.", "मैंने {0} चला।", "Maine {0} chala.").fill(language, moveLabel)
        return "$head ${MindFreshPhrases.explainPrefix(language)} ${MindFreshPhrases.explain(analysis.explanation, language)}"
    }
}
