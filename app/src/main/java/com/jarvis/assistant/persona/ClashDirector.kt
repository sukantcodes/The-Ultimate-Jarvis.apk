package com.jarvis.assistant.persona

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Plays the spoken fight between Jarvis, Ultron and Kyraa, three distinct voices, one after another.
 *
 * Why it is built this way:
 *  - It owns its own text-to-speech engine, separate from the assistant's live voice, so nothing else in the app can
 *    stop, flush or talk over a line. Each line is awaited until the engine reports it finished, so no voice is ever
 *    cut off, including the last line before the persona switch.
 *  - The microphone is closed while a line plays (the service checks [isSpeaking]) and open in the short gap after
 *    every line. That gap is where "stop" is heard.
 *  - Two kinds of clash: [runSummonClash] (the user asked Jarvis for Ultron: Jarvis warns, Ultron refuses, they
 *    fight, Ultron finally comes) and [startFight] (the user asked for a jhagda: Jarvis calls Ultron, Ultron is rude,
 *    Kyraa breaks in, all three fight until the user stops them).
 *  - Ultron refuses the first stop (and sometimes the second); the stop that counts is picked at random: 2nd or 3rd.
 */
class ClashDirector(private val context: Context, private val scope: CoroutineScope) {

    @Volatile var isActive = false
        private set
    @Volatile var isSpeaking = false
        private set
    @Volatile var lastSpeechEndMs = 0L
        private set

    /** Called once when a clash is completely over (all audio finished, engine released). */
    var onFinished: (() -> Unit)? = null

    private var engine: TextToSpeech? = null
    private val done = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val seq = AtomicInteger()
    private val stopRequests = AtomicInteger()
    private var handledStops = 0
    private var stopsNeeded = 2
    @Volatile private var lastStopAt = 0L
    private val recentSpoken = ArrayDeque<String>()
    private val voiceCache = HashMap<String, Voice?>()
    private var job: Job? = null
    private var lang = ClashLang.HINGLISH
    private lateinit var planner: FightPlanner
    private var focusHeld = false

    // ---------------------------------------------------------------------------------------------------------
    // Entry points
    // ---------------------------------------------------------------------------------------------------------

    /** The user asked for a clash. Runs until the user stops it. Returns at once; the fight plays in the background. */
    fun startFight(spokenSample: String, preferredLanguage: String) {
        if (!begin(spokenSample, preferredLanguage)) return
        job = scope.launch(Dispatchers.Main) {
            try { runFight() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Log.w(TAG, "Fight ended on an error: ${e.message}")
            } finally { finish() }
        }
    }

    /**
     * The user asked Jarvis for Ultron. Suspends until the whole clash has been spoken, to its last syllable, so the
     * caller can start the takeover animation right after.
     */
    suspend fun runSummonClash(spokenSample: String, preferredLanguage: String) {
        if (!begin(spokenSample, preferredLanguage)) return
        try {
            runSummon()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Summon clash ended on an error: ${e.message}")
        } finally {
            finish()
        }
    }

    /** Feed every piece of what the user said while a clash runs. A "stop" is counted once per utterance. */
    fun onUserText(raw: String) {
        if (!isActive) return
        val now = System.currentTimeMillis()
        if (now - lastStopAt < STOP_DEDUPE_MS) return
        if (!ClashText.isStop(raw)) return
        val recent = synchronized(recentSpoken) { recentSpoken.toList() }
        if (ClashText.looksLikeEcho(raw, recent)) return
        lastStopAt = now
        val n = stopRequests.incrementAndGet()
        Log.i(TAG, "User asked the clash to stop ($n of $stopsNeeded needed)")
    }

    /** Hard stop for service shutdown. Normal endings never use this, so no line is ever cut. */
    fun cancel() {
        job?.cancel()
        job = null
        finish()
    }

    // ---------------------------------------------------------------------------------------------------------
    // Scripts
    // ---------------------------------------------------------------------------------------------------------

