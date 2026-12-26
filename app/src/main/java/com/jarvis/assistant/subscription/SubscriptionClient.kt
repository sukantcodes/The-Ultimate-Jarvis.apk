package com.jarvis.assistant.subscription

import android.os.SystemClock
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.SupabaseConfig
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Authenticated HTTP client calling the `pro-bridge` Supabase Edge Function, which securely
 * proxies HMAC-signed requests to the Neon-backed JARVIS Pro billing & activation-key backend.
 *
 * Security invariants:
 * - Never sends a client-supplied `user_id`, `plan_code`, or `is_permanent` override.
 * - Uses only `SupabaseConfig.publishableKey` and the user's own Bearer JWT.
 */
class SubscriptionClient(
    private val httpClient: OkHttpClient = defaultClient(),
    private val endpointOverride: String? = null,
    private val elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun endpointUrl(): String =
        endpointOverride ?: "${SupabaseConfig.url}/functions/v1/pro-bridge"

    suspend fun fetchStatus(accessToken: String): SubscriptionResult<ProDashboardData> =
        post(JsonObject().apply { addProperty("action", "status") }, accessToken) { root ->
            val entObj = root.getAsJsonObject("entitlement") ?: error("Missing entitlement payload")
            val entitlement = parseEntitlement(entObj, elapsedRealtimeProvider())
            val prices = mutableListOf<PlanPriceOffering>()
            var trialEnabled = true
            var trialDays = 7
            var checkoutEnabled = false
            var policy = "Prepaid Pro passes are non-refundable after activation. Try every Pro feature free with the 7-day trial first."

            root.getAsJsonObject("catalog")?.let { cat ->
                cat.getAsJsonObject("config")?.let { cfg ->
                    trialEnabled = cfg.bool("trialEnabled", true)
                    trialDays = cfg.int("trialDays", 7)
                    checkoutEnabled = cfg.bool("checkoutEnabled", false)
                    policy = cfg.str("noRefundPolicyText").ifBlank { policy }
                }
                cat.getAsJsonArray("plans")?.forEach { planEl ->
                    val p = planEl.asJsonObject
                    if (p.str("code") == "pro") {
                        p.getAsJsonArray("prices")?.forEach { prEl ->
                            val pr = prEl.asJsonObject
                            val intv = if (pr.str("interval") == "year") BillingInterval.YEAR else BillingInterval.MONTH
                            prices += PlanPriceOffering(
                                interval = intv,
                                currency = pr.str("currency").ifBlank { "INR" },
                                amountMinor = pr.int("amountMinor", 0),
                                compareAtMinor = pr.get("compareAtMinor")?.takeIf { it.isJsonPrimitive }?.asInt
                            )
                        }
                    }
                }
            }

            val orders = root.getAsJsonArray("orders")?.map { el ->
                val o = el.asJsonObject
                ProOrderSummary(
                    id = o.str("id"),
                    interval = o.str("interval"),
                    totalMinor = o.int("totalMinor", 0),
                    currency = o.str("currency").ifBlank { "INR" },
                    status = o.str("status"),
                    createdAt = o.str("createdAt")
                )
            } ?: emptyList()

            val redemptions = root.getAsJsonArray("redemptions")?.map { el ->
                val r = el.asJsonObject
                ProKeyRedemption(
                    id = r.str("id"),
                    keyPrefix = r.str("keyPrefix"),
                    label = r.str("label"),
                    grantedDays = r.get("grantedDays")?.takeIf { it.isJsonPrimitive }?.asInt,
                    grantedPermanent = r.bool("grantedPermanent", false),
                    redeemedAt = r.str("redeemedAt")
                )
            } ?: emptyList()

            val devices = root.getAsJsonArray("devices")?.map { el ->
                val d = el.asJsonObject
                ProDeviceSeat(
                    id = d.str("id"),
                    installId = d.str("installId"),
                    deviceLabel = d.str("deviceLabel"),
                    appVersion = d.str("appVersion"),
                    lastSeenAt = d.str("lastSeenAt")
                )
            } ?: emptyList()

            ProDashboardData(
                entitlement = entitlement,
                prices = prices.ifEmpty { SubscriptionPolicy.DEFAULT_PRO_PRICES },
                orders = orders,
                redemptions = redemptions,
                devices = devices,
                trialEnabled = trialEnabled,
                trialDays = trialDays,
                checkoutEnabled = checkoutEnabled,
                noRefundPolicyText = policy
            )
        }

    suspend fun startTrial(accessToken: String, installId: String): SubscriptionResult<EntitlementSnapshot> =
        post(
            JsonObject().apply {
                addProperty("action", "start_trial")
                addProperty("installId", installId)
            },
            accessToken
        ) { root ->
            parseEntitlement(root.getAsJsonObject("entitlement"), elapsedRealtimeProvider())
        }

    suspend fun redeemKey(
        accessToken: String,
        normalizedKey: String,
        installId: String
    ): SubscriptionResult<EntitlementSnapshot> =
        post(
            JsonObject().apply {
                addProperty("action", "redeem_key")
                addProperty("key", normalizedKey)
                addProperty("installId", installId)
            },
            accessToken
        ) { root ->
            parseEntitlement(root.getAsJsonObject("entitlement"), elapsedRealtimeProvider())
        }

    suspend fun redeemPromo(accessToken: String, code: String): SubscriptionResult<EntitlementSnapshot> =
        post(
            JsonObject().apply {
                addProperty("action", "redeem_promo")
                addProperty("code", code.trim().uppercase())
            },
            accessToken
        ) { root ->
            parseEntitlement(root.getAsJsonObject("entitlement"), elapsedRealtimeProvider())
        }

    suspend fun registerDevice(
        accessToken: String,
        installId: String,
        deviceLabel: String,
        appVersion: String
    ): SubscriptionResult<Boolean> =
        post(
            JsonObject().apply {
                addProperty("action", "register_device")
                addProperty("installId", installId)
                addProperty("deviceLabel", deviceLabel)
                addProperty("appVersion", appVersion)
            },
            accessToken
        ) { root -> root.bool("allowed", true) }

    private suspend fun <T> post(
        body: JsonObject,
        accessToken: String,
        parser: (JsonObject) -> T
    ): SubscriptionResult<T> = withContext(Dispatchers.IO) {
        if (!SupabaseConfig.isConfigured && endpointOverride == null) {
            return@withContext SubscriptionResult.Failure("not_configured", "Account backend is not configured.", 503)
        }
        val req = Request.Builder()
            .url(endpointUrl())
            .header("apikey", SupabaseConfig.publishableKey)
            .header("Authorization", "Bearer $accessToken")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                if (!resp.isSuccessful || root?.get("ok")?.asBoolean == false) {
                    val code = root?.str("error").orEmpty().ifBlank { "http_${resp.code}" }
                    val msg = root?.str("message").orEmpty().ifBlank { "Subscription request failed (HTTP ${resp.code})." }
                    return@withContext SubscriptionResult.Failure(code, msg, resp.code)
                }
                val parsedRoot = root ?: return@withContext SubscriptionResult.Failure("bad_response", "Empty server response.", resp.code)
                val msg = parsedRoot.str("message")
                SubscriptionResult.Success(parser(parsedRoot), msg)
            }
        }.getOrElse { err ->
            SubscriptionResult.Failure("network", err.message ?: "Network error. Check your connection.", 0)
        }
    }

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()

        internal fun parseEntitlement(o: JsonObject, elapsedMs: Long): EntitlementSnapshot {
            val features = mutableMapOf<String, Boolean>()
            val limits = mutableMapOf<String, Long>()
            o.getAsJsonObject("features")?.entrySet()?.forEach { (k, v) ->
                if (v.isJsonObject) {
                    val fo = v.asJsonObject
                    features[k] = fo.bool("enabled", false)
                    fo.get("limitValue")?.takeIf { it.isJsonPrimitive }?.let { limits[k] = it.asLong }
                }
            }
            return EntitlementSnapshot(
                userId = o.str("userId"),
                email = o.str("email"),
                planCode = PlanCode.fromWire(o.str("planCode")),
                status = EntitlementStatus.fromWire(o.str("status")),
                source = o.str("source").ifBlank { "free" },
                isPermanent = o.bool("isPermanent", false),
                isFounder = o.bool("isFounder", false),
                isProActive = o.bool("isProActive", false),
                trialEligible = o.bool("trialEligible", false),
                currentPeriodEndEpochMs = parseIsoMs(o.str("currentPeriodEnd")),
                graceUntilEpochMs = parseIsoMs(o.str("graceUntil")),
                dailyQuota = o.long("dailyQuota", 100L),
                monthlyQuota = o.long("monthlyQuota", 500L),
                maxSchedules = o.int("maxSchedules", 3),
                maxConnectors = o.int("maxConnectors", 5),
                maxDevices = o.int("maxDevices", 1),
                version = o.long("version", 1L),
                serverTimeEpochMs = parseIsoMs(o.str("serverTimeIso")) ?: System.currentTimeMillis(),
                syncedElapsedRealtimeMs = elapsedMs,
                graceHours = o.int("graceHours", 72),
                degradedOffline = false,
                features = features,
                featureLimits = limits
            )
        }

        private fun parseIsoMs(raw: String): Long? =
            if (raw.isBlank()) null else runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()

        private fun JsonObject.str(key: String): String =
            get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

        private fun JsonObject.int(key: String, fallback: Int): Int =
            get(key)?.takeIf { it.isJsonPrimitive }?.asInt ?: fallback

        private fun JsonObject.long(key: String, fallback: Long): Long =
            get(key)?.takeIf { it.isJsonPrimitive }?.asLong ?: fallback

        private fun JsonObject.bool(key: String, fallback: Boolean): Boolean =
            get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean ?: fallback
    }
}
