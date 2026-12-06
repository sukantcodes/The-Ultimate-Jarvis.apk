package com.jarvis.assistant.presentation

import android.content.Context
import com.google.gson.JsonParser
import java.io.File
import java.util.Locale
import java.util.UUID

enum class DeckArchetype {
    STARTUP_PITCH,
    SCIENCE_TECHNICAL,
    FINANCIAL_REVIEW,
    PRODUCT_LAUNCH,
    EDUCATIONAL_INFOGRAPHIC
}

/**
 * Intelligent Presentation Planner supporting AI-assisted JSON planning + deterministic high-craft
 * multi-slide synthesis across all 5 flagship archetypes (Pitch, Technical/Science, Finance,
 * Product Keynote, Educational Infographic & Timeline), plus persistent draft storage & Undo/Redo stack.
 */
class PresentationAiEngine(private val draftsDir: File) {

    init {
        draftsDir.mkdirs()
    }

    fun saveDraft(deck: PresentationDeck): File {
        val file = File(draftsDir, "${deck.id}.jarvis-deck.json")
        file.writeText(deck.copy(updatedAtMs = System.currentTimeMillis()).toJson())
        return file
    }

    fun loadDraft(deckId: String): PresentationDeck? {
        val file = File(draftsDir, "$deckId.jarvis-deck.json")
        if (!file.isFile) return null
        return PresentationDeck.fromJson(file.readText())
    }

    fun listDrafts(): List<PresentationDeck> = draftsDir.listFiles { f -> f.isFile && f.name.endsWith(".jarvis-deck.json") }
        .orEmpty()
        .sortedByDescending { it.lastModified() }
        .mapNotNull { runCatching { PresentationDeck.fromJson(it.readText()) }.getOrNull() }

    suspend fun generateDeck(
        topic: String,
        slideCount: Int = 7,
        audience: String = "Decision Makers",
        preset: DeckPreset? = null,
        aiComplete: (suspend (system: String, user: String) -> String?)? = null
    ): PresentationDeck {
        val cleanTopic = topic.trim().ifBlank { "Next-Generation JARVIS Platform" }
        val targetSlides = slideCount.coerceIn(4, 14)
        val archetype = detectArchetype(cleanTopic)
        val chosenPreset = preset ?: defaultPresetFor(archetype)

        val aiDeck = if (aiComplete != null) {
            runCatching { planWithAi(cleanTopic, targetSlides, audience, chosenPreset, aiComplete) }.getOrNull()
        } else null

        val deck = aiDeck ?: buildDeterministicDeck(cleanTopic, targetSlides, audience, archetype, chosenPreset)
        saveDraft(deck)
        return deck
    }

