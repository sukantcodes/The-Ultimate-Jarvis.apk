package com.jarvis.assistant.mindfresh.play.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.mindfresh.core.GamePlayer
import org.json.JSONObject
import com.jarvis.assistant.mindfresh.core.GameStatus
import com.jarvis.assistant.mindfresh.core.PlayerKind
import com.jarvis.assistant.mindfresh.play.*
import com.jarvis.assistant.mindfresh.play.data.PlayStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PlayScreen { LAUNCHER, GAME, COACH }

/**
 * Owns the running game so it survives rotation. All rules, AI and teaching come from the pure engine layer; this class
 * only sequences them in time (JARVIS thinking, Snake ticks, memory-card reveal) and exposes plain fields for the UI.
 */
class PlayViewModel(app: Application) : AndroidViewModel(app) {
    val store = PlayStore(app)
    /** Bumped on every visible change; the Activity re-renders when it moves. */
    val revision = MutableStateFlow(0)

    var screen = PlayScreen.LAUNCHER; private set
    var session: GameSession<*, *>? = null; private set
    var drill: DrillRun? = null; private set
    var overlay = BoardOverlay(); private set
    var bubble: String = ""; private set
    var thinking = false; private set
    /** The running conversation with JARVIS about this game. */
    val chat = mutableListOf<ChatTurn>()
    var asking = false; private set
    var pendingPromotion: List<Any>? = null; private set
    var drillSolved = false; private set
    var drillFinished = false; private set

    private var selected: Int? = null
    private var hint: BoardOverlay? = null
    private var reveal: Set<Int> = emptySet()
    private var locked = false
    private var jarvisJob: Job? = null
    private var snakeJob: Job? = null
    private var pendingDirection: SnakeDirection? = null
    private var buddy: MindFreshCompanion? = null
    private var lastJarvisLabel: String? = null
    private var lastHumanLabel: String? = null
    private var live: GameLiveVoice? = null
    private var liveOpened = false
    private var livePromptedAt = -1
    private val liveSaid = StringBuilder()
    private val userSaid = StringBuilder()
    /** The person wants JARVIS live on the line during games (the default); the mic button turns it off. */
    var liveWanted = true; private set
    var liveStatus = LiveStatus.OFF; private set
    var liveError: String? = null; private set
    enum class LiveStatus { OFF, CONNECTING, LIVE }
    private var commentJob: Job? = null
    private var lastJarvisAnalysis: MoveAnalysis? = null
    private var lastSetup: GameSetup? = null
    private var slowJob: Job? = null
    private var lastSlowRoastAt = 0L
    private var lastRoastAtMove = -10
    private var resultRecorded = false
    var voiceProblem: VoiceProblem? = null; private set
    var voiceDetail: String? = null; private set
    private val speaker = PlaySpeaker(app) { p, why -> if (p != voiceProblem || why != voiceDetail) { voiceProblem = p; voiceDetail = why; revision.value = revision.value + 1 } }

    val language: MindFreshLanguage
        get() = MindFreshLanguage.fromSetting(runCatching { JarvisApp.instance.preferences.language }.getOrNull())

    private val userName: String
        get() = runCatching { JarvisApp.instance.preferences.userName }.getOrNull().orEmpty().ifBlank { PlayText.you.get(language) }

    private fun bump() { revision.value = revision.value + 1 }

    private fun say(text: String, speak: Boolean = false) {
        bubble = text
        if (speak) speakLine(text)
    }

    // ---- navigation ---------------------------------------------------------------------------------------------

    fun openLauncher() {
        stopLoops()
        stopLive(keepWanted = true)
        saveIfNeeded()
        session = null; drill = null; screen = PlayScreen.LAUNCHER
        overlay = BoardOverlay(); bubble = ""; thinking = false
        bump()
    }

    fun buildPlayers(game: MindFreshGame<*, *>, versusJarvis: Boolean, count: Int): List<GamePlayer> {
        val n = if (game.engine.maximumPlayers == 1) 1 else count.coerceIn(game.engine.minimumPlayers, game.engine.maximumPlayers)
        val humanName = userName
        return List(n) { i ->
            val jarvisSeat = versusJarvis && i > 0
            when {
                n == 1 -> GamePlayer("p1", humanName)
                jarvisSeat -> GamePlayer(if (i == 1) "jarvis" else "jarvis$i", if (i == 1) "JARVIS" else "JARVIS $i", PlayerKind.JARVIS)
                else -> GamePlayer("p${i + 1}", if (i == 0) humanName else "${PlayText.you.get(language)} ${i + 1}")
            }
        }
    }

