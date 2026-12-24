package com.jarvis.assistant.ui.chat

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import com.jarvis.assistant.JarvisApp
import java.util.Locale

/**
 * Picks the emoji Jarvis reacts with on a user message, Muse-style (Fix #63, #64, #64A):
 *
 * - Understands English, Roman Hinglish, and Devanagari Hindi across short AND long messages.
 * - Priority safety order:
 *   1. Death / loss / grief (NEVER gets celebration, joy, laugh, or heart-eyes emojis!).
 *   2. Sadness / pain / apology / anger / illness / tiredness.
 *   3. Negation checks ("nahi", "not", "mat", "नहीं", "मत") so negated statements NEVER trigger thumbs-up or celebration.
 *   4. Celebration / completion / love / joy / gratitude / surprise / laughter / questions.
 * - When unsure, returns `null` (silence is strictly better than a wrong emoji).
 * - Never reacts with thumbs-up to plain "no"/"nahi".
 * - Muse-style light haptic ONLY on special warm/victory emojis (❤️, 🏆, 🎉, etc.), never harsh/long,
 *   and respects both the app's "Emoji vibration" switch (default ON) and the phone's vibration setting.
 */
object MessageReactions {

    /** Matches long messages too — capped generously only against extreme pasted dumps. */
    private const val MAX_ANALYZE_CHARS = 4_000

    private class Rule(val pattern: Regex, val pool: List<String>, val checkNegation: Boolean = false)

    private fun rule(pattern: String, vararg pool: String, checkNegation: Boolean = false) =
        Rule(Regex(pattern), pool.toList(), checkNegation)

    /** Special warm/victory emojis that earn a single gentle Muse-style haptic tick. */
    val HAPTIC_EMOJIS: Set<String> = setOf("❤️", "💕", "💖", "🫶", "🥰", "🎉", "🏆", "🥳")

    /** Emojis strictly forbidden on grief/death/loss messages (enforced in logic & unit tests). */
    val CELEBRATION_OR_LAUGH_EMOJIS: Set<String> = setOf(
        "🎉", "🥳", "🏆", "👏", "🎊", "💪", "😂", "🤣", "😄", "😆", "🔥", "🤩", "💯", "🙌", "🎂", "🎈"
    )

    private val NEGATION_TOKENS = setOf(
        "not", "no", "never", "don't", "dont", "didn't", "didnt", "doesn't", "doesnt",
        "isn't", "isnt", "wasn't", "wasnt", "aren't", "arent", "won't", "wont", "can't", "cant",
        "nahi", "nahin", "nhi", "na", "mat", "naa", "nathi",
        "नहीं", "ना", "मत", "नही"
    )

    /**
     * Hard grief/death/loss detector (English, Roman Hinglish, Devanagari).
     * If matched, celebration / joy / laugh / love-eyes rules are completely blocked.
     */
    private val GRIEF_LOSS_PATTERN = Regex(
        "(?:" +
            "\\b(death|died|die|dying|dead|passed away|pass away|funeral|condolence|condolences|rip|r\\.i\\.p\\.|" +
            "dehant|dehaant|dehanth|nidhan|inteqal|intekal|maut|mout|mritu|mrityu|" +
            "mar gaya|mar gayi|mar gaye|mar gyi|guzar gaya|guzar gayi|guzar gaye|gujar gaya|gujar gayi|gujar gaye|" +
            "nahi raha|nahi rahi|nahi rahe|nhi raha|nhi rahi|nhi rahe|kho diya|kho di|chhod kar chala|chhod kar chali|" +
            "shradhanjali|shok|matam|janaza|antim sanskar)\\b" +
            "|देहांत|निधन|मौत|मृत्यु|मर गया|मर गई|मर गए|गुजर गए|गुज़र गए|गुजर गया|गुजर गई|नहीं रहे|नहीं रहा|नहीं रही|" +
            "खो दिया|श्रद्धांजलि|शोक|दुखद" +
        ")"
    )

    private val GRIEF_POOL = listOf("🫂", "😢", "💙", "🥺")

