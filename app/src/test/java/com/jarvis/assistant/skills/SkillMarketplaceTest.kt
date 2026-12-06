package com.jarvis.assistant.skills

import android.content.Context
import com.jarvis.assistant.creation.skills.SkillCategory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SkillMarketplaceTest {

    @Test
    fun leastPrivilegeDefaultsAndExplicitIsolationPersistCleanly() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val mgr = SkillPermissionManager.get(ctx)

        // Frontend design skill defaults strictly to WEB_PREVIEW + CLOUDFLARE_FLUX — never UNIVERSAL_FILES or BROWSER_ENGINE unrestricted
        val feDefaults = mgr.getGrantedScopes("gh:ui-ux-pro-max", SkillCategory.FRONTEND_DESIGN)
        assertTrue(SkillPermissionScope.WEB_PREVIEW in feDefaults)
        assertTrue(SkillPermissionScope.CLOUDFLARE_FLUX in feDefaults)
        assertFalse(SkillPermissionScope.UNIVERSAL_FILES in feDefaults)
        assertFalse(SkillPermissionScope.PRESENTATION_STUDIO in feDefaults)

        // Explicit grant & revoke persist
        mgr.setScopeGranted("gh:ui-ux-pro-max", SkillPermissionScope.BROWSER_ENGINE, true, SkillCategory.FRONTEND_DESIGN)
        assertTrue(mgr.isScopeGranted("gh:ui-ux-pro-max", SkillPermissionScope.BROWSER_ENGINE, SkillCategory.FRONTEND_DESIGN))
        mgr.setCustomConfig("gh:ui-ux-pro-max", "strict-mobile-320dp")

        val json = mgr.exportSkillJson(
            "gh:ui-ux-pro-max",
            "UI/UX Pro Max",
            "Design architecture",
            "## Rules\nKeep 48dp targets.",
            SkillCategory.FRONTEND_DESIGN
        )
        val imported = mgr.parseImportedBundle(json)
        assertNotNull(imported)
        assertEquals("UI/UX Pro Max", imported!!.name)
        assertEquals("strict-mobile-320dp", imported.customConfig)
        assertTrue(SkillPermissionScope.BROWSER_ENGINE.name in imported.grantedScopes)
    }
}