    @Synchronized
    private fun begin(sample: String, pref: String): Boolean {
        if (isActive) return false
        isActive = true
        lang = ClashText.detectLang(sample, pref)
        planner = FightPlanner(ClashBanks.forLang(lang))
        stopRequests.set(0)
        handledStops = 0
        stopsNeeded = Random.nextInt(2, 4) // the 2nd or the 3rd stop is the one Ultron obeys
        lastStopAt = 0L
        synchronized(recentSpoken) { recentSpoken.clear() }
        requestFocus()
        Log.i(TAG, "Clash begins in $lang, stop obeyed on request #$stopsNeeded")
        return true
    }

    private suspend fun runFight() {
        var prev = ClashWho.ULTRON
        var kyraaIn = false
        for (l in planner.freeOpening()) {
            if (step(l, false)) return wrap(false)
            prev = l.who
        }
        repeat(Random.nextInt(4, 7)) {
            val l = planner.nextDuo(prev)
            if (step(l, false)) return wrap(false)
            prev = l.who
        }
        for (l in planner.kyraaBreaksIn()) {
            kyraaIn = true
            if (step(l, true)) return wrap(true)
            prev = l.who
        }
        while (isActive) {
            val l = planner.nextTrio(prev)
            if (step(l, kyraaIn)) return wrap(kyraaIn)
            prev = l.who
        }
    }

    private suspend fun runSummon() {
        var prev = ClashWho.JARVIS
        for (l in planner.summonOpening()) {
            if (step(l, false)) return arrive()
            prev = l.who
        }
        repeat(Random.nextInt(4, 7)) {
            val l = planner.nextDuo(prev)
            if (step(l, false)) return arrive()
            prev = l.who
        }
        arrive()
    }

    private suspend fun arrive() {
        say(planner.summonArrive())
        delay(TAIL_MS)
    }

    private suspend fun wrap(includeKyraa: Boolean) {
        for (l in planner.wrapUp(includeKyraa)) {
            say(l)
            delay(Random.nextLong(350, 600))
        }
        delay(TAIL_MS)
    }

    /** Speaks one line, leaves a listening gap, then deals with any "stop". True when they finally give in. */
    private suspend fun step(line: ClashLine, includeKyraa: Boolean): Boolean {
        say(line)
        delay(Random.nextLong(GAP_MIN_MS, GAP_MAX_MS))
        val seen = stopRequests.get()
        if (seen <= handledStops) return false
        handledStops = seen
        if (seen >= stopsNeeded) return true
        for (l in planner.rejectStop(seen - 1, includeKyraa)) {
            say(l)
            delay(Random.nextLong(350, 600))
        }
        return false
    }

    // ---------------------------------------------------------------------------------------------------------
    // Speech
    // ---------------------------------------------------------------------------------------------------------

    private suspend fun ensureEngine(): TextToSpeech? {
        engine?.let { return it }
        val ready = CompletableDeferred<Boolean>()
        val created = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
        val ok = withTimeoutOrNull(ENGINE_INIT_TIMEOUT_MS) { ready.await() } ?: false
        if (!ok) {
            try { created.shutdown() } catch (_: Exception) {}
            return null
        }
        created.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { complete(utteranceId) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { complete(utteranceId) }
            override fun onError(utteranceId: String?, errorCode: Int) { complete(utteranceId) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { complete(utteranceId) }
        })
        engine = created
        return created
    }

    private fun complete(id: String?) {
        if (id != null) done[id]?.complete(Unit)
    }

