package com.jarvis.assistant.tools.server

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.*
import com.jarvis.assistant.tools.builtin.str
import com.jarvis.assistant.website.engine.WebsiteCategory
import com.jarvis.assistant.website.engine.WebsiteDesignRegistry
import com.jarvis.assistant.website.engine.WebsiteEngine
import com.jarvis.assistant.website.engine.WebsiteExportOptions
import com.jarvis.assistant.website.engine.WebsiteFeature
import com.jarvis.assistant.website.engine.WebsiteGenerationRequest
import com.jarvis.assistant.website.engine.WebsiteProjectExporter
import com.jarvis.assistant.website.engine.WebsiteStaticInspector
import com.jarvis.assistant.website.engine.promptStableSeed
import java.io.File

/** Website tools shared by every provider. Previews are local to this device (127.0.0.1) and say so. */
class ServerTools(val servers: ServerManager = ServerManager(), private val nodeAvailable: () -> Boolean = { false }) {
    fun all(): List<Tool> = listOf(
        Create(), Check(), PreviewStart(), PreviewStop(), PreviewStatus(), Snapshot(), Restore(), Export(),
        WebsiteGenerate(), WebsiteDesignFamilies(), WebsiteInspect()
    )
    fun isNodeAvailable(): Boolean = nodeAvailable()

    private fun dir(args: JsonObject, ctx: ToolContext): File {
        val name = args.str("name") ?: throw IllegalArgumentException("name is required")
        return ctx.workspace.project(name)
    }
    private inline fun guard(block: () -> ToolResult): ToolResult = try { block() }
        catch (e: Workspace.PathRejected) { ToolResult.Error(e.message ?: "Invalid path") }
        catch (e: IllegalArgumentException) { ToolResult.Error(e.message ?: "Invalid arguments") }
        catch (e: java.io.IOException) { ToolResult.Error(e.message ?: "File error") }

