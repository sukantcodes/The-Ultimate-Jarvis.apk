package com.jarvis.assistant.pdfintel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs the routing expectations of the supplied acceptance suite (`src/test/resources/pdf_styles/acceptance_test_suite.json`) through the real classifier and
 * router. Only routing is executed here: the suite's content checks (rendered equations, diagrams, page counts) need a rendered PDF and
 * are exercised by the renderer on a device, not by this JVM test.
 */
class PdfAcceptanceRoutingTest {
    private val root = File("src/main/assets/pdf_styles").takeIf { it.isDirectory } ?: File("app/src/main/assets/pdf_styles")
    private val source = DirPdfAssetSource(root)
    private val catalog = PdfCatalog.load(source)
    private val classifier = PdfRequestClassifier(catalog)
    private val router = PdfStyleRouter(catalog)

    private data class Row(val id: String, val family: Boolean, val docType: Boolean, val subject: Boolean, val question: Boolean, val styleOverlap: Int, val report: String)

    private fun run(): List<Row> {
        val cases = JSONObject((File("src/test/resources/pdf_styles/acceptance_test_suite.json").takeIf { it.isFile } ?: File("app/src/test/resources/pdf_styles/acceptance_test_suite.json")).readText()).getJSONArray("test_cases")
        return List(cases.length()) { i ->
            val t = cases.getJSONObject(i); val e = t.getJSONObject("expected_routing")
            val prompt = t.getString("user_prompt")
            val c = classifier.classify(prompt, hasSourceDocument = prompt.contains("uploaded") || prompt.contains("these questions") || prompt.contains("this code"))
            val sel = router.select(c.profile, PdfSelectionMode.RECOMMEND)
            val exp = e.getJSONArray("top_recommended_styles").strings()
            val got = sel.ranked.map { it.styleId }
            fun open(v: String) = v.startsWith("auto_detected")
            val row = Row(
                t.getString("test_id"), c.profile.familyId == e.getString("document_family"), c.profile.documentTypeId == e.getString("document_type"),
                open(e.getString("subject")) || c.profile.subjectId == e.getString("subject"),
                c.profile.questionTypeId == e.getString("question_type"), got.count { it in exp },
                "${t.getString("test_id")}: family=${c.profile.familyId} type=${c.profile.documentTypeId} subject=${c.profile.subjectId} question=${c.profile.questionTypeId} top3=$got expected=$exp",
            )
            row
        }
    }

    @Test fun reportsEveryAcceptanceCase() {
        val rows = run()
        assertEquals(12, rows.size)
        println("ACCEPTANCE ROUTING REPORT")
        rows.forEach { println("  " + it.report + " -> family=${it.family} type=${it.docType} subject=${it.subject} question=${it.question} styleOverlap=${it.styleOverlap}/3") }
        println("  totals: family ${rows.count { it.family }}/12, docType ${rows.count { it.docType }}/12, subject ${rows.count { it.subject }}/12, question ${rows.count { it.question }}/12, styleOverlap>=1 ${rows.count { it.styleOverlap >= 1 }}/12")
    }

    @Test fun routingMeetsTheMinimumBar() {
        val rows = run()
        assertTrue("family ${rows.count { it.family }}/12", rows.count { it.family } >= 9)
        assertTrue("subject ${rows.count { it.subject }}/12", rows.count { it.subject } >= 9)
        assertTrue("style overlap ${rows.count { it.styleOverlap >= 1 }}/12", rows.count { it.styleOverlap >= 1 } >= 10)
    }

    @Test fun sensitiveAndPrintEdgeCasesBehave() {
        val diabetes = classifier.classify("Create a patient educational guide on Type 2 Diabetes management.")
        assertTrue(router.select(diabetes.profile).disclaimer != null)
        val multi = classifier.classify("Create Class 10 Hindi and Kannada grammar revision notes (print-ready A4).")
        assertEquals(PdfMedium.PRINT, multi.profile.medium)
        assertTrue(router.select(multi.profile).ranked.all { it.printFriendly })
    }
}
