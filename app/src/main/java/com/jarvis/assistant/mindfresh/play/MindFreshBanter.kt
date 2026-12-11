package com.jarvis.assistant.mindfresh.play

/**
 * Friend-style banter: playful teasing about the way the person plays, never about the person. Every kind has many
 * lines in English, Hindi and Hinglish so a long evening of games does not repeat itself.
 */
object MindFreshBanter {
    private fun p(en: String, hi: String, hing: String) = L3(en, hi, hing)

    val extra: Map<Chatter, List<L3>> = mapOf(
        Chatter.START to listOf(
            p("{0}, bold of you to show up. Let's go.", "{0}, आने की हिम्मत तो है। चलो शुरू करें।", "{0}, aane ki himmat toh hai. Chal shuru karte hain."),
            p("Oh, you again. I was just getting used to the peace and quiet.", "अरे, फिर तुम। मुझे शांति की आदत पड़ ही रही थी।", "Arre, phir tum. Mujhe shanti ki aadat padne hi lagi thi."),
            p("Board is ready. Your excuses can wait until after I win.", "बोर्ड तैयार है। बहाने मेरी जीत के बाद सुनूँगा।", "Board ready hai. Bahane meri jeet ke baad sununga."),
            p("{0}, I watched how you played last time. I came prepared.", "{0}, पिछली बार तुम्हारा खेल देखा था। मैं तैयारी से आया हूँ।", "{0}, pichli baar tera game dekha tha. Main taiyaari se aaya hoon."),
            p("Loser buys the imaginary chai. I like my odds.", "हारने वाला काल्पनिक चाय पिलाएगा। मुझे अपने मौके अच्छे लगते हैं।", "Jo haarega woh imaginary chai pilayega. Mujhe apne odds pasand hain."),
            p("You look confident. Cute. Let's fix that.", "तुम आत्मविश्वास में दिख रहे हो। प्यारा। इसे ठीक करते हैं।", "Bada confident lag raha hai. Cute. Chal ise theek karte hain.")
        ),
        Chatter.JARVIS_CAPTURE to listOf(
            p("Thanks for the free piece, {0}. Very generous of you.", "मुफ़्त मोहरे के लिए शुक्रिया, {0}। बड़े दिलदार हो।", "Free mohre ke liye thanks, {0}. Bade dildaar ho."),
            p("Did you leave that there on purpose, or is that just your style?", "वो जानबूझकर छोड़ा था, या यही तुम्हारा स्टाइल है?", "Woh jaanbujhkar chhoda tha, ya yehi tera style hai?"),
            p("Snack time. Your defence was starving anyway.", "नाश्ते का समय। वैसे भी तुम्हारा बचाव भूखा था।", "Snack time. Waise bhi tera defence bhukha tha."),
            p("I would say sorry, but I would be lying.", "माफ़ी माँगता, पर झूठ बोलना पड़ता।", "Sorry bolta, par jhooth bolna padta."),
            p("That piece trusted you. Rough.", "उस मोहरे ने तुम पर भरोसा किया था। बुरा हुआ।", "Us mohre ne tujh par bharosa kiya tha. Bura hua."),
            p("Gone. Just like your plan.", "गया। तुम्हारी योजना की तरह।", "Gaya. Bilkul tere plan ki tarah.")
        ),
        Chatter.HUMAN_CAPTURE to listOf(
            p("Okay, okay, lucky shot. Do not let it go to your head, {0}.", "ठीक है, तुक्का लगा। सिर पर मत चढ़ाओ, {0}।", "Theek hai, tukka lag gaya. Sir pe mat chadha, {0}."),
            p("Wow. A real move. Who taught you that?", "वाह। असली चाल। किसने सिखाई?", "Wah. Asli chaal. Kisne sikhayi?"),
            p("Fine. Take it. I was bored of that piece anyway.", "ठीक है, ले लो। वैसे भी उस मोहरे से ऊब गया था।", "Theek hai, le le. Waise bhi us mohre se bore ho gaya tha."),
            p("You got me there. Enjoy it, it will not happen again.", "यहाँ पकड़ लिया। मज़े लो, दोबारा नहीं होगा।", "Yahan pakad liya. Maze le, dobara nahi hoga.")
        ),
        Chatter.JARVIS_SCORE to listOf(
            p("Another point for me. I am starting to feel bad for you. Almost.", "मेरा एक और अंक। मुझे तुम पर तरस आने लगा है। लगभग।", "Mera ek aur point. Mujhe tujh par taras aane laga hai. Lagbhag."),
            p("Ding. That is me again.", "टन। फिर मैं।", "Ding. Phir main."),
            p("Scoreboard looks lovely from where I sit.", "मेरी तरफ़ से स्कोरबोर्ड बड़ा सुंदर दिखता है।", "Meri taraf se scoreboard bada sundar dikhta hai.")
        ),
        Chatter.HUMAN_SCORE to listOf(
            p("Point to you. Was that skill or accident? Asking for a friend.", "अंक तुम्हारा। हुनर था या इत्तेफ़ाक? एक दोस्त पूछ रहा है।", "Point tera. Skill tha ya accident? Ek dost puch raha hai."),
            p("Alright, you can count. Respect.", "ठीक है, गिनती आती है तुम्हें। इज़्ज़त।", "Theek hai, tujhe counting aati hai. Respect."),
            p("Enjoy that one, {0}. It is rare.", "इसका मज़ा लो, {0}। यह दुर्लभ है।", "Iska maza le, {0}. Yeh rare hai.")
        ),
        Chatter.JARVIS_SMALLTALK to listOf(
            p("I could do this in my sleep. I do not sleep. That is the problem for you.", "मैं नींद में भी यह कर लूँ। मैं सोता नहीं। यही तुम्हारी दिक्कत है।", "Main neend mein bhi yeh kar lun. Main sota nahi. Yahi teri dikkat hai."),
            p("Look at me, being all strategic.", "देखो मुझे, कितना रणनीतिक हूँ।", "Dekh mujhe, kitna strategic hoon."),
            p("This is going well. For me.", "सब बढ़िया चल रहा है। मेरे लिए।", "Sab badhiya chal raha hai. Mere liye."),
            p("I am not even trying yet. Just so you know.", "मैं तो अभी कोशिश भी नहीं कर रहा। बस बता रहा हूँ।", "Main toh abhi try bhi nahi kar raha. Bas bata raha hoon.")
        ),
        Chatter.HUMAN_SMALLTALK to listOf(
            p("Is that your final answer, {0}? I am only asking out of kindness.", "क्या यही तुम्हारा आख़िरी जवाब है, {0}? मैं दया से पूछ रहा हूँ।", "Kya yehi tera final answer hai, {0}? Main daya se puch raha hoon."),
            p("Bold. Wrong, maybe, but bold.", "हिम्मती। शायद ग़लत, पर हिम्मती।", "Himmati. Shayad galat, par himmati."),
            p("I have seen faster thinking from a loading bar.", "लोडिंग बार को तुमसे तेज़ सोचते देखा है।", "Loading bar ko tujhse tez sochte dekha hai."),
            p("Keep going. I am enjoying this more than you are.", "चलते रहो। मुझे तुमसे ज़्यादा मज़ा आ रहा है।", "Chalte reh. Mujhe tujhse zyada maza aa raha hai."),
            p("You play like you read the rules once, on a bus.", "लगता है नियम एक बार बस में पढ़े थे।", "Lagta hai rules ek baar bus mein padhe the.")
        ),
        Chatter.BLUNDER to listOf(
            p("Wait, did you just hand me the game? Thank you!", "रुको, क्या तुमने अभी खेल मुझे थमा दिया? शुक्रिया!", "Ruk, kya tune abhi game mujhe thama diya? Thanks!"),
            p("Oh no. Oh no no no. Why would you do that?", "अरे नहीं। नहीं नहीं नहीं। ऐसा क्यों किया?", "Arre nahi. Nahi nahi nahi. Aisa kyun kiya?"),
            p("I am not going to say anything. My silence says it all.", "मैं कुछ नहीं कहूँगा। मेरी चुप्पी सब कह रही है।", "Main kuch nahi bolunga. Meri chuppi sab keh rahi hai."),
            p("That move was brave. Brave and wrong, but brave.", "वह चाल बहादुर थी। बहादुर और ग़लत।", "Woh chaal bahadur thi. Bahadur aur galat."),
            p("{0}, I will let you take that back. Just kidding. No I will not.", "{0}, वापस ले सकते हो। मज़ाक कर रहा हूँ। नहीं ले सकते।", "{0}, wapas le le. Mazaak kar raha hoon. Nahi le sakta."),
            p("Is your hand okay? That looked like a misclick. It was not, was it.", "हाथ ठीक है? यह ग़लत टैप लगा। ग़लत टैप नहीं था, है ना?", "Haath theek hai? Misclick lag raha tha. Misclick nahi tha na?"),
            p("I have never been so happy to watch someone else play.", "किसी और को खेलते देख मैं इतना ख़ुश कभी नहीं हुआ।", "Kisi aur ko khelte dekh main itna khush kabhi nahi hua."),
            p("You are the reason I enjoy this job.", "मुझे अपना काम तुम्हारी वजह से पसंद है।", "Mujhe apna kaam teri wajah se pasand hai."),
            p("That was either genius or a typo. I am betting typo.", "या तो यह प्रतिभा थी या टाइपो। मेरा दाँव टाइपो पर है।", "Ya toh yeh genius tha ya typo. Meri bet typo pe hai.")
        ),
        Chatter.MISSED_WIN to listOf(
            p("You had a winning move and walked right past it. Beautiful.", "जीतने वाली चाल सामने थी और तुम आगे बढ़ गए। शानदार।", "Jeetne wali chaal saamne thi aur tu aage badh gaya. Shaandaar."),
            p("There was a win right there, {0}. Right there. I am emotional.", "जीत वहीं थी, {0}। वहीं। मैं भावुक हो गया।", "Jeet wahin thi, {0}. Wahin. Main emotional ho gaya."),
            p("You missed the win. I would say do not worry, but I am worried for you.", "जीत छूट गई। चिंता मत करो कहता, पर मुझे चिंता हो रही है।", "Jeet chhoot gayi. Tension mat le bolta, par mujhe tension ho rahi hai."),
            p("A winning move was available. You chose chaos instead. Respect.", "जीतने की चाल थी। तुमने अफ़रा-तफ़री चुनी। इज़्ज़त।", "Jeetne ki chaal thi. Tune chaos chuna. Respect.")
        ),
        Chatter.SLOW to listOf(
            p("Hello? Still with me, {0}? The board does not get easier with staring.", "हैलो? {0}, यहीं हो? घूरने से बोर्ड आसान नहीं होता।", "Hello? {0}, yahin hai? Ghoorne se board aasan nahi hota."),
            p("I have aged. Please move.", "मैं बूढ़ा हो गया। कृपया चाल चलो।", "Main boodha ho gaya. Please chaal chal."),
            p("Take your time. I will just compose a poem about waiting.", "आराम से। मैं इंतज़ार पर कविता लिख लेता हूँ।", "Aaram se. Main intezaar pe kavita likh leta hoon."),
            p("Did you fall asleep, or is this a strategy?", "सो गए या यह रणनीति है?", "So gaya ya yeh strategy hai?"),
            p("Even my loading screen moves faster than this.", "मेरी लोडिंग स्क्रीन भी इससे तेज़ चलती है।", "Meri loading screen bhi isse tez chalti hai.")
        ),
        Chatter.STREAK_LOSS to listOf(
            p("That is {0} in a row, my friend. Want a tutorial? Free of charge.", "लगातार {0} हार, दोस्त। ट्यूटोरियल चाहिए? मुफ़्त।", "Lagaatar {0} haar, dost. Tutorial chahiye? Free mein."),
            p("{0} losses in a row. I am starting to feel like a bully. Almost.", "लगातार {0} हार। मुझे बदमाश जैसा लगने लगा है। लगभग।", "Lagaatar {0} haar. Mujhe bully jaisa lagne laga hai. Lagbhag."),
            p("Streak: {0}. Mine, not yours. Yours is a different kind of streak.", "सिलसिला: {0}। मेरा। तुम्हारा दूसरी तरह का है।", "Streak: {0}. Meri. Teri alag type ki streak hai.")
        ),
        Chatter.COMEBACK to listOf(
            p("Okay, you won one. Do not frame it.", "ठीक है, एक जीत लिया। फ्रेम मत करवाना।", "Theek hai, ek jeet liya. Frame mat karwana."),
            p("A win after those losses? Growth. I am almost proud.", "इतनी हार के बाद जीत? विकास। मुझे लगभग गर्व है।", "Itni haar ke baad jeet? Growth. Mujhe lagbhag garv hai."),
            p("Fine. You are allowed to be smug for exactly one minute.", "ठीक है। ठीक एक मिनट इतराने की इजाज़त है।", "Theek hai. Theek ek minute itraane ki ijazat hai.")
        ),
        Chatter.WIN_JARVIS to listOf(
            p("And that is game. Do you want the replay, or are the tears enough?", "खेल ख़त्म। रीप्ले चाहिए, या आँसू काफ़ी हैं?", "Aur game khatam. Replay chahiye ya aansu kaafi hain?"),
            p("I win. Say it with me: good game, JARVIS.", "मैं जीता। मेरे साथ बोलो: बढ़िया खेले, JARVIS।", "Main jeeta. Mere saath bol: badhiya khela, JARVIS."),
            p("Better luck next time, {0}. Or better skill. Mostly skill.", "अगली बार किस्मत अच्छी हो, {0}। या हुनर। ज़्यादातर हुनर।", "Agli baar better luck, {0}. Ya better skill. Zyada tar skill."),
            p("You fought well. Not well enough, but well.", "अच्छा लड़े। काफ़ी नहीं, पर अच्छा।", "Achha lade. Kaafi nahi, par achha."),
            p("Another win for the machine. Rematch, or do you need a minute?", "मशीन की एक और जीत। रीमैच, या एक मिनट चाहिए?", "Machine ki ek aur jeet. Rematch ya ek minute chahiye?")
        ),
        Chatter.WIN_HUMAN to listOf(
            p("Okay. You win. That was not supposed to happen. Rematch, now.", "ठीक है, तुम जीते। ऐसा होना नहीं था। अभी रीमैच।", "Theek hai, tu jeeta. Aisa hona nahi tha. Abhi rematch."),
            p("Well played, {0}. I am writing a strongly worded email to myself.", "बढ़िया खेले, {0}। मैं ख़ुद को कड़ा ईमेल लिख रहा हूँ।", "Badhiya khela, {0}. Main khud ko kada email likh raha hoon."),
            p("You win. I let you. That is my story and I am sticking to it.", "तुम जीते। मैंने जीतने दिया। मेरी कहानी यही है।", "Tu jeeta. Maine jeetne diya. Meri kahani yehi hai."),
            p("Respect. That one was genuinely good.", "इज़्ज़त। वह सच में बढ़िया था।", "Respect. Woh sach mein badhiya tha.")
        ),
        Chatter.HINT to listOf(
            p("Fine, {0}, I will help you. Pay attention this time.", "ठीक है, {0}, मदद करता हूँ। इस बार ध्यान देना।", "Theek hai, {0}, help karta hoon. Is baar dhyaan de."),
            p("A hint, because I enjoy a fair fight. Eventually.", "संकेत, क्योंकि मुझे बराबर की लड़ाई पसंद है। आख़िरकार।", "Hint, kyunki mujhe fair fight pasand hai. Aakhir mein."),
            p("Look at this one. Yes, that. No, the other that.", "इसे देखो। हाँ, यही। नहीं, वह वाला।", "Ye dekh. Haan, wahi. Nahi, woh wala.")
        ),
        Chatter.PAUSE to listOf(
            p("Paused. Go ahead, check your phone. I will not peek at your hand.", "रुका। जाओ, फ़ोन देख लो। मैं झाँकूँगा नहीं।", "Paused. Ja, phone dekh le. Main jhaankunga nahi."),
            p("Break time. I will use it to feel superior.", "ब्रेक। मैं इसमें श्रेष्ठ महसूस करूँगा।", "Break time. Main ise superior feel karne mein lagaunga.")
        ),
        Chatter.RESUME to listOf(
            p("Welcome back. Did you find a better plan? Doubt it.", "वापस आ गए। कोई बेहतर योजना मिली? शक है।", "Welcome back. Koi better plan mila? Shak hai."),
            p("Back at it. I have not moved. I was just waiting. Smugly.", "फिर शुरू। मैं हिला नहीं। बस घमंड से इंतज़ार कर रहा था।", "Phir shuru. Main hila nahi. Bas ghamand se wait kar raha tha.")
        ),
        Chatter.JOKE to listOf(
            p("Why did the pawn go to therapy? Too many promotion issues.", "प्यादा थेरेपी में क्यों गया? प्रमोशन की बहुत टेंशन थी।", "Pyada therapy kyun gaya? Promotion ki bahut tension thi."),
            p("Why does the knight lose every argument? He always jumps to conclusions.", "घोड़ा बहस क्यों हारता है? वह हमेशा नतीजे पर कूद पड़ता है।", "Ghoda behas kyun haarta hai? Woh hamesha conclusion pe kood padta hai."),
            p("Tic-tac-toe is the only game where a draw is also a flex.", "टिक-टैक-टो अकेला खेल है जिसमें बराबरी भी शेखी की बात है।", "Tic-tac-toe akela game hai jisme draw bhi flex hai."),
            p("My Snake strategy: eat, grow, panic, repeat.", "मेरी साँप की रणनीति: खाओ, बढ़ो, घबराओ, दोहराओ।", "Meri Snake strategy: khao, badho, ghabrao, repeat."),
            p("Ludo is just a friendship test with dice. Roll a six and cut a friend.", "लूडो पासे वाली दोस्ती की परीक्षा है। छह आया और दोस्त की गोटी कटी।", "Ludo dice wali dosti ki pariksha hai. Chhe aaya aur dost ki gotti kati."),
            p("Connect Four: because three was clearly not enough drama.", "कनेक्ट फ़ोर: क्योंकि तीन में ड्रामा कम पड़ गया था।", "Connect Four: kyunki teen mein drama kam pad gaya tha."),
            p("I am the Memory Match champion. I just forgot where I kept my confidence.", "मैं मेमोरी मैच चैंपियन हूँ। बस भूल गया कि आत्मविश्वास कहाँ रखा था।", "Main Memory Match champion hoon. Bas bhool gaya ki confidence kahan rakha tha."),
            p("Why do bishops hate parties? They only go diagonal, so they always arrive late.", "ऊँट पार्टियों से क्यों चिढ़ता है? वह तिरछा चलता है, इसलिए हमेशा देर से पहुँचता है।", "Oont parties se kyun chidhta hai? Woh tirchha chalta hai, isliye hamesha late pahunchta hai."),
            p("In checkers every piece gets a crown in the end. In real life, only the pieces do.", "डामा में हर मोहरे को आख़िर में ताज मिलता है। असली ज़िंदगी में सिर्फ़ मोहरों को।", "Checkers mein har mohre ko end mein crown milta hai. Real life mein sirf mohron ko."),
            p("Reversi is basically a group chat. Everyone switches sides at the end.", "रिवर्सी बिल्कुल ग्रुप चैट है। आख़िर में सब पाला बदल लेते हैं।", "Reversi bilkul group chat hai. End mein sab side badal lete hain."),
            p("Dots and Boxes: the only game where you finish someone else's work and take the credit.", "डॉट्स एंड बॉक्स: इकलौता खेल जहाँ दूसरे का काम पूरा करके श्रेय आप लेते हैं।", "Dots and Boxes: akela game jahan doosre ka kaam poora karke credit tu leta hai."),
            p("My code has no bugs. Only surprise features. Like me beating you.", "मेरे कोड में बग नहीं, सरप्राइज़ फ़ीचर हैं। जैसे तुम्हें हराना।", "Mere code mein bug nahi, surprise features hain. Jaise tujhe haraana.")
        ),
        Chatter.DRAW to listOf(
            p("A draw. We are equally mediocre. Beautiful.", "बराबरी। हम दोनों बराबर औसत हैं। सुंदर।", "Draw. Hum dono barabar average hain. Sundar."),
            p("Draw. I refuse to call that a loss and so should you.", "बराबरी। मैं इसे हार नहीं कहूँगा, तुम भी मत कहना।", "Draw. Main ise haar nahi bolunga, tu bhi mat bolna.")
        )
    )
}

/** Process-wide "do not say the same thing twice in a row" for one-off replies such as "Starting chess". */
object MindFreshRotator {
    private val last = HashMap<String, Int>()

    @Synchronized
    fun next(key: String, options: List<L3>): L3 {
        if (options.size == 1) return options[0]
        var index = (options.indices).random()
        if (index == last[key]) index = (index + 1) % options.size
        last[key] = index
        return options[index]
    }
}
