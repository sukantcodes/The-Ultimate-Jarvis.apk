package com.jarvis.assistant.auth

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists the Supabase session in EncryptedSharedPreferences (AES-256, Android Keystore master key).
 * If secure storage cannot be created the session is kept in memory only: tokens are never written
 * to plain preferences. The guest-choice flag holds no secret and lives in ordinary preferences.
 */
internal class SessionStore(context: Context) {
    private val appContext = context.applicationContext
    private val plain: SharedPreferences = appContext.getSharedPreferences(PLAIN_FILE, Context.MODE_PRIVATE)
    private val secure: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(appContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            appContext, SECURE_FILE, masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e(TAG, "Secure auth storage unavailable; sessions will not persist", e)
        null
    }

    private var memorySession: AuthSession? = null

    fun loadSession(): AuthSession? {
        val prefs = secure ?: return memorySession
        val access = prefs.getString(K_ACCESS, null) ?: return null
        val refresh = prefs.getString(K_REFRESH, null) ?: return null
        return AuthSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAtEpochSec = prefs.getLong(K_EXPIRES, 0L),
            userId = prefs.getString(K_USER_ID, "").orEmpty(),
            email = prefs.getString(K_EMAIL, "").orEmpty(),
            displayName = prefs.getString(K_DISPLAY_NAME, "").orEmpty(),
            avatarUrl = prefs.getString(K_AVATAR_URL, "").orEmpty()
        )
    }

    fun saveSession(session: AuthSession) {
        memorySession = session
        secure?.edit()
            ?.putString(K_ACCESS, session.accessToken)
            ?.putString(K_REFRESH, session.refreshToken)
            ?.putLong(K_EXPIRES, session.expiresAtEpochSec)
            ?.putString(K_USER_ID, session.userId)
            ?.putString(K_EMAIL, session.email)
            ?.putString(K_DISPLAY_NAME, session.displayName)
            ?.putString(K_AVATAR_URL, session.avatarUrl)
            ?.apply()
    }

    // ── Saved accounts (for Switch account) ─────────────────────────────────────────────────────
    // Every account signed in on this device keeps its own session here, in the same encrypted store. The JSON is written
    // by hand (not Gson reflection) so field names survive code shrinking and app updates.

    private var memoryAccounts: List<AuthSession> = emptyList()

    fun loadAccounts(): List<AuthSession> {
        val prefs = secure ?: return memoryAccounts
        val raw = prefs.getString(K_ACCOUNTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(::sessionFromJson) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Adds the account, or updates its tokens in place so the list order stays stable. */
    fun upsertAccount(session: AuthSession) {
        if (session.userId.isBlank()) return
        val current = loadAccounts()
        val next = if (current.any { it.userId == session.userId }) {
            current.map { if (it.userId == session.userId) session else it }
        } else {
            current + session
        }
        saveAccounts(next)
    }

    fun removeAccount(userId: String) {
        if (userId.isBlank()) return
        saveAccounts(loadAccounts().filter { it.userId != userId })
    }

    private fun saveAccounts(list: List<AuthSession>) {
        memoryAccounts = list
        secure?.edit()?.putString(K_ACCOUNTS, JSONArray().apply { list.forEach { put(sessionToJson(it)) } }.toString())?.apply()
    }

    private fun sessionToJson(session: AuthSession): JSONObject = JSONObject()
        .put(K_ACCESS, session.accessToken)
        .put(K_REFRESH, session.refreshToken)
        .put(K_EXPIRES, session.expiresAtEpochSec)
        .put(K_USER_ID, session.userId)
        .put(K_EMAIL, session.email)
        .put(K_DISPLAY_NAME, session.displayName)
        .put(K_AVATAR_URL, session.avatarUrl)

    private fun sessionFromJson(json: JSONObject): AuthSession? {
        val access = json.optString(K_ACCESS)
        val refresh = json.optString(K_REFRESH)
        val userId = json.optString(K_USER_ID)
        if (access.isBlank() || refresh.isBlank() || userId.isBlank()) return null
        return AuthSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAtEpochSec = json.optLong(K_EXPIRES, 0L),
            userId = userId,
            email = json.optString(K_EMAIL),
            displayName = json.optString(K_DISPLAY_NAME),
            avatarUrl = json.optString(K_AVATAR_URL)
        )
    }

    fun clearSession() {
        memorySession = null
        secure?.edit()
            ?.remove(K_ACCESS)?.remove(K_REFRESH)?.remove(K_EXPIRES)?.remove(K_USER_ID)?.remove(K_EMAIL)
            ?.remove(K_DISPLAY_NAME)?.remove(K_AVATAR_URL)
            ?.apply()
    }

    /** PKCE verifier for an in-flight Google / reset / sign-up flow. Cleared as soon as it is consumed. */
    fun savePendingVerifier(flow: AuthFlow, verifier: String) {
        val prefs = secure
        if (prefs != null) prefs.edit().putString(K_VERIFIER + flow.key, verifier).apply()
        else pendingMemory[flow] = verifier
    }

    fun takePendingVerifier(flow: AuthFlow): String? {
        val prefs = secure
        if (prefs == null) return pendingMemory.remove(flow)
        val key = K_VERIFIER + flow.key
        val value = prefs.getString(key, null)
        prefs.edit().remove(key).apply()
        return value
    }

    var guestChosen: Boolean
        get() = plain.getBoolean(K_GUEST, false)
        set(value) { plain.edit().putBoolean(K_GUEST, value).apply() }

    /** One-shot message shown on the auth screen (for example, "session expired"). */
    var pendingNotice: String?
        get() = plain.getString(K_NOTICE, null)
        set(value) {
            plain.edit().apply { if (value == null) remove(K_NOTICE) else putString(K_NOTICE, value) }.apply()
        }

    private val pendingMemory = HashMap<AuthFlow, String>()

    private companion object {
        const val TAG = "SessionStore"
        const val PLAIN_FILE = "jarvis_auth_state"
        const val SECURE_FILE = "jarvis_secure_auth_prefs"
        const val K_ACCESS = "access_token"
        const val K_REFRESH = "refresh_token"
        const val K_EXPIRES = "expires_at"
        const val K_USER_ID = "user_id"
        const val K_EMAIL = "email"
        const val K_DISPLAY_NAME = "display_name"
        const val K_AVATAR_URL = "avatar_url"
        const val K_VERIFIER = "pkce_verifier_"
        const val K_GUEST = "guest_chosen"
        const val K_NOTICE = "pending_notice"
        const val K_ACCOUNTS = "saved_accounts"
    }
}