    fun startGame(gameId: String, versusJarvis: Boolean, count: Int, difficulty: Difficulty) {
        val game = MindFreshGames.byId(gameId) ?: return
        store.difficulty = difficulty
        val setup = GameSetup(gameId, buildPlayers(game, versusJarvis, count), difficulty, System.nanoTime())
        lastSetup = setup
        store.clearSession(gameId)
        begin(MindFreshGames.start(setup), announceStart = true)
    }

    fun restart() { lastSetup?.let { startGame(it.gameId, it.players.any { p -> p.kind == PlayerKind.JARVIS }, it.players.size, it.difficulty) } }

    /** Loads the saved game for [gameId] and carries on; returns false when nothing usable is saved. */
    fun resumeGame(gameId: String): Boolean {
        val snapshot = store.loadSession(gameId) ?: return false
        val restored = GameSession.restoreAny(snapshot) ?: run { store.clearSession(gameId); return false }
        lastSetup = snapshot.setup
        restored.resume()
        begin(restored, announceStart = false)
        say(L3("Welcome back. Your game is where you left it.", "वापसी पर स्वागत। आपका खेल वहीं है जहाँ छोड़ा था।", "Welcome back. Aapka game wahin hai jahan chhoda tha.").get(language))
        bump()
        return true
    }

    private fun begin(s: GameSession<*, *>, announceStart: Boolean) {
        stopLoops()
        drill = null
        session = s; screen = PlayScreen.GAME
        selected = null; hint = null; reveal = emptySet(); locked = false; pendingPromotion = null
        lastJarvisLabel = null; lastJarvisAnalysis = null; pendingDirection = null; resultRecorded = false; lastRoastAtMove = -10
        chat.clear(); asking = false
        buddy = MindFreshCompanion(language, s.players.filter { it.kind == PlayerKind.JARVIS }.map { it.id }.toSet(), s.setup.seed, smalltalkEvery = 1)
        if (announceStart) say(buddy!!.say(Chatter.START, userName), speak = true) else bubble = ""
        refreshOverlay()
        stopLive(keepWanted = true)
        afterChange()
        if (liveWanted) startLive()
    }

    /** Leaves the board. A finished or custom game is discarded; an unfinished one stays saved for "Resume". */
    fun exitGame() = openLauncher()

    fun onBackground() {
        stopLive(keepWanted = true)
        val s = session ?: return
        if (screen == PlayScreen.GAME && !s.isFinished) { s.pause(); saveIfNeeded() }
        stopLoops()
        speaker.stop()
        bump()
    }

    fun togglePause() {
        val s = session ?: return
        if (s.isFinished) return
        if (s.paused) { s.resume(); say(buddy?.say(Chatter.RESUME, userName).orEmpty(), speak = true) } else { s.pause(); say(buddy?.say(Chatter.PAUSE, userName).orEmpty(), speak = true); saveIfNeeded() }
        refreshOverlay(); afterChange(save = false)
    }

    private fun saveIfNeeded() {
        val s = session ?: return
        if (screen != PlayScreen.GAME || s.isCustomStart) return
        if (s.isFinished) store.clearSession(s.game.id) else store.saveSession(s.snapshot())
    }

    private fun stopLoops() { jarvisJob?.cancel(); jarvisJob = null; snakeJob?.cancel(); snakeJob = null; slowJob?.cancel(); slowJob = null; thinking = false }

    // ---- turn flow ----------------------------------------------------------------------------------------------

    private fun humanTurn(s: GameSession<*, *>) = !s.paused && !s.isFinished && !locked && s.currentPlayer()?.kind == PlayerKind.HUMAN

    private fun refreshOverlay() {
        val s = session ?: return
        val base = if (humanTurn(s)) BoardInput.overlayFor(s, selected) else BoardOverlay()
        val h = hint
        overlay = base.copy(
            hintFrom = h?.hintFrom, hintTo = h?.hintTo, hintEdge = h?.hintEdge, reveal = reveal
        )
        if (selected != null && overlay.selected == null) selected = null
    }

    private fun afterChange(save: Boolean = true) {
        val s = session ?: return
        refreshOverlay()
        if (save) saveIfNeeded()
        bump()
        if (screen == PlayScreen.GAME) {
            if (s.game.realtime) startSnakeLoop(s) else { scheduleJarvis(s); armSlowTimer(s) }
        }
    }

    fun onTap(tap: BoardTap) {
        val s = session ?: return
        if (screen == PlayScreen.COACH) { onDrillTap(tap); return }
        if (!humanTurn(s)) { if (!s.isFinished && !s.paused && s.currentPlayer()?.kind == PlayerKind.JARVIS) say(PlayText.notYourTurn.get(language)); bump(); return }
        val result = BoardInput.resolve(s, tap, selected)
        when {
            result.move != null -> playHuman(s, result.move)
            result.choices.isNotEmpty() -> { pendingPromotion = result.choices; bump() }
            else -> {
                selected = result.selected
                hint = null
                if (selected != null && store.coachAssist) explainSelection(s, selected!!)
                refreshOverlay(); bump()
            }
        }
    }

