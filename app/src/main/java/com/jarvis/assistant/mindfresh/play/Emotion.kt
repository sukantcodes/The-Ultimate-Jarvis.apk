package com.jarvis.assistant.mindfresh.play

/** How JARVIS feels about what just happened; it shapes the voice delivery and the on-screen mood. */
enum class Emotion(val tag: String, val voiceStyle: String) {
    PLAYFUL("playful", "playfully, with a grin in the voice"),
    SMUG("smug", "smugly and teasingly, clearly enjoying being ahead"),
    TEASING("teasing", "in a cheeky, teasing way, like a friend roasting you"),
    LAUGHING("laughing", "while laughing, amused and delighted"),
    SURPRISED("surprised", "with real surprise and disbelief"),
    IMPRESSED("impressed", "impressed, a little grudging but warm"),
    SHEEPISH("sheepish", "a bit sheepish and good-humoured about losing"),
    EXCITED("excited", "excitedly, with high energy"),
    WARM("warm", "warmly and kindly, like a supportive friend"),
    CALM("calm", "calmly and clearly, like a patient teacher"),
    IMPATIENT("impatient", "impatiently, but in a funny way"),
    SYMPATHETIC("sympathetic", "gently and sympathetically");

    companion object {
        fun fromTag(tag: String?): Emotion? = tag?.trim()?.lowercase()?.let { t -> values().firstOrNull { it.tag == t } }

        fun forChatter(kind: Chatter): Emotion = when (kind) {
            Chatter.START, Chatter.JARVIS_SMALLTALK, Chatter.HUMAN_SMALLTALK -> PLAYFUL
            Chatter.JARVIS_CAPTURE, Chatter.JARVIS_CHECK, Chatter.JARVIS_SCORE, Chatter.WIN_JARVIS -> SMUG
            Chatter.HUMAN_CAPTURE, Chatter.HUMAN_SCORE, Chatter.HUMAN_SPECIAL, Chatter.COMEBACK -> IMPRESSED
            Chatter.HUMAN_CHECK, Chatter.MISSED_WIN -> SURPRISED
            Chatter.JARVIS_SPECIAL -> EXCITED
            Chatter.WIN_HUMAN -> SHEEPISH
            Chatter.DRAW, Chatter.PAUSE, Chatter.THINKING -> CALM
            Chatter.HINT -> WARM
            Chatter.RESUME -> PLAYFUL
            Chatter.BLUNDER, Chatter.JOKE -> LAUGHING
            Chatter.SLOW -> IMPATIENT
            Chatter.STREAK_LOSS -> TEASING
        }
    }
}

/**
 * One thing JARVIS says: [text] is what is shown, [speech] is what is voiced (Hindi and Hinglish are voiced from the
 * Devanagari version so the accent is right), and [emotion] shapes the delivery.
 */
data class Line(val text: String, val speech: String, val emotion: Emotion)
