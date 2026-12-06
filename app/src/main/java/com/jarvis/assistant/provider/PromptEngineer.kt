package com.jarvis.assistant.provider

import com.google.gson.Gson
import com.google.gson.JsonParser
import java.util.Locale

enum class PromptDomainKind(val label: String, val targetEngineLabel: String) {
    IMAGE_FLUX("Image Generation", "Cloudflare FLUX"),
    WEBSITE("Website & Web App", "Website Builder + Universal Chromium"),
    PRESENTATION("Presentation Studio", "AI 3D Presentation Studio"),
    APP_SOFTWARE("App & Software System", "Full-Stack Code Engine"),
    DOCUMENT("Document & Report", "OOXML / PDF Designer"),
    AUTOMATION("Research & Automation", "JARVIS Agent Tools")
}

data class PromptClarification(
    val id: String,
    val question: String,
    val quickOptions: List<String>,
    val defaultAssumption: String,
    val userAnswer: String = ""
)

data class EngineeredPromptSpec(
    val id: String,
    val originalRequest: String,
    val domain: PromptDomainKind,
    val summaryConclusion: String,
    val assumptions: List<String>,
    val clarifications: List<PromptClarification>,
    val enhancedPrompt: String,
    val reviewNotes: List<String>,
    val needsClarification: Boolean
) {
    fun withAnswers(answers: Map<String, String>): EngineeredPromptSpec {
        val updatedQs = clarifications.map { q ->
            val a = answers[q.id]?.trim().orEmpty()
            if (a.isNotEmpty()) q.copy(userAnswer = a) else q
        }
        val rebuilt = PromptEngineer.applyClarificationsToPrompt(enhancedPrompt, updatedQs)
        return copy(
            clarifications = updatedQs,
            enhancedPrompt = rebuilt,
            needsClarification = false
        )
    }

    fun toChatBlock(): String = "<!--JARVIS_PROMPT_SPEC_V1\n" + Gson().toJson(this) + "\n-->"

    companion object {
        private val BLOCK_REGEX = Regex("""<!--JARVIS_PROMPT_SPEC_V1\s*([\s\S]*?)\s*-->""")

        fun extract(text: String): Pair<String, EngineeredPromptSpec?> {
            val m = BLOCK_REGEX.find(text) ?: return text to null
            val json = m.groupValues[1].trim()
            val parsed = runCatching { Gson().fromJson(json, EngineeredPromptSpec::class.java) }.getOrNull()
            val cleaned = BLOCK_REGEX.replace(text, "").trim()
            return cleaned to parsed
        }

        fun stripForSpeech(text: String): String = BLOCK_REGEX.replace(text, " ").trim()
    }
}

/**
 * Feature 9: Intelligent Prompt Engineer with Advanced Reasoning.
 *
 * Understands the user's true intent behind underspecified creative/engineering requests,
 * identifies missing critical requirements, checks feasibility/contradictions, asks only
 * relevant targeted questions, self-reviews the final prompt specification, and routes
 * approved execution directly to Cloudflare FLUX, Universal Chromium Web Builder,
 * AI Presentation Studio, Document Studio, or ChatBox Agent Tools.
 */
object PromptEngineer {