    /** Pain, sadness, worry, illness, anger, apology — checked BEFORE positive/celebration rules. */
    private val sensitiveRules = listOf(
        rule(
            "\\b(sad|dukh|dukhi|udaas|udas|ro raha|ro rahi|rona|dil toot|breakup|heartbreak|alone|akela|akeli|" +
                "depressed|anxiety|tension|disappointed|nirash|bura lag|dard|takleef|rona aa|bahut bura|mushkil)\\b" +
                "|😢|😭|💔|दुख|दुखी|उदास|रो रहा|रो रही|रोना|दिल टूट|अकेला|निराश|बुरा लग|दर्द|तकलीफ",
            "🫂", "😢", "💙", "🥺"
        ),
        rule(
            "\\b(sorry|maaf|maafi|my bad|galti ho gayi|shama)\\b|माफ़|माफ|माफी|गलती हो गई",
            "🤗", "🙏", "💛", "🫂"
        ),
        rule(
            "\\b(angry|gussa|frustrated|pareshan|tang aa|irritate|nafrat|bakwas|ghatiya)\\b|गुस्सा|परेशान|नफ़रत",
            "🫂", "💙", "🌿"
        ),
        rule(
            "\\b(sick|bimar|beemar|tabiyat|fever|bukhar|hospital|accident|injury|chot|doctor|dawai)\\b|बीमार|बुखार|तबीयत|अस्पताल|चोट",
            "🫂", "💙", "🌿"
        ),
        rule(
            "\\b(tired|thak gaya|thak gayi|neend|sleepy|exhausted|aaram)\\b|थक गया|थक गई|नींद|आराम",
            "🌙", "😴", "🫂"
        )
    )

    /** Strong positive feelings (guarded against negation). */
    private val positiveFeelingRules = listOf(
        rule(
            "\\b(thanks|thank you|thankyou|thx|shukriya|dhanyavad|dhanyawad|aabhar)\\b|शुक्रिया|धन्यवाद|थैंक्स|आभार",
            "🙏", "❤️", "💛",
            checkNegation = false
        ),
        rule(
            "\\b(congrats|congratulations|badhai|mubarak|jeet|jeet gaya|jeet gaye|won|victory|success|successful|" +
                "achieved|selected|promoted|top kiya|first aaya|passed)\\b|बधाई|मुबारक|जीत|सफल|कामयाब|जीत गया",
            "🎉", "🏆", "🥳", "👏",
            checkNegation = true
        ),
        rule(
            "\\b(happy|khush|khushi|khush hu|khush hoon|best day|maza aa gaya)\\b|खुश|खुशी|मज़ा|मजा आ गया",
            "🎉", "😊", "✨",
            checkNegation = true
        ),
        rule(
            "\\b(love you|i love|love it|pyaar|pyar|pasand hai|dil khush|miss you)\\b|प्यार|लव यू|पसंद है|मिस यू",
            "❤️", "🥰", "💖", "🫶",
            checkNegation = true
        ),
        rule(
            "\\b(wow|wah|kya baat|incredible|unbelievable|shocked|hairaan|arre wah|oh god|really\\?)\\b|वाह|हैरान|कमाल|यकीन नहीं",
            "😲", "🤩", "👀",
            checkNegation = true
        ),
        rule(
            "\\b(lol|lmao|haha+|hehe+|funny|joke|mazak|mazaak|mazedaar|hansi)\\b|😂|🤣|मज़ाक|मजाक|हंसी|हाहा",
            "😂", "🤣", "😄",
            checkNegation = true
        ),
        rule(
            "\\b(awesome|amazing|great job|good job|well done|superb|mast|badhiya|zabardast|fantastic|perfect|excellent|nice work|shandar)\\b|शानदार|बढ़िया|जबरदस्त|मस्त",
            "🔥", "👏", "✨", "💯",
            checkNegation = true
        ),
        rule(
            "\\b(birthday|janamdin|happy birthday)\\b|जन्मदिन",
            "🎂", "🎉", "🥳", "🎈"
        ),
        rule(
            "\\b(good morning|suprabhat)\\b|सुप्रभात",
            "☀️", "🌅", "🌻"
        ),
        rule(
            "\\b(good night|shubh ratri)\\b|शुभ रात्रि",
            "🌙", "⭐", "💤"
        )
    )

