package com.jarvis.assistant.subscription

import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/**
 * Pure Kotlin subscription policy, key normalization, clock-tamper defense, and currency helpers.
 * Zero Android framework dependencies so every rule is covered cleanly by JVM unit tests.
 */
object SubscriptionPolicy {

    private const val KEY_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val KEY_BRAND = "JRV-PRO"

    /** Every basic feature in JARVIS is permanently available on the Free plan. */
    val ALWAYS_FREE_FEATURES: Set<String> = setOf(
        "voice.core",
        "chat.basic",
        "phone.control",
        "ai.byok",
        "ui.core_themes"
    )

    val DEFAULT_PRO_PRICES: List<PlanPriceOffering> = listOf(
        PlanPriceOffering(BillingInterval.MONTH, "INR", 19900, 29900),
        PlanPriceOffering(BillingInterval.YEAR, "INR", 149900, 238800),
        PlanPriceOffering(BillingInterval.MONTH, "USD", 499, 699),
        PlanPriceOffering(BillingInterval.YEAR, "USD", 3999, 5988)
    )

    /** Normalizes a user-typed manual Pro activation key to `JRV-PRO-XXXX-XXXX-XXXX`, or null if invalid. */
    fun normalizeActivationKey(raw: String): String? {
        val compact = raw.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "")
        val body = if (compact.startsWith("JRVPRO")) compact.removePrefix("JRVPRO") else compact
        if (body.length != 12) return null
        if (body.any { it !in KEY_ALPHABET }) return null
        return "$KEY_BRAND-${body.substring(0, 4)}-${body.substring(4, 8)}-${body.substring(8, 12)}"
    }

    /**
     * Estimates authoritative current time using the last server timestamp plus monotonic elapsedRealtime delta.
     * Prevents rolling the phone's wall clock backward to extend expired Pro passes.
     */
    fun safeNowEpochMs(
        snapshot: EntitlementSnapshot,
        wallClockMs: Long,
        currentElapsedRealtimeMs: Long
    ): Long {
        if (snapshot.serverTimeEpochMs <= 0L || snapshot.syncedElapsedRealtimeMs <= 0L) {
            return wallClockMs
        }
        val delta = (currentElapsedRealtimeMs - snapshot.syncedElapsedRealtimeMs).coerceAtLeast(0L)
        val monotonicEstimate = snapshot.serverTimeEpochMs + delta
        return maxOf(wallClockMs, monotonicEstimate)
    }

    /**
     * Re-evaluates whether a cached snapshot is still effectively Pro, applying Permanent Owner immunity
     * and the configured offline grace window honestly.
     */
    fun evaluateSnapshot(
        snapshot: EntitlementSnapshot,
        wallClockMs: Long,
        currentElapsedRealtimeMs: Long
    ): EntitlementSnapshot {
        if (snapshot.isPermanent && snapshot.planCode == PlanCode.PRO) {
            return snapshot.copy(isProActive = true, status = EntitlementStatus.ACTIVE)
        }
        if (
            snapshot.planCode != PlanCode.PRO ||
            snapshot.status == EntitlementStatus.REVOKED ||
            snapshot.status == EntitlementStatus.EXPIRED
        ) {
            return snapshot.copy(isProActive = false)
        }
        val endMs = snapshot.currentPeriodEndEpochMs ?: return snapshot.copy(isProActive = false, status = EntitlementStatus.EXPIRED)
        val effectiveNow = safeNowEpochMs(snapshot, wallClockMs, currentElapsedRealtimeMs)
        if (endMs > effectiveNow) {
            return snapshot.copy(isProActive = true)
        }
        if (snapshot.status == EntitlementStatus.TRIALING) {
            return snapshot.copy(isProActive = false, planCode = PlanCode.FREE, status = EntitlementStatus.EXPIRED)
        }
        val graceEnd = snapshot.graceUntilEpochMs ?: (endMs + snapshot.graceHours.coerceIn(0, 720) * 3_600_000L)
        return if (graceEnd > effectiveNow) {
            snapshot.copy(isProActive = true, status = EntitlementStatus.GRACE_PERIOD, graceUntilEpochMs = graceEnd)
        } else {
            snapshot.copy(isProActive = false, planCode = PlanCode.FREE, status = EntitlementStatus.EXPIRED)
        }
    }

    /** Always grants basic Free features regardless of entitlement status. */
    fun hasFeature(snapshot: EntitlementSnapshot, featureKey: String): Boolean {
        if (featureKey in ALWAYS_FREE_FEATURES) return true
        val explicit = snapshot.features[featureKey]
        if (explicit != null) return explicit && (snapshot.isProActive || snapshot.planCode == PlanCode.FREE && explicit)
        return snapshot.isProActive
    }

    fun detectCurrency(preferred: CurrencyCode, locale: Locale = Locale.getDefault()): CurrencyCode {
        if (preferred == CurrencyCode.INR || preferred == CurrencyCode.USD) return preferred
        return if (locale.country.equals("IN", ignoreCase = true)) CurrencyCode.INR else CurrencyCode.USD
    }

    fun formatPriceMinor(amountMinor: Int, currencyCode: String): String {
        val safe = amountMinor.coerceAtLeast(0)
        val major = safe / 100.0
        val isInr = currencyCode.equals("INR", ignoreCase = true)
        val locale = if (isInr) Locale("en", "IN") else Locale.US
        return NumberFormat.getCurrencyInstance(locale).apply {
            currency = Currency.getInstance(if (isInr) "INR" else "USD")
            minimumFractionDigits = if (safe % 100 == 0) 0 else 2
            maximumFractionDigits = 2
        }.format(major)
    }

    fun savingsPercent(monthlyMinor: Int, yearlyMinor: Int): Int {
        val baseline = monthlyMinor * 12
        if (baseline <= 0 || yearlyMinor >= baseline) return 0
        return (((baseline - yearlyMinor) * 100.0) / baseline).toInt()
    }
}
