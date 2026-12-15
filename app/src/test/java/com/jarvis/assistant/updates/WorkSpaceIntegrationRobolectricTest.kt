package com.jarvis.assistant.updates

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.home.DrawerMenu
import com.jarvis.assistant.ui.settings.SoftwareUpdatesActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkSpaceIntegrationRobolectricTest {

    private val app: Application
        get() = RuntimeEnvironment.getApplication()

    private fun installWorkSpacePackage(
        enabled: Boolean = true,
        exposeDefaultMain: Boolean = true
    ) {
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val appInfo = ApplicationInfo().apply {
            packageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID
            this.enabled = enabled
        }
        val entryActivity = ActivityInfo().apply {
            packageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID
            name = WorkSpaceLauncher.WORKSPACE_ENTRY_ACTIVITY
            exported = true
            this.enabled = enabled
            applicationInfo = appInfo
        }
        val pkgInfo = PackageInfo().apply {
            packageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID
            versionName = "2.0.9-beta.7"
            @Suppress("DEPRECATION")
            versionCode = 168
            longVersionCode = 168L
            applicationInfo = appInfo
            activities = if (exposeDefaultMain) arrayOf(entryActivity) else emptyArray()
        }
        shadowPm.installPackage(pkgInfo)
        if (exposeDefaultMain) {
            shadowPm.addOrUpdateActivity(entryActivity)
            shadowPm.addIntentFilterForActivity(
                ComponentName(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, WorkSpaceLauncher.WORKSPACE_ENTRY_ACTIVITY),
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_DEFAULT) }
            )
        }
    }

    @Test
    fun missingPackageOpensWorkSpaceInstallScreenWithoutCrashing() {
        val info = WorkSpaceOtaVerifier.inspectInstalled(app)
        assertFalse(info.installed)
        assertNull(WorkSpaceLauncher.buildLaunchIntent(app))

        Shadows.shadowOf(app).clearNextStartedActivities()
        WorkSpaceLauncher.openOrOfferInstall(app)

        val launched = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(launched)
        assertEquals(SoftwareUpdatesActivity::class.java.name, launched.component?.className)
        assertTrue(launched.getBooleanExtra(SoftwareUpdatesActivity.EXTRA_FOCUS_WORKSPACE, false))
        assertTrue(launched.getBooleanExtra(SoftwareUpdatesActivity.EXTRA_TRIGGER_WORKSPACE_CHECK, false))
    }

    @Test
    fun installedPackageWithoutLauncherCategoryLaunchesExplicitComponent() {
        installWorkSpacePackage(enabled = true, exposeDefaultMain = true)

        // Confirms getLaunchIntentForPackage is null because WorkSpace has no CATEGORY_LAUNCHER
        assertNull(app.packageManager.getLaunchIntentForPackage(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID))

        val info = WorkSpaceOtaVerifier.inspectInstalled(app)
        assertTrue(info.installed)
        assertTrue(info.enabled)

        val explicitIntent = WorkSpaceLauncher.buildLaunchIntent(app)
        assertNotNull(explicitIntent)
        assertEquals(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, explicitIntent!!.component?.packageName)
        assertEquals(WorkSpaceLauncher.WORKSPACE_ENTRY_ACTIVITY, explicitIntent.component?.className)

        Shadows.shadowOf(app).clearNextStartedActivities()
        WorkSpaceLauncher.openOrOfferInstall(app)

        val started = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, started.component?.packageName)
        assertEquals(WorkSpaceLauncher.WORKSPACE_ENTRY_ACTIVITY, started.component?.className)
    }

    @Test
    fun disabledWorkSpacePackageIsDetectedAndHandledGracefully() {
        installWorkSpacePackage(enabled = false, exposeDefaultMain = true)

        val info = WorkSpaceOtaVerifier.inspectInstalled(app)
        assertTrue(info.installed)
        assertFalse(info.enabled)
        assertNull(WorkSpaceLauncher.buildLaunchIntent(app))

        val error = WorkSpaceLauncher.launchInstalled(app)
        assertNotNull(error)
        assertTrue(error!!.contains("disabled", ignoreCase = true))

        Shadows.shadowOf(app).clearNextStartedActivities()
        WorkSpaceLauncher.openOrOfferInstall(app)
        // Non-activity caller falls back to opening SoftwareUpdatesActivity instead of throwing BadTokenException
        val fallback = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(fallback)
        assertEquals(SoftwareUpdatesActivity::class.java.name, fallback.component?.className)
    }

    @Test
    fun packageInstallerSuccessMovesToInstalledReadyWithoutAutoLaunchingWorkSpace() {
        installWorkSpacePackage(enabled = true, exposeDefaultMain = true)
        WorkSpaceOtaManager.setUiResumed(true)
        Shadows.shadowOf(app).clearNextStartedActivities()

        WorkSpaceOtaManager.processInstallStatus(
            context = app,
            status = PackageInstaller.STATUS_SUCCESS,
            message = null
        )

        // Requirement: Do NOT automatically launch WorkSpace immediately after installation.
        assertNull(
            "WorkSpace must not auto-launch after STATUS_SUCCESS",
            Shadows.shadowOf(app).nextStartedActivity
        )

        val state = WorkSpaceOtaManager.state.value
        assertTrue("Expected InstalledReady, was $state", state is WorkSpaceOtaState.InstalledReady)
        val ready = state as WorkSpaceOtaState.InstalledReady
        assertFalse(ready.autoLaunchAttempted)
        assertTrue(ready.installed.installed)

        // Requirement: Tapping Open launches the separate WorkSpace application directly.
        WorkSpaceLauncher.openOrOfferInstall(app)
        val manualLaunch = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(manualLaunch)
        assertEquals(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, manualLaunch.component?.packageName)
        assertEquals(WorkSpaceLauncher.WORKSPACE_ENTRY_ACTIVITY, manualLaunch.component?.className)
    }

    @Test
    fun drawerRemainsSingleVisibleAndHighlightedIndependentlyOfInstallOrShortcutState() {
        val themed = ContextThemeWrapper(app, R.style.Theme_JarvisAssistant_Venom)
        val container = LinearLayout(themed)
        val drawer = DrawerMenu(container)
        drawer.build()

        var matches = 0
        var workSpaceRow: View? = null
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.id == R.id.drawerJarvisWorkSpace) {
                matches++
                workSpaceRow = child
            }
        }
        assertEquals("Drawer must have exactly one JARVIS WorkSpace item", 1, matches)
        assertNotNull(workSpaceRow)
        assertEquals(View.VISIBLE, workSpaceRow!!.visibility)
        assertEquals("JARVIS WorkSpace", workSpaceRow.findViewById<TextView>(R.id.drawerItemTitle).text.toString())
        assertEquals(View.VISIBLE, workSpaceRow.findViewById<View>(R.id.drawerItemWash).visibility)
        assertEquals(View.GONE, workSpaceRow.findViewById<View>(R.id.drawerItemCheck).visibility)

        // Before install: drawer routes to installation screen without depending on shortcuts
        Shadows.shadowOf(app).clearNextStartedActivities()
        WorkSpaceOtaManager.refreshInstalledStatus(app)
        assertFalse(WorkSpaceOtaManager.installed.value.installed)
        WorkSpaceLauncher.openOrOfferInstall(app)
        assertEquals(SoftwareUpdatesActivity::class.java.name, Shadows.shadowOf(app).nextStartedActivity.component?.className)

        // After install (resume refresh): same drawer entry remains visible & highlighted and launches WorkSpace directly
        installWorkSpacePackage(enabled = true, exposeDefaultMain = true)
        val refreshed = WorkSpaceOtaManager.refreshInstalledStatus(app)
        assertTrue(refreshed.installed)
        assertTrue(WorkSpaceOtaManager.installed.value.installed)

        Shadows.shadowOf(app).clearNextStartedActivities()
        WorkSpaceLauncher.openOrOfferInstall(app)
        val direct = Shadows.shadowOf(app).nextStartedActivity
        assertEquals(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, direct.component?.packageName)
        assertEquals(WorkSpaceLauncher.WORKSPACE_ENTRY_ACTIVITY, direct.component?.className)
    }
}
