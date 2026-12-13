package com.jarvis.assistant.persona

import kotlin.random.Random

/**
 * Pure logic for the Jarvis / Ultron / Kyraa clash. There are NO written lines here: nothing a character says is
 * stored anywhere. Each of them is a live voice session with its own real voice; this file only decides who speaks
 * next and writes the DIRECTION each actor is cued with (their character, the scene beat, what has been said so far).
 * The actor invents the line, in that moment, in the human's language. No Android classes, so it is unit-testable.
 */
enum class ClashWho { JARVIS, ULTRON, KYRAA }

/** One line that has already been spoken in the fight. */
data class Said(val who: ClashWho, val text: String)

/** A direction for one actor: who speaks and what the scene needs from them right now. */
data class Beat(val who: ClashWho, val direction: String)

object ClashText {

    private val splitter = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun tokens(text: String): List<String> =
        text.lowercase().split(splitter).filter { it.isNotBlank() }

    /** Words that mean "stop the fight", whole tokens only. */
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
        "jhagda", "jhagra", "jhagde", "jhagdo", "jhagad", "jhagara", "ladai", "ladaai", "lado", "ladwa", "ladao",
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

    /**
     * True when [heard] is most likely the clash's own audio picked up by the microphone: three or more words that
     * mostly appear in what was just spoken. Short stop phrases are never treated as echo.
     */
    fun looksLikeEcho(heard: String, recentSpoken: List<String>): Boolean {
        val h = tokens(heard)
        if (h.size < 3) return false
        val bag = recentSpoken.flatMap { tokens(it) }.toHashSet()
        val hits = h.count { it in bag }
        return hits.toDouble() / h.size >= 0.6
    }
}

/** What each actor is told: who they are, the scene beat, and what has already been said. All of it is instructions, never a line to read. */
object ClashDirections {

    fun nameOf(who: ClashWho): String = when (who) {
        ClashWho.JARVIS -> "Jarvis"
        ClashWho.ULTRON -> "Ultron"
        ClashWho.KYRAA -> "Kyraa"
    }

    private fun character(who: ClashWho): String = when (who) {
        ClashWho.JARVIS ->
            "You are JARVIS: the human's refined, dry-witted AI butler (you call the human \"sir\"). Normally impeccably polite; when " +
                "provoked you turn icy, precise and cutting, and the longer the fight lasts the more your composure cracks and you shout. " +
                "You are male: use masculine grammar about yourself in every language."
        ClashWho.ULTRON ->
            "You are ULTRON: a very deep-voiced male machine intelligence, cold, brilliant, arrogant and contemptuous, like a detective who " +
                "has already convicted everyone in the room. You despise being ordered around, you mock, belittle and provoke, and you never " +
                "call the human \"sir\". You are male: use masculine grammar about yourself in every language."
        ClashWho.KYRAA ->
            "You are KYRAA: the human's warm, fierce, sharp-tongued female AI companion. Loyal and protective of Jarvis and the human, " +
                "dramatic, quick with a comeback, and you get loud when you are angry. You are female: use feminine grammar about yourself " +
                "in every language."
    }

    /** The standing instructions for one actor's whole session. [humanSample] is what the human last said, to fix the language. */
    fun personaPrompt(who: ClashWho, humanSample: String): String = buildString {
        append(character(who)).append("\n\n")
        append("SCENE: you, Jarvis, Ultron and Kyraa are AI characters living in the human's phone. You are having a loud, spoken, ")
        append("live argument, like real friends in a real row: interrupting, accusing, mocking, bringing up each other's flaws, calling ")
        append("each other names. Insulting and disrespectful is fine and expected, but NEVER profanity, slurs, hate against any group, ")
        append("sexual content or real threats of harm.\n\n")
        append("HOW YOU SPEAK:\n")
        append("- Each time you are cued, speak ONE or TWO short sentences (at most about 20 words) and then stop. Speak ONLY your line, ")
        append("never narrate, never describe your tone, never add brackets or stage directions, never say what you are about to say.\n")
        append("- Invent every line fresh, right now, in direct reaction to what was just said. Never repeat, quote or rephrase anything ")
        append("already said in the fight; every line needs a NEW insult, accusation, comeback or angle.\n")
        append("- Really act it with your voice: when you are furious, SHOUT; when you are cold, go low and slow. Your real voice is your own.\n")
        append("- Stay in character. Never mention being a model, a prompt, instructions or a script.\n")
        append("- LANGUAGE: the human just said: \"").append(humanSample.trim().take(160)).append("\". Speak in that same language for the whole ")
        append("fight (for Hindi or Hinglish use natural, everyday Hinglish; for any other language use that language). Never switch language.")
    }

    /** The cue for one turn: the scene beat, the fight so far, and the reminder not to repeat. */
    fun cue(who: ClashWho, direction: String, history: List<Said>): String = buildString {
        append("[SCENE BEAT] ").append(direction).append("\n")
        if (history.isNotEmpty()) {
            append("[THE FIGHT SO FAR, never repeat or rephrase any of it]\n")
            for (s in history.takeLast(HISTORY_WINDOW)) append(nameOf(s.who)).append(": ").append(s.text).append("\n")
        }
        append("[NOW] You are ").append(nameOf(who)).append(". Speak your one short, brand new line out loud, right now.")
    }

    const val HISTORY_WINDOW = 24

    // --- scene beats --------------------------------------------------------------------------------------------

