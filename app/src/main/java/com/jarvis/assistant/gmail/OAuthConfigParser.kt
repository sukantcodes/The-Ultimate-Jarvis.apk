package com.jarvis.assistant.gmail

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Parses public OAuth client metadata JSON (Android OAuth client JSON, installed/web client JSON,
 * or google-services.json). Any confidential `client_secret` field present in imported JSON is
 * explicitly ignored and never returned or persisted.
 */
object OAuthConfigParser {

    sealed class ParseResult {
        data class Valid(val config: ParsedOAuthConfig) : ParseResult()
        data class Invalid(val reason: String) : ParseResult()
    }

    fun parse(rawJson: String): ParseResult {
        val text = rawJson.trim()
        if (text.isEmpty()) return ParseResult.Invalid("Paste or select an OAuth JSON configuration first.")

        val root = try {
            JsonParser.parseString(text).takeIf { it.isJsonObject }?.asJsonObject
        } catch (e: Exception) {
            return ParseResult.Invalid("Invalid JSON syntax: ${e.message ?: "malformed JSON"}")
        } ?: return ParseResult.Invalid("Configuration must be a JSON object.")

        var strippedSecret = containsSecretField(root)

        // Format 1: Android/Desktop/Web Cloud Console download: {"installed":{...}} or {"android":{...}} or {"web":{...}}
        for (section in listOf("android", "installed", "web")) {
            val obj = root.getAsJsonObjectOrNull(section) ?: continue
            strippedSecret = strippedSecret || containsSecretField(obj)
            val clientId = obj.stringOrNull("client_id")
            if (!clientId.isNullOrBlank()) {
                val redirect = obj.firstStringInArray("redirect_uris")
                return validateParsed(
                    clientId = clientId,
                    projectId = obj.stringOrNull("project_id") ?: root.stringOrNull("project_id"),
                    clientType = section,
                    packageName = obj.stringOrNull("package_name"),
                    redirectUri = redirect,
                    strippedSecret = strippedSecret
                )
            }
        }

        // Format 2: google-services.json
        val projectInfo = root.getAsJsonObjectOrNull("project_info")
        val clients = root.get("client")?.takeIf { it.isJsonArray }?.asJsonArray
        if (clients != null && clients.size() > 0) {
            val candidates = clients.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
            for (clientObj in candidates) {
                val androidInfo = clientObj.getAsJsonObjectOrNull("client_info")?.getAsJsonObjectOrNull("android_client_info")
                val pkg = androidInfo?.stringOrNull("package_name")
                val oauthArr = clientObj.get("oauth_client")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                var fallbackId: String? = null
                var fallbackType = "oauth_client"
                for (entryEl in oauthArr) {
                    val entry = entryEl.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    strippedSecret = strippedSecret || containsSecretField(entry)
                    val cid = entry.stringOrNull("client_id") ?: continue
                    val typeCode = entry.get("client_type")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
                    if (typeCode == 1 || (entry.has("android_info") && cid.isNotBlank())) {
                        return validateParsed(
                            clientId = cid,
                            projectId = projectInfo?.stringOrNull("project_id"),
                            clientType = "android",
                            packageName = pkg,
                            redirectUri = null,
                            strippedSecret = strippedSecret
                        )
                    }
                    if (fallbackId == null) {
                        fallbackId = cid
                        fallbackType = if (typeCode == 3) "web" else "oauth_client"
                    }
                }
                if (fallbackId != null) {
                    return validateParsed(
                        clientId = fallbackId,
                        projectId = projectInfo?.stringOrNull("project_id"),
                        clientType = fallbackType,
                        packageName = pkg,
                        redirectUri = null,
                        strippedSecret = strippedSecret
                    )
                }
            }
        }

        // Format 3: Flat JSON object containing client_id
        val directClientId = root.stringOrNull("client_id") ?: root.stringOrNull("oauth_client_id")
        if (!directClientId.isNullOrBlank()) {
            return validateParsed(
                clientId = directClientId,
                projectId = root.stringOrNull("project_id"),
                clientType = root.stringOrNull("client_type") ?: "android",
                packageName = root.stringOrNull("package_name"),
                redirectUri = root.firstStringInArray("redirect_uris") ?: root.stringOrNull("redirect_uri"),
                strippedSecret = strippedSecret
            )
        }

        return ParseResult.Invalid("No Google OAuth client_id found in this JSON file.")
    }

    private fun validateParsed(
        clientId: String,
        projectId: String?,
        clientType: String,
        packageName: String?,
        redirectUri: String?,
        strippedSecret: Boolean
    ): ParseResult {
        val cleanId = clientId.trim()
        if (cleanId.length < 12 || cleanId.contains(" ")) {
            return ParseResult.Invalid("Found client_id does not look like a valid Google OAuth Client ID.")
        }
        return ParseResult.Valid(
            ParsedOAuthConfig(
                clientId = cleanId,
                projectId = projectId?.trim()?.takeIf { it.isNotEmpty() },
                clientType = clientType,
                packageName = packageName?.trim()?.takeIf { it.isNotEmpty() },
                redirectUri = redirectUri?.trim()?.takeIf { it.isNotEmpty() },
                strippedClientSecret = strippedSecret
            )
        )
    }

    fun maskSecret(secret: String): String {
        val clean = secret.trim()
        if (clean.isEmpty()) return ""
        if (clean.length <= 8) return "••••••••"
        return clean.take(4) + "••••••••" + clean.takeLast(4)
    }

    private fun containsSecretField(obj: JsonObject): Boolean {
        for (key in listOf("client_secret", "clientSecret", "private_key", "privateKey")) {
            val v = obj.stringOrNull(key)
            if (!v.isNullOrBlank()) return true
        }
        return false
    }

    private fun JsonObject.getAsJsonObjectOrNull(member: String): JsonObject? =
        get(member)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.stringOrNull(member: String): String? =
        get(member)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.firstStringInArray(member: String): String? {
        val arr = get(member)?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        return arr.firstOrNull { el: JsonElement -> el.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
    }
}
