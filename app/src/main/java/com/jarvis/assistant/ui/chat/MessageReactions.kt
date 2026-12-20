package com.jarvis.assistant.ui.chat

import java.util.Locale

/**
 * Picks the emoji Jarvis reacts with on a user message, the way Muse
 * does: the reaction fits what the message actually says, and it is
 * never one fixed emoji per topic — every intent has a small pool and
 * the pick varies message to message (seeded by the turn), while the
 * most recently used emojis are avoided so the same one does not keep
 * landing again and again. A specific thing named in the message wins
 * over a generic task (a poster gets art emojis, cricket gets a bat),
 * and a strong feeling wins over everything.
 *
 * Timing is Muse-style too — never instant. [delayMs] gives each
 * message a natural, slightly varied pause (about 1.5–3.4s after the
 * message lands, as if Jarvis read it first) before the badge pops in
 * on the bubble's bottom-right corner.
 */
object MessageReactions {

    private const val MAX_LENGTH = 220

    private class Rule(val pattern: Regex, val pool: List<String>)

    private fun rule(pattern: String, vararg pool: String) =
        Rule(Regex(pattern), pool.toList())

    /** Strong feelings first — they are what a reaction is really for. */
    private val feelingRules = listOf(
        rule("\\b(thanks|thank you|thankyou|thx|shukriya|dhanyavad|dhanyawad)\\b",
            "❤️", "🙏", "🥰", "💛", "🤗", "✨"),
        rule("\\b(congrats|congratulations|badhai|mubarak|ho gaya|done|complete ho|success|jeet|jeet gaya)\\b",
            "🎉", "🥳", "🏆", "👏", "🎊", "💪"),
        rule("\\b(love you|love it|i love|pasand hai|dil ko laga|dil khush)\\b",
            "❤️", "🥰", "💖", "😍", "🫶", "💕"),
        rule("\\b(awesome|amazing|great job|good job|well done|superb|mast|badhiya|zabardast|fantastic|perfect|excellent|nice work|achha hai|bahut badhiya|kamaal)\\b",
            "🔥", "🤩", "👏", "✨", "💯", "🙌", "😍"),
        rule("\\b(wow|wah|kya baat|incredible|unbelievable|arre wah)\\b",
            "🤩", "😲", "✨", "👀", "🔥", "🙌"),
        rule("\\b(lol|lmao|haha+|hehe+|funny|mazedaar|hansi)\\b|😂|🤣",
            "😂", "🤣", "😄", "🙃", "😆"),
        rule("\\b(sad|dukh|udaas|ro raha|rona|disappointed|nirash|bura lag)\\b|😢|😭",
            "🤗", "🫂", "💙", "🥺", "🌧️"),
        rule("\\b(tired|thak gaya|thak gayi|neend|sleepy|so raha|so ja|aaram)\\b",
            "🌙", "😴", "🛌", "💤", "🤗"),
        rule("\\b(sorry|maaf|my bad|galti ho gayi)\\b",
            "🤗", "🙏", "💛", "🫂", "🥺"),
        rule("\\b(angry|gussa|frustrated|pareshan|tang aa|irritate)\\b",
            "🫂", "🤗", "💙", "🧘", "🌿"),
        rule("\\b(good morning|suprabhat|subah)\\b",
            "☀️", "🌅", "🌞", "☕", "🌻"),
        rule("\\b(good night|shubh ratri)\\b",
            "🌙", "🌌", "💤", "⭐", "🛌"),
        rule("\\b(birthday|janamdin)\\b",
            "🎂", "🎉", "🥳", "🎈", "🎁")
    )

    /** A specific thing named in the message beats a generic task. */
    private val thingRules = listOf(
        rule("\\b(cricket|match|wicket|century|ipl)\\b", "🏏", "🏆", "🔥", "👏"),
        rule("\\b(football|soccer|goal)\\b", "⚽", "🥅", "🔥", "👏"),
        rule("\\b(chai|tea)\\b", "☕", "🫖", "😌", "🌿"),
        rule("\\b(coffee)\\b", "☕", "🤎", "⚡", "😌"),
        rule("\\b(pizza)\\b", "🍕", "😋", "🧀", "🤤"),
        rule("\\b(burger)\\b", "🍔", "😋", "🍟", "🤤"),
        rule("\\b(khana|food|recipe|bhook|dinner|lunch|breakfast)\\b",
            "🍽️", "😋", "👨‍🍳", "🥘", "🤤"),
        rule("\\b(baarish|rain|barsaat)\\b", "🌧️", "☔", "🌈", "💧"),
        rule("\\b(mausam|weather|garmi|sardi|thand)\\b", "🌤️", "🌡️", "🍃", "☀️"),
        rule("\\b(barf|snow)\\b", "❄️", "☃️", "🤍", "🧣"),
        rule("\\b(dog|kutte|puppy)\\b", "🐶", "🐾", "🥰", "🦴"),
        rule("\\b(cat|billi|kitten)\\b", "🐱", "🐾", "🥰", "😺"),
        rule("\\b(car|gaadi)\\b", "🚗", "🛣️", "💨", "🔑"),
        rule("\\b(bike|motorcycle)\\b", "🏍️", "💨", "🛣️", "😎"),
        rule("\\b(flight|plane|hawai jahaz|travel|trip|ghumne|yatra)\\b",
            "✈️", "🧳", "🌍", "🗺️", "📸"),
        rule("\\b(movie|film|cinema)\\b", "🎬", "🍿", "🎥", "⭐"),
        rule("\\b(game|gaming|khel)\\b", "🎮", "🕹️", "🏆", "🔥"),
        rule("\\b(music|song|gaana|gana)\\b", "🎵", "🎶", "🎧", "🎤", "💃"),
        rule("\\b(gym|workout|exercise|fitness)\\b", "💪", "🏋️", "🔥", "🏃"),
        rule("\\b(exam|padhai|study|school|college|homework)\\b",
            "📚", "✏️", "🧠", "🎓", "💪"),
        rule("\\b(paisa|money|rupee|salary|payment)\\b", "💰", "💸", "🪙", "📈"),
        rule("\\b(phone|mobile)\\b", "📱", "📲", "✨", "🔋"),
        rule("\\b(camera|photo kheech|selfie)\\b", "📸", "🤳", "✨", "🌅"),
        rule("\\b(gift|tohfa)\\b", "🎁", "🎀", "🥰", "✨"),
        rule("\\b(phool|flower|gulab)\\b", "🌸", "🌹", "🌻", "💐"),
        rule("\\b(samundar|ocean|beach|nadi)\\b", "🌊", "🏖️", "🐚", "💙"),
        rule("\\b(pahad|mountain)\\b", "⛰️", "🏔️", "🌲", "🥾"),
        rule("\\b(robot|ai|jarvis)\\b", "🤖", "✨", "🧠", "⚡"),
        rule("\\b(time|samay|der ho|late)\\b", "⏰", "⌛", "🕐", "🏃"),
        rule("\\b(health|tabiyat|bimar|doctor|dawai)\\b", "💙", "🌿", "🤗", "🩺"),
        rule("\\b(ghar|home)\\b", "🏠", "🛋️", "💛", "🌿")
    )

