package com.jarvis.assistant.website.engine

enum class WebsiteMotionTrigger {
    LOAD,
    SCROLL,
    HOVER,
    POINTER,
    ROUTE_CHANGE,
    FORM_STATE,
    VIEWPORT
}

enum class WebsiteMotionIntensity {
    SUBTLE,
    MODERATE,
    CINEMATIC
}

data class WebsiteMotionRecipe(
    val id: String,
    val title: String,
    val triggers: Set<WebsiteMotionTrigger>,
    val durationMs: Int,
    val easing: String,
    val intensity: WebsiteMotionIntensity,
    val performanceCost: Int,
    val dependencies: Set<String>,
    val mobileBehavior: String,
    val reducedMotionFallback: String,
    val noWebGlFallback: String,
    val purpose: String
)

class WebsiteMotionRegistry(
    private val recipes: List<WebsiteMotionRecipe> = SeededWebsiteMotionRecipes.recipes
) {
    fun count(): Int = recipes.size

    fun all(): List<WebsiteMotionRecipe> = recipes

    fun byId(id: String): WebsiteMotionRecipe? = recipes.firstOrNull { it.id == id }

    fun selectFor(
        spec: WebsiteSpec,
        family: WebsiteDesignFamily,
        seed: Long,
        limit: Int = 4
    ): List<WebsiteMotionRecipe> {
        val desiredIntensity = when {
            spec.features.contains(WebsiteFeature.THREE_D) -> WebsiteMotionIntensity.CINEMATIC
            family.category == WebsiteDesignCategory.PREMIUM_MINIMAL -> WebsiteMotionIntensity.SUBTLE
            family.category == WebsiteDesignCategory.BUSINESS_PROFESSIONAL -> WebsiteMotionIntensity.SUBTLE
            else -> WebsiteMotionIntensity.MODERATE
        }
        val compatible = recipes
            .filter { recipe ->
                recipe.intensity == desiredIntensity ||
                    recipe.intensity == WebsiteMotionIntensity.SUBTLE ||
                    (spec.features.contains(WebsiteFeature.THREE_D) && recipe.id.contains("3d"))
            }
            .filter { recipe ->
                !spec.constraints.contains("no-animation") || recipe.intensity == WebsiteMotionIntensity.SUBTLE
            }
            .sortedWith(
                compareByDescending<WebsiteMotionRecipe> { scoreRecipe(it, spec, family) }
                    .thenBy { it.id }
            )
        val offset = if (compatible.isEmpty()) 0 else Math.floorMod(seed, compatible.size.toLong()).toInt()
        return compatible.drop(offset).plus(compatible.take(offset)).take(limit.coerceAtLeast(1))
    }

    private fun scoreRecipe(
        recipe: WebsiteMotionRecipe,
        spec: WebsiteSpec,
        family: WebsiteDesignFamily
    ): Int {
        var score = 0
        if (spec.features.contains(WebsiteFeature.THREE_D) && recipe.id.contains("3d")) score += 6
        if (family.animationLanguage.contains("scroll", ignoreCase = true) && WebsiteMotionTrigger.SCROLL in recipe.triggers) score += 3
        if (family.animationLanguage.contains("hero", ignoreCase = true) && recipe.id.contains("hero")) score += 3
        if (recipe.performanceCost <= 3) score += 2
        return score
    }
}

