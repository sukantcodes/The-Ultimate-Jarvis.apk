package com.jarvis.assistant.updates

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.io.FileInputStream

/**
 * Hands a verified `ai.jarrvis` WorkSpace APK to Android's supported PackageInstaller flow.
 * Always requires explicit user confirmation via Android's installer dialog.
 */
object WorkSpaceOtaInstaller {
    sealed class Outcome {
        data object Committed : Outcome()
        data class Failed(val message: String) : Outcome()
    }

    fun commit(context: Context, file: File, release: WorkSpaceRelease): Outcome {
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        var sessionId = -1
        return try {
            sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                FileInputStream(file).use { input ->
                    session.openWrite("workspace-${release.versionCode}.apk", 0L, file.length()).use { output ->
                        input.copyTo(output, 256 * 1024)
                        session.fsync(output)
                    }
                }
                val statusIntent = Intent(app, WorkSpaceInstallReceiver::class.java)
                    .setAction(WorkSpaceInstallReceiver.ACTION_STATUS)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(app, sessionId, statusIntent, flags)
                session.commit(pending.intentSender)
            }
            Outcome.Committed
        } catch (e: Exception) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            Outcome.Failed(e.message?.take(160) ?: "Android could not start the WorkSpace installer.")
        }
    }
}
