package com.jarvis.assistant.creation.skills

import java.util.Locale

/**
 * Automatic capability-based skill orchestrator.
 *
 * For every request:
 * 1. Understands task domain and format requirements.
 * 2. Scores enabled, security-cleared skills across Bundled, Private-Core, and Dynamic tiers.
 * 3. Deduplicates overlapping packs using catalog complementary rules (never loading conflicting skills).
 * 4. Loads only the compact necessary playbooks inside the untrusted-data security boundary.
 */
class SkillOrchestrator(private val engine: UniversalSkillEngine) {

    data class TaskSignals(
        val needs3D: Boolean,
        val needsMotion: Boolean,
        val needsWebUi: Boolean,
        val needsOoxmlOrPdf: Boolean,
        val needsOdf: Boolean,
        val needsEngineering: Boolean,
        val needsSkillRouting: Boolean,
        val tokens: Set<String>
    )

    fun analyzeTask(prompt: String): TaskSignals {
        val lower = prompt.lowercase(Locale.ROOT)
        val tokens = Regex("[a-z0-9_+.-]{2,}").findAll(lower).map { it.value }.toSet()

        val needs3D = listOf(
            "3d", "three.js", "threejs", "webgl", "webgl2", "webgpu", "shader", "glsl",
            "glb", "gltf", "r3f", "react-three-fiber", "drei", "babylon", "model-viewer",
            "splat", "gaussian", "orbitcontrols", "postprocessing", "procedural mesh", "showroom",
            "product viewer", "product showcase"
        ).any { lower.contains(it) }

        val needsMotion = listOf(
            "gsap", "scrolltrigger", "lenis", "framer motion", "theatre.js", "scroll animation",
            "parallax", "cinematic", "morph", "animated", "animation", "micro-interaction", "interactive"
        ).any { lower.contains(it) }

        val needsWebUi = needs3D || listOf(
            "website", "webpage", "landing page", "portfolio", "web app", "dashboard", "html",
            "css", "react", "next.js", "nextjs", "frontend", "ui", "ux", "saas", "ecommerce", "e-commerce"
        ).any { lower.contains(it) }

        val needsOoxmlOrPdf = listOf(
            "pdf", "docx", "word doc", "xlsx", "excel", "spreadsheet", "pptx", "powerpoint",
            "presentation", "slide deck", "report", "invoice", "financial model", "resume", "cv"
        ).any { lower.contains(it) }

        val needsOdf = listOf(
            "odt", "ods", "odp", "odg", "opendocument", "open document", "libreoffice"
        ).any { lower.contains(it) }

        val needsEngineering = listOf(
            "code", "build", "debug", "fix", "refactor", "kotlin", "python", "typescript",
            "api", "cli", "algorithm", "software", "unit test", "program"
        ).any { lower.contains(it) }

        val needsSkillRouting = listOf(
            "skill", "skills", "github.com", "install skill", "update skill", "rollback"
        ).any { lower.contains(it) }

        return TaskSignals(
            needs3D = needs3D,
            needsMotion = needsMotion,
            needsWebUi = needsWebUi,
            needsOoxmlOrPdf = needsOoxmlOrPdf,
            needsOdf = needsOdf,
            needsEngineering = needsEngineering,
            needsSkillRouting = needsSkillRouting,
            tokens = tokens
        )
    }

