package com.jarvis.assistant.automation.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Browser
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarvis.assistant.automation.contacts.ContactResolutionResult
import com.jarvis.assistant.automation.contacts.ContactResolver
import com.jarvis.assistant.util.ActivityLauncherHelper
import kotlinx.coroutines.delay
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

class PhoneControlManager(
    private val context: Context,
    private val contactResolver: ContactResolver? = null
) {

    companion object {
        private const val TAG = "PhoneControlManager"

        // Massively expanded app map with smart aliases
        private val POPULAR_APP_PACKAGES = mapOf(
            // Social Media
            "instagram" to "com.instagram.android",
            "insta" to "com.instagram.android",
            "whatsapp" to "com.whatsapp",
            "whats app" to "com.whatsapp",
            "facebook" to "com.facebook.katana",
            "fb" to "com.facebook.katana",
            "messenger" to "com.facebook.orca",
            "fb messenger" to "com.facebook.orca",
            "twitter" to "com.twitter.android",
            "x" to "com.twitter.android",
            "snapchat" to "com.snapchat.android",
            "snap" to "com.snapchat.android",
            "telegram" to "org.telegram.messenger",
            "tg" to "org.telegram.messenger",
            "linkedin" to "com.linkedin.android",
            "pinterest" to "com.pinterest",
            "reddit" to "com.reddit.frontpage",
            "threads" to "com.instagram.barcelona",

            // AI Apps
            "chatgpt" to "com.openai.chatgpt",
            "chat gpt" to "com.openai.chatgpt",
            "openai" to "com.openai.chatgpt",
            "gemini" to "com.google.android.apps.bard",
            "google gemini" to "com.google.android.apps.bard",
            "bard" to "com.google.android.apps.bard",
            "canva" to "com.canva.editor",
            "copilot" to "com.microsoft.copilot",
            "perplexity" to "ai.perplexity.app.android",

            // Google Apps
            "chrome" to "com.android.chrome",
            "google chrome" to "com.android.chrome",
            "browser" to "com.android.chrome",
            "gmail" to "com.google.android.gm",
            "mail" to "com.google.android.gm",
            "email" to "com.google.android.gm",
            "google maps" to "com.google.android.apps.maps",
            "maps" to "com.google.android.apps.maps",
            "map" to "com.google.android.apps.maps",
            "google pay" to "com.google.android.apps.nbu.paisa.user",
            "google pe" to "com.google.android.apps.nbu.paisa.user",
            "gpay" to "com.google.android.apps.nbu.paisa.user",
            "g pay" to "com.google.android.apps.nbu.paisa.user",
            "gpe" to "com.google.android.apps.nbu.paisa.user",
            "gp" to "com.google.android.apps.nbu.paisa.user",
            "google play" to "com.google.android.apps.nbu.paisa.user",
            "pay" to "com.google.android.apps.nbu.paisa.user",
            "youtube" to "com.google.android.youtube",
            "yt" to "com.google.android.youtube",
            "youtube music" to "com.google.android.apps.youtube.music",
            "yt music" to "com.google.android.apps.youtube.music",
            "google photos" to "com.google.android.apps.photos",
            "photos" to "com.google.android.apps.photos",
            "google drive" to "com.google.android.apps.docs",
            "drive" to "com.google.android.apps.docs",
            "google docs" to "com.google.android.apps.docs.editors.docs",
            "docs" to "com.google.android.apps.docs.editors.docs",
            "google sheets" to "com.google.android.apps.docs.editors.sheets",
            "sheets" to "com.google.android.apps.docs.editors.sheets",
            "google slides" to "com.google.android.apps.docs.editors.slides",
            "slides" to "com.google.android.apps.docs.editors.slides",
            "google translate" to "com.google.android.apps.translate",
            "translate" to "com.google.android.apps.translate",
            "google meet" to "com.google.android.apps.tachyon",
            "meet" to "com.google.android.apps.tachyon",
            "google lens" to "com.google.ar.lens",
            "lens" to "com.google.ar.lens",
            "google calendar" to "com.google.android.calendar",
            "calendar" to "com.google.android.calendar",
            "google keep" to "com.google.android.keep",
            "keep" to "com.google.android.keep",
            "notes" to "com.google.android.keep",
            "google assistant" to "com.google.android.apps.googleassistant",
            "assistant" to "com.google.android.apps.googleassistant",
            "playstore" to "com.android.vending",
            "play store" to "com.android.vending",
            "google play store" to "com.android.vending",
            "app store" to "com.android.vending",

            // Entertainment
            "spotify" to "com.spotify.music",
            "netflix" to "com.netflix.mediaclient",
            "amazon prime" to "com.amazon.avod.thirdpartyclient",
            "prime video" to "com.amazon.avod.thirdpartyclient",
            "prime" to "com.amazon.avod.thirdpartyclient",
            "hotstar" to "in.startv.hotstar",
            "disney hotstar" to "in.startv.hotstar",
            "jio cinema" to "com.jio.media.ondemand",
            "jiocinema" to "com.jio.media.ondemand",
            "zee5" to "com.graymatrix.did",
            "sony liv" to "com.sonyliv",

            // Finance & Payments
            "phonepe" to "com.phonepe.app",
            "phone pe" to "com.phonepe.app",
            "paytm" to "net.one97.paytm",
            "amazon" to "in.amazon.mShop.android.shopping",
            "amazon shopping" to "in.amazon.mShop.android.shopping",
            "flipkart" to "com.flipkart.android",
            "rapido" to "com.rapido.passenger",
            "blinkit" to "com.grofers.customerapp",
            "cred" to "com.dreamplug.androidapp",
            "myntra" to "com.myntra.android",

            // Productivity
            "calculator" to "com.google.android.calculator",
            "calc" to "com.google.android.calculator",
            "clock" to "com.google.android.deskclock",
            "alarm" to "com.google.android.deskclock",
            "timer" to "com.google.android.deskclock",
            "files" to "com.google.android.apps.nbu.files",
            "file manager" to "com.google.android.apps.nbu.files",
            "contacts" to "com.google.android.contacts",
            "dialer" to "com.google.android.dialer",
            "phone" to "com.google.android.dialer",

            // Communication
            "zoom" to "us.zoom.videomeetings",
            "teams" to "com.microsoft.teams",
            "microsoft teams" to "com.microsoft.teams",
            "skype" to "com.skype.raider",
            "signal" to "org.thoughtcrime.securesms",

            // Games
            "pubg" to "com.pubg.imobile",
            "bgmi" to "com.pubg.imobile",
            "free fire" to "com.dts.freefireth",
            "call of duty" to "com.activision.callofduty.shooter",
            "cod" to "com.activision.callofduty.shooter",

            // Utility
            "uber" to "com.ubercab",
            "ola" to "com.olacabs.customer",
            "swiggy" to "in.swiggy.android",
            "zomato" to "com.application.zomato",
            "weather" to "com.google.android.apps.weather"
        )
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    @Volatile
    private var isFlashlightOn = false

    val isTorchOn: Boolean
        get() = isFlashlightOn

    init {
        try {
            cameraManager.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    val torchId = findTorchCameraId()
                    if (torchId == null || cameraId == torchId) {
                        isFlashlightOn = enabled
                    }
                }
            }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            Log.e(TAG, "Error registering torch callback: ${e.message}")
        }
    }

    // -------------------------------------------------------------
    // Brightness Controls (Fixed — reliable auto-brightness disable)
    // -------------------------------------------------------------

    // -------------------------------------------------------------
    // Brightness Controls (Android 15 + Legacy support)
    // -------------------------------------------------------------

    fun setBrightnessPercent(percent: Int): String {
        val clamped = percent.coerceIn(0, 100)
        if (!Settings.System.canWrite(context)) {
            Log.w(TAG, "WRITE_SETTINGS permission is required for system brightness")
            try {
                val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ActivityLauncherHelper.startActivitySafely(context, intent)
            } catch (_: Exception) {}
            return "Please grant System Settings permission in Settings to allow brightness control."
        }

        return try {
            // Step 1: Force disable auto-brightness FIRST
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )

            // Step 2: Set screen_brightness_float (Required for Android 13/14/15, e.g. Vivo/OnePlus/Xiaomi)
            val floatValue = clamped / 100.0f
            try {
                Settings.System.putFloat(
                    context.contentResolver,
                    "screen_brightness_float",
                    floatValue
                )
            } catch (e: Exception) {
                Log.d(TAG, "screen_brightness_float not supported: ${e.message}")
            }

            // Step 3: Set legacy brightness value (0-255 range)
            val brightnessValue = ((clamped / 100.0) * 255).roundToInt().coerceIn(1, 255)
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                brightnessValue
            )

            Log.i(TAG, "Brightness set to $clamped% (float=$floatValue, raw=$brightnessValue, mode=MANUAL)")
            "Screen brightness set to $clamped percent."
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set brightness: ${e.message}", e)
            "Failed to change brightness."
        }
    }

    fun adjustBrightness(increase: Boolean): String {
        if (!Settings.System.canWrite(context)) {
            return "Please grant System Settings permission to allow brightness adjustment."
        }

        // Force manual mode before adjusting
        try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
        } catch (_: Exception) {}

        // Read current brightness from float first, fallback to integer
        val currentPercent = try {
            val floatVal = Settings.System.getFloat(context.contentResolver, "screen_brightness_float")
            (floatVal * 100).roundToInt()
        } catch (_: Exception) {
            val intVal = try {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            } catch (_: Exception) {
                128
            }
            ((intVal / 255.0) * 100).roundToInt()
        }

        val delta = if (increase) 20 else -20
        return setBrightnessPercent(currentPercent + delta)
    }

    // -------------------------------------------------------------
    // Volume Controls
    // -------------------------------------------------------------

    fun setVolumePercent(percent: Int): String {
        val clamped = percent.coerceIn(0, 100)
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val targetVolume = ((clamped / 100.0) * maxVolume).roundToInt().coerceIn(0, maxVolume)

        return try {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                targetVolume,
                AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_PLAY_SOUND
            )
            try {
                if (clamped == 0) {
                    audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
                }
            } catch (_: Exception) {}

            if (clamped == 0) {
                "Media volume muted."
            } else {
                "Volume set to $clamped percent."
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set volume: ${e.message}", e)
            "Could not change volume."
        }
    }

    fun adjustVolume(increase: Boolean): String {
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        // Ensure a noticeable jump of at least 15% per step
        val step = max(1, (maxVolume * 0.15).roundToInt())
        val targetVolume = (if (increase) currentVolume + step else currentVolume - step).coerceIn(0, maxVolume)

        return try {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                targetVolume,
                AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_PLAY_SOUND
            )
            val percent = ((targetVolume / maxVolume.toFloat()) * 100).roundToInt()
            if (increase) "Volume increased to $percent percent." else "Volume decreased to $percent percent."
        } catch (e: Exception) {
            Log.e(TAG, "Error adjusting volume: ${e.message}", e)
            "Failed to adjust volume."
        }
    }

    fun muteVolume(mute: Boolean): String {
        return if (mute) {
            setVolumePercent(0)
        } else {
            setVolumePercent(50)
        }
    }

    // -------------------------------------------------------------
    // Phone Calling (Cellular / SIM Dialer)
    // -------------------------------------------------------------

    fun makePhoneCall(contactOrNumber: String): String {
        val clean = contactOrNumber.trim()
        if (clean.isBlank()) return "Who would you like to call?"

        val rawDigits = clean.replace(Regex("[^0-9+]"), "")
        val isRawNumber = rawDigits.length >= 7 && (clean.startsWith("+") || clean.all { it.isDigit() || it.isWhitespace() || it == '-' })

        val phoneNumber: String
        val displayName: String

        if (isRawNumber) {
            phoneNumber = rawDigits
            displayName = rawDigits
        } else {
            val resolver = contactResolver ?: ContactResolver(context)
            val res = resolver.resolveContact(clean)
            when (res) {
                is ContactResolutionResult.SingleMatch -> {
                    phoneNumber = res.contact.phoneNumber
                    displayName = res.contact.name
                }
                is ContactResolutionResult.MultipleMatches -> {
                    val names = res.candidates.take(3).joinToString(" or ") { it.name }
                    return "Which $clean? I found $names."
                }
                else -> {
                    return "I could not find a phone number for $clean."
                }
            }
        }

        if (phoneNumber.isBlank()) {
            return "No phone number found for $clean."
        }

        return try {
            val hasCallPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CALL_PHONE
            ) == PackageManager.PERMISSION_GRANTED

            val intent = if (hasCallPermission) {
                Intent(Intent.ACTION_CALL, Uri.parse("tel:$phoneNumber")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneNumber")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            ActivityLauncherHelper.startActivitySafely(context, intent)
            "Calling $displayName."
        } catch (e: Exception) {
            Log.e(TAG, "Failed to place call: ${e.message}", e)
            "Could not initiate phone call."
        }
    }

    // -------------------------------------------------------------
    // Flashlight Controls
    // -------------------------------------------------------------

    fun setFlashlight(enabled: Boolean): String {
        return try {
            val cameraId = findTorchCameraId() ?: return "No flashlight hardware detected on this device."
            cameraManager.setTorchMode(cameraId, enabled)
            isFlashlightOn = enabled
            if (enabled) "Flashlight turned on." else "Flashlight turned off."
        } catch (e: Exception) {
            Log.e(TAG, "Error setting torch mode: ${e.message}", e)
            "Unable to access the flashlight."
        }
    }

    fun toggleFlashlight(): String {
        return setFlashlight(!isFlashlightOn)
    }

    private fun findTorchCameraId(): String? {
        return try {
            val ids = cameraManager.cameraIdList
            // 1. Back-facing camera with flash
            for (id in ids) {
                val chars = cameraManager.getCameraCharacteristics(id)
                val flashAvailable = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
                if (flashAvailable && lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
                    return id
                }
            }
            // 2. Any camera with flash available
            for (id in ids) {
                val chars = cameraManager.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                    return id
                }
            }
            Log.w(TAG, "No camera with FLASH_INFO_AVAILABLE == true found in: ${ids.toList()}")
            null
        } catch (e: Exception) {
            Log.e(TAG, "findTorchCameraId failed: ${e.message}", e)
            null
        }
    }

    // -------------------------------------------------------------
    // Web Search & URL Opening (No API needed — opens Chrome/Browser)
    // -------------------------------------------------------------

    fun openUrl(rawUrl: String): String {
        val normalized = DomainNormalizer.normalizeToUrl(rawUrl)
        val uri = Uri.parse(normalized)
        val chromeIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.android.chrome")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, context.packageName)
            putExtra("com.android.browser.application_id", context.packageName)
        }

        return if (ActivityLauncherHelper.startActivitySafely(context, chromeIntent)) {
            "Opening $normalized in Chrome."
        } else {
            val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, context.packageName)
            }
            if (ActivityLauncherHelper.startActivitySafely(context, fallbackIntent)) {
                "Opening $normalized."
            } else {
                "Could not open $rawUrl."
            }
        }
    }

    suspend fun openUrlsInChromeTabs(urls: List<String>): Boolean {
        if (urls.isEmpty()) return false
        var anyLaunched = false
        val baseTime = System.currentTimeMillis()

        for ((index, rawUrl) in urls.withIndex()) {
            val urlString = if (rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true)) {
                rawUrl
            } else {
                "https://$rawUrl"
            }
            val uri = Uri.parse(urlString)
            val chromeIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, context.packageName)
                putExtra("com.android.browser.application_id", context.packageName)
            }

            val launched = ActivityLauncherHelper.startActivitySafely(context, chromeIntent)
            if (launched) {
                anyLaunched = true
            } else {
                val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, context.packageName)
                }
                if (ActivityLauncherHelper.startActivitySafely(context, fallbackIntent)) {
                    anyLaunched = true
                }
            }

            // Delay 400ms between multiple tabs so Chrome creates separate tab tasks
            if (urls.size > 1 && index < urls.size - 1) {
                delay(400L)
            }
        }
        return anyLaunched
    }

    suspend fun openMultipleUrls(rawUrls: List<String>): String {
        if (rawUrls.isEmpty()) return "No websites specified to open."
        val ok = openUrlsInChromeTabs(rawUrls)
        return if (ok) {
            if (rawUrls.size == 1) {
                "Opening ${DomainNormalizer.normalizeToUrl(rawUrls.first())} in browser."
            } else {
                "Opening ${rawUrls.size} websites in separate tabs."
            }
        } else {
            "Could not open specified websites."
        }
    }

    fun searchWeb(query: String): String {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return "Please specify what you want to search for."
        }

        // Direct URL / Domain check
        val domainRegex = Regex(".*\\b([a-zA-Z0-9-]+\\.(?:com|org|net|in|io|co|ai|edu|gov|app|dev|me)(?:/[^\\s]*)?)\\b.*", RegexOption.IGNORE_CASE)
        val domainMatch = domainRegex.find(cleanQuery)
        if (domainMatch != null || cleanQuery.startsWith("http://") || cleanQuery.startsWith("https://") || cleanQuery.startsWith("www.")) {
            val urlTarget = domainMatch?.groupValues?.get(1) ?: cleanQuery
            return openUrl(urlTarget)
        }

        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val searchUrl = "https://www.google.com/search?q=$encoded"
        return openUrl(searchUrl)
    }

    fun extractUrlsFromText(input: String): List<String> {
        val urls = mutableListOf<String>()
        val explicitUrlRegex = Regex("""https?://[^\s,"'<>]+""", RegexOption.IGNORE_CASE)
        for (m in explicitUrlRegex.findAll(input)) {
            val u = m.value.trimEnd('.', ',', ';', '!', '?', ')')
            if (u.isNotEmpty() && !urls.contains(u)) urls.add(u)
        }

        val domainRegex = Regex("""\b(?:www\.)?([a-zA-Z0-9-]+\.)+(com|in|org|net|io|co|dev|app|ai|gov|edu|me|tech|info|online|xyz|site|store|cc|tv|uk|us|ca|de|fr|jp|cn|biz)(/[^\s,"'<>]*)?\b""", RegexOption.IGNORE_CASE)
        for (m in domainRegex.findAll(input)) {
            val clean = m.value.trimEnd('.', ',', ';', '!', '?', ')')
            val full = if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) clean else "https://$clean"
            if (!urls.any { it.equals(full, ignoreCase = true) || it.contains(clean, ignoreCase = true) }) {
                urls.add(full)
            }
        }
        return urls
    }

    fun parseTargetUrl(query: String): String? {
        var clean = query.trim()
        val lower = clean.lowercase(Locale.ROOT)

        val prefixes = listOf("open website", "open site", "visit website", "visit site", "open url", "navigate to", "visit", "open")
        for (prefix in prefixes) {
            if (lower.startsWith(prefix)) {
                val candidate = clean.substring(prefix.length).trim()
                if (candidate.isNotEmpty()) {
                    clean = candidate
                    break
                }
            }
        }

        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return clean
        }

        val cleanLower = clean.lowercase(Locale.ROOT)
        // Smart URL resolution for web-only creative tools & explicit website requests
        when {
            cleanLower.contains("google flow") || cleanLower.contains("flow website") || cleanLower == "flow" || cleanLower.contains("flow ai") -> return "https://flow.google.com"
            cleanLower.contains("chatgpt.com") || cleanLower.contains("chatgpt website") || cleanLower.contains("chatgpt site") -> return "https://chatgpt.com"
            cleanLower.contains("canva.com") || cleanLower.contains("canva website") || cleanLower.contains("canva site") -> return "https://www.canva.com"
            cleanLower.contains("gemini.google") || cleanLower.contains("gemini website") || cleanLower.contains("gemini site") -> return "https://gemini.google.com"
            cleanLower.contains("runway") -> return "https://runwayml.com"
            cleanLower.contains("pika") -> return "https://pika.art"
            cleanLower.contains("luma") -> return "https://lumalabs.ai"
            cleanLower.contains("midjourney") -> return "https://www.midjourney.com"
            cleanLower.contains("kling") -> return "https://klingai.com"
        }
        val domainRegex = Regex("""^([a-zA-Z0-9-]+\.)+(com|in|org|net|io|co|dev|app|ai|gov|edu|me|tech|info|online|xyz|site|store|cc|tv|uk|us|ca|de|fr|jp|cn|biz)(/.*)?$""")
        if (domainRegex.matches(cleanLower)) {
            return "https://$clean"
        }

        if (cleanLower.startsWith("www.") || (cleanLower.contains(".") && !cleanLower.contains(" ") && cleanLower.indexOf(".") < cleanLower.length - 2)) {
            return "https://$clean"
        }

        return null
    }

    // -------------------------------------------------------------
    // App Launching (Smart resolution with 100+ aliases)
    // -------------------------------------------------------------

    /**
     * Fast-path social search. Prefer opening the requested app directly with its search URL;
     * if the app cannot handle it, open the app itself rather than sending the command to an AI.
     */
    fun searchSocialApp(appName: String, query: String): String {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return "What should I search for in $appName?"
        val encoded = Uri.encode(cleanQuery)
        val normalized = appName.trim().lowercase(Locale.ROOT)
        val packageName = when (normalized) {
            "instagram", "insta" -> "com.instagram.android"
            "instazen" -> resolveInstalledPackageByName("instazen")
            else -> null
        }
        if (packageName == null) {
            return openApp(appName)
        }
        val uri = when (normalized) {
            "instagram", "insta" -> Uri.parse("https://www.instagram.com/explore/search/keyword/?q=$encoded")
            else -> Uri.parse("https://www.instagram.com/explore/search/keyword/?q=$encoded")
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val launched = ActivityLauncherHelper.startActivitySafely(context, intent)
            if (launched) {
                "Opening $appName search for $cleanQuery."
            } else {
                Log.w(TAG, "Direct $appName search URL was not handled; opening app instead.")
                openApp(appName)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct $appName search failed; opening app: ${e.message}")
            openApp(appName)
        }
    }

    /**
     * Universal installed-app search. It launches the requested app, waits for its window
     * to become foreground, then uses the same verified typing pipeline as the visual agent.
     * If the app exposes no searchable field, JARVIS reports that instead of guessing at controls.
     */
    suspend fun searchInApp(appName: String, query: String): String {
        val cleanQuery = query.trim()
        val cleanApp = appName.trim()
        if (!isSafeSearchQuery(cleanQuery)) {
            return "I can't search for content that could enable harm or bypass safety protections."
        }
        if (cleanQuery.isBlank() || cleanApp.isBlank()) return "Tell me what to search for and which app to use."

        val normalized = cleanApp.lowercase(Locale.ROOT)
        val knownWebDomains = mapOf(
            "reddit" to "reddit.com", "tiktok" to "tiktok.com", "instagram" to "instagram.com",
            "facebook" to "facebook.com", "twitter" to "x.com", "x" to "x.com",
            "linkedin" to "linkedin.com", "pinterest" to "pinterest.com", "spotify" to "spotify.com",
            "amazon" to "amazon.in", "flipkart" to "flipkart.com", "netflix" to "netflix.com",
            "discord" to "discord.com", "telegram" to "t.me", "quora" to "quora.com",
            "medium" to "medium.com", "github" to "github.com", "canva" to "canva.com",
            "chatgpt" to "chatgpt.com", "gemini" to "gemini.google.com"
        )
        val domain = knownWebDomains[normalized]
            ?: cleanApp.takeIf { it.matches(Regex("""(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}""")) }
        val mappedPackage = POPULAR_APP_PACKAGES[normalized]
            ?: POPULAR_APP_PACKAGES[normalized.replace(" ", "")]
        val expectedPackage = mappedPackage?.takeIf { packageName ->
            context.packageManager.getLaunchIntentForPackage(packageName) != null
        } ?: resolveInstalledPackageByName(cleanApp)

        if (expectedPackage == null) {
            if (domain != null) {
                val siteQuery = URLEncoder.encode("site:$domain $cleanQuery", "UTF-8")
                return openUrl("https://www.google.com/search?q=$siteQuery")
            }
            val publicSearch = if (domain != null) {
                val siteQuery = URLEncoder.encode("site:$domain $cleanQuery", "UTF-8")
                openUrl("https://www.google.com/search?q=$siteQuery")
            } else {
                searchWeb("\"$cleanApp\" $cleanQuery")
            }
            return "The app isn't installed, so I searched public web results instead. $publicSearch"
        }

        val launchResult = openApp(cleanApp)
        if (launchResult.startsWith("Failed", true) || launchResult.startsWith("Could not", true) ||
            launchResult.startsWith("I could not find", true)) return launchResult

        val service = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
            ?: return "$launchResult Enable JARVIS Accessibility Service to let me search inside the app."
        var foreground = false
        for (attempt in 0 until 24) {
            val activePackage = service.getActiveRootNode()?.packageName?.toString().orEmpty()
            if (activePackage == expectedPackage || activePackage.startsWith("$expectedPackage:")) {
                foreground = true
                break
            }
            delay(150L)
        }
        if (!foreground) {
            return "$launchResult I couldn't confirm that $cleanApp reached the foreground, so I did not type into another app."
        }

        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
        val direct = orchestrator.handleType(cleanQuery, targetInputName = "search")
        if (direct.success) return "Searched for '$cleanQuery' in $cleanApp. ${direct.message}"

        // Some apps hide their search input behind a magnifying-glass/Search control.
        val openedSearch = orchestrator.handleClick(
            "Search",
            taskGoal = "Open the Search control in $cleanApp so the user can search for: $cleanQuery"
        )
        if (openedSearch.success) {
            delay(350L)
            val retry = orchestrator.handleType(cleanQuery, targetInputName = "search")
            if (retry.success) return "Entered '$cleanQuery' in $cleanApp search. ${retry.message}"
            return "I opened $cleanApp's Search screen, but its input field could not be verified. ${retry.message}"
        }
        return "I opened $cleanApp, but its search control wasn't exposed clearly enough to use safely. ${direct.message}"
    }

    /**
     * Opens a targeted Instagram destination immediately without an AI round-trip.
     * Instagram does not expose public deep links for silently liking/following or sending DMs;
     * those requests navigate to the relevant screen and leave the final interaction to the user.
     * Instazen's URI scheme is not assumed; it is launched directly where app-specific routes are unknown.
     */
    /**
     * Local fast path for Instagram/Instazen voice actions. Instagram profile/post actions
     * use accessibility only after the requested destination has been opened and observed.
     */
    suspend fun socialAppAction(appName: String, action: String, target: String, message: String = ""): String {
        val normalized = appName.trim().lowercase(Locale.ROOT)
        val cleanTarget = target.trim().trimStart('@')
        val actionName = action.lowercase(Locale.ROOT)
        if (normalized == "instazen") {
            openApp("Instazen")
            return when (actionName) {
                "search" -> "Opening Instazen. Search for $cleanTarget there."
                "message" -> "Opening Instazen. Its chat route isn't exposed to JARVIS yet; open the chat with $cleanTarget there."
                "follow" -> "Opening Instazen. App-specific Follow interaction isn't available yet."
                "like" -> "Opening Instazen. App-specific Like interaction isn't available yet."
                "share" -> "Opening Instazen. Use Share on the intended post."
                "inbox" -> "Opening Instazen messages; if the app doesn't open its inbox directly, select Messages."
                else -> "Opening Instazen."
            }
        }
        if (normalized != "instagram" && normalized != "insta") return "Unsupported social app: $appName."
        if (actionName != "inbox" && cleanTarget.isBlank()) return "Please tell me the Instagram username or exact post link."

        val safeTarget = cleanTarget
            .removePrefix("https://www.instagram.com/")
            .removePrefix("https://instagram.com/")
            .trim('/').substringBefore('?')
        val url = when (actionName) {
            "search" -> "https://www.instagram.com/explore/search/keyword/?q=" + Uri.encode(cleanTarget)
            "inbox" -> "https://www.instagram.com/direct/inbox/"
            "message" -> {
                if (!safeTarget.matches(Regex("[A-Za-z0-9._]{1,30}"))) return "Please provide a valid Instagram username."
                "https://ig.me/m/" + Uri.encode(safeTarget)
            }
            "follow" -> {
                if (!safeTarget.matches(Regex("[A-Za-z0-9._]{1,30}"))) return "For Follow, say a valid Instagram username."
                "https://www.instagram.com/$safeTarget/"
            }
            "like", "share" -> {
                val uri = try { Uri.parse(cleanTarget) } catch (_: Exception) { null }
                if (uri?.host?.lowercase(Locale.ROOT)?.let { it == "instagram.com" || it == "www.instagram.com" } != true) {
                    return "For $action, provide the exact Instagram post URL so I don't act on the wrong post."
                }
                cleanTarget
            }
            else -> return "That Instagram action isn't supported yet."
        }

        if (actionName == "share") {
            return try {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share Instagram post").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opened the share sheet for the Instagram post. Choose the intended destination to finish sharing."
            } catch (e: Exception) {
                Log.w(TAG, "Could not open Instagram share sheet: ${e.message}")
                "Couldn't open the share sheet."
            }
        }

        val launched = try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.instagram.android")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            ActivityLauncherHelper.startActivitySafely(context, intent)
        } catch (e: Exception) {
            Log.w(TAG, "Instagram direct route failed: ${e.message}")
            false
        }
        if (!launched) return openApp("Instagram")
        if (actionName == "search") return "Opening Instagram search for $cleanTarget."
        if (actionName == "inbox") return "Opening Instagram messages."

        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
        val expected = orchestrator.waitForUiState(expectedPackage = "com.instagram.android", timeoutMs = 12_000L)
        if (!expected.ready) return "Opened Instagram, but its screen isn't accessible. Enable JARVIS Accessibility and try again."
        val screen = orchestrator.inspectScreen(waitForContent = true).lowercase(Locale.ROOT)

        when (actionName) {
            "follow" -> {
                if (screen.contains("following") || screen.contains("requested")) {
                    return "That account already appears to be followed or has a pending follow request."
                }
                val result = orchestrator.handleClick("Follow", taskGoal = "User explicitly requested to follow Instagram account @$safeTarget")
                return if (result.success) "Follow action performed or attempted for @$safeTarget. ${result.message}"
                    else "Opened @$safeTarget, but couldn't verify Follow: ${result.message}"
            }
            "like" -> {
                if (screen.contains("unlike")) return "This post already appears to be liked."
                val result = orchestrator.handleClick("Like", taskGoal = "User explicitly requested to like this Instagram post: $url")
                return if (result.success) "Like action performed or attempted. ${result.message}"
                    else "Post opened, but couldn't verify Like: ${result.message}"
            }
            "message" -> {
                if (message.isBlank()) return "Opened the Instagram chat with @$safeTarget. Tell me what message to send."
                val typed = orchestrator.handleType(message, targetInputName = "message")
                if (!typed.success) return "Chat opened, but I couldn't enter the message: ${typed.message}"
                val sent = orchestrator.handleClick("Send", taskGoal = "User explicitly requested to send this Instagram message to @$safeTarget: $message")
                return if (sent.success) "Message send action attempted for @$safeTarget. ${sent.message}"
                    else "Message entered, but sending couldn't be verified: ${sent.message}"
            }
        }
        return "Opened Instagram."
    }

    /** Best-effort package for a spoken app name, so a launch can be verified against the foreground window. */
    fun resolvePackageForApp(appName: String): String? {
        val clean = appName.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return null
        return POPULAR_APP_PACKAGES[clean]
            ?: POPULAR_APP_PACKAGES[clean.replace(" ", "")]
            ?: POPULAR_APP_PACKAGES[clean.replace("-", "")]
            ?: resolveInstalledPackageByName(clean)
    }

    fun openApp(appNameOrPackage: String): String {
        val clean = appNameOrPackage.trim().lowercase(Locale.ROOT)
        Log.i(TAG, "openApp called with: '$clean'")

        // Check if query is actually a URL or domain: e.g. "open github.com"
        val domainRegex = Regex(".*\\b([a-zA-Z0-9-]+\\.(?:com|org|net|in|io|co|ai|edu|gov|app|dev|me)(?:/[^\\s]*)?)\\b.*", RegexOption.IGNORE_CASE)
        val domainMatch = domainRegex.find(clean)
        if (domainMatch != null || clean.startsWith("http://") || clean.startsWith("https://") || clean.startsWith("www.")) {
            val urlTarget = domainMatch?.groupValues?.get(1) ?: clean
            return openUrl(urlTarget)
        }

        // Special case: Camera
        if (clean == "camera" || clean == "cam") {
            val cameraIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                ActivityLauncherHelper.startActivitySafely(context, cameraIntent)
                "Opening Camera."
            } catch (e: Exception) {
                // Try direct package
                val pkg = resolveInstalledPackageByName("camera") ?: "com.android.camera"
                context.packageManager.getLaunchIntentForPackage(pkg)?.let {
                    ActivityLauncherHelper.startActivitySafely(context, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return "Opening Camera."
                }
                "Failed to open Camera."
            }
        }

        // Special case: Settings
        if (clean == "settings" || clean == "setting") {
            val settingsIntent = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                ActivityLauncherHelper.startActivitySafely(context, settingsIntent)
                "Opening Settings."
            } catch (e: Exception) {
                "Failed to open Settings."
            }
        }

        // Special case: Gallery/Photos
        if (clean == "gallery" || clean == "photo gallery" || clean == "photos") {
            val pkg = resolveInstalledPackageByName("gallery")
                ?: resolveInstalledPackageByName("photos")
                ?: "com.google.android.apps.photos"
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                ActivityLauncherHelper.startActivitySafely(context, launchIntent)
                return "Opening Gallery."
            }
            val galleryIntent = Intent(Intent.ACTION_VIEW).apply {
                type = "image/*"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                ActivityLauncherHelper.startActivitySafely(context, galleryIntent)
                "Opening Gallery."
            } catch (e: Exception) {
                "Failed to open Gallery."
            }
        }

        // Smart Alias check: if user says "google play", smartly check if GPay is intended
        var targetPackage: String? = null
        if (clean == "google play") {
            val gpayPkg = "com.google.android.apps.nbu.paisa.user"
            val hasGPay = try {
                context.packageManager.getPackageInfo(gpayPkg, 0) != null
            } catch (_: Exception) { false }
            targetPackage = if (hasGPay) gpayPkg else "com.android.vending"
        } else {
            // Step 1: Try exact match from smart aliases map
            targetPackage = POPULAR_APP_PACKAGES[clean]
                ?: POPULAR_APP_PACKAGES[clean.replace(" ", "")]
                ?: POPULAR_APP_PACKAGES[clean.replace("-", "")]
        }

        // Step 2: Search installed launcher activities and applications
        if (targetPackage == null) {
            targetPackage = resolveInstalledPackageByName(clean)
        }

        if (targetPackage != null) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(targetPackage)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                return try {
                    val launched = ActivityLauncherHelper.startActivitySafely(context, launchIntent)
                    Log.i(TAG, "Successfully launched via ActivityLauncherHelper: $targetPackage ($launched)")
                    "Opening ${clean.replaceFirstChar { it.uppercase() }}."
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to launch $targetPackage: ${e.message}")
                    "Failed to launch app."
                }
            } else {
                Log.w(TAG, "Package $targetPackage found but no launch intent available")
            }
        }

        // Fallback: If no app is installed on phone, check if it is a known web-only platform (e.g. Google Flow)
        val webFallbackUrl = parseTargetUrl(clean)
        if (webFallbackUrl != null) {
            Log.i(TAG, "No native app found for '$clean', falling back to web platform: $webFallbackUrl")
            return openUrl(webFallbackUrl)
        }

        return "I could not find $appNameOrPackage installed on this device."
    }

    private fun resolveInstalledPackageByName(query: String): String? {
        val pm = context.packageManager
        val cleanQuery = query.lowercase(Locale.ROOT).trim()

        // 1. Query launcher activities first (guarantees launchable apps)
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveList = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (e: Exception) {
            emptyList()
        }

        val appEntries = mutableListOf<Pair<String, String>>() // Pair(label, packageName)
        for (ri in resolveList) {
            val label = ri.loadLabel(pm).toString().lowercase(Locale.ROOT).trim()
            val pkg = ri.activityInfo.packageName
            appEntries.add(Pair(label, pkg))
        }

        // Pass 1: Exact match on label
        for ((label, pkg) in appEntries) {
            if (label == cleanQuery) return pkg
        }

        // Pass 2: Normalized match (spaces/punctuation removed, e.g. "google pay" == "googlepay")
        val normalizedQuery = cleanQuery.replace(Regex("[\\s._-]+"), "")
        for ((label, pkg) in appEntries) {
            val normLabel = label.replace(Regex("[\\s._-]+"), "")
            if (normLabel == normalizedQuery) return pkg
        }

        // Pass 3: Label contains query or query contains label
        for ((label, pkg) in appEntries) {
            if (label.contains(cleanQuery) || cleanQuery.contains(label)) return pkg
        }

        // Pass 4: Word prefix match (e.g. "insta" matches "Instagram")
        for ((label, pkg) in appEntries) {
            val words = label.split(" ", ".", "_", "-")
            if (words.any { it.startsWith(cleanQuery) || cleanQuery.startsWith(it) }) return pkg
        }

        // Pass 5: Levenshtein fuzzy similarity
        var bestPkg: String? = null
        var bestScore = 0.65f
        for ((label, pkg) in appEntries) {
            val score = calculateStringSimilarity(cleanQuery, label)
            if (score > bestScore) {
                bestScore = score
                bestPkg = pkg
            }
        }
        if (bestPkg != null) return bestPkg

        // Fallback: check all installed applications metadata
        try {
            val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            for (app in installed) {
                val label = pm.getApplicationLabel(app).toString().lowercase(Locale.ROOT).trim()
                if (label.contains(cleanQuery) || cleanQuery.contains(label)) {
                    if (pm.getLaunchIntentForPackage(app.packageName) != null) {
                        return app.packageName
                    }
                }
            }
        } catch (_: Exception) {}

        return null
    }


    /** Voice-driven allowlisted control of JARVIS's own non-sensitive preferences. */
    fun controlJarvisApp(settingName: String, rawValue: String): String {
        val prefs = com.jarvis.assistant.data.preferences.AppPreferences(context)
        val key = settingName.lowercase(Locale.ROOT).trim()
        val value = rawValue.lowercase(Locale.ROOT).trim()
        val enabled = value in setOf("on", "enable", "enabled", "true", "yes")
        val disabled = value in setOf("off", "disable", "disabled", "false", "no")
        return try {
            when (key) {
                "touch glow" -> { if (!enabled && !disabled) return "Say turn touch glow on or off."; prefs.touchGlowEnabled = enabled; "JARVIS touch glow " + if (enabled) "enabled." else "disabled." }
                "silent mode" -> { if (!enabled && !disabled) return "Say turn silent mode on or off."; prefs.isSilentExecutionMode = enabled; "JARVIS silent mode " + if (enabled) "enabled." else "disabled." }
                "floating avatar", "task overlay" -> { if (!enabled && !disabled) return "Say turn the floating avatar on or off."; prefs.isTaskOverlayEnabled = enabled; "JARVIS floating avatar " + if (enabled) "enabled." else "disabled." }
                "mic mute", "microphone mute" -> { if (!enabled && !disabled) return "Say microphone mute on or off."; prefs.isMicMuted = enabled; "JARVIS microphone " + if (enabled) "muted." else "unmuted." }
                "theme" -> {
                    val theme = when (value.replace(" ", "_")) {
                        "clean_dark", "clean", "gemini", "chatgpt" -> "clean_dark"
                        "clean_light", "claude" -> "clean_light"
                        "venom", "pitch_venom_black", "pitch_black", "pure_black", "black", "amoled", "oled" -> "venom"
                        "light", "pearl_white" -> "light"
                        "dark", "midnight_onyx", "cyberpunk_neon", "emerald_obsidian" -> "dark"
                        "red" -> "red"
                        "sunset", "rose_gold" -> "sunset"
                        "crystal", "crystal_mirror", "mirror" -> "crystal"
                        "custom" -> "custom"
                        else -> return "Available JARVIS themes: clean dark, clean light, light, dark, red, sunset, crystal mirror, or custom."
                    }
                    prefs.appTheme = theme
                    "JARVIS theme set to $theme."
                }
                "orb animation" -> {
                    val animation = value.replace(" ", "_")
                    val valid = setOf("default", "alpha_orb", "eleptical_orb", "aurora_orb", "iron_man_head", "full_human", "quantum_core", "siri_glow", "crystal_orb", "ultron_orb")
                    if (animation !in valid) return "Available orb animations: default, alpha orb, eleptical orb, aurora orb, iron man head, full human, quantum core, siri glow, crystal orb, ultron orb."
                    prefs.orbAnimation = animation
                    "JARVIS orb animation changed to $animation."
                }
                "orb speed", "orb glow", "orb size", "liquid glass" -> {
                    val number = value.removeSuffix("%").toFloatOrNull() ?: return "Give a numeric value for $key."
                    when (key) {
                        "orb speed" -> prefs.orbSpeed = number.coerceIn(0.25f, 3f)
                        "orb glow" -> {
                            val glow = (number / if (value.endsWith("%")) 50f else 1f).coerceIn(0f, 2f)
                            prefs.orbGlow = glow
                            // The orb on Home reads the glow saved per orb style, so the spoken change is saved there as well.
                            prefs.setOrbGlow(prefs.orbAnimation, glow)
                        }
                        "orb size" -> {
                            val size = (number / if (value.endsWith("%")) 100f else 1f).coerceIn(0.6f, 1.4f)
                            prefs.orbScale = size
                            prefs.setOrbSize(prefs.orbAnimation, size)
                        }
                        else -> prefs.liquidGlassStrength = number.toInt().coerceIn(0, 100)
                    }
                    "JARVIS $key updated."
                }
                "language" -> {
                    val allowed = setOf("auto", "english", "hindi", "kannada", "bengali", "telugu", "tamil", "marathi")
                    if (value !in allowed) return "Choose Auto, English, Hindi, Kannada, Bengali, Telugu, Tamil, or Marathi."
                    prefs.language = value.replaceFirstChar { it.uppercase() }
                    "JARVIS language set to $value."
                }
                "voice" -> { if (value.length !in 2..40) return "Tell me the voice name you want."; prefs.voice = value; "JARVIS voice preference updated." }
                "personality" -> {
                    val allowed = setOf("assistant", "friendly", "professional", "concise", "humorous")
                    if (value !in allowed) return "Available personalities: assistant, friendly, professional, concise, humorous."
                    prefs.personality = value
                    "JARVIS personality set to $value."
                }
                "overlay avatar" -> {
                    val avatar = value.replace(" ", "_")
                    val allowed = setOf("alien", "blob", "cat", "circle", "cloud", "droid", "drop", "flower", "ghost", "hexagon", "mech", "pebble", "pill", "puddle", "square", "star", "triangle")
                    if (avatar !in allowed) return "Try an available avatar: ghost, droid, cat, mech, star, or another listed avatar."
                    prefs.taskOverlayAvatar = avatar
                    "JARVIS overlay avatar changed to $avatar."
                }
                "overlay mode" -> { if (value !in setOf("always", "working")) return "Overlay mode can be always or working."; prefs.taskOverlayMode = value; "JARVIS overlay mode set to $value." }
                "settings icon shape" -> {
                    val shape = when (value) { "plain" -> 0; "rectangular", "rectangle" -> 1; "squircle", "pillowy" -> 2; "circle", "circular" -> 3; else -> return "Choose plain, rectangular, squircle, or circular." }
                    prefs.settingsIconShape = shape
                    "JARVIS settings icon shape updated."
                }
                "refresh rate" -> {
                    val hz = value.toIntOrNull()
                    if (value != "system" && (hz == null || hz !in 60..144)) return "Refresh rate must be system or between 60 and 144 hertz."
                    prefs.uiRefreshRate = value
                    "JARVIS refresh-rate preference updated."
                }
                else -> "I don't have a JARVIS setting named $settingName yet."
            }
        } catch (e: Exception) {
            Log.e(TAG, "JARVIS app setting update failed: $key", e)
            "I couldn't update that JARVIS setting."
        }
    }

    /** Blocks searches that would direct a teen toward restricted or dangerous content. */
    private fun isSafeSearchQuery(query: String): Boolean {
        val normalized = query.lowercase(Locale.ROOT)
        val restrictedTerms = listOf(
            "gun", "firearm", "ammunition", "bomb", "explosive", "grenade",
            "knife", "switchblade", "taser", "pepper spray",
            "cocaine", "heroin", "methamphetamine", "fentanyl", "marijuana", "weed", "thc",
            "vape", "vaping", "cigarette", "tobacco", "alcohol", "beer", "vodka",
            "casino", "sports betting", "betting tips", "online gambling", "porn", "xxx"
        )
        return restrictedTerms.none { term ->
            Regex("(?<![a-z0-9])" + Regex.escape(term) + "(?![a-z0-9])").containsMatchIn(normalized)
        }
    }

    private fun calculateStringSimilarity(s1: String, s2: String): Float {
        val longer = if (s1.length > s2.length) s1 else s2
        val shorter = if (s1.length > s2.length) s2 else s1
        if (longer.isEmpty()) return 1.0f
        val dist = levenshtein(longer, shorter)
        return (longer.length - dist).toFloat() / longer.length.toFloat()
    }

    private fun levenshtein(lhs: CharSequence, rhs: CharSequence): Int {
        var cost = IntArray(lhs.length + 1) { it }
        var newCost = IntArray(lhs.length + 1) { 0 }
        for (i in 1..rhs.length) {
            newCost[0] = i
            for (j in 1..lhs.length) {
                val match = if (lhs[j - 1] == rhs[i - 1]) 0 else 1
                val costReplace = cost[j - 1] + match
                val costInsert = cost[j] + 1
                val costDelete = newCost[j - 1] + 1
                newCost[j] = kotlin.math.min(kotlin.math.min(costInsert, costDelete), costReplace)
            }
            val swap = cost
            cost = newCost
            newCost = swap
        }
        return cost[lhs.length]
    }
}
