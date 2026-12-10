package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/** What the chat layer should do with a user message, decided entirely on-device. */
sealed interface SmartPlayIntent {
    data object None : SmartPlayIntent
    data class Start(val gameId: String) : SmartPlayIntent
    /** Open the launcher without picking a game. */
    data object OpenLauncher : SmartPlayIntent
    data object Resume : SmartPlayIntent
    data object Pause : SmartPlayIntent
    data object Exit : SmartPlayIntent
    /** JARVIS offers a game; nothing launches until the user agrees. */
    data class Suggest(val gameId: String, val reply: String) : SmartPlayIntent
    data class Reply(val text: String) : SmartPlayIntent
}

/**
 * Decides when entertainment is welcome. It never calls a model: keyword rules, a cooldown, and memory of what was
 * recently offered. Serious or distressed messages switch suggestions off for a long stretch.
 */
class SmartPlay(
    private val cooldownMessages: Int = 12,
    private val seriousQuietMessages: Int = 40,
    private val recentMemory: Int = 3
) {
    private var messageNumber = 0
    private var lastSuggestionAt = Int.MIN_VALUE / 2
    private var quietUntil = 0
    private var pendingOffer: String? = null
    private var pendingExpiresAt = 0
    private val recentGames = ArrayDeque<String>()
    private var rotation = 0

    val recentlyPlayedOrOffered: List<String> get() = recentGames.toList()

    /** Call when the user actually starts a game, from any entry point. */
    fun noteGameStarted(gameId: String) {
        recentGames.remove(gameId)
        recentGames.addLast(gameId)
        while (recentGames.size > recentMemory) recentGames.removeFirst()
        pendingOffer = null
    }

    fun interpret(rawText: String, language: MindFreshLanguage): SmartPlayIntent {
        messageNumber++
        val text = rawText.trim().lowercase()
        if (text.isEmpty()) return SmartPlayIntent.None

        if (looksSerious(text)) {
            quietUntil = messageNumber + seriousQuietMessages
            pendingOffer = null
            return SmartPlayIntent.None
        }

        // Replying to an offer JARVIS just made.
        val offer = pendingOffer
        if (offer != null && messageNumber <= pendingExpiresAt) {
            if (isYes(text)) { pendingOffer = null; return SmartPlayIntent.Start(offer) }
            if (isNo(text)) {
                pendingOffer = null
                quietUntil = messageNumber + cooldownMessages
                return SmartPlayIntent.Reply(MindFreshSmartPlayLines.declinedLine().get(language))
            }
        }

        if (hasAny(text, EXIT_WORDS)) return if (looksLikeGameCommand(text)) SmartPlayIntent.Exit else SmartPlayIntent.None
        if (hasAny(text, PAUSE_WORDS) && looksLikeGameCommand(text)) return SmartPlayIntent.Pause
        if (hasAny(text, RESUME_WORDS) && looksLikeGameCommand(text)) return SmartPlayIntent.Resume

        val named = gameNamed(text)
        val asksQuestion = QUESTION_STARTS.any { text.startsWith(it) } && !hasAny(text, INVITE_WORDS)
        if (named != null && !asksQuestion && (hasAny(text, PLAY_WORDS) || text.length <= 14)) return SmartPlayIntent.Start(named)
        if (hasAny(text, LAUNCHER_WORDS)) return SmartPlayIntent.OpenLauncher

        if (isBored(text) && text.length <= 90 && messageNumber >= quietUntil &&
            messageNumber - lastSuggestionAt >= cooldownMessages
        ) {
            val game = pickGame(text)
            lastSuggestionAt = messageNumber
            pendingOffer = game
            pendingExpiresAt = messageNumber + 3
            val title = MindFreshGames.byId(game)?.title ?: game
            recentGames.remove(game)
            recentGames.addLast(game)
            while (recentGames.size > recentMemory) recentGames.removeFirst()
            return SmartPlayIntent.Suggest(game, MindFreshSmartPlayLines.offerLine().fill(language, title))
        }
        return SmartPlayIntent.None
    }

    private fun pickGame(text: String): String {
        val candidates = when {
            hasAny(text, QUICK_WORDS) -> listOf("tic_tac_toe", "snake", "memory_match", "connect_four")
            hasAny(text, GROUP_WORDS) -> listOf("ludo", "dots_and_boxes", "memory_match")
            hasAny(text, BRAIN_WORDS) -> listOf("chess", "reversi", "checkers", "connect_four")
            else -> MindFreshGames.all.map { it.id }
        }
        val fresh = candidates.filter { it !in recentGames }.ifEmpty { candidates }
        return fresh[rotation++ % fresh.size]
    }

    private fun gameNamed(text: String): String? = GAME_ALIASES.entries.firstOrNull { (_, names) -> names.any { it in text } }?.key

    private fun isBored(text: String) = hasAny(text, BORED_WORDS)
    private fun isYes(text: String) = text.split(Regex("[\\s,.!]+")).any { it in YES_WORDS }
    private fun isNo(text: String) = text.split(Regex("[\\s,.!]+")).any { it in NO_WORDS }
    private fun looksSerious(text: String) = hasAny(text, SERIOUS_WORDS)
    private fun looksLikeGameCommand(text: String) = hasAny(text, GAME_CONTEXT) || gameNamed(text) != null
    private fun hasAny(text: String, words: List<String>) = words.any { it in text }

    private companion object {
        val GAME_ALIASES: Map<String, List<String>> = linkedMapOf(
            "tic_tac_toe" to listOf("tic tac toe", "tic-tac-toe", "tictactoe", "noughts and crosses", "naughts and crosses"),
            "connect_four" to listOf("connect four", "connect 4", "connect-4", "four in a row"),
            "dots_and_boxes" to listOf("dots and boxes", "dots & boxes", "dots n boxes"),
            "memory_match" to listOf("memory match", "memory game", "card matching", "match the cards"),
            "reversi" to listOf("reversi", "othello"),
            "checkers" to listOf("checkers", "draughts"),
            "chess" to listOf("chess", "shatranj", "शतरंज"),
            "ludo" to listOf("ludo", "लूडो"),
            "snake" to listOf("snake game", "play snake", "saanp", "सांप", "साँप")
        )
        val QUESTION_STARTS = listOf("how", "what", "why", "who", "when", "where", "which", "can you explain", "explain", "rules of", "tell me about", "kaise", "kya", "kyun", "क्या", "कैसे")
        val INVITE_WORDS = listOf("let's", "lets", "chalo", "start", "shuru", "शुरू", "चलो")
        val PLAY_WORDS = listOf("play", "start", "let's", "lets", "chalo", "khel", "खेल", "शुरू", "shuru", "open", "launch", "game")
        val LAUNCHER_WORDS = listOf("mindfresh", "mind fresh", "open games", "show games", "list games", "game menu", "games kholo", "खेल दिखाओ")
        val PAUSE_WORDS = listOf("pause", "hold the game", "ruko", "ruk jao", "रुको")
        val RESUME_WORDS = listOf("resume", "continue the game", "continue game", "wapas khel", "फिर से शुरू", "jaari rakho", "chalu karo")
        val EXIT_WORDS = listOf("quit", "exit", "stop the game", "end the game", "band karo", "game band", "बंद करो")
        val GAME_CONTEXT = listOf("game", "khel", "खेल", "match", "round")
        val BORED_WORDS = listOf(
            "i'm bored", "im bored", "i am bored", "so bored", "bored", "boring", "bore ho", "bore hu", "bore hoon", "bor ho",
            "entertain me", "something fun", "do something fun", "kuch interesting", "kuch fun", "kuch khel", "game khel",
            "timepass", "time pass", "mann nahi lag", "man nahi lag", "kuch karne ko nahi", "nothing to do",
            "बोर", "कुछ खेल", "मन नहीं लग", "टाइमपास"
        )
        val QUICK_WORDS = listOf("quick", "short", "2 minute", "two minute", "five minute", "5 minute", "jaldi", "thoda sa", "छोटा")
        val GROUP_WORDS = listOf("friends", "family", "with everyone", "dost", "parivar", "sab ke saath", "दोस्त")
        val BRAIN_WORDS = listOf("brain", "think", "strategy", "challenge", "smart", "dimag", "दिमाग")
        val YES_WORDS = setOf("yes", "yeah", "yep", "sure", "ok", "okay", "alright", "haan", "han", "haa", "chalo", "theek", "thik", "ji", "हाँ", "हां", "चलो", "ठीक")
        val NO_WORDS = setOf("no", "nope", "nah", "later", "nahi", "nahin", "naa", "mat", "नहीं", "बाद")
        val SERIOUS_WORDS = listOf(
            "suicide", "kill myself", "end my life", "want to die", "self harm", "self-harm", "depress", "anxiety attack",
            "panic attack", "abuse", "assault", "emergency", "ambulance", "hospital", "passed away", "funeral", "died",
            "cancer", "diagnos", "grief", "heartbroken", "lost my job", "laid off", "can't breathe", "cant breathe",
            "urgent", "police", "accident", "overdose",
            "mar jaun", "marna chahta", "marna chahti", "jaan de", "khudkushi", "aatmahatya", "अस्पताल", "आत्महत्या",
            "मर गया", "मर गई", "निधन", "दुर्घटना", "अवसाद", "haspatal", "accident ho", "nidhan"
        )
    }
}

