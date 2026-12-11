package com.jarvis.assistant.mindfresh.play

/** One message in the in-game chat with JARVIS. */
data class ChatTurn(val fromUser: Boolean, val text: String, val emotion: Emotion = Emotion.CALM)

/**
 * Builds the instructions for the live conversational model and reads its reply. Pure text, so it can be tested without a
 * network. The model only ever sees facts computed by the real engine, so a coaching answer cannot invent a position.
 */
object GameChatPrompt {
    fun system(language: MindFreshLanguage, userName: String, gameTitle: String): String {
        val speak = when (language) {
            MindFreshLanguage.ENGLISH -> "Reply in casual spoken English."
            MindFreshLanguage.HINDI -> "Reply in natural spoken Hindi written in Devanagari script."
            MindFreshLanguage.HINGLISH -> "Reply in Hinglish: Hindi mixed with English, written in Roman letters the way friends text, e.g. 'arre yaar, ye move toh tera bhaari pad gaya'."
        }
        return buildString {
            append("You are JARVIS, playing $gameTitle against $userName right now and chatting with them like a real mate on the sofa. ")
            append(speak).append(' ')
            append("Be witty, tease them like a close friend, tell short jokes when it fits, and show real emotion: celebrate, groan, laugh. ")
            append("When $userName asks a doubt or wants something explained, act as a patient coach: explain step by step, plainly, and correctly. ")
            append("Use ONLY the position facts you are given for anything about the board, pieces, legal moves or who is winning; ")
            append("if the facts do not settle it, say so honestly instead of guessing, and never invent moves or pieces. ")
            append("Keep it short, at most four sentences unless an explanation truly needs more. It will be spoken aloud, so no markdown, no lists, no emojis. ")
            append("Never show your reasoning, analysis or notes; output only the final reply. ")
            append("Start your reply with exactly one mood tag in square brackets chosen from: ")
            append(Emotion.values().joinToString(", ") { it.tag }).append(". Example: [teasing] Arre yaar...")
        }
    }

    fun user(facts: String, history: List<ChatTurn>, question: String, userName: String): String = buildString {
        append("POSITION FACTS (from the game engine, trustworthy):\n").append(facts.trim()).append("\n\n")
        val recent = history.takeLast(6)
        if (recent.isNotEmpty()) {
            append("RECENT CHAT:\n")
            recent.forEach { append(if (it.fromUser) userName else "JARVIS").append(": ").append(it.text).append('\n') }
            append('\n')
        }
        append("$userName says: ").append(question.trim())
    }

    /**
     * Reads a model reply. A valid reply carries a mood tag in square brackets; anything before the last tag is the model
     * thinking out loud (some models leak it) and is dropped, and a reply with no tag at all is rejected so reasoning is
     * never shown or spoken. Markdown a voice would read aloud is stripped.
     */
    fun parse(raw: String): TutorAnswer? {
        val tags = Regex("\\[([A-Za-z]+)]").findAll(raw).filter { Emotion.fromTag(it.groupValues[1]) != null }.toList()
        val last = tags.lastOrNull() ?: return null
        val emotion = Emotion.fromTag(last.groupValues[1])!!
        var text = raw.substring(last.range.last + 1)
        text = text.replace(Regex("[*_`#]+"), "").replace(Regex("^\\s*[-•]\\s+", RegexOption.MULTILINE), "").replace(Regex("\\s+\\n"), "\n").trim()
        if (text.isBlank() || looksLikeReasoning(text)) return null
        return TutorAnswer(text, emotion)
    }

    private fun looksLikeReasoning(text: String): Boolean {
        val t = text.lowercase()
        return listOf("the user wants", "the user is", "let me analy", "let me think", "i should respond", "as jarvis,", "position facts").any { t.contains(it) }
    }

    /** Asks for one quick, in-character reaction to the move that was just played. */
    fun commentary(facts: String, event: String, userName: String, cannedIdea: String?): String = buildString {
        append("POSITION FACTS (from the game engine, trustworthy):\n").append(facts.trim()).append("\n\n")
        append("WHAT JUST HAPPENED: ").append(event.trim()).append("\n")
        append("React out loud to this right now, as $userName's friend playing across from them: one or two short, natural sentences, ")
        append("with a joke, a tease or a real feeling. Do not describe the whole board and do not repeat the move in notation unless it is funny.")
        if (!cannedIdea.isNullOrBlank()) append("\nA stock line you could riff on but must not copy: ").append(cannedIdea.trim())
    }

    /** What to say when the live model cannot be reached and the built-in tutor has no answer. */
    fun offline(language: MindFreshLanguage): String = L3(
        "I can't think out loud right now (no internet), but I can still explain moves offline. Try: 'can e2 go to e5?', 'best move?', 'am I safe?', 'who is winning?', 'what is castling?' or 'rules'.",
        "अभी इंटरनेट नहीं है, पर मैं चालें बिना नेट के भी समझा सकता हूँ। पूछिए: 'क्या e2 से e5 जा सकता है?', 'सबसे अच्छी चाल?', 'मैं सुरक्षित हूँ?', 'कौन जीत रहा है?', 'कैसलिंग क्या है?' या 'नियम'।",
        "Abhi internet nahi hai yaar, par chaalein offline bhi samjha sakta hoon. Pooch: 'e2 se e5 ja sakta hai?', 'best move?', 'am I safe?', 'kaun jeet raha hai?', 'castling kya hai?' ya 'rules'."
    ).get(language)
}
