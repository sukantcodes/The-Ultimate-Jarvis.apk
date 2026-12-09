package com.jarvis.assistant.website.engine

/**
 * Turns a [WebsiteGenerationResult] into a complete, deployable static project.
 *
 * The engine itself produces one index.html with inline CSS and JS. Real hosting
 * (GitHub Pages, Netlify, Vercel static, Cloudflare Pages, any plain web server)
 * also expects a 404 page, robots.txt, sitemap.xml, a web manifest, licensing
 * notes for third-party assets and a README. This exporter writes all of them
 * deterministically from the generation result so JARVIS can hand the user a
 * folder that works unchanged on every static host.
 *
 * Nothing here touches Android, the model provider, OTA, Supabase, auth, voice or
 * the creation/ scaffold. It is pure Kotlin so it runs in JVM unit tests.
 */
data class WebsiteProjectFile(
    val path: String,
    val content: String,
    val mediaType: String
)

data class WebsiteProjectExport(
    val slug: String,
    val files: List<WebsiteProjectFile>,
    val totalBytes: Int,
    val report: String
) {
    fun file(path: String): WebsiteProjectFile? = files.firstOrNull { it.path == path }
    fun paths(): List<String> = files.map { it.path }
}

data class WebsiteExportOptions(
    val siteUrl: String = "https://example.com",
    val projectName: String? = null,
    val includeReport: Boolean = true,
    val includeGitIgnore: Boolean = true
)

class WebsiteProjectExporter {

    fun export(
        result: WebsiteGenerationResult,
        options: WebsiteExportOptions = WebsiteExportOptions()
    ): WebsiteProjectExport {
        val spec = result.spec
        val composition = result.bundle.composition
        val slug = slugify(options.projectName ?: spec.businessName)
        val siteUrl = options.siteUrl.trimEnd('/').ifBlank { "https://example.com" }

        val files = mutableListOf<WebsiteProjectFile>()
        files += WebsiteProjectFile("index.html", result.bundle.html(), "text/html")
        files += WebsiteProjectFile("404.html", notFoundPage(spec, composition), "text/html")
        files += WebsiteProjectFile("robots.txt", robots(siteUrl), "text/plain")
        files += WebsiteProjectFile("sitemap.xml", sitemap(siteUrl, composition), "application/xml")
        files += WebsiteProjectFile("site.webmanifest", manifest(spec, composition), "application/manifest+json")
        files += WebsiteProjectFile("humans.txt", humans(spec), "text/plain")
        files += WebsiteProjectFile("ASSET_ATTRIBUTIONS.md", attributions(composition), "text/markdown")
        files += WebsiteProjectFile("README.md", readme(spec, composition, result, slug), "text/markdown")
        if (options.includeGitIgnore) {
            files += WebsiteProjectFile(".gitignore", gitIgnore(), "text/plain")
        }
        val report = qualityReport(result)
        if (options.includeReport) {
            files += WebsiteProjectFile("QUALITY_REPORT.md", report, "text/markdown")
        }

        val totalBytes = files.sumOf { it.content.toByteArray(Charsets.UTF_8).size }
        return WebsiteProjectExport(slug = slug, files = files, totalBytes = totalBytes, report = report)
    }

