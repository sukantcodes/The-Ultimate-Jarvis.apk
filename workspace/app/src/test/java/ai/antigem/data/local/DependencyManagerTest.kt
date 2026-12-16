package ai.antigem.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DependencyManagerTest {

    @Test
    fun classifyCompanionCompatibilityHandlesAllStates() {
        val ownSig = setOf("AA:BB".replace(":", ""))
        val otherSig = setOf("CCDD")

        val compatibleApp = DependencyManager.InstalledAppInfo("ai.jarrvis.x11", "1.0.0", 1, ownSig)
        assertEquals(
            DependencyManager.CompanionCompat.COMPATIBLE,
            DependencyManager.classifyCompanionCompatibility("ai.jarrvis.x11", compatibleApp, null, ownSig)
        )

        val mismatchedSigner = DependencyManager.InstalledAppInfo("ai.jarrvis.x11", "1.0.0", 1, otherSig)
        assertEquals(
            DependencyManager.CompanionCompat.WRONG_PACKAGE_OR_SIGNER,
            DependencyManager.classifyCompanionCompatibility("ai.jarrvis.x11", mismatchedSigner, null, ownSig)
        )

        val legacyVariant = DependencyManager.InstalledAppInfo("com.termux.x11", "1.0.0", 1, otherSig)
        assertEquals(
            DependencyManager.CompanionCompat.WRONG_PACKAGE_OR_SIGNER,
            DependencyManager.classifyCompanionCompatibility("ai.jarrvis.x11", null, legacyVariant, ownSig)
        )

        assertEquals(
            DependencyManager.CompanionCompat.NOT_INSTALLED,
            DependencyManager.classifyCompanionCompatibility("ai.jarrvis.x11", null, null, ownSig)
        )
    }

    @Test
    fun summarizeCountsRequiredAndOptionalSeparately() {
        val items = listOf(
            DependencyItem("a", "A", "", DependencyImportance.REQUIRED, DependencyStatus.INSTALLED, "1", "", ""),
            DependencyItem("b", "B", "", DependencyImportance.REQUIRED, DependencyStatus.MISSING, null, "", ""),
            DependencyItem("c", "C", "", DependencyImportance.OPTIONAL, DependencyStatus.OPTIONAL_NOT_INSTALLED, null, "", ""),
            DependencyItem("d", "D", "", DependencyImportance.OPTIONAL, DependencyStatus.INCOMPATIBLE, "1", "", "")
        )
        val summary = DependencyManager.summarize(items)
        assertEquals(1, summary.requiredReady)
        assertEquals(2, summary.requiredTotal)
        assertEquals(1, summary.missingRequired)
        assertEquals(1, summary.incompatibleCount)
        assertEquals(0, summary.optionalInstalled)
        assertEquals(2, summary.optionalTotal)
        assertFalse(summary.allRequiredReady)

        val okSummary = DependencyManager.summarize(
            listOf(
                DependencyItem("a", "A", "", DependencyImportance.REQUIRED, DependencyStatus.INSTALLED, "1", "", ""),
                DependencyItem("c", "C", "", DependencyImportance.OPTIONAL, DependencyStatus.OPTIONAL_NOT_INSTALLED, null, "", "")
            )
        )
        assertTrue(okSummary.allRequiredReady)
    }
}
