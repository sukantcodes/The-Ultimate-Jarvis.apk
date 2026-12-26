package com.jarvis.assistant.call.incoming

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallsManager
import androidx.core.telecom.DisconnectCause
import com.jarvis.assistant.R
import com.jarvis.assistant.audio.wake.MicOwner
import com.jarvis.assistant.audio.wake.MicOwnershipCoordinator
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Self-managed incoming call manager backed by Jetpack Core-Telecom (`androidx.core:core-telecom`)
 * and `NotificationCompat.CallStyle.forIncomingCall` (Section J).
 *
 * Clearly identifies every call as Jarvis's own in-app call — never shows a fake phone number
 * or pretends to be a cellular call. Rings once for up to 30 seconds max, never re-rings for
 * the same eventId, respects DND and ongoing phone calls, and degrades honestly to a heads-up
 * CallStyle notification when Android 14+ `canUseFullScreenIntent()` is denied.
 */
object JarvisCallManager {
    private const val TAG = "JarvisCallManager"
    const val CHANNEL_ID = "jarvis_incoming_calls"
    const val NOTIFICATION_ID = 7301
    const val KEY_REMOTE_REPLY = "key_jarvis_call_quick_reply"

    const val EXTRA_EVENT_ID = "extra_event_id"
    const val EXTRA_SUMMARY = "extra_summary"
    const val EXTRA_SENSITIVE = "extra_sensitive"
    const val EXTRA_REPLY_TEXT = "extra_reply_text"

    data class ActiveRingState(
        val eventId: String,
        val displaySummary: String,
        val rawSummary: String,
        val isSensitive: Boolean,
        val startedAtMs: Long
    )

    private val _activeRing = MutableStateFlow<ActiveRingState?>(null)
    val activeRing: StateFlow<ActiveRingState?> = _activeRing.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var callsManager: CallsManager? = null
    private var registered = false
    private var activeRingtone: Ringtone? = null
    private var timeoutJob: Job? = null
    private var telecomJob: Job? = null
    private var activeCallControl: CallControlScope? = null

    fun ensureRegistered(context: Context) {
        if (registered) return
        val app = context.applicationContext
        runCatching {
            val mgr = CallsManager(app)
            mgr.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
            callsManager = mgr
            registered = true
            Log.i(TAG, "Registered Jarvis self-managed calling app with Core-Telecom")
        }.onFailure { err ->
            Log.w(TAG, "Core-Telecom registration unavailable on this device: ${err.message}")
        }
    }

