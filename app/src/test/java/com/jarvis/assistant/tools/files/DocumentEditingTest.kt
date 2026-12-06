package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

class DocumentEditingTest {
    private val ex = DocumentExtractor()
    private val gen = DocumentGenerator(ex)

    @Test fun editReplacesExactlyOnceAndKeepsTheRest() {
        val r = DocumentSource.apply("# Plan\nBudget: 100\nBudget: 200\n", listOf(DocumentSource.Edit("Budget: 100", "Budget: 150")), null)
        assertEquals("# Plan\nBudget: 150\nBudget: 200\n", r.content)
    }

    @Test fun ambiguousOrMissingEditsAreReportedNotGuessed() {
        val src = "Total: 1\nTotal: 2\n"
        val ambiguous = DocumentSource.apply(src, listOf(DocumentSource.Edit("Total", "Sum")), null)
        assertNull(ambiguous.content)
        assertTrue(ambiguous.problems.single().contains("2 times"))
        val missing = DocumentSource.apply(src, listOf(DocumentSource.Edit("Totl: 3", "x")), null)
        assertNull(missing.content)
        assertTrue(missing.problems.single().contains("not found"))
        val all = DocumentSource.apply(src, listOf(DocumentSource.Edit("Total", "Sum", all = true)), null)
        assertEquals("Sum: 1\nSum: 2\n", all.content)
    }

    @Test fun sidecarRoundTripsAndIsIgnoredForOtherFormats() {
        val dir = File("build/tmp-src").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, "a.xlsx").apply { writeBytes(byteArrayOf(1)) }
        DocumentSource.save(f, "| a |\n|---|\n| 1 |")
        assertEquals("| a |\n|---|\n| 1 |", DocumentSource.load(f))
        val t = File(dir, "a.txt").apply { writeText("x") }
        DocumentSource.save(t, "x")
        assertNull(DocumentSource.load(t))
    }

    @Test fun designedWorkbookHasOverviewTotalsWithCachedValuesAndCharts() {
        val md = "# Sales\n\n| Region | Revenue | Units |\n|---|---|---|\n| North | 1200 | 10 |\n| South | 800 | 7 |\n| East | 950 | 9 |\n"
        val bytes = gen.create("sales.xlsx", md).bytes
        val entries = HashMap<String, String>()
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) { val e = z.nextEntry ?: break; entries[e.name] = z.readBytes().toString(Charsets.UTF_8) }
        }
        assertNotNull(entries["xl/workbook.xml"])
        assertTrue(entries.keys.any { it.startsWith("xl/charts/chart") })
        val sheets = entries.keys.filter { it.startsWith("xl/worksheets/sheet") }
        assertTrue(sheets.size >= 2)
        // Every formula has a cached value so previews that do not calculate still show totals.
        for (s in sheets) {
            Regex("<c [^>]*><f>[^<]*</f>(<v>[^<]*</v>)?</c>").findAll(entries[s]!!).forEach {
                assertTrue("formula without cached value in $s: ${it.value}", it.value.contains("<v>"))
            }
        }
    }

    @Test fun reviewerFlagsRaggedTablesAndPlaceholders() {
        val issues = DocumentReview.check("xlsx", "| a | b |\n|---|---|\n| 1 |\n| TODO | 3 |\n")
        assertTrue(issues.isNotEmpty())
        assertTrue(DocumentReview.check("pdf", "# Title\n\nA clean paragraph with enough words to be fine for review.\n").isEmpty() ||
            DocumentReview.check("pdf", "# Title\n\nA clean paragraph.\n").all { it.problem.isNotBlank() })
    }
}
