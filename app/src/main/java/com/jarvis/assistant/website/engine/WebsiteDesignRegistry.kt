package com.jarvis.assistant.website.engine

enum class WebsiteDesignCategory {
    PREMIUM_MINIMAL,
    COLORFUL_CREATIVE,
    FUTURISTIC,
    THREE_DIMENSIONAL,
    BUSINESS_PROFESSIONAL,
    SPECIALIZED
}

data class WebsiteTypography(
    val headingStack: String,
    val bodyStack: String,
    val letterSpacing: String
)

data class WebsitePalette(
    val primaryHue: Int,
    val secondaryHue: Int,
    val backgroundSaturation: Int,
    val backgroundLightness: Int,
    val panelSaturation: Int,
    val panelLightness: Int,
    val textHue: Int,
    val textSaturation: Int,
    val textLightness: Int,
    val mutedLightness: Int,
    val accentSaturation: Int,
    val accentLightness: Int
)

data class WebsiteDesignFamily(
    val id: String,
    val name: String,
    val category: WebsiteDesignCategory,
    val compatibleWebsiteCategories: Set<WebsiteCategory>,
    val typography: WebsiteTypography,
    val palette: WebsitePalette,
    val colorScheme: String,
    val backgroundTreatment: String,
    val layoutRules: List<String>,
    val spacing: String,
    val grid: String,
    val componentStyle: String,
    val interactionStyle: String,
    val animationLanguage: String,
    val imageTreatment: String,
    val mobileBehavior: String,
    val accessibility: String,
    val radius: Int,
    val symbolRadius: Int,
    val objectRadius: Int,
    val imageSaturation: Double
)

data class WebsiteSectionPlan(
    val anchor: String,
    val title: String,
    val detail: String,
    val points: List<String>,
    val layout: String
)

data class WebsiteComposition(
    val designFamily: WebsiteDesignFamily,
    val heroPattern: String,
    val sections: List<WebsiteSectionPlan>,
    val assets: List<WebsiteAsset>,
    val motionRecipes: List<WebsiteMotionRecipe>,
    val seed: Long,
    val notes: List<String>
)

class WebsiteDesignRegistry(
    private val families: List<WebsiteDesignFamily> = SeededWebsiteDesignFamilies.families
) {
    fun all(): List<WebsiteDesignFamily> = families

    fun count(): Int = families.size

    fun search(category: WebsiteCategory, tags: Set<String> = emptySet()): List<WebsiteDesignFamily> {
        val normalized = tags.map { it.lowercase() }.toSet()
        return families
            .filter { family -> category in family.compatibleWebsiteCategories || WebsiteCategory.LANDING_PAGE in family.compatibleWebsiteCategories }
            .sortedByDescending { family ->
                val nameScore = normalized.count { token -> family.name.lowercase().contains(token) }
                val ruleScore = family.layoutRules.count { rule -> normalized.any { token -> rule.lowercase().contains(token) } }
                nameScore * 3 + ruleScore
            }
    }

    fun bestFor(spec: WebsiteSpec, seed: Long): WebsiteDesignFamily {
        val direct = search(spec.category, spec.styleKeywords.toSet())
        val pool = if (direct.isNotEmpty()) direct else families
        val weighted = pool.sortedWith(
            compareByDescending<WebsiteDesignFamily> { family -> scoreFamily(family, spec) }
                .thenBy { family -> family.id }
        )
        val topScore = scoreFamily(weighted.first(), spec)
        val bestPool = weighted.filter { scoreFamily(it, spec) >= topScore - 1 }.ifEmpty { weighted }
        return bestPool[(seed.absoluteIndex() % bestPool.size)]
    }

    private fun scoreFamily(family: WebsiteDesignFamily, spec: WebsiteSpec): Int {
        val categoryScore = if (spec.category in family.compatibleWebsiteCategories) 8 else 0
        val styleScore = spec.styleKeywords.count { keyword ->
            val token = keyword.lowercase()
            family.id.contains(token) ||
                family.name.lowercase().contains(token) ||
                family.componentStyle.lowercase().contains(token) ||
                family.animationLanguage.lowercase().contains(token)
        }
        val featureScore = spec.features.count { feature ->
            when (feature) {
                WebsiteFeature.THREE_D -> family.category == WebsiteDesignCategory.THREE_DIMENSIONAL || family.animationLanguage.contains("3D", ignoreCase = true)
                WebsiteFeature.ECOMMERCE -> WebsiteCategory.ECOMMERCE in family.compatibleWebsiteCategories
                WebsiteFeature.SEARCH, WebsiteFeature.FILTERING -> family.grid.contains("filter", ignoreCase = true) || family.componentStyle.contains("system", ignoreCase = true)
                WebsiteFeature.AUTHENTICATION -> family.componentStyle.contains("product", ignoreCase = true)
                else -> false
            }
        }
        return categoryScore + styleScore + featureScore
    }
}