    /** Android 14+ honest check for lock-screen full-screen intent permission. */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.canUseFullScreenIntent()
    }

    fun isPhoneLocked(context: Context): Boolean {
        val km = context.getSystemService(KeyguardManager::class.java) ?: return false
        return km.isKeyguardLocked
    }

    /** Starts a single Jarvis-initiated incoming call if permitted by [CallDecision]. */
    fun startIncomingCall(
        context: Context,
        eventId: String,
        rawSummary: String,
        isSensitive: Boolean = false
    ): Boolean {
        val app = context.applicationContext
        val history = CallHistoryStore(app)
        if (history.hasRangFor(eventId)) return false
        if (_activeRing.value != null) return false

        val unlocked = !isPhoneLocked(app)
        val displaySummary = CallDecision.buildOneLineSummary(rawSummary, isSensitive, unlocked)
        history.markRang(eventId, rawSummary)

        val ringState = ActiveRingState(
            eventId = eventId,
            displaySummary = displaySummary,
            rawSummary = rawSummary,
            isSensitive = isSensitive,
            startedAtMs = System.currentTimeMillis()
        )
        _activeRing.value = ringState

        ensureRegistered(app)
        ensureChannel(app)

        // Start foreground phoneCall service hosting ringtone + notification + 30s timeout.
        runCatching {
            val svcIntent = Intent(app, JarvisIncomingCallService::class.java)
                .setAction(JarvisIncomingCallService.ACTION_RING)
                .putExtra(EXTRA_EVENT_ID, eventId)
                .putExtra(EXTRA_SUMMARY, displaySummary)
                .putExtra(EXTRA_SENSITIVE, isSensitive)
            ContextCompat.startForegroundService(app, svcIntent)
        }.onFailure { err ->
            Log.w(TAG, "Could not start phoneCall FGS: ${err.message}; posting CallStyle notification directly")
            val nm = app.getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildIncomingNotification(app, ringState))
        }

        // Register the call with Core-Telecom so cellular calls & Bluetooth headsets coordinate cleanly.
        val mgr = callsManager
        if (mgr != null && registered) {
            telecomJob?.cancel()
            telecomJob = scope.launch {
                runCatching {
                    val attrs = CallAttributesCompat(
                        displayName = "Jarvis",
                        address = Uri.parse("jarvis://assistant/internal"),
                        direction = CallAttributesCompat.DIRECTION_INCOMING,
                        callType = CallAttributesCompat.CALL_TYPE_AUDIO_CALL
                    )
                    mgr.addCall(
                        attrs,
                        onAnswer = { _ -> onAnswered(app, eventId) },
                        onDisconnect = { _ -> stopRinging(app) },
                        onSetActive = { },
                        onSetInactive = { }
                    ) {
                        activeCallControl = this
                    }
                }.onFailure { err ->
                    Log.w(TAG, "Core-Telecom addCall fallback (UI/CallStyle still active): ${err.message}")
                }
            }
        }

        startRingtoneAndVibration(app)
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(CallSettings.MAX_RING_DURATION_MS)
            if (_activeRing.value?.eventId == eventId) {
                onMissedTimeout(app, eventId, rawSummary)
            }
        }
        return true
    }

    fun buildIncomingNotification(context: Context, state: ActiveRingState): Notification {
        ensureChannel(context)
        val fullScreenIntent = Intent(context, IncomingCallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_EVENT_ID, state.eventId)
            .putExtra(EXTRA_SUMMARY, state.displaySummary)
            .putExtra(EXTRA_SENSITIVE, state.isSensitive)
        val fsiPending = PendingIntent.getActivity(
            context, 7302, fullScreenIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val answerIntent = Intent(context, CallActionReceiver::class.java)
            .setAction(CallActionReceiver.ACTION_ANSWER)
            .putExtra(EXTRA_EVENT_ID, state.eventId)
            .putExtra(EXTRA_SUMMARY, state.rawSummary)
        val answerPending = PendingIntent.getBroadcast(
            context, 7303, answerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val declineIntent = Intent(context, CallActionReceiver::class.java)
            .setAction(CallActionReceiver.ACTION_DECLINE)
            .putExtra(EXTRA_EVENT_ID, state.eventId)
            .putExtra(EXTRA_SUMMARY, state.rawSummary)
        val declinePending = PendingIntent.getBroadcast(
            context, 7304, declineIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val replyInput = RemoteInput.Builder(KEY_REMOTE_REPLY)
            .setLabel("Reply without answering…")
            .build()
        val replyIntent = Intent(context, CallActionReceiver::class.java)
            .setAction(CallActionReceiver.ACTION_QUICK_REPLY)
            .putExtra(EXTRA_EVENT_ID, state.eventId)
            .putExtra(EXTRA_SUMMARY, state.rawSummary)
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPending = PendingIntent.getBroadcast(context, 7305, replyIntent, replyFlags)

        val caller = Person.Builder()
            .setName("Jarvis")
            .setImportant(true)
            .build()

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis call")
            .setContentText("Jarvis ko kuch batana hai")
            .build()

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setColor(ThemeManager.getThemeAccentColor())
            .setContentTitle("Jarvis · In-App Call")
            .setContentText(state.displaySummary)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, declinePending, answerPending))
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_stat_jarvis,
                    "Reply",
                    replyPending
                ).addRemoteInput(replyInput).build()
            )
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(if (state.isSensitive) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setPublicVersion(publicVersion)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fsiPending)

        if (canUseFullScreenIntent(context)) {
            builder.setFullScreenIntent(fsiPending, true)
        }
        return builder.build()
    }

    fun onAnswered(context: Context, eventId: String) {
        val state = _activeRing.value
        val summary = state?.rawSummary ?: "Aapka kaam pura ho gaya hai"
        CallHistoryStore(context).updateOutcome(eventId, CallHistoryStore.Outcome.ANSWERED)
        stopRinging(context)
        MicOwnershipCoordinator.acquire(MicOwner.CHATBOX_CALL)
        com.jarvis.assistant.ui.call.LiveVoiceCallActivity.launchIncomingCall(context, summary)
    }

    fun onDeclined(context: Context, eventId: String, summary: String) {
        CallHistoryStore(context).updateOutcome(eventId, CallHistoryStore.Outcome.DECLINED)
        stopRinging(context)
        com.jarvis.assistant.notifications.JarvisNotificationHub.postIncomingCallSummary(
            context, eventId, "Jarvis call declined", summary
        )
    }

    fun onQuickReply(context: Context, eventId: String, summary: String, replyText: String) {
        CallHistoryStore(context).updateOutcome(eventId, CallHistoryStore.Outcome.QUICK_REPLIED, replyText)
        stopRinging(context)
        // Save both reason and reply into ChatRepository + MemoryStore for seamless context.
        runCatching {
            com.jarvis.assistant.JarvisApp.instance.chatRepository.addCompletedTurn(
                userText = replyText,
                jarvisText = "[Incoming call summary] $summary — noted your reply: \"$replyText\""
            )
        }
        com.jarvis.assistant.notifications.JarvisNotificationHub.postIncomingCallSummary(
            context, eventId, "Replied to Jarvis call", "$summary → \"$replyText\""
        )
    }

    private fun onMissedTimeout(context: Context, eventId: String, summary: String) {
        CallHistoryStore(context).updateOutcome(eventId, CallHistoryStore.Outcome.MISSED)
        stopRinging(context)
        // Single missed-call notification, never rings a second time for the same eventId.
        com.jarvis.assistant.notifications.JarvisNotificationHub.postIncomingCallSummary(
            context, eventId, "Missed call from Jarvis", summary
        )
    }

    fun stopRinging(context: Context) {
        timeoutJob?.cancel()
        timeoutJob = null
        val ctrl = activeCallControl
        activeCallControl = null
        if (ctrl != null) {
            scope.launch {
                runCatching { ctrl.disconnect(android.telecom.DisconnectCause(android.telecom.DisconnectCause.LOCAL)) }
            }
        }
        telecomJob?.cancel()
        telecomJob = null
        _activeRing.value = null
        stopRingtoneAndVibration(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        nm?.cancel(NOTIFICATION_ID)
        runCatching { context.stopService(Intent(context, JarvisIncomingCallService::class.java)) }
    }

    private fun startRingtoneAndVibration(context: Context) {
        stopRingtoneAndVibration(context)
        val settings = CallSettings(context)
        val uri = settings.ringtoneUriString?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        runCatching {
            val rt = RingtoneManager.getRingtone(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                rt.isLooping = true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                rt.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
            rt.play()
            activeRingtone = rt
        }
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            val pattern = longArrayOf(0, 650, 900, 650)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        }
    }

    private fun stopRingtoneAndVibration(context: Context) {
        runCatching { activeRingtone?.stop() }
        activeRingtone = null
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.cancel()
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Jarvis incoming calls",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming in-app calls from Jarvis when big work finishes or you ask to be called"
            setShowBadge(true)
            setSound(null, null) // Ringtone is played cleanly by JarvisCallManager and stops instantly on action.
        }
        nm.createNotificationChannel(channel)
    }
}
