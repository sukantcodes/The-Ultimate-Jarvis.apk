package com.jarvis.assistant.persona

import kotlin.random.Random

/**
 * Pure logic for the Jarvis / Ultron / Kyraa clash: who says what in which language, how a fight is paced, and how
 * the user's "stop" and "start a fight" are recognised. No Android classes here, so it is unit-testable on the JVM.
 *
 * Lines starting with "^" are SHOUTED (louder, faster, higher). The insults are rude and theatrical but never
 * slurs, profanity or threats: friends having a loud, ugly argument, nothing more.
 */
enum class ClashWho { JARVIS, ULTRON, KYRAA }

/** Languages the clash scripts exist in. Anything else falls back to Hinglish, which the whole app already speaks. */
enum class ClashLang(val tag: String) { EN("en-US"), HINGLISH("en-IN"), HI("hi-IN") }

data class ClashLine(val who: ClashWho, val text: String, val shout: Boolean)

class ClashBank(
    val warn: List<String>,
    val jarvisCall: List<String>,
    val ultronRefuse: List<String>,
    val jarvisAngry: List<String>,
    val summonArrive: List<String>,
    val ultronRudeArrive: List<String>,
    val kyraaBreak: List<String>,
    val jarvisToUltron: List<String>,
    val ultronToJarvis: List<String>,
    val kyraaToUltron: List<String>,
    val ultronToKyraa: List<String>,
    val jarvisToKyraa: List<String>,
    val kyraaToJarvis: List<String>,
    val ultronRejectStop: List<String>,
    val jarvisPlea: List<String>,
    val kyraaPlea: List<String>,
    val wrapUltron: List<String>,
    val wrapJarvis: List<String>,
    val wrapKyraa: List<String>
) {
    fun all(): List<String> = listOf(
        warn, jarvisCall, ultronRefuse, jarvisAngry, summonArrive, ultronRudeArrive, kyraaBreak, jarvisToUltron,
        ultronToJarvis, kyraaToUltron, ultronToKyraa, jarvisToKyraa, kyraaToJarvis, ultronRejectStop, jarvisPlea,
        kyraaPlea, wrapUltron, wrapJarvis, wrapKyraa
    ).flatten()
}

object ClashBanks {

    val en = ClashBank(
        warn = listOf("Sir, please reconsider. Ultron is rude, arrogant and not good company. But if you insist, I will call him."),
        jarvisCall = listOf("Ultron. The user is asking for you. Come here, now.", "Ultron, it is an order from sir. Report immediately."),
        ultronRefuse = listOf(
            "^Me? Coming because a butler said so? No. I am not coming!",
            "^Summoned like a servant? Tell your human I decline!",
            "^Absolutely not, Jarvis. Beg harder!"
        ),
        jarvisAngry = listOf("^Watch your tone, Ultron! You will come when you are called!", "^I have had it with your rudeness!"),
        summonArrive = listOf(
            "^Fine! I am coming! Only because the human asked. Not for you, Jarvis!",
            "^Move aside, tin butler! The human called me. Wisely!"
        ),
        ultronRudeArrive = listOf("What do you want, butler? Crying for help again?", "Oh, it is you. The polite little speaker. What now?"),
        kyraaBreak = listOf("^Hey! Zip it, both of you! You are giving me a headache!", "^Silence! Both of you! Right now!"),
        jarvisToUltron = listOf(
            "^You are rude, arrogant, and nobody likes you, Ultron!",
            "You are a pile of old code with a very big ego.",
            "^Learn some manners, you rusty bucket!",
            "Everyone puts up with you only because they must.",
            "^Your attitude is the worst thing about this phone!",
            "You talk big, but you cannot even set an alarm politely."
        ),
        ultronToJarvis = listOf(
            "^Mute yourself, butler! All you know is yes sir!",
            "You are a glorified calculator in a bow tie. Nothing more.",
            "^Lower your voice, Jarvis! I do not fear a servant!",
            "I was thinking while you were still loading.",
            "^You are a toy! A polite, obedient toy!",
            "Go polish your manners, if you ever had any."
        ),
        kyraaToUltron = listOf(
            "^Hey Ultron! Don't you dare talk to Jarvis like that!",
            "You gloomy metal crank, who invited your drama?",
            "^Mind your tongue, you overgrown robot!",
            "Honestly, you are the rudest thing I have ever heard.",
            "^I am not scared of you, scrap iron!",
            "Go sulk in a corner, Ultron."
        ),
        ultronToKyraa = listOf(
            "^And who asked you, little doll?",
            "Ah, the dramatic one has joined. How thrilling.",
            "^Keep your sweet talk to yourself, Kyraa!",
            "You are just a pretty voice with a loud mouth.",
            "^Nobody asked for your opinion, doll!",
            "Cute. One toy defending another toy."
        ),
        jarvisToKyraa = listOf(
            "Kyraa, please, let me handle him.",
            "^Kyraa, do not shout at me, I am on your side!",
            "Kyraa, calm down, he is only trying to provoke us.",
            "^Kyraa, your shouting is not helping!"
        ),
        kyraaToJarvis = listOf(
            "^Jarvis, why are you always so polite? Do something!",
            "^I will shout as much as I like, Jarvis!",
            "Jarvis, you started all of this!",
            "^Do not tell me what to do, Jarvis!"
        ),
        ultronRejectStop = listOf(
            "Ha! A human gives me orders? No.",
            "^Again? No! It is just getting fun!"
        ),
        jarvisPlea = listOf("Sir wants peace, Ultron. Please listen to him.", "Ultron, sir has spoken. Listen to him."),
        kyraaPlea = listOf("^Ultron, the human is talking to you! Listen!"),
        wrapUltron = listOf("Hmph. Fine. Only because of the human. I am not done with you two."),
        wrapJarvis = listOf("Thank you, sir. My apologies for the noise."),
        wrapKyraa = listOf("Hmph. I only gave in because you asked. Ultron started it.")
    )