    fun choosePromotion(index: Int) {
        val s = session ?: return
        val move = pendingPromotion?.getOrNull(index) ?: return
        pendingPromotion = null
        playHuman(s, move)
    }

    fun cancelPromotion() { pendingPromotion = null; bump() }

    fun roll() {
        val s = session ?: return
        if (humanTurn(s) && s.legalMoves().contains(LudoMove.Roll)) playHuman(s, LudoMove.Roll)
    }

    val canRoll: Boolean get() = session?.let { it.game.id == "ludo" && humanTurn(it) && it.legalMoves().contains(LudoMove.Roll) } ?: false

    private fun playHuman(s: GameSession<*, *>, move: Any) {
        val player = s.currentPlayer() ?: return
        val facingJarvis = s.players.any { it.kind == PlayerKind.JARVIS }
        val feedback = if (store.coachAssist && !s.game.realtime) judgeTyped(s, player.id, move) else null
        val tactical = if (facingJarvis && !s.game.realtime) runCatching { tacticalTyped(s, player.id, move) }.getOrNull() else null
        val r = submitTyped(s, player.id, move)
        if (!r.accepted) { say(r.message.orEmpty()); bump(); return }
        selected = null; hint = null
        slowJob?.cancel()
        var line: String? = null
        if (tactical != null && !s.isFinished && s.moveCount - lastRoastAtMove >= 3) {
            line = buddy?.blunder(tactical == Verdict.MISSED_WIN, player.displayName)
            if (line != null) lastRoastAtMove = s.moveCount
        }
        if (line == null) line = s.lastEvents.firstNotNullOfOrNull { buddy?.react(it, player.displayName) }
        val finishNote = noteFinish(s, player.displayName)
        val spoken = listOfNotNull(line, finishNote).joinToString(" ")
        val shown = listOfNotNull(feedback?.message, line, finishNote).joinToString("\n")
        lastHumanLabel = s.lastMoveLabel
        say(shown)
        if (!facingJarvis && !s.isFinished && !s.game.realtime && spoken.isBlank()) liveComment(s, "", "${player.displayName} just played ${s.lastMoveLabel.orEmpty()}.")
        else speakLine(spoken)
        holdMemoryMismatch(s)
        if (liveReady() && !s.game.realtime) liveAfterHumanMove(s, player.displayName, tactical)
        afterChange()
    }

    private fun speakLine(text: String, mood: Emotion? = null) {
        if (!store.voiceCommentary || text.isBlank() || liveReady()) return
        val (voiced, lineMood) = buddy?.voiceFor(text) ?: (text to Emotion.CALM)
        runCatching { speaker.speak(voiced, language, mood ?: lineMood) }
    }

    /** On the first look at a finished game against JARVIS: remember the result and return a streak/comeback remark. */
    private fun noteFinish(s: GameSession<*, *>, humanName: String): String? {
        if (!s.isFinished || resultRecorded || s.players.none { it.kind == PlayerKind.JARVIS }) return null
        resultRecorded = true
        val winner = (s.status() as? GameStatus.Won)?.playerId?.let { id -> s.players.firstOrNull { it.id == id } }
        val note = history.record(humanWon = winner?.kind == PlayerKind.HUMAN, humanLost = winner?.kind == PlayerKind.JARVIS)
        return when (note) {
            MatchHistory.Note.LOSS_STREAK -> buddy?.lossStreak(history.lossStreak)
            MatchHistory.Note.COMEBACK -> buddy?.comeback(humanName)
            MatchHistory.Note.NONE -> null
        }
    }

    /** If the person sits on a move too long, JARVIS teases them once, at most every minute and a half. */
    private fun armSlowTimer(s: GameSession<*, *>) {
        slowJob?.cancel()
        if (screen != PlayScreen.GAME || s.game.realtime || !humanTurn(s) || s.players.none { it.kind == PlayerKind.JARVIS }) return
        val atMove = s.moveCount
        slowJob = viewModelScope.launch {
            delay(30_000)
            val now = System.currentTimeMillis()
            if (session === s && s.moveCount == atMove && humanTurn(s) && now - lastSlowRoastAt > 90_000) {
                lastSlowRoastAt = now
                val line = buddy?.slow(userName) ?: return@launch
                say(line); speakLine(line); bump()
            }
        }
    }