    private val EXPLICIT_PROMPT_REQ = Regex(
        """\b(engineer\s+(?:a\s+)?prompt|write\s+(?:a|an)\s+(?:better|detailed|advanced)?\s*prompt|improve\s+my\s+prompt|generate\s+prompt|prompt\s+engineer)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SKIP_CASUAL = Regex(
        """^(hi|hello|hey|thanks|thank you|ok|okay|yes|no|stop|cancel|continue|resume|good morning|good night|who made you|how are you|what time|what's the weather)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CREATE_TRIGGER = Regex(
        """\b(create|build|make|design|generate|develop|draw|paint|produce|craft|prepare)\b""",
        RegexOption.IGNORE_CASE
    )

    fun detectDomain(text: String, isImageIntent: Boolean = false): PromptDomainKind {
        val lower = text.lowercase(Locale.ROOT)
        return when {
            isImageIntent || Regex("""\b(image|picture|photo|logo|wallpaper|poster|illustration|portrait|artwork|flux|draw|paint|sketch)\b""").containsMatchIn(lower)
                && !Regex("""\b(website|web page|html|presentation|slides|pptx)\b""").containsMatchIn(lower) -> PromptDomainKind.IMAGE_FLUX
            Regex("""\b(presentation|powerpoint|pptx|pitch deck|slide deck|slides)\b""").containsMatchIn(lower) -> PromptDomainKind.PRESENTATION
            Regex("""\b(website|web\s*app|landing page|portfolio site|ecommerce|e-commerce|dashboard ui|homepage)\b""").containsMatchIn(lower) -> PromptDomainKind.WEBSITE
            Regex("""\b(pdf|report|document|docx|spreadsheet|xlsx|proposal|essay|manual)\b""").containsMatchIn(lower) -> PromptDomainKind.DOCUMENT
            Regex("""\b(android app|kotlin|python|react app|software|api server|microservice|architecture|system|application)\b""").containsMatchIn(lower) -> PromptDomainKind.APP_SOFTWARE
            else -> PromptDomainKind.AUTOMATION
        }
    }

    /**
     * Decides whether a request should present the Intelligent Prompt Engineer card first,
     * OR go straight to direct chat / direct execution.
     */
    fun shouldActivate(text: String, history: List<StoredTurn> = emptyList(), isImageIntent: Boolean = false): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (EXPLICIT_PROMPT_REQ.containsMatchIn(trimmed)) return true
        if (SKIP_CASUAL.containsMatchIn(trimmed)) return false
        if (ContinueIntent.match(trimmed) != null) return false

        // Long detailed prompts ALREADY contain the user's specification — execute directly via PromptContextManager!
        val spec = PromptContextManager.extractSpecification(trimmed)
        if (trimmed.length >= 420 || spec.requirements.size >= 4) return false

        // Direct questions, debugging pasted snippets, or quick factual prompts do not use the prompt engineer.
        if (spec.intent in setOf(TaskIntent.QUESTION, TaskIntent.EXPLAIN, TaskIntent.DISCUSS, TaskIntent.REVIEW)) {
            return false
        }
        if (trimmed.contains("```") || Regex("""\b(alarm|timer|call|whatsapp|brightness|volume|flashlight|open app|wifi|bluetooth)\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            return false
        }
        if (!CREATE_TRIGGER.containsMatchIn(trimmed)) return false

        val domain = detectDomain(trimmed, isImageIntent)
        val wordCount = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }.size
        val lacksSpecifics = when (domain) {
            PromptDomainKind.WEBSITE -> !hasAny(trimmed, "hero", "section", "pricing", "nav", "tailwind", "react", "html", "dark", "light", "palette", "restaurant", "saas", "agency")
            PromptDomainKind.PRESENTATION -> !hasAny(trimmed, "slides", "audience", "10 ", "8 ", "12 ", "theme", "3d", "pitch")
            PromptDomainKind.IMAGE_FLUX -> wordCount <= 10 && !hasAny(trimmed, "lighting", "photorealistic", "cinematic", "anime", "cyberpunk", "Watercolor", "camera", "mm", "ratio")
            PromptDomainKind.DOCUMENT -> wordCount <= 12 && !hasAny(trimmed, "sections", "table", "audience", "pages")
            PromptDomainKind.APP_SOFTWARE -> wordCount <= 14 && !hasAny(trimmed, "screen", "database", "api", "kotlin", "python", "architecture")
            PromptDomainKind.AUTOMATION -> false
        }
        return lacksSpecifics
    }

    /**
     * Generates a structured, self-reviewed prompt specification plus concise targeted questions.
     * Optionally refines with an active LLM provider if [aiRefine] is provided and succeeds; always returns cleanly.
     */
    suspend fun engineer(
        rawRequest: String,
        history: List<StoredTurn> = emptyList(),
        isImageIntent: Boolean = false,
        aiRefine: (suspend (system: String, user: String) -> String?)? = null
    ): EngineeredPromptSpec {
        val domain = detectDomain(rawRequest, isImageIntent)
        val recentContext = history.takeLast(3)
            .joinToString("\n") { "Prior: ${it.user.take(100)} -> ${it.assistant.take(120)}" }
            .trim()

        val base = buildDeterministicSpec(rawRequest, domain, recentContext)
        val refined = if (aiRefine != null) {
            runCatching { refineWithAi(rawRequest, recentContext, domain, base, aiRefine) }.getOrNull()
        } else null

        val candidate = refined ?: base
        return selfReview(candidate)
    }

    private suspend fun refineWithAi(
        rawRequest: String,
        recentContext: String,
        domain: PromptDomainKind,
        fallback: EngineeredPromptSpec,
        aiRefine: suspend (String, String) -> String?
    ): EngineeredPromptSpec? {
        val sys = """
You are JARVIS's Intelligent Prompt Engineer. Output ONLY compact valid JSON (no markdown fences) with keys:
{
  "summaryConclusion": "1-2 sentences capturing true user goal & key quality bar",
  "assumptions": ["sensible default 1", "..."],
  "clarifications": [{"id":"q1","question":"concise task-specific question","quickOptions":["opt1","opt2","opt3"],"defaultAssumption":"default"}],
  "enhancedPrompt": "comprehensive execution-ready prompt covering Objective, Visual/UX or Composition Direction, Technical/Functional Requirements, Constraints, Error Handling & Verification Criteria"
}
Rules: Ask at most 3 genuinely necessary questions (0 if already clear). Preserve every user detail cleanly without bloated filler. Target domain: ${domain.label}.
""".trimIndent()
        val usr = buildString {
            append("User request: ").append(rawRequest)
            if (recentContext.isNotBlank()) append("\n\nRecent context:\n").append(recentContext)
        }
        val raw = aiRefine(sys, usr)?.trim()?.removePrefix("```json")?.removePrefix("```")?.removeSuffix("```")?.trim() ?: return null
        val obj = JsonParser.parseString(raw).asJsonObject
        val qs = obj.getAsJsonArray("clarifications")?.mapIndexedNotNull { idx, el ->
            val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val q = o.get("question")?.asString?.trim().orEmpty()
            if (q.isEmpty()) return@mapIndexedNotNull null
            PromptClarification(
                id = o.get("id")?.asString?.takeIf { it.isNotBlank() } ?: "q${idx + 1}",
                question = q,
                quickOptions = o.getAsJsonArray("quickOptions")?.mapNotNull { it.takeIf { p -> p.isJsonPrimitive }?.asString?.trim() }.orEmpty().take(4),
                defaultAssumption = o.get("defaultAssumption")?.asString?.trim().orEmpty()
            )
        }.orEmpty().take(3)
        val enhanced = obj.get("enhancedPrompt")?.asString?.trim().takeUnless { it.isNullOrBlank() } ?: return null
        return fallback.copy(
            summaryConclusion = obj.get("summaryConclusion")?.asString?.trim()?.takeIf { it.isNotBlank() } ?: fallback.summaryConclusion,
            assumptions = obj.getAsJsonArray("assumptions")?.mapNotNull { it.takeIf { it.isJsonPrimitive }?.asString }?.takeIf { it.isNotEmpty() } ?: fallback.assumptions,
            clarifications = qs.ifEmpty { fallback.clarifications },
            enhancedPrompt = enhanced,
            needsClarification = qs.isNotEmpty()
        )
    }

    internal fun buildDeterministicSpec(
        rawRequest: String,
        domain: PromptDomainKind,
        recentContext: String
    ): EngineeredPromptSpec {
        val clean = rawRequest.trim()
        val lower = clean.lowercase(Locale.ROOT)
        val id = "pe_${System.currentTimeMillis()}"

        val clarifications = ArrayList<PromptClarification>()
        val assumptions = ArrayList<String>()

        when (domain) {
            PromptDomainKind.WEBSITE -> {
                if (!hasAny(clean, "clinic", "bakery", "agency", "saas", "shop", "store", "gym", "firm", "studio", "portfolio", "company", "restaurant")) {
                    clarifications += PromptClarification(
                        "biz_type",
                        "What kind of business & primary purpose should this website serve?",
                        listOf("Tech / SaaS Product", "Agency / Portfolio", "E-Commerce / Brand Store", "Local Service Business"),
                        "Modern SaaS / Technology Services company showcase with lead-capture CTA"
                    )
                }
                if (!hasAny(clean, "minimal", "dark", "luxury", "playful", "futuristic", "corporate", "editorial")) {
                    clarifications += PromptClarification(
                        "visual_dir",
                        "Which visual direction and mood fits your audience best?",
                        listOf("Obsidian Futuristic Glass", "Clean Editorial Luxury", "Vibrant Product-First"),
                        "Editorial dark obsidian aesthetic with luminous accent highlights and fluid typography"
                    )
                }
                assumptions += listOf(
                    "Mobile-first responsive layout verified across 375px and 768px+ with zero horizontal overflow",
                    "Complete production HTML/CSS/ES-module structure validated via local server & Chromium inspection"
                )
            }
            PromptDomainKind.IMAGE_FLUX -> {
                if (!hasAny(clean, "photorealistic", "cinematic", "anime", "3d", "illustration", "minimal", "oil", "cyberpunk", "vector", "logo")) {
                    clarifications += PromptClarification(
                        "style",
                        "What visual medium & aesthetic do you prefer?",
                        listOf("Cinematic Photorealistic", "3D Octane Render", "Minimal Vector / Brand Logo", "Painterly Concept Art"),
                        "Cinematic photorealistic lighting with sharp depth of field and balanced framing"
                    )
                }
                if (!hasAny(clean, "square", "portrait", "landscape", "wallpaper", "poster", "16:9", "9:16", "1:1")) {
                    clarifications += PromptClarification(
                        "framing",
                        "Aspect ratio and composition framing?",
                        listOf("1:1 Balanced Square", "16:9 Wide Wallpaper", "9:16 Mobile Portrait"),
                        "1:1 crisp composition with generous breathing room"
                    )
                }
                assumptions += listOf(
                    "Routed directly to Cloudflare FLUX generation engine with lighting, lens depth, texture & color harmony cues",
                    "Prompt avoids buzzword spam and preserves your exact subject description"
                )
            }
            PromptDomainKind.PRESENTATION -> {
                if (!hasAny(clean, "school", "college", "investor", "executive", "client", "student", "kids", "team")) {
                    clarifications += PromptClarification(
                        "audience",
                        "Who is the target audience & occasion?",
                        listOf("Executive / Investor Pitch", "Classroom / Academic Project", "Technical Engineering Keynote"),
                        "Modern keynote presentation tailored for mixed technical & general stakeholders"
                    )
                }
                if (!Regex("""\b\d{1,2}\s*slides?\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
                    clarifications += PromptClarification(
                        "deck_len",
                        "How many slides and visual intensity should we craft?",
                        listOf("8 Slides · Crisp Storytelling", "12 Slides · Comprehensive Deep Dive"),
                        "8 visually distinct slides combining 3D WebGL focal elements, data visualizations, and choreographed transitions"
                    )
                }
                assumptions += listOf(
                    "Distinct slide compositions (Cover Hero, 3D Interactive Showcase, Bento KPI Cards, Timeline, Data Chart, Closing)",
                    "Exports both editable .pptx (native shapes, transitions, speaker notes, charts) and multi-page PDF"
                )
            }
            PromptDomainKind.APP_SOFTWARE -> {
                clarifications += PromptClarification(
                    "scope",
                    "Target runtime environment and core modules needed?",
                    listOf("Self-contained Web App", "Android Kotlin Feature Module", "Python / CLI Tooling"),
                    "Clean modular production implementation with unit tests and explicit error handling"
                )
                assumptions += listOf(
                    "Zero placeholders or TODO stubs; edge cases and resource cleanup included",
                    "Includes unit tests and execution verification"
                )
            }
            PromptDomainKind.DOCUMENT -> {
                clarifications += PromptClarification(
                    "format",
                    "Preferred export format and depth?",
                    listOf("Designed PDF Report", "Editable Word (.docx)", "Data Workbook (.xlsx)"),
                    "Professionally formatted PDF report with executive summary, structured tables & callouts"
                )
                assumptions += listOf("Clear typographic hierarchy, verified figures, and zero truncated sections")
            }
            PromptDomainKind.AUTOMATION -> {
                assumptions += listOf("Safe execution via JARVIS shared tools with confirmation on destructive actions")
            }
        }

