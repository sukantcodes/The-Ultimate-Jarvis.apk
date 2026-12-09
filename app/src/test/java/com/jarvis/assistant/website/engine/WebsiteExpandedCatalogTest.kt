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
        assertTrue(
            WebsiteDesignCatalog.uncoveredCategories().toString(),
            WebsiteDesignCatalog.uncoveredCategories().isEmpty()
        )
        assertTrue(registry.all().all { it.layoutRules.isNotEmpty() })
        assertTrue(registry.all().all { it.mobileBehavior.isNotBlank() && it.accessibility.isNotBlank() })
    }

    @Test
    fun everyExpandedCategorySelectsADedicatedFamilyAndPassesTheGate() {
        val expandedCategories = listOf(
            WebsiteCategory.PERSONAL,
            WebsiteCategory.HOTEL,
            WebsiteCategory.TRAVEL,
            WebsiteCategory.HEALTHCARE,
            WebsiteCategory.FINANCIAL,
            WebsiteCategory.NEWS,
            WebsiteCategory.BLOG,
            WebsiteCategory.ADMIN_PANEL,
            WebsiteCategory.COMMUNITY,
            WebsiteCategory.EVENT,
            WebsiteCategory.ENTERTAINMENT,
            WebsiteCategory.GAMING,
            WebsiteCategory.DOCUMENTATION
        )

        expandedCategories.forEach { category ->
            // Two seeds so a category with several dedicated families exercises more than one.
            listOf(1L, 2L).forEach { seed ->
                val request = WebsiteGenerationRequest(
                    prompt = "A ${category.name.lowercase().replace('_', ' ')} website",
                    preferredCategory = category,
                    seed = seed
                )
                val result = engine.generate(request) { null }
                val family = result.bundle.composition.designFamily

                assertTrue(
                    "$category seed $seed chose ${family.id}, which does not declare $category",
                    category in family.compatibleWebsiteCategories
                )
                assertTrue(
                    "$category seed $seed defects ${result.audit.criticalDefects}",
                    result.audit.criticalDefects.isEmpty()
                )
                assertTrue("$category seed $seed score ${result.audit.score.total}", result.audit.passed)
                assertTrue("$category seed $seed had no assets", result.bundle.composition.assets.isNotEmpty())
                assertTrue(result.bundle.html().contains("<main id=\"main\">"))
            }
        }
    }

    @Test
    fun auditedScenariosAreUnaffectedByTheExpandedCatalog() {
        // The expanded families declare none of the audited categories or LANDING_PAGE, so each of
        // the original twelve scenarios must still select a seeded family and clear the gate.
        val seededIds = SeededWebsiteDesignFamilies.families.map { it.id }.toSet()

        WebsiteScenarioCatalog.standardTwelve.forEach { request ->
            val result = engine.generate(request) { null }
            assertTrue(
                "${request.prompt} selected ${result.bundle.composition.designFamily.id}",
                result.bundle.composition.designFamily.id in seededIds
            )
            assertTrue("${request.prompt}: ${result.audit.criticalDefects}", result.audit.passed)
        }
    }

    @Test
    fun expandedAssetCatalogIsSearchableLicensedAndDuplicateFree() {
        val registry = WebsiteAssetRegistry()
        val categories = setOf(
            "personal", "hotel", "travel", "healthcare", "financial", "news",
            "blog", "admin", "community", "event", "entertainment", "gaming", "documentation"
        )

        assertEquals(65, registry.count())
        assertTrue(registry.brokenRecords().toString(), registry.brokenRecords().isEmpty())
        assertTrue(registry.duplicatesBySource().toString(), registry.duplicatesBySource().isEmpty())
        categories.forEach { tag ->
            val matches = registry.search(WebsiteAssetQuery(tags = setOf(tag), limit = 6))
            assertTrue("No assets indexed for $tag", matches.isNotEmpty())
            assertTrue(tag, matches.all { it.license.isNotBlank() && it.attribution.isNotBlank() })
        }
    }
}