package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioManager

/** Reads whether any app is currently playing music or video, so the wake word can be made stricter. */
object WakeMediaState {
    fun isOtherAudioPlaying(context: Context): Boolean = try {
        (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.isMusicActive == true
    } catch (_: Exception) {
        false
    }
}
