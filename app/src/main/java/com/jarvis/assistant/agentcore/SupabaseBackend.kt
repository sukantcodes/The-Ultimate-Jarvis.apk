package com.jarvis.assistant.agentcore

import android.content.Context
import com.jarvis.assistant.auth.AuthError
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Client for the Jarvis Supabase backend (Edge Function `jarvis-tool` plus the
 * `approval_queue` table through PostgREST).
 *
 * Safety rules:
 * - Only the publishable (client) key and the signed-in user's own access
 *   token are sent. No service_role/secret key ever lives in the app.
 * - Tokens and keys are never logged.
 * - Guest mode (no session) and builds without the publishable key return a
 *   typed "not available" result; callers fall back to on-device behaviour.
 * - Write tools (send_email, post_instagram, ...) go through the approval
 *   queue first: create a pending row, the user confirms, the row is marked
 *   approved, and only then is the tool called with that approval_id. The
 *   backend rejects write calls without a fresh approved row, and account
 *   tools honestly return NOT_CONNECTED until that provider's OAuth handler
 *   exists server-side. Nothing here fakes a successful send/post.
 *
 * All calls are blocking with tight timeouts; call from a background thread
 * (ToolRegistry already does).
 */
object SupabaseBackend {

    data class Status(
        val configured: Boolean,
        val signedIn: Boolean,
        val email: String?
    ) {
        /** One-line Hinglish status for the Agent Core screen. */
        fun summary(): String = when {
            !configured ->
                "Backend: is build me key nahi hai — memory sirf phone par rahegi."
            !signedIn ->
                "Backend: login nahi hai (guest mode) — memory sirf phone par hai. " +
                    "Cloud sync ke liye login karo."
            else ->
                "Backend: connected — ${email ?: "signed in"}. Tap karke test karo."
        }
    }

    sealed interface Result {
        /** Backend ran the tool; [result] is the tool's result object. */
        data class Ok(val result: JSONObject, val runId: String?) : Result

        /** This build has no publishable key (local build without the secret). */
        object NotConfigured : Result

        /** Guest mode / session expired: backend needs a signed-in user. */
        object NotSignedIn : Result

        /** Backend answered with an error. [errorCode] is e.g. NOT_CONNECTED. */
        data class HttpError(val code: Int, val errorCode: String, val message: String) : Result

        /** No answer at all (offline, timeout, DNS). */
        data class NetworkError(val message: String) : Result
    }

