package com.jarvis.assistant.call.incoming

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/** Handles Answer, Decline, and RemoteInput Quick-Reply actions for Jarvis incoming calls (Section J). */
class CallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val eventId = intent.getStringExtra(JarvisCallManager.EXTRA_EVENT_ID).orEmpty()
        val summary = intent.getStringExtra(JarvisCallManager.EXTRA_SUMMARY).orEmpty()

        when (action) {
            ACTION_ANSWER -> JarvisCallManager.onAnswered(context, eventId)
            ACTION_DECLINE -> JarvisCallManager.onDeclined(context, eventId, summary)
            ACTION_QUICK_REPLY -> {
                val remoteReply = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(JarvisCallManager.KEY_REMOTE_REPLY)
                    ?.toString()
                    ?.trim()
                val directReply = intent.getStringExtra(JarvisCallManager.EXTRA_REPLY_TEXT)?.trim()
                val text = remoteReply?.takeIf { it.isNotEmpty() } ?: directReply ?: "Okay 👍"
                JarvisCallManager.onQuickReply(context, eventId, summary, text)
            }
        }
    }

    companion object {
        const val ACTION_ANSWER = "com.jarvis.assistant.call.incoming.ACTION_ANSWER"
        const val ACTION_DECLINE = "com.jarvis.assistant.call.incoming.ACTION_DECLINE"
        const val ACTION_QUICK_REPLY = "com.jarvis.assistant.call.incoming.ACTION_QUICK_REPLY"
    }
}
