package com.jarvis.assistant.subscription

enum class PlanCode(val wire: String) {
    FREE("free"),
    PRO("pro");

    companion object {
        fun fromWire(raw: String?): PlanCode =
            if (raw.equals("pro", ignoreCase = true)) PRO else FREE
    }
}

enum class EntitlementStatus(val wire: String) {
    ACTIVE("active"),
    TRIALING("trialing"),
    GRACE_PERIOD("grace_period"),
    CANCELED("canceled"),
    EXPIRED("expired"),
    REVOKED("revoked");

    companion object {
        fun fromWire(raw: String?): EntitlementStatus =
            entries.firstOrNull { it.wire.equals(raw, ignoreCase = true) } ?: ACTIVE
    }
}

enum class CurrencyCode(val wire: String, val symbol: String) {
    AUTO("auto", ""),
    INR("INR", "₹"),
    USD("USD", "$");

    companion object {
        fun fromWire(raw: String?): CurrencyCode =
            entries.firstOrNull { it.wire.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

enum class BillingInterval(val wire: String, val label: String, val days: Int) {
    MONTH("month", "30 Days", 30),
    YEAR("year", "365 Days", 365)
}

data class ProDeviceSeat(
    val id: String,
    val installId: String,
    val deviceLabel: String,
    val appVersion: String,
    val lastSeenAt: String
)

data class ProKeyRedemption(
    val id: String,
    val keyPrefix: String,
    val label: String,
    val grantedDays: Int?,
    val grantedPermanent: Boolean,
    val redeemedAt: String
)

data class ProOrderSummary(
    val id: String,
    val interval: String,
    val totalMinor: Int,
    val currency: String,
    val status: String,
    val createdAt: String
)

data class PlanPriceOffering(
    val interval: BillingInterval,
    val currency: String,
    val amountMinor: Int,
    val compareAtMinor: Int?
)

data class EntitlementSnapshot(
    val userId: String = "",
    val email: String = "",
    val planCode: PlanCode = PlanCode.FREE,
    val status: EntitlementStatus = EntitlementStatus.ACTIVE,
    val source: String = "free",
    val isPermanent: Boolean = false,
    val isFounder: Boolean = false,
    val isProActive: Boolean = false,
    val trialEligible: Boolean = false,
    val currentPeriodEndEpochMs: Long? = null,
    val graceUntilEpochMs: Long? = null,
    val dailyQuota: Long = 100L,
    val monthlyQuota: Long = 500L,
    val maxSchedules: Int = 3,
    val maxConnectors: Int = 5,
    val maxDevices: Int = 1,
    val version: Long = 1L,
    val serverTimeEpochMs: Long = 0L,
    val syncedElapsedRealtimeMs: Long = 0L,
    val graceHours: Int = 72,
    val degradedOffline: Boolean = false,
    val features: Map<String, Boolean> = emptyMap(),
    val featureLimits: Map<String, Long> = emptyMap()
) {
    /** Crisp single-line badge label used across Settings, Profile Card, and Account Switcher. */
    fun badgeText(): String = when {
        isPermanent -> "PRO · LIFE"
        status == EntitlementStatus.TRIALING && isProActive -> "TRIAL"
        status == EntitlementStatus.GRACE_PERIOD && isProActive -> "PRO · GRACE"
        isProActive -> "PRO"
        else -> "FREE"
    }

    fun daysRemaining(nowEpochMs: Long): Int? {
        if (!isProActive || isPermanent) return null
        val end = currentPeriodEndEpochMs ?: return null
        val diff = end - nowEpochMs
        if (diff <= 0L) return 0
        return ((diff + 86_400_000L - 1L) / 86_400_000L).toInt()
    }
}

sealed class SubscriptionResult<out T> {
    data class Success<out T>(val value: T, val message: String = "") : SubscriptionResult<T>()
    data class Failure(val code: String, val message: String, val httpCode: Int = 0) : SubscriptionResult<Nothing>()
}

data class ProDashboardData(
    val entitlement: EntitlementSnapshot,
    val prices: List<PlanPriceOffering> = emptyList(),
    val orders: List<ProOrderSummary> = emptyList(),
    val redemptions: List<ProKeyRedemption> = emptyList(),
    val devices: List<ProDeviceSeat> = emptyList(),
    val trialEnabled: Boolean = true,
    val trialDays: Int = 7,
    val checkoutEnabled: Boolean = false,
    val noRefundPolicyText: String =
        "Prepaid Pro passes are non-refundable after activation. Try every Pro feature free with the 7-day trial first."
)

data class ProUserPreferences(
    val preferredCurrency: CurrencyCode = CurrencyCode.AUTO,
    val renewalRemindersEnabled: Boolean = true,
    val lowQuotaAlertPercent: Int = 80,
    val showProBadges: Boolean = true
)
