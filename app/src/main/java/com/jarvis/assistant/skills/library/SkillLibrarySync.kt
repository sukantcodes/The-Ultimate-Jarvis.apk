package com.jarvis.assistant.skills.library

import android.content.Context
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Syncs Sukant's personal Skill Library & attached reference files strictly with Sukant's own
 * signed-in Supabase account (`jarvis_skill_library` + private `jarvis-skill-refs` bucket).
 *
 * Refuses to send uploaded files to any host other than Sukant's configured Supabase backend.
 */
class SkillLibrarySync(
    private val context: Context,
    http: OkHttpClient = OkHttpClient(),
    private val store: SkillLibraryStore = SkillLibraryStore.get(context),
    private val backendBaseUrlOverride: String? = null,
    private val publishableKeyOverride: String? = null,
    private val userIdOverride: String? = null,
    private val accessTokenOverride: (() -> String?)? = null
) {

    sealed interface SyncOutcome {
        data class Synced(
            val uploadedSkills: Int,
            val uploadedReferences: Int,
            val pulledSkills: Int,
            val warnings: List<String> = emptyList()
        ) : SyncOutcome

        data class NotAvailable(val reason: String) : SyncOutcome
        data class Failed(val reason: String) : SyncOutcome
    }

    private val client = http.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun resolveBackendUrl(): String? {
        val raw = backendBaseUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: SupabaseConfig.url.takeIf { SupabaseConfig.isConfigured }
        return raw?.trimEnd('/')
    }

    private fun resolveApiKey(): String =
        publishableKeyOverride?.trim()?.takeIf { it.isNotEmpty() } ?: SupabaseConfig.publishableKey

    private fun resolveUserId(): String? =
        userIdOverride?.trim()?.takeIf { it.isNotEmpty() } ?: AuthManager.session.value?.userId

    private fun resolveAccessToken(): String? {
        accessTokenOverride?.let { return it() }
        return when (val r = runBlocking { AuthManager.validAccessToken() }) {
            is AuthResult.Success -> r.value
            is AuthResult.Failure -> null
        }
    }

    fun isConfiguredAndSignedIn(): Boolean =
        resolveBackendUrl() != null && resolveUserId() != null

    fun syncNow(): SyncOutcome {
        val baseUrl = resolveBackendUrl()
            ?: return SyncOutcome.NotAvailable("Cloud sync disabled: Supabase backend is not configured.")
        val uid = resolveUserId()
            ?: return SyncOutcome.NotAvailable("Sign in with Google to sync skills across devices.")
        val token = resolveAccessToken()
            ?: return SyncOutcome.NotAvailable("Session expired. Sign in again to sync skills.")
        val apiKey = resolveApiKey()

        return try {
            val warnings = ArrayList<String>()
            var uploadedRefs = 0
            var uploadedSkills = 0
            val now = System.currentTimeMillis()

            val allLocal = store.listAllIncludingDeleted()

            // 1. Propagate deletes cleanly
            for (skill in allLocal.filter { it.deleted }) {
                deleteRemoteSkill(baseUrl, apiKey, token, uid, skill.id)
                store.purgeDeletedTombstone(skill.id)
            }

            // 2. Upload local skills + unsynced references strictly to own backend
            val activeLocal = allLocal.filter { !it.deleted }
            for (skill in activeLocal) {
                val updatedRefs = ArrayList<SkillReferenceFile>(skill.references.size)
                var refsChanged = false
                for (ref in skill.references) {
                    val file = File(ref.localPath)
                    if (ref.syncedAtMs == 0L && file.isFile && file.length() > 0L) {
                        if (file.length() > MAX_CLOUD_REF_BYTES) {
                            warnings += "${ref.name} is larger than 45 MB; kept locally only."
                            updatedRefs += ref
                        } else {
                            val objectPath = "$uid/${skill.id}/${ref.id}_${file.name}"
                            uploadReferenceObject(baseUrl, apiKey, token, objectPath, file, ref.mimeType)
                            uploadedRefs++
                            refsChanged = true
                            updatedRefs += ref.copy(cloudObjectPath = objectPath, syncedAtMs = now)
                        }
                    } else {
                        updatedRefs += ref
                    }
                }

                if (skill.syncedAtMs < skill.updatedAtMs || refsChanged) {
                    upsertRemoteSkill(baseUrl, apiKey, token, uid, skill.copy(references = updatedRefs))
                    uploadedSkills++
                    store.markSynced(skill.id, now, updatedRefs)
                }
            }

            // 3. Pull remote skills for this signed-in user
            val pulled = fetchRemoteSkills(baseUrl, apiKey, token)
            var pulledCount = 0
            for (remote in pulled) {
                val mergedRefs = remote.references.map { ref ->
                    val destFile = File(
                        File(File(context.filesDir, "skill_library/skills/${remote.id}"), "refs").apply { mkdirs() },
                        "${ref.id}_${ref.name}"
                    )
                    if (!destFile.isFile && !ref.cloudObjectPath.isNullOrBlank()) {
                        runCatching {
                            downloadReferenceObject(baseUrl, apiKey, token, ref.cloudObjectPath, destFile)
                        }.onFailure { err ->
                            warnings += "Could not download ${ref.name}: ${err.message}"
                        }
                    }
                    ref
                }
                store.mergeFromCloud(remote.copy(references = mergedRefs))
                pulledCount++
            }

            SyncOutcome.Synced(
                uploadedSkills = uploadedSkills,
                uploadedReferences = uploadedRefs,
                pulledSkills = pulledCount,
                warnings = warnings
            )
        } catch (t: Throwable) {
            SyncOutcome.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun ensureOwnUrl(baseUrl: String, url: String) {
        check(SkillLibrarySafety.isOwnBackendUrl(url, baseUrl)) {
            "Security block: refused sending Sukant's skill files outside his own backend ($url)."
        }
    }

    private fun uploadReferenceObject(
        baseUrl: String,
        apiKey: String,
        token: String,
        objectPath: String,
        file: File,
        mimeType: String
    ) {
        val targetUrl = "$baseUrl/storage/v1/object/$STORAGE_BUCKET/$objectPath"
        ensureOwnUrl(baseUrl, targetUrl)
        val mediaType = runCatching { mimeType.toMediaType() }.getOrElse { "application/octet-stream".toMediaType() }
        val req = Request.Builder()
            .url(targetUrl)
            .header("apikey", apiKey)
            .header("Authorization", "Bearer $token")
            .header("x-upsert", "true")
            .post(file.asRequestBody(mediaType))
            .build()
        executeChecked(req, "Upload reference ${file.name}")
    }

    private fun downloadReferenceObject(
        baseUrl: String,
        apiKey: String,
        token: String,
        objectPath: String,
        destFile: File
    ) {
        val targetUrl = "$baseUrl/storage/v1/object/$STORAGE_BUCKET/$objectPath"
        ensureOwnUrl(baseUrl, targetUrl)
        val req = Request.Builder()
            .url(targetUrl)
            .header("apikey", apiKey)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Download failed HTTP ${resp.code}")
            }
            val body = resp.body ?: error("Empty storage body")
            val tmp = File(destFile.parentFile, ".dl_${destFile.name}")
            body.byteStream().use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
            }
            if (destFile.exists()) destFile.delete()
            if (!tmp.renameTo(destFile)) {
                tmp.copyTo(destFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun upsertRemoteSkill(
        baseUrl: String,
        apiKey: String,
        token: String,
        userId: String,
        skill: UserSkillEntry
    ) {
        val targetUrl = "$baseUrl/rest/v1/$TABLE_NAME?on_conflict=user_id,skill_id"
        ensureOwnUrl(baseUrl, targetUrl)

        val refsJson = JSONArray().apply {
            skill.references.forEach { put(it.toJson(includeLocalPath = false)) }
        }
        val row = JSONObject().apply {
            put("user_id", userId)
            put("skill_id", skill.id)
            put("name", skill.name)
            put("description", skill.description)
            put("instruction_file_name", skill.instructionFileName)
            put("instructions_text", skill.instructionsText)
            put("references_json", refsJson.toString())
            put("enabled", skill.enabled)
            put("deleted", skill.deleted)
            put("created_at_ms", skill.createdAtMs)
            put("updated_at_ms", skill.updatedAtMs)
        }
        val payload = JSONArray().put(row).toString()
        val req = Request.Builder()
            .url(targetUrl)
            .header("apikey", apiKey)
            .header("Authorization", "Bearer $token")
            .header("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(payload.toRequestBody(jsonType))
            .build()
        executeChecked(req, "Sync skill ${skill.name}")
    }

    private fun deleteRemoteSkill(
        baseUrl: String,
        apiKey: String,
        token: String,
        userId: String,
        skillId: String
    ) {
        val targetUrl = "$baseUrl/rest/v1/$TABLE_NAME?user_id=eq.$userId&skill_id=eq.$skillId"
        ensureOwnUrl(baseUrl, targetUrl)
        val req = Request.Builder()
            .url(targetUrl)
            .header("apikey", apiKey)
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        executeChecked(req, "Delete skill $skillId")
    }

    private fun fetchRemoteSkills(
        baseUrl: String,
        apiKey: String,
        token: String
    ): List<UserSkillEntry> {
        val targetUrl = "$baseUrl/rest/v1/$TABLE_NAME?select=*&order=updated_at_ms.desc&limit=500"
        ensureOwnUrl(baseUrl, targetUrl)
        val req = Request.Builder()
            .url(targetUrl)
            .header("apikey", apiKey)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val body = executeChecked(req, "Fetch skills")
        val arr = JSONArray(body.ifBlank { "[]" })
        val list = ArrayList<UserSkillEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val refsArr = runCatching { JSONArray(o.optString("references_json", "[]")) }.getOrNull() ?: JSONArray()
            val refs = ArrayList<SkillReferenceFile>(refsArr.length())
            for (r in 0 until refsArr.length()) {
                refsArr.optJSONObject(r)?.let { refs += SkillReferenceFile.fromJson(it) }
            }
            list += UserSkillEntry(
                id = o.optString("skill_id"),
                name = o.optString("name"),
                description = o.optString("description", ""),
                instructionFileName = o.optString("instruction_file_name", "SKILL.md"),
                instructionFilePath = "",
                instructionsText = o.optString("instructions_text", ""),
                references = refs,
                enabled = o.optBoolean("enabled", true),
                deleted = o.optBoolean("deleted", false),
                createdAtMs = o.optLong("created_at_ms", 0L),
                updatedAtMs = o.optLong("updated_at_ms", 0L),
                syncedAtMs = System.currentTimeMillis()
            )
        }
        return list
    }

    private fun executeChecked(req: Request, action: String): String =
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("$action failed (HTTP ${resp.code}): ${text.take(180)}")
            }
            text
        }

    companion object {
        const val TABLE_NAME = "jarvis_skill_library"
        const val STORAGE_BUCKET = "jarvis-skill-refs"
        const val MAX_CLOUD_REF_BYTES = 45L * 1024L * 1024L
    }
}
