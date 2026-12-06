package com.jarvis.assistant.presentation

import com.google.gson.Gson
import com.google.gson.GsonBuilder

enum class DeckPreset(
    val displayName: String,
    val bgHex: String,
    val surfaceHex: String,
    val accentHex: String,
    val secondaryHex: String,
    val textPrimaryHex: String,
    val textMutedHex: String,
    val darkSurface: Boolean
) {
    LIQUID_OBSIDIAN("Liquid Obsidian", "090B12", "131928", "00E5FF", "7C4DFF", "F5F7FF", "A3B1CC", true),
    EXECUTIVE_SLATE("Executive Slate", "0F172A", "1E293B", "38BDF8", "F59E0B", "F8FAFC", "94A3B8", true),
    SOLAR_EDITORIAL("Solar Editorial", "14110F", "221C18", "FB923C", "FACC15", "FFFBF5", "D6C7B8", true),
    QUANTUM_NEON("Quantum Neon", "07080F", "111428", "22D3EE", "EC4899", "FFFFFF", "9CA3AF", true),
    ROYAL_IVORY("Royal Ivory", "F8FAFC", "FFFFFF", "2563EB", "0EA5E9", "0F172A", "475569", false)
}

enum class SlideTransition(
    val label: String,
    val pptxTag: String,
    val pptxDirection: String = "r"
) {
    NONE("None", "fade", "none"),
    PORTAL_MORPH("Portal Morph", "morph", "r"),
    FOLD_UNFOLD("Origami Unfold", "cover", "d"),
    GLASS_SHATTER_SWEEP("Glass Sweep", "wipe", "r"),
    DEPTH_ORBIT("3D Depth Orbit", "push", "r"),
    LIQUID_IRIS("Liquid Iris", "circle", "in"),
    KINETIC_WIPE("Kinetic Wipe", "wipe", "u"),
    PARALLAX_GLIDE("Parallax Glide", "push", "l"),
    STAGGER_CASCADE("Stagger Cascade", "strips", "rd"),
    WARP_DISSOLVE("Warp Dissolve", "dissolve", "r"),
    ORIGAMI_PEEL("Page Peel", "comb", "horz"),
    VORTEX_FLIP("Vortex Flip", "wheel", "4")
}

enum class ElementAnimationType(val label: String, val pptxPresetId: Int) {
    NONE("Static", 1),
    FADE_RISE("Fade & Rise", 10),
    KINETIC_SLIDE("Kinetic Slide", 2),
    SCALE_SNAP("Scale Snap", 23),
    PARALLAX_DRIFT("Parallax Drift", 42),
    STAGGER_REVEAL("Stagger Reveal", 10),
    ORBIT_PULSE("Orbit Pulse", 26),
    TYPEWRITER_MASK("Reveal Mask", 22)
}

data class AnimationSpec(
    val type: ElementAnimationType = ElementAnimationType.FADE_RISE,
    val delayMs: Int = 150,
    val durationMs: Int = 550,
    val order: Int = 1
)

enum class ThreeDModelType(val label: String) {
    NONE("No 3D Model"),
    GLASS_PRISM("Refractive Glass Prism"),
    ORBITAL_ATOM("Orbital Quantum Atom"),
    DATA_HELIX("3D DNA Data Helix"),
    TERRAIN_WAVE("Telemetry Wave Mesh"),
    ARCHITECTURAL_CUBE("Nested Neon Frame Cube"),
    AI_NEURAL_SPHERE("AI Neural Wireframe Sphere")
}

enum class SlideLayoutKind(val label: String) {
    HERO_3D("Hero 3D Title"),
    SPLIT_INSIGHT("Split 3D + Insights"),
    METRIC_GRID("KPI Metric Cards"),
    TIMELINE_ROADMAP("Interactive Timeline"),
    DATA_CHART("Analytics Chart"),
    COMPARISON_TABLE("Structured Comparison"),
    CLOSING_CTA("Executive Summary & CTA")
}

enum class SlideElementKind {
    HEADING,
    SUBTITLE,
    BODY,
    BULLETS,
    METRIC_CARD,
    CHART,
    TABLE,
    IMAGE,
    THREE_D_SCENE
}

enum class ChartKind { BAR, LINE, DONUT }

data class ChartSeriesSpec(
    val name: String,
    val values: List<Double>
)

data class SlideChartSpec(
    val title: String,
    val kind: ChartKind = ChartKind.BAR,
    val categories: List<String>,
    val series: List<ChartSeriesSpec>
)

data class SlideTableSpec(
    val headers: List<String>,
    val rows: List<List<String>>
)

data class SlideElement(
    val id: String,
    val kind: SlideElementKind,
    val xPct: Float = 6f,
    val yPct: Float = 12f,
    val wPct: Float = 88f,
    val hPct: Float = 20f,
    val title: String = "",
    val text: String = "",
    val bullets: List<String> = emptyList(),
    val metricValue: String = "",
    val metricDelta: String = "",
    val chart: SlideChartSpec? = null,
    val table: SlideTableSpec? = null,
    val imagePath: String? = null,
    val threeDType: ThreeDModelType = ThreeDModelType.NONE,
    val animation: AnimationSpec = AnimationSpec()
)

data class SlideSpec(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val layout: SlideLayoutKind = SlideLayoutKind.SPLIT_INSIGHT,
    val threeDModel: ThreeDModelType = ThreeDModelType.NONE,
    val transition: SlideTransition = SlideTransition.DEPTH_ORBIT,
    val elements: List<SlideElement> = emptyList(),
    val speakerNotes: String = "",
    val captured3dSnapshotPath: String? = null
)

data class PresentationDeck(
    val id: String,
    val title: String,
    val topic: String,
    val audience: String = "Executive & General",
    val tone: String = "Futuristic & Authoritative",
    val preset: DeckPreset = DeckPreset.LIQUID_OBSIDIAN,
    val aspectRatio: String = "16:9",
    val slides: List<SlideSpec>,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): String = GsonBuilder().setPrettyPrinting().create().toJson(this)

    companion object {
        fun fromJson(raw: String): PresentationDeck? =
            runCatching { Gson().fromJson(raw, PresentationDeck::class.java) }.getOrNull()
    }
}