    /** Outcome of creating/deciding an approval row. [error] is null on success. */
    data class ApprovalOutcome(val id: String?, val error: Result?)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false) // retries are explicit, never silent
            .build()
    }

    private val jsonMedia = "application/json".toMediaType()

    fun status(context: Context): Status {
        ensureAuthInit(context)
        return Status(
            configured = SupabaseConfig.isConfigured,
            signedIn = AuthManager.isSignedIn,
            email = AuthManager.email
        )
    }

    /**
     * Call one backend tool. [source] is "chat" or "voice" (recorded in
     * tool_runs). Write tools must pass [approvalId] from an approved
     * approval_queue row, otherwise the backend returns 403 APPROVAL_REQUIRED.
     */
    fun callTool(
        context: Context,
        tool: String,
        args: JSONObject,
        source: String,
        approvalId: String? = null
    ): Result {
        val token = when (val auth = authToken(context)) {
            is AuthOutcome.Token -> auth.value
            is AuthOutcome.Failed -> return auth.result
        }
        val body = JSONObject()
            .put("tool", tool)
            .put("args", args)
            .put("source", if (source == "voice") "voice" else "chat")
        if (!approvalId.isNullOrBlank()) body.put("approval_id", approvalId)

        val request = Request.Builder()
            .url(SupabaseConfig.url + "/functions/v1/jarvis-tool")
            .header("apikey", SupabaseConfig.publishableKey)
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        return execute(request) { code, json ->
            val status = json?.optString("status").orEmpty()
            if (code in 200..299 && status == "succeeded") {
                Result.Ok(
                    result = json?.optJSONObject("result") ?: JSONObject(),
                    runId = json?.optString("run_id")?.takeIf { it.isNotBlank() && it != "null" }
                )
            } else {
                httpError(code, json)
            }
        }
    }

    /**
     * Create a pending approval row for a write tool. The row starts as
     * 'pending' (database default; RLS forbids inserting anything else).
     */
    fun createApproval(
        context: Context,
        tool: String,
        args: JSONObject,
        summary: String,
        source: String
    ): ApprovalOutcome {
        val token = when (val auth = authToken(context)) {
            is AuthOutcome.Token -> auth.value
            is AuthOutcome.Failed -> return ApprovalOutcome(null, auth.result)
        }
        val userId = AuthManager.session.value?.userId
            ?: return ApprovalOutcome(null, Result.NotSignedIn)
        val body = JSONObject()
            .put("user_id", userId)
            .put("tool_name", tool)
            .put("tool_args", args)
            .put("summary", summary.take(500))
            .put("source", if (source == "voice") "voice" else "chat")
        val request = Request.Builder()
            .url(SupabaseConfig.url + "/rest/v1/approval_queue")
            .header("apikey", SupabaseConfig.publishableKey)
            .header("Authorization", "Bearer $token")
            .header("Prefer", "return=representation")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        val result = execute(request) { code, json ->
            // PostgREST returns an array of inserted rows; execute() wraps it.
            val rows = json?.optJSONArray("rows")
            val id = rows?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
            if (code in 200..299 && id != null) {
                Result.Ok(JSONObject().put("id", id), null)
            } else {
                httpError(code, json)
            }
        }
        return when (result) {
            is Result.Ok -> ApprovalOutcome(result.result.optString("id").takeIf { it.isNotBlank() }, null)
            else -> ApprovalOutcome(null, result)
        }
    }

    /** Mark a pending approval approved/rejected. Returns null on success, else the failure. */
    fun decideApproval(context: Context, approvalId: String, approved: Boolean): Result? {
        val token = when (val auth = authToken(context)) {
            is AuthOutcome.Token -> auth.value
            is AuthOutcome.Failed -> return auth.result
        }
        val body = JSONObject()
            .put("status", if (approved) "approved" else "rejected")
            .put("decided_at", Instant.now().toString())
        val request = Request.Builder()
            .url(SupabaseConfig.url + "/rest/v1/approval_queue?id=eq." + approvalId)
            .header("apikey", SupabaseConfig.publishableKey)
            .header("Authorization", "Bearer $token")
            .header("Prefer", "return=representation")
            .patch(body.toString().toRequestBody(jsonMedia))
            .build()
        val result = execute(request) { code, json ->
            val rows = json?.optJSONArray("rows")
            if (code in 200..299 && rows != null && rows.length() > 0) {
                Result.Ok(JSONObject(), null)
            } else if (code in 200..299) {
                // RLS only lets pending rows be decided; empty = already decided/expired.
                Result.HttpError(code, "APPROVAL_INVALID", "Approval purana ho gaya hai, dobara try karo.")
            } else {
                httpError(code, json)
            }
        }
        return if (result is Result.Ok) null else result
    }

    /**
     * Full approval-gated write path. The caller must already have the user's
     * explicit confirmation (voice "haan" or the approval dialog) before
     * calling this; the approval row records that decision server-side and
     * the backend consumes it exactly once.
     */
    fun executeWriteTool(
        context: Context,
        tool: String,
        args: JSONObject,
        summary: String,
        source: String
    ): Result {
        val created = createApproval(context, tool, args, summary, source)
        val approvalId = created.id ?: return created.error
            ?: Result.NetworkError("Approval nahi ban paya.")
        decideApproval(context, approvalId, approved = true)?.let { return it }
        return callTool(context, tool, args, source, approvalId)
    }

    /** Honest Hinglish message for a failed backend result (spoken + shown). */
    fun describe(result: Result): String = when (result) {
        is Result.Ok -> "Ho gaya."
        Result.NotConfigured ->
            "Backend is build me configured nahi hai, isliye cloud wala kaam nahi hoga. Phone wala kaam chalega."
        Result.NotSignedIn ->
            "Pehle login karo — guest mode me backend nahi chalta."
        is Result.HttpError -> when (result.errorCode) {
            "NOT_CONNECTED" ->
                "Approval mil gaya aur backend tak gaya, lekin ye account abhi backend se connected nahi hai, " +
                    "isliye kaam nahi hua. Account connect hote hi ye chalega."
            "APPROVAL_REQUIRED", "APPROVAL_INVALID" ->
                "Approval me dikkat aayi (${result.errorCode}). Dobara haan bolkar try karo."
            else -> result.message.ifBlank { "Backend ne error diya (${result.code})." }
        }
        is Result.NetworkError ->
            "Backend se connection nahi hua. Internet check karke dobara try karo."
    }

    // ── Internals ────────────────────────────────────────────────────────────

    private sealed interface AuthOutcome {
        data class Token(val value: String) : AuthOutcome
        data class Failed(val result: Result) : AuthOutcome
    }

    private fun ensureAuthInit(context: Context) {
        runCatching { AuthManager.init(context.applicationContext) }
    }

    private fun authToken(context: Context): AuthOutcome {
        ensureAuthInit(context)
        if (!SupabaseConfig.isConfigured) return AuthOutcome.Failed(Result.NotConfigured)
        if (!AuthManager.isSignedIn) return AuthOutcome.Failed(Result.NotSignedIn)
        return when (val token = runBlocking { AuthManager.validAccessToken() }) {
            is AuthResult.Success -> AuthOutcome.Token(token.value)
            is AuthResult.Failure -> AuthOutcome.Failed(
                if (token.error == AuthError.NETWORK) {
                    Result.NetworkError("Login session refresh nahi hua.")
                } else {
                    Result.NotSignedIn
                }
            )
        }
    }

    /** Run one HTTP call and map the JSON body. PostgREST arrays are wrapped as {"rows":[...]}. */
    private fun execute(request: Request, map: (Int, JSONObject?) -> Result): Result {
        return try {
            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = when {
                    text.isBlank() -> null
                    text.trimStart().startsWith("[") ->
                        runCatching { JSONObject().put("rows", JSONArray(text)) }.getOrNull()
                    else -> runCatching { JSONObject(text) }.getOrNull()
                }
                map(resp.code, json)
            }
        } catch (e: IOException) {
            Result.NetworkError(e.javaClass.simpleName)
        } catch (e: Exception) {
            Result.NetworkError(e.javaClass.simpleName)
        }
    }

    private fun httpError(code: Int, json: JSONObject?): Result.HttpError {
        val errorCode = json?.optString("error")?.takeIf { it.isNotBlank() && it != "null" }
            ?: "HTTP_$code"
        val message = json?.optJSONObject("result")?.optString("message")?.takeIf { it.isNotBlank() }
            ?: json?.optString("message")?.takeIf { it.isNotBlank() }
            ?: ""
        return Result.HttpError(code, errorCode, message)
    }
}