    /** What the message asks Jarvis to do, then plain conversation. */
    private val taskRules = listOf(
        rule("\\b(bug|error|crash|fix|theek karo|issue|problem|nahi chal|kaam nahi|lag)\\b",
            "🛠️", "🔧", "🧰", "👀", "💪"),
        rule("\\b(code|coding|program|function|kotlin|python|javascript|app banao|website|compile|build)\\b",
            "💻", "⌨️", "🧑‍💻", "⚙️", "🚀"),
        rule("\\b(image|photo|picture|poster|drawing|tasveer|wallpaper|design)\\b",
            "🎨", "🖌️", "🖼️", "✨", "🌈"),
        rule("\\b(search|dhundho|find|research|pata karo|look up)\\b",
            "🔍", "🧭", "👀", "🕵️", "📡"),
        rule("\\b(write|likho|essay|letter|email|message likh|draft|kavita|poem|kahani)\\b",
            "✍️", "📝", "🖋️", "📄", "💭"),
        rule("\\b(audit|check karo|review|test karo|verify|confirm karo)\\b",
            "🧪", "🔎", "✅", "👀", "📋"),
        rule("\\b(push karo|deploy|release|publish|upload|update karo)\\b",
            "🚀", "📦", "⬆️", "🎉", "✨"),
        rule("\\b(preview|dikhao|show me|bhejo)\\b",
            "👀", "✨", "🖼️", "👉", "🎬"),
        rule("\\b(idea|socha hai|kya khayal|what if|plan)\\b",
            "💡", "🤔", "✨", "🧠", "🌱"),
        rule("\\b(why|kyun|kaise|how does|samjhao|explain|matlab)\\b",
            "🤔", "💡", "🧠", "👀", "📖"),
        rule("\\b(please|kripya|madad|help karo|help me)\\b",
            "🙏", "🤝", "💪", "✨", "🫡"),
        rule("\\b(bye|goodbye|see you|alvida|tata|milte hain)\\b",
            "👋", "🌙", "🤗", "✨", "🫡"),
        rule("\\b(hello|hi+|hey+|heya|hola|namaste|namaskar|kaise ho|kya haal)\\b",
            "👋", "😊", "🙌", "✨", "🤗", "🌞"),
        rule("\\b(ok|okay|theek hai|thik hai|haan|yes|sahi hai|bilkul)\\b",
            "👍", "✅", "🫡", "👌", "🙌"),
        rule("\\b(no|nahi|nhi|mat karo|chhodo|stop|ruko)\\b",
            "👌", "🫡", "👍", "🤝", "🌿")
    )

    /**
     * The reaction emoji for [text], or null when the message should get
     * none. [seed] (the turn id) varies the pick inside the matched pool
     * so similar messages get fresh emojis, and [avoid] (recently used)
     * is skipped whenever the pool has another choice.
     */
    fun pick(text: String, seed: String = "", avoid: Collection<String> = emptyList()): String? {
        val t = text.trim().lowercase(Locale.ROOT)
        if (t.isEmpty() || t.length > MAX_LENGTH) return null
        val matched = feelingRules.firstOrNull { it.pattern.containsMatchIn(t) }
            ?: thingRules.firstOrNull { it.pattern.containsMatchIn(t) }
            ?: taskRules.firstOrNull { it.pattern.containsMatchIn(t) }
            ?: return null
        val pool = matched.pool
        val fresh = pool.filter { it !in avoid }
        val choices = if (fresh.isNotEmpty()) fresh else pool
        // Weighted towards the front of the pool (best fit first), but
        // seeded so the same intent does not always land the same emoji.
        val roll = (hash(seed, t) % (choices.size + 2)).toInt()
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
     * Muse-style reaction timing: a natural reading pause after the
     * message lands, never instant and never the same twice in a row.
     * Deterministic per message id so a re-bind keeps the same moment.
     * Range about 1.5–3.4 seconds.
     */
    fun delayMs(turnId: String, text: String): Long {
        var hash = 1125899906842597L
        for (c in turnId) hash = hash * 31 + c.code
        for (c in text.take(48)) hash = hash * 31 + c.code
        val spread = ((hash ushr 16) and 0x7FF).toLong() // 0..2047
        return 1500L + (spread * 1900L / 2047L)
    }
}
