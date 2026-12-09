package com.jarvis.assistant.website.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebsiteExpandedCatalogTest {

    private val engine = WebsiteEngine()

    @Test
    fun designCatalogHasUniqueFamiliesAndCoversEveryCategory() {
        val registry = WebsiteDesignRegistry()
        val ids = registry.all().map { it.id }

        assertEquals(25, registry.count())
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(WebsiteDesignCatalog.uncoveredCategories().toString(), WebsiteDesignCatalog.uncoveredCategories().isEmpty())
        assertTrue(registry.all().all { it.layoutRules.isNotEmpty() })
        assertTrue(registry.all().all { it.mobileBehavior.isNotBlank() && it.accessibility.isNotBlank() })
    }

    @Test
    fun expandedCategoriesSelectDedicatedFamiliesAndPassQualityGate() {
        val scenarios = listOf(
            scenario(WebsiteCategory.PERSONAL, "Personal creator journal", "personal-creator-journal"),
            scenario(WebsiteCategory.HOTEL, "Boutique hotel retreat", "boutique-hotel-retreat"),
            scenario(WebsiteCategory.TRAVEL, "Travel expedition atlas", "travel-expedition-atlas", seed = 2),
            scenario(WebsiteCategory.HEALTHCARE, "Healthcare clinic", "healthcare-trust-system"),
            scenario(WebsiteCategory.FINANCIAL, "Financial platform", "fintech-ledger-interface"),
            scenario(WebsiteCategory.NEWS, "Independent newsroom", "newsroom-editorial-desk"),
            scenario(WebsiteCategory.BLOG, "Longform knowledge blog", "longform-knowledge-blog", seed = 2),
            scenario(WebsiteCategory.ADMIN_PANEL, "Operations admin panel", "operations-admin-console"),
            scenario(WebsiteCategory.COMMUNITY, "Community member hub", "community-network-hub"),
            scenario(WebsiteCategory.EVENT, "Technology conference", "event-stage-schedule", seed = 2),
            scenario(WebsiteCategory.ENTERTAINMENT, "Streaming premiere", "entertainment-stream-premiere"),
            scenario(WebsiteCategory.GAMING, "Immersive gaming world", "gaming-world-launch", seed = 2),
            scenario(WebsiteCategory.DOCUMENTATION, "Developer API documentation", "developer-documentation-system")
        )

        scenarios.forEach { scenario ->
            val result = engine.generate(scenario.request) { null }
            assertEquals(scenario.request.prompt, scenario.expectedFamily, result.bundle.composition.designFamily.id)
            assertTrue("${scenario.request.prompt}: ${result.audit.criticalDefects}", result.audit.criticalDefects.isEmpty())
            assertTrue("${scenario.request.prompt}: ${result.audit.score.total}", result.audit.passed)
            assertTrue(scenario.request.prompt, result.bundle.composition.assets.isNotEmpty())
        }
    }

    @Test
    fun expandedAssetCatalogIsSearchableLicensedAndDuplicateFree() {
        val registry = WebsiteAssetRegistry()
        val categories = setOf("personal", "hotel", "travel", "healthcare", "financial", "news", "blog", "admin", "community", "event", "entertainment", "gaming", "documentation")

        assertEquals(65, registry.count())
        assertTrue(registry.brokenRecords().toString(), registry.brokenRecords().isEmpty())
        assertTrue(registry.duplicatesBySource().toString(), registry.duplicatesBySource().isEmpty())
        categories.forEach { tag ->
            val matches = registry.search(WebsiteAssetQuery(tags = setOf(tag), limit = 6))
            assertTrue("No assets indexed for $tag", matches.isNotEmpty())
            assertTrue(tag, matches.all { it.license.isNotBlank() && it.attribution.isNotBlank() })
        }
    }

    private fun scenario(
        category: WebsiteCategory,
        prompt: String,
        expectedFamily: String,
        seed: Long = 1
    ): ExpandedScenario = ExpandedScenario(
        request = WebsiteGenerationRequest(
            prompt = prompt,
            preferredCategory = category,
            preferredStyleKeywords = prompt.lowercase().split(" "),
            seed = seed
        ),
        expectedFamily = expectedFamily
    )

    private data class ExpandedScenario(
        val request: WebsiteGenerationRequest,
        val expectedFamily: String
    )
}