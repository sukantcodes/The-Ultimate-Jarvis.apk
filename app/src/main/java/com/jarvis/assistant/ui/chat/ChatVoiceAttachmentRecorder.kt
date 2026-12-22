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
import java.io.ByteArrayOutputStream
import java.io.File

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

        val pcmBuffer = ByteArrayOutputStream()
        val bufferLock = Any()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val mainHandler = Handler(Looper.getMainLooper())
        var startedAtMs = 0L
        var recording = false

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
                synchronized(bufferLock) {
                    pcmBuffer.write(chunk)
                }
                val bars = ((amplitude * 18f).toInt()).coerceIn(1, 14)
                val barText = "▮".repeat(bars)
                val sec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
                val formatted = String.format(java.util.Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
                mainHandler.post {
                    if (recording) {
                        timerView.text = formatted
                        levelView.text = barText
                    }
                }
            }
        }

        val btnAction = TextView(context).apply {
            text = "Start Recording"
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
            scope.cancel()
        }

        btnAction.setOnClickListener {
            if (!recording) {
                synchronized(bufferLock) { pcmBuffer.reset() }
                val ok = recorder.start(scope)
                if (!ok) {
                    Toast.makeText(context, "Could not start microphone recorder.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                recording = true
                startedAtMs = System.currentTimeMillis()
                statusView.text = "Recording… speak clearly"
                btnAction.text = "Stop & Attach"
            } else {
                recording = false
                recorder.stop()
                val pcmBytes = synchronized(bufferLock) { pcmBuffer.toByteArray() }
                if (pcmBytes.size < AudioRecorder.SAMPLE_RATE / 2) {
                    Toast.makeText(context, "Recording was too short. Please record at least 0.5 seconds.", Toast.LENGTH_SHORT).show()
                    statusView.text = "Tap Start to record again"
                    btnAction.text = "Start Recording"
                    return@setOnClickListener
                }

                val dir = File(context.filesDir, "chat_attachments").apply { mkdirs() }
                val name = "voice_${System.currentTimeMillis()}.wav"
                val wavFile = File(dir, name)
                val wavBytes = StudyVoiceCodec.pcm16ToWav(pcmBytes, AudioRecorder.SAMPLE_RATE, 1)
                val written = runCatching {
                    wavFile.writeBytes(wavBytes)
                    true
                }.getOrDefault(false)

                if (!written || !wavFile.isFile || wavFile.length() <= 44L) {
                    runCatching { wavFile.delete() }
                    Toast.makeText(context, "Could not save voice recording.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }

                dialog.dismiss()
                onRecorded(
                    DocumentAnalysisClient.SelectedDocument(
                        uri = Uri.fromFile(wavFile),
                        name = name,
                        mimeType = "audio/wav",
                        savedPath = wavFile.absolutePath
                    )
                )
            }
        }

        dialog.show()
    }
}
