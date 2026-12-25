package com.jarvis.assistant.tools.mcp

import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpResponse
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.provider.WsProbe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpOAuthTest {
    private class Vault : OAuthTokenVault {
        val saved = HashMap<String, String>()
        override fun read(id: String) = saved[id]
        override fun write(id: String, value: String): Boolean { saved[id] = value; return true }
        override fun erase(id: String) { saved.remove(id) }
    }

    private class Web(private val answer: (HttpRequestSpec) -> HttpResponse) : HttpTransport {
        override suspend fun execute(request: HttpRequestSpec) = answer(request)
        override fun streamLines(request: HttpRequestSpec): Flow<String> = emptyFlow()
        override suspend fun probeWebSocket(request: HttpRequestSpec, firstMessage: String, timeoutMs: Long): WsProbe = error("unused")
    }

    private val url = "https://mcp.example.com/mcp"

    private fun web() = Web { request ->
        when (request.url) {
            url -> HttpResponse(401, "", mapOf("WWW-Authenticate" to "Bearer resource_metadata=\"https://mcp.example.com/meta\", scope=\"read write\""))
            "https://mcp.example.com/meta" -> HttpResponse(200, """{"resource":"$url","authorization_servers":["https://auth.example.com"]}""")
            "https://auth.example.com/.well-known/oauth-authorization-server" -> HttpResponse(
                200,
                """{"issuer":"https://auth.example.com","authorization_endpoint":"https://auth.example.com/authorize","token_endpoint":"https://auth.example.com/token","registration_endpoint":"https://auth.example.com/register"}"""
            )
            "https://auth.example.com/token" -> HttpResponse(200, """{"access_token":"a1","refresh_token":"r1","expires_in":3600}""")
            else -> HttpResponse(404, "")
        }
    }

    @Test
    fun pkceMatchesTheRfcExample() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", McpOAuth.pkce("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk").challenge)
    }

    @Test
    fun discoversSignInAndKeepsTheTokenForThatAddressOnly() = runBlocking {
        val oauth = McpOAuth(web(), Vault())
        val probe = oauth.probe(url) as McpOAuth.Probe.SignIn
        assertEquals("read write", probe.server.scope)
        val client = McpOAuth.Client("c1", null)
        val login = oauth.authorizationUrl(probe.server, client, "http://127.0.0.1:5000/callback", "s1", McpOAuth.pkce())
        assertTrue(login.startsWith("https://auth.example.com/authorize?"))
        assertTrue(login.contains("code_challenge_method=S256"))
        oauth.finish("demo", url, probe.server, client, "http://127.0.0.1:5000/callback", "code", McpOAuth.pkce())
        assertEquals("a1", oauth.bearer("demo", url))
        assertNull(oauth.bearer("demo", "https://other.example.com/mcp"))
        oauth.signOut("demo")
        assertNull(oauth.bearer("demo", url))
    }
}
