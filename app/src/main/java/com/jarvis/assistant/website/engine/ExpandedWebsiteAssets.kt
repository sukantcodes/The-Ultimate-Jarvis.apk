package com.jarvis.assistant.website.engine

/** Additional curated records for the expanded category families. */
object ExpandedWebsiteAssets {
    val assets: List<WebsiteAsset> = listOf(
        font("font-serif-newsreader", "Newsreader", "https://fonts.google.com/specimen/Newsreader", setOf("news", "blog", "editorial", "longform")),
        font("font-sans-manrope", "Manrope", "https://fonts.google.com/specimen/Manrope", setOf("healthcare", "financial", "admin", "business")),
        font("font-display-bricolage", "Bricolage Grotesque", "https://fonts.google.com/specimen/Bricolage+Grotesque", setOf("community", "event", "creative", "travel")),
        font("font-display-sora", "Sora", "https://fonts.google.com/specimen/Sora", setOf("gaming", "entertainment", "documentation", "technology")),
        icon("icon-hotel", "Hotel", setOf("hotel", "travel", "hospitality")),
        icon("icon-map", "Map", setOf("travel", "event", "location")),
        icon("icon-heart-pulse", "HeartPulse", setOf("healthcare", "care", "clinic")),
        icon("icon-landmark", "Landmark", setOf("financial", "banking", "trust")),
        icon("icon-newspaper", "Newspaper", setOf("news", "editorial", "blog")),
        icon("icon-book-open", "BookOpen", setOf("blog", "documentation", "education")),
        icon("icon-layout-dashboard", "LayoutDashboard", setOf("dashboard", "admin", "web-application")),
        icon("icon-users", "Users", setOf("community", "event", "membership")),
        icon("icon-ticket", "Ticket", setOf("event", "entertainment", "ticketing")),
        icon("icon-gamepad-2", "Gamepad2", setOf("gaming", "entertainment", "launch")),
        icon("icon-code-2", "Code2", setOf("documentation", "developer", "api")),
        remotePhoto("photo-personal-creator-desk", "Personal creator desk", "https://source.unsplash.com/1600x1100/?creator,desk,journal", setOf("personal", "creator", "blog")),
        remotePhoto("photo-boutique-hotel-suite", "Boutique hotel suite", "https://source.unsplash.com/1600x1100/?boutique,hotel,suite", setOf("hotel", "hospitality", "travel")),
        remotePhoto("photo-expedition-landscape", "Expedition landscape", "https://source.unsplash.com/1600x1100/?travel,expedition,landscape", setOf("travel", "atlas", "destination")),
        remotePhoto("photo-healthcare-consult", "Healthcare consultation", "https://source.unsplash.com/1600x1100/?healthcare,doctor,consultation", setOf("healthcare", "clinic", "care")),
        remotePhoto("photo-fintech-interface", "Fintech product interface", "https://source.unsplash.com/1600x1100/?fintech,finance,dashboard", setOf("financial", "fintech", "dashboard")),
        remotePhoto("photo-newsroom-desk", "Newsroom editorial desk", "https://source.unsplash.com/1600x1100/?newsroom,editorial,journalism", setOf("news", "editorial", "journalism")),
        remotePhoto("photo-longform-writing", "Longform writing workspace", "https://source.unsplash.com/1600x1100/?writing,notebook,essay", setOf("blog", "longform", "writing")),
        remotePhoto("photo-admin-operations", "Operations command center", "https://source.unsplash.com/1600x1100/?operations,analytics,control", setOf("admin", "dashboard", "operations")),
        remotePhoto("photo-community-meetup", "Community meetup", "https://source.unsplash.com/1600x1100/?community,meetup,people", setOf("community", "membership", "event")),
        remotePhoto("photo-event-stage", "Event stage lighting", "https://source.unsplash.com/1600x1100/?event,stage,conference", setOf("event", "stage", "ticketing")),
        remotePhoto("photo-entertainment-premiere", "Entertainment premiere", "https://source.unsplash.com/1600x1100/?cinema,premiere,streaming", setOf("entertainment", "premiere", "media")),
        remotePhoto("photo-gaming-world", "Gaming world environment", "https://source.unsplash.com/1600x1100/?gaming,world,esports", setOf("gaming", "world", "3d")),
        remotePhoto("photo-documentation-code", "Developer documentation code", "https://source.unsplash.com/1600x1100/?developer,code,documentation", setOf("documentation", "developer", "api")),
        background("bg-topographic-atlas", "Topographic atlas pattern", setOf("travel", "map", "pattern")),
        background("bg-ledger-grid", "Ledger data grid", setOf("financial", "dashboard", "grid")),
        background("bg-stage-lights", "Stage light field", setOf("event", "entertainment", "gradient")),
        background("bg-clinical-calm", "Clinical calm surface", setOf("healthcare", "care", "background")),
        background("bg-docs-grid", "Documentation grid surface", setOf("documentation", "developer", "code"))
    )

    private fun font(id: String, title: String, source: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(id, WebsiteAssetType.FONT, title, tags + "typography", "font-family", "SIL Open Font License or Google Fonts listed license", "$title via Google Fonts", source, source, false, setOf("html", "css", "android-webview"))

    private fun icon(id: String, title: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(id, WebsiteAssetType.ICON, title, tags + "icon", "svg-symbol", "ISC License", "$title icon style compatible with Lucide", "https://lucide.dev/icons/${title.replace(Regex("([a-z])([A-Z])"), "$1-$2").lowercase()}", null, false, setOf("html", "svg", "css"))

    private fun remotePhoto(id: String, title: String, source: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(id, WebsiteAssetType.PHOTO, title, tags + "image", "remote-photo", "Unsplash License", "Photo loaded from Unsplash Source; verify final image attribution before commercial export", source, source, false, setOf("html", "image", "responsive"))

    private fun background(id: String, title: String, tags: Set<String>): WebsiteAsset =
        WebsiteAsset(id, WebsiteAssetType.BACKGROUND, title, tags + "background", "css-generated", "Original generated CSS", "Generated CSS pattern by Jarvis", "local://jarvis/generated-backgrounds/$id", null, true, setOf("html", "css", "reduced-motion"))
}