package com.jarvis.assistant.website.engine

enum class WebsiteAssetType {
    FONT,
    ICON,
    PHOTO,
    ILLUSTRATION,
    BACKGROUND,
    MODEL_3D,
    MOTION_RUNTIME,
    SCRIPT_RUNTIME
}

data class WebsiteAsset(
    val id: String,
    val type: WebsiteAssetType,
    val title: String,
    val tags: Set<String>,
    val format: String,
    val license: String,
    val attribution: String,
    val sourceUrl: String,
    val previewUrl: String?,
    val local: Boolean,
    val compatibility: Set<String>
)

data class WebsiteAssetQuery(
    val tags: Set<String> = emptySet(),
    val types: Set<WebsiteAssetType> = emptySet(),
    val requiredCompatibility: Set<String> = emptySet(),
    val limit: Int = 12
)

class WebsiteAssetRegistry(
    private val assets: List<WebsiteAsset> = WebsiteAssetCatalog.assets
) {
    fun count(): Int = assets.size

    fun all(): List<WebsiteAsset> = assets

    fun search(query: WebsiteAssetQuery): List<WebsiteAsset> {
        val normalizedTags = query.tags.map { it.lowercase() }.toSet()
        val normalizedCompatibility = query.requiredCompatibility.map { it.lowercase() }.toSet()
        return assets
            .asSequence()
            .filter { asset -> query.types.isEmpty() || asset.type in query.types }
            .filter { asset ->
                normalizedTags.isEmpty() || asset.tags.any { it.lowercase() in normalizedTags }
            }
            .filter { asset ->
                normalizedCompatibility.isEmpty() ||
                    normalizedCompatibility.all { needed ->
                        asset.compatibility.any { it.lowercase() == needed }
                    }
            }
            .sortedByDescending { asset -> scoreAsset(asset, normalizedTags, normalizedCompatibility) }
            .take(query.limit.coerceAtLeast(1))
            .toList()
    }

    fun byId(id: String): WebsiteAsset? = assets.firstOrNull { it.id == id }

    fun duplicatesBySource(): Map<String, List<WebsiteAsset>> =
        assets.groupBy { it.sourceUrl.trim().lowercase() }.filterValues { it.size > 1 }

    fun brokenRecords(): List<WebsiteAsset> =
        assets.filter {
            it.id.isBlank() ||
                it.title.isBlank() ||
                it.license.isBlank() ||
                it.sourceUrl.isBlank() ||
                it.format.isBlank()
        }

    private fun scoreAsset(
        asset: WebsiteAsset,
        tags: Set<String>,
        compatibility: Set<String>
    ): Int {
        val tagScore = asset.tags.count { it.lowercase() in tags } * 5
        val compatibilityScore = asset.compatibility.count { it.lowercase() in compatibility } * 3
        val localityScore = if (asset.local) 2 else 0
        return tagScore + compatibilityScore + localityScore
    }
}

