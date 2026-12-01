package com.jarvis.assistant.persona

import android.content.Context
import com.jarvis.assistant.audio.VoiceIntentGate

/**
 * Whoever is called wakes up: "Hey Kyraa" / "Hello Kyraa" starts the conversation as Kyraa, "Hey Jarvis" starts it as Jarvis.
 * It only records the choice (the next voice session is built for that persona), so it is safe to call before the session starts.
 */
object WakePersona {
    /** [heard] is what the user said (a wake phrase, or a wake phrase with a request after it). Returns who was called, if anyone. */
    fun applyFor(ctx: Context, heard: String): VoiceIntentGate.WakeTarget? {
        val target = VoiceIntentGate.wakeTarget(heard) ?: return null
        when (target) {
            VoiceIntentGate.WakeTarget.KYRAA -> if (!KyraaMode.isActive(ctx)) KyraaMode.setActive(ctx, true)
            VoiceIntentGate.WakeTarget.JARVIS -> if (KyraaMode.isActive(ctx)) KyraaMode.setActive(ctx, false)
        }
        return target
    }
}
