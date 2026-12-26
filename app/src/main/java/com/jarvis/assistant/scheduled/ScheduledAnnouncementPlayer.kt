package com.jarvis.assistant.scheduled

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.notifications.JarvisNotificationSettings
import com.jarvis.assistant.util.SpeechAnnouncer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Plays a pleasant 2.5-second harmonic chime followed by a short spoken announcement (via the
 * existing [SpeechAnnouncer] / active identity voice) for scheduled tasks and reminders.
 * Strictly respects silent mode and Do Not Disturb for non-alarm announcements (Section H).
 */
object ScheduledAnnouncementPlayer {

    private const val SAMPLE_RATE = 24_000
    private const val TONE_DURATION_MS = 2_400

    fun isSilentOrDnd(ringerMode: Int, interruptionFilter: Int): Boolean {
        if (ringerMode != AudioManager.RINGER_MODE_NORMAL) return true
        return interruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            interruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    fun shouldPlayToneOrVoice(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val filter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm != null) {
            nm.currentInterruptionFilter
        } else {
            NotificationManager.INTERRUPTION_FILTER_ALL
        }
        return !isSilentOrDnd(am.ringerMode, filter)
    }

    /** Builds a short, natural 1–2 sentence announcement (wishes, reminders, or AI task result summary). */
    fun buildSpokenAnnouncement(
        title: String,
        prompt: String,
        kind: TaskActionKind,
        outputSummary: String,
        userName: String
    ): String {
        val name = userName.trim().takeIf { it.isNotBlank() && !it.equals("User", ignoreCase = true) }
        val prefix = if (name != null) "$name, " else ""
        val combined = "$title $prompt".lowercase(Locale.ROOT)
        return when {
            combined.contains("birthday") || combined.contains("janamdin") ->
                "${prefix}Happy Birthday! $title."
            combined.contains("good morning") || combined.contains("subah") && combined.contains("wish") ->
                "${prefix}Good morning! $title."
            combined.contains("diwali") || combined.contains("holi") || combined.contains("eid") ||
                combined.contains("festival") || combined.contains("new year") ->
                "${prefix}Best wishes for $title!"
            combined.contains("exam") ->
                "${prefix}All the best for $title. ${prompt.take(90)}".trim()
            kind == TaskActionKind.REMINDER -> {
                val msg = prompt.trim().ifBlank { title.trim() }.take(140)
                if (msg.contains("time", ignoreCase = true) || msg.contains("samay", ignoreCase = true)) {
                    "$prefix$msg"
                } else {
                    "${prefix}$msg ka time ho gaya hai."
                }
            }
            else -> {
                val oneLine = outputSummary.trim().replace(Regex("\\s+"), " ").take(140)
                if (oneLine.isNotBlank()) "${prefix}$title complete. $oneLine"
                else "${prefix}$title complete ho gaya hai."
            }
        }.trim()
    }

    /** Plays the long chime (if enabled) and then speaks the concise announcement (if enabled). */
    suspend fun announce(
        context: Context,
        task: ScheduledTaskEntity,
        outputSummary: String
    ) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val style = task.effectiveAnnounceStyle()
        if (style != AnnounceStyle.TONE_AND_VOICE) return@withContext
        if (!shouldPlayToneOrVoice(app)) return@withContext

        val settings = JarvisNotificationSettings(app)
        if (settings.scheduledToneEnabled) {
            playLongChime()
        }
        if (settings.scheduledVoiceEnabled) {
            if (settings.scheduledToneEnabled) delay(220L)
            val userName = runCatching { JarvisApp.instance.preferences.userName }.getOrDefault("")
            val line = buildSpokenAnnouncement(task.title, task.prompt, task.kindEnum(), outputSummary, userName)
            runCatching {
                val announcer = SpeechAnnouncer(app)
                announcer.say(line)
            }
        }
    }

    /** Synthesizes a warm, smooth major-9th harmonic chime (~2.4s) with soft attack and decay. */
    private fun playLongChime() {
        val totalSamples = (SAMPLE_RATE * TONE_DURATION_MS) / 1000
        val pcm = ShortArray(totalSamples)
        // Soft C-major-9th arpeggio notes (Hz) and start offsets (seconds)
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 987.77, 1174.66)
        val starts = doubleArrayOf(0.0, 0.22, 0.44, 0.66, 0.92)
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0
            for (n in notes.indices) {
                val dt = t - starts[n]
                if (dt < 0.0) continue
                val attack = (dt / 0.035).coerceAtMost(1.0)
                val decay = exp(-dt * 2.2)
                val fundamental = sin(2.0 * PI * notes[n] * dt)
                val overtone = 0.22 * sin(2.0 * PI * notes[n] * 2.0 * dt) * exp(-dt * 3.5)
                sample += (fundamental + overtone) * attack * decay * 0.22
            }
            pcm[i] = (sample.coerceIn(-1.0, 1.0) * 32_767.0).toInt().toShort()
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufBytes = maxOf(minBuf, pcm.size * 2)
        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep(TONE_DURATION_MS.toLong() + 120L)
        } catch (_: Throwable) {
        } finally {
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
    }
}
