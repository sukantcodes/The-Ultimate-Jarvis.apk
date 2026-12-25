package com.jarvis.assistant.tools.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Where one server's sign-in is kept. The app backs this with the encrypted key vault. */
interface OAuthTokenVault {
    fun read(id: String): String?
    fun write(id: String, value: String): Boolean
    fun erase(id: String)
}

/**
 * "Sign in with your account" for any remote MCP server: discovery (RFC 9728 / RFC 8414), dynamic client
 * registration (RFC 7591) and the authorization code flow with PKCE. No developer keys are needed, so the same
 * code connects Notion, Linear, Supabase or a server the person typed in themselves.
 */
class McpOAuth(private val transport: HttpTransport, private val vault: OAuthTokenVault) {

    data class Server(
        val issuer: String?,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String?,
        val resource: String,
        val scope: String?
    )

    data class Client(val id: String, val secret: String?)

    data class Pkce(val verifier: String, val challenge: String)

    sealed class Probe {
        /** The server answers without signing in. */
        object Open : Probe()
        /** The person can sign in with their account. */
        data class SignIn(val server: Server) : Probe()
        /** The server does not let new apps register, so only an access token works. */
        object TokenOnly : Probe()
        data class Failed(val reason: String) : Probe()
    }

    suspend fun probe(mcpUrl: String): Probe {
        val hello = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"${McpHttpClient.LATEST_PROTOCOL}","capabilities":{},"clientInfo":{"name":"jarvis-assistant","version":"1.0"}}}"""
        val response = transport.execute(
            HttpRequestSpec(
                "POST", mcpUrl,
                mapOf("Content-Type" to "application/json", "Accept" to "application/json, text/event-stream"),
                HttpBody.Text("application/json", hello)
            )
        )
        if (response.code in 200..299) return Probe.Open
        if (response.code != 401) return Probe.Failed("Server ne HTTP ${response.code} diya")
        val challenge = response.headers.entries.firstOrNull { it.key.equals("www-authenticate", true) }?.value.orEmpty()
        val server = discover(mcpUrl, challenge)
        return if (server?.registrationEndpoint != null) Probe.SignIn(server) else Probe.TokenOnly
    }

    suspend fun discover(mcpUrl: String, challenge: String): Server? {
        val uri = URI(mcpUrl)
        val origin = "${uri.scheme}://${uri.rawAuthority}"
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val resourceDoc = listOfNotNull(
            parameter(challenge, "resource_metadata"),
            "$origin/.well-known/oauth-protected-resource$path",
            "$origin/.well-known/oauth-protected-resource"
        ).distinct().firstNotNullOfOrNull { getJson(it) }

        val issuer = resourceDoc?.getAsJsonArray("authorization_servers")?.firstOrNull()?.asString ?: origin
        val issuerUri = URI(issuer)
        val issuerOrigin = "${issuerUri.scheme}://${issuerUri.rawAuthority}"
        val issuerPath = issuerUri.rawPath.orEmpty().trimEnd('/')
        val meta = listOf(
            "$issuerOrigin/.well-known/oauth-authorization-server$issuerPath",
            "$issuerOrigin/.well-known/openid-configuration$issuerPath",
            "${issuer.trimEnd('/')}/.well-known/openid-configuration"
        ).distinct().firstNotNullOfOrNull { getJson(it)?.takeIf { doc -> doc.has("authorization_endpoint") } } ?: return null

        val authorization = meta.text("authorization_endpoint") ?: return null
        val token = meta.text("token_endpoint") ?: return null
        // Sign-in pages and token exchange must be encrypted.
        if (!authorization.startsWith("https://") || !token.startsWith("https://")) return null
        val scope = parameter(challenge, "scope")
            ?: resourceDoc?.getAsJsonArray("scopes_supported")?.joinToString(" ") { it.asString }?.takeIf { it.isNotBlank() }
        return Server(
            issuer = meta.text("issuer"),
            authorizationEndpoint = authorization,
            tokenEndpoint = token,
            registrationEndpoint = meta.text("registration_endpoint")?.takeIf { it.startsWith("https://") },
            resource = resourceDoc?.text("resource") ?: mcpUrl,
            scope = scope
        )
    }

    suspend fun register(server: Server, redirectUri: String): Client {
        val body = JsonObject().apply {
            addProperty("client_name", "Jarvis Assistant")
            addProperty("application_type", "native")
            add("redirect_uris", com.google.gson.JsonArray().apply { add(redirectUri) })
            add("grant_types", com.google.gson.JsonArray().apply { add("authorization_code"); add("refresh_token") })
            add("response_types", com.google.gson.JsonArray().apply { add("code") })
            addProperty("token_endpoint_auth_method", "none")
            server.scope?.let { addProperty("scope", it) }
        }
        val response = transport.execute(
            HttpRequestSpec(
                "POST", server.registrationEndpoint ?: error("Registration not supported"),
                mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
                HttpBody.Text("application/json", body.toString())
            )
        )
        val reply = parse(response.body)
        val id = reply?.text("client_id")
        if (response.code !in 200..299 || id == null) error("Is app ne Jarvis ko register nahi kiya (HTTP ${response.code})")
        return Client(id, reply.text("client_secret"))
    }

    fun authorizationUrl(server: Server, client: Client, redirectUri: String, state: String, pkce: Pkce): String {
        val query = linkedMapOf(
            "response_type" to "code",
            "client_id" to client.id,
            "redirect_uri" to redirectUri,
            "state" to state,
            "code_challenge" to pkce.challenge,
            "code_challenge_method" to "S256",
            "resource" to server.resource
        )
        server.scope?.let { query["scope"] = it }
        val separator = if ('?' in server.authorizationEndpoint) "&" else "?"
        return server.authorizationEndpoint + separator + form(query)
    }

    /** Swaps the code from the browser for tokens and remembers them under [key]. */
    suspend fun finish(key: String, mcpUrl: String, server: Server, client: Client, redirectUri: String, code: String, pkce: Pkce) {
        val fields = linkedMapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirectUri,
            "client_id" to client.id,
            "code_verifier" to pkce.verifier,
            "resource" to server.resource
        )
        client.secret?.let { fields["client_secret"] = it }
        val tokens = tokenRequest(server.tokenEndpoint, fields) ?: error("Login token nahi mila")
        save(key, mcpUrl, server.tokenEndpoint, server.resource, client, tokens, previousRefresh = null)
    }

    /** A usable access token for [key], refreshed when it is about to expire. Null when the person never signed in. */
    suspend fun bearer(key: String, mcpUrl: String, now: Long = System.currentTimeMillis()): String? = refreshLock.withLock {
        val saved = parse(vault.read(id(key)).orEmpty()) ?: return@withLock null
        // A token belongs to the address it was issued for and is never sent anywhere else.
        if (saved.text("url") != mcpUrl) return@withLock null
        val access = saved.text("access") ?: return@withLock null
        val expires = saved.get("expires")?.asLong ?: 0L
        if (expires == 0L || now < expires - 60_000L) return@withLock access
        val refresh = saved.text("refresh") ?: return@withLock access
        val client = Client(saved.text("client") ?: return@withLock access, saved.text("secret"))
        val endpoint = saved.text("token_endpoint") ?: return@withLock access
        val resource = saved.text("resource") ?: mcpUrl
        val fields = linkedMapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to client.id, "resource" to resource)
        client.secret?.let { fields["client_secret"] = it }
        val tokens = tokenRequest(endpoint, fields) ?: return@withLock access
        save(key, mcpUrl, endpoint, resource, client, tokens, previousRefresh = refresh)
        tokens.text("access_token")
    }

    fun signOut(key: String) = vault.erase(id(key))

    private fun save(key: String, url: String, endpoint: String, resource: String, client: Client, tokens: JsonObject, previousRefresh: String?) {
        val lifetime = tokens.get("expires_in")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
        val record = JsonObject().apply {
            addProperty("url", url)
            addProperty("token_endpoint", endpoint)
            addProperty("resource", resource)
            addProperty("client", client.id)
            client.secret?.let { addProperty("secret", it) }
            addProperty("access", tokens.text("access_token"))
            (tokens.text("refresh_token") ?: previousRefresh)?.let { addProperty("refresh", it) }
            addProperty("expires", if (lifetime > 0) System.currentTimeMillis() + lifetime * 1000 else 0L)
        }
        if (!vault.write(id(key), record.toString())) error("Phone par login secure tareeke se save nahi ho paaya")
    }

    private suspend fun tokenRequest(endpoint: String, fields: Map<String, String>): JsonObject? {
        val response = transport.execute(
            HttpRequestSpec(
                "POST", endpoint,
                mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
                HttpBody.Text("application/x-www-form-urlencoded", form(fields))
            )
        )
        return parse(response.body)?.takeIf { response.code in 200..299 && it.text("access_token") != null }
    }

    private suspend fun getJson(url: String): JsonObject? = try {
        if (!url.startsWith("https://")) null else {
            val response = transport.execute(HttpRequestSpec("GET", url, mapOf("Accept" to "application/json")))
            if (response.code in 200..299) parse(response.body) else null
        }
    } catch (e: java.io.IOException) {
        null
    }

    companion object {
        private val refreshLock = Mutex()

        private fun id(key: String) = "mcp_oauth_$key"

        private fun form(fields: Map<String, String>) =
            fields.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }

        private fun parse(text: String): JsonObject? =
            runCatching { JsonParser.parseString(text).takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()

        private fun JsonObject.text(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

        /** Reads `name="value"` out of a WWW-Authenticate header. */
        fun parameter(header: String, name: String): String? =
            Regex("(?:^|[\\s,])$name=\"([^\"]*)\"").find(header)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

        fun random(bytes: Int = 32): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

        fun pkce(verifier: String = random()): Pkce = Pkce(
            verifier,
            Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        )
    }
}
