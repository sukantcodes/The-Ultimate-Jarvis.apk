package com.jarvis.assistant.comm.compat

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Honest, standard-SDK audit of normal cellular (SIM) call capabilities on Android.
 * Never uses hidden APIs, accessibility workarounds, or permission bypasses.
 */
object SimCallCapabilityAudit {

    const val AUDIO_CAPTURE_LIMITATION =
        "Android prohibits third-party apps from universally answering, controlling, or capturing both sides of standard SIM call audio. Cloud services also cannot answer SIM calls when a phone is offline or powered off."

    data class AuditResult(
        val hasTelephonyHardware: Boolean,
        val hasVoiceCallingFeature: Boolean,
        val hasReadPhoneState: Boolean,
        val canDetectCallState: Boolean,
        val callStateReason: String,
        val canRequestCallScreeningRole: Boolean,
        val isCallScreeningRoleHeld: Boolean,
        val screeningReason: String,
        val canCaptureBothSidesAudio: Boolean = false,
        val audioCaptureLimitation: String = AUDIO_CAPTURE_LIMITATION
    )

    fun inspect(context: Context): AuditResult {
        val app = context.applicationContext
        val pm = app.packageManager
        val hasTelephony = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        val hasVoiceCalling = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_CALLING)
        } else {
            hasTelephony
        }
        val hasPhoneState = ContextCompat.checkSelfPermission(
            app,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        val canDetect = hasVoiceCalling && hasPhoneState
        val stateApiNote = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "TelephonyCallback"
        } else {
            "legacy PhoneStateListener"
        }
        val callStateReason = when {
            !hasTelephony -> "Device does not report cellular telephony hardware (Wi-Fi-only tablet)."
            !hasVoiceCalling -> "Cellular hardware present, but voice calling feature is not reported (data-only tablet/SIM)."
            !hasPhoneState -> "READ_PHONE_STATE permission not granted."
            else -> "Supported via standard $stateApiNote / TelephonyManager."
        }

        val roleManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            app.getSystemService(RoleManager::class.java)
        } else {
            null
        }
        val canRequestScreening = hasVoiceCalling &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            (roleManager?.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) == true)
        val holdsScreening = canRequestScreening &&
            (roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true)

        val screeningReason = when {
            !hasVoiceCalling -> "Call screening requires cellular voice calling hardware."
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> "ROLE_CALL_SCREENING requires Android 10 (API 29)+."
            !canRequestScreening -> "Device/OS does not expose ROLE_CALL_SCREENING."
            !holdsScreening -> "Available; user must explicitly grant Call Screening role in Android settings."
            else -> "Active."
        }

        return AuditResult(
            hasTelephonyHardware = hasTelephony,
            hasVoiceCallingFeature = hasVoiceCalling,
            hasReadPhoneState = hasPhoneState,
            canDetectCallState = canDetect,
            callStateReason = callStateReason,
            canRequestCallScreeningRole = canRequestScreening,
            isCallScreeningRoleHeld = holdsScreening,
            screeningReason = screeningReason
        )
    }
}