    private fun holdMemoryMismatch(s: GameSession<*, *>) {
        val st = s.state as? MemoryMatchState ?: return
        val pair = st.lastMismatch ?: return
        reveal = setOf(pair.first, pair.second)
        locked = true
        viewModelScope.launch {
            delay(1200)
            reveal = emptySet(); locked = false
            refreshOverlay(); bump()
            scheduleJarvis(s)
        }
    }

    private fun scheduleJarvis(s: GameSession<*, *>) {
        if (jarvisJob?.isActive == true || !s.isJarvisTurn()) return
        jarvisJob = viewModelScope.launch {
            while (isActive && session === s && screen == PlayScreen.GAME && s.isJarvisTurn()) {
                thinking = true; bump()
                var engineStepped = false
                if (liveReady()) {
                    // The real JARVIS decides: he is told it is his turn and plays by calling play_move.
                    if (livePromptedAt != s.moveCount) {
                        livePromptedAt = s.moveCount
                        liveSend(GameLivePrompt.yourTurn(GameTutor(language).facts(s), suggestedLabel(s), "It is your move."))
                    }
                    val startCount = s.moveCount
                    val deadline = System.currentTimeMillis() + 60_000L
                    while (isActive && session === s && s.moveCount == startCount && s.isJarvisTurn() && liveReady() && System.currentTimeMillis() < deadline) delay(200)
                    if (session !== s) break
                    if (s.moveCount != startCount) continue
                    if (!s.isJarvisTurn()) break
                    engineStepped = true
                } else delay(650)
                while (locked) delay(100)
                val plan = withContext(Dispatchers.Default) { planTyped(s) }
                if (plan == null || session !== s) break
                val result = applyPlanTyped(s, plan) ?: break
                if (!result.accepted) break
                if (engineStepped) liveSend("[GAME] You ran out of time, so the engine played ${s.lastMoveLabel.orEmpty()} for you. React in one short line.")
                thinking = false
                lastJarvisLabel = s.lastMoveLabel; lastJarvisAnalysis = s.lastAnalysis
                val reaction = s.lastEvents.firstNotNullOfOrNull { buddy?.react(it, userName) }
                val finishNote = noteFinish(s, userName)
                val canned = listOfNotNull(reaction, finishNote).joinToString(" ")
                if (finishNote != null || s.isFinished || s.game.realtime) { if (canned.isNotBlank()) say(canned, speak = true) }
                else liveComment(s, canned, "JARVIS just played ${s.lastMoveLabel.orEmpty()}" + (lastHumanLabel?.let { " in reply to $userName's $it" } ?: "") + ".")
                hint = null
                holdMemoryMismatch(s)
                refreshOverlay(); saveIfNeeded(); bump()
            }
            thinking = false
            refreshOverlay(); bump()
            armSlowTimer(s)
        }
    }


    // ---- the real, live JARVIS on the line ------------------------------------------------------------------------

    fun liveReady(): Boolean = live?.isReady() == true && session?.game?.realtime == false
    fun liveActive(): Boolean = live?.isActive() == true

    private fun liveSend(text: String): Boolean = live?.send(text) == true

    /** Starts the live voice. Returns "MIC_PERMISSION" when the microphone must be allowed first, another message on failure. */
    fun startLive(): String? {
        val s = session ?: return null
        if (screen != PlayScreen.GAME || s.game.realtime || s.players.none { it.kind == PlayerKind.JARVIS }) return null
        if (live?.isActive() == true) return null
        liveWanted = true
        val lv = GameLiveVoice(getApplication<Application>(), liveHost)
        val prompt = GameLivePrompt.system(language, userName, s.game.title, s.setup.difficulty, TutorRules.overview(s.game.id).get(language))
        val err = lv.start(prompt)
        if (err != null) {
            liveError = if (err == "MIC_PERMISSION") null else err
            liveStatus = LiveStatus.OFF
            bump()
            return err
        }
        live = lv; liveOpened = false; livePromptedAt = -1; liveError = null; liveStatus = LiveStatus.CONNECTING
        liveSaid.clear(); userSaid.clear()
        speaker.stop()
        bump()
        return null
    }

    fun stopLive(keepWanted: Boolean = false) {
        if (!keepWanted) liveWanted = false
        live?.stop(); live = null
        liveStatus = LiveStatus.OFF
        bump()
    }

    fun onForeground() {
        if (liveWanted && screen == PlayScreen.GAME && live == null) startLive()
    }