class WebsiteCompositionEngine(
    private val designRegistry: WebsiteDesignRegistry = WebsiteDesignRegistry(),
    private val assetRegistry: WebsiteAssetRegistry = WebsiteAssetRegistry(),
    private val motionRegistry: WebsiteMotionRegistry = WebsiteMotionRegistry()
) {
    fun compose(spec: WebsiteSpec, seed: Long): WebsiteComposition {
        val family = designRegistry.bestFor(spec, seed)
        val tags = spec.styleKeywords.toSet() + spec.category.name.lowercase().replace("_", "-") + spec.businessName.lowercase().split(Regex("\\s+"))
        val assets = assetRegistry.search(
            WebsiteAssetQuery(
                tags = tags,
                types = setOf(WebsiteAssetType.PHOTO, WebsiteAssetType.BACKGROUND, WebsiteAssetType.FONT, WebsiteAssetType.ICON, WebsiteAssetType.SCRIPT_RUNTIME),
                requiredCompatibility = setOf("html"),
                limit = 8
            )
        )
        val motions = motionRegistry.selectFor(spec, family, seed)
        val sectionPlans = buildSections(spec, seed)
        val heroPatterns = when (family.category) {
            WebsiteDesignCategory.THREE_DIMENSIONAL -> listOf("object-stage", "spatial-split", "scroll-scene")
            WebsiteDesignCategory.PREMIUM_MINIMAL -> listOf("editorial-split", "quiet-product", "gallery-led")
            WebsiteDesignCategory.COLORFUL_CREATIVE -> listOf("poster-grid", "kinetic-type", "collage")
            WebsiteDesignCategory.FUTURISTIC -> listOf("holographic-console", "orbital", "dark-immersive")
            WebsiteDesignCategory.BUSINESS_PROFESSIONAL -> listOf("trust-led", "metrics-led", "consulting-editorial")
            WebsiteDesignCategory.SPECIALIZED -> listOf("story-led", "catalog-led", "community-led")
        }
        val heroPattern = heroPatterns[(seed.absoluteIndex() + spec.category.ordinal) % heroPatterns.size]
        return WebsiteComposition(
            designFamily = family,
            heroPattern = heroPattern,
            sections = sectionPlans,
            assets = assets,
            motionRecipes = motions,
            seed = seed,
            notes = listOf(
                "Design family selected by deterministic scoring, not provider-specific code.",
                "Asset records are indexed with license and attribution metadata.",
                "Motion recipes include reduced-motion fallbacks."
            )
        )
    }

    private fun buildSections(spec: WebsiteSpec, seed: Long): List<WebsiteSectionPlan> {
        val base = when (spec.category) {
            WebsiteCategory.ECOMMERCE -> listOf("Collection", "Craft", "Fit guide", "Checkout boundary")
            WebsiteCategory.PORTFOLIO -> listOf("Selected work", "Process", "Recognition", "Booking")
            WebsiteCategory.AGENCY -> listOf("Capabilities", "Work system", "Studio proof", "Contact")
            WebsiteCategory.PRODUCT_LAUNCH -> listOf("Product story", "Interactive demo", "Technical edge", "Reserve")
            WebsiteCategory.CONSULTING -> listOf("Advisory model", "Operating rhythm", "Evidence", "Engage")
            WebsiteCategory.SAAS -> listOf("Platform", "Workflow", "Security", "Pricing path")
            WebsiteCategory.RESTAURANT -> listOf("Menu direction", "Dining room", "Reservations", "Private events")
            WebsiteCategory.TECHNOLOGY -> listOf("System", "Infrastructure", "Research", "Deployment")
            WebsiteCategory.REAL_ESTATE -> listOf("Featured properties", "Neighbourhood intelligence", "Valuation", "Viewing")
            WebsiteCategory.EDUCATION -> listOf("Learning paths", "Outcomes", "Mentors", "Admissions")
            WebsiteCategory.AUTOMOTIVE -> listOf("Performance", "Design details", "Ownership", "Book drive")
            WebsiteCategory.PHOTOGRAPHY -> listOf("Galleries", "Editorial eye", "Services", "Availability")
            else -> listOf("Overview", "Capabilities", "Proof", "Contact")
        }
        val highlights = spec.contentHighlights.ifEmpty {
            listOf("Premium execution", "Responsive build", "Accessible experience", "Clear conversion path")
        }
        val reservedAnchors = setOf("top", "main", "contact", "primary-navigation")
        val usedAnchors = mutableSetOf<String>()
        return base.mapIndexed { index, title ->
            var anchor = slug(title)
            if (anchor in reservedAnchors || anchor in usedAnchors) {
                anchor = "$anchor-$index"
            }
            usedAnchors += anchor
            WebsiteSectionPlan(
                anchor = anchor,
                title = title,
                detail = "${spec.businessName} presents ${title.lowercase()} with a ${spec.tone.lowercase()} experience for ${spec.targetAudience.lowercase()}.",
                points = List(3) { pointIndex ->
                    highlights[(index + pointIndex + seed.absoluteIndex()) % highlights.size]
                },
                layout = listOf("cards", "editorial", "split", "gallery")[(index + seed.absoluteIndex()) % 4]
            )
        }
    }

    private fun slug(value: String): String =
        value.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "section" }
}