    private suspend fun planWithAi(
        topic: String,
        slideCount: Int,
        audience: String,
        preset: DeckPreset,
        aiComplete: suspend (String, String) -> String?
    ): PresentationDeck? {
        val sys = """
You are JARVIS Presentation Studio Architect. Respond with ONLY valid compact JSON matching this exact structure (no markdown fences):
{
  "title": "Deck Main Title",
  "tone": "Tone phrase",
  "slides": [
    {
      "title": "Slide title",
      "subtitle": "Concise subtitle",
      "layout": "HERO_3D|SPLIT_INSIGHT|METRIC_GRID|TIMELINE_ROADMAP|DATA_CHART|COMPARISON_TABLE|CLOSING_CTA",
      "threeDModel": "NONE|GLASS_PRISM|ORBITAL_ATOM|DATA_HELIX|TERRAIN_WAVE|ARCHITECTURAL_CUBE|AI_NEURAL_SPHERE",
      "transition": "PORTAL_MORPH|FOLD_UNFOLD|GLASS_SHATTER_SWEEP|DEPTH_ORBIT|LIQUID_IRIS|KINETIC_WIPE|PARALLAX_GLIDE|STAGGER_CASCADE|WARP_DISSOLVE|ORIGAMI_PEEL|VORTEX_FLIP",
      "bullets": ["Point 1", "Point 2", "Point 3"],
      "chart": {"title":"Chart Title","kind":"BAR|LINE|DONUT","categories":["Q1","Q2","Q3","Q4"],"values":[24,48,72,96]},
      "table": {"headers":["Dimension","Baseline","Next-Gen"],"rows":[["Speed","1.2x","4.8x"],["Accuracy","88%","99.2%"]]},
      "speakerNotes": "Detailed presenter speaking notes for this slide."
    }
  ]
}
Target $slideCount slides tailored to audience: $audience. Include real 3D visuals on hero/concept slides, at least one data chart, one comparison table, and speaker notes on every slide.
""".trimIndent()
        val raw = aiComplete(sys, "Create an executive presentation about: $topic")?.trim()
            ?.removePrefix("```json")?.removePrefix("```")?.removeSuffix("```")?.trim() ?: return null
        val root = JsonParser.parseString(raw).asJsonObject
        val arr = root.getAsJsonArray("slides") ?: return null
        if (arr.size() < 3) return null

        val slides = arr.mapIndexed { idx, el ->
            val o = el.asJsonObject
            val sTitle = o.get("title")?.asString?.trim().orEmpty().ifBlank { "Slide ${idx + 1}" }
            val sSub = o.get("subtitle")?.asString?.trim().orEmpty()
            val layout = runCatching { SlideLayoutKind.valueOf(o.get("layout")?.asString ?: "SPLIT_INSIGHT") }
                .getOrDefault(SlideLayoutKind.SPLIT_INSIGHT)
            val model = runCatching { ThreeDModelType.valueOf(o.get("threeDModel")?.asString ?: "NONE") }
                .getOrDefault(if (idx == 0) ThreeDModelType.GLASS_PRISM else ThreeDModelType.NONE)
            val trans = runCatching { SlideTransition.valueOf(o.get("transition")?.asString ?: "DEPTH_ORBIT") }
                .getOrDefault(SlideTransition.entries[(idx % (SlideTransition.entries.size - 1)) + 1])
            val bullets = o.getAsJsonArray("bullets")?.mapNotNull { b -> b.takeIf { it.isJsonPrimitive }?.asString }?.take(6).orEmpty()
            val notes = o.get("speakerNotes")?.asString?.trim().orEmpty().ifBlank { "Present key insights for $sTitle." }

            val elements = ArrayList<SlideElement>()
            elements += SlideElement(
                id = "el_${idx}_h",
                kind = SlideElementKind.HEADING,
                xPct = 6f, yPct = 8f, wPct = 86f, hPct = 14f,
                title = sTitle,
                text = sTitle,
                animation = AnimationSpec(ElementAnimationType.FADE_RISE, delayMs = 80, durationMs = 520, order = 1)
            )
            if (sSub.isNotBlank()) {
                elements += SlideElement(
                    id = "el_${idx}_s",
                    kind = SlideElementKind.SUBTITLE,
                    xPct = 6f, yPct = 21f, wPct = 76f, hPct = 10f,
                    text = sSub,
                    animation = AnimationSpec(ElementAnimationType.KINETIC_SLIDE, delayMs = 180, durationMs = 480, order = 2)
                )
            }
            if (model != ThreeDModelType.NONE) {
                elements += SlideElement(
                    id = "el_${idx}_3d",
                    kind = SlideElementKind.THREE_D_SCENE,
                    xPct = 58f, yPct = 26f, wPct = 36f, hPct = 58f,
                    title = model.label,
                    threeDType = model,
                    animation = AnimationSpec(ElementAnimationType.ORBIT_PULSE, delayMs = 240, durationMs = 700, order = 3)
                )
            }
            val cObj = o.getAsJsonObject("chart")
            val tObj = o.getAsJsonObject("table")
            if (cObj != null) {
                val cats = cObj.getAsJsonArray("categories")?.mapNotNull { it.asString }.orEmpty()
                val vals = cObj.getAsJsonArray("values")?.mapNotNull { runCatching { it.asDouble }.getOrNull() }.orEmpty()
                if (cats.isNotEmpty() && vals.isNotEmpty()) {
                    val ck = runCatching { ChartKind.valueOf(cObj.get("kind")?.asString ?: "BAR") }.getOrDefault(ChartKind.BAR)
                    elements += SlideElement(
                        id = "el_${idx}_chart",
                        kind = SlideElementKind.CHART,
                        xPct = 6f, yPct = 34f, wPct = if (model == ThreeDModelType.NONE) 86f else 50f, hPct = 54f,
                        title = cObj.get("title")?.asString ?: sTitle,
                        chart = SlideChartSpec(
                            title = cObj.get("title")?.asString ?: sTitle,
                            kind = ck,
                            categories = cats,
                            series = listOf(ChartSeriesSpec("Metric", vals))
                        ),
                        animation = AnimationSpec(ElementAnimationType.SCALE_SNAP, delayMs = 260, durationMs = 640, order = 4)
                    )
                }
            }
            if (tObj != null) {
                val hdrs = tObj.getAsJsonArray("headers")?.mapNotNull { it.asString }.orEmpty()
                val rows = tObj.getAsJsonArray("rows")?.map { r -> r.asJsonArray.map { it.asString } }.orEmpty()
                if (hdrs.isNotEmpty() && rows.isNotEmpty()) {
                    elements += SlideElement(
                        id = "el_${idx}_tbl",
                        kind = SlideElementKind.TABLE,
                        xPct = 6f, yPct = 34f, wPct = 86f, hPct = 54f,
                        table = SlideTableSpec(hdrs, rows),
                        animation = AnimationSpec(ElementAnimationType.STAGGER_REVEAL, delayMs = 280, durationMs = 600, order = 4)
                    )
                }
            }
            if (bullets.isNotEmpty()) {
                elements += SlideElement(
                    id = "el_${idx}_b",
                    kind = SlideElementKind.BULLETS,
                    xPct = 6f, yPct = if (cObj != null || tObj != null) 78f else 35f,
                    wPct = if (model != ThreeDModelType.NONE) 50f else 86f, hPct = 48f,
                    bullets = bullets,
                    animation = AnimationSpec(ElementAnimationType.STAGGER_REVEAL, delayMs = 300, durationMs = 580, order = 5)
                )
            }
            SlideSpec("slide_${idx + 1}", sTitle, sSub, layout, model, trans, elements, notes)
        }

        return PresentationDeck(
            id = "deck_${UUID.randomUUID().toString().take(8)}",
            title = root.get("title")?.asString?.takeIf { it.isNotBlank() } ?: topic,
            topic = topic,
            audience = audience,
            tone = root.get("tone")?.asString ?: "Executive & Visual",
            preset = preset,
            slides = slides
        )
    }

