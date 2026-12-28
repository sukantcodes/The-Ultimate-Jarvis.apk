package com.jarvis.assistant.comm.compat

import android.Manifest
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import android.telecom.TelecomManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.data.model.GeminiConstants

/**
 * Device-agnostic compatibility profile for JARVIS Communication Intelligence.
 * Uses only standard Android SDK APIs — zero OEM-specific dependencies or assumptions.
 * Covers Samsung, Xiaomi/Redmi, OPPO, Realme, Vivo, OnePlus, Motorola, Google Pixel,
 * Android tablets, foldables, and other compatible manufacturers.
 */
object DeviceCompatibilityProfile {

    enum class DeviceClass(val wireValue: String) {
        COMPACT_PHONE("compact_phone"),
        PHONE("phone"),
        FOLDABLE("foldable"),
        TABLET("tablet"),
        OTHER("other")
    }

    data class CapabilityReport(
        val manufacturer: String,
        val brand: String,
        val model: String,
        val deviceClass: DeviceClass,
        val androidRelease: String,
        val apiLevel: Int,
        val appVersion: String,
        val smallestWidthDp: Int,
        val capabilities: Map<String, Boolean>,
        val unavailableReasons: Map<String, String>
    ) {
        fun isSupported(key: String): Boolean = capabilities[key] == true
    }

    /** Pure-JVM screen classification helper for unit testing across form factors. */
    fun classifyScreen(smallestWidthDp: Int, hasHingeSensor: Boolean = false): DeviceClass = when {
        hasHingeSensor && smallestWidthDp >= 520 -> DeviceClass.FOLDABLE
        smallestWidthDp >= 600 -> DeviceClass.TABLET
        smallestWidthDp in 1..339 -> DeviceClass.COMPACT_PHONE
        smallestWidthDp >= 340 -> DeviceClass.PHONE
        else -> DeviceClass.OTHER
    }

    /** Pure-JVM OEM label normalizer for consistent multi-manufacturer reporting. */
    fun normalizeManufacturer(raw: String?): String {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return "Unknown"
        return when (cleaned.lowercase()) {
            "samsung" -> "Samsung"
            "xiaomi", "redmi", "poco" -> "Xiaomi"
            "oppo" -> "OPPO"
            "realme" -> "Realme"
            "vivo", "iqoo" -> "Vivo"
            "oneplus" -> "OnePlus"
            "motorola", "moto" -> "Motorola"
            "google" -> "Google Pixel"
            else -> cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    /** Builds a truthful capability snapshot using only standard Android SDK checks. */
    fun inspect(context: Context): CapabilityReport {
        val app = context.applicationContext
        val pm = app.packageManager
        val config = app.resources.configuration
        val swDp = if (config.smallestScreenWidthDp != Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED) {
            config.smallestScreenWidthDp
        } else {
            0
        }
        val hasHinge = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)

        val caps = linkedMapOf<String, Boolean>()
        val reasons = linkedMapOf<String, String>()

        fun record(key: String, ok: Boolean, reasonIfNo: String) {
            caps[key] = ok
            if (!ok) reasons[key] = reasonIfNo
        }

        // Audio / microphone
        val hasMic = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
        val hasMicPerm = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        record("microphone_hardware", hasMic, "No microphone hardware reported by device.")
        record("microphone_permission", hasMic && hasMicPerm, "RECORD_AUDIO permission not granted.")

        // Notifications
        val notifEnabled = NotificationManagerCompat.from(app).areNotificationsEnabled()
        val postNotifPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        record(
            "notifications",
            notifEnabled && postNotifPerm,
            "Notifications disabled or POST_NOTIFICATIONS denied on Android 13+."
        )

        // Battery / background execution
        val powerMgr = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringDoze = powerMgr?.isIgnoringBatteryOptimizations(app.packageName) ?: false
        val activityMgr = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val bgRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            (activityMgr?.isBackgroundRestricted ?: false)
        record(
            "background_unrestricted",
            !bgRestricted && ignoringDoze,
            when {
                bgRestricted -> "System background restriction is active for JARVIS."
                !ignoringDoze -> "Battery optimization is enabled; rely on FCM/cloud worker for always-on delivery."
                else -> "Unavailable."
            }
        )

        // Full-screen incoming VoIP intents (Android 14+ requires explicit grant)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        val fullScreenAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm?.canUseFullScreenIntent() ?: false
        } else {
            true
        }
        record(
            "voip_full_screen_intent",
            fullScreenAllowed,
            "USE_FULL_SCREEN_INTENT not granted; incoming VoIP falls back to heads-up CallStyle notification."
        )

        // Self-managed Telecom VoIP (standard API 26+ + MANAGE_OWN_CALLS)
        val telecomMgr = app.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val hasOwnCallsPerm = ContextCompat.checkSelfPermission(
            app,
            Manifest.permission.MANAGE_OWN_CALLS
        ) == PackageManager.PERMISSION_GRANTED
        val selfManagedVoip = telecomMgr != null && hasOwnCallsPerm
        record(
            "voip_self_managed_telecom",
            selfManagedVoip,
            when {
                telecomMgr == null -> "TelecomManager unavailable on this device."
                else -> "MANAGE_OWN_CALLS permission not granted."
            }
        )

        // SIM telephony audit (honest SDK limitations)
        val simAudit = SimCallCapabilityAudit.inspect(app)
        record("sim_call_state_detection", simAudit.canDetectCallState, simAudit.callStateReason)
        record("sim_call_screening_role", simAudit.canRequestCallScreeningRole, simAudit.screeningReason)
        record("sim_dual_sided_audio_capture", false, simAudit.audioCaptureLimitation)

        // Camera & hardware features
        record(
            "camera",
            pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
            "No camera hardware reported."
        )

        // FCM client SDK presence (honest check: Firebase SDK is optional and currently not bundled)
        val fcmSdkPresent = runCatching {
            Class.forName("com.google.firebase.messaging.FirebaseMessaging")
            true
        }.getOrDefault(false)
        record(
            "fcm_client_sdk",
            fcmSdkPresent,
            "Firebase Messaging SDK/google-services.json not bundled in this build; sync uses pull/Realtime fallback."
        )

        // Gemini Live protocol support (ephemeral token backend check is reported live via jcie-api)
        record(
            "gemini_live_protocol",
            GeminiConstants.WS_BASE_URL.startsWith("wss://"),
            "Secure WebSocket endpoint unavailable."
        )

        // Optional OEM advisory note (informational only, never used for logic branching)
        val mfg = normalizeManufacturer(Build.MANUFACTURER)
        if (mfg in setOf("Xiaomi", "OPPO", "Realme", "Vivo", "OnePlus")) {
            reasons["oem_background_note"] =
                "$mfg devices may apply extra battery/autostart management; cloud worker keeps WhatsApp processing independent."
        }

        val roleAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            app.getSystemService(RoleManager::class.java) != null
        record("android_role_manager", roleAvailable, "RoleManager requires Android 10 (API 29)+.")

        return CapabilityReport(
            manufacturer = mfg,
            brand = Build.BRAND?.trim().orEmpty().ifEmpty { mfg },
            model = Build.MODEL?.trim().orEmpty().ifEmpty { "Unknown" },
            deviceClass = classifyScreen(swDp, hasHinge),
            androidRelease = Build.VERSION.RELEASE ?: "Unknown",
            apiLevel = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
            smallestWidthDp = swDp,
            capabilities = caps,
            unavailableReasons = reasons
        )
    }
}
