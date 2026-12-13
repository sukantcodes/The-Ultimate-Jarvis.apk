package com.jarvis.assistant.persona

import android.util.Log
import com.jarvis.assistant.audio.AudioPlayer
import com.jarvis.assistant.network.GeminiLiveWebSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Stages the spoken fight between Jarvis, Ultron and Kyraa with their REAL voices and lines that are invented at that
 * moment. There is no device text-to-speech here and no stored line anywhere.
 *
 * How it works: every character is its own live voice session (the same kind of session, and the same voice, as when
 * you talk to them). The director cues one character at a time with a short direction plus the fight so far
 * ([ClashDirections]); that character writes and performs the line in the human's language, so the fight reacts to
 * what was actually just said and never has to repeat. Their audio plays on a private player that nothing else flushes,
 * and each line is waited out to its last syllable before the next character is cued, so nobody is ever cut off.
 *
 * The microphone is closed while a voice is sounding ([isSpeaking]) and open in between; that is where "stop" is heard.
 * Ultron refuses the first stop (and sometimes the second); the stop that counts is chosen at random: 2nd or 3rd.
 */
class ClashDirector(
    private val scope: CoroutineScope,
    /** The real voice name of each character (the same one used when they talk normally). */
    private val voiceFor: (ClashWho) -> String,
    /** Builds a live session for a voice and a character prompt; null when no live voice is available. */
    private val openSession: (voice: String, prompt: String, listener: GeminiLiveWebSocket.Listener) -> GeminiLiveWebSocket?
) {

    @Volatile var isActive = false
        private set
    @Volatile var isSpeaking = false
        private set
    @Volatile var lastSpeechEndMs = 0L
        private set

    /** Called once when a clash is completely over (all audio finished, sessions closed). */
    var onFinished: (() -> Unit)? = null

    private val performers = HashMap<ClashWho, Performer>()
    private val history = ArrayList<Said>()
    private val recentSpoken = ArrayDeque<String>()
    private var player: AudioPlayer? = null
    private var humanSample = ""
    private val stopRequests = AtomicInteger()
    private var handledStops = 0
    private var stopsNeeded = 2
    @Volatile private var lastStopAt = 0L
    private var failuresInARow = 0
    private var job: Job? = null
    private val flow = ClashFlow()

    // ---------------------------------------------------------------------------------------------------------
    // Entry points
    // ---------------------------------------------------------------------------------------------------------

    /** The human asked for a clash. Runs until they stop it. Returns at once. */
    fun startFight(spokenSample: String) {
        if (!begin(spokenSample)) return
        job = scope.launch(Dispatchers.Main) {
            try { runFight() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Log.w(TAG, "Fight ended on an error: ${e.message}")
            } finally { finish() }
        }
    }

    /**
     * The human asked [caller] (Jarvis or Kyraa) to call Ultron. Suspends until the whole clash has been spoken, to its
     * last syllable. Returns false when no clash could be staged (no live voice), so the caller just carries on.
     */
    suspend fun runSummonClash(spokenSample: String, caller: ClashWho): Boolean {
        if (!begin(spokenSample)) return false
        return try {
            runSummon(caller)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Summon clash ended on an error: ${e.message}")
            false
        } finally {
            finish()
        }
    }

    /** Feed what the human says while a clash runs. A "stop" is counted once per utterance. */
    fun onUserText(raw: String) {
        if (!isActive) return
        val now = System.currentTimeMillis()
        if (now - lastStopAt < STOP_DEDUPE_MS) return
        if (!ClashText.isStop(raw)) return
        val recent = synchronized(recentSpoken) { recentSpoken.toList() }
        if (ClashText.looksLikeEcho(raw, recent)) return
        lastStopAt = now
        Log.i(TAG, "The human asked the clash to stop (${stopRequests.incrementAndGet()} of $stopsNeeded needed)")
    }

    /** Hard stop for service shutdown. Normal endings never use this, so no line is ever cut. */
    fun cancel() {
        job?.cancel()
        job = null
        finish()
    }

    // ---------------------------------------------------------------------------------------------------------
    // The scenes
    // ---------------------------------------------------------------------------------------------------------

    @Synchronized
    private fun begin(sample: String): Boolean {
        if (isActive) return false
        isActive = true
        humanSample = sample
        history.clear()
        synchronized(recentSpoken) { recentSpoken.clear() }
        stopRequests.set(0)
        handledStops = 0
        stopsNeeded = Random.nextInt(2, 4) // the 2nd or the 3rd stop is the one Ultron obeys
        lastStopAt = 0L
        failuresInARow = 0
        player = AudioPlayer(onPlaybackStateChanged = { }, onPlaybackAmplitude = { }).also { it.start() }
        Log.i(TAG, "Clash begins, the stop is obeyed on request #$stopsNeeded")
        return true
    }

    private suspend fun runSummon(caller: ClashWho): Boolean {
        open(caller)
        open(ClashWho.ULTRON)
        if (!awaitReady(caller) || !awaitReady(ClashWho.ULTRON)) {
            Log.w(TAG, "No live voice for the clash; skipping it")
            return false
        }
        for (b in ClashDirections.summonOpening(caller)) perform(b)
        if (aborted()) return true
        var last = caller
        var accepted = false
        repeat(Random.nextInt(4, 7)) {
            if (accepted || aborted()) return@repeat
            val speaker = if (last == ClashWho.ULTRON) caller else ClashWho.ULTRON
            perform(ClashDirections.duo(speaker, last))
            last = speaker
            accepted = handleStops(caller, false)
        }
        if (!aborted()) perform(ClashDirections.summonFinale(caller))
        return true
    }

    private suspend fun runFight() {
        open(ClashWho.JARVIS)
        open(ClashWho.ULTRON)
        if (!awaitReady(ClashWho.JARVIS) || !awaitReady(ClashWho.ULTRON)) {
            Log.w(TAG, "No live voice for the clash; skipping it")
            return
        }
        for (b in ClashDirections.fightOpening()) perform(b)
        var last = ClashWho.JARVIS
        var ended = false
        var duoTurns = Random.nextInt(4, 7)
        while (!ended && !aborted() && duoTurns-- > 0) {
            if (duoTurns == 2) open(ClashWho.KYRAA) // connect her in the background while the two are at it
            val speaker = if (last == ClashWho.ULTRON) ClashWho.JARVIS else ClashWho.ULTRON
            perform(ClashDirections.duo(speaker, last))
            last = speaker
            ended = handleStops(ClashWho.JARVIS, false)
        }
        if (!performers.containsKey(ClashWho.KYRAA)) open(ClashWho.KYRAA)
        var kyraaIn = false
        if (!ended && !aborted() && awaitReady(ClashWho.KYRAA)) {
            kyraaIn = true
            for (b in ClashDirections.kyraaBreaksIn()) { perform(b); last = b.who }
            ended = handleStops(ClashWho.JARVIS, true)
        }
        while (!ended && !aborted()) {
            val alive = performers.filterValues { !it.dead }.keys
            if (alive.size < 2) break
            val speaker = flow.nextTrio(last, alive)
            perform(ClashDirections.trio(speaker, last))
            last = speaker
            ended = handleStops(ClashWho.JARVIS, kyraaIn)
        }
        if (ended) for (b in ClashDirections.wrapUp(ClashWho.JARVIS, kyraaIn)) perform(b)
    }

    /** True once the human's stop has been obeyed. A stop that is not yet the one that counts is refused out loud. */
    private suspend fun handleStops(caller: ClashWho, kyraaIn: Boolean): Boolean {
        val seen = stopRequests.get()
        if (seen <= handledStops) return false
        handledStops = seen
        if (seen >= stopsNeeded) return true
        for (b in ClashDirections.rejectStop(seen - 1, caller, kyraaIn)) perform(b)
        return false
    }

    private fun aborted(): Boolean = failuresInARow >= MAX_FAILURES

    // ---------------------------------------------------------------------------------------------------------
    // One line
    // ---------------------------------------------------------------------------------------------------------

    /** Cues one character, lets them invent and perform the line, and waits for the last syllable. */
    private suspend fun perform(beat: Beat) {
        val actor = performers[beat.who]
        if (actor == null || actor.dead) return
        val cue = ClashDirections.cue(beat.who, beat.direction, history)
        val line = actor.perform(cue)
        drain()
        if (line.isNullOrBlank()) {
            failuresInARow++
            return
        }
        failuresInARow = 0
        history.add(Said(beat.who, line))
        synchronized(recentSpoken) {
            recentSpoken.addLast(line)
            while (recentSpoken.size > 5) recentSpoken.removeFirst()
        }
        delay(Random.nextLong(GAP_MIN_MS, GAP_MAX_MS)) // a short window where the human can be heard
    }

    /** Waits until everything handed to the speaker has actually been heard. */
    private suspend fun drain() {
        val pl = player
        if (pl != null) {
            var waited = 0L
            while (pl.isPlaying() && waited < MAX_DRAIN_MS) { delay(30); waited += 30 }
            val tail = pl.remainingMs()
            if (tail > 0) delay(tail + 120)
        }
        isSpeaking = false
        lastSpeechEndMs = System.currentTimeMillis()
    }

    // ---------------------------------------------------------------------------------------------------------
    // Actors
    // ---------------------------------------------------------------------------------------------------------

    private fun open(who: ClashWho) {
        if (performers.containsKey(who)) return
        val actor = Performer(who)
        performers[who] = actor
        actor.open(ClashDirections.personaPrompt(who, humanSample))
    }

    private suspend fun awaitReady(who: ClashWho): Boolean {
        val actor = performers[who] ?: return false
        return withTimeoutOrNull(CONNECT_TIMEOUT_MS) { actor.ready.await() } == true && !actor.dead
    }

    /** One character: a live voice session that performs whatever it is cued with. */
    private inner class Performer(val who: ClashWho) {
        val ready = CompletableDeferred<Boolean>()
        @Volatile var dead = false
        @Volatile private var turn: CompletableDeferred<String>? = null
        private val spoken = StringBuilder()
        private var socket: GeminiLiveWebSocket? = null

        fun open(prompt: String) {
            val listener = object : GeminiLiveWebSocket.Listener {
                override fun onConnectionStateChanged(status: String) {
                    if (status == "LIVE") ready.complete(true)
                    else if (status.startsWith("ERROR")) fail()
                }
                override fun onAudioDataReceived(pcmData: ByteArray) {
                    if (turn == null) return
                    isSpeaking = true
                    player?.enqueueAudio(pcmData)
                }
                override fun onAssistantTextReceived(textChunk: String) {
                    synchronized(spoken) { spoken.append(textChunk) }
                }
                override fun onUserTextReceived(textChunk: String) {}
                override fun onInterrupted() {}
                override fun onTurnCompleted() {
                    player?.notifyTurnComplete()
                    turn?.complete(synchronized(spoken) { spoken.toString() })
                }
                override fun onError(message: String, isFatal: Boolean, errorCode: String?) {
                    Log.w(TAG, "$who session error: $message")
                    if (isFatal) fail()
                }
                override fun onToolCall(callId: String, name: String, args: JSONObject) {
                    socket?.sendToolResponse(callId, name, JSONObject())
                }
            }
            val s = try { openSession(voiceFor(who), prompt, listener) } catch (e: Exception) { null }
            if (s == null) {
                fail()
                return
            }
            s.performerMode = true
            socket = s
            s.connect(scope)
        }

        private fun fail() {
            dead = true
            ready.complete(false)
            turn?.complete("")
        }

        /** Sends the cue and returns what was said, or null if the voice did not answer. */
        suspend fun perform(cue: String): String? {
            val s = socket ?: return null
            if (!s.isSessionReady()) return null
            synchronized(spoken) { spoken.setLength(0) }
            val d = CompletableDeferred<String>()
            turn = d
            if (!s.sendClientContent(cue)) {
                turn = null
                return null
            }
            val text = withTimeoutOrNull(TURN_TIMEOUT_MS) { d.await() }
            turn = null
            return text?.trim()
        }

        fun close() {
            try { socket?.disconnect() } catch (_: Exception) {}
            socket = null
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Shutdown
    // ---------------------------------------------------------------------------------------------------------

    @Synchronized
    private fun finish() {
        if (!isActive && performers.isEmpty()) return
        val wasActive = isActive
        isActive = false
        isSpeaking = false
        lastSpeechEndMs = System.currentTimeMillis()
        performers.values.forEach { it.close() }
        performers.clear()
        try { player?.flush() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        if (wasActive) {
            Log.i(TAG, "Clash over")
            try { onFinished?.invoke() } catch (_: Exception) {}
        }
    }

    private companion object {
        const val TAG = "ClashDirector"
        const val STOP_DEDUPE_MS = 2_500L
        const val GAP_MIN_MS = 250L
        const val GAP_MAX_MS = 550L
        const val CONNECT_TIMEOUT_MS = 9_000L
        const val TURN_TIMEOUT_MS = 22_000L
        const val MAX_DRAIN_MS = 40_000L
        const val MAX_FAILURES = 3
    }
}