    internal fun buildDeterministicDeck(
        topic: String,
        slideCount: Int,
        audience: String,
        archetype: DeckArchetype,
        preset: DeckPreset
    ): PresentationDeck {
        val id = "deck_${UUID.randomUUID().toString().take(8)}"
        val shortTopic = topic.take(64)

        val templates: List<SlideSpec> = when (archetype) {
            DeckArchetype.STARTUP_PITCH -> listOf(
                heroSlide("slide_1", shortTopic, "Category-Defining Vision & 3D Architecture · $audience", ThreeDModelType.GLASS_PRISM, SlideTransition.PORTAL_MORPH, "Open with a bold hook highlighting why $shortTopic solves an urgent market bottleneck."),
                splitSlide("slide_2", "The Friction & Market Opportunity", "Why legacy workflows break at scale", listOf("Manual operational drag cuts team velocity by 42%", "Fragmented toolchains create blind spots across data silos", "Customers demand real-time autonomy and zero-friction UX"), ThreeDModelType.ORBITAL_ATOM, SlideTransition.DEPTH_ORBIT, "Frame customer pain quantitatively before revealing the solution."),
                chartSlide("slide_3", "Addressable Growth & Revenue Trajectory", "Projected ARR & adoption curves ($shortTopic)", SlideChartSpec("Projected Scale (\$ Millions)", ChartKind.BAR, listOf("Yr 1", "Yr 2", "Yr 3", "Yr 4"), listOf(ChartSeriesSpec("ARR (\$M)", listOf(1.8, 6.4, 18.5, 44.0)))), SlideTransition.GLASS_SHATTER_SWEEP, "Walk investors through conservative unit economics and expansion levers."),
                metricsSlide("slide_4", "Validated Traction & Unit Economics", "Early performance metrics", listOf("99.4%" to "Retention Rate", "3.9x" to "LTV : CAC", "48ms" to "Median Latency"), SlideTransition.LIQUID_IRIS, "Highlight customer love and compounding capital efficiency."),
                tableSlide("slide_5", "Competitive Differentiation Matrix", "Why $shortTopic wins cleanly", SlideTableSpec(listOf("Capability", shortTopic.take(18), "Legacy Incumbent"), listOf(listOf("3D Interactive Workflows", "Native Real-Time", "Static Uploads"), listOf("AI Reasoning Depth", "Context-Anchored", "Template Scripts"), listOf("Time to Deploy", "< 5 Minutes", "6 Weeks"))), SlideTransition.STAGGER_CASCADE, "Reinforce sustainable moat around native integration."),
                timelineSlide("slide_6", "12-Month Execution Roadmap", "From Beta to Global Scale", listOf("Q1: Enterprise Design Partners & Core Telemetry", "Q2: Autonomous Workflow Store & Ecosystem API", "Q3: Multi-Region Cloud Edge & SOC-2 Type II", "Q4: 100k Active Organizations Milestone"), SlideTransition.PARALLAX_GLIDE, "Connect funding allocation directly to concrete milestones."),
                closingSlide("slide_7", "Partner With Us", "Building the next frontier of $shortTopic", ThreeDModelType.AI_NEURAL_SPHERE, SlideTransition.WARP_DISSOLVE, "Invite final questions and propose concrete next follow-up steps.")
            )
            DeckArchetype.SCIENCE_TECHNICAL -> listOf(
                heroSlide("slide_1", shortTopic, "Technical Seminar & Structural Visualization", ThreeDModelType.DATA_HELIX, SlideTransition.PORTAL_MORPH, "Introduce core thesis, scientific context, and scope of inquiry."),
                splitSlide("slide_2", "Foundational Principles & Mechanism", "Physical & computational foundations", listOf("Governing variables operate across multi-scale boundary conditions", "Non-linear coupling drives emergent efficiency gains", "Empirical telemetry validates theoretical predictions"), ThreeDModelType.ORBITAL_ATOM, SlideTransition.DEPTH_ORBIT, "Explain the primary model intuitively using the 3D spatial orbital schematic."),
                chartSlide("slide_3", "Experimental Response & Yield Curve", "Observed measurements across test sweeps", SlideChartSpec("Observed Efficiency (%)", ChartKind.LINE, listOf("Trial 1", "Trial 2", "Trial 3", "Trial 4", "Trial 5"), listOf(ChartSeriesSpec("Efficiency", listOf(58.0, 71.5, 83.0, 91.2, 95.8)))), SlideTransition.KINETIC_WIPE, "Point out inflection points between Trial 2 and Trial 4."),
                tableSlide("slide_4", "Comparative Parameter Benchmark", "Baseline vs Optimized Configuration", SlideTableSpec(listOf("Parameter", "Standard Method", "Proposed System"), listOf(listOf("Throughput", "120 ops/s", "540 ops/s"), listOf("Error Variance", "± 4.8%", "± 0.4%"), listOf("Energy Budget", "68 W", "29 W"))), SlideTransition.ORIGAMI_PEEL, "Detail methodology used to isolate experimental variance."),
                splitSlide("slide_5", "System Architecture & Reproducibility", "Open instrumentation & edge resilience", listOf("Deterministic verification pipeline catches drift early", "Hardware-accelerated rendering preserves real-time diagnostics", "Modular checkpoints allow independent lab validation"), ThreeDModelType.TERRAIN_WAVE, SlideTransition.FOLD_UNFOLD, "Discuss reproducibility protocols and dataset controls."),
                closingSlide("slide_6", "Conclusions & Future Research", "Open questions & live discussion on $shortTopic", ThreeDModelType.AI_NEURAL_SPHERE, SlideTransition.VORTEX_FLIP, "Summarize takeaway theorems and open floor for peer questions.")
            )
            DeckArchetype.FINANCIAL_REVIEW -> listOf(
                heroSlide("slide_1", shortTopic, "Quarterly Performance & Margin Analysis · $audience", ThreeDModelType.ARCHITECTURAL_CUBE, SlideTransition.GLASS_SHATTER_SWEEP, "Set concise executive tone framing revenue acceleration and discipline."),
                metricsSlide("slide_2", "Headline Financial Snapshot", "Consolidated fiscal performance", listOf("$42.8M" to "+31% YoY Revenue", "74.2%" to "+340 bps Gross Margin", "$11.4M" to "Free Cash Flow"), SlideTransition.DEPTH_ORBIT, "Anchor leadership on topline growth paired with expanding operating leverage."),
                chartSlide("slide_3", "Quarterly Revenue vs Operating Margin", "Four-quarter trajectory", SlideChartSpec("Revenue (\$M) by Quarter", ChartKind.BAR, listOf("Q1", "Q2", "Q3", "Q4"), listOf(ChartSeriesSpec("Revenue (\$M)", listOf(8.4, 9.8, 11.6, 13.0)))), SlideTransition.KINETIC_WIPE, "Emphasize accelerating net-new Enterprise contribution in Q3-Q4."),
                tableSlide("slide_4", "Segment & Cost Structure Breakdown", "Audited allocation vs plan", SlideTableSpec(listOf("Division", "Actual", "YoY Delta"), listOf(listOf("Enterprise Cloud", "$26.2M", "+38%"), listOf("Platform Licensing", "$11.4M", "+24%"), listOf("R&D Investment", "$6.8M", "Optimal"))), SlideTransition.STAGGER_CASCADE, "Address R&D ROI and compute efficiency optimizations."),
                timelineSlide("slide_5", "Next Quarter Priorities", "Capital allocation & strategic targets", listOf("Month 1: Lock top-10 Fortune renewals ahead of schedule", "Month 2: Expand EMEA self-serve funnel with lower CAC", "Month 3: Launch automated billing tier & audit readiness"), SlideTransition.PARALLAX_GLIDE, "Clarify accountability owners for Q1 targets."),
                closingSlide("slide_6", "Executive Outlook", "Sustained compounding growth for $shortTopic", ThreeDModelType.GLASS_PRISM, SlideTransition.WARP_DISSOLVE, "Confirm guidance band and invite board questions.")
            )
            DeckArchetype.PRODUCT_LAUNCH -> listOf(
                heroSlide("slide_1", shortTopic, "Introducing the Next-Generation Flagship", ThreeDModelType.GLASS_PRISM, SlideTransition.PORTAL_MORPH, "Reveal flagship vision with dramatic 3D product stage."),
                splitSlide("slide_2", "Crafted Without Compromise", "Core engineering breakthroughs", listOf("Precision liquid-glass ergonomics running smoothly at 120Hz", "Unified edge + cloud intelligence with zero wasted taps", "Adaptive power & thermal governance under peak workloads"), ThreeDModelType.ARCHITECTURAL_CUBE, SlideTransition.DEPTH_ORBIT, "Highlight tactile responsiveness and design craftsmanship."),
                chartSlide("slide_3", "Real-World Benchmark Leap", "Measured speed & efficiency gain", SlideChartSpec("Performance Index (Higher = Better)", ChartKind.BAR, listOf("Gen 1", "Gen 2", "Legacy", "Flagship"), listOf(ChartSeriesSpec("Score", listOf(100.0, 148.0, 165.0, 295.0)))), SlideTransition.GLASS_SHATTER_SWEEP, "Showcase real benchmark gains over previous generation."),
                metricsSlide("slide_4", "Flagship Hardware Specs", "Engineered to perform everywhere", listOf("120 Hz" to "Pro Motion Glass", "2.4x" to "Neural Throughput", "28 hrs" to "Adaptive Endurance"), SlideTransition.LIQUID_IRIS, "Let headline specs sink in before live workflow demo."),
                timelineSlide("slide_5", "Global Availability & Rollout", "From keynote to customers worldwide", listOf("Today: Developer Preview & Early Access Kit", "Week 2: OTA Studio Sync across Desktop & Mobile", "Week 4: General Commercial Release"), SlideTransition.ORIGAMI_PEEL, "Announce availability timeline clearly."),
                closingSlide("slide_6", "Experience $shortTopic Today", "Live demonstration & hands-on showcase", ThreeDModelType.AI_NEURAL_SPHERE, SlideTransition.VORTEX_FLIP, "Transition directly into live interactive demo.")
            )
            DeckArchetype.EDUCATIONAL_INFOGRAPHIC -> listOf(
                heroSlide("slide_1", shortTopic, "Visual Learning Deck & Interactive Breakdown", ThreeDModelType.AI_NEURAL_SPHERE, SlideTransition.PORTAL_MORPH, "Engage learners immediately with clear framing question."),
                splitSlide("slide_2", "Core Concept Simplified", "How the system fits together", listOf("Input Signals flow through structured validation gates", "Core Engine transforms complexity into repeatable insight", "Feedback Loops continuously sharpen long-term mastery"), ThreeDModelType.DATA_HELIX, SlideTransition.DEPTH_ORBIT, "Connect abstract terms to an intuitive everyday analogy."),
                timelineSlide("slide_3", "Step-by-Step Chronology", "How key milestones unfolded", listOf("Stage 1: Foundational Discovery & Prototypes", "Stage 2: Standardization & Modular Expansion", "Stage 3: Real-Time Autonomous Intelligence"), SlideTransition.PARALLAX_GLIDE, "Walk chronologically through how each stage unlocked the next."),
                chartSlide("slide_4", "Distribution & Component Weights", "Relative impact across factors", SlideChartSpec("Contribution Share (%)", ChartKind.DONUT, listOf("Foundation", "Execution", "Verification", "Feedback"), listOf(ChartSeriesSpec("Weight %", listOf(30.0, 35.0, 20.0, 15.0)))), SlideTransition.LIQUID_IRIS, "Explain why verification and execution carry the highest weight."),
                tableSlide("slide_5", "Quick Reference Comparison", "Essential distinctions at a glance", SlideTableSpec(listOf("Concept", "Primary Role", "Common Pitfall"), listOf(listOf("Design Spec", "Define clear scope", "Skipping constraints"), listOf("Verification", "Catch regression", "Assuming success"), listOf("Synthesis", "Deliver insight", "Information overload"))), SlideTransition.STAGGER_CASCADE, "Use this slide as a cheat-sheet summary."),
                closingSlide("slide_6", "Key Takeaways & Practice Quiz", "Reflect, apply, and explore further", ThreeDModelType.ORBITAL_ATOM, SlideTransition.WARP_DISSOLVE, "Ask students 1 reflection question to cement recall.")
            )
        }

        val finalSlides = if (targetSlidesCountMatch(templates.size, slideCount)) {
            templates.take(slideCount)
        } else {
            val mutable = templates.toMutableList()
            var extraIdx = 1
            while (mutable.size < slideCount) {
                val insertPos = (mutable.size - 1).coerceAtLeast(1)
                mutable.add(
                    insertPos,
                    splitSlide(
                        "slide_ext_${extraIdx++}",
                        "Deep Dive: Pillar ${(insertPos)}",
                        "Focused operational module for $shortTopic",
                        listOf(
                            "Modular execution layer decouples complexity safely",
                            "Automated telemetry verifies outputs continuously",
                            "Adaptive scaling optimizes resource allocation"
                        ),
                        ThreeDModelType.entries[(insertPos % 5) + 1],
                        SlideTransition.entries[(insertPos % 10) + 1],
                        "Expand with concrete domain examples for Pillar $insertPos."
                    )
                )
            }
            mutable
        }

        return PresentationDeck(
            id = id,
            title = shortTopic,
            topic = topic,
            audience = audience,
            tone = archetype.name.lowercase(Locale.ROOT).replace('_', ' '),
            preset = preset,
            slides = finalSlides
        )
    }

