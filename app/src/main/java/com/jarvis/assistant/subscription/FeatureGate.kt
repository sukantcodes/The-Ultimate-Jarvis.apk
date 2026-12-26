package com.jarvis.assistant.subscription

import android.app.Activity
import android.content.Intent
import com.jarvis.assistant.ui.subscription.ProSubscriptionActivity
import com.jarvis.assistant.ui.subscription.ProUpgradeSheet

/**
 * Single clean helper for checking feature gates across JARVIS.
 *
 * Guarantees:
 * - Every basic feature (`SubscriptionPolicy.ALWAYS_FREE_FEATURES`) is always Allowed.
 * - Never interrupts live calls, ringing alarms, or emergency actions.
 * - Respects a 24-hour unsolicited nudge cap per feature.
 */
object FeatureGate {

    fun isAllowed(featureKey: String): Boolean {
        if (featureKey in SubscriptionPolicy.ALWAYS_FREE_FEATURES) return true
        return SubscriptionManager.hasFeature(featureKey)
    }

    /**
     * Checks [featureKey] and optionally opens the themed [ProUpgradeSheet] when locked.
     * Returns true when the caller may proceed, false when gated.
     */
    fun checkOrPrompt(
        activity: Activity,
        featureKey: String,
        featureTitle: String,
        reason: String,
        alwaysPromptOnTap: Boolean = true
    ): Boolean {
        if (isAllowed(featureKey)) return true
        if (!alwaysPromptOnTap && !SubscriptionManager.canShowNudge(featureKey)) return false
        SubscriptionManager.markNudgeShown(featureKey)
        ProUpgradeSheet.show(activity, featureTitle, reason) {
            activity.startActivity(Intent(activity, ProSubscriptionActivity::class.java))
        }
        return false
    }
}