object MindFreshSmartPlayLines {
    val offer = L3(
        "Feeling bored? How about a quick round of {0}? Just say yes and I will set it up.",
        "बोर हो रहे हैं? {0} की एक बाज़ी हो जाए? बस हाँ कहिए, मैं तैयार कर देता हूँ।",
        "Bore ho rahe ho? {0} ki ek baazi ho jaye? Bas haan bolo, main set kar deta hoon."
    )
    val declined = L3(
        "No problem. I will stay quiet about games for a while.",
        "कोई बात नहीं। कुछ देर खेल की बात नहीं करूँगा।",
        "Koi baat nahi. Kuch der game ki baat nahi karunga."
    )
    val started = L3("Starting {0}. Good luck!", "{0} शुरू कर रहा हूँ। शुभकामनाएँ!", "{0} shuru kar raha hoon. All the best!")
    val resumed = L3("Resuming your game.", "आपका खेल फिर शुरू कर रहा हूँ।", "Aapka game phir shuru kar raha hoon.")
    val paused = L3("Game paused. Say resume when you are ready.", "खेल रुका हुआ है। तैयार हों तो 'resume' कहिए।", "Game ruka hua hai. Ready ho toh 'resume' boliye.")
    val exited = L3("Game closed. Back to normal.", "खेल बंद हो गया। अब सामान्य बातचीत।", "Game band ho gaya. Ab normal baat-cheet.")
    val noActive = L3("There is no game running right now.", "अभी कोई खेल नहीं चल रहा।", "Abhi koi game nahi chal raha.")
    val opening = L3("Opening MindFresh.", "MindFresh खोल रहा हूँ।", "MindFresh khol raha hoon.")

