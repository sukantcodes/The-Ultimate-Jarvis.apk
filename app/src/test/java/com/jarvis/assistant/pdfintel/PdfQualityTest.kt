package com.jarvis.assistant.pdfintel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfQualityTest {
    private val validator = PdfQualityValidator()

    private fun plan(questions: Int = 0, sections: Int = 1, tables: Int = 0) = PdfDocumentPlan(
        PdfPlanMetadata("Title", "JARVIS", "Physics", emptyList(), "A4", false, "English"), emptyList(), "<h1>x</h1>", PdfSelfCheck(sections, questions, 0, tables),
    )
    private fun inspect(vararg pages: String, title: String? = "Title") = PdfInspection(pages.size, pages.toList(), title, 4096)
    private val goodPage = "Chapter 1 Laws of Motion\nNewton's first law states that a body stays at rest unless acted on by a force.\nPage 1 of 1"

    @Test fun cleanDocumentIsVerified() {
        val r = validator.validate(plan(), inspect(goodPage), PdfRequirements())
        assertTrue(r.issues.toString(), r.verified)
        assertTrue(r.searchable)
        assertEquals(1, r.pageCount)
        assertTrue(r.notChecked.any { it.contains("overlap") })
    }

    @Test fun missingQuestionIsReportedNotHidden() {
        val qs = listOf("What is the SI unit of force?", "State Newton's second law of motion.")
        val r = validator.validate(plan(questions = 2), inspect("1. What is the SI unit of force?\nAnswer: newton"), PdfRequirements(questions = qs))
        assertFalse(r.verified)
        assertEquals(1, r.foundQuestions)
        assertTrue(r.critical.any { it.code == "CONTENT_OMISSION" })
    }

    @Test fun questionMatchingSurvivesLineWrapsAndPunctuation() {
        val r = validator.validate(plan(questions = 1), inspect("State  Newton’s second\nlaw of motion!"), PdfRequirements(questions = listOf("State Newtons second law of motion?")))
        assertTrue(r.issues.toString(), r.verified)
    }

    @Test fun declaredManifestSmallerThanProvidedQuestionsFails() {
        val r = validator.validate(plan(questions = 1), inspect("Q1 a\nQ2 b"), PdfRequirements(questions = listOf("Q1 a", "Q2 b")))
        assertTrue(r.critical.any { it.code == "MANIFEST_UNDERCOUNT" })
    }

    @Test fun rawLatexAndReplacementCharactersAreCritical() {
        val r = validator.validate(plan(), inspect("Energy is \\frac{1}{2}mv^2 here\nand a bad \uFFFD glyph"), PdfRequirements())
        val codes = r.critical.map { it.code }
        assertTrue(codes.toString(), "RAW_LATEX_LEAK" in codes && "REPLACEMENT_CHARACTER" in codes)
        assertFalse(r.verified)
    }

    @Test fun renderedMathIsNotFlaggedAsRawLatex() {
        val r = validator.validate(plan(), inspect("Kinetic energy E = ½mv² and price is $5 and $10 total"), PdfRequirements())
        assertTrue(r.issues.toString(), r.critical.isEmpty())
    }

    @Test fun emptyTrailingPageIsDetected() {
        assertTrue(validator.validate(plan(), inspect(goodPage, "", title = "T"), PdfRequirements()).critical.any { it.code == "EMPTY_TRAILING_PAGE" })
        assertTrue(validator.validate(plan(), inspect(goodPage, "2 / 2"), PdfRequirements()).critical.any { it.code == "EMPTY_TRAILING_PAGE" })
        assertTrue(validator.validate(plan(), inspect(goodPage, goodPage), PdfRequirements()).critical.isEmpty())
    }

    @Test fun imageOnlyPdfIsNotSearchable() {
        val r = validator.validate(plan(), inspect("", ""), PdfRequirements())
        assertFalse(r.searchable)
        assertTrue(r.critical.any { it.code == "NO_SELECTABLE_TEXT" })
        assertTrue(validator.validate(plan(), inspect("", ""), PdfRequirements(expectTextSelectable = false)).critical.none { it.code == "NO_SELECTABLE_TEXT" })
    }

    @Test fun metadataAndPageCountAreChecked() {
        assertTrue(validator.validate(plan(), inspect(goodPage, title = null), PdfRequirements()).issues.any { it.code == "METADATA_TITLE_MISSING" })
        val none = validator.validate(plan(), PdfInspection(0, emptyList(), "T", 0), PdfRequirements())
        assertTrue(none.critical.any { it.code == "PAGE_COUNT_UNAVAILABLE" } && none.critical.any { it.code == "EMPTY_FILE" })
    }

    @Test fun disclaimerMustBePresentWhenRequired() {
        val d = PdfSafety.disclaimer(PdfDocType("medical_info_sheet", "x", "specialized", true, false, "", ""), null)!!
        val with = validator.validate(plan(), inspect("$d\nBody text for the sheet"), PdfRequirements(disclaimer = d))
        assertTrue(with.issues.toString(), with.critical.isEmpty())
        val without = validator.validate(plan(), inspect("Body text for the sheet"), PdfRequirements(disclaimer = d))
        assertTrue(without.critical.any { it.code == "DISCLAIMER_MISSING" })
    }

    @Test fun probeIssuesAreReportedAndCountsChecked() {
        val probe = PdfDomProbe(listOf(PdfQcIssue("HORIZONTAL_OVERFLOW", PdfSeverity.CRITICAL, null, "wide table", "shrink")), tableCount = 0, headingCount = 1)
        val r = validator.validate(plan(sections = 3, tables = 2), inspect(goodPage), PdfRequirements(), probe)
        val codes = r.issues.map { it.code }
        assertTrue(codes.toString(), "HORIZONTAL_OVERFLOW" in codes && "SECTION_COUNT_LOW" in codes && "TABLE_COUNT_LOW" in codes)
        assertFalse(r.verified)
    }

    // ---- structured plan parsing and sanitising ---------------------------------------------------------------------

    private val validJson = """{"metadata":{"title":"Notes","page_size":"letter","orientation":"landscape","language":"Hindi","keywords":["a","b"]},
        "asset_requests":[{"slot_id":"fig1","type":"svg_diagram","spec":"a box","caption":"Fig"}],
        "document_html":"<h1>Notes</h1><figure data-slot=\"fig1\"></figure>",
        "self_check_manifest":{"total_sections":1,"total_questions":0,"equations_count":0,"tables_count":0}}"""

    @Test fun parsesAValidStructuredResponseEvenInsideACodeFence() {
        val r = PdfDocumentPlanParser.parse("Here you go:\n```json\n$validJson\n```")
        assertTrue(r is PdfPlanResult.Ok)
        val p = (r as PdfPlanResult.Ok).plan
        assertEquals("LETTER", p.metadata.pageSize)
        assertTrue(p.metadata.landscape)
        assertEquals(PdfAssetKind.SVG_DIAGRAM, p.assetRequests[0].kind)
    }

    @Test fun rejectsMalformedResponsesWithReasons() {
        for (bad in listOf("not json", "{}", """{"metadata":{"title":""},"document_html":"x","self_check_manifest":{"total_sections":1,"total_questions":0,"equations_count":0,"tables_count":0}}""",
            """{"metadata":{"title":"t"},"document_html":"x","self_check_manifest":{"total_sections":-1,"total_questions":0,"equations_count":0,"tables_count":0}}""")) {
            val r = PdfDocumentPlanParser.parse(bad)
            assertTrue(bad, r is PdfPlanResult.Invalid && r.problems.isNotEmpty())
        }
    }

    @Test fun duplicateAssetSlotsAreInvalid() {
        val dup = validJson.replace("\"asset_requests\":[", "\"asset_requests\":[{\"slot_id\":\"fig1\",\"type\":\"chart\"},")
        assertTrue(PdfDocumentPlanParser.parse(dup) is PdfPlanResult.Invalid)
    }

    @Test fun sanitizerRemovesScriptsHandlersAndRemoteLoads() {
        val dirty = """<h1 onclick="x()">T</h1><script>alert(1)</script><img src="https://evil.example/a.png"><a href="javascript:run()">l</a>
            <style>@import url(https://evil.example/x.css); .a{background:url(https://evil.example/b.png)}</style><iframe src="x"></iframe><p>keep</p><img src="data:image/png;base64,AAAA">"""
        val r = PdfHtmlSanitizer.clean(dirty)
        for (needle in listOf("<script", "onclick", "evil.example", "javascript:", "<iframe")) assertFalse(needle, r.html.contains(needle))
        assertTrue(r.html.contains("<p>keep</p>") && r.html.contains("data:image/png;base64,AAAA"))
        assertTrue(r.removed.isNotEmpty())
    }
}
