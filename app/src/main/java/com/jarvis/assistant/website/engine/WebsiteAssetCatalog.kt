package com.jarvis.assistant.website.engine

/** The complete local metadata index used for deterministic asset discovery. */
object WebsiteAssetCatalog {
    val assets: List<WebsiteAsset> = buildAssets()

    private fun buildAssets(): List<WebsiteAsset> {
        val combined = SeededWebsiteAssets.assets + ExpandedWebsiteAssets.assets
        val duplicateIds = combined.groupBy { it.id }.filterValues { it.size > 1 }.keys
        check(duplicateIds.isEmpty()) { "Duplicate website asset ids: ${duplicateIds.sorted()}" }
        return combined
    }
}