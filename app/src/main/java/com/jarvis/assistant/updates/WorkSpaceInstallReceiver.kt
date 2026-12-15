package com.jarvis.assistant.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/** Receives PackageInstaller status callbacks for JARVIS WorkSpace (`ai.jarrvis`) installations. */
class WorkSpaceInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirmation != null) {
                WorkSpaceOtaManager.onConfirmationNeeded(context.applicationContext, confirmation)
            }
            return
        }
        val pendingResult = goAsync()
        WorkSpaceOtaManager.onInstallStatus(
            context = context.applicationContext,
            status = status,
            message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
            onFinished = { pendingResult.finish() }
        )
    }

    companion object {
        const val ACTION_STATUS = "com.jarvis.assistant.action.WORKSPACE_INSTALL_STATUS"
    }
}
