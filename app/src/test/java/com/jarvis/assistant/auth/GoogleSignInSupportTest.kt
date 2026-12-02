package com.jarvis.assistant.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleSignInSupportTest {
    @Test
    fun `hashed nonce is the SHA-256 hex of the raw nonce`() {
        // SHA-256("abc") test vector
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            GoogleSignInSupport.hashedNonce("abc")
        )
    }

    @Test
    fun `raw nonces are long, hex and unique`() {
        val a = GoogleSignInSupport.newRawNonce()
        val b = GoogleSignInSupport.newRawNonce()
        assertEquals(64, a.length)
        assertTrue(a.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(a, b)
    }

    @Test
    fun `a valid web client id is kept`() {
        val id = "684324005847-mqf8reui1gqtu9v70s02dci56dt4j64i.apps.googleusercontent.com"
        assertEquals(id, GoogleSignInSupport.normalizeWebClientId(id))
        assertEquals(id, GoogleSignInSupport.normalizeWebClientId("  $id\n"))
    }

    @Test
    fun `a doubled suffix is repaired`() {
        val fixed = "684324005847-mqf8reui1gqtu9v70s02dci56dt4j64i.apps.googleusercontent.com"
        assertEquals(fixed, GoogleSignInSupport.normalizeWebClientId(fixed + ".apps.googleusercontent.com"))
    }

    @Test
    fun `blank or malformed values give no client id`() {
        assertEquals("", GoogleSignInSupport.normalizeWebClientId(null))
        assertEquals("", GoogleSignInSupport.normalizeWebClientId("   "))
        assertEquals("", GoogleSignInSupport.normalizeWebClientId("684324005847-abc"))
        assertEquals("", GoogleSignInSupport.normalizeWebClientId(".apps.googleusercontent.com"))
        assertEquals("", GoogleSignInSupport.normalizeWebClientId("bad id!.apps.googleusercontent.com"))
    }
}