    private fun targetSlidesCountMatch(have: Int, want: Int): Boolean = have >= want

    private fun heroSlide(id: String, title: String, sub: String, model: ThreeDModelType, tr: SlideTransition, notes: String) =
        SlideSpec(
            id = id, title = title, subtitle = sub, layout = SlideLayoutKind.HERO_3D,
            threeDModel = model, transition = tr, speakerNotes = notes,
            elements = listOf(
                SlideElement("${id}_h", SlideElementKind.HEADING, 6f, 22f, 54f, 26f, title, title, animation = AnimationSpec(ElementAnimationType.FADE_RISE, 80, 600, 1)),
                SlideElement("${id}_s", SlideElementKind.SUBTITLE, 6f, 52f, 52f, 18f, text = sub, animation = AnimationSpec(ElementAnimationType.KINETIC_SLIDE, 240, 520, 2)),
                SlideElement("${id}_3d", SlideElementKind.THREE_D_SCENE, 60f, 16f, 36f, 68f, title = model.label, threeDType = model, animation = AnimationSpec(ElementAnimationType.ORBIT_PULSE, 200, 750, 3))
            )
        )

    private fun splitSlide(id: String, title: String, sub: String, bullets: List<String>, model: ThreeDModelType, tr: SlideTransition, notes: String) =
        SlideSpec(
            id = id, title = title, subtitle = sub, layout = SlideLayoutKind.SPLIT_INSIGHT,
            threeDModel = model, transition = tr, speakerNotes = notes,
            elements = listOf(
                SlideElement("${id}_h", SlideElementKind.HEADING, 6f, 8f, 88f, 14f, title, title, animation = AnimationSpec(ElementAnimationType.FADE_RISE, 80, 500, 1)),
                SlideElement("${id}_s", SlideElementKind.SUBTITLE, 6f, 21f, 54f, 10f, text = sub, animation = AnimationSpec(ElementAnimationType.KINETIC_SLIDE, 180, 480, 2)),
                SlideElement("${id}_b", SlideElementKind.BULLETS, 6f, 34f, 52f, 54f, bullets = bullets, animation = AnimationSpec(ElementAnimationType.STAGGER_REVEAL, 280, 600, 3)),
                SlideElement("${id}_3d", SlideElementKind.THREE_D_SCENE, 60f, 22f, 35f, 65f, title = model.label, threeDType = model, animation = AnimationSpec(ElementAnimationType.ORBIT_PULSE, 320, 700, 4))
            )
        )

