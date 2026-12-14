package com.jarvis.assistant.updates

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import com.jarvis.assistant.ui.settings.SoftwareUpdatesActivity

/**
 * Handles the optional "JARVIS WorkSpace" drawer launcher entry inside JARVIS (`com.jarvis.assistant`).
 * Zero shared process/DB/memory dependency: detects `ai.jarrvis`, launches via standard Intent, or offers install.
 */
object WorkSpaceLauncher {

    fun openOrOfferInstall(context: Context) {
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID)
        if (launchIntent != null) {
            runCatching {
                context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { err ->
                AlertDialog.Builder(context)
                    .setTitle("Could not launch JARVIS WorkSpace")
                    .setMessage(
                        "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is installed but could not be opened: " +
                            (err.message ?: "Unknown launch error")
                    )
                    .setPositiveButton("Software Updates") { _, _ -> openWorkSpaceUpdates(context) }
                    .setNegativeButton("Close", null)
                    .show()
            }
            return
        }

        val installed = WorkSpaceOtaVerifier.inspectInstalled(context)
        val message = if (installed.installed) {
            "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is installed without a launchable main activity. Check Software Updates to repair or reinstall it."
        } else {
            "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is an independent terminal, code editor, Linux environment, and agent hub.\n\nInstall it directly from Software Updates or GitHub Releases (workspace-v*)."
        }

        AlertDialog.Builder(context)
            .setTitle("JARVIS WorkSpace Not Installed")
            .setMessage(message)
            .setPositiveButton("Install / Check Updates") { _, _ -> openWorkSpaceUpdates(context) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun openWorkSpaceUpdates(context: Context) {
        val intent = Intent(context, SoftwareUpdatesActivity::class.java)
            .putExtra(SoftwareUpdatesActivity.EXTRA_FOCUS_WORKSPACE, true)
        context.startActivity(intent)
    }
}