    fun qualityReport(result: WebsiteGenerationResult): String {
        val score = result.audit.score
        val composition = result.bundle.composition
        val status = if (result.audit.passed) "PASS" else "FAIL"
        val defects = result.audit.criticalDefects.ifEmpty { listOf("None") }
        val findings = result.audit.findings.ifEmpty { listOf("None") }
        val repairs = result.repairLog.ifEmpty { listOf("No repair passes were needed.") }
        val motion = composition.motionRecipes.joinToString(separator = "\n") { recipe ->
            "| ${recipe.id} | ${recipe.intensity.name.lowercase()} | ${recipe.performanceCost} | ${recipe.reducedMotionFallback} |"
        }
        val assets = composition.assets.joinToString(separator = "\n") { asset ->
            "| ${asset.id} | ${asset.type.name.lowercase()} | ${asset.license} |"
        }
        return buildString {
            appendLine("# Website Quality Report")
            appendLine()
            appendLine("Status: $status")
            appendLine()
            appendLine("- Business: ${result.spec.businessName}")
            appendLine("- Category: ${result.spec.category.name}")
            appendLine("- Design family: ${composition.designFamily.name} (${composition.designFamily.id})")
            appendLine("- Hero pattern: ${composition.heroPattern}")
            appendLine("- Model status: ${result.modelStatus.name}")
            appendLine("- Registry counts: ${result.registryCounts.designFamilies} families, ${result.registryCounts.assets} assets, ${result.registryCounts.motionRecipes} motion recipes")
            appendLine()
            appendLine("## Score: ${score.total} / 100")
            appendLine()
            appendLine("| Dimension | Score | Max |")
            appendLine("| --- | --- | --- |")
            appendLine("| Visual design | ${score.visualDesign} | 20 |")
            appendLine("| Layout and typography | ${score.layoutTypography} | 15 |")
            appendLine("| Asset quality | ${score.assetQuality} | 10 |")
            appendLine("| Motion and interactions | ${score.motionInteractions} | 10 |")
            appendLine("| Functional completeness | ${score.functionalCompleteness} | 15 |")
            appendLine("| Responsiveness | ${score.responsiveness} | 10 |")
            appendLine("| Accessibility | ${score.accessibility} | 10 |")
            appendLine("| Performance | ${score.performance} | 10 |")
            appendLine()
            appendLine("## Critical defects")
            appendLine()
            defects.forEach { appendLine("- $it") }
            appendLine()
            appendLine("## Findings")
            appendLine()
            findings.forEach { appendLine("- $it") }
            appendLine()
            appendLine("## Repair log")
            appendLine()
            repairs.forEach { appendLine("- $it") }
            appendLine()
            appendLine("## Motion recipes")
            appendLine()
            appendLine("| Recipe | Intensity | Cost | Reduced-motion fallback |")
            appendLine("| --- | --- | --- | --- |")
            appendLine(motion)
            appendLine()
            appendLine("## Assets")
            appendLine()
            appendLine("| Asset | Type | License |")
            appendLine("| --- | --- | --- |")
            appendLine(assets)
        }
    }

    private fun notFoundPage(spec: WebsiteSpec, composition: WebsiteComposition): String {
        val palette = composition.designFamily.palette
        val name = escape(spec.businessName)
        return """
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Page not found | $name</title>
  <meta name="robots" content="noindex">
  <style>
    :root {
      color-scheme: ${composition.designFamily.colorScheme};
      --bg: hsl(${palette.primaryHue} ${palette.backgroundSaturation}% ${palette.backgroundLightness}%);
      --text: hsl(${palette.textHue} ${palette.textSaturation}% ${palette.textLightness}%);
      --accent: hsl(${palette.secondaryHue} ${palette.accentSaturation}% ${palette.accentLightness}%);
      font-family: ${composition.designFamily.typography.bodyStack};
    }
    * { box-sizing: border-box; }
    body { margin: 0; min-width: 320px; min-height: 100vh; display: grid; place-items: center; background: var(--bg); color: var(--text); overflow-x: hidden; padding: 1.5rem; }
    main { max-width: 36rem; text-align: center; }
    h1 { font-family: ${composition.designFamily.typography.headingStack}; font-size: clamp(2rem, 6vw, 3.5rem); margin: 0 0 0.5rem; }
    p { font-size: 1.05rem; line-height: 1.6; }
    a.button { display: inline-flex; align-items: center; justify-content: center; min-height: 44px; min-width: 44px; padding: 0.75rem 1.5rem; border-radius: 999px; background: var(--accent); color: var(--bg); text-decoration: none; font-weight: 600; }
    a.button:focus-visible { outline: 3px solid var(--text); outline-offset: 3px; }
    @media (prefers-reduced-motion: reduce) { * { animation: none !important; transition: none !important; } }
  </style>
</head>
<body>
  <main id="main">
    <p>404</p>
    <h1>That page moved or never existed</h1>
    <p>$name is still here. Head back to the start and continue from the homepage.</p>
    <a class="button" href="./index.html">Back to $name</a>
  </main>
</body>
</html>
        """.trimIndent()
    }

    private fun robots(siteUrl: String): String =
        """
User-agent: *
Allow: /

Sitemap: $siteUrl/sitemap.xml
        """.trimIndent()

    private fun sitemap(siteUrl: String, composition: WebsiteComposition): String {
        val anchors = composition.sections.map { it.anchor } + "contact"
        val entries = anchors.distinct().joinToString(separator = "\n") { anchor ->
            "  <url><loc>$siteUrl/#${escape(anchor)}</loc><changefreq>monthly</changefreq><priority>0.6</priority></url>"
        }
        return """
<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <url><loc>$siteUrl/</loc><changefreq>weekly</changefreq><priority>1.0</priority></url>
$entries
</urlset>
        """.trimIndent()
    }

