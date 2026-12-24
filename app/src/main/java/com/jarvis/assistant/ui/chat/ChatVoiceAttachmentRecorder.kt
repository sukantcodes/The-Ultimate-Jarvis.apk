package com.jarvis.assistant.ui.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.audio.AudioRecorder
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * In-chat voice recorder sheet that saves a clean 16kHz WAV file into `filesDir/chat_attachments/`
 * and attaches it straight to the ChatBox message (so Sukant can use his own voice directly in videos).
 *
 * Uses dynamic theme tokens via [ChatThemeColors] and [ThemeManager] (zero static hex colors).
 */
object ChatVoiceAttachmentRecorder {

    fun show(
        context: Context,
        onNeedMicPermission: () -> Unit,
        onRecorded: (DocumentAnalysisClient.SelectedDocument) -> Unit
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onNeedMicPermission()
            return
        }

        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val accent = ChatThemeColors.accent(context)
        val textPrimary = ChatThemeColors.textPrimary(context)
        val textSecondary = ChatThemeColors.textSecondary(context)
        val cardBg = ChatThemeColors.attr(context, R.attr.themeCardBg)

        // D59: Stream PCM directly to disk (max 5 min) instead of holding 3 RAM copies.
        val maxRecordSeconds = 300L
        val maxPcmBytes = maxRecordSeconds * AudioRecorder.SAMPLE_RATE * 2L
        val tmpPcmFile = File(context.cacheDir, "voice_rec_${System.currentTimeMillis()}.pcm")
        var pcmOut: BufferedOutputStream? = null
        var recordedBytes = 0L
        val bufferLock = Any()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val mainHandler = Handler(Looper.getMainLooper())
        var startedAtMs = 0L
        var lastUiUpdateMs = 0L
        var recording = false
        var hitLimit = false

        val statusView = TextView(context).apply {
            text = "Tap Start to record your voice for this video"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = JarvisFonts.medium
            setTextColor(textPrimary)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val timerView = TextView(context).apply {
            text = "00:00"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = JarvisFonts.bold
            setTextColor(accent)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(14))
        }

        val levelView = TextView(context).apply {
            text = "Ready"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
            addView(statusView)
            addView(timerView)
            addView(levelView)
        }

        val recorder = AudioRecorder { chunk, amplitude, _ ->
            if (chunk.isNotEmpty()) {
                var reachedLimit = false
                synchronized(bufferLock) {
                    if (recordedBytes < maxPcmBytes) {
                        val toWrite = minOf(chunk.size.toLong(), maxPcmBytes - recordedBytes).toInt()
                        runCatching {
                            pcmOut?.write(chunk, 0, toWrite)
                            recordedBytes += toWrite
                        }
                    }
                    if (recordedBytes >= maxPcmBytes && !hitLimit) {
                        hitLimit = true
                        reachedLimit = true
                    }
                }
                val now = System.currentTimeMillis()
                // D75: Throttle UI level/timer updates to ~10 Hz (100ms) instead of posting every audio chunk.
                if (now - lastUiUpdateMs >= 100L || reachedLimit) {
                    lastUiUpdateMs = now
                    val bars = ((amplitude * 18f).toInt()).coerceIn(1, 14)
                    val barText = "▮".repeat(bars)
                    val sec = ((now - startedAtMs) / 1000L).coerceAtLeast(0L)
                    val formatted = String.format(java.util.Locale.getDefault(), "%02d:%02d", sec / 60L, sec % 60L)
                    mainHandler.post {
                        if (recording) {
                            timerView.text = formatted
                            levelView.text = if (reachedLimit) "Max 5 min limit reached" else barText
                        }
                    }
                }
            }
        }

