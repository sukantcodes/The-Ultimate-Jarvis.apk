package com.jarvis.assistant.website.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebsiteEngineTest {
    @Test
    fun invalidModelOutputFallsBackWithoutThrowing() {
        val engine = WebsiteEngine()
        val result = engine.generate(
            WebsiteGenerationRequest(
                prompt = "Create a luxury fashion ecommerce site",
                preferredCategory = WebsiteCategory.ECOMMERCE,
                requiredFeatures = setOf(WebsiteFeature.ECOMMERCE)
            )
        ) { "not-json-at-all" }

        assertEquals(WebsiteModelStatus.INVALID_FALLBACK, result.modelStatus)
        assertEquals(WebsiteCategory.ECOMMERCE, result.spec.category)
        assertTrue(result.spec.features.contains(WebsiteFeature.ECOMMERCE))
        assertTrue(result.bundle.html().contains("Atelier Nova"))
        assertTrue(result.audit.score.total >= 90)
        assertTrue(result.audit.criticalDefects.toString(), result.audit.criticalDefects.isEmpty())
    }

    @Test
    fun unavailableModelOutputUsesDeterministicFallback() {
        val engine = WebsiteEngine()
        val result = engine.generate(
            WebsiteGenerationRequest(prompt = "Build a futuristic technology website with 3D motion")
        ) { null }

        assertEquals(WebsiteModelStatus.UNAVAILABLE_FALLBACK, result.modelStatus)
        assertEquals(WebsiteCategory.TECHNOLOGY, result.spec.category)
        assertTrue(result.spec.features.contains(WebsiteFeature.THREE_D))
        assertTrue(result.bundle.html().contains("data-webgl-fallback=\"true\""))
        assertTrue(result.bundle.html().contains("prefers-reduced-motion"))
    }

    @Test
    fun partialModelJsonIsRepaired() {
        val engine = WebsiteEngine()
        val result = engine.generate(
            WebsiteGenerationRequest(prompt = "A SaaS product for operations teams")
        ) {
            """
            {
              "businessName": "OpsPilot",
              "category": "SAAS",
              "headline": "Run operations from one place",
              "features": ["navigation"]
            }
            """.trimIndent()
        }

        assertEquals("OpsPilot", result.spec.businessName)
        assertEquals(WebsiteCategory.SAAS, result.spec.category)
        assertTrue(result.spec.description.length > 30)
        assertTrue(result.spec.features.contains(WebsiteFeature.FORMS))
        assertTrue(result.spec.features.contains(WebsiteFeature.RESPONSIVE))
        assertTrue(result.bundle.html().contains("Run operations from one place"))
    }

    @Test
    fun twelveAuditScenariosProduceMeaningfullyDifferentDesigns() {
        val engine = WebsiteEngine()
        val scenarios = listOf(
            WebsiteGenerationRequest("Luxury fashion ecommerce for Atelier Nova", WebsiteCategory.ECOMMERCE, listOf("luxury", "fashion"), setOf(WebsiteFeature.ECOMMERCE), 1),
            WebsiteGenerationRequest("Minimal architecture portfolio for Northline Studio", WebsiteCategory.PORTFOLIO, listOf("minimal", "architecture"), emptySet(), 2),
            WebsiteGenerationRequest("Colorful creative agency for Color Reactor", WebsiteCategory.AGENCY, listOf("colorful", "creative"), emptySet(), 3),
            WebsiteGenerationRequest("Interactive 3D product launch for Orbit One", WebsiteCategory.PRODUCT_LAUNCH, listOf("3d", "product"), setOf(WebsiteFeature.THREE_D), 4),
            WebsiteGenerationRequest("Corporate consulting website for Meridian Advisory", WebsiteCategory.CONSULTING, listOf("corporate", "consulting"), emptySet(), 5),
            WebsiteGenerationRequest("Modern SaaS platform for Flowbase", WebsiteCategory.SAAS, listOf("saas", "dashboard"), emptySet(), 6),
            WebsiteGenerationRequest("Premium restaurant website for Maison Ember", WebsiteCategory.RESTAURANT, listOf("premium", "restaurant"), emptySet(), 7),
            WebsiteGenerationRequest("Futuristic technology website for Neon Systems", WebsiteCategory.TECHNOLOGY, listOf("futuristic", "technology"), setOf(WebsiteFeature.THREE_D), 8),
            WebsiteGenerationRequest("Real estate website for Cedar and Glass", WebsiteCategory.REAL_ESTATE, listOf("real-estate", "property"), emptySet(), 9),
            WebsiteGenerationRequest("Educational platform for Lumen Academy", WebsiteCategory.EDUCATION, listOf("education", "learning"), emptySet(), 10),
            WebsiteGenerationRequest("Automotive website for Apex Velocity", WebsiteCategory.AUTOMOTIVE, listOf("automotive", "performance"), setOf(WebsiteFeature.THREE_D), 11),
            WebsiteGenerationRequest("Professional photography portfolio for Stillframe", WebsiteCategory.PHOTOGRAPHY, listOf("photography", "gallery"), emptySet(), 12)
        )

        val results = scenarios.map { request -> engine.generate(request) { null } }
        val families = results.map { it.bundle.composition.designFamily.id }.toSet()
        val heroPatterns = results.map { it.bundle.composition.heroPattern }.toSet()
        val categories = results.map { it.spec.category }.toSet()

        assertEquals(12, results.size)
        assertEquals(12, categories.size)
        assertTrue("Expected at least 10 distinct families but got $families", families.size >= 10)
        assertTrue("Expected at least 8 hero patterns but got $heroPatterns", heroPatterns.size >= 8)
        results.forEach { result ->
            assertTrue("${result.spec.category} score ${result.audit.score.total}", result.audit.score.total >= 90)
            assertTrue("${result.spec.category} defects ${result.audit.criticalDefects}", result.audit.criticalDefects.isEmpty())
            assertTrue(result.bundle.html().contains("<main id=\"main\">"))
            assertTrue(result.bundle.html().contains("class=\"lead-form\""))
        }
    }

    @Test
    fun assetRegistryIsSearchableAndTracksLicenses() {
        val registry = WebsiteAssetRegistry()
        val assets = registry.search(
            WebsiteAssetQuery(
                tags = setOf("fashion", "luxury"),
                types = setOf(WebsiteAssetType.PHOTO, WebsiteAssetType.FONT),
                limit = 10
            )
        )

        assertTrue(registry.count() >= 30)
        assertTrue(assets.isNotEmpty())
        assertTrue(assets.all { it.license.isNotBlank() })
        assertTrue(assets.all { it.attribution.isNotBlank() })
        assertTrue(registry.brokenRecords().isEmpty())
        assertTrue(registry.duplicatesBySource().isEmpty())
    }

    @Test
    fun motionRegistryContainsRequiredRecipesWithFallbacks() {
        val registry = WebsiteMotionRegistry()
        val recipeIds = registry.all().map { it.id }.toSet()

        assertTrue(registry.count() >= 22)
        assertTrue("cinematic-hero-reveal" in recipeIds)
        assertTrue("scroll-storytelling" in recipeIds)
        assertTrue("3d-object-rotation" in recipeIds)
        assertTrue("interactive-3d-cards" in recipeIds)
        assertTrue("magnetic-buttons" in recipeIds)
        assertTrue("smooth-page-transition" in recipeIds)
        assertTrue("text-split-stagger" in recipeIds)
        assertTrue("parallax-imagery" in recipeIds)
        assertTrue("image-distortion" in recipeIds)
        assertTrue("liquid-effects" in recipeIds)
        assertTrue("particle-background" in recipeIds)
        assertTrue("animated-gradients" in recipeIds)
        assertTrue("interactive-cursor" in recipeIds)
        assertTrue("morphing-shapes" in recipeIds)
        assertTrue("3d-product-presentation" in recipeIds)
        assertTrue("horizontal-scroll-sections" in recipeIds)
        assertTrue("sticky-storytelling" in recipeIds)
        assertTrue("animated-navigation" in recipeIds)
        assertTrue("interactive-gallery" in recipeIds)
        assertTrue("animated-loading-experience" in recipeIds)
        assertTrue("scroll-video-sequence" in recipeIds)
        assertTrue("interactive-3d-environment" in recipeIds)
        assertTrue(registry.all().all { it.reducedMotionFallback.isNotBlank() && it.noWebGlFallback.isNotBlank() && it.purpose.isNotBlank() })
    }

    @Test
    fun sameSeedIsDeterministicDifferentSeedCanVary() {
        val engine = WebsiteEngine()
        val requestA = WebsiteGenerationRequest(
            prompt = "Colorful creative agency",
            preferredCategory = WebsiteCategory.AGENCY,
            seed = 123
        )
        val requestB = requestA.copy(seed = 124)

        val first = engine.generate(requestA) { null }
        val second = engine.generate(requestA) { null }
        val third = engine.generate(requestB) { null }

        assertEquals(first.bundle.composition.designFamily.id, second.bundle.composition.designFamily.id)
        assertEquals(first.bundle.composition.heroPattern, second.bundle.composition.heroPattern)
        assertNotEquals(
            first.bundle.composition.heroPattern + first.bundle.composition.sections.map { it.layout },
            third.bundle.composition.heroPattern + third.bundle.composition.sections.map { it.layout }
        )
    }

    @Test
    fun generatedHtmlContainsFunctionalNavigationAndValidation() {
        val engine = WebsiteEngine()
        val result = engine.generate(
            WebsiteGenerationRequest(
                prompt = "Real estate website with property cards and valuation CTA",
                preferredCategory = WebsiteCategory.REAL_ESTATE,
                requiredFeatures = setOf(WebsiteFeature.FILTERING)
            )
        ) { null }
        val html = result.bundle.html()

        assertTrue(html.contains("aria-label=\"Primary\""))
        assertTrue(html.contains("aria-expanded=\"false\""))
        assertTrue(html.contains("navLinks.classList.toggle"))
        assertTrue(html.contains("checkValidity()"))
        assertTrue(html.contains("role=\"status\""))
        assertFalse(html.contains("href=\"#\""))
        assertFalse(html.contains("console.error"))
    }
}