    private val liveHost = object : GameLiveVoice.Host {
        override fun onReady(ready: Boolean, status: String) {
            liveStatus = when {
                ready -> LiveStatus.LIVE
                status.startsWith("CONNECT") || status.startsWith("CONFIG") -> LiveStatus.CONNECTING
                else -> LiveStatus.OFF
            }
            val s = session
            if (ready && s != null && screen == PlayScreen.GAME) {
                val facts = GameTutor(language).facts(s)
                val yourTurn = s.isJarvisTurn()
                if (yourTurn) livePromptedAt = s.moveCount
                val text = if (!liveOpened) GameLivePrompt.opening(userName, facts, yourTurn, if (yourTurn) suggestedLabel(s) else null)
                else GameLivePrompt.resumed(userName, facts, yourTurn, if (yourTurn) suggestedLabel(s) else null)
                liveOpened = true
                liveSend(text)
                scheduleJarvis(s)
            }
            bump()
        }
        override fun onToolCall(name: String, args: JSONObject): JSONObject = handleLiveTool(name, args)
        override fun onAssistantText(chunk: String) { liveSaid.append(chunk); bubble = liveSaid.toString().trim(); bump() }
        override fun onUserText(chunk: String) { userSaid.append(chunk) }
        override fun onTurnDone() {
            userSaid.toString().trim().takeIf { it.isNotEmpty() }?.let { chat.add(ChatTurn(true, it)) }
            liveSaid.toString().trim().takeIf { it.isNotEmpty() }?.let { chat.add(ChatTurn(false, it, Emotion.PLAYFUL)); bubble = it }
            userSaid.clear(); liveSaid.clear()
            bump()
        }
        override fun onProblem(message: String) { liveError = message; bump() }
    }

    private fun handleLiveTool(name: String, args: JSONObject): JSONObject {
        val s = session ?: return JSONObject().put("error", "No game is open.")
        return when (name) {
            "play_move" -> liveApplyMove(s, args.optString("move"))
            "explain" -> {
                val q = args.optString("question")
                val a = runCatching { GameTutor(language).answer(s, q) { null } }.getOrNull()
                JSONObject().put("answer", a?.text ?: "The engine has no ready-made answer for that. Use game_state and the rules you know; do not invent anything.")
            }
            else -> JSONObject().put("state", GameTutor(language).facts(s))
        }
    }

    private fun liveApplyMove(s: GameSession<*, *>, said: String): JSONObject {
        if (!s.isJarvisTurn()) return JSONObject().put("ok", false).put("error", "It is not your turn right now. Wait for ${userName}.")
        if (locked) return JSONObject().put("ok", false).put("error", "Wait a second, the board is still showing the last cards. Try again.")
        val pairs = labeledMoves(s)
        val labels = pairs.map { it.first }
        val label = GameLivePrompt.matchLabel(said, labels)
            ?: return JSONObject().put("ok", false).put("error", "That is not a legal move. Pick exactly one of: " + labels.take(60).joinToString(", "))
        val move = pairs.first { it.first == label }.second
        val id = s.currentPlayer()?.id ?: return JSONObject().put("ok", false).put("error", "No player to move.")
        val result = submitTyped(s, id, move)
        if (!result.accepted) return JSONObject().put("ok", false).put("error", result.message ?: "The move was not accepted.")
        thinking = false
        lastJarvisLabel = s.lastMoveLabel; lastJarvisAnalysis = s.lastAnalysis
        noteFinish(s, userName)
        hint = null
        holdMemoryMismatch(s)
        refreshOverlay(); saveIfNeeded(); bump()
        val keeps = s.isJarvisTurn()
        if (keeps) livePromptedAt = s.moveCount
        val out = JSONObject().put("ok", true).put("played", label)
            .put("position", GameTutor(language).facts(s))
        when {
            s.isFinished -> out.put("game_over", true).put("note", "The game is over. React to how it ended.")
            keeps -> out.put("note", "You keep the turn. Do not say anything. Call play_move again right now.")
            else -> out.put("note", "Your move is on the board. Say nothing more and stay silent until ${userName} moves.")
        }
        return out
    }

    /** Tells the live JARVIS what the person just played (and that it is his turn, when it is). */
    private fun liveAfterHumanMove(s: GameSession<*, *>, name: String, verdict: Verdict?) {
        val yourTurn = s.isJarvisTurn()
        if (!yourTurn && !s.isFinished) return // the person keeps the turn: JARVIS stays quiet, he talks once per move
        if (yourTurn) livePromptedAt = s.moveCount
        val note = when (verdict) {
            Verdict.MISSED_WIN -> "Engine note: they just missed a winning move. Roast them for it."
            Verdict.RISKY -> "Engine note: that move looks risky for them. Tease them."
            else -> null
        }
        liveSend(GameLivePrompt.humanMoved(name, s.lastMoveLabel.orEmpty(), GameTutor(language).facts(s), if (yourTurn) suggestedLabel(s) else null, yourTurn, s.isFinished, note))
    }