/**
 * Memory sync between on-device notes (AgentMemory) and the backend
 * `agent_memory` table. Cloud copy lives under one key, "notes", whose value
 * is a JSON array of note strings. Local save always happens first; cloud is
 * best-effort and failures are reported honestly in the reply instead of
 * pretending the sync happened. Guest mode stays purely on-device.
 */
object MemorySync {
    private const val CLOUD_KEY = "notes"

    /** Save locally, then merge+push to cloud when signed in. Returns the user-facing reply. */
    fun remember(context: Context, note: String, source: String): String {
        val count = AgentMemory.remember(context, note)
        val status = SupabaseBackend.status(context)
        if (!status.configured || !status.signedIn) {
            return "Yaad rakh liya. Kul $count baatein yaad hain."
        }
        val cloud = fetchCloudNotes(context, source)
            ?: return "Yaad rakh liya phone par, lekin backend sync nahi hua. Kul $count baatein yaad hain."
        val merged = merge(AgentMemory.notes(context), cloud)
        if (merged.size != count) AgentMemory.replaceAll(context, merged)
        val pushed = SupabaseBackend.callTool(
            context, "memory_remember",
            JSONObject().put("key", CLOUD_KEY).put("value", JSONArray(merged)),
            source
        )
        return if (pushed is SupabaseBackend.Result.Ok) {
            "Yaad rakh liya, cloud par bhi sync ho gaya. Kul ${merged.size} baatein yaad hain."
        } else {
            "Yaad rakh liya phone par, lekin backend sync nahi hua. Kul ${merged.size} baatein yaad hain."
        }
    }

    /** Local notes merged with cloud notes (deduped). Cloud-only notes are saved locally too. */
    fun recall(context: Context, source: String): String {
        val local = AgentMemory.notes(context)
        val status = SupabaseBackend.status(context)
        if (!status.configured || !status.signedIn) {
            return format(local)
        }
        val cloud = fetchCloudNotes(context, source)
            ?: return format(local) +
                "\n(Cloud sync nahi hua — sirf phone wali baatein dikha raha hoon.)"
        val merged = merge(local, cloud)
        if (merged.size != local.size) AgentMemory.replaceAll(context, merged)
        return format(merged)
    }

    private fun format(notes: List<String>): String =
        if (notes.isEmpty()) "Abhi kuch yaad nahi rakha hai."
        else notes.mapIndexed { i, n -> "${i + 1}. $n" }.joinToString("\n")

    private fun merge(local: List<String>, cloud: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        local.forEach { if (it.isNotBlank()) seen.add(it.trim()) }
        cloud.forEach { if (it.isNotBlank()) seen.add(it.trim()) }
        return seen.toList()
    }

    /** Cloud notes, or null when the fetch failed (caller must not overwrite cloud then). */
    private fun fetchCloudNotes(context: Context, source: String): List<String>? {
        val result = SupabaseBackend.callTool(
            context, "memory_recall",
            JSONObject().put("key", CLOUD_KEY),
            source
        )
        if (result !is SupabaseBackend.Result.Ok) return null
        return when (val value = result.result.opt("value")) {
            null, JSONObject.NULL -> emptyList()
            is JSONArray -> (0 until value.length()).mapNotNull {
                value.optString(it).takeIf { s -> s.isNotBlank() }
            }
            is String -> runCatching {
                val arr = JSONArray(value)
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }.getOrElse { listOf(value).filter { it.isNotBlank() } }
            else -> emptyList()
        }
    }
}
