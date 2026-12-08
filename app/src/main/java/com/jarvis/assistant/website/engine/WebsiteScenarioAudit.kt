package com.jarvis.assistant.website.engine

data class WebsiteScenarioAuditRow(
    val name: String,
    val category: WebsiteCategory,
    val designFamily: String,
    val heroPattern: String,
    val score: Int,
    val passed: Boolean,
    val criticalDefects: List<String>,
    val modelStatus: WebsiteModelStatus
)

data class WebsiteScenarioAuditReport(
    val rows: List<WebsiteScenarioAuditRow>,
    val designFamilyCount: Int,
    val heroPatternCount: Int,
    val averageScore: Int,
    val passed: Boolean
) {
    fun toMarkdown(): String {
        val status = if (passed) "PASS" else "FAIL"
        val table = rows.joinToString(separator = "\n") { row ->
            "| ${row.name} | ${row.category.name} | ${row.designFamily} | ${row.heroPattern} | ${row.score} | ${if (row.passed) "pass" else "fail"} |"
        }
        return """
# JARVIS Website Scenario Audit

Status: $status

- Scenarios: ${rows.size}
- Distinct design families: $designFamilyCount
- Distinct hero patterns: $heroPatternCount
- Average score: $averageScore

| Scenario | Category | Design family | Hero pattern | Score | Result |
| --- | --- | --- | --- | --- | --- |
$table
        """.trimIndent()
    }
}

object WebsiteScenarioCatalog {
    val standardTwelve: List<WebsiteGenerationRequest> = listOf(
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
}

class WebsiteScenarioAuditRunner(
    private val engine: WebsiteEngine = WebsiteEngine()
) {
    fun run(
        requests: List<WebsiteGenerationRequest> = WebsiteScenarioCatalog.standardTwelve,
        modelCallback: ((String) -> String?)? = null
    ): WebsiteScenarioAuditReport {
        val rows = requests.map { request ->
            val result = engine.generate(request, modelCallback)
            WebsiteScenarioAuditRow(
                name = request.prompt,
                category = result.spec.category,
                designFamily = result.bundle.composition.designFamily.id,
                heroPattern = result.bundle.composition.heroPattern,
                score = result.audit.score.total,
                passed = result.audit.passed,
                criticalDefects = result.audit.criticalDefects,
                modelStatus = result.modelStatus
            )
        }
        val average = if (rows.isEmpty()) 0 else rows.sumOf { it.score } / rows.size
        val designFamilies = rows.map { it.designFamily }.toSet().size
        val heroPatterns = rows.map { it.heroPattern }.toSet().size
        val passed = rows.isNotEmpty() &&
            rows.all { it.passed && it.criticalDefects.isEmpty() } &&
            average >= 90 &&
            designFamilies >= 10 &&
            heroPatterns >= 8
        return WebsiteScenarioAuditReport(
            rows = rows,
            designFamilyCount = designFamilies,
            heroPatternCount = heroPatterns,
            averageScore = average,
            passed = passed
        )
    }
}
