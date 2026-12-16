package com.jarvis.assistant.updates

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.jarvis.assistant.ui.settings.SoftwareUpdatesActivity

/**
 * Handles the "JARVIS WorkSpace" entry points inside JARVIS (`com.jarvis.assistant`).
 *
 * WorkSpace (`ai.jarrvis`) intentionally omits `CATEGORY_LAUNCHER` so it does not clutter the
 * Android app drawer, while exposing [WORKSPACE_ENTRY_ACTIVITY] cleanly via an explicit component.
 * Main JARVIS launches WorkSpace directly when installed & enabled, or opens WorkSpace installation
 * inside [SoftwareUpdatesActivity] when absent. Access never depends on any Home Screen shortcut.
 */
object WorkSpaceLauncher {

    const val WORKSPACE_ENTRY_ACTIVITY = "ai.antigem.MainActivity"

    fun entryComponent(): ComponentName =
        ComponentName(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, WORKSPACE_ENTRY_ACTIVITY)

    fun buildLaunchIntent(context: Context): Intent? {
        val installed = WorkSpaceOtaVerifier.inspectInstalled(context)
        if (!installed.installed || !installed.enabled) return null

        val pm = context.packageManager
        val explicit = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            component = entryComponent()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        val resolvedExplicit = pm.resolveActivity(explicit, PackageManager.MATCH_DEFAULT_ONLY)
            ?: pm.resolveActivity(Intent(Intent.ACTION_MAIN).setComponent(entryComponent()), 0)
        val info = resolvedExplicit?.activityInfo
        if (info != null && info.packageName == WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID && info.enabled && info.exported) {
            return explicit
        }

        // Backward-compatibility fallback for older installed WorkSpace versions that still used CATEGORY_LAUNCHER.
        return pm.getLaunchIntentForPackage(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Attempts to launch `ai.jarrvis` directly through its explicit entry component.
     * Returns null on success or an understandable error description when unavailable/blocked.
     */
    fun launchInstalled(context: Context): String? {
        val installed = WorkSpaceOtaVerifier.inspectInstalled(context)
        if (!installed.installed) {
            return "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is not installed."
        }
        if (!installed.enabled) {
            return "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is currently disabled in Android App Info."
        }
        val launchIntent = buildLaunchIntent(context)
            ?: return "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) does not expose a resolvable entry activity."
        return runCatching {
            context.startActivity(launchIntent)
            OtaNotifier.clearWorkSpaceInstalled(context)
        }.exceptionOrNull()?.let { err ->
            err.message?.takeIf { it.isNotBlank() } ?: "Android blocked launching JARVIS WorkSpace."
        }
    }

    fun openOrOfferInstall(context: Context) {
        val installed = WorkSpaceOtaVerifier.inspectInstalled(context)
        if (!installed.installed) {
            // Not installed: open Software Updates focused on the Install JARVIS WorkSpace flow
            // and fetch trusted WorkSpace release metadata.
            openWorkSpaceUpdates(context)
            return
        }

        if (!installed.enabled) {
            if (context !is Activity) {
                openWorkSpaceUpdates(context)
                return
            }
            AlertDialog.Builder(context)
                .setTitle("JARVIS WorkSpace is Disabled")
                .setMessage(
                    "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is installed but disabled on this device. Enable it in App Info to open it."
                )
                .setPositiveButton("App Info") { _, _ ->
                    val settingsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, null)
                    }
                    runCatching { context.startActivity(settingsIntent) }
                        .onFailure { openWorkSpaceUpdates(context) }
                }
                .setNeutralButton("Software Updates") { _, _ -> openWorkSpaceUpdates(context) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val launchIntent = buildLaunchIntent(context)
        if (launchIntent != null) {
            runCatching {
                context.startActivity(launchIntent)
                OtaNotifier.clearWorkSpaceInstalled(context)
            }.onFailure { err ->
                if (context !is Activity) {
                    openWorkSpaceUpdates(context)
                    return
                }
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

        if (context !is Activity) {
            openWorkSpaceUpdates(context)
            return
        }
        AlertDialog.Builder(context)
            .setTitle("JARVIS WorkSpace Repair Needed")
            .setMessage(
                "JARVIS WorkSpace (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}) is installed without a resolvable entry activity ($WORKSPACE_ENTRY_ACTIVITY). Open Software Updates to repair or reinstall it."
            )
            .setPositiveButton("Open Software Updates") { _, _ -> openWorkSpaceUpdates(context) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun openWorkSpaceUpdates(context: Context) {
        val intent = Intent(context, SoftwareUpdatesActivity::class.java)
            .putExtra(SoftwareUpdatesActivity.EXTRA_FOCUS_WORKSPACE, true)
            .putExtra(SoftwareUpdatesActivity.EXTRA_TRIGGER_WORKSPACE_CHECK, true)
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