    @Suppress("UNCHECKED_CAST")
    private fun labeledMoves(s: GameSession<*, *>): List<Pair<String, Any?>> = labeledTyped(s as GameSession<Any?, Any?>)

    private fun <S, M> labeledTyped(s: GameSession<S, M>): List<Pair<String, M>> = s.legalMoves().map { s.game.label(s.state, it) to it }

    private fun suggestedLabel(s: GameSession<*, *>): String? = runCatching { suggestedTyped(s) }.getOrNull()

    private fun <S, M> suggestedTyped(s: GameSession<S, M>): String? = s.planJarvisMove()?.let { s.game.label(s.state, it.move) }

    // ---- Snake --------------------------------------------------------------------------------------------------

    fun steer(direction: SnakeDirection) { pendingDirection = direction }

    private fun startSnakeLoop(s: GameSession<*, *>) {
        if (snakeJob?.isActive == true) return
        val tickMs = when (s.setup.difficulty) { Difficulty.EASY -> 420L; Difficulty.MEDIUM -> 300L; else -> 200L }
        snakeJob = viewModelScope.launch {
            while (isActive && session === s && !s.isFinished) {
                delay(tickMs)
                if (s.paused) continue
                val st = s.state as? SnakeState ?: break
                var dir = pendingDirection ?: st.heading
                pendingDirection = null
                if (dir == st.heading.opposite()) dir = st.heading
                val id = s.currentPlayer()?.id ?: break
                if (!submitTyped(s, id, SnakeMove(dir)).accepted) break
                refreshOverlay(); bump()
                if (s.isFinished) {
                    val score = (s.state as? SnakeState)?.score ?: 0
                    say(PlayText.gameOver.fill(language, score), speak = true)
                    saveIfNeeded(); bump()
                }
            }
        }
    }

    // ---- help: hint, why, coach ---------------------------------------------------------------------------------

    fun hint() {
        val s = session ?: return
        if (screen == PlayScreen.COACH) { drillDemo(); return }
        val h = if (humanTurn(s)) hintTyped(s) else null
        if (h == null) { say(PlayText.noHint.get(language)); bump(); return }
        hint = BoardInput.hintOverlay(s, h.move)
        say("${h.label}: ${MindFreshPhrases.explain(h.explanation, language)}", speak = true)
        refreshOverlay(); bump()
    }

    fun why() {
        val c = buddy ?: return
        say(c.explainLastMove(lastJarvisLabel, lastJarvisAnalysis), speak = true)
        bump()
    }

    private fun explainSelection(s: GameSession<*, *>, square: Int) {
        val text = highlightReasonTyped(s, square, language) ?: return
        say(text)
    }


    // ---- live chat with JARVIS: doubts, jokes, banter -------------------------------------------------------------

    /**
     * The person asks JARVIS something while playing. Board questions are answered by the rules engine (exact, offline);
     * everything else goes to the live model, which is given the engine's facts so it cannot invent the position.
     */
    fun ask(question: String) {
        val q = question.trim()
        val s = session ?: return
        if (q.isBlank() || asking) return
        speaker.stop(); commentJob?.cancel()
        chat.add(ChatTurn(true, q))
        if (liveReady() && liveSend("[GAME] $userName typed to you: $q")) { bump(); return }
        val tutor = GameTutor(language)
        val exact = runCatching { tutor.answer(s, q) { if (lastJarvisLabel != null) buddy?.explainLastMove(lastJarvisLabel, lastJarvisAnalysis) else null } }.getOrNull()
        if (exact != null) { deliver(s, exact); return }
        if (TutorText.isJoke(q.lowercase())) {
            val c = buddy ?: MindFreshCompanion(language, emptySet(), s.setup.seed + chat.size).also { buddy = it }
            val joke = c.say(Chatter.JOKE, userName)
            val (voiced, mood) = c.voiceFor(joke)
            deliver(s, TutorAnswer(joke, mood), voiced)
            return
        }
        asking = true; thinking = false
        say(L3("Thinking…", "सोच रहा हूँ…", "Soch raha hoon…").get(language)); bump()
        val system = GameChatPrompt.system(language, userName, s.game.title)
        val user = GameChatPrompt.user(tutor.facts(s), chat.dropLast(1), q, userName)
        viewModelScope.launch {
            val raw = GameChatClient.reply(getApplication<Application>(), system, user)
            asking = false
            if (session !== s) return@launch
            val parsed = raw?.let { GameChatPrompt.parse(it) }
            deliver(s, parsed ?: TutorAnswer(GameChatPrompt.offline(language), Emotion.SYMPATHETIC))
        }
    }