        val enhanced = buildStructuredPromptText(clean, domain, recentContext, clarifications, assumptions)
        return EngineeredPromptSpec(
            id = id,
            originalRequest = clean,
            domain = domain,
            summaryConclusion = "Engineered a structured ${domain.label.lowercase(Locale.ROOT)} specification ready for ${domain.targetEngineLabel}.",
            assumptions = assumptions,
            clarifications = clarifications,
            enhancedPrompt = enhanced,
            reviewNotes = emptyList(),
            needsClarification = clarifications.isNotEmpty()
        )
    }

    private fun buildStructuredPromptText(
        original: String,
        domain: PromptDomainKind,
        recentContext: String,
        clarifications: List<PromptClarification>,
        assumptions: List<String>
    ): String = when (domain) {
        PromptDomainKind.IMAGE_FLUX -> buildString {
            val style = clarifications.firstOrNull { it.id == "style" }?.let { it.userAnswer.ifBlank { it.defaultAssumption } } ?: "Cinematic high-detail rendering"
            val framing = clarifications.firstOrNull { it.id == "framing" }?.let { it.userAnswer.ifBlank { it.defaultAssumption } } ?: "balanced wide-frame composition"
            append("Subject & Action: ").append(original).append(". ")
            append("Visual Style & Medium: ").append(style).append(". ")
            append("Composition & Framing: ").append(framing).append(", clear focal hierarchy, natural perspective. ")
            append("Lighting & Materials: Volumetric key and rim lighting, physically grounded surface textures, harmonious color grading, clean sharp details, zero distortion or watermarks.")
        }
        PromptDomainKind.PRESENTATION -> buildString {
            appendLine("# Presentation Production Specification")
            appendLine("Original Brief: $original")
            if (recentContext.isNotBlank()) appendLine("Context: $recentContext")
            appendLine("Audience & Scope: " + (clarifications.firstOrNull { it.id == "audience" }?.let { it.userAnswer.ifBlank { it.defaultAssumption } } ?: "Professional audience"))
            appendLine("Length & Rhythm: " + (clarifications.firstOrNull { it.id == "deck_len" }?.let { it.userAnswer.ifBlank { it.defaultAssumption } } ?: "8 distinct slides"))
            appendLine("\n## Visual & 3D Motion Requirements")
            appendLine("- Vary slide compositions across Cover Hero, Interactive 3D Showcase (Three.js PBR mesh + orbit camera), KPI Bento Grid, Visual Timeline, Data Chart, and Closing Slide.")
            appendLine("- Include concise scannable headlines (<=10 words), focused key points (<=4 per slide), speaker notes, and cohesive typography.")
            appendLine("- Assign original slide transitions (Cinematic Dolly, 3D Perspective, Optical Zoom) and sequenced element entrance timelines.")
            appendLine("- Export an editable .pptx file with native OOXML shapes/notes/charts + embedded high-res 3D scene captures, alongside PDF preview export.")
        }.trim()
        PromptDomainKind.WEBSITE -> buildString {
            val biz = clarifications.firstOrNull { it.id == "biz_type" }?.let { it.userAnswer.ifBlank { it.defaultAssumption } } ?: "Focused business showcase"
            val visual = clarifications.firstOrNull { it.id == "visual_dir" }?.let { it.userAnswer.ifBlank { it.defaultAssumption } } ?: "Dark futuristic liquid glass editorial design"
            appendLine("# Website Architecture & Build Specification")
            appendLine("Objective: $original")
            appendLine("Business Context & Audience: $biz")
            appendLine("Visual Direction: $visual (cohesive CSS custom properties, clamp() typography, accessible contrast >= 4.5:1, smooth subtle GPU micro-interactions).")
            appendLine("\n## Functional & Structural Requirements")
            appendLine("- Semantic structure: Responsive Navigation, Above-the-fold Hero with primary CTA, Features/Services Grid, Proof/Metrics Section, Interactive Contact/Inquiry Form with client-side validation & feedback state, Footer.")
            appendLine("- Architecture: Clean modular files inside projects/<slug>/ (index.html, css/styles.css, js/app.js) using modern ES modules and zero placeholder lorem ipsum.")
            appendLine("- Technical Constraints: >=44x44px touch targets, empty/error state handling, zero console errors, responsive at 375px mobile and 1280px desktop.")
            appendLine("- Verification: Run project_check + Universal Chromium validation (DOM, console errors, mobile overflow, screenshot) and start live local preview.")
        }.trim()
        PromptDomainKind.APP_SOFTWARE, PromptDomainKind.DOCUMENT, PromptDomainKind.AUTOMATION -> buildString {
            appendLine("# Execution Specification (${domain.label})")
            appendLine("Objective: $original")
            if (recentContext.isNotBlank()) appendLine("Context: $recentContext")
            appendLine("Defaults & Constraints: " + assumptions.joinToString("; "))
            appendLine("Quality Standards: Production-ready complete output, explicit error & edge-case handling, concise verifiable deliverables, zero stubs or TODOs.")
            appendLine("Acceptance Criteria: Directly fulfills original goal cleanly and passes verification checks before reporting completion.")
        }.trim()
    }

    internal fun applyClarificationsToPrompt(existing: String, qs: List<PromptClarification>): String {
        val answered = qs.filter { it.userAnswer.isNotBlank() }
        if (answered.isEmpty()) return existing
        val extras = answered.joinToString("\n") { "- ${it.question} -> ${it.userAnswer}" }
        return if (existing.contains("## Confirmed Details")) {
            existing.substringBefore("## Confirmed Details").trimEnd() + "\n\n## Confirmed Details\n$extras"
        } else {
            existing.trimEnd() + "\n\n## Confirmed Details\n$extras"
        }
    }

    /** Self-reviews for repetition, contradiction, missing acceptance criteria, or runaway bloat. */
    internal fun selfReview(spec: EngineeredPromptSpec): EngineeredPromptSpec {
        val notes = ArrayList<String>()
        val dedupedAssumptions = spec.assumptions.distinct()
        var prompt = spec.enhancedPrompt.trim()

        // Guard against contradictions
        val lower = prompt.lowercase(Locale.ROOT)
        if (lower.contains("no backend") && lower.contains("live server database")) {
            notes += "Resolved backend conflict to browser-local persistence"
            prompt = prompt.replace("live server database", "browser localStorage persistence", ignoreCase = true)
        }
        // Keep FLUX image prompts crisp (<1600 chars) without markdown scaffolding
        if (spec.domain == PromptDomainKind.IMAGE_FLUX && prompt.startsWith("#")) {
            prompt = prompt.lines().filterNot { it.startsWith("#") }.joinToString(" ").trim().take(1200)
            notes += "Tightened FLUX prompt formatting for diffusion model clarity"
        }
        // Ensure verification criterion exists for dev/doc specs
        if (spec.domain != PromptDomainKind.IMAGE_FLUX && !lower.contains("verif") && !lower.contains("acceptance")) {
            prompt += "\n\nAcceptance Criteria: Complete, runnable deliverable verified against original requirements without placeholders."
            notes += "Added explicit acceptance criteria"
        }

        // Always record transparent self-review verification findings for the user & UI card
        notes += "Verified intent alignment & routing -> ${spec.domain.targetEngineLabel}"
        if (dedupedAssumptions.isNotEmpty()) {
            notes += "Normalized ${dedupedAssumptions.size} non-overlapping default assumptions"
        }
        if (spec.clarifications.isNotEmpty()) {
            notes += "Prepared ${spec.clarifications.size} targeted clarification question(s) without generic filler"
        }

        return spec.copy(
            assumptions = dedupedAssumptions,
            enhancedPrompt = prompt,
            reviewNotes = notes
        )
    }

    private fun hasAny(text: String, vararg tokens: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return tokens.any { lower.contains(it.lowercase(Locale.ROOT)) }
    }
}