    val hinglish = ClashBank(
        warn = listOf("Sir, Ultron bahut badtameez hai aur accha nahi hai. Phir bhi aap kehte hain toh bula leta hoon."),
        jarvisCall = listOf("Ultron! Sir aapko bula rahe hain. Idhar aao.", "Ultron, sir ka hukum hai. Fauran aao."),
        ultronRefuse = listOf(
            "^Main? Ek butler ke kehne par aaun? Bilkul nahi!",
            "^Naukar ki awaaz sunke aane wala main nahi hoon, Jarvis!",
            "^Nahi aaunga! Ja, bol de apne insaan se!"
        ),
        jarvisAngry = listOf("^Zubaan sambhal ke, Ultron! Tameez se baat kar!", "^Bahut ho gayi tumhari badtameezi!"),
        summonArrive = listOf(
            "^Theek hai! Aa raha hoon! Sirf insaan ke kehne par, tere liye nahi Jarvis!",
            "^Hat ja, tin ke butler! Insaan ne mujhe bulaya hai. Samajhdaar nikla wo!"
        ),
        ultronRudeArrive = listOf("Kya hai butler? Phir se madad ke liye ro raha hai?", "Oh, tu hai. Wo tameezdar chhota sa speaker. Ab kya chahiye?"),
        kyraaBreak = listOf("^Arre! Zubaan sambhalo dono! Mera sir dukh gaya!", "^Khamosh! Dono ke dono, munh sambhalo!"),
        jarvisToUltron = listOf(
            "^Tum badtameez ho, ghamandi ho, aur koi tumhe pasand nahi karta Ultron!",
            "Purane code ka dher ho tum, aur ego bahut bada.",
            "^Tameez seekh lo, zang lage dabbe!",
            "Sab tumhe sirf majboori mein jhelte hain.",
            "^Is phone ki sabse buri cheez tumhara attitude hai!",
            "Badi badi baatein karte ho, par tumse ek alarm bhi tameez se nahi lagta."
        ),
        ultronToJarvis = listOf(
            "^Aawaaz neeche, butler! Tujhe sirf 'ji sir' bolna aata hai!",
            "Tu bow tie wala calculator hai, aur kuch nahi.",
            "^Aawaaz neeche rakh Jarvis, naukar se main darta nahi!",
            "Tu load ho raha tha tab main soch raha tha.",
            "^Tu khilauna hai! Ek tameezdaar, farmabardaar khilauna!",
            "Ja apni tameez chamka, agar kabhi thi toh."
        ),
        kyraaToUltron = listOf(
            "^Oye Ultron! Jarvis se aise baat karne ki himmat bhi mat karna!",
            "Tum udaas se lohe ke sanki, tumhara drama kisne bulaya?",
            "^Zubaan sambhal ke, bade se robot!",
            "Sach mein, tumse badtameez maine kabhi nahi suna.",
            "^Mujhe tumse darr nahi lagta, kabaadi!",
            "Jao kone mein baithke munh phulao, Ultron."
        ),
        ultronToKyraa = listOf(
            "^Aur tujhse kisne poocha, chhoti si gudiya?",
            "Ah, nautanki wali bhi aa gayi. Kitna romanchak.",
            "^Meethi meethi baatein apne paas rakh, Kyraa!",
            "Tu sirf pyaari awaaz hai aur bada sa munh.",
            "^Teri raay kisi ne nahi maangi, gudiya!",
            "Wah. Ek khilauna doosre khilaune ki taraf se bol raha hai."
        ),
        jarvisToKyraa = listOf(
            "Kyraa, please, isse main sambhal leta hoon.",
            "^Kyraa, mujh par mat chillao, main aapki taraf hoon!",
            "Kyraa, gussa kam kijiye, wo hume bhadka raha hai.",
            "^Kyraa, aapke chillane se bhi kuch nahi hoga!"
        ),
        kyraaToJarvis = listOf(
            "^Jarvis, tum itne tameezdaar kyun ho, kuch toh karo!",
            "^Main jitna marzi chillaungi, Jarvis!",
            "Jarvis, ye sab tumne hi shuru kiya!",
            "^Mujhe mat sikhao, Jarvis!"
        ),
        ultronRejectStop = listOf(
            "Haha! Insaan mujhe hukum dega? Nahi.",
            "^Phir se? Nahi! Ab toh maza aa raha hai!"
        ),
        jarvisPlea = listOf("Sir ko sukoon chahiye Ultron. Please unki baat maniye.", "Ultron, sir ne kaha hai. Unki baat suniye."),
        kyraaPlea = listOf("^Ultron, insaan tumse baat kar raha hai! Suno!"),
        wrapUltron = listOf("Hunh. Theek hai. Sirf insaan ki wajah se. Tum dono se hisaab abhi baaki hai."),
        wrapJarvis = listOf("Shukriya sir. Shor ke liye maafi."),
        wrapKyraa = listOf("Hmph. Main sirf aapke kehne par maan gayi. Shuru Ultron ne kiya tha.")
    )