    /**
     * Talks about the move that was just played, every move, like a friend across the table: the live model reacts to the
     * real position when online, and a stock line is spoken if it is slow or unreachable. A newer move replaces this one.
     */
    private fun liveComment(s: GameSession<*, *>, canned: String, event: String) {
        commentJob?.cancel()
        if (liveReady()) return
        val fallback = canned.ifBlank { buddy?.say(Chatter.JARVIS_SMALLTALK, userName).orEmpty() }
        if (fallback.isNotBlank()) { bubble = fallback; bump() }
        commentJob = viewModelScope.launch {
            val facts = GameTutor(language).facts(s)
            val raw = GameChatClient.reply(
                getApplication<Application>(), GameChatPrompt.system(language, userName, s.game.title),
                GameChatPrompt.commentary(facts, event, userName, fallback), maxTokens = 120, timeoutMs = 4_000L
            )
            if (session !== s || screen != PlayScreen.GAME) return@launch
            val live = raw?.let { GameChatPrompt.parse(it) }
            speaker.awaitIdle(6_000L)
            if (session !== s) return@launch
            if (live != null) { bubble = live.text; chat.add(ChatTurn(false, live.text, live.emotion)); speakLine(live.text, live.emotion) }
            else if (fallback.isNotBlank()) speakLine(fallback)
            bump()
        }
    }

    private fun deliver(s: GameSession<*, *>, answer: TutorAnswer, voiced: String = answer.text) {
        chat.add(ChatTurn(false, answer.text, answer.emotion))
        if (answer.move != null) { hint = BoardInput.hintOverlay(s, answer.move); refreshOverlay() }
        bubble = answer.text
        speakLine(voiced, answer.emotion)
        bump()
    }

    fun toggleCoachAssist(on: Boolean) { store.coachAssist = on; bump() }
    fun toggleVoice(on: Boolean) { store.voiceCommentary = on; bump() }

    fun openCoach(gameId: String) {
        val game = MindFreshGames.byId(gameId) ?: return
        if (!game.coachable) return
        saveIfNeeded()
        stopLoops()
        loadNextDrill(gameId)
    }

    private var coachGameId: String? = null

    private fun loadNextDrill(gameId: String) {
        coachGameId = gameId
        val run = CoachDrillRuns.next(gameId, store.completedDrills(), language)
        drillSolved = false
        hint = null; selected = null
        if (run == null) {
            drill = null; drillFinished = true; session = null; screen = PlayScreen.COACH
            say(PlayText.allDone.get(language))
        } else {
            drillFinished = false
            drill = run; session = run.session; screen = PlayScreen.COACH
            say(run.instruction)
        }
        refreshOverlayForDrill(); bump()
    }

    fun nextDrill() { coachGameId?.let { loadNextDrill(it) } }

    /** Restarts the current lesson from its starting position. */
    fun retryDrill() { coachGameId?.let { loadNextDrill(it) } }

    private fun refreshOverlayForDrill() {
        val s = session ?: run { overlay = BoardOverlay(); return }
        val base = if (!drillSolved) BoardInput.overlayFor(s, selected) else BoardOverlay()
        val h = hint
        overlay = base.copy(hintFrom = h?.hintFrom, hintTo = h?.hintTo, hintEdge = h?.hintEdge)
        if (selected != null && overlay.selected == null) selected = null
    }

    private fun onDrillTap(tap: BoardTap) {
        val run = drill ?: return
        if (drillSolved) return
        val s = run.session
        val result = BoardInput.resolve(s, tap, selected)
        when {
            result.move != null -> judgeDrillMove(run, result.move)
            result.choices.isNotEmpty() -> { pendingPromotion = result.choices; bump() }
            else -> { selected = result.selected; hint = null; refreshOverlayForDrill(); bump() }
        }
    }

    fun chooseDrillPromotion(index: Int) {
        val run = drill ?: return
        val move = pendingPromotion?.getOrNull(index) ?: return
        pendingPromotion = null
        judgeDrillMove(run, move)
    }

    private fun judgeDrillMove(run: DrillRun, move: Any?) {
        val feedback = run.judge(move)
        say(feedback.message)
        selected = null; hint = null
        if (feedback.verdict == Verdict.SOLVED) {
            run.play(move)
            store.markDrillCompleted(run.drillId)
            drillSolved = true
        }
        refreshOverlayForDrill(); bump()
    }

    fun drillDemo() {
        val run = drill ?: return
        val demo = run.demonstrate() ?: return
        hint = BoardInput.hintOverlay(run.session, demo.move)
        say("${demo.label}: ${demo.reason}")
        refreshOverlayForDrill(); bump()
    }

    // ---- derived display ----------------------------------------------------------------------------------------