    private fun l(en: String, hi: String, hing: String) = L3(en, hi, hing)

    private val offerVariants = listOf(
        offer,
        l("Bored already? How about a round of {0}? Say yes and I will set it up. I might even go easy.", "इतनी जल्दी बोर? {0} की एक बाज़ी? हाँ कहो, मैं लगा देता हूँ। शायद हल्का खेलूँ।", "Itni jaldi bore? {0} ki ek baazi? Haan bol, main laga deta hoon. Shayad halka khelun."),
        l("You look like you need a distraction. {0}? I promise to only mildly destroy you.", "लगता है ध्यान बँटाना है। {0}? वादा, हल्का-सा ही हराऊँगा।", "Lagta hai distraction chahiye. {0}? Promise, bas halka sa haraunga."),
        l("Want to settle who is smarter? {0}. Say yes.", "तय करें कौन ज़्यादा समझदार है? {0}। हाँ बोलो।", "Decide karein kaun zyada smart hai? {0}. Haan bol."),
        l("Honestly, a quick {0} would fix your mood. Yes?", "सच कहूँ तो {0} की एक बाज़ी से मूड ठीक हो जाएगा। हाँ?", "Sach bolun toh {0} ki ek baazi se mood theek ho jayega. Haan?")
    )
    private val declinedVariants = listOf(
        declined,
        l("Fine, no games. I will sulk quietly.", "ठीक है, खेल नहीं। मैं चुपचाप मुँह फुला लेता हूँ।", "Theek hai, game nahi. Main chupchaap muh phula leta hoon."),
        l("Your loss. Literally, it would have been.", "तुम्हारा नुक़सान। हारते ही तो।", "Tera loss. Waise haarta hi tu."),
        l("Okay okay, boring mode on. Tell me if you change your mind.", "ठीक है, बोरिंग मोड चालू। मन बदले तो बताना।", "Okay okay, boring mode on. Mann badle toh bata dena.")
    )
    private val startedVariants = listOf(
        started,
        l("{0}, coming right up. Try not to embarrass yourself.", "{0} आ रहा है। शर्मिंदा होने की कोशिश मत करना।", "{0} aa raha hai. Sharminda hone ki koshish mat karna."),
        l("Opening {0}. Hope you stretched your fingers.", "{0} खोल रहा हूँ। उँगलियाँ खींच ली हैं ना?", "{0} khol raha hoon. Ungliyan stretch kar li na?"),
        l("{0} it is. Bring your best. You will need it.", "{0} ही सही। अपना सबसे अच्छा लाओ। ज़रूरत पड़ेगी।", "{0} hi sahi. Apna best la. Zaroorat padegi."),
        l("Setting up {0}. Winner brags, loser gets my sympathy.", "{0} लगा रहा हूँ। जीतने वाला शेखी बघारेगा, हारने वाले को मेरी सहानुभूति।", "{0} laga raha hoon. Jeetne wala shekhi maarega, haarne wale ko meri sympathy.")
    )
    private val resumedVariants = listOf(
        resumed,
        l("Back to your game. I kept the board warm.", "आपके खेल पर वापस। मैंने बोर्ड गर्म रखा।", "Tere game pe wapas. Maine board garam rakha."),
        l("Resuming. You were losing, if I remember correctly.", "फिर शुरू। मुझे याद है तुम हार रहे थे।", "Phir shuru. Mujhe yaad hai tu haar raha tha."),
        l("Welcome back. Pieces are exactly where you left them. Sadly for you.", "वापसी पर स्वागत। मोहरे वहीं हैं जहाँ छोड़े थे। तुम्हारा दुर्भाग्य।", "Welcome back. Mohre wahin hain jahan chhode the. Tere liye sad.")
    )
    private val openingVariants = listOf(
        opening,
        l("Opening MindFresh. Pick your poison.", "MindFresh खोल रहा हूँ। अपना ज़हर चुन लो।", "MindFresh khol raha hoon. Apna zehar chun le."),
        l("MindFresh, on the way. Nine games, zero excuses.", "MindFresh आ रहा है। नौ खेल, कोई बहाना नहीं।", "MindFresh aa raha hai. Nau games, zero bahane.")
    )

    fun offerLine(): L3 = MindFreshRotator.next("offer", offerVariants)
    fun declinedLine(): L3 = MindFreshRotator.next("declined", declinedVariants)
    fun startedLine(): L3 = MindFreshRotator.next("started", startedVariants)
    fun resumedLine(): L3 = MindFreshRotator.next("resumed", resumedVariants)
    fun openingLine(): L3 = MindFreshRotator.next("opening", openingVariants)
}