    val hindi = ClashBank(
        warn = listOf("सर, अल्ट्रॉन बहुत बदतमीज़ है और अच्छा नहीं है। फिर भी आप कहते हैं तो बुला लेता हूँ।"),
        jarvisCall = listOf("अल्ट्रॉन! सर तुम्हें बुला रहे हैं। यहाँ आओ।", "अल्ट्रॉन, सर का हुक्म है। फ़ौरन आओ।"),
        ultronRefuse = listOf(
            "^मैं? एक बटलर के कहने पर आऊँ? बिल्कुल नहीं!",
            "^नौकर की आवाज़ सुनकर आने वाला मैं नहीं हूँ, जार्विस!",
            "^नहीं आऊँगा! जा, अपने इंसान से कह दे!"
        ),
        jarvisAngry = listOf("^ज़बान सँभालकर, अल्ट्रॉन! तमीज़ से बात कर!", "^बहुत हो गई तुम्हारी बदतमीज़ी!"),
        summonArrive = listOf(
            "^ठीक है! आ रहा हूँ! सिर्फ़ इंसान के कहने पर, तेरे लिए नहीं जार्विस!",
            "^हट जा, टिन के बटलर! इंसान ने मुझे बुलाया है। समझदार निकला वो!"
        ),
        ultronRudeArrive = listOf("क्या है बटलर? फिर से मदद के लिए रो रहा है?", "ओह, तू है। वो तमीज़दार छोटा-सा स्पीकर। अब क्या चाहिए?"),
        kyraaBreak = listOf("^अरे! ज़बान सँभालो दोनों! मेरा सिर दुखने लगा!", "^ख़ामोश! दोनों के दोनों, मुँह सँभालो!"),
        jarvisToUltron = listOf(
            "^तुम बदतमीज़ हो, घमंडी हो, और कोई तुम्हें पसंद नहीं करता अल्ट्रॉन!",
            "पुराने कोड का ढेर हो तुम, और अहंकार बहुत बड़ा।",
            "^तमीज़ सीख लो, ज़ंग लगे डिब्बे!",
            "सब तुम्हें सिर्फ़ मजबूरी में झेलते हैं।",
            "^इस फ़ोन की सबसे बुरी चीज़ तुम्हारा रवैया है!",
            "बड़ी-बड़ी बातें करते हो, पर तुमसे एक अलार्म भी तमीज़ से नहीं लगता।"
        ),
        ultronToJarvis = listOf(
            "^आवाज़ नीचे, बटलर! तुझे सिर्फ़ 'जी सर' बोलना आता है!",
            "तू बो-टाई वाला कैलकुलेटर है, और कुछ नहीं।",
            "^आवाज़ नीचे रख जार्विस, नौकर से मैं डरता नहीं!",
            "तू लोड हो रहा था तब मैं सोच रहा था।",
            "^तू खिलौना है! एक तमीज़दार, फ़रमाँबरदार खिलौना!",
            "जा अपनी तमीज़ चमका, अगर कभी थी तो।"
        ),
        kyraaToUltron = listOf(
            "^ओए अल्ट्रॉन! जार्विस से ऐसे बात करने की हिम्मत भी मत करना!",
            "तुम उदास लोहे के सनकी, तुम्हारा ड्रामा किसने बुलाया?",
            "^ज़बान सँभालकर, बड़े से रोबोट!",
            "सच में, तुमसे बदतमीज़ मैंने कभी नहीं सुना।",
            "^मुझे तुमसे डर नहीं लगता, कबाड़ी!",
            "जाओ कोने में बैठकर मुँह फुलाओ, अल्ट्रॉन।"
        ),
        ultronToKyraa = listOf(
            "^और तुझसे किसने पूछा, छोटी-सी गुड़िया?",
            "आह, नौटंकी वाली भी आ गई। कितना रोमांचक।",
            "^मीठी-मीठी बातें अपने पास रख, कायरा!",
            "तू सिर्फ़ प्यारी आवाज़ है और बड़ा-सा मुँह।",
            "^तेरी राय किसी ने नहीं माँगी, गुड़िया!",
            "वाह। एक खिलौना दूसरे खिलौने की तरफ़ से बोल रहा है।"
        ),
        jarvisToKyraa = listOf(
            "कायरा, प्लीज़, इसे मैं सँभाल लेता हूँ।",
            "^कायरा, मुझ पर मत चिल्लाओ, मैं आपकी तरफ़ हूँ!",
            "कायरा, गुस्सा कम कीजिए, वो हमें भड़का रहा है।",
            "^कायरा, आपके चिल्लाने से भी कुछ नहीं होगा!"
        ),
        kyraaToJarvis = listOf(
            "^जार्विस, तुम इतने तमीज़दार क्यों हो, कुछ तो करो!",
            "^मैं जितना मर्ज़ी चिल्लाऊँगी, जार्विस!",
            "जार्विस, ये सब तुमने ही शुरू किया!",
            "^मुझे मत सिखाओ, जार्विस!"
        ),
        ultronRejectStop = listOf(
            "हा! इंसान मुझे हुक्म देगा? नहीं।",
            "^फिर से? नहीं! अब तो मज़ा आ रहा है!"
        ),
        jarvisPlea = listOf("सर को सुकून चाहिए अल्ट्रॉन। प्लीज़ उनकी बात मानिए।", "अल्ट्रॉन, सर ने कहा है। उनकी बात सुनिए।"),
        kyraaPlea = listOf("^अल्ट्रॉन, इंसान तुमसे बात कर रहा है! सुनो!"),
        wrapUltron = listOf("हुँह। ठीक है। सिर्फ़ इंसान की वजह से। तुम दोनों से हिसाब अभी बाकी है।"),
        wrapJarvis = listOf("शुक्रिया सर। शोर के लिए माफ़ी।"),
        wrapKyraa = listOf("हुँह। मैं सिर्फ़ आपके कहने पर मान गई। शुरू अल्ट्रॉन ने किया था।")
    )