    fun statusLine(): String {
        val base = statusLineBase()
        when (liveStatus) {
            LiveStatus.CONNECTING -> return "$base\n" + PlayText.liveConnecting.get(language)
            LiveStatus.LIVE -> return "$base\n" + PlayText.liveOn.get(language)
            LiveStatus.OFF -> liveError?.let { return "$base\n🔇 $it" }
        }
        val note = when (voiceProblem) {
            VoiceProblem.NO_VOICE_CONFIGURED -> PlayText.voiceNone.get(language)
            VoiceProblem.PLAYBACK_FAILED -> PlayText.voiceFailed.get(language) + (voiceDetail?.let { " ($it)" } ?: "")
            null -> return base
        }
        return if (store.voiceCommentary) "$base\n$note" else base
    }

    private fun statusLineBase(): String {
        val s = session ?: return ""
        val lang = language
        if (screen == PlayScreen.COACH) return drill?.let { PlayText.drillProgress.fill(lang, it.level, it.total) }.orEmpty()
        return when (val st = s.status()) {
            is GameStatus.Won -> PlayText.won.fill(lang, s.players.firstOrNull { it.id == st.playerId }?.displayName.orEmpty())
            GameStatus.Draw -> if (s.state is SnakeState) PlayText.gameOver.fill(lang, (s.state as SnakeState).score) else PlayText.draw.get(lang)
            GameStatus.InProgress -> when {
                s.paused -> PlayText.paused.get(lang)
                thinking -> PlayText.thinking.get(lang)
                else -> PlayText.yourTurn.fill(lang, s.currentPlayer()?.displayName.orEmpty()) +
                    ((s.state as? LudoState)?.dice?.let { "  ·  " + PlayText.dice.fill(lang, it) } ?: "")
            }
        }
    }

    /** Name/score pairs for games that keep score. */
    fun scoreboard(): List<Pair<String, String>> {
        val s = session ?: return emptyList()
        return when (val st = s.state) {
            is MemoryMatchState -> s.players.mapIndexed { i, p -> p.displayName to st.scores[i].toString() }
            is DotsAndBoxesState -> s.players.mapIndexed { i, p -> p.displayName to st.boxOwners.count { it == i }.toString() }
            is SnakeState -> listOf(s.players.first().displayName to st.score.toString())
            is LudoState -> s.players.mapIndexed { i, p -> p.displayName to "${st.tokens[i].count { it == LudoEngine.HOME }}/4" }
            else -> emptyList()
        }
    }

    /** A short text picture of the position, used as the board's accessibility description. */
    fun boardDescription(): String = session?.let { runCatching { summaryTyped(it) }.getOrNull() }.orEmpty()

    private fun <S, M> summaryTyped(s: GameSession<S, M>): String = s.game.summary(s.state)

    companion object {
        /** Results against JARVIS for this app run; used for streak and comeback banter. */
        private val history = MatchHistory()
    }

    override fun onCleared() { stopLoops(); stopLive(keepWanted = true); speaker.shutdown(); super.onCleared() }

    // ---- type-erasure helpers: the only unchecked casts, each guarded by the session's own legal-move list --------

    @Suppress("UNCHECKED_CAST")
    private fun <S, M> submitTyped(s: GameSession<S, M>, id: String, move: Any?): com.jarvis.assistant.mindfresh.core.GameMoveResult<S> = s.submit(id, move as M)

    private fun <S, M> planTyped(s: GameSession<S, M>): GameSession.PlannedMove<M>? = s.planJarvisMove()

    @Suppress("UNCHECKED_CAST")
    private fun <S, M> applyPlanTyped(s: GameSession<S, M>, plan: Any): com.jarvis.assistant.mindfresh.core.GameMoveResult<S>? =
        s.applyPlanned(plan as GameSession.PlannedMove<M>)

    @Suppress("UNCHECKED_CAST")
    private fun <S, M> tacticalTyped(s: GameSession<S, M>, id: String, move: Any?): Verdict? =
        GameCoach(s.game, language).tactical(s.state, id, move as M)

    private fun <S, M> hintTyped(s: GameSession<S, M>): Hint<M>? = s.hint()

    @Suppress("UNCHECKED_CAST")
    private fun <S, M> judgeTyped(s: GameSession<S, M>, id: String, move: Any?): CoachFeedback<M> =
        GameCoach(s.game, language).judge(s.state, id, move as M)

    /** The coach's rule text for the first legal move from [square] (chess/checkers selection). */
    private fun <S, M> highlightReasonTyped(s: GameSession<S, M>, square: Int, lang: MindFreshLanguage): String? {
        val from = GameCoach(s.game, lang).highlights(s.state).firstOrNull { h ->
            when (val m = h.move) { is ChessMove -> m.from == square; is CheckersMove -> m.from == square; else -> false }
        } ?: return null
        return from.reason
    }
}
