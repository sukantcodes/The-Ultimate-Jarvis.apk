package com.jarvis.assistant.creation.skills

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/**
 * Native Universal Skills Engine tools registered in ToolRuntime.
 * Allows any selected model to search curated 18-repo skill catalog, load non-overlapping playbooks,
 * install verified GitHub skills safely, inspect security/licenses, roll back, or remove skills.
 */
object UniversalSkillTools {

    fun all(engine: UniversalSkillEngine, appContext: android.content.Context? = null): List<Tool> = listOf(
        CatalogSearchTool(engine),
        OrchestrateSkillsTool(engine, appContext),
        InstallCorePackTool(engine),
        InstallDynamicSkillTool(engine),
        SkillRollbackTool(engine),
        SkillRemoveTool(engine),
        SkillAuditTool(engine)
    )

    private class CatalogSearchTool(private val engine: UniversalSkillEngine) : Tool {
        override val spec = ToolSpec(
            name = "creation_skill_catalog",
            description = "Search JARVIS's verified 18-repository Universal Skills catalog (3D Web, UI/UX Pro Max, Anthropic, Vercel, Impeccable, OOXML, ODF) and list currently installed creation skills with license and security status.",
            params = listOf(
                ToolParam("query", description = "Optional filter keyword (e.g. '3d', 'threejs', 'r3f', 'odt', 'pdf', 'impeccable')."),
                ToolParam("installed_only", type = "boolean", description = "Return only installed skills if true.")
            ),
            risk = Risk.READ,
            group = "creation_skills"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val query = args.get("query")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase().orEmpty()
            val installedOnly = args.get("installed_only")?.takeIf { !it.isJsonNull }?.asBoolean == true
            val installedMap = engine.listInstalled().associateBy { it.skillId }

            val out = buildString {
                if (!installedOnly) {
                    val matches = UniversalSkillCatalog.entries.filter { entry ->
                        query.isEmpty() ||
                            entry.name.lowercase().contains(query) ||
                            entry.description.lowercase().contains(query) ||
                            entry.repository.lowercase().contains(query) ||
                            entry.triggers.any { it.lowercase().contains(query) } ||
                            entry.supportedFormats.any { it.lowercase().contains(query) }
                    }
                    appendLine("Catalog matches (${matches.size} / ${UniversalSkillCatalog.entries.size}, catalog ${UniversalSkillCatalog.CATALOG_VERSION}):")
                    matches.forEach { e ->
                        val inst = installedMap[e.id]
                        val statusTag = when {
                            inst == null -> "not-installed (${e.deliveryMode.name.lowercase()})"
                            inst.quarantined -> "QUARANTINED"
                            else -> "installed commit=${inst.commitHash.take(8)} security=${inst.securityStatus}"
                        }
                        appendLine("- [${e.id}] ${e.name} | repo=${e.canonicalRepository}@${e.pinnedCommitSha.take(8)} | license=${e.licenseSpdx} (${e.licenseStatus}) | $statusTag")
                        if (e.overlapNote.isNotBlank()) appendLine("  selection-note: ${e.overlapNote}")
                    }
                } else {
                    val items = engine.listInstalled().filter {
                        query.isEmpty() || it.name.lowercase().contains(query) || it.skillId.lowercase().contains(query)
                    }
                    appendLine("Installed Universal Skills (${items.size}):")
                    items.forEach { s ->
                        appendLine("- [${s.skillId}] ${s.name} | mode=${s.deliveryMode} | security=${s.securityStatus} | license=${s.licenseSpdx} | location=${s.installLocation}")
                    }
                }
            }
            return ToolResult.Ok(out.trim())
        }
    }

