package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import android.content.Intent
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.mindfresh.play.MindFreshGames
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import com.jarvis.assistant.mindfresh.play.MindFreshSmartPlayLines
import com.jarvis.assistant.mindfresh.play.SmartPlay
import com.jarvis.assistant.mindfresh.play.SmartPlayIntent
import com.jarvis.assistant.mindfresh.play.data.PlayStore

/**
 * Connects chat and voice to MindFresh. Decisions are made on-device by [SmartPlay]; a message that is not about
 * games returns null, so normal conversation (and its API calls) is untouched.
 */
object MindFreshChatBridge {
    /** Lives for the process, which is the "session" for remembering recent offers and cooldowns. */
    private val smartPlay = SmartPlay()

    /** A reply to show or speak, or null when the message is not for MindFresh. */
    @Synchronized
    fun handle(context: Context, text: String): String? {
        val app = context.applicationContext
        val setting = runCatching { JarvisApp.instance.preferences.language }.getOrNull()
        val language = MindFreshLanguage.detect(text, setting)
        val store = PlayStore(app)
        return when (val intent = smartPlay.interpret(text, language)) {
            SmartPlayIntent.None -> null
            is SmartPlayIntent.Reply -> intent.text
            is SmartPlayIntent.Suggest -> intent.reply
            is SmartPlayIntent.Start -> {
                val game = MindFreshGames.byId(intent.gameId) ?: return null
                smartPlay.noteGameStarted(game.id)
                launch(app, MindFreshPlayActivity.intentForGame(app, game.id))
                MindFreshSmartPlayLines.startedLine().fill(language, game.title)
            }
            SmartPlayIntent.OpenLauncher -> {
                launch(app, MindFreshPlayActivity.intentForLauncher(app))
                MindFreshSmartPlayLines.openingLine().get(language)
            }
            SmartPlayIntent.Resume -> {
                val saved = store.lastSavedGameId()
                if (saved == null) MindFreshSmartPlayLines.noActive.get(language)
                else {
                    launch(app, MindFreshPlayActivity.intentForResume(app, saved))
                    MindFreshSmartPlayLines.resumedLine().get(language)
                }
            }
            // Backgrounding a game already pauses and saves it, so "pause" only needs to confirm that.
            SmartPlayIntent.Pause ->
                if (store.lastSavedGameId() == null) MindFreshSmartPlayLines.noActive.get(language)
                else MindFreshSmartPlayLines.paused.get(language)
            SmartPlayIntent.Exit -> {
                val saved = store.lastSavedGameId()
                if (saved == null) MindFreshSmartPlayLines.noActive.get(language)
                else {
                    store.clearSession(saved)
                    MindFreshSmartPlayLines.exited.get(language)
                }
            }
        }
    }

    private fun launch(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
