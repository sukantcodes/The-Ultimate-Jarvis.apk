package com.jarvis.assistant.provider

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Per-provider/key daily token accounting built alongside [ChatTokenLedger] (Section F #5).
 *
 * Tracks today's usage per provider/key fingerprint (never stores raw API keys!), estimated
 * free-tier daily quota remaining, UTC midnight reset countdown, and triggers a gentle
 * in-chat warning at >=80% so 404/429 quota surprises stop.
 */
object DailyUsageTracker {
    private const val PREFS = "jarvis_daily_usage_tracker"
    private const val KEY_DAY_UTC = "day_utc"
    private const val KEY_BUCKETS = "buckets_json"

    const val NEAR_LIMIT_RATIO = 0.80

    data class Bucket(
        val keyId: String,
        val providerLabel: String,
        val tokensToday: Long,
        val requestsToday: Int,
        val estimatedDailyLimit: Long
    ) {
        val usedRatio: Double get() = if (estimatedDailyLimit <= 0L) 0.0 else (tokensToday.toDouble() / estimatedDailyLimit).coerceIn(0.0, 2.0)
        val remainingEstimate: Long get() = (estimatedDailyLimit - tokensToday).coerceAtLeast(0L)
        val isNearLimit: Boolean get() = usedRatio >= NEAR_LIMIT_RATIO
    }

    fun fingerprintKey(providerLabel: String, rawKey: String?): String {
        val clean = rawKey?.trim().orEmpty()
        val suffix = if (clean.length >= 4) clean.takeLast(4) else "default"
        return "${providerLabel.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_")}_$suffix"
    }

    fun defaultLimitForProvider(providerLabel: String): Long {
        val p = providerLabel.lowercase(Locale.ROOT)
        return when {
            p.contains("gemini") -> 1_000_000L
            p.contains("groq") -> 500_000L
            p.contains("openrouter") -> 200_000L
            else -> 300_000L
        }
    }

    @Synchronized
    fun recordUsage(context: Context, providerLabel: String, rawKey: String?, tokens: Long) {
        if (tokens <= 0L) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = utcDayKey()
        val storedDay = prefs.getString(KEY_DAY_UTC, null)
        val list = if (storedDay == today) readBucketsInternal(prefs.getString(KEY_BUCKETS, null)).toMutableList() else mutableListOf()

        val id = fingerprintKey(providerLabel, rawKey)
        val idx = list.indexOfFirst { it.keyId == id }
        if (idx >= 0) {
            val prev = list[idx]
            list[idx] = prev.copy(tokensToday = prev.tokensToday + tokens, requestsToday = prev.requestsToday + 1)
        } else {
            list += Bucket(
                keyId = id,
                providerLabel = providerLabel,
                tokensToday = tokens,
                requestsToday = 1,
                estimatedDailyLimit = defaultLimitForProvider(providerLabel)
            )
        }
        prefs.edit()
            .putString(KEY_DAY_UTC, today)
            .putString(KEY_BUCKETS, serialize(list))
            .apply()
    }

    @Synchronized
    fun todayBuckets(context: Context): List<Bucket> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_DAY_UTC, null) != utcDayKey()) return emptyList()
        return readBucketsInternal(prefs.getString(KEY_BUCKETS, null)).sortedByDescending { it.tokensToday }
    }

    /** Returns a gentle one-line warning when any active key is at >=80% estimated daily quota. */
    fun nearLimitWarning(context: Context, providerLabel: String, rawKey: String?): String? {
        val id = fingerprintKey(providerLabel, rawKey)
        val bucket = todayBuckets(context).firstOrNull { it.keyId == id } ?: return null
        if (!bucket.isNearLimit) return null
        val pct = (bucket.usedRatio * 100.0).toInt().coerceAtMost(100)
        return "Heads up: ${bucket.providerLabel} key (…${id.takeLast(4)}) is at ~$pct% of its estimated daily free limit. Resets in ${resetCountdownText()}."
    }

    fun resetCountdownText(nowMs: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val diffMin = ((cal.timeInMillis - nowMs) / 60_000L).coerceAtLeast(1L)
        val hrs = diffMin / 60L
        val mins = diffMin % 60L
        return if (hrs > 0L) "${hrs}h ${mins}m" else "${mins}m"
    }

    private fun utcDayKey(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(nowMs))

    private fun readBucketsInternal(raw: String?): List<Bucket> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        Bucket(
                            keyId = o.optString("keyId"),
                            providerLabel = o.optString("providerLabel"),
                            tokensToday = o.optLong("tokensToday"),
                            requestsToday = o.optInt("requestsToday"),
                            estimatedDailyLimit = o.optLong("estimatedDailyLimit", 300_000L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serialize(list: List<Bucket>): String = JSONArray().apply {
        for (b in list) {
            put(
                JSONObject()
                    .put("keyId", b.keyId)
                    .put("providerLabel", b.providerLabel)
                    .put("tokensToday", b.tokensToday)
                    .put("requestsToday", b.requestsToday)
                    .put("estimatedDailyLimit", b.estimatedDailyLimit)
            )
        }
    }.toString()
}
