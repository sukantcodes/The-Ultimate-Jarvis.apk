package com.jarvis.assistant.tools.github

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import kotlinx.coroutines.delay
import java.net.URLEncoder

/**
 * GitHub account sign-in with the OAuth device flow. It needs only the public client id of an OAuth app that has
 * "Device Flow" switched on; there is no client secret in the APK.
 */
class GitHubDeviceLogin(private val transport: HttpTransport, private val clientId: String) {

    data class Code(val deviceCode: String, val userCode: String, val verificationUri: String, val intervalSec: Long, val expiresInSec: Long)

    suspend fun requestCode(): Code {
        val reply = post("https://github.com/login/device/code", mapOf("client_id" to clientId, "scope" to SCOPES))
        val device = reply.text("device_code")
        val user = reply.text("user_code")
        if (device == null || user == null) {
            error(reply.text("error_description") ?: "GitHub ne code nahi diya. Client ID aur Device Flow check karo.")
        }
        return Code(
            device, user,
            reply.text("verification_uri") ?: "https://github.com/login/device",
            reply.text("interval")?.toLongOrNull() ?: 5L,
            reply.text("expires_in")?.toLongOrNull() ?: 900L
        )
    }

    /** Waits until the person approves the code on GitHub and returns the access token. */
    suspend fun awaitToken(code: Code, pause: suspend (Long) -> Unit = { delay(it) }): String {
        var interval = code.intervalSec.coerceAtLeast(1L)
        var waited = 0L
        while (waited < code.expiresInSec) {
            pause(interval * 1000)
            waited += interval
            val reply = post(
                "https://github.com/login/oauth/access_token",
                mapOf("client_id" to clientId, "device_code" to code.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
            )
            reply.text("access_token")?.let { return it }
            when (reply.text("error")) {
                "authorization_pending", null -> Unit
                "slow_down" -> interval += 5
                "access_denied" -> error("Aapne GitHub par login cancel kiya")
                else -> error(reply.text("error_description") ?: "GitHub login fail ho gaya")
            }
        }
        error("Code expire ho gaya, dobara Connect dabao")
    }

    private suspend fun post(url: String, fields: Map<String, String>): JsonObject {
        val body = fields.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val response = try {
            transport.execute(
                HttpRequestSpec(
                    "POST", url,
                    mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
                    HttpBody.Text("application/x-www-form-urlencoded", body)
                )
            )
        } catch (e: java.io.IOException) {
            // The network often drops while switching to the browser; the next poll tries again.
            return JsonObject()
        }
        return runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrDefault(JsonObject())
    }

    private fun JsonObject.text(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

    private companion object { const val SCOPES = "repo read:org workflow" }
}