    private fun manifest(spec: WebsiteSpec, composition: WebsiteComposition): String {
        val palette = composition.designFamily.palette
        val background = hslToHex(palette.primaryHue, palette.backgroundSaturation, palette.backgroundLightness)
        val theme = hslToHex(palette.secondaryHue, palette.accentSaturation, palette.accentLightness)
        return """
{
  "name": "${jsonEscape(spec.businessName)}",
  "short_name": "${jsonEscape(spec.businessName.take(12))}",
  "description": "${jsonEscape(spec.description)}",
  "start_url": "./index.html",
  "display": "standalone",
  "background_color": "$background",
  "theme_color": "$theme",
  "icons": []
}
        """.trimIndent()
    }

    private fun humans(spec: WebsiteSpec): String =
        """
/* TEAM */
Site: ${spec.businessName}
Generated by: JARVIS Website Engine

/* SITE */
Audience: ${spec.targetAudience}
Tone: ${spec.tone}
Standards: HTML5, CSS3, vanilla JavaScript, prefers-reduced-motion aware
        """.trimIndent()

    private fun attributions(composition: WebsiteComposition): String {
        val rows = composition.assets.joinToString(separator = "\n") { asset ->
            "| ${asset.title} | ${asset.type.name.lowercase()} | ${asset.license} | ${asset.attribution} | ${asset.sourceUrl} |"
        }
        return """
# Asset attributions

Every third-party asset used by this site is listed here with its license and source.
Verify each license before commercial use and keep this file with the deployed site.

| Asset | Type | License | Attribution | Source |
| --- | --- | --- | --- | --- |
$rows
        """.trimIndent()
    }

    private fun readme(
        spec: WebsiteSpec,
        composition: WebsiteComposition,
        result: WebsiteGenerationResult,
        slug: String
    ): String {
        val sections = composition.sections.joinToString(separator = "\n") { "- ${it.title} (#${it.anchor})" }
        val features = spec.features.map { it.name.lowercase().replace('_', ' ') }.sorted().joinToString(", ")
        return """
# ${spec.businessName}

${spec.description}

Generated by the JARVIS Website Engine. Design family: ${composition.designFamily.name}. Quality score: ${result.audit.score.total} / 100.

## Deploy

This is a static site. Upload the whole folder to any static host:

- GitHub Pages: push this folder to a repository and enable Pages on the root.
- Netlify, Vercel or Cloudflare Pages: drag the folder in, or set the publish directory to the folder root with no build command.
- Any web server: copy the files to the document root. No server-side code is required.

Replace the placeholder site URL in robots.txt and sitemap.xml with your real domain before going live.

## Files

- index.html: the complete site with inline CSS and JavaScript
- 404.html: not-found page in the same design family
- robots.txt and sitemap.xml: search engine files
- site.webmanifest: installable web app metadata
- ASSET_ATTRIBUTIONS.md: license notes for every third-party asset
- QUALITY_REPORT.md: the automated audit for this build

## Sections

$sections

## Features

$features

## Integration boundaries

The contact form validates in the browser and shows a success state, but it does not post anywhere yet. Connect it to your form service, email API or backend before launch. Checkout, authentication and CMS content are marked as integration boundaries where present and need a real provider.

Project slug: $slug
        """.trimIndent()
    }

    private fun gitIgnore(): String =
        """
.DS_Store
Thumbs.db
*.log
node_modules/
.netlify/
.vercel/
        """.trimIndent()

    private fun slugify(value: String): String {
        val slug = value.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        return slug.ifBlank { "jarvis-website" }.take(60)
    }

    private fun escape(value: String): String =
        value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private fun jsonEscape(value: String): String =
        value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", " ")
            .replace("\r", " ")

    /**
     * Web manifests require hex colors. This is the one place the engine writes a hex
     * value, and it is derived from the design family palette rather than hardcoded.
     */
    private fun hslToHex(hue: Int, saturation: Int, lightness: Int): String {
        val h = ((hue % 360) + 360) % 360 / 360.0
        val s = saturation.coerceIn(0, 100) / 100.0
        val l = lightness.coerceIn(0, 100) / 100.0
        val q = if (l < 0.5) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        val r = hueToChannel(p, q, h + 1.0 / 3.0)
        val g = hueToChannel(p, q, h)
        val b = hueToChannel(p, q, h - 1.0 / 3.0)
        return "#" + listOf(r, g, b).joinToString(separator = "") { channel ->
            (channel * 255).toInt().coerceIn(0, 255).toString(16).padStart(2, '0')
        }
    }

    private fun hueToChannel(p: Double, q: Double, hue: Double): Double {
        var t = hue
        if (t < 0) t += 1
        if (t > 1) t -= 1
        return when {
            t < 1.0 / 6.0 -> p + (q - p) * 6 * t
            t < 1.0 / 2.0 -> q
            t < 2.0 / 3.0 -> p + (q - p) * (2.0 / 3.0 - t) * 6
            else -> p
        }
    }
}
