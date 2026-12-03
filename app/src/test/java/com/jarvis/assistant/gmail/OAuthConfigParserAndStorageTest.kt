package com.jarvis.assistant.gmail

import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.KeyVault
import com.jarvis.assistant.tools.SecretRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class OAuthConfigParserAndStorageTest {

    private class InMemoryVault : KeyVault {
        private val map = HashMap<String, String>()
        override val available = true
        override val lastError: String? = null
        override fun load(profileId: String): ApiKeySecret? = map[profileId]?.let { ApiKeySecret.of(it) }
        override fun store(profileId: String, key: String): Boolean {
            map[profileId] = key
            return true
        }
        override fun delete(profileId: String) { map.remove(profileId) }
    }

    @Test
    fun parseInstalledAndWebJsonStripsClientSecretCleanly() {
        val raw = """
            {
              "installed": {
                "client_id": "1234567890-abc.apps.googleusercontent.com",
                "project_id": "jarvis-proj",
                "client_secret": "GOCSPX-SHOULD_NEVER_BE_STORED",
                "redirect_uris": ["http://localhost"]
              }
            }
        """.trimIndent()
        val parsed = OAuthConfigParser.parse(raw)
        assertTrue(parsed is OAuthConfigParser.ParseResult.Valid)
        val cfg = (parsed as OAuthConfigParser.ParseResult.Valid).config
        assertEquals("1234567890-abc.apps.googleusercontent.com", cfg.clientId)
        assertEquals("jarvis-proj", cfg.projectId)
        assertEquals("installed", cfg.clientType)
        assertTrue(cfg.strippedClientSecret)
    }

    @Test
    fun parseGoogleServicesJsonPrefersAndroidClientAndDiscardsSecrets() {
        val raw = """
            {
              "project_info": { "project_id": "jarvis-cloud-1" },
              "client": [
                {
                  "client_info": {
                    "android_client_info": { "package_name": "com.jarvis.assistant" }
                  },
                  "oauth_client": [
                    { "client_id": "9999-android.apps.googleusercontent.com", "client_type": 1 }
                  ]
                }
              ]
            }
        """.trimIndent()
        val res = OAuthConfigParser.parse(raw)
        assertTrue(res is OAuthConfigParser.ParseResult.Valid)
        val cfg = (res as OAuthConfigParser.ParseResult.Valid).config
        assertEquals("9999-android.apps.googleusercontent.com", cfg.clientId)
        assertEquals("com.jarvis.assistant", cfg.packageName)
        assertEquals("android", cfg.clientType)
        assertFalse(cfg.strippedClientSecret)
    }

    @Test
    fun skillHubStorageEncryptsSecretsMasksThemAndRegistersWithRedactor() {
        val ctx = RuntimeEnvironment.getApplication()
        val vault = InMemoryVault()
        val redactor = SecretRedactor()
        val storage = SkillHubStorage(ctx, vault = vault, redactor = redactor)

        // Token & Expiry & Redaction
        val fakeToken = "ya29.a0AfH6SMBxYzFakeToken9876543210abcdef"
        assertTrue(storage.saveGmailToken("owner@gmail.com", fakeToken, System.currentTimeMillis() + 3_600_000L))
        assertEquals(GmailConnectionStatus.CONNECTED, storage.getGmailStatus())
        assertEquals("owner@gmail.com", storage.getConnectedGmailEmail())
        assertEquals(fakeToken, storage.getGmailAccessToken())
        assertFalse(storage.isGmailTokenExpired())

        val redacted = redactor.redact("Authorization Bearer $fakeToken failed")
        assertFalse(redacted.contains(fakeToken))
        assertTrue(redacted.contains(SecretRedactor.MASK))

        // Reply mode & Model persistence
        assertEquals(ReplyMode.CONFIRMATION_REQUIRED, storage.replyMode)
        storage.replyMode = ReplyMode.AUTONOMOUS_SENDING
        assertEquals(ReplyMode.AUTONOMOUS_SENDING, storage.replyMode)

        storage.selectedIntelligenceModel = "gemini-2.5-pro"
        assertEquals("gemini-2.5-pro", storage.selectedIntelligenceModel)

        // Masking never exposes complete secret
        val masked = OAuthConfigParser.maskSecret("AIzaSyD-ExampleCompleteSecretKey1234")
        assertTrue(masked.startsWith("AIza"))
        assertTrue(masked.endsWith("1234"))
        assertFalse(masked.contains("ExampleComplete"))

        // Custom search & webhook
        assertTrue(storage.saveCustomSearchConfig("AIzaCseKey9999999999", "cx_engine_123", enabled = true))
        val cse = storage.getCustomSearchConfig()
        assertTrue(cse.enabled && cse.isConfigured)
        assertEquals("cx_engine_123", cse.engineId)

        assertTrue(storage.saveWebhookConfig("https://hooks.example.com/jarvis", "whsec_secret_123456", enabled = true))
        val wh = storage.getWebhookConfig()
        assertTrue(wh.enabled && wh.isConfigured)
        assertFalse(redactor.redact("secret=whsec_secret_123456").contains("whsec_secret_123456"))

        // Disconnect wipes Gmail token securely
        storage.disconnectGmail()
        assertEquals(GmailConnectionStatus.DISCONNECTED, storage.getGmailStatus())
        assertNull(storage.getGmailAccessToken())
        assertEquals("", storage.getConnectedGmailEmail())

        // Sunday defaults enabled 9:00 AM
        val sunday = storage.getSundayScheduleState()
        assertTrue(sunday.enabled)
        assertEquals(9, sunday.hour)
        assertEquals(0, sunday.minute)
    }

    @Test
    fun secretRedactorAlsoCatchesGoogleOAuthYa29Tokens() {
        val redactor = SecretRedactor()
        val sample = "error with token ya29.a0ARrdaM999998888777766665555_abcdef inside stack"
        val cleaned = redactor.redact(sample)
        assertNotNull(cleaned)
        assertFalse(cleaned.contains("ya29.a0ARrdaM"))
    }
}
