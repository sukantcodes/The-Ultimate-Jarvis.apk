package ai.antigem.data.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives Android PackageInstaller status callbacks for self-updates of JARVIS WorkSpace (`ai.jarrvis`)
 * and cleans up temporary update APKs after `MY_PACKAGE_REPLACED`.
 */
class WorkSpaceSelfInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        when (intent?.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                WorkSpaceUpdaterCoordinator.onPackageReplaced(app)
            }
            ACTION_INSTALL_STATUS -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    }
                    if (confirmation != null) {
                        WorkSpaceUpdaterCoordinator.onConfirmationNeeded(app, confirmation)
                    }
                    return
                }
                WorkSpaceUpdaterCoordinator.onInstallResult(
                    context = app,
                    status = status,
                    message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                )
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "ai.jarrvis.action.SELF_UPDATE_INSTALL_STATUS"
    }
}
