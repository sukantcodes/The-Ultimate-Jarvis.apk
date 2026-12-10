package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.GamePlayer
import com.jarvis.assistant.mindfresh.core.PlayerKind

/**
 * One coach drill in progress, with the game's type parameters hidden so the UI can drive any game.
 * The drill's position, solutions and feedback all come from the real engine through [GameCoach].
 */
class DrillRun internal constructor(
    val gameId: String,
    val drillId: String,
    val level: Int,
    val total: Int,
    val title: String,
    val instruction: String,
    val session: GameSession<*, *>,
    private val judgeFn: (Any?) -> CoachFeedback<*>,
    private val playFn: (Any?) -> Boolean,
    private val demoFn: () -> MoveHighlight<*>?
) {
    /** Judges [move] without playing it. */
    fun judge(move: Any?): CoachFeedback<*> = judgeFn(move)

    /** Plays an accepted move on the drill board so the learner sees the result. */
    fun play(move: Any?): Boolean = playFn(move)

    /** A worked solution with its explanation, or null if the drill has none. */
    fun demonstrate(): MoveHighlight<*>? = demoFn()
}

object CoachDrillRuns {
    private val learner = GamePlayer("you", "You")
    private val opponent = GamePlayer("jarvis", "JARVIS", PlayerKind.JARVIS)

    /** The easiest drill for [gameId] not yet in [completed], or null when finished or the game has no drills. */
    fun next(gameId: String, completed: Set<String>, language: MindFreshLanguage): DrillRun? =
        MindFreshGames.byId(gameId)?.let { build(it, completed, language) }

    private fun <S, M> build(game: MindFreshGame<S, M>, completed: Set<String>, language: MindFreshLanguage): DrillRun? {
        if (!game.coachable) return null
        val coach = GameCoach(game, language)
        val drill = coach.nextDrill(completed) ?: return null
        val session = GameSession(game, GameSetup(game.id, listOf(learner, opponent)), initialState = drill.start())
        @Suppress("UNCHECKED_CAST")
        return DrillRun(
            gameId = game.id,
            drillId = drill.id,
            level = drill.level,
            total = coach.drills.size,
            title = drill.title.get(language),
            instruction = drill.instruction.get(language),
            session = session,
            judgeFn = { m -> coach.judgeDrill(drill, session.state, m as M) },
            playFn = { m -> session.submit(drill.humanId, m as M).accepted },
            demoFn = { coach.demonstrate(drill, session.state) }
        )
    }
}