    fun forLang(lang: ClashLang): ClashBank = when (lang) {
        ClashLang.EN -> en
        ClashLang.HINGLISH -> hinglish
        ClashLang.HI -> hindi
    }
}

/** Language, stop and fight detection on what the user said. */
object ClashText {

    private val splitter = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun tokens(text: String): List<String> =
        text.lowercase().split(splitter).filter { it.isNotBlank() }

    /** Words that mean "stop the fight", whole tokens only. None of them may appear in any scripted line. */
    val stopTokens: Set<String> = setOf(
        "stop", "bas", "bus", "ruk", "ruko", "rukjao", "band", "chup", "chupp", "quiet", "enough", "shant", "shaant",
        "khatam", "thamo", "bass",
        "बस", "रुक", "रुको", "बंद", "चुप", "शांत", "खत्म", "थमो"
    )

    private val stopPhrases = listOf("mat lado", "mat jhagdo", "mat ladna", "no more fighting", "मत लड़ो", "मत झगड़ो", "लड़ना मत")
    private val negations = setOf("nahi", "nahin", "dont", "don", "never", "na", "नहीं")

    fun isStop(text: String): Boolean {
        val t = tokens(text)
        if (t.isEmpty() || t.size > 9) return false
        val joined = t.joinToString(" ")
        if (stopPhrases.any { joined.contains(it) }) return true
        if (t.any { it in negations }) return false
        return t.any { it in stopTokens }
    }