    private class OrchestrateSkillsTool(
        private val engine: UniversalSkillEngine,
        private val appContext: android.content.Context?
    ) : Tool {
        override val spec = ToolSpec(
            name = "creation_skill_select",
            description = "Select and load the best non-overlapping creation skills (Bundled + Private-Core + Dynamic) for a specific user task without prompt bloat.",
            params = listOf(
                ToolParam("task", required = true, description = "Description of what is being built (e.g. '3D Three.js product viewer with GSAP scroll' or 'financial report XLSX + PDF')."),
                ToolParam("max_skills", type = "integer", description = "Maximum complementary skills to load (1-4, default 3).")
            ),
            risk = Risk.READ,
            group = "creation_skills"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val task = args.get("task")?.asString?.trim().orEmpty()
            if (task.isEmpty()) return ToolResult.Error("Provide 'task'.")
            val maxSkills = args.get("max_skills")?.takeIf { !it.isJsonNull }?.asInt?.coerceIn(1, 4) ?: 3
            val orchestrator = SkillOrchestrator(engine)
            val bundle = orchestrator.selectForRequest(task, maxSkills = maxSkills)
            val missing = orchestrator.recommendMissingCorePacks(task)
            val permMgr = appContext?.let { com.jarvis.assistant.skills.SkillPermissionManager.get(it) }

            val response = buildString {
                appendLine("Selected ${bundle.selectedSkills.size} complementary skill(s) (~${bundle.estimatedTokens} tokens):")
                bundle.selectedSkills.forEach { s ->
                    val scopesNote = permMgr?.getGrantedScopes(s.skillId, s.category)
                        ?.takeIf { it.isNotEmpty() }
                        ?.joinToString { it.label }
                        ?: "sandboxed (no extra external scopes)"
                    appendLine("- ${s.skillId} (${s.matchReason}, ${s.licenseSpdx}) | Scopes: $scopesNote")
                }
                if (bundle.skippedOverlaps.isNotEmpty()) {
                    appendLine("Deduplicated: ${bundle.skippedOverlaps.joinToString("; ")}")
                }
                if (missing.isNotEmpty()) {
                    appendLine("Optional downloadable core packs relevant to task: ${missing.joinToString { it.id }} (install via creation_skill_install_core)")
                }
                appendLine()
                append(bundle.isolatedPromptBlock)
            }
            return ToolResult.Ok(response)
        }
    }

    private class InstallCorePackTool(private val engine: UniversalSkillEngine) : Tool {
        override val spec = ToolSpec(
            name = "creation_skill_install_core",
            description = "Install or resume download of JARVIS's approved Private-Storage Core Skill Packs into app private storage (requires no root and respects verified MIT/Apache-2.0 licenses).",
            params = listOf(
                ToolParam("force_refresh", type = "boolean", description = "Force re-verify and refresh core packs.")
            ),
            risk = Risk.WRITE,
            group = "creation_skills"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val refresh = args.get("force_refresh")?.takeIf { !it.isJsonNull }?.asBoolean == true
            val progress = engine.ensureCorePrivateSkillsInstalled(forceRefresh = refresh)
            val base = "${progress.stage}: ${progress.completedCount}/${progress.totalCount} core skills ready. ${progress.message}"
            return if (progress.failedSkills.isEmpty()) {
                ToolResult.Ok(base)
            } else {
                ToolResult.Error("$base Failures: ${progress.failedSkills.entries.joinToString { "${it.key}=${it.value}" }}")
            }
        }
    }

    private class InstallDynamicSkillTool(private val engine: UniversalSkillEngine) : Tool {
        override val spec = ToolSpec(
            name = "creation_skill_install",
            description = "Inspect security & license and install a skill from the verified 18-repo catalog (by catalog_id) or a GitHub owner/repo URL into JARVIS private storage with rollback snapshot.",
            params = listOf(
                ToolParam("catalog_id", description = "Catalog ID such as 'gh:3d-website-architect' or 'gh:open-document-skills'."),
                ToolParam("repo", description = "GitHub owner/repo or URL if not using catalog_id."),
                ToolParam("paths", description = "Comma-separated relative paths (default SKILL.md) for custom GitHub repos."),
                ToolParam("branch", description = "Branch name for custom GitHub repos (default main)."),
                ToolParam("approve_unlicensed", type = "boolean", description = "Confirm explicit manual approval when a repo lacks an explicit SPDX license.")
            ),
            risk = Risk.WRITE,
            group = "creation_skills"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val catalogId = args.get("catalog_id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val repo = args.get("repo")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val approve = args.get("approve_unlicensed")?.takeIf { !it.isJsonNull }?.asBoolean == true

            val result = when {
                catalogId.isNotEmpty() -> engine.installCatalogEntry(catalogId, allowManualUnlicensed = approve)
                repo.isNotEmpty() -> {
                    val paths = args.get("paths")?.takeIf { !it.isJsonNull }?.asString
                        ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
                        ?.takeIf { it.isNotEmpty() } ?: listOf("SKILL.md")
                    val branch = args.get("branch")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty().ifEmpty { "main" }
                    engine.installFromGitHubUrlOrRepo(repo, skillPaths = paths, branch = branch, allowManualApproval = approve)
                }
                else -> return ToolResult.Error("Provide either 'catalog_id' or 'repo'.")
            }

            return result.fold(
                onSuccess = { rec ->
                    ToolResult.Ok("Installed [${rec.skillId}] (${rec.name}) commit=${rec.commitHash.take(12)} security=${rec.securityStatus} license=${rec.licenseSpdx} into ${rec.installLocation}")
                },
                onFailure = { err ->
                    ToolResult.Error(err.message ?: "Skill installation failed security/download check.")
                }
            )
        }
    }