object SeededWebsiteMotionRecipes {
    val recipes: List<WebsiteMotionRecipe> = listOf(
        recipe("cinematic-hero-reveal", "Cinematic hero reveal", setOf(WebsiteMotionTrigger.LOAD), 900, "cubic-bezier(.16,1,.3,1)", WebsiteMotionIntensity.MODERATE, 3, emptySet(), "shorten to 420ms on small screens", "content appears instantly", "same CSS reveal without WebGL", "establish first impression without delaying reading"),
        recipe("scroll-storytelling", "Scroll-based storytelling", setOf(WebsiteMotionTrigger.SCROLL), 700, "ease-out", WebsiteMotionIntensity.MODERATE, 4, setOf("gsap-scrolltrigger-optional"), "convert sticky scenes to stacked cards", "normal document flow", "static cards", "guide long-form product or service narratives"),
        recipe("3d-object-rotation", "3D object rotation", setOf(WebsiteMotionTrigger.POINTER, WebsiteMotionTrigger.SCROLL), 1200, "ease-out", WebsiteMotionIntensity.CINEMATIC, 7, setOf("threejs-optional"), "replace with CSS transform stage", "static hero render", "CSS 3D card", "make product launches tactile while retaining fallback content"),
        recipe("interactive-3d-cards", "Interactive 3D cards", setOf(WebsiteMotionTrigger.POINTER, WebsiteMotionTrigger.HOVER), 300, "ease-out", WebsiteMotionIntensity.MODERATE, 3, emptySet(), "use touch press elevation only", "flat cards", "flat cards", "increase information scent on feature cards"),
        recipe("magnetic-buttons", "Magnetic buttons", setOf(WebsiteMotionTrigger.POINTER), 220, "cubic-bezier(.2,.8,.2,1)", WebsiteMotionIntensity.SUBTLE, 2, emptySet(), "disable pointer tracking", "normal button states", "normal button states", "make calls to action feel premium"),
        recipe("smooth-page-transition", "Smooth page transition", setOf(WebsiteMotionTrigger.ROUTE_CHANGE), 450, "ease-in-out", WebsiteMotionIntensity.SUBTLE, 3, emptySet(), "fade only", "instant route change", "instant route change", "reduce visual jank between routes"),
        recipe("text-split-stagger", "Text split and stagger", setOf(WebsiteMotionTrigger.LOAD, WebsiteMotionTrigger.SCROLL), 640, "cubic-bezier(.16,1,.3,1)", WebsiteMotionIntensity.MODERATE, 3, emptySet(), "line-based reveal", "plain text", "plain text", "prioritize key messages"),
        recipe("parallax-imagery", "Parallax imagery", setOf(WebsiteMotionTrigger.SCROLL), 800, "linear", WebsiteMotionIntensity.MODERATE, 4, emptySet(), "lower offset", "static images", "static images", "add depth to editorial sections"),
        recipe("image-distortion", "Image distortion", setOf(WebsiteMotionTrigger.HOVER), 500, "ease-out", WebsiteMotionIntensity.CINEMATIC, 6, setOf("canvas-optional"), "replace with opacity crossfade", "static image", "static image", "create gallery richness only where imagery matters"),
        recipe("liquid-effects", "Liquid effects", setOf(WebsiteMotionTrigger.VIEWPORT), 1600, "ease-in-out", WebsiteMotionIntensity.CINEMATIC, 6, setOf("canvas-optional"), "CSS blob only", "static gradient", "CSS gradient", "support futuristic or creative visual identity"),
        recipe("particle-background", "Particle background", setOf(WebsiteMotionTrigger.VIEWPORT), 2000, "linear", WebsiteMotionIntensity.CINEMATIC, 8, setOf("threejs-optional"), "reduce particles by 75 percent", "static dotted grid", "static dotted grid", "add depth to technology sites without blocking content"),
        recipe("animated-gradients", "Animated gradients", setOf(WebsiteMotionTrigger.VIEWPORT), 4000, "ease-in-out", WebsiteMotionIntensity.SUBTLE, 2, emptySet(), "reduce movement distance", "static gradient", "static gradient", "give static pages a polished living surface"),
        recipe("interactive-cursor", "Interactive cursor glow", setOf(WebsiteMotionTrigger.POINTER), 160, "linear", WebsiteMotionIntensity.MODERATE, 3, emptySet(), "disable on touch devices", "system cursor", "system cursor", "make immersive sites responsive to intent"),
        recipe("morphing-shapes", "Morphing shapes", setOf(WebsiteMotionTrigger.VIEWPORT), 2200, "ease-in-out", WebsiteMotionIntensity.MODERATE, 4, setOf("svg"), "simplify to scale animation", "static shape", "static SVG", "reinforce creative identity"),
        recipe("3d-product-presentation", "3D product presentation", setOf(WebsiteMotionTrigger.LOAD, WebsiteMotionTrigger.POINTER), 1300, "cubic-bezier(.16,1,.3,1)", WebsiteMotionIntensity.CINEMATIC, 8, setOf("threejs-optional"), "CSS product card", "product image", "CSS object", "show product value without hiding core text"),
        recipe("horizontal-scroll-sections", "Horizontal scrolling sections", setOf(WebsiteMotionTrigger.SCROLL), 1000, "linear", WebsiteMotionIntensity.MODERATE, 5, setOf("gsap-scrolltrigger-optional"), "vertical stack", "vertical stack", "vertical stack", "show process or galleries when sequence matters"),
        recipe("sticky-storytelling", "Sticky storytelling", setOf(WebsiteMotionTrigger.SCROLL), 850, "ease-out", WebsiteMotionIntensity.MODERATE, 4, emptySet(), "normal stacked sections", "normal stacked sections", "normal stacked sections", "support guided education and consulting pages"),
        recipe("animated-navigation", "Animated navigation", setOf(WebsiteMotionTrigger.LOAD, WebsiteMotionTrigger.HOVER), 300, "ease-out", WebsiteMotionIntensity.SUBTLE, 1, emptySet(), "keep menu instant", "instant menu", "instant menu", "clarify site structure"),
        recipe("interactive-gallery", "Interactive gallery", setOf(WebsiteMotionTrigger.HOVER, WebsiteMotionTrigger.POINTER), 420, "ease-out", WebsiteMotionIntensity.MODERATE, 3, emptySet(), "tap-to-open cards in future integration", "static gallery", "static gallery", "make visual work browsable"),
        recipe("animated-loading-experience", "Animated loading experience", setOf(WebsiteMotionTrigger.LOAD), 700, "ease-out", WebsiteMotionIntensity.SUBTLE, 2, emptySet(), "skip loader after first paint", "no loader", "no loader", "mask asset loading only when necessary"),
        recipe("scroll-video-sequence", "Scroll-controlled video sequence", setOf(WebsiteMotionTrigger.SCROLL), 1200, "linear", WebsiteMotionIntensity.CINEMATIC, 7, setOf("video-optional"), "poster frames", "poster image", "poster image", "support cinematic product explanation"),
        recipe("interactive-3d-environment", "Interactive 3D environment", setOf(WebsiteMotionTrigger.POINTER, WebsiteMotionTrigger.SCROLL), 1600, "ease-out", WebsiteMotionIntensity.CINEMATIC, 9, setOf("threejs-optional"), "static environment render", "static fallback", "static fallback", "create immersive spatial websites only for suitable briefs")
    )

    private fun recipe(
        id: String,
        title: String,
        triggers: Set<WebsiteMotionTrigger>,
        durationMs: Int,
        easing: String,
        intensity: WebsiteMotionIntensity,
        performanceCost: Int,
        dependencies: Set<String>,
        mobileBehavior: String,
        reducedMotionFallback: String,
        noWebGlFallback: String,
        purpose: String
    ): WebsiteMotionRecipe = WebsiteMotionRecipe(id, title, triggers, durationMs, easing, intensity, performanceCost, dependencies, mobileBehavior, reducedMotionFallback, noWebGlFallback, purpose)
}
