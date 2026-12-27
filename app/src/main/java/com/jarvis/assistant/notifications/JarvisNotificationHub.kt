package com.jarvis.assistant.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.provider.LiveWorkProgress
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.util.ThemeManager
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class JarvisNotifKind {
    BUILD_PROGRESS,
    BUILD_DONE,
    UPDATE_AVAILABLE,
    UPDATE_PROGRESS,
    UPDATE_READY,
    ALERT_WARNING,
    INTELLIGENCE
}

/**
 * Single central hub for JARVIS Android notifications (Section H).
 * Uses native [NotificationCompat] styles (no custom RemoteViews, no "100%" badges, no ALL-CAPS tags),
 * clean monochrome status-bar icon ([R.drawable.ic_stat_jarvis]), active theme accent via [ThemeManager],
 * lock-screen privacy ([NotificationCompat.VISIBILITY_PRIVATE]), grouping, 2-minute alert cooldown,
 * and strict foreground/chatbox suppression via [NotificationPolicy].
 */
object JarvisNotificationHub {
    const val CHANNEL_BIG_WORK_DONE = "jarvis_big_work_done"
    const val CHANNEL_WORK_PROGRESS = "jarvis_big_work_progress"
    const val CHANNEL_NEEDS_ATTENTION = "jarvis_needs_attention"

    // Legacy channel IDs retired cleanly during ensureChannels() so Android settings stay tidy.
    private const val LEGACY_CHANNEL_BUILDS = "jarvis_live_builds"
    private const val LEGACY_CHANNEL_INTELLIGENCE = "jarvis_intelligence"

    private const val GROUP_BIG_WORK = "com.jarvis.assistant.GROUP_BIG_WORK"
    private const val ID_BIG_WORK_SUMMARY = 9200
    const val ID_LIVE_BUILD = 9201
    const val ID_BUILD_DONE = 9202
    const val ID_INTELLIGENCE_BASE = 9220

    private val lastProgressPostMs = AtomicLong(0L)
    private val lastAlertSentMs = AtomicLong(0L)
    private val workStartMs = AtomicLong(0L)
    private val activeWorkId = AtomicInteger(ID_LIVE_BUILD)
    private val activeCompletedCount = AtomicInteger(0)
    @Volatile private var lastPostedPercent = -1
    @Volatile private var wasWorking = false
    @Volatile private var appInForeground = false
    @Volatile private var chatVisible = false
    @Volatile private var currentWorkProducedDeliverable = false
    @Volatile private var currentWorkExplicitBackground = false