    private fun metricsSlide(id: String, title: String, sub: String, cards: List<Pair<String, String>>, tr: SlideTransition, notes: String): SlideSpec {
        val els = mutableListOf(
            SlideElement("${id}_h", SlideElementKind.HEADING, 6f, 8f, 88f, 14f, title, title, animation = AnimationSpec(ElementAnimationType.FADE_RISE, 80, 500, 1)),
            SlideElement("${id}_s", SlideElementKind.SUBTITLE, 6f, 21f, 88f, 10f, text = sub, animation = AnimationSpec(ElementAnimationType.KINETIC_SLIDE, 160, 480, 2))
        )
        cards.forEachIndexed { i, (v, lbl) ->
            val x = 6f + i * 30f
            els += SlideElement(
                "${id}_m$i", SlideElementKind.METRIC_CARD, x, 36f, 27f, 44f,
                title = lbl, metricValue = v, metricDelta = "+Verified",
                animation = AnimationSpec(ElementAnimationType.SCALE_SNAP, 240 + i * 140, 540, 3 + i)
            )
        }
        return SlideSpec(id, title, sub, SlideLayoutKind.METRIC_GRID, ThreeDModelType.NONE, tr, els, notes)
    }

    private fun chartSlide(id: String, title: String, sub: String, chart: SlideChartSpec, tr: SlideTransition, notes: String) =
        SlideSpec(
            id = id, title = title, subtitle = sub, layout = SlideLayoutKind.DATA_CHART,
            threeDModel = ThreeDModelType.NONE, transition = tr, speakerNotes = notes,
            elements = listOf(
                SlideElement("${id}_h", SlideElementKind.HEADING, 6f, 8f, 88f, 14f, title, title, animation = AnimationSpec(ElementAnimationType.FADE_RISE, 80, 500, 1)),
                SlideElement("${id}_s", SlideElementKind.SUBTITLE, 6f, 21f, 88f, 10f, text = sub, animation = AnimationSpec(ElementAnimationType.KINETIC_SLIDE, 160, 480, 2)),
                SlideElement("${id}_c", SlideElementKind.CHART, 6f, 32f, 88f, 58f, title = chart.title, chart = chart, animation = AnimationSpec(ElementAnimationType.SCALE_SNAP, 260, 680, 3))
            )
        )

