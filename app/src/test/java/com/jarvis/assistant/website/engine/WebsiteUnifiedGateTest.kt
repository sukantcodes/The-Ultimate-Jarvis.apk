package com.jarvis.assistant.website.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebsiteUnifiedGateTest {
    private val engine = WebsiteEngine()
    private val auditor = WebsiteQualityAuditor()

    @Test
    fun standardScenariosStillPassThroughTheUnifiedGate() {
        WebsiteScenarioCatalog.standardTwelve.forEach { request ->
            val result = engine.generate(request) { null }
            val audit = auditor.audit(result.bundle)

            assertTrue("${request.prompt}: ${audit.criticalDefects}", audit.criticalDefects.isEmpty())
            assertTrue("${request.prompt}: score ${audit.score.total}", audit.score.total >= 90)
            assertTrue(request.prompt, audit.passed)
        }
    }

    @Test
    fun duplicateIdNowFailsTheRubricNotOnlyTheInspector() {
        val good = engine.generate(WebsiteScenarioCatalog.standardTwelve.first()) { null }.bundle
        val brokenHtml = good.html().replaceFirst(
            "<main id=\"main\">",
            "<main id=\"main\"><div id=\"contact\"></div>"
        )
        val broken = good.copy(files = mapOf(good.entryFile to brokenHtml))

        val audit = auditor.audit(broken)

        assertFalse("duplicate id must fail the gate", audit.passed)
        assertTrue(audit.criticalDefects.toString(), audit.criticalDefects.any { it.contains("DUPLICATE_ID") })
    }

    @Test
    fun brokenFragmentReferenceIsCritical() {
        val good = engine.generate(WebsiteScenarioCatalog.standardTwelve[4]) { null }.bundle
        val brokenHtml = good.html().replaceFirst(
            "<a href=\"#top\">Top</a>",
            "<a href=\"#top\">Top</a><a href=\"#does-not-exist\">Gone</a>"
        )
        val broken = good.copy(files = mapOf(good.entryFile to brokenHtml))

        val audit = auditor.audit(broken)

        assertFalse(audit.passed)
        assertTrue(audit.criticalDefects.toString(), audit.criticalDefects.any { it.contains("BROKEN_REFERENCE") })
    }

    @Test
    fun inspectorWarningsSurfaceAsFindingsNotCriticalDefects() {
        val good = engine.generate(WebsiteScenarioCatalog.standardTwelve[1]) { null }.bundle
        val withoutDescription = good.html().replace(Regex("<meta name=\"description\" content=\"[^\"]*\">"), "")
        val bundle = good.copy(files = mapOf(good.entryFile to withoutDescription))

        val audit = auditor.audit(bundle)

        assertTrue(audit.findings.toString(), audit.findings.any { it.contains("DESCRIPTION_MISSING") })
        assertFalse(audit.criticalDefects.any { it.contains("DESCRIPTION_MISSING") })
    }
}
