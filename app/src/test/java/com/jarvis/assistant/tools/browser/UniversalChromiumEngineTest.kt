package com.jarvis.assistant.tools.browser

import com.jarvis.assistant.tools.web.WebException
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class UniversalChromiumEngineTest {

    @Test
    fun browserPolicyBlocksSsrfAndAllowsExplicitLocalPreview() {
        // Blocks metadata/file/private literal
        try {
            BrowserPolicy.validateUrl("http://169.254.169.254/latest/meta-data/")
            fail("Expected SSRF metadata IP to be blocked")
        } catch (e: WebException) {
            assertEquals(WebException.Kind.BLOCKED, e.kind)
        }
        try {
            BrowserPolicy.validateUrl("file:///etc/passwd")
            fail("Expected file:// URL to be blocked")
        } catch (e: WebException) {
            assertEquals(WebException.Kind.BLOCKED, e.kind)
        }
        // Allows local JARVIS preview port >= 1024 when allowLocalPreview = true
        val localUri = BrowserPolicy.validateUrl("http://127.0.0.1:8085/index.html", allowLocalPreview = true)
        assertEquals(8085, localUri.port)
    }

    @Test
    fun sensitiveActionClassifierDetectsPaymentAndCredentialForms() {
        assertNotNull(BrowserPolicy.sensitiveActionReason("https://shop.example.com/checkout/pay", "click", ""))
        assertNotNull(BrowserPolicy.sensitiveActionReason("https://app.example.com/settings", "click #deleteAccountBtn", "delete account"))
        assertNull(BrowserPolicy.sensitiveActionReason("https://developer.mozilla.org/en-US/docs/Web", "click nav a", ""))
    }

    @Test
    fun sessionStorePersistsTabsProfilesAndSwitching() {
        val dir = Files.createTempDirectory("jarvis-browser-store").toFile()
        try {
            val store1 = BrowserSessionStore(dir)
            val t1 = store1.openOrUpdateTab(null, "https://example.org", "Example", "research", BrowserViewport.DESKTOP)
            val t2 = store1.openOrUpdateTab(null, "http://127.0.0.1:8080/", "Preview", "dev_preview", BrowserViewport.MOBILE)
            assertEquals(t2.id, store1.activeTabId)
            assertEquals(2, store1.listTabs().size)

            // Reload from disk in fresh instance
            val store2 = BrowserSessionStore(dir)
            assertEquals(2, store2.listTabs().size)
            assertNotNull(store2.switchTab(t1.id))
            assertEquals(t1.id, store2.activeTabId)
            assertTrue(store2.closeTab(t2.id))
            assertEquals(1, store2.listTabs().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
