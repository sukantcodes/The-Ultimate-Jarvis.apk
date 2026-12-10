package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

data class Hint<M>(val move: M, val label: String, val explanation: Explanation)

data class LoggedMove(val playerId: String, val code: String)

/** Plain-data picture of a session. Restoring replays [moves] through the engine, so state can never drift from the rules. */
data class SessionSnapshot(
    val setup: GameSetup,
    val moves: List<LoggedMove>,
    val paused: Boolean
)

/**
 * One running game: owns the immutable engine state, the move log and the structured event context.
 * Contains no Android code and never touches the network; the UI observes [state] and calls [submit]/[jarvisMove].
 */
class GameSession<S, M>(
    val game: MindFreshGame<S, M>,
    val setup: GameSetup,
    val context: MindFreshSessionContext = MindFreshSessionContext(),
    /** Starts from a prepared position instead of a fresh game (coach drills); such sessions are never saved. */
    initialState: S? = null
) {
    var state: S = initialState ?: game.create(setup)
        private set
    val isCustomStart: Boolean = initialState != null
    /** Events produced by the most recent accepted move, in order. */
    var lastEvents: List<MindFreshEvent> = emptyList()
        private set
    var paused: Boolean = false
        private set
    private val log = ArrayList<LoggedMove>()
    private var replaying = false

    val players: List<GamePlayer> get() = setup.players
    val moveCount: Int get() = log.size
    val moves: List<LoggedMove> get() = log.toList()
    val isFinished: Boolean get() = game.engine.status(state) != GameStatus.InProgress
    fun status(): GameStatus = game.engine.status(state)
    /** The last explanation worth showing, e.g. "why JARVIS played that". */
    var lastAnalysis: MoveAnalysis? = null
        private set
    var lastMoveLabel: String? = null
        private set

    init {
        context.record(MindFreshEvent.GameStarted(game.id, setup.players.map { it.displayName }))
    }

    fun currentPlayer(): GamePlayer? =
        game.engine.currentPlayerId(state)?.let { id -> players.firstOrNull { it.id == id } }

    fun isJarvisTurn(): Boolean = !paused && !isFinished && currentPlayer()?.kind == PlayerKind.JARVIS

    fun legalMoves(): List<M> = if (paused) emptyList() else game.engine.legalMoves(state)

    fun pause() { paused = true }
    fun resume() { paused = false }

    /** Applies [move] for [playerId]. A rejected move leaves the session unchanged. */
    fun submit(playerId: String, move: M): GameMoveResult<S> {
        if (paused) return GameMoveResult(state, false, "The game is paused.")
        val before = state
        val result = game.engine.applyMove(before, playerId, move)
        if (!result.accepted) return result
        state = result.newState
        log += LoggedMove(playerId, game.encode(move))
        if (!replaying) record(before, playerId, move, result.newState)
        return result
    }

    private fun record(before: S, playerId: String, move: M, after: S) {
        val player = players.first { it.id == playerId }
        val analysis = game.analyze(before, move, after)
        val label = game.label(before, move)
        lastAnalysis = analysis
        lastMoveLabel = label
        val produced = ArrayList<MindFreshEvent>(2)
        produced += MindFreshEvent.MovePlayed(game.id, playerId, player.displayName, label, analysis.moment)
        when (val st = game.engine.status(after)) {
            is GameStatus.Won -> produced += MindFreshEvent.GameWon(game.id, st.playerId, players.first { it.id == st.playerId }.displayName)
            GameStatus.Draw -> produced += MindFreshEvent.GameDrawn(game.id)
            GameStatus.InProgress -> game.engine.currentPlayerId(after)?.let { next ->
                if (next != playerId) produced += MindFreshEvent.TurnChanged(game.id, next, players.first { it.id == next }.displayName)
            }
        }
        produced.forEach { context.record(it) }
        lastEvents = produced
    }

    /** JARVIS plays one move with the local engine AI. Returns null when it is not JARVIS's turn. */
    fun jarvisMove(): GameMoveResult<S>? {
        if (!isJarvisTurn()) return null
        val id = game.engine.currentPlayerId(state) ?: return null
        val move = game.ai.chooseMove(state, id, setup.difficulty, seedFor()) ?: return null
        return submit(id, move)
    }

    /** A JARVIS move chosen but not yet played, so the search can run off the main thread. */
    data class PlannedMove<M>(val playerId: String, val move: M, val atMoveCount: Int)

    fun planJarvisMove(): PlannedMove<M>? {
        if (!isJarvisTurn()) return null
        val id = game.engine.currentPlayerId(state) ?: return null
        val move = game.ai.chooseMove(state, id, setup.difficulty, seedFor()) ?: return null
        return PlannedMove(id, move, log.size)
    }

    /** Plays a planned move only if nothing changed meanwhile (pause, exit, another move); otherwise returns null. */
    fun applyPlanned(plan: PlannedMove<M>): GameMoveResult<S>? {
        if (log.size != plan.atMoveCount || !isJarvisTurn() || game.engine.currentPlayerId(state) != plan.playerId) return null
        return submit(plan.playerId, plan.move)
    }

    /** Best move for whoever is to play, at full strength, with the reason. Never changes the game. */
    fun hint(): Hint<M>? {
        if (isFinished) return null
        val id = game.engine.currentPlayerId(state) ?: return null
        val move = game.ai.chooseMove(state, id, Difficulty.HARD, seedFor()) ?: return null
        val after = game.engine.applyMove(state, id, move)
        if (!after.accepted) return null
        return Hint(move, game.label(state, move), game.analyze(state, move, after.newState).explanation)
    }

    private fun seedFor(): Long = setup.seed * 1_000_003L + log.size

    fun snapshot(): SessionSnapshot = SessionSnapshot(setup, log.toList(), paused)

    companion object {
        /** Rebuilds a session by replaying the log; returns null if any logged move is no longer legal (corrupt data). */
        fun <S, M> restore(game: MindFreshGame<S, M>, snapshot: SessionSnapshot, context: MindFreshSessionContext = MindFreshSessionContext()): GameSession<S, M>? {
            if (snapshot.setup.gameId != game.id) return null
            val session = runCatching { GameSession(game, snapshot.setup, context) }.getOrNull() ?: return null
            session.replaying = true
            for (entry in snapshot.moves) {
                val move = game.decode(entry.code) ?: return null
                if (!session.submit(entry.playerId, move).accepted) return null
            }
            session.replaying = false
            session.paused = snapshot.paused
            return session
        }

        fun restoreAny(snapshot: SessionSnapshot, context: MindFreshSessionContext = MindFreshSessionContext()): GameSession<*, *>? {
            val game = MindFreshGames.byId(snapshot.setup.gameId) ?: return null
            return restoreTyped(game, snapshot, context)
        }

        private fun <S, M> restoreTyped(game: MindFreshGame<S, M>, snapshot: SessionSnapshot, context: MindFreshSessionContext) =
            restore(game, snapshot, context)
    }
}

