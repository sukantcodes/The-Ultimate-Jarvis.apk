package com.jarvis.assistant.comm

import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeParser
import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppRuntimeStateTest {

    @Test
    fun parseProbeExtractsRealFields() {
        val out = """
            some preamble
            JARVIS_PROBE:wa_mcp=1 wa_bridge=1 sup=0 session=1 port=47311 arch=aarch64
        """.trimIndent()
        val p = WhatsAppRuntimeParser.parseProbe(out)
        assertNotNull(p)
        assertTrue(p!!.waMcpExists)
        assertTrue(p.waBridgeExists)
        assertFalse(p.supervisorAlive)
        assertTrue(p.sessionDbExists)
        assertEquals(47311, p.port)
        assertEquals("aarch64", p.arch)
    }

    @Test
    fun parseQrAndStateEvents() {
        val qr = WhatsAppRuntimeParser.parseQrPayload("JARVIS_QR_DATA:jarvis:2@ABCDEFGHIJKLMNOPQRSTUV1234567890")
        assertEquals("2@ABCDEFGHIJKLMNOPQRSTUV1234567890", qr)

        val pairEvt = WhatsAppRuntimeParser.parsePairStateEvent("JARVIS_PAIR_STATE:jarvis:connected:919876543210@s.whatsapp.net")
        assertEquals("connected", pairEvt?.state)
        assertEquals("919876543210@s.whatsapp.net", pairEvt?.detail)

        val code = WhatsAppRuntimeParser.parsePairCode("[jarvis] code d'appairage : ABCD-1234")
        assertEquals("ABCD-1234", code)
    }

    @Test
    fun tokenExtractionAndScrubbing() {
        val fakeToken = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val raw = "ok\nJARVIS_TOKEN_BEGIN\n$fakeToken\nJARVIS_TOKEN_END\nAuthorization: Bearer secret_token_value_12345"
        assertEquals(fakeToken, WhatsAppRuntimeParser.extractToken(raw))
        val scrubbed = WhatsAppRuntimeParser.scrubSensitive(raw)
        assertFalse(scrubbed.contains(fakeToken))
        assertFalse(scrubbed.contains("secret_token_value_12345"))
    }

    @Test
    fun phoneAndJidHelpers() {
        assertEquals("919876543210", WhatsAppRuntimeParser.sanitizePhoneDigits("+91 98765-43210"))
        assertNull(WhatsAppRuntimeParser.sanitizePhoneDigits("09876543210"))
        assertNull(WhatsAppRuntimeParser.sanitizePhoneDigits("1234"))
        assertEquals("••••3210", WhatsAppRuntimeParser.maskJid("919876543210:12@s.whatsapp.net"))
    }

    @Test
    fun sessionStatusDetectionAndBackendMapping() {
        val (ok, jid) = WhatsAppRuntimeParser.parseSessionConnected("""{"state":"connected","jid":"919876543210@s.whatsapp.net"}""", "jarvis")
        assertTrue(ok)
        assertEquals("919876543210@s.whatsapp.net", jid)

        val (expiredOk, _) = WhatsAppRuntimeParser.parseSessionConnected("error: logged_out by phone", "jarvis")
        assertFalse(expiredOk)

        assertEquals("connected", WhatsAppRuntimeState.CONNECTED.toBackendStatus())
        assertEquals("healthy", WhatsAppRuntimeState.CONNECTED.toBackendHealth())
        assertEquals("session_expired", WhatsAppRuntimeState.SESSION_EXPIRED.toBackendStatus())
        assertEquals("pairing", WhatsAppRuntimeState.AWAITING_PAIRING.toBackendStatus())
    }
}
