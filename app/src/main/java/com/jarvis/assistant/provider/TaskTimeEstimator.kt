package com.jarvis.assistant.provider

import java.util.Locale

data class TaskAnalysis(
    val domain: PromptDomainKind,
    val complexityLabel: String,
    val recommendedMinutes: Int,
    val rationale: String,
    val promptWasElaborated: Boolean = false
)

/**
 * Analyses a user request's scope, deliverables, and verification requirements before execution
 * so ChatBox Time Cards and Voice prompts highlight an accurate recommended time budget.
 */
object TaskTimeEstimator {
    val BUDGET_OPTIONS = listOf(5, 10, 15, 20, 30, 45, 60)

    fun analyze(
        request: String,
        mode: ChatWorkMode = ChatWorkMode.DEVELOP
    ): TaskAnalysis {
        val clean = request.trim()
        val lower = clean.lowercase(Locale.ROOT)
        val domain = PromptEngineer.detectDomain(clean, isImageIntent = false)
        val wordCount = clean.split(Regex("\\s+")).count { it.isNotBlank() }

        val multiArtifact = hasAny(
            lower,
            "multi-page", "multipage", "full-stack", "fullstack", "backend", "database",
            "auth", "login", "dashboard", "admin", "e-commerce", "ecommerce", "saas",
            "multiple sheets", "multiple files", "android app", "kotlin project", "api server",
            "complete platform", "portfolio and", "storefront", "3d", "webgl", "three.js"
        )
        val deepSpec = hasAny(
            lower,
            "detailed", "comprehensive", "enterprise", "complete", "production",
            "interactive", "charts", "animations", "analytics", "roadmap", "financial model"
        ) || wordCount >= 45

        val (complexityLabel, recommended, rationale) = when (domain) {
            PromptDomainKind.IMAGE_FLUX -> Triple(
                "Fast Visual Synthesis",
                5,
                "5 min recommended: Single-pass FLUX generation and local verification finish quickly."
            )
            PromptDomainKind.DOCUMENT -> when {
                hasAny(lower, "excel", "xlsx", "spreadsheet", "financial", "workbook", "budget", "tracker", "dashboard") && deepSpec -> Triple(
                    "Structured Workbook & Overview",
                    10,
                    "10 min recommended: Time to craft clean multi-sheet formulas, Overview charts, formatting, and review checks."
                )
                multiArtifact -> Triple(
                    "Multi-Section Document Suite",
                    15,
                    "15 min recommended: Extended multi-part layout, tables, and full OOXML review pass."
                )
                else -> Triple(
                    "Focused Print-Ready Document",
                    5,
                    "5 min recommended: Crisp structure, styling, formula/layout checks, and final review fit cleanly in 5 minutes."
                )
            }
            PromptDomainKind.PRESENTATION -> {
                val explicitSlides = Regex("""\b(\d{1,2})\s*slides?\b""").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 7
                when {
                    explicitSlides >= 12 || multiArtifact -> Triple(
                        "Executive Multi-Slide Deck",
                        15,
                        "15 min recommended: ${explicitSlides} slides with custom animations, native charts, tables, and speaker notes."
                    )
                    explicitSlides >= 8 || deepSpec -> Triple(
                        "Animated Presentation Deck",
                        10,
                        "10 min recommended: Tailored layouts, entrance animations, 5s slide transitions, and visuals."
                    )
                    else -> Triple(
                        "Focused Presentation Deck",
                        5,
                        "5 min recommended: Clean animated deck with automatic 5-second transitions and notes."
                    )
                }
            }
            PromptDomainKind.WEBSITE -> when {
                hasAny(lower, "full-stack", "backend", "database", "auth", "ecommerce", "e-commerce", "3d", "three.js") -> Triple(
                    "Full Interactive Web App",
                    20,
                    "20 min recommended: Multi-module layout, interactive state/3D visuals, responsive checks, and Chromium preview."
                )
                multiArtifact || deepSpec -> Triple(
                    "Rich Multi-Section Website",
                    15,
                    "15 min recommended: Bespoke layout sections, responsive styling, JS interactivity, and Chromium verification."
                )
                else -> Triple(
                    "Focused Responsive Website",
                    10,
                    "10 min recommended: Complete HTML/CSS/JS build with mobile polish and live preview startup."
                )
            }
            PromptDomainKind.APP_SOFTWARE -> when {
                multiArtifact || wordCount >= 70 -> Triple(
                    "Full-Stack System Architecture",
                    30,
                    "30 min recommended: Multi-module implementation, edge-case hardening, unit tests, and verification."
                )
                deepSpec || mode == ChatWorkMode.DEVELOP -> Triple(
                    "Complete Software Module",
                    15,
                    "15 min recommended: Structured modules, error handling, tests, and execution validation."
                )
                else -> Triple(
                    "Focused Utility Script",
                    5,
                    "5 min recommended: Single-purpose tool or script with validation in 5 minutes."
                )
            }
            PromptDomainKind.AUTOMATION -> when {
                deepSpec -> Triple(
                    "Multi-Step Automation",
                    10,
                    "10 min recommended: Sequential execution, validation, and clean result summary."
                )
                else -> Triple(
                    "Focused Task",
                    5,
                    "5 min recommended: Direct tool execution and verification within 5 minutes."
                )
            }
        }

        val clamped = BUDGET_OPTIONS.minByOrNull { kotlin.math.abs(it - recommended) } ?: 10
        return TaskAnalysis(
            domain = domain,
            complexityLabel = complexityLabel,
            recommendedMinutes = clamped,
            rationale = rationale
        )
    }

    fun spokenRecommendation(request: String): String {
        val a = analyze(request)
        val label = if (a.recommendedMinutes == 60) "1 hour" else "${a.recommendedMinutes} minutes"
        return "I analyzed your request (${a.complexityLabel}). I recommend $label — ${a.rationale} Which time card should I select?"
    }

    private fun hasAny(lower: String, vararg tokens: String): Boolean = tokens.any { lower.contains(it) }
}