    private suspend fun say(line: ClashLine) {
        val tts = ensureEngine()
        if (tts == null) {
            delay(1200) // no speech engine: keep the pace instead of spinning
            return
        }
        applyVoice(tts, line)
        val id = "clash_${seq.incrementAndGet()}"
        val finished = CompletableDeferred<Unit>()
        done[id] = finished
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, if (line.shout) 1.0f else 0.85f)
        }
        isSpeaking = true
        try {
            val rc = tts.speak(line.text, TextToSpeech.QUEUE_FLUSH, params, id)
            if (rc == TextToSpeech.ERROR) {
                delay(1200)
                return
            }
            // Waits for the engine's own "finished" signal. The timeout only protects against an engine that never answers.
            val maxMs = 5_000L + line.text.length * 150L
            if (withTimeoutOrNull(maxMs) { finished.await() } == null) {
                try { tts.stop() } catch (_: Exception) {}
            }
        } finally {
            done.remove(id)
            isSpeaking = false
            lastSpeechEndMs = System.currentTimeMillis()
        }
        synchronized(recentSpoken) {
            recentSpoken.addLast(line.text)
            while (recentSpoken.size > 5) recentSpoken.removeFirst()
        }
    }

    private fun applyVoice(tts: TextToSpeech, line: ClashLine) {
        val wanted = Locale.forLanguageTag(lang.tag)
        var r = tts.setLanguage(wanted)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) r = tts.setLanguage(Locale("en", "IN"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.US)

        val female = line.who == ClashWho.KYRAA
        val key = "${tts.language?.toLanguageTag()}_$female"
        val voice = if (voiceCache.containsKey(key)) voiceCache[key] else pickVoice(tts, female).also { voiceCache[key] = it }
        if (voice != null) try { tts.setVoice(voice) } catch (_: Exception) {}

        // A real female voice already sits high, so Kyraa's pitch is lowered when one was found.
        val kyraaScale = if (female && voice != null) 0.85f else 1.0f
        val (pitch, rate) = when (line.who) {
            ClashWho.JARVIS -> if (line.shout) 1.00f to 1.18f else 0.88f to 1.00f
            ClashWho.ULTRON -> if (line.shout) 0.62f to 1.05f else 0.45f to 0.85f
            ClashWho.KYRAA -> (if (line.shout) 1.50f else 1.30f) * kyraaScale to (if (line.shout) 1.22f else 1.05f)
        }
        tts.setPitch(pitch)
        tts.setSpeechRate(rate)
    }

    /** Best effort: engines rarely say a voice's gender, so look for the usual hints in its name. */
    private fun pickVoice(tts: TextToSpeech, female: Boolean): Voice? {
        val voices = try { tts.voices } catch (_: Exception) { null } ?: return null
        val lng = tts.language?.language ?: return null
        val pool = voices.filter { it.locale.language == lng && !it.features.contains("notInstalled") }
            .let { all -> all.filter { !it.isNetworkConnectionRequired }.ifEmpty { all } }
        val fRegex = Regex("female|(^|[-_#])f(d|e)?([-_#]|$)", RegexOption.IGNORE_CASE)
        val mRegex = Regex("(?<!fe)male|(^|[-_#])m(d)?([-_#]|$)", RegexOption.IGNORE_CASE)
        return pool.firstOrNull { if (female) fRegex.containsMatchIn(it.name) else (mRegex.containsMatchIn(it.name) && !fRegex.containsMatchIn(it.name)) }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Shutdown
    // ---------------------------------------------------------------------------------------------------------

    @Synchronized
    private fun finish() {
        if (!isActive && engine == null) return
        val wasActive = isActive
        isActive = false
        isSpeaking = false
        lastSpeechEndMs = System.currentTimeMillis()
        done.values.forEach { it.complete(Unit) }
        done.clear()
        try { engine?.stop() } catch (_: Exception) {}
        try { engine?.shutdown() } catch (_: Exception) {}
        engine = null
        voiceCache.clear()
        abandonFocus()
        if (wasActive) {
            Log.i(TAG, "Clash over")
            try { onFinished?.invoke() } catch (_: Exception) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocus() {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            focusHeld = am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) ==
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (!focusHeld) return
        try { (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.abandonAudioFocus(null) } catch (_: Exception) {}
        focusHeld = false
    }

    private companion object {
        const val TAG = "ClashDirector"
        const val STOP_DEDUPE_MS = 2_500L
        const val GAP_MIN_MS = 650L
        const val GAP_MAX_MS = 1_000L
        const val TAIL_MS = 300L
        const val ENGINE_INIT_TIMEOUT_MS = 6_000L
    }
}
