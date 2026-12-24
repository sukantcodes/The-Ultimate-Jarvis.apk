package com.jarvis.assistant.tools.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceBrowserRulesTest {

    @Test
    fun formatBrowserUrlHandlesSearchLocalAndHttps() {
        assertEquals("https://example.com", WorkspaceBrowserRules.formatBrowserUrl("example.com"))
        assertEquals("http://127.0.0.1:8080/app", WorkspaceBrowserRules.formatBrowserUrl("127.0.0.1:8080/app"))
        assertEquals("http://localhost:3000", WorkspaceBrowserRules.formatBrowserUrl("localhost:3000"))
        assertEquals("https://www.google.com/search?q=kotlin+coroutines", WorkspaceBrowserRules.formatBrowserUrl("kotlin coroutines"))
        assertEquals("https://openai.com", WorkspaceBrowserRules.formatBrowserUrl("https://openai.com"))
        assertEquals("file:///etc/passwd", WorkspaceBrowserRules.formatBrowserUrl("file:///etc/passwd"))
    }

    @Test
    fun googleSignInGuardMatchesExactWorkSpaceHostsOnly() {
        assertTrue(WorkspaceBrowserRules.isGoogleSignInUrl("https://accounts.google.com/signin"))
        assertTrue(WorkspaceBrowserRules.isGoogleSignInUrl("https://accounts.google.co.in/o/oauth2/auth"))
        assertTrue(WorkspaceBrowserRules.isGoogleSignInUrl("https://accounts.youtube.com/accounts/CheckConnection"))
        assertTrue(WorkspaceBrowserRules.isGoogleSignInUrl("https://myaccount.google.com/security"))
        assertFalse(WorkspaceBrowserRules.isGoogleSignInUrl("https://google.com"))
        assertFalse(WorkspaceBrowserRules.isGoogleSignInUrl("https://evil.example/?next=accounts.google.com"))
    }

    @Test
    fun sslHostChecksUseExactHostNeverSubstring() {
        assertTrue(WorkspaceBrowserRules.isLoopbackHost("http://localhost:8080"))
        assertTrue(WorkspaceBrowserRules.isLoopbackHost("https://127.0.0.1:3000/test"))
        assertFalse(WorkspaceBrowserRules.isLoopbackHost("https://evil.example/?r=localhost"))
        assertFalse(WorkspaceBrowserRules.isLoopbackHost("https://cdn.example/lib/10.0.2/x.js"))

        assertTrue(WorkspaceBrowserRules.isLanIpv4Host("https://192.168.1.1"))
        assertTrue(WorkspaceBrowserRules.isLanIpv4Host("https://10.0.0.5:8443"))
        assertTrue(WorkspaceBrowserRules.isLanIpv4Host("https://172.16.0.1"))
        assertFalse(WorkspaceBrowserRules.isLanIpv4Host("https://172.32.0.1"))
        assertFalse(WorkspaceBrowserRules.isLanIpv4Host("https://example.com"))
    }

    @Test
    fun externalAppLaunchRequiresMainFrameAndGestureOrRedirect() {
        assertTrue(WorkspaceBrowserRules.isAllowedExternalAppLaunch(true, true, false))
        assertTrue(WorkspaceBrowserRules.isAllowedExternalAppLaunch(true, false, true))
        assertFalse(WorkspaceBrowserRules.isAllowedExternalAppLaunch(false, true, false))
        assertFalse(WorkspaceBrowserRules.isAllowedExternalAppLaunch(true, false, false))
    }

    @Test
    fun desktopHostRewriteMatchesWorkSpaceRules() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc&app=desktop",
            WorkspaceBrowserRules.desktopHostRewrite("https://m.youtube.com/watch?v=abc")
        )
        assertEquals(
            "https://www.facebook.com/page",
            WorkspaceBrowserRules.desktopHostRewrite("https://m.facebook.com/page")
        )
        assertEquals(
            "https://twitter.com/user",
            WorkspaceBrowserRules.desktopHostRewrite("https://mobile.twitter.com/user")
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Kotlin",
            WorkspaceBrowserRules.desktopHostRewrite("https://m.wikipedia.org/wiki/Kotlin")
        )
        assertNull(WorkspaceBrowserRules.desktopHostRewrite("https://github.com/sukantcodes"))
    }

    @Test
    fun trackerHostMatchesExactAndSubdomains() {
        assertTrue(WorkspaceBrowserRules.isTrackerHost("doubleclick.net"))
        assertTrue(WorkspaceBrowserRules.isTrackerHost("ads.doubleclick.net"))
        assertTrue(WorkspaceBrowserRules.isTrackerHost("www.googletagmanager.com"))
        assertFalse(WorkspaceBrowserRules.isTrackerHost("github.com"))
        assertFalse(WorkspaceBrowserRules.isTrackerHost("notdoubleclick.net"))
    }
}
