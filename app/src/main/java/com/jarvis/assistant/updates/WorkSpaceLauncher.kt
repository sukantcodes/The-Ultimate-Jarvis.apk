package com.jarvis.assistant.updates

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import com.jarvis.assistant.ui.settings.SoftwareUpdatesActivity

/**
 * Handles the "Install JARVIS WorkSpace" / "JARVIS WorkSpace" entry points inside JARVIS (`com.jarvis.assistant`).
 * Zero shared process/DB/memory dependency: detects `ai.jarrvis`, launches its real launcher activity directly,
 * or opens JARVIS's WorkSpace installation flow to fetch trusted metadata and install it.
 */
object WorkSpaceLauncher {

    fun buildLaunchIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Attempts to launch `ai.jarrvis` directly. Returns null on success or an error description when
     * Android prevents the launch or the package is unavailable.
     */
    fun launchInstalled(context: Context): String? {
        val launchIntent = buildLaunchIntent(context)
            ?: return "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) does not expose a launchable activity yet."
        return runCatching {
            context.startActivity(launchIntent)
        }.exceptionOrNull()?.let { err ->
            err.message?.takeIf { it.isNotBlank() } ?: "Android blocked launching JARVIS WorkSpace automatically."
        }
    }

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
        if (installed.installed) {
            AlertDialog.Builder(context)
                .setTitle("JARVIS WorkSpace Repair Needed")
                .setMessage(
                    "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is installed without a launchable main activity. Open Software Updates to repair or reinstall it."
                )
                .setPositiveButton("Open Software Updates") { _, _ -> openWorkSpaceUpdates(context) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        // Not installed: immediately open Software Updates focused on the Install JARVIS WorkSpace flow
        // and fetch trusted WorkSpace release metadata.
        openWorkSpaceUpdates(context)
    }

    fun openWorkSpaceUpdates(context: Context) {
        val intent = Intent(context, SoftwareUpdatesActivity::class.java)
            .putExtra(SoftwareUpdatesActivity.EXTRA_FOCUS_WORKSPACE, true)
            .putExtra(SoftwareUpdatesActivity.EXTRA_TRIGGER_WORKSPACE_CHECK, true)
        if (context !is android.app.Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