    /** Specific concrete completion / task cues — strict negation check, NO bare "ho gaya"! */
    private val taskRules = listOf(
        rule(
            "\\b(kaam ho gaya|kaam poora|poora ho gaya|ban gaya|complete ho gaya|task done|all done|finished|fixed|resolved|shipped|deployed)\\b|पूरा हो गया|बन गया|काम हो गया|तैयार हो गया",
            "✅", "👍",
            checkNegation = true
        ),
        rule("\\b(cricket|match|wicket|century|ipl)\\b", "🏏", "🏆", checkNegation = true),
        rule("\\b(football|soccer)\\b", "⚽", "👏", checkNegation = true),
        rule("\\b(chai|tea|coffee)\\b|चाय|कॉफी", "☕", "😌"),
        rule("\\b(pizza|burger|khana|food|biryani|dinner|lunch|breakfast)\\b|खाना|बिरयानी", "🍽️", "😋"),
        rule("\\b(baarish|rain|barsaat)\\b|बारिश", "🌧️", "☔"),
        rule("\\b(bug|error|crash|fix|theek karo|issue|problem|kaam nahi)\\b", "🛠️", "🔧", "👀"),
        rule("\\b(code|coding|program|kotlin|python|javascript|app banao|website|compile|build)\\b", "💻", "⚙️"),
        rule("\\b(image|photo|picture|poster|drawing|tasveer|wallpaper|design)\\b", "🎨", "🖼️"),
        rule("\\b(search|dhundho|find|research|pata karo)\\b", "🔍", "👀"),
        rule("\\b(write|likho|essay|letter|email|draft|kavita|poem|kahani)\\b", "✍️", "📝"),
        rule("\\b(bye|goodbye|see you|alvida|tata|milte hain)\\b", "👋", "🤗"),
        rule("\\b(hello|hi+|hey+|heya|namaste|namaskar|kaise ho|kya haal)\\b|नमस्ते|कैसे हो", "👋", "😊"),
        // Questions only when clearly asking something (never guesses wrong on emotional lines)
        rule("\\?$|\\b(why|kyun|kyu|kaise|how|what|when|where|which|kya|kab|kahan|kaun)\\b|क्यों|कैसे|क्या|कब|कहाँ|कौन", "🤔")
    )

    /** Pure negation/refusal phrases must NOT get a thumbs-up or celebration (silence is better). */
    fun isGriefOrLoss(text: String): Boolean =
        GRIEF_LOSS_PATTERN.containsMatchIn(text.lowercase(Locale.ROOT))

    /** Returns true ONLY for special warm/victory emojis that should trigger a gentle Muse-style haptic. */
    fun shouldVibrateFor(emoji: String?): Boolean = emoji != null && emoji in HAPTIC_EMOJIS

    /**
     * Picks a context-aware emoji for [text] (English, Hinglish, or Devanagari; short OR long),
     * or returns `null` when unsure.
     */
    fun pick(text: String, seed: String = "", avoid: Collection<String> = emptyList()): String? {
        val raw = text.trim()
        if (raw.isEmpty()) return null
        val t = raw.take(MAX_ANALYZE_CHARS).lowercase(Locale.ROOT)

        // 1. ABSOLUTE SAFETY FIRST: grief / death / loss NEVER receives celebration/laugh/hype emojis.
        if (isGriefOrLoss(t)) {
            return chooseFromPool(GRIEF_POOL, seed, t, avoid)
        }

        // 2. Pain, sadness, worry, illness, anger, apology beat positive/task rules.
        sensitiveRules.firstOrNull { matchRule(it, t) }?.let {
            return chooseFromPool(it.pool, seed, t, avoid)
        }

        // 3. Pure negation / short refusal ("nahi", "no", "mat karo") stays silent rather than wrong thumbs-up.
        val strippedWords = t.split(Regex("[\\s.,!?;:]+")).filter { it.isNotEmpty() }
        if (strippedWords.isNotEmpty() && strippedWords.size <= 3 && strippedWords.all { it in NEGATION_TOKENS || it == "karo" || it == "ok" }) {
            return null
        }

        // 4. Positive emotional rules (with negation guard)
        positiveFeelingRules.firstOrNull { matchRule(it, t) }?.let {
            return chooseFromPool(it.pool, seed, t, avoid)
        }

        // 5. Concrete tasks / completions / questions (with negation guard)
        taskRules.firstOrNull { matchRule(it, t) }?.let {
            return chooseFromPool(it.pool, seed, t, avoid)
        }

        // 6. Unsure -> silence is strictly better than a wrong reaction.
        return null
    }