/** Text form of a [SessionSnapshot] for SharedPreferences; deliberately not JSON so it runs in plain JVM tests. */
object SessionCodec {
    private const val HEADER = "MF1"

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
    private fun unesc(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                sb.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] })
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    fun encode(snapshot: SessionSnapshot): String = buildString {
        append(HEADER).append('\n')
        append("game\t").append(esc(snapshot.setup.gameId)).append('\n')
        append("diff\t").append(snapshot.setup.difficulty.name).append('\n')
        append("seed\t").append(snapshot.setup.seed).append('\n')
        append("paused\t").append(if (snapshot.paused) 1 else 0).append('\n')
        snapshot.setup.options.forEach { (k, v) -> append("opt\t").append(esc(k)).append('\t').append(v).append('\n') }
        snapshot.setup.players.forEach { append("player\t").append(esc(it.id)).append('\t').append(esc(it.displayName)).append('\t').append(it.kind.name).append('\n') }
        snapshot.moves.forEach { append("move\t").append(esc(it.playerId)).append('\t').append(esc(it.code)).append('\n') }
    }

    /** Returns null for anything malformed rather than throwing. */
    fun decode(text: String): SessionSnapshot? = runCatching {
        val lines = text.split('\n').filter { it.isNotEmpty() }
        if (lines.firstOrNull() != HEADER) return null
        var gameId: String? = null
        var difficulty = Difficulty.MEDIUM
        var seed = 0L
        var paused = false
        val options = LinkedHashMap<String, Int>()
        val players = ArrayList<GamePlayer>()
        val moves = ArrayList<LoggedMove>()
        for (line in lines.drop(1)) {
            val f = line.split('\t')
            when (f[0]) {
                "game" -> gameId = unesc(f[1])
                "diff" -> difficulty = Difficulty.valueOf(f[1])
                "seed" -> seed = f[1].toLong()
                "paused" -> paused = f[1] == "1"
                "opt" -> options[unesc(f[1])] = f[2].toInt()
                "player" -> players += GamePlayer(unesc(f[1]), unesc(f[2]), PlayerKind.valueOf(f[3]))
                "move" -> moves += LoggedMove(unesc(f[1]), unesc(f[2]))
                else -> return null
            }
        }
        SessionSnapshot(GameSetup(gameId ?: return null, players, difficulty, seed, options), moves, paused)
    }.getOrNull()
}