        // #41: Proper Material/Android Button so TalkBack announces button role + recording state.
        val btnAction = android.widget.Button(context).apply {
            text = "Start Recording"
            isAllCaps = false
            gravity = Gravity.CENTER
            minWidth = dp(180)
            minHeight = dp(48)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = JarvisFonts.bold
            setTextColor(accent)
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 140),
                cardBg,
                16f,
                1.2f,
                context
            )
            contentDescription = "Start voice recording"
        }
        root.addView(btnAction, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val dialog = MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Record Voice")
            .setView(root)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.setOnDismissListener {
            recording = false
            runCatching { recorder.stop() }
            synchronized(bufferLock) {
                runCatching { pcmOut?.close() }
                pcmOut = null
            }
            runCatching { tmpPcmFile.delete() }
            scope.cancel()
        }

        btnAction.setOnClickListener {
            if (!recording) {
                synchronized(bufferLock) {
                    runCatching { pcmOut?.close() }
                    recordedBytes = 0L
                    hitLimit = false
                    pcmOut = runCatching { BufferedOutputStream(FileOutputStream(tmpPcmFile)) }.getOrNull()
                }
                if (pcmOut == null) {
                    Toast.makeText(context, "Could not prepare temporary recording file.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val ok = recorder.start(scope)
                if (!ok) {
                    synchronized(bufferLock) { runCatching { pcmOut?.close() }; pcmOut = null }
                    Toast.makeText(context, "Could not start microphone recorder.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                recording = true
                startedAtMs = System.currentTimeMillis()
                lastUiUpdateMs = 0L
                timerView.text = "00:00"
                statusView.text = "Recording… saaf bolo (max 5 min)"
                btnAction.text = "Stop & Attach"
                btnAction.contentDescription = "Stop recording and attach voice"
            } else {
                recording = false
                btnAction.isEnabled = false
                recorder.stop()
                val durationSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
                synchronized(bufferLock) {
                    runCatching { pcmOut?.flush(); pcmOut?.close() }
                    pcmOut = null
                }
                if (recordedBytes < AudioRecorder.SAMPLE_RATE / 2L) {
                    runCatching { tmpPcmFile.delete() }
                    timerView.text = "00:00"
                    btnAction.isEnabled = true
                    Toast.makeText(context, "Recording bahut chhoti thi (kam se kam 0.5 sec bolo).", Toast.LENGTH_SHORT).show()
                    statusView.text = "Tap Start to record again"
                    btnAction.text = "Start Recording"
                    btnAction.contentDescription = "Start voice recording"
                    return@setOnClickListener
                }
                // D59/#40: Save WAV on IO thread with a human-friendly name.
                statusView.text = "Saving recording…"
                val friendlyName = "Meri-awaaz-${durationSec / 60L}m${String.format(java.util.Locale.US, "%02d", durationSec % 60L)}s.wav"
                scope.launch {
                    val dir = File(context.filesDir, "chat_attachments").apply { mkdirs() }
                    val wavFile = File(dir, "voice_${System.currentTimeMillis()}.wav")
                    val written = runCatching {
                        val pcmBytes = tmpPcmFile.readBytes()
                        val wavBytes = StudyVoiceCodec.pcm16ToWav(pcmBytes, AudioRecorder.SAMPLE_RATE, 1)
                        wavFile.writeBytes(wavBytes)
                        true
                    }.getOrDefault(false)
                    runCatching { tmpPcmFile.delete() }
                    withContext(Dispatchers.Main) {
                        if (!written || !wavFile.isFile || wavFile.length() <= 44L) {
                            runCatching { wavFile.delete() }
                            btnAction.isEnabled = true
                            statusView.text = "Could not save recording. Try again."
                            btnAction.text = "Start Recording"
                            Toast.makeText(context, "Voice recording save nahi ho saki.", Toast.LENGTH_LONG).show()
                            return@withContext
                        }
                        dialog.dismiss()
                        onRecorded(
                            DocumentAnalysisClient.SelectedDocument(
                                uri = Uri.fromFile(wavFile),
                                name = friendlyName,
                                mimeType = "audio/wav",
                                savedPath = wavFile.absolutePath
                            )
                        )
                    }
                }
            }
        }

        dialog.show()
    }
}