    private fun matchRule(r: Rule, lowerText: String): Boolean {
        val matches = r.pattern.findAll(lowerText)
        for (m in matches) {
            if (!r.checkNegation || !isNegatedAround(lowerText, m.range.first, m.range.last)) {
                return true
            }
        }
        return false
    }

    internal fun isNegatedAround(lowerText: String, matchStart: Int, matchEnd: Int): Boolean {
        val before = lowerText.substring(0, matchStart.coerceIn(0, lowerText.length))
        val after = lowerText.substring((matchEnd + 1).coerceIn(0, lowerText.length))
        // Stop negation scope at clause separators so "not bad, actually congrats!" still works naturally.
        val clauseBefore = before.substringAfterLast('.').substringAfterLast('!').substringAfterLast(',').substringAfterLast('।')
        val prevTokens = clauseBefore.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.takeLast(3)
        if (prevTokens.any { it in NEGATION_TOKENS }) return true
        val clauseAfter = after.substringBefore('.').substringBefore('!').substringBefore(',').substringBefore('।')
        val nextToken = clauseAfter.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        if (nextToken in NEGATION_TOKENS) return true
        return false
    }

    private fun chooseFromPool(
        pool: List<String>,
        seed: String,
        text: String,
        avoid: Collection<String>
    ): String {
        val fresh = pool.filter { it !in avoid }
        val choices = if (fresh.isNotEmpty()) fresh else pool
        val roll = (hash(seed, text) % (choices.size + 2)).toInt()
        val index = when {
            roll < choices.size -> roll
            roll == choices.size -> 0
            else -> minOf(1, choices.size - 1)
        }
        return choices[index]
    }

    private fun hash(seed: String, text: String): Long {
        var h = 1125899906842597L
        for (c in seed) h = h * 31 + c.code
        for (c in text.take(64)) h = h * 31 + c.code
        return (h ushr 16) and 0x7FFFFFFFL
    }

    /**
     * Muse-style reaction timing: natural reading pause (1.5–3.4s), deterministic per message id.
     */
    fun delayMs(turnId: String, text: String): Long {
        var hash = 1125899906842597L
        for (c in turnId) hash = hash * 31 + c.code
        for (c in text.take(48)) hash = hash * 31 + c.code
        val spread = ((hash ushr 16) and 0x7FF).toLong()
        return 1500L + (spread * 1900L / 2047L)
    }

    /**
     * Fires ONE gentle short haptic tick (18ms) ONLY when:
     * 1. [emoji] is in [HAPTIC_EMOJIS]
     * 2. User setting `"Emoji vibration"` is ON (default ON)
     * 3. Phone system haptic feedback setting is enabled
     */
    fun vibrateIfEligible(view: View, emoji: String?) {
        if (!shouldVibrateFor(emoji)) return
        val ctx = view.context ?: return
        val prefEnabled = runCatching {
            JarvisApp.instance.preferences.emojiVibrationEnabled
        }.getOrElse {
            ctx.getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE).getBoolean("emoji_vibration_enabled", true)
        }
        if (!prefEnabled) return
        val sysHaptics = runCatching {
            Settings.System.getInt(ctx.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        }.getOrDefault(true)
        if (!sysHaptics) return

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                if (vibrator != null && vibrator.hasVibrator()) {
                    vibrator.vibrate(VibrationEffect.createOneShot(18L, 90))
                    return
                }
            }
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}