    inner class Create : Tool {
        override val spec = ToolSpec("project_create", "Create a website project from a template (static, landing, app, game, showcase_3d, product_viewer_3d). Then inspect or edit its modular files.",
            listOf(ToolParam("name", required = true), ToolParam("template", enumValues = ProjectScaffolder.Template.values().map { it.name.lowercase() }), ToolParam("title")), Risk.WRITE, "server")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val d = dir(args, ctx)
            if (d.listFiles()?.isNotEmpty() == true) return@guard ToolResult.Error("The project ${d.name} already exists and is not empty.")
            val t = ProjectScaffolder.Template.values().firstOrNull { it.name.equals(args.str("template") ?: "static", true) }
                ?: return@guard ToolResult.Error("Unknown template. Use static, landing, app, game, showcase_3d or product_viewer_3d.")
            val files = ProjectScaffolder.create(d, t, args.str("title") ?: d.name)
            ToolResult.Ok("Created project \"${d.name}\" (${t.label}): ${files.joinToString()} in projects/${d.name}.")
        }
    }

    inner class Check : Tool {
        override val spec = ToolSpec("project_check", "Check a website project: entry page, well-formed HTML, and that every local file it links to exists.", listOf(ToolParam("name", required = true)), Risk.READ, "server")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard { val d = dir(args, ctx); ToolResult.Ok(ProjectBuilder.check(d, nodeAvailable()).text()) }
    }

    inner class PreviewStart : Tool {
        override val spec = ToolSpec("preview_start", "Start a live preview of a website project on this device. The address only works on this phone.", listOf(ToolParam("name", required = true), ToolParam("spa", "boolean", "Serve index.html for unknown paths (single-page apps).")), Risk.EXECUTE, "server")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val d = dir(args, ctx)
            val report = ProjectBuilder.check(d, nodeAvailable())
            val serveDir = listOf("dist", "build").map { File(d, it) }.firstOrNull { File(it, "index.html").isFile } ?: d
            if (!File(serveDir, "index.html").isFile) return@guard ToolResult.Error("There is nothing to preview: ${report.problems.firstOrNull() ?: "no index.html"}")
            val s = servers.start(d.name, serveDir, args.get("spa")?.asBoolean == true)
            ToolResult.Ok("Preview running at ${s.url} (local to this device only; it stops when you stop it or close the app)." + if (!report.ok) "\nThe project has problems:\n" + report.problems.joinToString("\n") { "- $it" } else "")
        }
    }

    inner class PreviewStop : Tool {
        override val spec = ToolSpec("preview_stop", "Stop the live preview of a project.", listOf(ToolParam("name", required = true)), Risk.EXECUTE, "server")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard { val d = dir(args, ctx); ToolResult.Ok(if (servers.stop(d.name)) "Preview stopped." else "No preview was running for ${d.name}.") }
    }

    inner class PreviewStatus : Tool {
        override val spec = ToolSpec("preview_status", "List running previews.", emptyList(), Risk.READ, "server")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = ToolResult.Ok(servers.running().entries.joinToString("\n") { "${it.key}: ${it.value.url} (${it.value.requestCount.get()} requests)" }.ifBlank { "No previews are running." })
    }

    inner class Snapshot : Tool {
        override val spec = ToolSpec("project_snapshot", "Save a restorable copy of a project (a ZIP) before risky changes.", listOf(ToolParam("name", required = true), ToolParam("label")), Risk.WRITE, "server")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard { val d = dir(args, ctx); val f = ProjectArchive.snapshot(d, args.str("label") ?: System.currentTimeMillis().toString()); ToolResult.Ok("Saved snapshot ${f.name} (${f.length()} bytes).") }
    }

    inner class Restore : Tool {
        override val spec = ToolSpec("project_restore", "Restore a project from a snapshot. Current files are replaced.", listOf(ToolParam("name", required = true), ToolParam("label", required = true, description = "Snapshot label or file name.")), Risk.DESTRUCTIVE, "server")
        override fun describe(args: JsonObject) = "Replace project ${args.str("name")} with snapshot ${args.str("label")}"
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val d = dir(args, ctx); val label = args.str("label") ?: ""
            val snap = ProjectArchive.list(d).firstOrNull { it.name == label || it.name.endsWith("-$label.zip") } ?: return@guard ToolResult.Error("No snapshot \"$label\". Available: ${ProjectArchive.list(d).joinToString { it.name }.ifBlank { "none" }}")
            ProjectArchive.restore(d, snap); ToolResult.Ok("Restored ${d.name} from ${snap.name}.")
        }
    }

    inner class Export : Tool {
        override val spec = ToolSpec("project_export", "Package a project as a ZIP file to download or host elsewhere.", listOf(ToolParam("name", required = true)), Risk.WRITE, "server")
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val d = dir(args, ctx); val out = ctx.workspace.resolve("exports/${d.name}.zip"); out.parentFile.mkdirs(); out.writeBytes(ProjectArchive.zip(d))
            ToolResult.Ok("Exported to exports/${d.name}.zip (${out.length()} bytes).", listOf(ToolArtifact(out.path, out.name, "application/zip")))
        }
    }

    // ---- Website engine ---------------------------------------------------------------------
    // The design intelligence lives in com.jarvis.assistant.website.engine and is deterministic, so the
    // quality of the generated site does not depend on how strong the selected model is. The model
    // supplies meaning (business name, headline, highlights) through spec_json; the engine supplies
    // design family, layout, assets, motion, responsive rules, accessibility and the quality gate.

    inner class WebsiteGenerate : Tool {
        override val spec = ToolSpec(
            "website_generate",
            "Build a complete, deployable website project from a description: design family, layout, assets, motion, responsive CSS, working mobile navigation, a validated contact form, SEO files and a quality report. Writes projects/<name>, then use preview_start to view it or project_export to download it. Works with any model: pass spec_json for your own content, or omit it and the deterministic engine fills everything in.",
            listOf(
                ToolParam("name", required = true, description = "Project folder name, for example atelier-nova."),
                ToolParam("prompt", required = true, description = "What the website is for, in one or two sentences."),
                ToolParam("category", description = "Website category.", enumValues = WebsiteCategory.entries.map { it.name.lowercase() }),
                ToolParam("style", description = "Comma separated style keywords, for example luxury, editorial, dark."),
                ToolParam("features", description = "Comma separated extra features, for example three_d, ecommerce, filtering."),
                ToolParam("spec_json", description = "Optional JSON with businessName, headline, description, primaryCallToAction, pages, contentHighlights, styleKeywords. Invalid or partial JSON is repaired automatically."),
                ToolParam("site_url", description = "Final public URL, used in robots.txt and sitemap.xml."),
                ToolParam("seed", "integer", "Change this number to get a different design for the same brief."),
                ToolParam("overwrite", "boolean", "Replace the project folder if it already has files.")
            ),
            Risk.WRITE,
            "server"
        )

        override fun describe(args: JsonObject) =
            "Generate a website project \"${args.str("name")}\" from: ${args.str("prompt")?.take(120)}"

        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val prompt = args.str("prompt")?.takeIf { it.isNotBlank() }
                ?: return@guard ToolResult.Error("prompt is required: say what the website is for.")
            val d = dir(args, ctx)
            val overwrite = args.get("overwrite")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
            val existing = d.listFiles()?.filter { it.isFile } ?: emptyList()
            if (existing.isNotEmpty() && !overwrite) {
                return@guard ToolResult.Error("The project ${d.name} already has ${existing.size} files. Call again with overwrite true to replace them, or pick another name.")
            }

            val category = args.str("category")?.let { wanted ->
                WebsiteCategory.entries.firstOrNull { it.name.equals(wanted.trim().replace('-', '_').replace(' ', '_'), true) }
            }
            val styleKeywords = splitList(args.str("style"))
            val features = splitList(args.str("features")).mapNotNull { wanted ->
                WebsiteFeature.entries.firstOrNull { it.name.equals(wanted.replace('-', '_').replace(' ', '_'), true) }
            }.toSet()
            val seed = args.str("seed")?.trim()?.toLongOrNull() ?: promptStableSeed(prompt)

            ctx.progress("Composing the design system and layout")
            val modelSpec = args.str("spec_json")?.takeIf { it.isNotBlank() }
            val result = WebsiteEngine().generate(
                WebsiteGenerationRequest(
                    prompt = prompt,
                    preferredCategory = category,
                    preferredStyleKeywords = styleKeywords,
                    requiredFeatures = features,
                    seed = seed
                )
            ) { modelSpec }

            ctx.progress("Writing the project files")
            val export = WebsiteProjectExporter().export(
                result,
                WebsiteExportOptions(
                    siteUrl = args.str("site_url")?.takeIf { it.isNotBlank() } ?: "https://example.com",
                    projectName = d.name
                )
            )
            d.mkdirs()
            export.files.forEach { file ->
                val target = File(d, file.path)
                target.parentFile?.mkdirs()
                target.writeText(file.content)
            }

            val composition = result.bundle.composition
            val defects = result.audit.criticalDefects
            val summary = buildString {
                append("Built \"${result.spec.businessName}\" in projects/${d.name} (${export.files.size} files, ${export.totalBytes} bytes).\n")
                append("Design family: ${composition.designFamily.name} · hero: ${composition.heroPattern} · category: ${result.spec.category.name.lowercase()}\n")
                append("Quality score: ${result.audit.score.total}/100 (visual ${result.audit.score.visualDesign}/20, layout ${result.audit.score.layoutTypography}/15, assets ${result.audit.score.assetQuality}/10, motion ${result.audit.score.motionInteractions}/10, function ${result.audit.score.functionalCompleteness}/15, responsive ${result.audit.score.responsiveness}/10, accessibility ${result.audit.score.accessibility}/10, performance ${result.audit.score.performance}/10)\n")
                append("Gate: ${if (result.audit.passed) "PASSED" else "FAILED"}")
                if (defects.isNotEmpty()) append(" · critical: ${defects.joinToString("; ")}")
                append('\n')
                append("Motion: ${composition.motionRecipes.joinToString { it.id }.ifBlank { "none" }}\n")
                append("Assets: ${composition.assets.size} licensed records, listed with attribution in ASSET_ATTRIBUTIONS.md\n")
                append("Content source: ${if (modelSpec == null) "engine defaults (no model specification was given)" else "model specification, status ${result.modelStatus.name.lowercase()}"}\n")
                if (result.repairLog.isNotEmpty()) append("Repairs: ${result.repairLog.joinToString("; ")}\n")
                append("The contact form validates in the browser and shows a status message; it does not post anywhere until a backend is connected.\n")
                append("Next: preview_start with name ${d.name} to view it, or project_export to download a ZIP.")
            }
            val artifacts = listOf(
                ToolArtifact(File(d, "index.html").path, "index.html", "text/html"),
                ToolArtifact(File(d, "QUALITY_REPORT.md").path, "QUALITY_REPORT.md", "text/markdown")
            )
            ToolResult.Ok(summary, artifacts)
        }
    }

    inner class WebsiteDesignFamilies : Tool {
        override val spec = ToolSpec(
            "website_design_families",
            "List the website design families the engine can build (typography, colour approach, layout rules, motion language, mobile behaviour) plus the asset and motion registry sizes. Use it to pick a direction before calling website_generate.",
            listOf(ToolParam("category", description = "Only show families that fit this website category.", enumValues = WebsiteCategory.entries.map { it.name.lowercase() })),
            Risk.READ,
            "server"
        )
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val registry = WebsiteDesignRegistry()
            val wanted = args.str("category")?.let { value ->
                WebsiteCategory.entries.firstOrNull { it.name.equals(value.trim().replace('-', '_').replace(' ', '_'), true) }
            }
            val families = if (wanted == null) registry.all() else registry.search(wanted)
            if (families.isEmpty()) return@guard ToolResult.Ok("No design family matches that category. Call again without a category to see all ${registry.count()}.")
            val lines = families.joinToString("\n") { family ->
                "- ${family.id}: ${family.name} · ${family.category.name.lowercase().replace('_', ' ')} · ${family.componentStyle} · motion: ${family.animationLanguage} · mobile: ${family.mobileBehavior}"
            }
            ToolResult.Ok("${families.size} of ${registry.count()} design families" + (wanted?.let { " for ${it.name.lowercase()}" } ?: "") + ":\n$lines")
        }
    }

    inner class WebsiteInspect : Tool {
        override val spec = ToolSpec(
            "website_inspect",
            "Run the static quality inspector over a project's index.html: doctype, language, viewport, title, duplicate ids, broken fragment and ARIA references, landmarks, heading structure, image alt text, form labels, placeholder links, console errors, reduced-motion support, responsive rules and form validation. Returns a markdown report.",
            listOf(ToolParam("name", required = true, description = "Project folder name."), ToolParam("file", description = "File to inspect inside the project. Defaults to index.html.")),
            Risk.READ,
            "server"
        )
        override suspend fun run(args: JsonObject, ctx: ToolContext) = guard {
            val d = dir(args, ctx)
            val fileName = args.str("file")?.takeIf { it.isNotBlank() } ?: "index.html"
            if (fileName.contains("..") || fileName.contains('/') || fileName.contains('\\')) {
                return@guard ToolResult.Error("Give a plain file name inside the project, for example index.html.")
            }
            val target = File(d, fileName)
            if (!target.isFile) return@guard ToolResult.Error("projects/${d.name}/$fileName does not exist. Generate the site first with website_generate.")
            val report = WebsiteStaticInspector().inspect(target.readText())
            ToolResult.Ok(report.toMarkdown())
        }
    }

    private fun splitList(raw: String?): List<String> =
        raw.orEmpty().split(',', ';', '|')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
}
