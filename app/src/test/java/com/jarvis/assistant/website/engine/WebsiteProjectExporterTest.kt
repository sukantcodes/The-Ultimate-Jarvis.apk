package com.jarvis.assistant.website.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebsiteProjectExporterTest {

    private val engine = WebsiteEngine()
    private val exporter = WebsiteProjectExporter()

    private fun generate(prompt: String, category: WebsiteCategory, features: Set<WebsiteFeature> = emptySet()) =
        engine.generate(
            WebsiteGenerationRequest(prompt = prompt, preferredCategory = category, requiredFeatures = features, seed = 7)
        ) { null }

    @Test
    fun exportProducesCompleteDeployableProject() {
        val result = generate("Premium restaurant website for Maison Ember", WebsiteCategory.RESTAURANT)
        val export = exporter.export(result, WebsiteExportOptions(siteUrl = "https://maison-ember.example"))

        val expected = listOf(
            "index.html", "404.html", "robots.txt", "sitemap.xml", "site.webmanifest",
            "humans.txt", "ASSET_ATTRIBUTIONS.md", "README.md", ".gitignore", "QUALITY_REPORT.md"
        )
        expected.forEach { path -> assertNotNull("missing $path", export.file(path)) }
        assertEquals(expected.size, export.files.size)
        assertEquals(result.bundle.html(), export.file("index.html")?.content)
        assertTrue(export.totalBytes > result.bundle.html().length)
        assertTrue(export.files.all { it.content.isNotBlank() })
        assertTrue(export.files.all { it.mediaType.isNotBlank() })
    }

    @Test
    fun slugIsStableUrlSafeAndNeverBlank() {
        val result = generate("Luxury fashion ecommerce for Atelier Nova", WebsiteCategory.ECOMMERCE, setOf(WebsiteFeature.ECOMMERCE))

        val export = exporter.export(result)
        assertTrue(export.slug, Regex("^[a-z0-9-]+$").matches(export.slug))
        assertEquals(export.slug, exporter.export(result).slug)

        val named = exporter.export(result, WebsiteExportOptions(projectName = "  ***  "))
        assertEquals("jarvis-website", named.slug)
    }

    @Test
    fun seoFilesUseTheProvidedSiteUrl() {
        val result = generate("Modern SaaS platform for Flowbase", WebsiteCategory.SAAS)
        val export = exporter.export(result, WebsiteExportOptions(siteUrl = "https://flowbase.example/"))

        val robots = export.file("robots.txt")?.content.orEmpty()
        val sitemap = export.file("sitemap.xml")?.content.orEmpty()
        assertTrue(robots.contains("Sitemap: https://flowbase.example/sitemap.xml"))
        assertTrue(sitemap.startsWith("<?xml"))
        assertTrue(sitemap.contains("<loc>https://flowbase.example/</loc>"))
        assertTrue(sitemap.contains("#contact"))
        assertFalse(sitemap.contains("https://flowbase.example//"))
        result.bundle.composition.sections.forEach { section ->
            assertTrue("sitemap missing ${section.anchor}", sitemap.contains("#${section.anchor}"))
        }
    }

    @Test
    fun manifestCarriesPaletteDerivedColorsAndEscapedText() {
        val result = generate("Colorful creative agency for \"Color\" Reactor", WebsiteCategory.AGENCY)
        val manifest = exporter.export(result).file("site.webmanifest")?.content.orEmpty()

        assertTrue(manifest.contains("\"start_url\": \"./index.html\""))
        assertTrue(Regex("\"background_color\": \"#[0-9a-f]{6}\"").containsMatchIn(manifest))
        assertTrue(Regex("\"theme_color\": \"#[0-9a-f]{6}\"").containsMatchIn(manifest))
        assertFalse(manifest.contains("\"name\": \"\""))
        val nameLine = manifest.lines().first { it.trim().startsWith("\"name\"") }
        assertFalse(nameLine, nameLine.count { it == '"' } > 4 && !nameLine.contains("\\\""))
    }

    @Test
    fun notFoundPageMatchesDesignAndAccessibilityRules() {
        val result = generate("Futuristic technology website for Neon Systems", WebsiteCategory.TECHNOLOGY, setOf(WebsiteFeature.THREE_D))
        val page = exporter.export(result).file("404.html")?.content.orEmpty()

        assertTrue(page.contains("<main id=\"main\">"))
        assertTrue(page.contains("href=\"./index.html\""))
        assertTrue(page.contains("prefers-reduced-motion"))
        assertTrue(page.contains("min-height: 44px"))
        assertTrue(page.contains("min-width: 320px"))
        assertTrue(page.contains("overflow-x: hidden"))
        assertTrue(page.contains("noindex"))
        assertTrue(page.contains(result.bundle.composition.designFamily.typography.bodyStack))
        assertFalse(page.contains("href=\"#\""))
    }

    @Test
    fun attributionsListEveryCompositionAsset() {
        val result = generate("Professional photography portfolio for Stillframe", WebsiteCategory.PHOTOGRAPHY)
        val attributions = exporter.export(result).file("ASSET_ATTRIBUTIONS.md")?.content.orEmpty()

        assertTrue(result.bundle.composition.assets.isNotEmpty())
        result.bundle.composition.assets.forEach { asset ->
            assertTrue("missing ${asset.id}", attributions.contains(asset.title))
            assertTrue("missing license for ${asset.id}", attributions.contains(asset.license))
            assertTrue("missing source for ${asset.id}", attributions.contains(asset.sourceUrl))
        }
    }

    @Test
    fun qualityReportReflectsAuditScoreAndDefects() {
        val result = generate("Real estate website for Cedar and Glass", WebsiteCategory.REAL_ESTATE)
        val report = exporter.qualityReport(result)

        assertTrue(report.contains("# Website Quality Report"))
        assertTrue(report.contains("Status: ${if (result.audit.passed) "PASS" else "FAIL"}"))
        assertTrue(report.contains("## Score: ${result.audit.score.total} / 100"))
        assertTrue(report.contains("| Visual design | ${result.audit.score.visualDesign} | 20 |"))
        assertTrue(report.contains("| Performance | ${result.audit.score.performance} | 10 |"))
        assertTrue(report.contains(result.bundle.composition.designFamily.id))
        assertTrue(report.contains(result.modelStatus.name))
        result.bundle.composition.motionRecipes.forEach { recipe ->
            assertTrue("missing recipe ${recipe.id}", report.contains(recipe.id))
        }
        if (result.audit.criticalDefects.isEmpty()) assertTrue(report.contains("- None"))
    }

    @Test
    fun optionsCanOmitReportAndGitIgnore() {
        val result = generate("Educational platform for Lumen Academy", WebsiteCategory.EDUCATION)
        val export = exporter.export(result, WebsiteExportOptions(includeReport = false, includeGitIgnore = false))

        assertEquals(null, export.file("QUALITY_REPORT.md"))
        assertEquals(null, export.file(".gitignore"))
        assertEquals(8, export.files.size)
        assertTrue(export.report.contains("# Website Quality Report"))
    }

    @Test
    fun exportIsDeterministicForTheSameResult() {
        val result = generate("Automotive website for Apex Velocity", WebsiteCategory.AUTOMOTIVE, setOf(WebsiteFeature.THREE_D))
        val first = exporter.export(result)
        val second = exporter.export(result)

        assertEquals(first.paths(), second.paths())
        assertEquals(first.files.map { it.content }, second.files.map { it.content })
        assertEquals(first.totalBytes, second.totalBytes)
    }

    @Test
    fun allTwelveStandardScenariosExportWithoutError() {
        WebsiteScenarioCatalog.standardTwelve.forEach { request ->
            val result = engine.generate(request) { null }
            val export = exporter.export(result)
            assertEquals(request.prompt, 10, export.files.size)
            assertTrue(request.prompt, export.file("index.html")?.content?.contains("<main id=\"main\">") == true)
            assertTrue(request.prompt, export.file("README.md")?.content?.contains(result.spec.businessName) == true)
        }
    }
}
