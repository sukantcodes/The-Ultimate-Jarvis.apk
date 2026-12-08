package com.jarvis.assistant.presentation

import android.content.Context
import com.google.gson.JsonParser
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.provider.ChatClientFactory
import com.jarvis.assistant.provider.ChatMessage
import com.jarvis.assistant.provider.ChatRequest
import com.jarvis.assistant.provider.ChatResolution
import com.jarvis.assistant.provider.ChatRole
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.Thinking
import com.jarvis.assistant.provider.WorkCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
      "chart": null,
      "table": {"headers":["Dimension","Core Focus","Key Evidence"],"rows":[["Scope","Core problem for the subject","Source observation"]]},
      "speakerNotes": "Detailed presenter speaking notes for this slide."
    }
  ]
}
Target $slideCount slides tailored to audience: $audience.
CRITICAL INTEGRITY RULE: Ground every slide in accurate, domain-specific facts or the user's supplied notes. NEVER invent statistics, percentages, revenue, latencies, user counts, dates, or citations. Include a numeric "chart" object ONLY when real figures were provided in the prompt/notes or well-established factual data applies; otherwise keep "chart": null and use qualitative slides/tables. Include 3D visuals on key concept slides and speaker notes on every slide.
""".trimIndent()
        val raw = aiComplete(sys, "Create a factual, well-structured presentation from this input:\n$topic")?.trim()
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
            val cObj = o.get("chart")?.takeIf { it.isJsonObject }?.asJsonObject
            val tObj = o.get("table")?.takeIf { it.isJsonObject }?.asJsonObject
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
        val lines = topic.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val headline = lines.firstOrNull()?.take(64).orEmpty().ifBlank { "Presentation Draft" }
        val userBullets = extractUserBullets(lines.drop(1))
        val userChart = extractUserChart(lines, headline)
        val userTable = extractUserTable(lines)

        val templates: List<SlideSpec> = buildTopicScaffold(
            headline = headline,
            fullTopic = topic,
            audience = audience,
            archetype = archetype,
            userBullets = userBullets,
            userChart = userChart,
            userTable = userTable
        )

        val finalSlides = if (targetSlidesCountMatch(templates.size, slideCount)) {
            templates.take(slideCount)
        } else {
            val mutable = templates.toMutableList()
            var extraIdx = 1
            while (mutable.size < slideCount) {
                val insertPos = (mutable.size - 1).coerceAtLeast(1)
                val chunk = userBullets.drop((extraIdx - 1) * 3).take(3)
                mutable.add(
                    insertPos,
                    splitSlide(
                        "slide_ext_${extraIdx++}",
                        "$headline — Section $insertPos",
                        "Audience: $audience",
                        chunk.ifEmpty {
                            listOf(
                                "State the concrete goal for this section of $headline",
                                "Include observed evidence or source facts supplied by the author",
                                "Capture decisions, owners, and open questions for $audience"
                            )
                        },
                        ThreeDModelType.entries[(insertPos % 5) + 1],
                        SlideTransition.entries[(insertPos % 10) + 1],
                        "Review key points and real evidence for section $insertPos of $headline."
                    )
                )
            }
            mutable
        }

        return PresentationDeck(
            id = id,
            title = headline,
            topic = topic,
            audience = audience,
            tone = archetype.name.lowercase(Locale.ROOT).replace('_', ' '),
            preset = preset,
            slides = finalSlides
        )
    }

    private fun extractUserBullets(lines: List<String>): List<String> =
        lines.mapNotNull { l ->
            when {
                l.startsWith("|") -> null
                Regex("^[A-Za-z0-9\\s/_()-]{2,28}:\\s*-?\\d+(\\.\\d+)?\\s*%?$").matches(l) -> null
                l.startsWith("Source notes", ignoreCase = true) -> null
                else -> l.removePrefix("-").removePrefix("*").removePrefix("•").trim().take(110)
            }
        }.filter { it.isNotBlank() }.distinct()

    private fun extractUserChart(lines: List<String>, headline: String): SlideChartSpec? {
        val pairs = ArrayList<Pair<String, Double>>()
        for (l in lines) {
            val m = Regex("^([A-Za-z0-9\\s/_()-]{2,28}):\\s*(-?\\d+(?:\\.\\d+)?)").find(l.removePrefix("-").trim())
            if (m != null) {
                val v = m.groupValues[2].toDoubleOrNull() ?: continue
                pairs += m.groupValues[1].trim() to v
            }
        }
        return if (pairs.size >= 2) {
            SlideChartSpec(
                title = "$headline — Supplied Data",
                kind = ChartKind.BAR,
                categories = pairs.map { it.first },
                series = listOf(ChartSeriesSpec("Value", pairs.map { it.second }))
            )
        } else null
    }

    private fun extractUserTable(lines: List<String>): SlideTableSpec? {
        val tableLines = lines.filter { it.startsWith("|") && it.contains("|") }
            .filterNot { Regex("^\\|[\\s:-|]+\\|$").matches(it) }
        if (tableLines.size < 2) return null
        val rows = tableLines.map { row ->
            row.trim('|').split('|').map { it.trim() }
        }.filter { it.isNotEmpty() }
        if (rows.size < 2) return null
        return SlideTableSpec(headers = rows.first(), rows = rows.drop(1).take(6))
    }

    private fun buildTopicScaffold(
        headline: String,
        fullTopic: String,
        audience: String,
        archetype: DeckArchetype,
        userBullets: List<String>,
        userChart: SlideChartSpec?,
        userTable: SlideTableSpec?
    ): List<SlideSpec> {
        val part1 = userBullets.take(3)
        val part2 = userBullets.drop(3).take(3)
        val defaultPacingChart = userChart ?: SlideChartSpec(
            title = "Deck Structure Balance (Equal-Weight Guide — Replace With Verified Data)",
            kind = ChartKind.BAR,
            categories = listOf("Context", "Core Thesis", "Method", "Next Steps"),
            series = listOf(ChartSeriesSpec("Sections", listOf(1.0, 1.0, 1.0, 1.0)))
        )
        val defaultMatrix = userTable ?: SlideTableSpec(
            headers = listOf("Dimension", "Focus for $headline", "Evidence Source"),
            rows = listOf(
                listOf("Objective", "Core outcome needed by $audience", "Author input"),
                listOf("Scope & Tradeoffs", "Constraints, dependencies, and risk boundaries", "Project records"),
                listOf("Verification", "Measured results added once validated", "To be supplied")
            )
        )
        val copy = when (archetype) {
            DeckArchetype.STARTUP_PITCH -> ScaffoldCopy(
                "Strategy & Execution Briefing · $audience",
                "Problem Context & Opportunity",
                "Specific challenges and user needs in $headline",
                "Execution Sequence & Milestones",
                "Discussion & Next Decisions",
                "Aligning on priorities and open validation items for $headline"
            )
            DeckArchetype.SCIENCE_TECHNICAL -> ScaffoldCopy(
                "Technical Seminar & Architectural Overview",
                "Core Mechanism & System Principles",
                "Foundational design choices in $headline",
                "Experimental & Validation Sequence",
                "Conclusions & Open Research Questions",
                "Methodological review and next investigation steps for $headline"
            )
            DeckArchetype.FINANCIAL_REVIEW -> ScaffoldCopy(
                "Executive Review & Resource Briefing · $audience",
                "Key Drivers & Operating Context",
                "Qualifying factors shaping $headline (add audited numbers in Studio)",
                "Upcoming Period Priorities",
                "Executive Alignment & Decisions",
                "Confirming review criteria and reporting owners for $headline"
            )
            DeckArchetype.PRODUCT_LAUNCH -> ScaffoldCopy(
                "Product Architecture & Release Overview",
                "User Workflow & Key Capabilities",
                "How $headline improves clarity and responsiveness",
                "Rollout Stages & Readiness Gates",
                "Next Steps & Hands-On Evaluation",
                "Testing workflows and gathering direct feedback on $headline"
            )
            DeckArchetype.EDUCATIONAL_INFOGRAPHIC -> ScaffoldCopy(
                "Structured Visual Guide · $audience",
                "Core Concepts & Mental Model",
                "Understanding the building blocks of $headline",
                "Learning Progression & Sequence",
                "Summary & Discussion Prompts",
                "Reflecting on key concepts and practical applications of $headline"
            )
        }
        val modelHero = when (archetype) {
            DeckArchetype.SCIENCE_TECHNICAL -> ThreeDModelType.DATA_HELIX
            DeckArchetype.FINANCIAL_REVIEW -> ThreeDModelType.ARCHITECTURAL_CUBE
            DeckArchetype.EDUCATIONAL_INFOGRAPHIC -> ThreeDModelType.AI_NEURAL_SPHERE
            else -> ThreeDModelType.GLASS_PRISM
        }
        return listOf(
            heroSlide(
                "slide_1", headline, copy.heroSub, modelHero, SlideTransition.PORTAL_MORPH,
                "Introduce $headline clearly for $audience without unverified claims."
            ),
            splitSlide(
                "slide_2", copy.splitTitle, copy.splitSub,
                part1.ifEmpty {
                    listOf(
                        "Define the core purpose and scope of $headline",
                        "Highlight verified facts or constraints provided for $audience",
                        "Identify exact questions this presentation must answer"
                    )
                },
                ThreeDModelType.ORBITAL_ATOM, SlideTransition.DEPTH_ORBIT,
                "Explain the qualitative background behind $headline cleanly."
            ),
            chartSlide(
                "slide_3",
                if (userChart != null) "$headline — Key Data" else "Deck Structure & Evidence Slot",
                if (userChart != null) "Plotted directly from supplied figures" else "No external numbers supplied — edit chart in Studio to add verified measurements",
                defaultPacingChart,
                SlideTransition.GLASS_SHATTER_SWEEP,
                "Present only verified figures or use this chart slot once real data is gathered."
            ),
            tableSlide(
                "slide_4",
                "Structured Comparison & Criteria",
                "Qualitative evaluation matrix for $headline",
                defaultMatrix,
                SlideTransition.STAGGER_CASCADE,
                "Walk through each criterion and confirm which metrics $audience tracks."
            ),
            timelineSlide(
                "slide_5",
                copy.timelineTitle,
                "Ordered sequence without assumed dates",
                part2.ifEmpty {
                    listOf(
                        "Phase 1: Gather validated inputs and baseline requirements for $headline",
                        "Phase 2: Implement core deliverables and document assumptions",
                        "Phase 3: Verify outputs with stakeholders before final sign-off"
                    )
                },
                SlideTransition.PARALLAX_GLIDE,
                "Clarify ownership and sequence rather than inventing arbitrary dates."
            ),
            metricsSlide(
                "slide_6",
                "Core Pillars & Attention Areas",
                "Qualitative focus areas for $headline",
                listOf("Focus 01" to "Scope & Clarity", "Focus 02" to "Verified Evidence", "Focus 03" to "Actionable Owners"),
                SlideTransition.LIQUID_IRIS,
                "Use these cards to highlight real measured KPIs once supplied by the user."
            ),
            closingSlide(
                "slide_7", copy.closeTitle, copy.closeSub, ThreeDModelType.AI_NEURAL_SPHERE, SlideTransition.WARP_DISSOLVE,
                "Invite feedback, verify open figures, and confirm next owners for $headline."
            )
        )
    }

    private data class ScaffoldCopy(
        val heroSub: String,
        val splitTitle: String,
        val splitSub: String,
        val timelineTitle: String,
        val closeTitle: String,
        val closeSub: String
    )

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
                title = lbl, metricValue = v, metricDelta = "",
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

        /** Uses the active configured chat provider (or built-in Gemini) to author real domain slides. */
        suspend fun defaultAiComplete(context: Context, system: String, user: String): String? = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val mgr = runCatching { ProviderRuntime.manager(appCtx) }.getOrNull() ?: return@withContext null
            val res = (runCatching { mgr.resolveChat(WorkCategory.CHAT) }.getOrNull() as? ChatResolution.Ready)
                ?: runCatching {
                    ProviderRuntime.resolveBuiltinGemini(appCtx, JarvisApp.instance.preferences) as? ChatResolution.Ready
                }.getOrNull()
                ?: return@withContext null
            runCatching {
                val client = ChatClientFactory.create(res.provider.protocol, ProviderRuntime.transport())
                client.complete(
                    ChatRequest(
                        provider = res.provider,
                        system = system,
                        messages = listOf(ChatMessage(ChatRole.USER, user)),
                        maxTokens = 2600,
                        thinking = Thinking.LOW
                    )
                ).text.trim().takeIf { it.isNotEmpty() }
            }.getOrNull()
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
