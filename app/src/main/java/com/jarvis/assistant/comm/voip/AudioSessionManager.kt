package com.jarvis.assistant.comm.voip

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Standard-SDK audio focus and communication routing manager for VoIP & Gemini Live sessions.
 * Uses API 31+ `setCommunicationDevice()` (guarded by BLUETOOTH_CONNECT) with clean API 26-30 fallback.
 */
class AudioSessionManager(
    context: Context,
    private val onFocusLost: (() -> Unit)? = null,
    private val onFocusGained: (() -> Unit)? = null
) {
    enum class Route { EARPIECE, SPEAKER, BLUETOOTH, WIRED }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var active: Boolean = false
    private var scoStarted: Boolean = false

    fun acquire(speakerOn: Boolean = false): Boolean {
        if (active) return true
        previousMode = audioManager.mode

        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener { focus ->
                when (focus) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onFocusLost?.invoke()
                    AudioManager.AUDIOFOCUS_GAIN -> onFocusGained?.invoke()
                }
            }
            .build()

        val granted = audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) return false

        focusRequest = req
        active = true
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        setRoute(if (speakerOn) Route.SPEAKER else Route.EARPIECE)
        return true
    }

    fun setMuted(muted: Boolean) {
        audioManager.isMicrophoneMute = muted
    }

    @Suppress("DEPRECATION")
    fun setRoute(route: Route) {
        if (!active) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val targetTypes = when (route) {
                Route.SPEAKER -> listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                Route.EARPIECE -> listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
                Route.WIRED -> listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
                Route.BLUETOOTH -> {
                    val hasBtPerm = ContextCompat.checkSelfPermission(
                        appContext,
                        Manifest.permission.BLUETOOTH_CONNECT
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasBtPerm) return
                    listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
            }
            val match = audioManager.availableCommunicationDevices.firstOrNull { it.type in targetTypes }
            if (match != null) {
                runCatching { audioManager.setCommunicationDevice(match) }
            }
            return
        }

        when (route) {
            Route.SPEAKER -> audioManager.isSpeakerphoneOn = true
            Route.EARPIECE, Route.WIRED -> {
                if (scoStarted) {
                    runCatching { audioManager.stopBluetoothSco(); audioManager.isBluetoothScoOn = false }
                    scoStarted = false
                }
                audioManager.isSpeakerphoneOn = false
            }
            Route.BLUETOOTH -> {
                audioManager.isSpeakerphoneOn = false
                runCatching {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                    scoStarted = true
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun release() {
        if (!active) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else if (scoStarted) {
            runCatching {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            }
            scoStarted = false
        }
        audioManager.isMicrophoneMute = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            audioManager.isSpeakerphoneOn = false
        }
        audioManager.mode = previousMode
        focusRequest?.let { req -> audioManager.abandonAudioFocusRequest(req) }
        focusRequest = null
        active = false
    }
}
