package com.jarvis.assistant.website.engine

data class WebsiteQualityScore(
    val visualDesign: Int,
    val layoutTypography: Int,
    val assetQuality: Int,
    val motionInteractions: Int,
    val functionalCompleteness: Int,
    val responsiveness: Int,
    val accessibility: Int,
    val performance: Int
) {
    val total: Int
        get() = visualDesign + layoutTypography + assetQuality + motionInteractions + functionalCompleteness + responsiveness + accessibility + performance
}

data class WebsiteQualityAudit(
    val score: WebsiteQualityScore,
    val passed: Boolean,
    val criticalDefects: List<String>,
    val findings: List<String>
)

class WebsiteQualityAuditor(
    private val inspector: WebsiteStaticInspector = WebsiteStaticInspector()
) {
    fun audit(bundle: WebsiteBundle): WebsiteQualityAudit {
        val html = bundle.html()
        val critical = mutableListOf<String>()
        val findings = mutableListOf<String>()

        if (!html.contains("<main id=\"main\">")) critical += "Primary main landmark is missing."
        if (!html.contains("class=\"site-header\"")) critical += "Primary navigation shell is missing."
        if (!html.contains("class=\"lead-form\"")) critical += "Functional lead form is missing."
        if (!html.contains("aria-live=\"polite\"")) critical += "Form status live region is missing."
        if (!html.contains("prefers-reduced-motion")) critical += "Reduced-motion fallback is missing."
        if (!html.contains("overflow-x: hidden")) critical += "Horizontal overflow guard is missing."
        if (Regex("<img\\b(?![^>]*\\balt=)", RegexOption.IGNORE_CASE).containsMatchIn(html)) critical += "An image is missing alt text."
        if (html.contains("console.error")) critical += "Generated runtime contains console.error."
        if (html.contains("href=\"#\"")) critical += "Placeholder links are present."

        // Unified quality gate: run the static DOM inspector and promote its ERROR findings to
        // critical defects, and its WARNING findings to rubric findings. This means a single quality
        // path: the rubric score can never pass a document that has a structural, accessibility or
        // runtime error (duplicate ids, broken references, missing landmarks, console.error, and so on).
        val inspection = inspector.inspect(html)
        inspection.errors.forEach { critical += "Static ${it.code}: ${it.message}" }
        inspection.warnings.forEach { findings += "Static ${it.code}: ${it.message}" }

        val navLinks = Regex("class=\"nav-link\"").findAll(html).count()
        val sections = Regex("<section\\b").findAll(html).count()
        val cards = Regex("class=\"feature-card\"").findAll(html).count()
        val hasMeta = html.contains("<meta name=\"description\"") && html.contains("<title>")
        val hasValidation = html.contains("checkValidity()") && html.contains("is-invalid")
        val hasMobileMenu = html.contains("aria-expanded") && html.contains("navLinks.classList.toggle")
        val hasTouchTargets = html.contains("min-height: 44px")
        val hasMotionPurpose = bundle.composition.motionRecipes.all { it.purpose.isNotBlank() && it.reducedMotionFallback.isNotBlank() }
        val hasAssetAttribution = html.contains("Asset notes:")
        val hasResponsiveCss = html.contains("@media (max-width: 820px)")
        val hasPerformanceSafeguards = html.contains("loading=\"lazy\"") || !html.contains("<img")

        if (navLinks < 4) findings += "Navigation has fewer than four section links."
        if (sections < 5) findings += "Generated page has fewer than five sections."
        if (!hasMeta) findings += "SEO title or description is missing."
        if (!hasValidation) findings += "Form validation script is missing."
        if (!hasMobileMenu) findings += "Mobile navigation interaction is missing."
        if (!hasTouchTargets) findings += "Touch target CSS is missing."
        if (!hasMotionPurpose) findings += "A selected motion recipe lacks purpose or fallback metadata."
        if (!hasAssetAttribution) findings += "Asset attribution note is missing."
        if (!hasResponsiveCss) findings += "Responsive CSS breakpoint is missing."
        if (!hasPerformanceSafeguards) findings += "Images are not lazy loaded."

        val score = WebsiteQualityScore(
            visualDesign = scoreVisual(bundle, html),
            layoutTypography = scoreLayout(bundle, html, navLinks, sections, cards),
            assetQuality = scoreAssets(bundle, hasAssetAttribution),
            motionInteractions = scoreMotion(bundle, html, hasMotionPurpose),
            functionalCompleteness = scoreFunctionality(html, hasValidation, hasMobileMenu),
            responsiveness = scoreResponsive(html, hasResponsiveCss, hasTouchTargets),
            accessibility = scoreAccessibility(html),
            performance = scorePerformance(html, bundle)
        )
        val criticalDefects = critical.distinct()
        return WebsiteQualityAudit(
            score = score,
            passed = criticalDefects.isEmpty() && score.total >= 90,
            criticalDefects = criticalDefects,
            findings = findings.distinct()
        )
    }

    private fun scoreVisual(bundle: WebsiteBundle, html: String): Int {
        var score = 20
        if (bundle.composition.designFamily.backgroundTreatment.isBlank()) score -= 4
        if (bundle.composition.heroPattern.isBlank()) score -= 4
        if (!html.contains("hero-visual")) score -= 4
        if (bundle.composition.designFamily.palette.accentSaturation < 40) score -= 2
        return score.coerceIn(0, 20)
    }

    private fun scoreLayout(
        bundle: WebsiteBundle,
        html: String,
        navLinks: Int,
        sections: Int,
        cards: Int
    ): Int {
        var score = 15
        if (bundle.composition.designFamily.typography.headingStack.isBlank()) score -= 3
        if (!html.contains("grid-template-columns")) score -= 3
        if (navLinks < 4) score -= 3
        if (sections < 5) score -= 3
        if (cards < 9) score -= 3
        return score.coerceIn(0, 15)
    }

    private fun scoreAssets(bundle: WebsiteBundle, hasAttribution: Boolean): Int {
        var score = 10
        if (bundle.composition.assets.isEmpty()) score -= 4
        if (bundle.composition.assets.any { it.license.isBlank() || it.attribution.isBlank() }) score -= 4
        if (!hasAttribution) score -= 2
        return score.coerceIn(0, 10)
    }

    private fun scoreMotion(
        bundle: WebsiteBundle,
        html: String,
        hasMotionPurpose: Boolean
    ): Int {
        var score = 10
        if (bundle.composition.motionRecipes.isEmpty()) score -= 5
        if (!html.contains("IntersectionObserver")) score -= 2
        if (!hasMotionPurpose) score -= 2
        if (!html.contains("prefersReducedMotion")) score -= 1
        return score.coerceIn(0, 10)
    }

    private fun scoreFunctionality(
        html: String,
        hasValidation: Boolean,
        hasMobileMenu: Boolean
    ): Int {
        var score = 15
        if (!hasValidation) score -= 4
        if (!hasMobileMenu) score -= 4
        if (!html.contains("addEventListener(\"submit\"")) score -= 3
        if (!html.contains("href=\"mailto:")) score -= 2
        if (!html.contains("role=\"status\"")) score -= 2
        return score.coerceIn(0, 15)
    }

    private fun scoreResponsive(
        html: String,
        hasResponsiveCss: Boolean,
        hasTouchTargets: Boolean
    ): Int {
        var score = 10
        if (!hasResponsiveCss) score -= 4
        if (!hasTouchTargets) score -= 3
        if (!html.contains("min-width: 320px")) score -= 2
        if (!html.contains("grid-template-columns: 1fr")) score -= 1
        return score.coerceIn(0, 10)
    }

    private fun scoreAccessibility(html: String): Int {
        var score = 10
        if (!html.contains("Skip to content")) score -= 2
        if (!html.contains("aria-label=\"Primary\"")) score -= 2
        if (!html.contains("aria-labelledby")) score -= 2
        if (!html.contains("alt=\"")) score -= 2
        if (!html.contains("focus")) score -= 1
        if (!html.contains("aria-live")) score -= 1
        return score.coerceIn(0, 10)
    }

    private fun scorePerformance(html: String, bundle: WebsiteBundle): Int {
        var score = 10
        if (html.length > 160_000) score -= 3
        if (bundle.composition.motionRecipes.sumOf { it.performanceCost } > 22) score -= 3
        if (!html.contains("loading=\"lazy\"") && html.contains("<img")) score -= 2
        if (html.contains("setInterval")) score -= 2
        return score.coerceIn(0, 10)
    }
}
