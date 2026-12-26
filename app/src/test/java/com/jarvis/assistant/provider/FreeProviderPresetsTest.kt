package com.jarvis.assistant.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeProviderPresetsTest {

    @Test
    fun catalog_has_unique_valid_presets_including_token_harbor() {
        val all = FreeProviderCatalog.all
        assertTrue(all.size >= 10)
        assertEquals(all.size, all.map { it.id }.toSet().size)

        val expectedIds = setOf(
            "token_harbor",
            "nvidia_nim",
            "google_ai_studio_openai",
            "google_ai_studio_gemini",
            "groq",
            "cerebras",
            "openrouter",
            "mistral",
            "sambanova",
            "cohere",
            "siliconflow",
            "cloudflare_workers_ai",
            "pollinations"
        )
        assertTrue(all.map { it.id }.toSet().containsAll(expectedIds))

        all.forEach { preset ->
            assertTrue("blank id", preset.id.isNotBlank())
            assertTrue("blank name for ${preset.id}", preset.name.isNotBlank())
            assertTrue("blank tagline for ${preset.id}", preset.tagline.isNotBlank())
            assertTrue("blank tierBadge for ${preset.id}", preset.tierBadge.isNotBlank())
            assertTrue("blank allowance for ${preset.id}", preset.freeAllowance.isNotBlank())
            assertTrue("expected >= 3 steps for ${preset.id}", preset.steps.size >= 3)
            assertTrue("blank step in ${preset.id}", preset.steps.all { it.isNotBlank() })

            val baseCheck = ProviderUrl.validateBase(preset.baseUrl)
            assertTrue("invalid baseUrl for ${preset.id}: $baseCheck", baseCheck is ProviderUrl.Check.Ok)
            assertEquals(
                "baseUrl should already be normalized for ${preset.id}",
                preset.baseUrl,
                (baseCheck as ProviderUrl.Check.Ok).url
            )

            assertTrue("apiKeyUrl must be https for ${preset.id}", preset.apiKeyUrl.startsWith("https://"))
            assertTrue("websiteUrl must be https for ${preset.id}", preset.websiteUrl.startsWith("https://"))
            assertTrue("apiKeyUrl has whitespace for ${preset.id}", preset.apiKeyUrl.none { it.isWhitespace() })
            assertTrue("websiteUrl has whitespace for ${preset.id}", preset.websiteUrl.none { it.isWhitespace() })

            if (preset.protocol == ProviderProtocol.GEMINI) {
                assertEquals(AuthMethod.X_GOOG_API_KEY, preset.authMethod)
            } else {
                assertEquals(AuthMethod.BEARER, preset.authMethod)
            }
        }
    }

    @Test
    fun token_harbor_is_featured_first_with_exact_endpoint_and_key_link() {
        val first = FreeProviderCatalog.all.first()
        assertEquals("token_harbor", first.id)
        assertEquals("https://tokenharbor.ai/v1", first.baseUrl)
        assertEquals("https://tokenharbor.ai/dashboard/api-keys", first.apiKeyUrl)
        assertEquals("https://tokenharbor.ai/", first.websiteUrl)
        assertEquals(ProviderProtocol.OPENAI_COMPATIBLE, first.protocol)
        assertEquals(AuthMethod.BEARER, first.authMethod)
        assertEquals(":free", first.modelFilterHint)
        assertTrue(first.featured)
        assertTrue(first.noCardRequired)
    }

    @Test
    fun lookup_and_search_helpers_work() {
        assertNotNull(FreeProviderCatalog.byId("nvidia_nim"))
        assertNull(FreeProviderCatalog.byId("does_not_exist"))
        assertEquals("groq", FreeProviderCatalog.byBaseUrl("https://API.GROQ.COM/openai/v1/")?.id)
        assertEquals("token_harbor", FreeProviderCatalog.byBaseUrl("https://tokenharbor.ai/v1/chat/completions")?.id)
        assertNull(FreeProviderCatalog.byBaseUrl("https://api.cloudflare.com/client/v4/accounts/1234/ai/v1"))
        assertNull(FreeProviderCatalog.byBaseUrl("http://tokenharbor.ai/v1"))

        assertTrue(FreeProviderCatalog.featured().any { it.id == "token_harbor" })
        assertTrue(FreeProviderCatalog.search("harbor").any { it.id == "token_harbor" })
        assertTrue(FreeProviderCatalog.search("deepseek").size >= 2)
        assertEquals(FreeProviderCatalog.all.size, FreeProviderCatalog.search("   ").size)
    }
}