    fun onAppForegroundChanged(context: Context, inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) {
            cancelBuildProgress(context.applicationContext)
        }
    }

    fun onChatVisibleChanged(context: Context, visible: Boolean) {
        chatVisible = visible
        if (visible) {
            cancelBuildProgress(context.applicationContext)
            activeCompletedCount.set(0)
        }
    }

    fun isAppInForeground(): Boolean = appInForeground
    fun isChatVisible(): Boolean = chatVisible

    fun onEngineProgress(context: Context, progress: LiveWorkProgress) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val settings = JarvisNotificationSettings(app)

        if (progress.isWorking) {
            if (!wasWorking) {
                wasWorking = true
                workStartMs.set(if (progress.startedAtMs > 0L) progress.startedAtMs else now)
                currentWorkProducedDeliverable = progress.producedDeliverable ||
                    NotificationPolicy.looksLikeDeliverable(progress.taskTitle, progress.target, progress.actionText)
                currentWorkExplicitBackground = progress.explicitBackground
            } else {
                if (progress.producedDeliverable ||
                    NotificationPolicy.looksLikeDeliverable(progress.taskTitle, progress.target, progress.actionText)
                ) {
                    currentWorkProducedDeliverable = true
                }
                if (progress.explicitBackground) currentWorkExplicitBackground = true
            }

            val elapsed = (now - workStartMs.get()).coerceAtLeast(0L)
            val decision = NotificationPolicy.decide(
                WorkEventInput(
                    mode = settings.workMode,
                    appInForeground = appInForeground,
                    chatVisible = chatVisible,
                    eventType = WorkEventType.PROGRESS,
                    elapsedMs = elapsed,
                    producedDeliverable = currentWorkProducedDeliverable,
                    explicitBackgroundTask = currentWorkExplicitBackground,
                    lastAlertSentMs = lastAlertSentMs.get(),
                    nowMs = now
                )
            )
            if (decision.action != WorkNotificationAction.QUIET_PROGRESS) {
                cancelBuildProgress(app)
                return
            }

            val prevMs = lastProgressPostMs.get()
            val pctChanged = kotlin.math.abs(progress.percent - lastPostedPercent) >= 5
            if (lastPostedPercent >= 0 && !pctChanged && (now - prevMs) < 1_000L) return
            lastProgressPostMs.set(now)
            lastPostedPercent = progress.percent

            val title = NotificationPolicy.cleanTitle(progress.taskTitle, WorkEventType.PROGRESS, currentWorkProducedDeliverable)
            val phase = progress.actionText.ifBlank { "Working" }
            val sub = if (progress.target.isNotBlank()) "$phase · ${progress.target}" else phase
            postWorkProgressInternal(app, title, sub, progress.percent)
            return
        }

        if (!wasWorking) return
        val elapsed = (now - workStartMs.get()).coerceAtLeast(0L)
        val producedDeliverable = progress.producedDeliverable ||
            currentWorkProducedDeliverable ||
            NotificationPolicy.looksLikeDeliverable(progress.taskTitle, progress.target, progress.actionText)
        val explicitBg = progress.explicitBackground || currentWorkExplicitBackground
        wasWorking = false
        lastPostedPercent = -1
        workStartMs.set(0L)
        currentWorkProducedDeliverable = false
        currentWorkExplicitBackground = false
        cancelBuildProgress(app)

        val eventType = when {
            progress.requiresUserAction -> WorkEventType.NEEDS_ACTION
            progress.paused -> WorkEventType.PAUSED
            progress.failed -> WorkEventType.FAILURE
            progress.percent >= 100 || progress.actionText.equals("Done", ignoreCase = true) -> WorkEventType.COMPLETE
            else -> return
        }
        val inferredAction = progress.requiresUserAction ||
            (eventType == WorkEventType.FAILURE && NotificationPolicy.looksLikeActionRequired(progress.target, progress.actionText))

        val decision = NotificationPolicy.decide(
            WorkEventInput(
                mode = settings.workMode,
                appInForeground = appInForeground,
                chatVisible = chatVisible,
                eventType = eventType,
                elapsedMs = elapsed,
                producedDeliverable = producedDeliverable,
                explicitBackgroundTask = explicitBg,
                requiresUserAction = inferredAction,
                autoRetrying = progress.autoRetrying,
                lastAlertSentMs = lastAlertSentMs.get(),
                nowMs = now
            )
        )
        if (decision.action == WorkNotificationAction.SILENT) return

        // Shared Section H + Section J decision brain: call OR notify OR silent (never both!).
        val callSettings = com.jarvis.assistant.call.incoming.CallSettings(app)
        val callHistory = com.jarvis.assistant.call.incoming.CallHistoryStore(app)
        val notifMgr = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val isDnd = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            (notifMgr?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL) != NotificationManager.INTERRUPTION_FILTER_ALL
        val telecomMgr = app.getSystemService(Context.TELECOM_SERVICE) as? android.telecom.TelecomManager
        val onCall = runCatching { telecomMgr?.isInCall == true }.getOrDefault(false) ||
            com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.isChatboxCallActive()
        val eventId = "work_${progress.taskTitle.hashCode()}_${now / 60_000L}"
        val callDec = com.jarvis.assistant.call.incoming.CallDecision.decide(
            com.jarvis.assistant.call.incoming.CallDecision.Input(
                eventId = eventId,
                isAppForeground = appInForeground,
                isChatVisible = chatVisible,
                workKind = if (producedDeliverable || elapsed >= NotificationPolicy.BIG_WORK_MIN_MS || explicitBg) {
                    NotificationPolicy.WorkSize.BIG
                } else {
                    NotificationPolicy.WorkSize.SMALL
                },
                isSuccess = eventType == WorkEventType.COMPLETE,
                requiresUserAction = inferredAction,
                explicitlyRequestedCall = progress.explicitlyRequestedCall,
                mode = callSettings.mode,
                allowUrgentCalls = callSettings.allowUrgentCalls,
                hourOfDay24 = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
                quietStartHour = callSettings.quietStartHour,
                quietEndHour = callSettings.quietEndHour,
                isDndActive = isDnd,
                isAlreadyOnCall = onCall,
                alreadyRangForEvent = callHistory.hasRangFor(eventId)
            )
        )
        if (callDec.outcome == com.jarvis.assistant.call.incoming.CallDecision.Outcome.CALL_USER) {
            val summary = progress.target.ifBlank { NotificationPolicy.cleanTitle(progress.taskTitle, eventType, producedDeliverable) }
            if (com.jarvis.assistant.call.incoming.JarvisCallManager.startIncomingCall(app, eventId, summary)) {
                return
            }
        }

        val title = NotificationPolicy.cleanTitle(progress.taskTitle, eventType, producedDeliverable)
        val body = when (decision.action) {
            WorkNotificationAction.NEEDS_ACTION ->
                progress.target.ifBlank { "Action needed in ChatBox before this task can continue." }
            WorkNotificationAction.COMPLETE_BIG ->
                if (progress.target.isNotBlank()) progress.target else "Ready to open in ChatBox."
            else -> return
        }
        postWorkOutcome(
            context = app,
            id = ID_LIVE_BUILD,
            title = title,
            body = body,
            needsAttention = decision.action == WorkNotificationAction.NEEDS_ACTION,
            alerting = decision.alerting,
            publicText = if (decision.action == WorkNotificationAction.NEEDS_ACTION) "Jarvis needs your input" else "Jarvis finished a task",
            customIntent = null,
            openTab = MainActivity.TAB_CHAT,
            groupBigWork = decision.action == WorkNotificationAction.COMPLETE_BIG
        )
    }

    /** Posts a single non-ringing Section H summary after an incoming call is declined, replied to, or missed. */
    fun postIncomingCallSummary(context: Context, eventId: String, title: String, body: String) {
        val app = context.applicationContext
        if (!canPost(app)) return
        ensureChannels(app)
        val notifId = ID_INTELLIGENCE_BASE + (kotlin.math.abs(eventId.hashCode()) % 50)
        val openIntent = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT)
        val pending = PendingIntent.getActivity(
            app, eventId.hashCode() and 0x7FFF, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismissPending = buildDismissPendingIntent(app, notifId)
        val publicVer = NotificationCompat.Builder(app, CHANNEL_BIG_WORK_DONE)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis update")
            .setContentText("Tap to view call summary")
            .build()
        val notif = NotificationCompat.Builder(app, CHANNEL_BIG_WORK_DONE)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setColor(ThemeManager.getThemeAccentColor())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVer)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pending)
            .addAction(0, "Open", pending)
            .addAction(0, "Dismiss", dismissPending)
            .build()
        safeNotify(app, notifId, notif)
    }

    private fun buildDismissPendingIntent(context: Context, notificationId: Int): PendingIntent {
        val dismissIntent = Intent(context, NotificationDismissReceiver::class.java)
            .setAction(NotificationDismissReceiver.ACTION_DISMISS)
            .putExtra(NotificationDismissReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        return PendingIntent.getBroadcast(
            context,
            notificationId + 10_000,
            dismissIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** Routes image generation/edit jobs through the exact same intelligent notification rules. */
    fun onImageJobEvent(
        context: Context,
        title: String,
        body: String,
        isProgress: Boolean,
        percent: Int = 0,
        failed: Boolean = false,
        requiresUserAction: Boolean = false,
        elapsedMs: Long = 0L,
        previewIntent: Intent? = null
    ) {
        val app = context.applicationContext
        val settings = JarvisNotificationSettings(app)
        val now = System.currentTimeMillis()
        if (isProgress) {
            val decision = NotificationPolicy.decide(
                WorkEventInput(
                    mode = settings.workMode,
                    appInForeground = appInForeground,
                    chatVisible = chatVisible,
                    eventType = WorkEventType.PROGRESS,
                    elapsedMs = elapsedMs,
                    producedDeliverable = false,
                    explicitBackgroundTask = false,
                    lastAlertSentMs = lastAlertSentMs.get(),
                    nowMs = now
                )
            )
            if (decision.action == WorkNotificationAction.QUIET_PROGRESS) {
                postWorkProgressInternal(app, title, body, percent)
            } else {
                cancelBuildProgress(app)
            }
            return
        }

        cancelBuildProgress(app)
        val decision = NotificationPolicy.decide(
            WorkEventInput(
                mode = settings.workMode,
                appInForeground = appInForeground,
                chatVisible = chatVisible,
                eventType = if (failed) WorkEventType.FAILURE else WorkEventType.COMPLETE,
                elapsedMs = elapsedMs,
                producedDeliverable = !failed && elapsedMs >= NotificationPolicy.BIG_WORK_MIN_MS,
                explicitBackgroundTask = false,
                requiresUserAction = requiresUserAction || (failed && NotificationPolicy.looksLikeActionRequired(body)),
                lastAlertSentMs = lastAlertSentMs.get(),
                nowMs = now
            )
        )
        if (decision.action == WorkNotificationAction.SILENT) return
        postWorkOutcome(
            context = app,
            id = ID_BUILD_DONE,
            title = NotificationPolicy.cleanTitle(title, if (failed) WorkEventType.FAILURE else WorkEventType.COMPLETE, !failed),
            body = body,
            needsAttention = decision.action == WorkNotificationAction.NEEDS_ACTION,
            alerting = decision.alerting,
            publicText = if (failed) "Jarvis needs your attention" else "Image ready",
            customIntent = previewIntent,
            openTab = MainActivity.TAB_CHAT,
            groupBigWork = !failed
        )
    }

    /** Backwards-compatible wrapper used by [ChatFragment] / external callers; obeys [NotificationPolicy]. */
    fun postBuildProgress(context: Context, title: String, subtitle: String, percent: Int) {
        val app = context.applicationContext
        val settings = JarvisNotificationSettings(app)
        val decision = NotificationPolicy.decide(
            WorkEventInput(
                mode = settings.workMode,
                appInForeground = appInForeground,
                chatVisible = chatVisible,
                eventType = WorkEventType.PROGRESS,
                elapsedMs = if (workStartMs.get() > 0L) System.currentTimeMillis() - workStartMs.get() else 0L,
                producedDeliverable = NotificationPolicy.looksLikeDeliverable(title, subtitle, ""),
                lastAlertSentMs = lastAlertSentMs.get(),
                nowMs = System.currentTimeMillis()
            )
        )
        if (decision.action == WorkNotificationAction.QUIET_PROGRESS) {
            postWorkProgressInternal(app, title, subtitle, percent)
        }
    }

    private fun postWorkProgressInternal(context: Context, title: String, subtitle: String, percent: Int) {
        if (!canPost(context)) return
        ensureChannels(context)
        val pct = percent.coerceIn(0, 100)
        val indeterminate = pct <= 0
        val intent = PendingIntent.getActivity(
            context,
            activeWorkId.get(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val accent = runCatching { ThemeManager.getThemeAccentColor() }.getOrDefault(0)
        val contentText = if (indeterminate) subtitle else "$subtitle ($pct%)"

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_WORK_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis")
            .setContentText("Working in background")
            .build()

        val builder = NotificationCompat.Builder(context, CHANNEL_WORK_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, if (indeterminate) 0 else pct, indeterminate)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(intent)
        if (accent != 0) builder.setColor(accent)

        safeNotify(context, ID_LIVE_BUILD, builder.build())
    }

    fun cancelBuildProgress(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_LIVE_BUILD) }
    }

    private fun postWorkOutcome(
        context: Context,
        id: Int,
        title: String,
        body: String,
        needsAttention: Boolean,
        alerting: Boolean,
        publicText: String,
        customIntent: Intent?,
        openTab: Int,
        groupBigWork: Boolean
    ) {
        if (!canPost(context)) return
        ensureChannels(context)
        if (alerting) lastAlertSentMs.set(System.currentTimeMillis())

        val channelId = if (needsAttention) CHANNEL_NEEDS_ATTENTION else CHANNEL_BIG_WORK_DONE
        val accent = runCatching {
            if (needsAttention) ThemeManager.getThemeWarningColor() else ThemeManager.getThemeAccentColor()
        }.getOrDefault(0)
        val launch = customIntent ?: Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_TAB, openTab)
        val pending = PendingIntent.getActivity(
            context, id, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cleanBody = body.trim().replace(Regex("\\s+"), " ").take(320)
            .ifBlank { "Tap to open in Jarvis." }

        val publicVersion = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis")
            .setContentText(publicText)
            .build()

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(title)
            .setContentText(cleanBody)
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alerting)
            .setSilent(!alerting)
            .setCategory(if (needsAttention) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(if (needsAttention && alerting) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pending)
            .addAction(0, "Open", pending)
            .addAction(0, "Dismiss", buildDismissPendingIntent(context, id))
        if (cleanBody.length > 60) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(cleanBody))
        }
        if (accent != 0) builder.setColor(accent)
        runCatching {
            val large = BitmapFactory.decodeResource(context.resources, R.drawable.ic_jarvis_logo)
            if (large != null) builder.setLargeIcon(large)
        }
        if (groupBigWork) {
            builder.setGroup(GROUP_BIG_WORK)
        }
        safeNotify(context, id, builder.build())

        if (groupBigWork && activeCompletedCount.incrementAndGet() >= 2) {
            val summary = NotificationCompat.Builder(context, CHANNEL_BIG_WORK_DONE)
                .setSmallIcon(R.drawable.ic_stat_jarvis)
                .setContentTitle("Jarvis")
                .setContentText("${activeCompletedCount.get()} tasks finished")
                .setGroup(GROUP_BIG_WORK)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setSilent(true)
                .setContentIntent(pending)
            if (accent != 0) summary.setColor(accent)
            safeNotify(context, ID_BIG_WORK_SUMMARY, summary.build())
        }
    }

    /**
     * Clean native notification entry point used by [com.jarvis.assistant.updates.OtaNotifier].
     * Replaces legacy cybernetic RemoteViews / "100%" badges with native Android styling.
     */
    fun postIntelligentAlert(
        context: Context,
        id: Int = ID_INTELLIGENCE_BASE,
        tag: String = "",
        title: String,
        subtitle: String,
        footer: String = "",
        kind: JarvisNotifKind = JarvisNotifKind.INTELLIGENCE,
        openTab: Int = MainActivity.TAB_CHAT,
        customIntent: Intent? = null,
        channelId: String = CHANNEL_BIG_WORK_DONE,
        ongoing: Boolean = false,
        percent: Int = 0
    ) {
        if (!canPost(context)) return
        ensureChannels(context)
        val app = context.applicationContext
        val effectiveChannel = when (channelId) {
            LEGACY_CHANNEL_BUILDS -> CHANNEL_WORK_PROGRESS
            LEGACY_CHANNEL_INTELLIGENCE -> if (kind == JarvisNotifKind.ALERT_WARNING) CHANNEL_NEEDS_ATTENTION else CHANNEL_BIG_WORK_DONE
            else -> channelId
        }
        val accent = runCatching {
            when (kind) {
                JarvisNotifKind.ALERT_WARNING -> ThemeManager.getThemeWarningColor()
                JarvisNotifKind.BUILD_DONE, JarvisNotifKind.UPDATE_READY -> ThemeManager.getThemeSuccessColor()
                else -> ThemeManager.getThemeAccentColor()
            }
        }.getOrDefault(0)
        val launch = customIntent ?: Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_TAB, openTab)
        val pending = PendingIntent.getActivity(
            app, id, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cleanTitle = title.replace("✓", "").trim()
        val cleanBody = subtitle.trim().replace(Regex("\\s+"), " ").take(320)
        val isProgress = kind == JarvisNotifKind.UPDATE_PROGRESS || kind == JarvisNotifKind.BUILD_PROGRESS
        val pct = percent.coerceIn(0, 100)

        val publicVersion = NotificationCompat.Builder(app, effectiveChannel)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis")
            .setContentText(if (isProgress) "Updating…" else "Jarvis has an update for you")
            .build()

        val builder = NotificationCompat.Builder(app, effectiveChannel)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(cleanTitle)
            .setContentText(cleanBody)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(ongoing || isProgress)
            .setSilent(ongoing || isProgress)
            .setAutoCancel(!ongoing)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setCategory(
                when {
                    isProgress -> NotificationCompat.CATEGORY_PROGRESS
                    kind == JarvisNotifKind.ALERT_WARNING -> NotificationCompat.CATEGORY_ERROR
                    else -> NotificationCompat.CATEGORY_STATUS
                }
            )
            .setPriority(
                when {
                    ongoing || isProgress -> NotificationCompat.PRIORITY_LOW
                    kind == JarvisNotifKind.ALERT_WARNING -> NotificationCompat.PRIORITY_HIGH
                    else -> NotificationCompat.PRIORITY_DEFAULT
                }
            )
            .setContentIntent(pending)
        if (isProgress) {
            builder.setProgress(100, pct, pct <= 0)
        } else if (cleanBody.length > 60) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(cleanBody))
        }
        if (!ongoing && !isProgress) {
            builder.addAction(0, "Open", pending)
        }
        if (accent != 0) builder.setColor(accent)
        safeNotify(app, id, builder.build())
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        // Cleanly retire old noisy channels so Android Settings shows only the clean new set.
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_BUILDS) }
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_INTELLIGENCE) }

        if (nm.getNotificationChannel(CHANNEL_BIG_WORK_DONE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_BIG_WORK_DONE, "Big work finished", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Notifies once when websites, games, apps, or long background tasks finish"
                    setShowBadge(true)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_WORK_PROGRESS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_WORK_PROGRESS, "Background work progress", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Silent ongoing progress while big tasks run in the background"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_NEEDS_ATTENTION) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_NEEDS_ATTENTION, "Needs your attention", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Only when approval, permission, sign-in, or your decision is required"
                    setShowBadge(true)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
        }
    }

    private fun canPost(context: Context): Boolean {
        val enabled = runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
        if (!enabled) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun safeNotify(context: Context, id: Int, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
        } catch (_: Throwable) {
        }
    }
}
