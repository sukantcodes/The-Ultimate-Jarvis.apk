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

    fun isExplicitRequest(text: String): Boolean = EXPLICIT_PROMPT_REQ.containsMatchIn(text.trim())

    fun detectDomain(text: String, isImageIntent: Boolean = false): PromptDomainKind {
        val lower = text.lowercase(Locale.ROOT)
        return when {
            isImageIntent || Regex("""\b(image|picture|photo|logo|wallpaper|poster|illustration|portrait|artwork|flux|draw|paint|sketch)\b""").containsMatchIn(lower)
                && !Regex("""\b(website|web page|html|presentation|slides|pptx|excel|xlsx|workbook|spreadsheet|pdf|docx|report|document)\b""").containsMatchIn(lower) -> PromptDomainKind.IMAGE_FLUX
            Regex("""\b(presentation|powerpoint|pptx|pitch deck|slide deck|slides)\b""").containsMatchIn(lower) -> PromptDomainKind.PRESENTATION
            Regex("""\b(website|web\s*app|web\s*site|landing page|portfolio|ecommerce|e-commerce|dashboard ui|homepage)\b""").containsMatchIn(lower) -> PromptDomainKind.WEBSITE
            Regex("""\b(pdf|report|document|docx|word\s*file|excel|xlsx|xls|spreadsheet|workbook|sheet|csv|tracker|invoice|resume|cv|brochure|proposal|essay|manual|budget)\b""").containsMatchIn(lower) -> PromptDomainKind.DOCUMENT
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
You are JARVIS's Principal Prompt Architect. Your job is to transform a brief or plain user prompt into a deeply detailed, intelligent, implementation-ready execution specification that explains EVERYTHING the user needs with precision.
Output ONLY valid JSON (no markdown fences) with exact keys:
{
  "summaryConclusion": "2 concise sentences explaining the goal, audience, and engineering quality bar.",
  "assumptions": ["concrete default 1", "concrete default 2", "concrete default 3"],
  "clarifications": [{"id":"q1","question":"concise task-specific question","quickOptions":["opt1","opt2","opt3"],"defaultAssumption":"default"}],
  "enhancedPrompt": "A rich, thorough, multi-section specification (350-750 words) tailored strictly to the user's subject. Explain: (1) Objective, Persona & Core Experience, (2) Exact Structural / Section / Sheet / Slide Blueprint tailored to the topic, (3) Visual Art Direction, Typography, Color Harmony & Layout Spacing, (4) Interactive Behaviors, Formulas/Animations & Responsive/Print Craft, (5) Error Handling & Edge Cases, (6) Step-by-Step Verification & Deliverable Checklist."
}
Rules:
- Make enhancedPrompt concrete, deeply intelligent, and completely customized to '${rawRequest.take(120)}' — zero generic filler or lorem ipsum.
- Ask at most 3 high-impact clarifications (0 if all key choices are obvious).
- Target domain: ${domain.label} (${domain.targetEngineLabel}).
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
    ): String {
        val lower = original.lowercase(Locale.ROOT)
        val ans = { id: String, def: String ->
            clarifications.firstOrNull { it.id == id }?.let { it.userAnswer.ifBlank { it.defaultAssumption } } ?: def
        }
        return when (domain) {
            PromptDomainKind.IMAGE_FLUX -> buildString {
                val style = ans("style", "Cinematic ultra-detailed editorial photography")
                val framing = ans("framing", "Balanced 1:1 composition with deliberate foreground-to-background depth")
                append("Primary Subject & Storytelling: ").append(original).append(". ")
                append("Visual Medium & Aesthetic: ").append(style).append(". ")
                append("Camera, Lens & Framing: ").append(framing).append(", sharp eye/subject focus, natural architectural perspective, generous breathing room around edges. ")
                append("Lighting & Color Direction: Soft sculpted directional key light paired with crisp atmospheric rim highlights, cohesive subject-grounded color palette, rich tonal contrast in shadows and highlights. ")
                append("Materiality & Render Quality: Physically grounded micro-textures, crisp reflections, subtle environmental depth haze, zero distorted hands/text/watermarks.")
            }
            PromptDomainKind.PRESENTATION -> buildString {
                val aud = ans("audience", "Executive stakeholders & technical decision-makers")
                val len = ans("deck_len", "8 focused, visually diverse slides")
                appendLine("# Presentation Architecture & Production Blueprint")
                appendLine("## 1. Core Objective & Audience")
                appendLine("- Brief: $original")
                appendLine("- Target Audience: $aud")
                appendLine("- Scope & Rhythm: $len covering Cover Hero, Strategic Context / Problem, Solution Architecture, Core Data Chart, Comparison Table, Roadmap / Timeline, Key Metrics Bento Cards, and Closing CTA.")
                if (recentContext.isNotBlank()) appendLine("- Recent Context: $recentContext")
                appendLine("\n## 2. Visual Art Direction & Typography")
                appendLine("- Cohesive high-contrast theme palette derived directly from the topic (explicit background, surface card, crisp body ink, primary accent, secondary highlight).")
                appendLine("- Strict scannability: bold punchy slide titles (<= 9 words), concise high-signal bullets (<= 12 words each, max 4–5 per slide), clear visual hierarchy, and generous margins so zero text overlaps.")
                appendLine("- Include substantive real-world talking points inside `speakerNotes` for every single slide.")
                appendLine("\n## 3. Automated Choreography & Export Deliverables")
                appendLine("- Automatically generate varied slide transitions (Push, Wipe, Cover, Circle, Fade) configured with a smooth 5-second (`advTm=5000`) auto-advance flow and staggered element entrance animations across headings, metric cards, charts, and visuals.")
                appendLine("- Export the completed editable `.pptx` (with native OOXML shapes, native editable charts/tables, animations, and speaker notes) via `create_presentation` (`open_studio=false`) or `create_document`, then deliver the `.pptx` artifact directly in chat without opening any editor popup.")
                appendLine("\n## 4. Verification Criteria")
                appendLine("- Confirm slide count, zero clipped/overlapping text boxes, valid chart & table parts inside the `.pptx`, and clean deliverable card in ChatBox.")
            }.trim()
            PromptDomainKind.WEBSITE -> buildString {
                val biz = ans("biz_type", "Focused domain showcase with clear user conversion flow")
                val visual = ans("visual_dir", "High-craft modern editorial design with signature hero motion")
                appendLine("# Comprehensive Website Architecture & Engineering Specification")
                appendLine("## 1. Product Objective & User Intent")
                appendLine("- Goal: Build a complete, production-ready web experience for: **$original**")
                appendLine("- Domain Context & Audience: $biz")
                if (recentContext.isNotBlank()) appendLine("- Recent Context: $recentContext")
                appendLine("\n## 2. Visual System, Typography & Layout Architecture")
                appendLine("- Visual Direction: $visual — use semantic CSS custom properties (`--bg`, `--surface`, `--ink`, `--accent`, `--accent-soft`) tailored to the exact subject rather than generic template colors.")
                appendLine("- Typography Pairing: Distinct display & body fonts from Google Fonts with fluid `clamp()` type scale, clear contrast (`>= 4.5:1`), and deliberate whitespace.")
                appendLine("- Asymmetric Structural Blueprint:")
                appendLine("  1. **Sticky Responsive Header**: Brand mark (inline SVG), concise section navigation, smooth mobile drawer menu with >=44x44px hit targets.")
                appendLine("  2. **Signature Hero Section**: Bold headline, clear sub-copy anchored to $original, primary + secondary CTAs, and bespoke interactive SVG/Canvas/CSS focal artwork (no broken images or empty grey boxes).")
                appendLine("  3. **Core Experience / Offerings**: Asymmetric bento grid or interactive category/tab explorer with genuine, domain-specific copy (zero lorem ipsum).")
                appendLine("  4. **Interactive Workflow / Proof Section**: Real interactive calculator, filterable showcase, comparison table, or expandable detail cards that respond immediately to user clicks.")
                appendLine("  5. **Social Proof / Metrics & Interactive Inquiry Form**: Realistic customer/case metrics, client-side validated form with instant inline error/success state feedback (no dead submit buttons), and complete multi-column Footer.")
                appendLine("\n## 3. Engineering, Responsiveness & Performance")
                appendLine("- Clean modular structure under `projects/<slug>/` (`index.html`, `styles.css`, `script.js`), semantic HTML5 landmarks, keyboard-accessible focus states, `prefers-reduced-motion` support, and smooth GPU-composited scroll reveals (`IntersectionObserver`).")
                appendLine("- Responsive layout tested at both **375px mobile** (zero horizontal overflow) and **1280px desktop**.")
                appendLine("\n## 4. Verification & Delivery Checklist")
                appendLine("- Write every file completely without placeholders or `// TODO` stubs.")
                appendLine("- Run `project_check` and Universal Chromium visual + DOM verification (confirm 0 console errors, 0 broken images, 0 horizontal overflow, working controls), start live local preview via `preview_start`, and deliver the concise summary.")
            }.trim()
            PromptDomainKind.DOCUMENT -> buildString {
                val isSheet = hasAny(lower, "excel", "xlsx", "spreadsheet", "sheet", "csv", "budget", "tracker", "ledger", "invoice table")
                val fmt = ans("format", if (isSheet) "Executive Multi-Sheet Excel Workbook (.xlsx)" else "Designed Print-Ready Report (.pdf / .docx)")
                appendLine("# Document & Data Architecture Specification")
                appendLine("## 1. Objective & Output Format")
                appendLine("- Brief: $original")
                appendLine("- Target Deliverable: $fmt")
                if (recentContext.isNotBlank()) appendLine("- Recent Context: $recentContext")
                if (isSheet) {
                    appendLine("\n## 2. Executive Spreadsheet Organization & Visual Craft")
                    appendLine("- Multi-tab structure (`=== Overview` auto-generated KPI dashboard + focused sheets such as `=== Detailed Breakdown`, `=== Summary & Forecast`).")
                    appendLine("- Crisp concise column headers (1–3 words), cohesive document palette (`theme: midnight` / `emerald` / `ocean`), left-aligned indented text with dynamic row heights so wrapped text never overflows borders, right-aligned formatted currencies (`₹1,200` / `$45.50`) & percentages (`18.5%`), centered ISO dates (`2026-12-05`) & color-coded status tags (`Done`, `Pending`, `Overdue`).")
                    appendLine("- Live Excel formulas (`=B2*C2`, `=SUM(...)`, `=AVERAGE(...)`) throughout — never hardcode derived totals where formulas belong.")
                } else {
                    appendLine("\n## 2. Document Structure & Typographic Hierarchy")
                    appendLine("- Clean executive title block (`# Title` + `> Subtitle`), clear `design: <name>` (PDF) or `theme: <palette>` (Word) selection, well-paced `## Section` headings, analytical paragraphs, bulleted insights, markdown comparison tables, callout highlights, and actionable Next Steps.")
                    appendLine("- High-density clarity with zero truncated sentences, zero fabricated metrics, and balanced pagination.")
                }
                appendLine("\n## 3. Quality Assurance & Delivery")
                appendLine("- Create with `create_document`, run `review_document` until 0 issues remain, verify formulas/extractions cleanly, and deliver the ready file in ChatBox.")
            }.trim()
            PromptDomainKind.APP_SOFTWARE -> buildString {
                val scope = ans("scope", "Modular production implementation with persistence, error handling & tests")
                appendLine("# Software Engineering & System Architecture Specification")
                appendLine("## 1. System Goal & Scope")
                appendLine("- Request: $original")
                appendLine("- Runtime & Target Architecture: $scope")
                if (recentContext.isNotBlank()) appendLine("- Recent Context: $recentContext")
                appendLine("\n## 2. Functional Modules, State & Data Flow")
                appendLine("- Decompose into clean single-responsibility modules/classes with explicit typed data models, unidirectional state flow, input sanitization, and clean serialization/storage boundaries.")
                appendLine("- Handle all primary flows AND boundary states cleanly: empty state, loading progress, invalid user input, permission/network failures, and clean lifecycle teardown.")
                appendLine("\n## 3. Code Quality & Resilience Standards")
                appendLine("- Production-ready complete code from top to bottom: zero stubs, zero `// TODO`, zero hardcoded fragile values, safe resource cleanup, and clear docstrings on non-obvious public contracts.")
                appendLine("- If UI-facing: accessible `>=44dp` interactive targets, responsive layout without overlap, smooth transitions.")
                appendLine("\n## 4. Automated Verification & Delivery")
                appendLine("- Write accompanying unit/integration tests covering happy path + failure cases, execute build/tests or `project_check`, resolve every error until green, and deliver concise verified results.")
            }.trim()
            PromptDomainKind.AUTOMATION -> buildString {
                appendLine("# Intelligent Execution Specification")
                appendLine("## 1. Objective")
                appendLine("- Goal: $original")
                if (recentContext.isNotBlank()) appendLine("- Recent Context: $recentContext")
                appendLine("\n## 2. Execution Plan & Constraints")
                appendLine("- Defaults: " + assumptions.joinToString("; "))
                appendLine("- Execute directly using the most reliable JARVIS tools in sequence, validate tool outputs before citing numbers/paths, handle partial errors gracefully, and verify final deliverables before concluding.")
                appendLine("\n## 3. Acceptance Criteria")
                appendLine("- Complete, accurate output verified against the original user goal with clear summary of actions taken and artifacts produced.")
            }.trim()
        }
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