    private class SkillRollbackTool(private val engine: UniversalSkillEngine) : Tool {
        override val spec = ToolSpec(
            name = "creation_skill_rollback",
            description = "Roll back an updated Universal Skill in private storage to its previous verified commit snapshot.",
            params = listOf(ToolParam("skill_id", required = true, description = "Skill ID to roll back.")),
            risk = Risk.WRITE,
            group = "creation_skills"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val id = args.get("skill_id")?.asString?.trim().orEmpty()
            if (id.isEmpty()) return ToolResult.Error("Provide 'skill_id'.")
            return engine.rollbackSkill(id).fold(
                onSuccess = { ToolResult.Ok("Rolled back $id to commit ${it.commitHash.take(12)}") },
                onFailure = { ToolResult.Error(it.message ?: "Rollback failed") }
            )
        }
    }

    private class SkillRemoveTool(private val engine: UniversalSkillEngine) : Tool {
        override val spec = ToolSpec(
            name = "creation_skill_remove",
            description = "Uninstall a downloaded private-storage or dynamic GitHub skill (bundled APK skills stay protected).",
            params = listOf(ToolParam("skill_id", required = true, description = "Skill ID to remove.")),
            risk = Risk.WRITE,
            group = "creation_skills"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val id = args.get("skill_id")?.asString?.trim().orEmpty()
            if (id.isEmpty()) return ToolResult.Error("Provide 'skill_id'.")
            return engine.removeSkill(id).fold(
                onSuccess = { ToolResult.Ok("Removed skill $id") },
                onFailure = { ToolResult.Error(it.message ?: "Remove failed") }
            )
        }
    }

    private class SkillAuditTool(private val engine: UniversalSkillEngine) : Tool {
        override val spec = ToolSpec(
            name = "creation_skill_verify",
            description = "Verify SHA-256 integrity, security status, license compliance, and update history of an installed creation skill.",
            params = listOf(ToolParam("skill_id", required = true, description = "Installed skill ID.")),
            risk = Risk.READ,
            group = "creation_skills"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val id = args.get("skill_id")?.asString?.trim().orEmpty()
            val skill = engine.listInstalled().firstOrNull { it.skillId == id }
                ?: return ToolResult.Error("Skill not installed: $id")
            val readable = engine.readSkillInstructions(id) != null
            val updatedSkill = engine.listInstalled().firstOrNull { it.skillId == id } ?: skill
            return ToolResult.Ok(
                "Skill: ${updatedSkill.skillId}\n" +
                    "Repository: ${updatedSkill.canonicalRepository} @ ${updatedSkill.commitHash}\n" +
                    "Mode: ${updatedSkill.deliveryMode}\n" +
                    "License: ${updatedSkill.licenseSpdx} (${updatedSkill.licenseStatus})\n" +
                    "Security: ${updatedSkill.securityStatus} quarantined=${updatedSkill.quarantined} intact=$readable\n" +
                    "Compatibility: ${updatedSkill.compatibilityStatus} (${updatedSkill.compatibilityNote})\n" +
                    "History entries: ${updatedSkill.updateHistory.size}"
            )
        }
    }
}