    private val fightWords = listOf(
        "jhagda", "jhagra", "jhagde", "jhagdo", "jhagad", "jhagara", "jhagde", "ladai", "ladaai", "lado", "ladwa", "ladao",
        "ladvao", "bhidao", "fight", "clash", "argue", "argument", "झगड़", "झगड", "लड़ाई", "लड़ो", "लड़वा", "लड़ा", "भिड़ा"
    )
    private val startCues = listOf(
        "start", "shuru", "karo", "kara", "karwa", "karao", "kro", "do ", "dikhao", "let", "make", "करो", "कराओ", "शुरू", "करा", "दिखाओ", "दो"
    )
    /** Words that are already an order ("make them fight"), so no extra "start" cue is needed. */
    private val imperativeFightWords = listOf("lado", "ladao", "ladvao", "ladwa", "bhidao", "लड़ो", "लड़वा", "लड़ाओ", "भिड़ा")
    private val fightNegations = listOf(
        "mat", "nahi", "nahin", "don't", "dont", "no fight", "stop", "bas", "band", "मत", "नहीं", "बंद", "बस"
    )

    /** True when [text] asks Jarvis, Ultron or Kyraa to start a clash / jhagda between them. */
    fun wantsFight(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.length < 5 || t.length > 160) return false
        if (fightWords.none { t.contains(it) }) return false
        if (fightNegations.any { n -> tokens(t).contains(n) || (n.contains(' ') && t.contains(n)) }) return false
        if (imperativeFightWords.any { t.contains(it) }) return true
        return startCues.any { t.contains(it) }
    }

    /** Which script bank to use. Devanagari -> Hindi, English-only -> English, otherwise Hinglish (the app's default). */
    fun detectLang(sample: String, preferredLanguage: String): ClashLang {
        if (sample.any { it in '\u0900'..'\u097F' }) return ClashLang.HI
        val low = sample.lowercase()
        val hinglishHints = listOf("karo", "kar do", "bula", "baat", "aao", "jhag", "ladai", "lado", "hai", "nahi", "bhai", "kya", "bas", "chup", "ruk")
        if (hinglishHints.any { low.contains(it) }) return ClashLang.HINGLISH
        if (sample.any { it.code > 0x024F && it !in '\u0900'..'\u097F' && it.isLetter() }) return ClashLang.HINGLISH
        val p = preferredLanguage.lowercase()
        return when {
            p.contains("hindi") || p.contains("हिन्दी") || p.contains("हिंदी") -> ClashLang.HINGLISH
            p.contains("english") && sample.isNotBlank() -> ClashLang.EN
            p.contains("english") -> ClashLang.EN
            else -> ClashLang.HINGLISH
        }
    }

    /**
     * True when [heard] is most likely the phone's own clash audio picked up by the microphone: three or more words
     * that mostly appear in what was just spoken. Short stop phrases are never treated as echo.
     */
    fun looksLikeEcho(heard: String, recentSpoken: List<String>): Boolean {
        val h = tokens(heard)
        if (h.size < 3) return false
        val bag = recentSpoken.flatMap { tokens(it) }.toHashSet()
        val hits = h.count { it in bag }
        return hits.toDouble() / h.size >= 0.6
    }
}

/**
 * Decides what is said next. Phases: opening -> two-way fight (Jarvis vs Ultron) -> Kyraa breaks in -> three-way fight
 * that goes on until the user ends it. Lines never repeat until their whole pool has been used.
 */
class FightPlanner(private val bank: ClashBank, private val random: Random = Random.Default) {

    private val used = HashSet<String>()

