package com.jarvis.assistant.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIdentityVerifierTest {

    @Test
    fun formatFingerprintGroupsIntoReadableColonRows() {
        val raw = "a1b2c3d4e5f60718a1b2c3d4e5f60718"
        val formatted = AppIdentityVerifier.formatFingerprint(raw)
        val rows = formatted.split("\n")
        assertEquals(2, rows.size)
        assertTrue(rows[0].startsWith("A1:B2:C3:D4"))
        assertTrue(rows[1].endsWith("07:18"))
    }

    @Test
    fun formatFingerprintPreservesShortFallbacks() {
        assertEquals("Unavailable", AppIdentityVerifier.formatFingerprint("Unavailable"))
    }
}