    private fun tableSlide(id: String, title: String, sub: String, table: SlideTableSpec, tr: SlideTransition, notes: String) =
        SlideSpec(
            id = id, title = title, subtitle = sub, layout = SlideLayoutKind.COMPARISON_TABLE,
            threeDModel = ThreeDModelType.NONE, transition = tr, speakerNotes = notes,
            elements = listOf(
                SlideElement("${id}_h", SlideElementKind.HEADING, 6f, 8f, 88f, 14f, title, title, animation = AnimationSpec(ElementAnimationType.FADE_RISE, 80, 500, 1)),
                SlideElement("${id}_s", SlideElementKind.SUBTITLE, 6f, 21f, 88f, 10f, text = sub, animation = AnimationSpec(ElementAnimationType.KINETIC_SLIDE, 160, 480, 2)),
                SlideElement("${id}_t", SlideElementKind.TABLE, 6f, 33f, 88f, 55f, table = table, animation = AnimationSpec(ElementAnimationType.STAGGER_REVEAL, 260, 620, 3))
            )
        )

    private fun timelineSlide(id: String, title: String, sub: String, steps: List<String>, tr: SlideTransition, notes: String) =
        SlideSpec(
            id = id, title = title, subtitle = sub, layout = SlideLayoutKind.TIMELINE_ROADMAP,
            threeDModel = ThreeDModelType.NONE, transition = tr, speakerNotes = notes,
            elements = listOf(
                SlideElement("${id}_h", SlideElementKind.HEADING, 6f, 8f, 88f, 14f, title, title, animation = AnimationSpec(ElementAnimationType.FADE_RISE, 80, 500, 1)),
                SlideElement("${id}_s", SlideElementKind.SUBTITLE, 6f, 21f, 88f, 10f, text = sub, animation = AnimationSpec(ElementAnimationType.KINETIC_SLIDE, 160, 480, 2)),
                SlideElement("${id}_b", SlideElementKind.BULLETS, 6f, 33f, 88f, 55f, bullets = steps, animation = AnimationSpec(ElementAnimationType.STAGGER_REVEAL, 260, 660, 3))
            )
        )

