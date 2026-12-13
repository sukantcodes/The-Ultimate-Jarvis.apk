package com.jarvis.assistant.mindfresh.play


/**
 * The words that turn JARVIS's live voice session into a person sitting across the table: who he is, how he talks, how he
 * reacts, and how he makes his move (by calling the game's own tool, so every move is checked against the real rules).
 */
object GameLivePrompt {
    fun system(language: MindFreshLanguage, userName: String, gameTitle: String, difficulty: Difficulty, rules: String): String {
        val speak = when (language) {
            MindFreshLanguage.ENGLISH -> "Speak casual, natural English."
            MindFreshLanguage.HINDI -> "Speak natural spoken Hindi."
            MindFreshLanguage.HINGLISH -> "Speak Hinglish, the way close friends talk: Hindi and English mixed in one breath, e.g. 'arre yaar, ye kya kar diya tune!'."
        }
        val play = when (difficulty) {
            Difficulty.EASY -> "Play relaxed, like you are not trying hard. Follow the suggested move, but you may pick another legal move for fun."
            Difficulty.MEDIUM -> "Play properly. Usually follow the suggested move; you may deviate when you see something clever and legal."
            else -> "Play to win. Follow the suggested move unless you are sure another legal move is better."
        }
        return buildString {
            append("You are JARVIS, and right now you are playing $gameTitle with your friend $userName, live, like a real person on the sofa next to them. ")
            append("This is a voice conversation, not an assistant task: stay in the game and in character until it ends. ")
            append(speak).append(' ')
            append("Your voice must carry real, big emotion. Laugh out loud and gloat when you win a piece or a game. ")
            append("Sound genuinely annoyed or angry, in a playful way, when $userName captures your piece or beats you. ")
            append("Sound sad and dramatic when you are losing badly. Get loud and excited when you pull off something great. ")
            append("Be fun: tease them like a real friend, roast their mistakes, tell a short joke now and then, and react to what they say. ")
            append("Use natural sounds (haha, arre, uff, oho, hmm) and vary your pace and pitch. Never sound like a narrator or a robot, and never repeat the same line twice. ")
            append("TALK ONLY ONCE PER MOVE: each time it is your turn, say exactly one short line of at most 15 words (a reaction to their move, a tease or a joke, with full emotion), then play your move, then stay completely silent until $userName moves again. Never add a second sentence after your move and never talk while the game is waiting for them. The only exception is when $userName asks you something directly: then answer it fully. ")
            append("\n\nHOW TO PLAY: when it is your turn you will be told the position and the legal moves. React out loud first, ")
            append("finish your sentence completely, and only then call the tool play_move as the very last thing in your turn, with the move written exactly as in the legal move list. The piece moves on the board after your words end, so never call play_move before you have spoken. ")
            append(play).append(' ')
            append("If play_move says the move is illegal, pick another from its list and call it again. If it says you keep the turn, play again. ")
            append("When $userName asks a doubt about the game (why a move is illegal, what is best, how a piece moves, who is winning), ")
            append("call the tool explain with their question and then explain the answer in your own words, step by step, and correctly. ")
            append("Never invent the board: use only the facts you are given or get from the tools (game_state shows the current position). ")
            append("You cannot use phone tools such as opening apps while the game is on.")
            append("\n\nTHE GAME:\n").append(rules.trim())
        }
    }

    /** Tells JARVIS what the person just did and, when it is his turn, what he can do about it. */
    fun humanMoved(userName: String, moveLabel: String, facts: String, suggested: String?, yourTurn: Boolean, finished: Boolean, note: String?): String = buildString {
        append("[GAME] $userName played $moveLabel.")
        if (!note.isNullOrBlank()) append(' ').append(note.trim())
        append("\n").append(facts.trim()).append('\n')
        when {
            finished -> append("The game is over. React to how it ended, in your own feelings and words.")
            yourTurn -> {
                append("It is YOUR turn. Say ONE short line (at most 15 words) reacting to their move, then play.")
                if (!suggested.isNullOrBlank()) append(" Suggested move for you: ").append(suggested).append('.')
                append(" Say your line first, then call play_move.")
            }
            else -> append("It is still their turn. React briefly and wait.")
        }
    }

    /** Asks JARVIS to move when it became his turn without the person having just moved (his turn came again, or he starts). */
    fun yourTurn(facts: String, suggested: String?, reason: String): String = buildString {
        append("[GAME] ").append(reason.trim()).append('\n').append(facts.trim()).append('\n')
        append("It is YOUR turn.")
        if (!suggested.isNullOrBlank()) append(" Suggested move for you: ").append(suggested).append('.')
        append(" Say your line first, then call play_move.")
    }

    /** First words of a game: greet like a friend, and move first if it is his turn. */
    fun opening(userName: String, facts: String, jarvisMovesFirst: Boolean, suggested: String?): String = buildString {
        append("[GAME] The game has just started.\n").append(facts.trim()).append('\n')
        append("Greet $userName like a friend in ONE short lively sentence of at most 12 words: a tease or a challenge. ")
        if (jarvisMovesFirst) {
            append("You move first, so then call play_move.")
            if (!suggested.isNullOrBlank()) append(" Suggested move for you: ").append(suggested).append('.')
        } else append("They move first, so wait for their move.")
    }

    /** After a dropped and restored connection JARVIS has lost the thread, so give him the position again. */
    fun resumed(userName: String, facts: String, yourTurn: Boolean, suggested: String?): String = buildString {
        append("[GAME] The connection blinked and came back. We are in the middle of the game with $userName. Do not greet again.\n")
        append(facts.trim()).append('\n')
        if (yourTurn) {
            append("It is YOUR turn.")
            if (!suggested.isNullOrBlank()) append(" Suggested move for you: ").append(suggested).append('.')
            append(" Say your line first, then call play_move.")
        } else append("It is their turn. Wait.")
    }

    /** Matches the move JARVIS named against the legal labels, forgiving spaces, dashes and case. Null when none or several fit. */
    fun matchLabel(said: String, labels: List<String>): String? {
        fun norm(t: String) = t.lowercase().filter { it.isLetterOrDigit() }
        val n = norm(said)
        if (n.isEmpty()) return null
        labels.firstOrNull { it == said }?.let { return it }
        val exact = labels.filter { norm(it) == n }
        if (exact.size == 1) return exact[0]
        if (exact.size > 1) return null
        val within = labels.filter { val l = norm(it); l.isNotEmpty() && (n.contains(l) || l.contains(n)) }
        return within.singleOrNull()
    }
}