object SeededWebsiteDesignFamilies {
    val families: List<WebsiteDesignFamily> = listOf(
        family("luxury-fashion-ecommerce", "Luxury Fashion Atelier", WebsiteDesignCategory.PREMIUM_MINIMAL, setOf(WebsiteCategory.ECOMMERCE, WebsiteCategory.LANDING_PAGE), WebsiteTypography("Playfair Display, Cormorant Garamond, serif", "Inter, system-ui, sans-serif", "-0.055em"), WebsitePalette(32, 18, 24, 8, 20, 14, 34, 22, 92, 74, 78, 62), "dark", "editorial image staging, soft grain and quiet contrast", listOf("large editorial hero", "catalog cards with generous negative space", "checkout boundary must be explicit"), "luxury spacious", "asymmetric 12-column editorial grid", "thin borders, couture cards, restrained surfaces", "slow reveals and magnetic CTAs", "cinematic hero reveal with gentle product movement", "high-fashion cropping, warm shadows, desaturated backgrounds", "single-column editorial stack with large product imagery", "maintain high text contrast and clear purchase boundary", 30, 999, 42, 0.82),
        family("minimal-architecture-portfolio", "Minimal Architecture Monograph", WebsiteDesignCategory.PREMIUM_MINIMAL, setOf(WebsiteCategory.PORTFOLIO, WebsiteCategory.BUSINESS, WebsiteCategory.LANDING_PAGE), WebsiteTypography("Cormorant Garamond, Georgia, serif", "Inter, system-ui, sans-serif", "-0.04em"), WebsitePalette(42, 190, 18, 94, 24, 98, 40, 16, 11, 38, 42, 44), "light", "quiet planes, white space and measured project photography", listOf("project-first hero", "monograph navigation", "case-study rhythm"), "museum calm", "modular two-column portfolio grid", "flat surfaces, fine lines, exact spacing", "hover reveals and stillness", "minimal fade, no decorative motion", "architectural crops, neutral temperature", "stacked project index with sticky navigation", "preserve readability over image drama", 4, 2, 0, 0.62),
        family("colorful-creative-agency", "Color Reactor Studio", WebsiteDesignCategory.COLORFUL_CREATIVE, setOf(WebsiteCategory.AGENCY, WebsiteCategory.PORTFOLIO, WebsiteCategory.LANDING_PAGE), WebsiteTypography("Space Grotesk, Inter, sans-serif", "Plus Jakarta Sans, Inter, sans-serif", "-0.06em"), WebsitePalette(262, 24, 74, 10, 60, 15, 260, 24, 96, 78, 92, 64), "dark", "vibrant mesh gradients, layered cards and kinetic shapes", listOf("bold poster hero", "proof-led work grid", "playful service cards"), "expressive", "broken grid with feature cards", "rounded creative cards, stickers, expressive badges", "pointer-aware cards and kinetic buttons", "split-text reveals, parallax blobs and marquee rhythm", "high saturation creative crops", "cards collapse into stacked swipeable rhythm", "animation must not block copy", 28, 18, 28, 1.08),
        family("interactive-3d-product-launch", "Spatial Product Theatre", WebsiteDesignCategory.THREE_DIMENSIONAL, setOf(WebsiteCategory.PRODUCT_LAUNCH, WebsiteCategory.TECHNOLOGY, WebsiteCategory.LANDING_PAGE), WebsiteTypography("Space Grotesk, Inter, sans-serif", "Inter, system-ui, sans-serif", "-0.065em"), WebsitePalette(222, 174, 48, 7, 44, 13, 220, 24, 96, 76, 82, 58), "dark", "adaptive 3D object stage with non-WebGL fallback", listOf("object-led hero", "technical specification cards", "scroll narrative"), "cinematic", "split hero plus sticky storytelling", "glass panels, luminous rims, spatial cards", "drag illusion, tilt cards and scroll scenes", "3D rotation, particle field and reduced-motion still render", "studio product lighting and abstract depth", "replace WebGL with CSS object stage on mobile or low-end", "all 3D content must have text equivalent", 34, 999, 48, 0.94),
        family("corporate-consulting", "Executive Advisory System", WebsiteDesignCategory.BUSINESS_PROFESSIONAL, setOf(WebsiteCategory.CONSULTING, WebsiteCategory.BUSINESS, WebsiteCategory.CORPORATE), WebsiteTypography("Inter, system-ui, sans-serif", "Inter, system-ui, sans-serif", "-0.045em"), WebsitePalette(216, 38, 24, 97, 20, 100, 220, 18, 13, 42, 82, 44), "light", "structured corporate surfaces and evidence-led sections", listOf("trust-led hero", "metrics above services", "case-study proof"), "confident", "balanced corporate grid", "precise cards, metric rows, conservative CTA", "subtle hover and clear states", "short reveal transitions and metric counters", "business photography with low saturation", "navigation remains visible and compact", "prioritize trust, legibility and keyboard clarity", 18, 12, 16, 0.76),
        family("modern-saas-platform", "Modern SaaS Console", WebsiteDesignCategory.BUSINESS_PROFESSIONAL, setOf(WebsiteCategory.SAAS, WebsiteCategory.WEB_APPLICATION, WebsiteCategory.DASHBOARD), WebsiteTypography("Plus Jakarta Sans, Inter, sans-serif", "Inter, system-ui, sans-serif", "-0.055em"), WebsitePalette(232, 154, 42, 9, 36, 13, 228, 18, 96, 74, 84, 56), "dark", "dashboard glow, product surfaces and workflow rails", listOf("product UI hero", "workflow cards", "security and pricing sections"), "product-led", "dashboard shell with cards and rails", "soft panels, pill controls, product screenshots", "stateful hover, tabs and guided scroll", "dashboard reveal, counters and card rise", "crisp UI screenshots and gradient frames", "feature cards stack under product preview", "forms and controls must expose labels", 24, 14, 22, 0.9),
        family("premium-restaurant", "Fine Dining Editorial", WebsiteDesignCategory.SPECIALIZED, setOf(WebsiteCategory.RESTAURANT, WebsiteCategory.BUSINESS, WebsiteCategory.LANDING_PAGE), WebsiteTypography("Playfair Display, Cormorant Garamond, serif", "Inter, system-ui, sans-serif", "-0.035em"), WebsitePalette(18, 42, 36, 9, 30, 13, 30, 20, 94, 72, 72, 58), "dark", "warm dining photography, menu typography and intimate panels", listOf("reservation-first CTA", "menu tasting cards", "private dining story"), "warm premium", "editorial menu grid", "soft panels, menu cards, reservation forms", "gentle parallax and warm hover states", "slow image reveals and reservation focus", "warm food photography with cinematic crops", "menu becomes vertical with persistent reservation CTA", "forms must be simple and readable in dim palette", 26, 999, 32, 0.88),
        family("futuristic-technology", "Holographic Systems Interface", WebsiteDesignCategory.FUTURISTIC, setOf(WebsiteCategory.TECHNOLOGY, WebsiteCategory.SAAS, WebsiteCategory.PRODUCT_LAUNCH), WebsiteTypography("Space Grotesk, Inter, sans-serif", "JetBrains Mono, Inter, monospace", "-0.07em"), WebsitePalette(242, 184, 62, 6, 52, 11, 232, 26, 96, 72, 95, 58), "dark", "holographic surfaces, grid overlays and data light", listOf("system hero", "capability matrix", "research proof"), "immersive technical", "matrix grid with asymmetric panels", "glass consoles, bordered modules, code-like labels", "cursor glow, console tabs and scanning lines", "holographic reveal, particle backdrop and reduced-motion stills", "abstract technology images and luminous diagrams", "remove dense overlays and simplify cards", "avoid low contrast neon text on dark backgrounds", 20, 6, 20, 1.02),
        family("real-estate-premium", "Residential Intelligence", WebsiteDesignCategory.BUSINESS_PROFESSIONAL, setOf(WebsiteCategory.REAL_ESTATE, WebsiteCategory.BUSINESS), WebsiteTypography("Plus Jakarta Sans, Inter, sans-serif", "Inter, system-ui, sans-serif", "-0.04em"), WebsitePalette(146, 34, 26, 96, 18, 100, 150, 18, 13, 38, 64, 42), "light", "large property imagery, map-like cards and calm trust signals", listOf("property search path", "valuation CTA", "neighbourhood proof"), "clean premium", "listing grid plus editorial panels", "property cards, badge rows, filter-ready components", "image zoom, filter chips and map boundary", "parallax property images and card reveals", "bright property photography", "filters stack above listing cards", "do not hide price or location text in images only", 22, 10, 18, 0.86),
        family("educational-platform", "Learning Journey Platform", WebsiteDesignCategory.SPECIALIZED, setOf(WebsiteCategory.EDUCATION, WebsiteCategory.WEB_APPLICATION), WebsiteTypography("Plus Jakarta Sans, Inter, sans-serif", "Inter, system-ui, sans-serif", "-0.04em"), WebsitePalette(208, 36, 38, 98, 34, 100, 216, 20, 12, 40, 86, 50), "light", "friendly learning cards, progress paths and mentor proof", listOf("course path hero", "outcome cards", "mentor trust"), "friendly structured", "card grid with learning tracks", "rounded cards, progress badges, accessible CTAs", "progress hover and tab-like sections", "friendly reveals and count-up outcomes", "student imagery and illustrated learning paths", "single-column course cards with large filters", "plain language labels and clear form validation", 28, 16, 24, 0.92),
        family("automotive-performance", "Automotive Performance Launch", WebsiteDesignCategory.THREE_DIMENSIONAL, setOf(WebsiteCategory.AUTOMOTIVE, WebsiteCategory.PRODUCT_LAUNCH), WebsiteTypography("Space Grotesk, Inter, sans-serif", "Inter, system-ui, sans-serif", "-0.075em"), WebsitePalette(218, 8, 46, 7, 42, 12, 218, 18, 96, 76, 86, 56), "dark", "performance shadows, metallic cards and dynamic motion", listOf("vehicle drama hero", "performance specs", "booking journey"), "aggressive premium", "wide cinematic grid", "sharp cards, spec chips, metallic surfaces", "tilt, horizontal scroll and spec counters", "cinematic reveal, 3D object fallback and parallax details", "low-angle automotive detail photography", "large touch-friendly spec cards", "motion must pause for reduced-motion and low-end devices", 16, 4, 18, 1.04),
        family("professional-photography", "Gallery-Led Photography", WebsiteDesignCategory.PREMIUM_MINIMAL, setOf(WebsiteCategory.PHOTOGRAPHY, WebsiteCategory.PORTFOLIO), WebsiteTypography("Cormorant Garamond, Georgia, serif", "Inter, system-ui, sans-serif", "-0.035em"), WebsitePalette(30, 210, 18, 8, 14, 13, 36, 20, 94, 72, 40, 64), "dark", "immersive gallery panels and quiet editorial typography", listOf("image-led hero", "gallery wall", "booking CTA"), "quiet cinematic", "masonry-inspired responsive gallery", "borderless cards, soft captions, fullscreen feel", "image reveal and gallery hover", "slow fade, parallax imagery and no autoplay dependency", "high-quality editorial photos", "single-column gallery with fast loading", "alt text is mandatory for every image", 8, 999, 10, 0.78)
    )

    private fun family(
        id: String,
        name: String,
        category: WebsiteDesignCategory,
        compatible: Set<WebsiteCategory>,
        typography: WebsiteTypography,
        palette: WebsitePalette,
        colorScheme: String,
        background: String,
        rules: List<String>,
        spacing: String,
        grid: String,
        component: String,
        interaction: String,
        animation: String,
        image: String,
        mobile: String,
        accessibility: String,
        radius: Int,
        symbolRadius: Int,
        objectRadius: Int,
        imageSaturation: Double
    ): WebsiteDesignFamily = WebsiteDesignFamily(id, name, category, compatible, typography, palette, colorScheme, background, rules, spacing, grid, component, interaction, animation, image, mobile, accessibility, radius, symbolRadius, objectRadius, imageSaturation)
}

private fun Long.absoluteIndex(): Int = ((this xor (this ushr 32)).toInt() and 0x3FFFFFFF)
