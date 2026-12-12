package com.jarvis.assistant.ui.ultron

import android.app.Activity
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.ui.kyraa.KyraaSwitchOverlay

/**
 * One door for every persona switch animation. Jarvis and Kyraa keep their warm bounce-in; Ultron's arrival is
 * always the hostile takeover, no matter which screen summoned him. Leaving Ultron stays a normal switch.
 */
object PersonaSwitchAnimator {

    @Volatile
    private var lastPersona: PersonaMode.Persona = PersonaMode.Persona.JARVIS
    @Volatile
    private var seenFirst = false

    fun show(activity: Activity, target: PersonaMode.Persona) {
        val from = if (seenFirst) lastPersona else PersonaMode.current(activity)
        seenFirst = true
        val previous = lastPersona
        lastPersona = target
        if (target == PersonaMode.Persona.ULTRON && from != PersonaMode.Persona.ULTRON) {
            UltronTakeoverOverlay.show(activity, if (from == PersonaMode.Persona.ULTRON) previous else from)
        } else {
            KyraaSwitchOverlay.show(activity, target)
        }
    }
}
