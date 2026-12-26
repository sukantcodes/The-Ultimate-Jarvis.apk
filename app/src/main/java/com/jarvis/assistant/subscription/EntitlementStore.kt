package com.jarvis.assistant.subscription

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Encrypted local cache for the user's server-verified JARVIS Pro entitlement snapshot
 * and display/notification preferences.
 *
 * Isolation guarantee: cached entitlement is strictly bound to `userId` and wiped immediately
 * when the signed-in account changes or signs out (never leaks Pro across accounts on a shared phone).
 */
class EntitlementStore(context: Context) {

    private val prefs: SharedPreferences? = createEncryptedPrefs(context.applicationContext)

    @Volatile private var memorySnapshot: EntitlementSnapshot? = null

    fun load(expectedUserId: String?): EntitlementSnapshot? {
        if (expectedUserId.isNullOrBlank()) return null
        memorySnapshot?.takeIf { it.userId == expectedUserId }?.let { return it }
        val p = prefs ?: return null
        val owner = p.getString(KEY_USER_ID, null)
        if (owner != expectedUserId) return null
        val raw = p.getString(KEY_SNAPSHOT_JSON, null) ?: return null
        return runCatching { parseJson(raw) }.getOrNull()?.takeIf { it.userId == expectedUserId }?.also {
            memorySnapshot = it
        }
    }

    fun save(snapshot: EntitlementSnapshot) {
        if (snapshot.userId.isBlank()) return
        val existing = load(snapshot.userId)
        // Monotonic version guard: never regress to an older server entitlement version.
        if (existing != null && snapshot.version < existing.version) return
        memorySnapshot = snapshot
        prefs?.edit()
            ?.putString(KEY_USER_ID, snapshot.userId)
            ?.putString(KEY_SNAPSHOT_JSON, toJson(snapshot))
            ?.apply()
    }

    fun clear() {
        memorySnapshot = null
        prefs?.edit()?.remove(KEY_USER_ID)?.remove(KEY_SNAPSHOT_JSON)?.apply()
    }

    fun loadPreferences(): ProUserPreferences {
        val p = prefs ?: return ProUserPreferences()
        return ProUserPreferences(
            preferredCurrency = CurrencyCode.fromWire(p.getString(KEY_CURRENCY, "auto")),
            renewalRemindersEnabled = p.getBoolean(KEY_REMINDERS, true),
            lowQuotaAlertPercent = p.getInt(KEY_QUOTA_ALERT, 80).coerceIn(50, 99),
            showProBadges = p.getBoolean(KEY_SHOW_BADGES, true)
        )
    }

    fun savePreferences(userPrefs: ProUserPreferences) {
        prefs?.edit()
            ?.putString(KEY_CURRENCY, userPrefs.preferredCurrency.wire)
            ?.putBoolean(KEY_REMINDERS, userPrefs.renewalRemindersEnabled)
            ?.putInt(KEY_QUOTA_ALERT, userPrefs.lowQuotaAlertPercent.coerceIn(50, 99))
            ?.putBoolean(KEY_SHOW_BADGES, userPrefs.showProBadges)
            ?.apply()
    }

    fun lastNudgeEpochMs(featureKey: String): Long =
        prefs?.getLong("nudge_$featureKey", 0L) ?: 0L

    fun markNudgeShown(featureKey: String, nowMs: Long = System.currentTimeMillis()) {
        prefs?.edit()?.putLong("nudge_$featureKey", nowMs)?.apply()
    }

