package com.jarvis.assistant.mindfresh.play

/** Win/loss memory against JARVIS for this app run, so banter can notice streaks and comebacks. */
class MatchHistory {
    var wins = 0; private set
    var losses = 0; private set
    var lossStreak = 0; private set
    var winStreak = 0; private set

    enum class Note { NONE, LOSS_STREAK, COMEBACK }

    /** Records a finished game against JARVIS and says whether it deserves a streak or comeback remark. */
    @Synchronized
    fun record(humanWon: Boolean, humanLost: Boolean): Note {
        if (humanWon) {
            val comeback = lossStreak >= 2
            wins++; winStreak++; lossStreak = 0
            return if (comeback) Note.COMEBACK else Note.NONE
        }
        if (humanLost) {
            losses++; lossStreak++; winStreak = 0
            return if (lossStreak >= 2) Note.LOSS_STREAK else Note.NONE
        }
        return Note.NONE
    }
}
