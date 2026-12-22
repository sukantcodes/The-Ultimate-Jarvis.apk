package com.jarvis.assistant.agents

import com.jarvis.assistant.agents.model.AgentRuntimeMode
import com.jarvis.assistant.agents.opencode.OpenCodeEndpointConfig
import com.jarvis.assistant.agents.opencode.OpenCodeProtocolClient
import com.jarvis.assistant.agents.opencode.OpenCodeUnavailableException
import com.jarvis.assistant.tools.SecretRedactor
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenCodeProtocolClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun bridgeModeRoutesPrefixAndAuthHeadersAndParsesCatalogCapabilities() = runBlocking {
        val secret = "super-secret-ag-token-98765"
        val client = OpenCodeProtocolClient(
            configProvider = {
                OpenCodeEndpointConfig(
                    mode = AgentRuntimeMode.BRIDGE_HTTP,
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    bearerOrAgToken = secret
                )
            },
            redactor = SecretRedactor()
        )
        server.enqueue(MockResponse().setBody("""{"success":true,"installed":true,"running":true,"version":"2.1.0","logs":["ok"]}"""))
        val st = client.status().getOrThrow()
        assertTrue(st.installed)
        assertTrue(st.running)
        assertEquals("2.1.0", st.version)
        val req1 = server.takeRequest()
        assertEquals("/api/opencode/status", req1.path)
        assertEquals(secret, req1.getHeader("X-AG-Token"))

        // Provider & model discovery with honest capability flags
        server.enqueue(MockResponse().setBody("""{"data":[]}""")) // /integration
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"openrouter","name":"OpenRouter"}]}""")) // /provider
        val provs = client.listProviders().getOrThrow()
        assertEquals(1, provs.size)
        assertEquals("openrouter", provs[0].id)

        server.enqueue(
            MockResponse().setBody(
                """{"data":[
                    {"providerID":"openrouter","id":"vision-pro","name":"Vision Pro","type":"chat","enabled":true,
                     "capabilities":{"input":["text","image"],"reasoning":true,"toolcall":true},
                     "limit":{"context":128000,"output":8192},
                     "variants":[{"id":"low"},{"id":"high"}],
                     "cost":[{"input":0.0,"output":0.0}]},
                    {"providerID":"openrouter","id":"old-model","type":"chat","status":"deprecated"}
                ]}"""
            )
        )
        val models = client.listModels(mapOf("openrouter" to "OpenRouter"), "openrouter/vision-pro").getOrThrow()
        assertEquals(1, models.size) // deprecated model excluded
        val m = models[0]
        assertTrue(m.isDefault)
        assertTrue(m.isFree)
        assertTrue(m.supportsImages)
        assertTrue(m.supportsReasoning)
        assertTrue(m.supportsTools)
        assertEquals(128000L, m.contextWindow)
        assertEquals(listOf("low", "high"), m.variants)
        assertEquals("/api/opencode/x/integration", server.takeRequest().path)
        assertEquals("/api/opencode/x/provider", server.takeRequest().path)
        assertEquals("/api/opencode/x/model", server.takeRequest().path)
    }

    @Test
    fun bridgeModeSendsWorkspaceFramedAndEdgeHeaders() = runBlocking {
        val edgeSecret = "workspace-edge-secret-98765"
        val client = OpenCodeProtocolClient(
            configProvider = {
                OpenCodeEndpointConfig(
                    mode = AgentRuntimeMode.BRIDGE_HTTP,
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    bearerOrAgToken = "stale-legacy-token",
                    framedHeaderName = "x-agabcdefghijkl_9qx",
                    edgeHeaderName = "X-AntiGem-Key",
                    edgeHeaderValue = edgeSecret
                )
            }
        )
        server.enqueue(MockResponse().setBody("{}"))
        client.status().getOrThrow()
        val req = server.takeRequest()
        assertEquals("true", req.getHeader("x-agabcdefghijkl_9qx"))
        assertEquals(edgeSecret, req.getHeader("X-AntiGem-Key"))
        assertEquals(null, req.getHeader("X-AG-Token"))
        assertEquals(null, req.getHeader("Authorization"))
    }

    @Test
    fun directModeUsesBasicAuthAndClassifiesErrorsWithoutLeakingSecrets() = runBlocking {
        val secretPw = "ultra-secret-password-4242"
        val client = OpenCodeProtocolClient(
            configProvider = {
                OpenCodeEndpointConfig(
                    mode = AgentRuntimeMode.DIRECT_OPENCODE,
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    basicPassword = secretPw
                )
            }
        )
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom with $secretPw"}"""))
        val err = client.sendPrompt("ses_1", "msg_1", "hello").exceptionOrNull()!!
        assertFalse("Secret must be redacted from errors", err.message!!.contains(secretPw))
        val req = server.takeRequest()
        assertEquals("/api/session/ses_1/prompt", req.path)
        assertTrue(req.getHeader("Authorization")!!.startsWith("Basic "))
    }

    @Test
    fun bridgeOutdated404AndDisabled503ThrowTypedExceptions() = runBlocking {
        val client = OpenCodeProtocolClient(
            configProvider = {
                OpenCodeEndpointConfig(
                    mode = AgentRuntimeMode.BRIDGE_HTTP,
                    baseUrl = server.url("/").toString().trimEnd('/')
                )
            }
        )
        server.enqueue(MockResponse().setResponseCode(404).setBody("404 page not found"))
        val e1 = client.status().exceptionOrNull()
        assertTrue(e1 is OpenCodeUnavailableException && e1.outdated)

        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"disabled":true}"""))
        val e2 = client.status().exceptionOrNull()
        assertTrue(e2 is OpenCodeUnavailableException && e2.disabled)
    }

    @Test
    fun sseEventStreamParsesFramedEventsAndSkipsHeartbeats() = runBlocking {
        val client = OpenCodeProtocolClient(
            configProvider = {
                OpenCodeEndpointConfig(
                    mode = AgentRuntimeMode.DIRECT_OPENCODE,
                    baseUrl = server.url("/").toString().trimEnd('/')
                )
            }
        )
        val sseBody = buildString {
            append(": heartbeat\n\n")
            append("data: {\"type\":\"session.text.delta\",\"properties\":{\"sessionID\":\"s1\",\"assistantMessageID\":\"a1\",\"delta\":\"Hi \"}}\n\n")
            append("data: {\"type\":\"session.execution.succeeded\",\"properties\":{\"sessionID\":\"s1\"}}\n\n")
        }
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )
        val events = client.events(onConnected = {}, onDisconnected = {}).take(2).toList()
        assertEquals(2, events.size)
        assertEquals("session.text.delta", events[0].type)
        assertEquals("s1", events[0].sessionId)
        assertEquals("Hi ", events[0].data.get("delta").asString)
        assertEquals("session.execution.succeeded", events[1].type)
    }

    @Test
    fun permissionReplyAndRulesUseOpenCodeV2Schema() = runBlocking {
        val client = OpenCodeProtocolClient(
            configProvider = {
                OpenCodeEndpointConfig(
                    mode = AgentRuntimeMode.DIRECT_OPENCODE,
                    baseUrl = server.url("/").toString().trimEnd('/')
                )
            }
        )
        server.enqueue(MockResponse().setBody("{}"))
        client.replyPermission("ses_1", "perm_9", "reject", "not needed").getOrThrow()
        val permReq = server.takeRequest()
        assertEquals("/api/session/ses_1/permission/perm_9/reply", permReq.path)
        val permBody = permReq.body.readUtf8()
        assertTrue("Expected v2 decision field, got: $permBody", permBody.contains("\"decision\":\"reject\""))
        assertTrue(permBody.contains("\"message\":\"not needed\""))
        assertFalse("Must not send legacy reply key", permBody.contains("\"reply\":"))

        val autoRules = OpenCodeProtocolClient.permissionRulesJson(
            com.jarvis.assistant.agents.opencode.OpenCodePreferences.MODE_AUTO,
            agentRole = "plan"
        )!!
        assertEquals(2, autoRules.size())
        assertEquals("allow", autoRules[0].asJsonObject.get("effect").asString)
        assertEquals("*", autoRules[0].asJsonObject.get("action").asString)
        assertEquals("*", autoRules[0].asJsonObject.get("resource").asString)
        assertEquals("deny", autoRules[1].asJsonObject.get("effect").asString)
        assertEquals("edit", autoRules[1].asJsonObject.get("action").asString)

        val askRules = OpenCodeProtocolClient.permissionRulesJson(
            com.jarvis.assistant.agents.opencode.OpenCodePreferences.MODE_ASK,
            agentRole = "build"
        )!!
        assertEquals(5, askRules.size())
        assertTrue(askRules.all { it.asJsonObject.has("action") && it.asJsonObject.has("resource") && it.asJsonObject.has("effect") })
    }
}