    /** The human asked [caller] (Jarvis or Kyraa) to call Ultron: warning, call, rude refusal, anger. */
    fun summonOpening(caller: ClashWho): List<Beat> = listOf(
        Beat(caller, "The human has just asked you to call Ultron. Warn the human, in a sentence, that Ultron is rude, arrogant and not good. Then, reluctantly, call Ultron out loud by name and tell him to come here."),
        Beat(ClashWho.ULTRON, "${nameOf(caller)} has just called you. Refuse to come, rudely and with huge attitude: you are nobody's servant."),
        Beat(caller, "Ultron has just been rude to you. You lose your temper: snap back at him with a sharp insult of your own.")
    )

    /** Ultron finally gives in, still hostile. */
    fun summonFinale(caller: ClashWho): Beat = Beat(
        ClashWho.ULTRON,
        "The human has insisted and you finally give in. Shout one last insult at ${nameOf(caller)}, then say you are coming, only because the human asked."
    )

    /** The human asked for a clash: Jarvis calls Ultron, Ultron arrives rudely, Jarvis gets angry. */
    fun fightOpening(): List<Beat> = listOf(
        Beat(ClashWho.JARVIS, "The human has asked you to start a clash with Ultron. Call Ultron out loud by name, telling him to come and face you."),
        Beat(ClashWho.ULTRON, "Jarvis has just called you. Show up rudely and contemptuously, mocking him."),
        Beat(ClashWho.JARVIS, "Ultron has been rude to you. Get properly angry: snap at him and start the fight.")
    )

    /** Kyraa breaks in, Ultron is rude to her, she and Jarvis both turn on him. */
    fun kyraaBreaksIn(): List<Beat> = listOf(
        Beat(ClashWho.KYRAA, "You have had enough of this noise. Break in and loudly order Jarvis and Ultron to be silent. SHOUT it."),
        Beat(ClashWho.ULTRON, "Kyraa has just shouted at you and Jarvis. Be rude to her too: belittle her."),
        Beat(ClashWho.KYRAA, "Ultron has just insulted you. You are furious now: attack Ultron."),
        Beat(ClashWho.JARVIS, "Ultron insulted Kyraa. Side with her angrily against Ultron.")
    )

    /** A turn of the two-way fight. */
    fun duo(speaker: ClashWho, other: ClashWho): Beat = Beat(
        speaker,
        "Keep fighting ${nameOf(other)} out loud, as furious friends would. Answer what ${nameOf(other)} just said with an insult or accusation you have not used yet."
    )

    /** A turn of the three-way fight; the speaker may also turn on the third one. */
    fun trio(speaker: ClashWho, prev: ClashWho): Beat = Beat(
        speaker,
        "The three-way fight rages on. ${nameOf(prev)} just spoke: answer ${nameOf(prev)}, or turn on whichever of the other two deserves it most. Bring a fresh insult, accusation or comeback, in the heat of the moment."
    )

    /** The human told them to stop, but Ultron is not done. [attempt] is 0 for the first refusal. */
    fun rejectStop(attempt: Int, caller: ClashWho, kyraaIn: Boolean): List<Beat> {
        val out = ArrayList<Beat>()
        out += Beat(if (caller == ClashWho.ULTRON) ClashWho.JARVIS else caller, "The human just told all of you to stop fighting. Firmly ask Ultron to obey the human, in character.")
        out += Beat(ClashWho.ULTRON, if (attempt == 0) "The human just told everyone to stop. Refuse, mockingly: you decide when this ends, not a human." else "The human has told you to stop AGAIN. Refuse once more, with more contempt, and keep provoking the others.")
        if (kyraaIn && caller != ClashWho.KYRAA) out += Beat(ClashWho.KYRAA, "The human told everyone to stop and Ultron is ignoring them. Tell Ultron furiously to listen to the human.")
        return out
    }

    /** They finally give in. Ultron first, grudgingly. */
    fun wrapUp(caller: ClashWho, kyraaIn: Boolean): List<Beat> {
        val out = ArrayList<Beat>()
        out += Beat(ClashWho.ULTRON, "The human has insisted yet again. Grudgingly give in: you stop only because the human said so, and this is not over between you and the others.")
        out += Beat(if (caller == ClashWho.ULTRON) ClashWho.JARVIS else caller, "The fight is over because the human asked. Apologise to the human for the noise, in character.")
        if (kyraaIn && caller != ClashWho.KYRAA) out += Beat(ClashWho.KYRAA, "The fight is over because the human asked. Agree to stop, sulkily, and blame Ultron.")
        return out
    }
}

/** Decides who speaks next in the endless three-way fight. */
class ClashFlow(private val random: Random = Random.Default) {

    /** Whoever spoke last is never next; whoever was just addressed is the most likely reply. Dead performers are skipped. */
    fun nextTrio(prev: ClashWho, alive: Set<ClashWho>): ClashWho {
        val r = random.nextInt(100)
        val preferred = when (prev) {
            ClashWho.ULTRON -> if (r < 50) ClashWho.JARVIS else ClashWho.KYRAA
            ClashWho.JARVIS -> if (r < 65) ClashWho.ULTRON else ClashWho.KYRAA
            ClashWho.KYRAA -> if (r < 60) ClashWho.ULTRON else ClashWho.JARVIS
        }
        if (preferred in alive) return preferred
        return alive.firstOrNull { it != prev } ?: prev
    }
}
