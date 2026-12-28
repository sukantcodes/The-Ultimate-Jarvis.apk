package com.jarvis.assistant.comm.voip

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Standard-SDK audio focus and communication routing manager for VoIP & Gemini Live sessions.
 * Handles API 26–34 gracefully without manufacturer-specific audio APIs.
 */
class AudioSessionManager(context: Context) {

    enum class Route { EARPIECE, SPEAKER, BLUETOOTH, WIRED }

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var active: Boolean = false

    @Suppress("DEPRECATION")
    fun acquire(speakerOn: Boolean = false): Boolean {
        if (active) return true
        previousMode = audioManager.mode

        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { /* handled by call session controller */ }
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            audioManager.requestAudioFocus(
                null,
                AudioManager.STREAM_VOICE_CALL,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        if (granted) {
            active = true
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isSpeakerphoneOn = speakerOn
        }
        return granted
    }

    @Suppress("DEPRECATION")
    fun setMuted(muted: Boolean) {
        audioManager.isMicrophoneMute = muted
    }

    @Suppress("DEPRECATION")
    fun setRoute(route: Route) {
        if (!active) return
        when (route) {
            Route.SPEAKER -> audioManager.isSpeakerphoneOn = true
            Route.EARPIECE, Route.WIRED -> audioManager.isSpeakerphoneOn = false
            Route.BLUETOOTH -> {
                audioManager.isSpeakerphoneOn = false
                runCatching {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun release() {
        if (!active) return
        runCatching {
            audioManager.stopBluetoothSco()
            audioManager.isBluetoothScoOn = false
        }
        audioManager.isMicrophoneMute = false
        audioManager.isSpeakerphoneOn = false
        audioManager.mode = previousMode
        focusRequest?.let { req ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioManager.abandonAudioFocusRequest(req)
            }
        }
        focusRequest = null
        active = false
    }
}