    fun selectForRequest(
        prompt: String,
        maxSkills: Int = 3,
        maxTotalChars: Int = 8_500
    ): ResolvedSkillBundle {
        val signals = analyzeTask(prompt)
        val lower = prompt.lowercase(Locale.ROOT)
        val candidates = engine.listInstalled()
            .filter { it.enabled && !it.quarantined && it.securityStatus != SecurityStatus.BLOCKED }

        val scored = candidates.mapNotNull { skill ->
            var score = 0
            val reasons = mutableListOf<String>()

            if (signals.needs3D && skill.category in setOf(SkillCategory.THREE_D_WEB, SkillCategory.ASSET_PIPELINE)) {
                score += 60; reasons += "3D architecture"
            }
            if (signals.needsMotion && skill.category == SkillCategory.ANIMATION_MOTION) {
                score += 48; reasons += "motion choreography"
            }
            if (signals.needsWebUi && skill.category == SkillCategory.FRONTEND_DESIGN) {
                score += 44; reasons += "frontend UI/UX"
            }
            if (signals.needsOoxmlOrPdf && skill.category in setOf(SkillCategory.DOCUMENT_OOXML, SkillCategory.DOCUMENT_PDF)) {
                score += 60; reasons += "OOXML/PDF documents"
            }
            if (signals.needsOdf && skill.category == SkillCategory.DOCUMENT_ODF) {
                score += 62; reasons += "OpenDocument format"
            }
            if (signals.needsEngineering && skill.category == SkillCategory.SOFTWARE_ENGINEERING) {
                score += 36; reasons += "software engineering"
            }
            if (signals.needsSkillRouting && skill.category == SkillCategory.SKILL_ROUTING) {
                score += 50; reasons += "skill security & routing"
            }

            // Trigger keyword hits
            val triggerHits = skill.triggers.count { trig ->
                val t = trig.lowercase(Locale.ROOT)
                lower.contains(t) || t in signals.tokens
            }
            if (triggerHits > 0) {
                score += triggerHits * 10
                reasons += "$triggerHits trigger match"
            }

            // Catalog priority & non-overlapping boost
            val catalogEntry = UniversalSkillCatalog.findById(skill.skillId)
            if (catalogEntry != null) {
                score += (catalogEntry.priority / 8)
            } else if (skill.deliveryMode == SkillDeliveryMode.BUNDLED_APK) {
                score += 12
            }

            if (score <= 15) null else Triple(skill, score, reasons.distinct().joinToString(", "))
        }.sortedByDescending { it.second }

        val selected = mutableListOf<SelectedSkillContext>()
        val selectedGroups = mutableSetOf<String>()
        val excludedIds = mutableSetOf<String>()
        val skippedOverlaps = mutableListOf<String>()
        var charBudgetRemaining = maxTotalChars

        for ((skill, _, reason) in scored) {
            if (selected.size >= maxSkills || charBudgetRemaining < 600) break
            if (skill.skillId in excludedIds) {
                skippedOverlaps += "${skill.skillId} skipped (deduplicated against selected priority skill)"
                continue
            }
            val catalog = UniversalSkillCatalog.findById(skill.skillId)
            if (catalog != null && catalog.complementaryGroup in selectedGroups && skill.deliveryMode != SkillDeliveryMode.BUNDLED_APK) {
                skippedOverlaps += "${skill.skillId} skipped (complementary group '${catalog.complementaryGroup}' already active)"
                continue
            }

            val rawBody = engine.readSkillInstructions(skill.skillId) ?: continue
            val perSkillBudget = minOf(charBudgetRemaining, 3_600)
            val snippet = UniversalSkillSecurity.sanitizeUntrustedMarkdown(rawBody, perSkillBudget)
            if (snippet.isBlank()) continue

            selected += SelectedSkillContext(
                skillId = skill.skillId,
                name = skill.name,
                category = skill.category,
                deliveryMode = skill.deliveryMode,
                commitHash = skill.commitHash,
                licenseSpdx = skill.licenseSpdx,
                instructionsBody = snippet,
                matchReason = reason.ifBlank { "domain match" }
            )
            charBudgetRemaining -= snippet.length

            if (catalog != null) {
                selectedGroups += catalog.complementaryGroup
                excludedIds += catalog.overlapsWith
            }
        }

        val promptBlock = UniversalSkillSecurity.frameAsUntrustedPlaybooks(selected)
        return ResolvedSkillBundle(
            selectedSkills = selected,
            skippedOverlaps = skippedOverlaps,
            isolatedPromptBlock = promptBlock,
            estimatedTokens = promptBlock.length / 4
        )
    }

    fun recommendMissingCorePacks(prompt: String): List<SkillCatalogEntry> {
        val signals = analyzeTask(prompt)
        val installedIds = engine.listInstalled().map { it.skillId }.toSet()
        return UniversalSkillCatalog.entries.filter { entry ->
            entry.skillPaths.isNotEmpty() && entry.id !in installedIds && entry.autoCoreApproved && when (entry.category) {
                SkillCategory.THREE_D_WEB, SkillCategory.ASSET_PIPELINE -> signals.needs3D
                SkillCategory.ANIMATION_MOTION -> signals.needsMotion || signals.needs3D
                SkillCategory.FRONTEND_DESIGN -> signals.needsWebUi
                SkillCategory.DOCUMENT_OOXML, SkillCategory.DOCUMENT_PDF -> signals.needsOoxmlOrPdf
                SkillCategory.DOCUMENT_ODF -> signals.needsOdf
                else -> false
            }
        }
    }
}