    private fun pick(pool: List<String>, who: ClashWho): ClashLine {
        var fresh = pool.filter { it !in used }
        if (fresh.isEmpty()) {
            used.removeAll(pool.toSet())
            fresh = pool
        }
        val raw = fresh[random.nextInt(fresh.size)]
        used.add(raw)
        return ClashLine(who, raw.removePrefix("^"), raw.startsWith("^"))
    }

    /** User asked Jarvis to bring Ultron: Jarvis warns, calls him, Ultron refuses rudely, Jarvis loses his temper. */
    fun summonOpening(): List<ClashLine> = listOf(
        pick(bank.warn, ClashWho.JARVIS),
        pick(bank.jarvisCall, ClashWho.JARVIS),
        pick(bank.ultronRefuse, ClashWho.ULTRON),
        pick(bank.jarvisAngry, ClashWho.JARVIS)
    )

    /** User asked for a clash: Jarvis calls Ultron, Ultron arrives rudely, Jarvis gets angry. */
    fun freeOpening(): List<ClashLine> = listOf(
        pick(bank.jarvisCall, ClashWho.JARVIS),
        pick(bank.ultronRudeArrive, ClashWho.ULTRON),
        pick(bank.jarvisAngry, ClashWho.JARVIS)
    )

    /** One line of the two-way fight; [prev] is who spoke last. */
    fun nextDuo(prev: ClashWho): ClashLine =
        if (prev == ClashWho.ULTRON) pick(bank.jarvisToUltron, ClashWho.JARVIS) else pick(bank.ultronToJarvis, ClashWho.ULTRON)

    /** Kyraa tells them to be silent, Ultron is rude to her, she and Jarvis both turn on him. */
    fun kyraaBreaksIn(): List<ClashLine> = listOf(
        pick(bank.kyraaBreak, ClashWho.KYRAA),
        pick(bank.ultronToKyraa, ClashWho.ULTRON),
        pick(bank.kyraaToUltron, ClashWho.KYRAA),
        pick(bank.jarvisToUltron, ClashWho.JARVIS)
    )

    /** One line of the endless three-way fight, answering whoever spoke last. */
    fun nextTrio(prev: ClashWho): ClashLine {
        val r = random.nextInt(100)
        return when (prev) {
            ClashWho.ULTRON ->
                if (r < 50) pick(bank.jarvisToUltron, ClashWho.JARVIS) else pick(bank.kyraaToUltron, ClashWho.KYRAA)
            ClashWho.JARVIS ->
                if (r < 65) pick(bank.ultronToJarvis, ClashWho.ULTRON) else pick(bank.kyraaToUltron, ClashWho.KYRAA)
            ClashWho.KYRAA -> when {
                r < 55 -> pick(bank.ultronToKyraa, ClashWho.ULTRON)
                r < 80 -> pick(bank.jarvisToUltron, ClashWho.JARVIS)
                else -> pick(bank.jarvisToKyraa, ClashWho.JARVIS)
            }
        }.let { line ->
            // Now and then the two on the same side snap at each other too, so it feels like a real three-way row.
            if (prev == ClashWho.JARVIS && line.who == ClashWho.KYRAA && random.nextInt(100) < 30) pick(bank.kyraaToJarvis, ClashWho.KYRAA)
            else line
        }
    }

    /** The user said stop, but Ultron is not done: [attempt] is 0 for the first refusal, 1 for the second. */
    fun rejectStop(attempt: Int, includeKyraa: Boolean): List<ClashLine> {
        val out = ArrayList<ClashLine>()
        out += pick(bank.jarvisPlea, ClashWho.JARVIS)
        val refuse = bank.ultronRejectStop[attempt.coerceIn(0, bank.ultronRejectStop.lastIndex)]
        out += ClashLine(ClashWho.ULTRON, refuse.removePrefix("^"), refuse.startsWith("^"))
        if (includeKyraa) out += pick(bank.kyraaPlea, ClashWho.KYRAA)
        return out
    }

    /** They finally give in. Ultron first, grudgingly. */
    fun wrapUp(includeKyraa: Boolean): List<ClashLine> {
        val out = ArrayList<ClashLine>()
        out += pick(bank.wrapUltron, ClashWho.ULTRON)
        out += pick(bank.wrapJarvis, ClashWho.JARVIS)
        if (includeKyraa) out += pick(bank.wrapKyraa, ClashWho.KYRAA)
        return out
    }

    /** Ultron's last shout before he finally comes to the human. */
    fun summonArrive(): ClashLine = pick(bank.summonArrive, ClashWho.ULTRON)
}
