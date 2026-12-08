package com.jarvis.assistant.website.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebsiteScenarioAuditTest {
    @Test
    fun standardAuditCoversTwelveRequiredScenarios() {
        val report = WebsiteScenarioAuditRunner().run()

        assertEquals(12, report.rows.size)
        assertTrue(report.toMarkdown().contains("# JARVIS Website Scenario Audit"))
        assertTrue(report.toMarkdown().contains("Luxury fashion ecommerce"))
        assertTrue(report.designFamilyCount >= 10)
        assertTrue(report.heroPatternCount >= 8)
        assertTrue(report.averageScore >= 90)
        assertTrue(report.rows.all { it.criticalDefects.isEmpty() })
        assertTrue(report.passed)
    }

    @Test
    fun auditReportFailsWhenCriticalDefectsOrDiversityAreInsufficient() {
        val rows = listOf(
            WebsiteScenarioAuditRow(
                name = "Broken scenario",
                category = WebsiteCategory.LANDING_PAGE,
                designFamily = "same-family",
                heroPattern = "same-hero",
                score = 100,
                passed = false,
                criticalDefects = listOf("Navigation missing"),
                modelStatus = WebsiteModelStatus.INVALID_FALLBACK
            )
        )
        val report = WebsiteScenarioAuditReport(
            rows = rows,
            designFamilyCount = 1,
            heroPatternCount = 1,
            averageScore = 100,
            passed = rows.all { it.passed } && rows.map { it.designFamily }.toSet().size >= 10
        )

        assertFalse(report.passed)
        assertTrue(report.toMarkdown().contains("FAIL"))
    }
}
