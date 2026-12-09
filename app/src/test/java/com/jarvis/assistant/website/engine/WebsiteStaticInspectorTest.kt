package com.jarvis.assistant.website.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebsiteStaticInspectorTest {
    private val inspector = WebsiteStaticInspector()

    @Test
    fun allStandardScenariosHaveNoStaticErrors() {
        val engine = WebsiteEngine()

        WebsiteScenarioCatalog.standardTwelve.forEach { request ->
            val result = engine.generate(request) { null }
            val report = inspector.inspect(result.bundle)

            assertTrue(
                "${request.prompt}: ${report.errors.joinToString { it.code }}",
                report.passed
            )
            assertTrue(request.prompt, report.errors.isEmpty())
        }
    }

    @Test
    fun brokenDocumentReportsStructuralAccessibilityAndRuntimeDefects() {
        val html = """
<html>
<head><title></title></head>
<body>
  <main id="content"><h1>Broken</h1><h1>Again</h1>
    <a href="#missing">Missing</a><a href="#">Placeholder</a>
    <img src="photo.jpg">
    <input id="email">
    <form><button type="submit">Send</button></form>
  </main>
  <main id="content"></main>
  <script>console.error("broken")</script>
</body>
</html>
        """.trimIndent()

        val report = inspector.inspect(html)
        val codes = report.findings.map { it.code }.toSet()

        assertFalse(report.passed)
        assertTrue("DOCTYPE_MISSING" in codes)
        assertTrue("LANG_MISSING" in codes)
        assertTrue("VIEWPORT_MISSING" in codes)
        assertTrue("TITLE_MISSING" in codes)
        assertTrue("DUPLICATE_ID" in codes)
        assertTrue("BROKEN_REFERENCE" in codes)
        assertTrue("MAIN_COUNT" in codes)
        assertTrue("IMAGE_ALT_MISSING" in codes)
        assertTrue("CONTROL_LABEL_MISSING" in codes)
        assertTrue("PLACEHOLDER_LINK" in codes)
        assertTrue("CONSOLE_ERROR" in codes)
        assertTrue("REDUCED_MOTION_MISSING" in codes)
        assertTrue("RESPONSIVE_RULES_MISSING" in codes)
        assertTrue("FORM_VALIDATION_MISSING" in codes)
        assertTrue("FORM_STATUS_MISSING" in codes)
    }

    @Test
    fun explicitAndAriaLabelsSatisfyControlInspection() {
        val html = """
<!doctype html>
<html lang="en">
<head>
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="description" content="Test">
  <title>Labels</title>
  <style>
    body { min-width: 320px; overflow-x: hidden; }
    button { min-height: 44px; }
    @media (max-width: 600px) { main { display: block; } }
    @media (prefers-reduced-motion: reduce) { * { animation: none; } }
  </style>
</head>
<body>
<a href="#main">Skip to content</a>
<main id="main">
  <h1>Labels</h1>
  <label for="email">Email</label><input id="email">
  <textarea aria-label="Message"></textarea>
  <select aria-labelledby="plan-label"><option>Basic</option></select>
  <span id="plan-label">Plan</span>
</main>
</body>
</html>
        """.trimIndent()

        val report = inspector.inspect(html)

        assertTrue(report.errors.joinToString { it.code }, report.passed)
        assertFalse(report.findings.any { it.code == "CONTROL_LABEL_MISSING" })
    }

    @Test
    fun markdownReportIsDeterministicAndIncludesCounts() {
        val report = inspector.inspect("")
        val first = report.toMarkdown()
        val second = report.toMarkdown()

        assertEquals(first, second)
        assertTrue(first.contains("# Website Static Inspection"))
        assertTrue(first.contains("Status: FAIL"))
        assertTrue(first.contains("- Errors: 1"))
        assertTrue(first.contains("EMPTY_DOCUMENT"))
    }
}