    private fun closingSlide(id: String, title: String, sub: String, model: ThreeDModelType, tr: SlideTransition, notes: String) =
        heroSlide(id, title, sub, model, tr, notes).copy(layout = SlideLayoutKind.CLOSING_CTA)

    companion object {
        fun detectArchetype(topic: String): DeckArchetype {
            val l = topic.lowercase(Locale.ROOT)
            return when {
                Regex("""\b(pitch|startup|investor|seed|series [abc]|tam|valuation|vc|fundrais)\b""").containsMatchIn(l) -> DeckArchetype.STARTUP_PITCH
                Regex("""\b(finance|financial|revenue|margin|quarterly|q1|q2|q3|q4|ebitda|budget|fiscal)\b""").containsMatchIn(l) -> DeckArchetype.FINANCIAL_REVIEW
                Regex("""\b(launch|keynote|product|flagship|announcement|release|device|hardware)\b""").containsMatchIn(l) -> DeckArchetype.PRODUCT_LAUNCH
                Regex("""\b(science|physics|quantum|biology|ai|neural|algorithm|seminar|paper|research|chemistry|engineering)\b""").containsMatchIn(l) -> DeckArchetype.SCIENCE_TECHNICAL
                else -> DeckArchetype.EDUCATIONAL_INFOGRAPHIC
            }
        }

        fun defaultPresetFor(a: DeckArchetype): DeckPreset = when (a) {
            DeckArchetype.STARTUP_PITCH -> DeckPreset.LIQUID_OBSIDIAN
            DeckArchetype.FINANCIAL_REVIEW -> DeckPreset.EXECUTIVE_SLATE
            DeckArchetype.PRODUCT_LAUNCH -> DeckPreset.QUANTUM_NEON
            DeckArchetype.SCIENCE_TECHNICAL -> DeckPreset.SOLAR_EDITORIAL
            DeckArchetype.EDUCATIONAL_INFOGRAPHIC -> DeckPreset.ROYAL_IVORY
        }
    }
}

/** Undo/Redo deck state history manager for Presentation Studio. */
class DeckUndoStack(initial: PresentationDeck) {
    private val history = mutableListOf(initial)
    private var cursor = 0

    val current: PresentationDeck get() = history[cursor]
    val canUndo: Boolean get() = cursor > 0
    val canRedo: Boolean get() = cursor < history.lastIndex

    fun push(next: PresentationDeck) {
        if (next == current) return
        while (history.lastIndex > cursor) history.removeAt(history.lastIndex)
        history += next
        if (history.size > 40) {
            history.removeAt(0)
        }
        cursor = history.lastIndex
    }

    fun undo(): PresentationDeck {
        if (canUndo) cursor--
        return current
    }

    fun redo(): PresentationDeck {
        if (canRedo) cursor++
        return current
    }
}