object SeededWebsiteAssets {
    val assets: List<WebsiteAsset> = listOf(
        font("font-display-inter", "Inter", "https://fonts.google.com/specimen/Inter", setOf("saas", "corporate", "ui", "minimal")),
        font("font-serif-playfair", "Playfair Display", "https://fonts.google.com/specimen/Playfair+Display", setOf("luxury", "fashion", "editorial", "restaurant")),
        font("font-serif-cormorant", "Cormorant Garamond", "https://fonts.google.com/specimen/Cormorant+Garamond", setOf("luxury", "architecture", "photography")),
        font("font-display-space-grotesk", "Space Grotesk", "https://fonts.google.com/specimen/Space+Grotesk", setOf("technology", "futuristic", "3d", "automotive")),
        font("font-display-plus-jakarta", "Plus Jakarta Sans", "https://fonts.google.com/specimen/Plus+Jakarta+Sans", setOf("education", "real-estate", "saas")),
        font("font-mono-jetbrains", "JetBrains Mono", "https://fonts.google.com/specimen/JetBrains+Mono", setOf("developer", "technology", "dashboard")),
        icon("icon-arrow-up-right", "ArrowUpRight", setOf("navigation", "cta", "link")),
        icon("icon-shopping-bag", "ShoppingBag", setOf("ecommerce", "fashion", "checkout")),
        icon("icon-building-2", "Building2", setOf("architecture", "real-estate", "corporate")),
        icon("icon-sparkles", "Sparkles", setOf("creative", "agency", "premium")),
        icon("icon-car-front", "CarFront", setOf("automotive", "launch", "mobility")),
        icon("icon-graduation-cap", "GraduationCap", setOf("education", "course", "platform")),
        icon("icon-camera", "Camera", setOf("photography", "portfolio", "gallery")),
        remotePhoto("photo-luxury-fashion-editorial", "Luxury fashion editorial", "https://source.unsplash.com/1600x1100/?luxury,fashion,editorial", setOf("fashion", "luxury", "portrait")),
        remotePhoto("photo-minimal-architecture", "Minimal architecture", "https://source.unsplash.com/1600x1100/?minimal,architecture,interior", setOf("architecture", "minimal", "portfolio")),
        remotePhoto("photo-creative-studio", "Creative studio workspace", "https://source.unsplash.com/1600x1100/?creative,studio,design", setOf("creative", "agency", "color")),
        remotePhoto("photo-product-technology", "Premium technology product", "https://source.unsplash.com/1600x1100/?technology,product,studio", setOf("3d", "technology", "product")),
        remotePhoto("photo-boardroom-consulting", "Corporate advisory boardroom", "https://source.unsplash.com/1600x1100/?consulting,boardroom,business", setOf("corporate", "consulting", "business")),
        remotePhoto("photo-saas-dashboard", "Modern SaaS dashboard", "https://source.unsplash.com/1600x1100/?dashboard,software,analytics", setOf("saas", "software", "dashboard")),
        remotePhoto("photo-fine-dining", "Fine dining restaurant", "https://source.unsplash.com/1600x1100/?fine,dining,restaurant", setOf("restaurant", "hospitality", "premium")),
        remotePhoto("photo-futuristic-city", "Futuristic technology city", "https://source.unsplash.com/1600x1100/?futuristic,technology,neon", setOf("futuristic", "technology", "cyber")),
        remotePhoto("photo-luxury-real-estate", "Luxury real estate exterior", "https://source.unsplash.com/1600x1100/?luxury,real,estate,home", setOf("real-estate", "property", "home")),
        remotePhoto("photo-learning-platform", "Learning platform students", "https://source.unsplash.com/1600x1100/?education,learning,students", setOf("education", "course", "learning")),
        remotePhoto("photo-automotive-detail", "Automotive performance detail", "https://source.unsplash.com/1600x1100/?automotive,performance,car", setOf("automotive", "mobility", "launch")),
        remotePhoto("photo-photography-portfolio", "Photography portfolio scene", "https://source.unsplash.com/1600x1100/?photography,portrait,gallery", setOf("photography", "portfolio", "gallery")),
        background("bg-soft-grain", "Soft procedural grain", setOf("texture", "minimal", "premium")),
        background("bg-radial-mesh", "Radial mesh gradient", setOf("gradient", "creative", "saas")),
        background("bg-liquid-depth", "Liquid depth field", setOf("liquid", "futuristic", "3d")),
        runtime("runtime-threejs", "Three.js module runtime", "https://unpkg.com/three@0.160.0/build/three.module.js", "javascript", setOf("3d", "webgl", "product")),
        runtime("runtime-gsap", "GSAP runtime", "https://cdn.jsdelivr.net/npm/gsap@3.12.5/index.js", "javascript", setOf("motion", "scroll", "animation")),
        runtime("runtime-lottie-player", "Lottie player runtime", "https://unpkg.com/@lottiefiles/lottie-player@2.0.8/dist/lottie-player.js", "javascript", setOf("lottie", "motion", "animation")),
        runtime("runtime-rive", "Rive web runtime", "https://unpkg.com/@rive-app/canvas@2.18.0/rive.js", "javascript", setOf("rive", "motion", "canvas"))
    )

    private fun font(id: String, title: String, source: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(
            id = id,
            type = WebsiteAssetType.FONT,
            title = title,
            tags = tags + "typography",
            format = "font-family",
            license = "SIL Open Font License or Google Fonts listed license",
            attribution = "$title via Google Fonts",
            sourceUrl = source,
            previewUrl = source,
            local = false,
            compatibility = setOf("html", "css", "android-webview")
        )

    private fun icon(id: String, title: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(
            id = id,
            type = WebsiteAssetType.ICON,
            title = title,
            tags = tags + "icon",
            format = "svg-symbol",
            license = "ISC License",
            attribution = "$title icon style compatible with Lucide",
            sourceUrl = "https://lucide.dev/icons/${title.replace(Regex("([a-z])([A-Z])"), "$1-$2").lowercase()}",
            previewUrl = null,
            local = false,
            compatibility = setOf("html", "svg", "css")
        )

    private fun remotePhoto(id: String, title: String, source: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(id, WebsiteAssetType.PHOTO, title, tags + "image", "remote-photo", "Unsplash License", "Photo loaded from Unsplash Source; verify final image attribution before commercial export", source, source, false, setOf("html", "image", "responsive"))

    private fun background(id: String, title: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(id, WebsiteAssetType.BACKGROUND, title, tags + "background", "css-generated", "Original generated CSS", "Generated CSS pattern by Jarvis", "local://jarvis/generated-backgrounds/$id", null, true, setOf("html", "css", "reduced-motion"))

    private fun runtime(id: String, title: String, source: String, format: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(id, WebsiteAssetType.SCRIPT_RUNTIME, title, tags + "runtime", format, "Upstream package license applies", "$title from public package registry; pin and mirror in production builds", source, null, false, setOf("html", "javascript", "fallback-required"))
}