    private fun toJson(s: EntitlementSnapshot): String = JsonObject().apply {
        addProperty("userId", s.userId)
        addProperty("email", s.email)
        addProperty("planCode", s.planCode.wire)
        addProperty("status", s.status.wire)
        addProperty("source", s.source)
        addProperty("isPermanent", s.isPermanent)
        addProperty("isFounder", s.isFounder)
        addProperty("isProActive", s.isProActive)
        addProperty("trialEligible", s.trialEligible)
        s.currentPeriodEndEpochMs?.let { addProperty("periodEnd", it) }
        s.graceUntilEpochMs?.let { addProperty("graceEnd", it) }
        addProperty("dailyQuota", s.dailyQuota)
        addProperty("monthlyQuota", s.monthlyQuota)
        addProperty("maxSchedules", s.maxSchedules)
        addProperty("maxConnectors", s.maxConnectors)
        addProperty("maxDevices", s.maxDevices)
        addProperty("version", s.version)
        addProperty("serverTime", s.serverTimeEpochMs)
        addProperty("elapsed", s.syncedElapsedRealtimeMs)
        addProperty("graceHours", s.graceHours)
        add("features", JsonObject().apply {
            s.features.forEach { (key, enabled) -> addProperty(key, enabled) }
        })
        add("featureLimits", JsonObject().apply {
            s.featureLimits.forEach { (key, limit) -> addProperty(key, limit) }
        })
    }.toString()

    private fun parseJson(raw: String): EntitlementSnapshot {
        val o = JsonParser.parseString(raw).asJsonObject
        return EntitlementSnapshot(
            userId = o.get("userId")?.asString.orEmpty(),
            email = o.get("email")?.asString.orEmpty(),
            planCode = PlanCode.fromWire(o.get("planCode")?.asString),
            status = EntitlementStatus.fromWire(o.get("status")?.asString),
            source = o.get("source")?.asString ?: "free",
            isPermanent = o.get("isPermanent")?.asBoolean == true,
            isFounder = o.get("isFounder")?.asBoolean == true,
            isProActive = o.get("isProActive")?.asBoolean == true,
            trialEligible = o.get("trialEligible")?.asBoolean == true,
            currentPeriodEndEpochMs = o.get("periodEnd")?.takeIf { it.isJsonPrimitive }?.asLong,
            graceUntilEpochMs = o.get("graceEnd")?.takeIf { it.isJsonPrimitive }?.asLong,
            dailyQuota = o.get("dailyQuota")?.asLong ?: 100L,
            monthlyQuota = o.get("monthlyQuota")?.asLong ?: 500L,
            maxSchedules = o.get("maxSchedules")?.asInt ?: 3,
            maxConnectors = o.get("maxConnectors")?.asInt ?: 5,
            maxDevices = o.get("maxDevices")?.asInt ?: 1,
            version = o.get("version")?.asLong ?: 1L,
            serverTimeEpochMs = o.get("serverTime")?.asLong ?: 0L,
            syncedElapsedRealtimeMs = o.get("elapsed")?.asLong ?: 0L,
            graceHours = o.get("graceHours")?.asInt ?: 72,
            degradedOffline = true,
            features = parseBooleanMap(o.get("features")?.takeIf { it.isJsonObject }?.asJsonObject),
            featureLimits = parseLongMap(o.get("featureLimits")?.takeIf { it.isJsonObject }?.asJsonObject)
        )
    }

    private fun parseBooleanMap(obj: JsonObject?): Map<String, Boolean> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Boolean>()
        obj.entrySet().forEach { (key, value) ->
            if (value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) out[key] = value.asBoolean
        }
        return out
    }

    private fun parseLongMap(obj: JsonObject?): Map<String, Long> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Long>()
        obj.entrySet().forEach { (key, value) ->
            if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) out[key] = value.asLong
        }
        return out
    }

    companion object {
        private const val FILE_NAME = "jarvis_pro_entitlement_secure"
        private const val KEY_USER_ID = "bound_user_id"
        private const val KEY_SNAPSHOT_JSON = "snapshot_json"
        private const val KEY_CURRENCY = "pref_currency"
        private const val KEY_REMINDERS = "pref_reminders"
        private const val KEY_QUOTA_ALERT = "pref_quota_alert"
        private const val KEY_SHOW_BADGES = "pref_show_badges"

        private fun createEncryptedPrefs(context: Context): SharedPreferences? = runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrNull()
    }
}
