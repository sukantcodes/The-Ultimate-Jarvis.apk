package com.jarvis.assistant.website.engine

/**
 * The single list of design families the engine selects from.
 *
 * [SeededWebsiteDesignFamilies] holds the twelve families the standard audit
 * scenarios were built around. [ExpandedWebsiteDesignFamilies] adds coverage for
 * the remaining [WebsiteCategory] values, which previously had no dedicated
 * family and fell back to an unrelated one.
 *
 * The seeded families stay first so registry ordering, and therefore every
 * existing selection, is unchanged.
 */
object WebsiteDesignCatalog {

    val families: List<WebsiteDesignFamily> = buildFamilies()

    /** Categories that have at least one family declaring them directly. */
    fun coveredCategories(): Set<WebsiteCategory> =
        families.flatMap { it.compatibleWebsiteCategories }.toSet()

    /** Categories with no dedicated family, which therefore rely on scoring fallback. */
    fun uncoveredCategories(): Set<WebsiteCategory> =
        WebsiteCategory.entries.toSet() - coveredCategories()

    private fun buildFamilies(): List<WebsiteDesignFamily> {
        val combined = SeededWebsiteDesignFamilies.families + ExpandedWebsiteDesignFamilies.families
        val duplicates = combined.groupBy { it.id }.filterValues { it.size > 1 }.keys
        check(duplicates.isEmpty()) { "Duplicate website design family ids: ${duplicates.sorted()}" }
        return combined
    }
}