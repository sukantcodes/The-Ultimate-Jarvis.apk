package com.jarvis.assistant.creation.web3d

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/**
 * Exposes browser/WebGL runtime validation, GLB/glTF 3D model inspection,
 * and pinned 3D engine stack specs directly to any ChatBox model.
 */
object CreationWeb3DTools {

    fun all(appContext: Context? = null, nodeAvailable: () -> Boolean = { false }): List<Tool> = listOf(
        ValidateBrowserTool(appContext, nodeAvailable),
        Inspect3DModelTool(),
        Web3DStackTool()
    )

    private class ValidateBrowserTool(
        private val appContext: Context?,
        private val nodeAvailable: () -> Boolean
    ) : Tool {
        override val spec = ToolSpec(
            name = "project_validate_browser",
            description = "Validate a website or 3D project over a real local HTTP server (and Android Chromium WebView when available): verifies HTTP 200 resources, WebGL init, GLB assets, console/shader errors, 375px/768px overflow, FPS telemetry, and captures a PNG preview screenshot.",
            params = listOf(
                ToolParam("name", required = true, description = "Project folder name inside workspace/projects/."),
                ToolParam("screenshot", type = "boolean", description = "Capture a PNG screenshot when browser WebView is active (default true).")
            ),
            risk = Risk.READ,
            category = "server"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val name = args.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (name.isEmpty()) return ToolResult.Error("Provide project name.")
            val shot = args.get("screenshot")?.takeIf { !it.isJsonNull }?.asBoolean != false
            val dir = try {
                ctx.workspace.project(name)
            } catch (e: Exception) {
                return ToolResult.Error(e.message ?: "Invalid project name")
            }
            if (!dir.isDirectory) return ToolResult.Error("Project does not exist: projects/$name")

            val report = WebPreviewValidator.validate(dir, appContext, nodeAvailable(), shot)
            val artifacts = listOfNotNull(
                report.screenshotFile?.takeIf { it.isFile && it.length() > 0 }?.let { f ->
                    ToolArtifact(f.absolutePath, f.name, "image/png")
                }
            )
            return if (report.ok) {
                ToolResult.Ok(report.format(), artifacts)
            } else {
                ToolResult.Error(report.format())
            }
        }
    }

    private class Inspect3DModelTool : Tool {
        override val spec = ToolSpec(
            name = "inspect_3d_model",
            description = "Inspect a binary .glb or .gltf 3D asset in the workspace to extract mesh count, vertices/triangles, materials, textures, animations, missing external URIs, and mobile WebGL optimization recommendations.",
            params = listOf(
                ToolParam("path", required = true, description = "Workspace-relative path to a .glb or .gltf file.")
            ),
            risk = Risk.READ,
            category = "server"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val path = args.get("path")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (path.isEmpty()) return ToolResult.Error("Provide path to a .glb or .gltf file.")
            val file = try {
                ctx.workspace.resolve(path)
            } catch (e: Exception) {
                return ToolResult.Error(e.message ?: "Invalid file path")
            }
            val report = GlbAssetInspector.inspect(file)
            return if (report.ok) ToolResult.Ok(report.format()) else ToolResult.Error(report.format())
        }
    }

    private class Web3DStackTool : Tool {
        override val spec = ToolSpec(
            name = "web3d_stack_specs",
            description = "Return verified pinned versions, SPDX licenses, caveats, and importmap/package.json templates for Three.js, React Three Fiber, Drei, Babylon.js, GSAP, Motion, Theatre.js, Lenis, Rapier, Postprocessing, p5, and model-viewer.",
            params = listOf(
                ToolParam("include_importmap", type = "boolean", description = "Include pinned Three.js importmap JSON.")
            ),
            risk = Risk.READ,
            category = "server"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val withMap = args.get("include_importmap")?.takeIf { !it.isJsonNull }?.asBoolean == true
            val out = buildString {
                appendLine("Verified 3D / Animation Stack Registry:")
                Web3DEngineRegistry.libraries.forEach { lib ->
                    append("- ${lib.npmPackage}@${lib.pinnedVersion} | license=${lib.licenseSpdx} (${lib.licenseStatus}) | ${lib.category}")
                    if (lib.licenseNotice.isNotBlank()) append(" | Note: ${lib.licenseNotice}")
                    appendLine()
                }
                if (withMap) {
                    appendLine("\nPinned ESM ImportMap (no bundler needed):")
                    appendLine(Web3DEngineRegistry.importMapJson(includeLenis = true, includeMotion = true, includeGsap = false))
                }
            }
            return ToolResult.Ok(out.trimEnd())
        }
    }
}
