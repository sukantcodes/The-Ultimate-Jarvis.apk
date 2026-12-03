package com.jarvis.assistant.selfimprove

import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfImproveAccessTest {
    @Test fun ownerEmailIsAccepted() {
        assertTrue(SelfImproveAccess.isOwnerEmail("sukantxplodeprime@gmail.com"))
    }

    @Test fun comparisonIgnoresCaseAndSurroundingSpaces() {
        assertTrue(SelfImproveAccess.isOwnerEmail("  SukantXplodePrime@Gmail.com "))
    }

    @Test fun lookAlikeAndAliasAddressesAreRejected() {
        val impostors = listOf(
            "sukantxplodeprime+jarvis@gmail.com",
            "sukantxplodeprime@gmail.com.evil.com",
            "xsukantxplodeprime@gmail.com",
            "sukantxplodeprime@googlemail.com",
            "sukant.xplodeprime@gmail.com",
            "someone@gmail.com",
            ""
        )
        impostors.forEach { assertFalse(it, SelfImproveAccess.isOwnerEmail(it)) }
    }

    @Test fun guestsHaveNoEmailAndAreRejected() {
        assertFalse(SelfImproveAccess.isOwnerEmail(null))
    }

    @Test fun ownerEmailMatchesTheOneInTheRulebook() {
        assertEquals("sukantxplodeprime@gmail.com", SelfImproveAccess.OWNER_EMAIL)
    }

    @Test fun selfImprovementToolsAreHiddenFromEveryoneButTheOwner() {
        val spec = ToolSpec("self_improve_note", "x", risk = Risk.READ, group = SelfImproveAccess.GROUP)
        assertFalse(SelfImproveAccess.canSee(spec, owner = false))
        assertTrue(SelfImproveAccess.canSee(spec, owner = true))
    }

    @Test fun ordinaryToolsDoNotDependOnWhoIsSignedIn() {
        val spec = ToolSpec("web_search", "x", risk = Risk.READ, group = "web")
        assertTrue(SelfImproveAccess.canSee(spec, owner = false))
    }
}
