package com.jarvis.assistant.updates

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.notifications.JarvisNotifKind
import com.jarvis.assistant.notifications.JarvisNotificationHub
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.ui.settings.SoftwareUpdatesActivity
import java.util.concurrent.atomic.AtomicInteger

/**
 * Theme-synchronized premium updater notifications: available updates, live animated download percentages,
 * verified install-ready prompt, Android install confirmation, and clear error states.
 */
object OtaNotifier {
    const val CHANNEL_ID = "jarvis_app_updates"
    const val ID_AVAILABLE = 8147
    const val ID_DOWNLOADING = 8148
    const val ID_READY = 8149
    const val ID_CONFIRM = 8150
    const val ID_FAILED = 8151

    private val lastDownloadPercent = AtomicInteger(-1)

    fun available(context: Context, release: OtaRelease) {
        if (!canPost(context)) return
        ensureChannel(context)
        val open = Intent(context, SoftwareUpdatesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        JarvisNotificationHub.postIntelligentAlert(
            context = context,
            id = ID_AVAILABLE,
            tag = "UPDATE AVAILABLE",
            title = "JARVIS ${release.versionName} Available",
            subtitle = summary(release, "A newer build is ready to download (${OtaFormat.bytes(release.sizeBytes)})."),
            footer = "Tap to view release notes & update now",
            kind = JarvisNotifKind.UPDATE_AVAILABLE,
            openTab = MainActivity.TAB_UPDATES,
            customIntent = open,
            channelId = CHANNEL_ID,
            ongoing = false
        )
    }

    fun downloading(context: Context, release: OtaRelease, percent: Int, detail: String? = null) {
        if (!canPost(context)) return
        ensureChannel(context)
        val pct = percent.coerceIn(0, 100)
        val prev = lastDownloadPercent.get()
        if (prev >= 0 && kotlin.math.abs(pct - prev) < 4 && pct < 100) return
        lastDownloadPercent.set(pct)
        val open = Intent(context, SoftwareUpdatesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        JarvisNotificationHub.postIntelligentAlert(
            context = context,
            id = ID_DOWNLOADING,
            tag = "DOWNLOADING UPDATE",
            title = "Updating JARVIS · ${release.versionName}",
            subtitle = detail ?: "Downloading verified release package ($pct%)…",
            footer = "Downloading in background · Tap to open Updater",
            kind = JarvisNotifKind.UPDATE_PROGRESS,
            openTab = MainActivity.TAB_UPDATES,
            customIntent = open,
            channelId = CHANNEL_ID,
            ongoing = true,
            percent = pct
        )
    }

    fun clearDownloading(context: Context) {
        lastDownloadPercent.set(-1)
        runCatching { NotificationManagerCompat.from(context).cancel(ID_DOWNLOADING) }
    }

    fun ready(context: Context, release: OtaRelease) {
        clearDownloading(context)
        if (!canPost(context)) return
        ensureChannel(context)
        val open = Intent(context, SoftwareUpdatesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        JarvisNotificationHub.postIntelligentAlert(
            context = context,
            id = ID_READY,
            tag = "UPDATE READY",
            title = "JARVIS ${release.versionName} Ready to Install",
            subtitle = "Downloaded and signature-verified (${OtaFormat.bytes(release.sizeBytes)}).",
            footer = "Tap to review & install seamlessly",
            kind = JarvisNotifKind.UPDATE_READY,
            openTab = MainActivity.TAB_UPDATES,
            customIntent = open,
            channelId = CHANNEL_ID,
            ongoing = false,
            percent = 100
        )
    }

    fun failed(context: Context, text: String) {
        clearDownloading(context)
        if (!canPost(context)) return
        ensureChannel(context)
        val open = Intent(context, SoftwareUpdatesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        JarvisNotificationHub.postIntelligentAlert(
            context = context,
            id = ID_FAILED,
            tag = "UPDATE ATTENTION",
            title = "JARVIS Update Not Installed",
            subtitle = text,
            footer = "Tap to inspect in Software Updates",
            kind = JarvisNotifKind.ALERT_WARNING,
            openTab = MainActivity.TAB_UPDATES,
            customIntent = open,
            channelId = CHANNEL_ID,
            ongoing = false
        )
    }

    /** Android's own install confirmation, when it could not be opened directly because JARVIS was in the background. */
    fun confirmInstall(context: Context, confirmation: Intent) {
        clearDownloading(context)
        if (!canPost(context)) return
        ensureChannel(context)
        JarvisNotificationHub.postIntelligentAlert(
            context = context,
            id = ID_CONFIRM,
            tag = "INSTALL CONFIRMATION",
            title = "Finish Updating JARVIS",
            subtitle = "Tap to confirm installation with Android.",
            footer = "One final confirmation completes your update",
            kind = JarvisNotifKind.UPDATE_READY,
            openTab = MainActivity.TAB_UPDATES,
            customIntent = confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            channelId = CHANNEL_ID,
            ongoing = false,
            percent = 100
        )
    }

    fun clearInstallPrompts(context: Context) {
        clearDownloading(context)
        val manager = NotificationManagerCompat.from(context)
        manager.cancel(ID_CONFIRM)
        manager.cancel(ID_READY)
        manager.cancel(ID_AVAILABLE)
    }

    fun workSpaceConfirmInstall(context: Context, confirmation: Intent) {
        if (!canPost(context)) return
        ensureChannel(context)
        JarvisNotificationHub.postIntelligentAlert(
            context = context,
            id = ID_CONFIRM + 100,
            tag = "WORKSPACE INSTALL",
            title = "Finish Installing JARVIS WorkSpace",
            subtitle = "Tap to confirm JARVIS WorkSpace installation with Android.",
            footer = "One final confirmation completes installation",
            kind = JarvisNotifKind.UPDATE_READY,
            openTab = MainActivity.TAB_UPDATES,
            customIntent = confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            channelId = CHANNEL_ID,
            ongoing = false,
            percent = 100
        )
    }

    fun workSpaceInstalled(context: Context, versionName: String, launchIntent: Intent?) {
        if (!canPost(context)) return
        ensureChannel(context)
        val target = launchIntent ?: Intent(context, SoftwareUpdatesActivity::class.java)
            .putExtra(SoftwareUpdatesActivity.EXTRA_FOCUS_WORKSPACE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        JarvisNotificationHub.postIntelligentAlert(
            context = context,
            id = ID_READY + 100,
            tag = "WORKSPACE INSTALLED",
            title = "JARVIS WorkSpace v$versionName Ready",
            subtitle = "Installation confirmed by Android. Tap to launch JARVIS WorkSpace.",
            footer = "Tap to open independent JARVIS WorkSpace app",
            kind = JarvisNotifKind.UPDATE_READY,
            openTab = MainActivity.TAB_UPDATES,
            customIntent = target,
            channelId = CHANNEL_ID,
            ongoing = false,
            percent = 100
        )
    }

    fun clearWorkSpaceInstalled(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_READY + 100) }
    }

    private fun summary(release: OtaRelease, fallback: String): String {
        val notes = release.releaseNotes.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("-") }?.trimStart('-', ' ')
        return if (notes.isNullOrBlank()) fallback else notes.take(180)
    }

    private fun canPost(context: Context): Boolean {
        val enabled = runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
        if (!enabled) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "JARVIS software updates", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Tells you when a JARVIS update is available, downloading, ready or needs your confirmation"
                setShowBadge(true)
            }
        )
    }
}
