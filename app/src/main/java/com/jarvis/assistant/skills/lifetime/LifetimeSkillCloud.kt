package com.jarvis.assistant.skills.lifetime

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Keeps the skill library in the signed-in Google account (the Supabase table jarvis_lifetime_skills, one row per skill,
 * visible only to its owner through Row Level Security). Blocking calls: run off the main thread.
 */
class LifetimeSkillCloud(http: OkHttpClient) {
    private val client = http.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val json = "application/json".toMediaType()

    val userId: String? get() = AuthManager.session.value?.userId
    val available: Boolean get() = SupabaseConfig.isConfigured && userId != null

    private fun token(): String = when (val r = runBlocking { AuthManager.validAccessToken() }) {
        is AuthResult.Success -> r.value
        is AuthResult.Failure -> throw IOException("Sign in with Google to keep skills for life.")
    }

    private fun request(query: String, token: String) = Request.Builder().url(SupabaseConfig.url + "/rest/v1/jarvis_lifetime_skills" + query)
        .header("apikey", SupabaseConfig.publishableKey).header("Authorization", "Bearer $token")

    private fun call(req: Request): String = client.newCall(req).execute().use { r ->
        val body = r.body?.string().orEmpty()
        if (!r.isSuccessful) throw IOException("Cloud ${r.code}: ${body.take(160)}")
        body
    }

    fun fetchAll(): List<LifetimeSkill> {
        val t = token()
        val rows = JsonParser.parseString(call(request("?select=*&order=updated_at_ms.desc&limit=1000", t).get().build()))
        if (!rows.isJsonArray) return emptyList()
        return rows.asJsonArray.mapNotNull { e ->
            val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val mapped = JsonObject().apply {
                addProperty("id", o.get("skill_id")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("kind", o.get("kind")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("name", o.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("description", o.get("description")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("body", o.get("body")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("source", o.get("source")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("enabled", o.get("enabled")?.takeIf { !it.isJsonNull }?.asBoolean ?: true)
                addProperty("deleted", o.get("deleted")?.takeIf { !it.isJsonNull }?.asBoolean ?: false)
                addProperty("createdAtMs", o.get("created_at_ms")?.takeIf { !it.isJsonNull }?.asLong ?: 0L)
                addProperty("updatedAtMs", o.get("updated_at_ms")?.takeIf { !it.isJsonNull }?.asLong ?: 0L)
            }
            LifetimeSkill.fromJson(mapped)
        }
    }

    fun push(skills: List<LifetimeSkill>) {
        if (skills.isEmpty()) return
        val t = token()
        val uid = userId ?: throw IOException("Not signed in.")
        skills.chunked(10).forEach { chunk ->
            val array = JsonArray()
            chunk.forEach { s ->
                array.add(JsonObject().apply {
                    addProperty("user_id", uid)
                    addProperty("skill_id", s.id)
                    addProperty("kind", s.kind.key)
                    addProperty("name", s.name)
                    addProperty("description", s.description)
                    addProperty("body", s.body)
                    addProperty("source", s.source)
                    addProperty("enabled", s.enabled)
                    addProperty("deleted", s.deleted)
                    addProperty("created_at_ms", s.createdAtMs)
                    addProperty("updated_at_ms", s.updatedAtMs)
                })
            }
            call(request("?on_conflict=user_id,skill_id", t).header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(array.toString().toRequestBody(json)).build())
        }
    }
}
