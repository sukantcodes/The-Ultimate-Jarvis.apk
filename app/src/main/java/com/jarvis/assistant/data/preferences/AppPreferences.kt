package com.jarvis.assistant.data.preferences

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.data.model.GeminiConstants

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val secureApiPrefs: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            ENCRYPTED_API_PREF_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e(TAG, "Secure API-key storage could not be initialized", e)
        null
    }
    private val gson = Gson()

    init {
        migrateApiKeyToEncryptedStorage()
        val current = prefs.getString(KEY_MODEL, null)
        if (current == null || current !in GeminiConstants.SUPPORTED_MODELS) {
            prefs.edit().putString(KEY_MODEL, GeminiConstants.DEFAULT_MODEL).apply()
        }
    }

    companion object {
        private const val PREF_NAME = "jarvis_prefs"
        private const val ENCRYPTED_API_PREF_NAME = "jarvis_secure_api_prefs"
        private const val TAG = "AppPreferences"
        private const val KEY_API_KEY = "key_api_key"
        private const val KEY_COMM_GEMINI_API_KEY = "key_comm_gemini_api_key"
        private const val KEY_VOIP_TURN_URL = "key_voip_turn_url"
        private const val KEY_VOIP_TURN_USERNAME = "key_voip_turn_username"
        private const val KEY_VOIP_TURN_CREDENTIAL = "key_voip_turn_credential"
        private const val KEY_VOIP_SIGNALING_URL = "key_voip_signaling_url"
        private const val KEY_ELEVENLABS_API_KEY = "key_elevenlabs_api_key"

        /** On-device BYOK precedence: dedicated JARVIS VoIP key -> primary App Voice key -> empty (no server fallback). */
        fun resolveCommGeminiKey(dedicatedKey: String?, primaryVoiceKey: String?): Pair<String, String> {
            val dedicated = dedicatedKey?.trim().orEmpty()
            if (dedicated.isNotEmpty()) return dedicated to "dedicated"
            val primary = primaryVoiceKey?.trim().orEmpty()
            if (primary.isNotEmpty()) return primary to "voice_fallback"
            return "" to "none"
        }
        private const val KEY_CUMULATIVE_CHAT_TOKENS = "key_cumulative_chat_tokens"
        private const val KEY_CHAT_TOKENS_APPROXIMATE = "key_chat_tokens_approximate"
        private const val KEY_EMOJI_VIBRATION_ENABLED = "emoji_vibration_enabled"
        private const val KEY_MODEL = "key_model"
        private const val KEY_VOICE = "key_voice"
        private const val KEY_PERSONALITY = "key_personality"
        private const val KEY_USER_NAME = "key_user_name"
        private const val KEY_PROFILE_PHOTO_URI = "key_profile_photo_uri"
        private const val KEY_ACCOUNT_PROFILE_USER_ID = "key_account_profile_user_id"
        private const val KEY_ACCOUNT_DISPLAY_NAME = "key_account_display_name"
        private const val KEY_ACCOUNT_AVATAR_URL = "key_account_avatar_url"
        private const val KEY_PROFILE_NAME_OVERRIDE = "key_profile_name_override"
        private const val KEY_MIC_MUTED = "key_mic_muted"
        private const val KEY_AMBIENT_CONTEXT_ENABLED = "key_ambient_context_enabled"
        private const val KEY_CHAT_HISTORY = "key_chat_history"
        private const val KEY_FAVORITE_SONG = "key_favorite_song"
        private const val KEY_FAVORITE_APP = "key_favorite_app"
        private const val KEY_SONG_COUNTS = "key_song_counts"
        private const val KEY_USER_BIRTHDAY = "key_user_birthday"
        private const val KEY_USER_LOCATION = "key_user_location"
        private const val KEY_USER_AGE = "key_user_age"
        private const val KEY_DAILY_ROUTINE = "key_daily_routine"
        private const val KEY_OWNER_VOICE_ENABLED = "key_owner_voice_enabled"
        private const val KEY_OWNER_VOICE_PROFILE = "key_owner_voice_profile"
        private const val KEY_OWNER_VOICE_SAMPLES = "key_owner_voice_samples"
        private const val KEY_OWNER_VOICE_THRESHOLD = "key_owner_voice_threshold"
        private const val KEY_OWNER_VOICE_SAMPLE_COUNT = "key_owner_voice_sample_count"
        private const val KEY_OWNER_VOICE_ONLY_WAKE_AND_UNLOCK = "key_owner_voice_only_wake_and_unlock"
        private const val KEY_LANGUAGE = "key_language"
        private const val KEY_SILENT_EXECUTION_MODE = "key_silent_execution_mode"
        private const val KEY_TASK_OVERLAY_ENABLED = "key_task_overlay_enabled"
        private const val KEY_TASK_OVERLAY_AVATAR = "key_task_overlay_avatar"
        private const val KEY_TASK_OVERLAY_MODE = "key_task_overlay_mode"
        private const val KEY_TASK_OVERLAY_EDGE = "key_task_overlay_edge"
        private const val KEY_TASK_OVERLAY_FREE_POSITION = "key_task_overlay_free_position"
        private const val KEY_TASK_OVERLAY_X = "key_task_overlay_x"
        private const val KEY_TASK_OVERLAY_Y = "key_task_overlay_y"
        private const val KEY_CLEAN_UI_MIGRATED = "clean_ui_migrated_v1"
        private const val KEY_APP_THEME = "key_app_theme"
        private const val KEY_CUSTOM_THEME_COLOR = "key_custom_theme_color"
        private const val KEY_CUSTOM_THEME_COLOR_2 = "key_custom_theme_color_2"
        private const val KEY_ORB_ANIMATION = "key_orb_animation"
        private const val KEY_ORB_ELEPTICAL_MIGRATED = "key_orb_eleptical_default_v1"
        private const val KEY_ALPHA_ORB_DEFAULT_MIGRATED = "key_alpha_orb_default_v1"
        private const val KEY_ALPHA_ORB_INTRO_SHOWN = "key_alpha_orb_intro_shown_v1"
        private const val KEY_ORB_GREETING_SHOWN = "key_orb_greeting_shown_v1"
        private const val KEY_ORB_SPEED = "key_orb_speed"
        private const val KEY_ORB_GLOW = "key_orb_glow"
        private const val KEY_ORB_SCALE = "key_orb_scale"
        private const val KEY_ORB_HUE = "key_orb_hue"
        private const val KEY_SETTINGS_ICON_SHAPE = "key_settings_icon_shape"
        private const val KEY_UI_REFRESH_RATE = "key_ui_refresh_rate"
        private const val KEY_TOUCH_GLOW_ENABLED = "key_touch_glow_enabled"
        private const val KEY_WELCOME_INTRO_SHOWN = "key_welcome_intro_shown"
        private const val KEY_PRE_LOGIN_INTRO_SHOWN = "key_pre_login_intro_shown"
        private const val KEY_OPENING_ANIMATION_PENDING = "key_opening_animation_pending"
        private const val KEY_SETUP_TUTORIAL_COMPLETED = "key_setup_tutorial_completed"
        private const val KEY_SETUP_TUTORIAL_STEP = "key_setup_tutorial_step"
        /** The orb shown on the home screen until the user picks another one. */
        const val DEFAULT_ORB = "alpha_orb"
        const val ORB_GLOW_MIN = 0f
        const val ORB_GLOW_MAX = 2f
        const val ORB_SIZE_MIN = 0.6f
        const val ORB_SIZE_MAX = 1.4f
        private const val KEY_CUSTOM_ENDPOINT = "key_custom_endpoint"
    }

    var isOwnerVoiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_OWNER_VOICE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_OWNER_VOICE_ENABLED, value).apply()

    var ownerVoiceThreshold: Float
        get() {
            val stored = prefs.getFloat(KEY_OWNER_VOICE_THRESHOLD, 0.80f)
            // Auto-migrate older builds that saved overly strict 0.50f or 0.70f threshold
            return if (stored <= 0.70f) 0.80f else stored
        }
        set(value) = prefs.edit().putFloat(KEY_OWNER_VOICE_THRESHOLD, value).apply()

    var ownerVoiceOnlyWakeAndUnlock: Boolean
        get() = prefs.getBoolean(KEY_OWNER_VOICE_ONLY_WAKE_AND_UNLOCK, true)
        set(value) = prefs.edit().putBoolean(KEY_OWNER_VOICE_ONLY_WAKE_AND_UNLOCK, value).apply()

    var ownerVoiceSampleCount: Int
        get() = prefs.getInt(KEY_OWNER_VOICE_SAMPLE_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_OWNER_VOICE_SAMPLE_COUNT, value).apply()

    fun hasOwnerVoiceProfile(): Boolean {
        val str = prefs.getString(KEY_OWNER_VOICE_PROFILE, null)
        return !str.isNullOrBlank()
    }

    fun getOwnerVoiceProfile(): FloatArray? {
        val json = prefs.getString(KEY_OWNER_VOICE_PROFILE, null) ?: return null
        return try {
            val arr = org.json.JSONArray(json)
            FloatArray(arr.length()) { i -> arr.getDouble(i).toFloat() }
        } catch (e: Exception) {
            null
        }
    }

    fun getOwnerVoiceSamples(): List<FloatArray> {
        val json = prefs.getString(KEY_OWNER_VOICE_SAMPLES, null) ?: return emptyList()
        return try {
            val root = org.json.JSONArray(json)
            val list = mutableListOf<FloatArray>()
            for (i in 0 until root.length()) {
                val arr = root.getJSONArray(i)
                val vec = FloatArray(arr.length()) { j -> arr.getDouble(j).toFloat() }
                if (vec.isNotEmpty()) list.add(vec)
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun setOwnerVoiceProfile(centroid: FloatArray, samples: List<FloatArray>) {
        saveOwnerVoiceProfile(centroid, samples)
    }

    fun saveOwnerVoiceProfile(masterProfile: FloatArray, sampleVectors: List<FloatArray>) {
        val masterArr = org.json.JSONArray()
        for (v in masterProfile) {
            masterArr.put(v.toDouble())
        }

        val samplesArr = org.json.JSONArray()
        for (vec in sampleVectors) {
            val arr = org.json.JSONArray()
            for (v in vec) {
                arr.put(v.toDouble())
            }
            samplesArr.put(arr)
        }

        prefs.edit()
            .putString(KEY_OWNER_VOICE_PROFILE, masterArr.toString())
            .putString(KEY_OWNER_VOICE_SAMPLES, samplesArr.toString())
            .putInt(KEY_OWNER_VOICE_SAMPLE_COUNT, sampleVectors.size)
            .putBoolean(KEY_OWNER_VOICE_ENABLED, true)
            .apply()
    }

    fun saveOwnerVoiceProfile(profile: FloatArray, sampleCount: Int) {
        val arr = org.json.JSONArray()
        for (v in profile) {
            arr.put(v.toDouble())
        }
        prefs.edit()
            .putString(KEY_OWNER_VOICE_PROFILE, arr.toString())
            .putInt(KEY_OWNER_VOICE_SAMPLE_COUNT, sampleCount)
            .putBoolean(KEY_OWNER_VOICE_ENABLED, true)
            .apply()
    }

    fun clearOwnerVoiceProfile() {
        prefs.edit()
            .remove(KEY_OWNER_VOICE_PROFILE)
            .remove(KEY_OWNER_VOICE_SAMPLES)
            .remove(KEY_OWNER_VOICE_SAMPLE_COUNT)
            .putBoolean(KEY_OWNER_VOICE_ENABLED, false)
            .apply()
    }

    var apiKey: String
        get() = secureApiPrefs?.getString(KEY_API_KEY, "")?.trim() ?: ""
        set(value) {
            val secure = checkNotNull(secureApiPrefs) { "Secure API-key storage is unavailable on this device." }
            val clean = value.trim()
            val saved = if (clean.isEmpty()) secure.edit().remove(KEY_API_KEY).commit()
            else secure.edit().putString(KEY_API_KEY, clean).commit()
            check(saved) { "Could not save API key to encrypted storage." }
        }

    var elevenLabsApiKey: String
        get() = secureApiPrefs?.getString(KEY_ELEVENLABS_API_KEY, "")?.trim() ?: ""
        set(value) {
            val secure = checkNotNull(secureApiPrefs) { "Secure API-key storage is unavailable on this device." }
            val clean = value.trim()
            val saved = if (clean.isEmpty()) secure.edit().remove(KEY_ELEVENLABS_API_KEY).commit()
            else secure.edit().putString(KEY_ELEVENLABS_API_KEY, clean).commit()
            check(saved) { "Could not save ElevenLabs API key to encrypted storage." }
        }

    var commGeminiApiKey: String
        get() = secureApiPrefs?.getString(KEY_COMM_GEMINI_API_KEY, "")?.trim() ?: ""
        set(value) {
            val secure = checkNotNull(secureApiPrefs) { "Secure API-key storage is unavailable on this device." }
            val clean = value.trim()
            val saved = if (clean.isEmpty()) secure.edit().remove(KEY_COMM_GEMINI_API_KEY).commit()
            else secure.edit().putString(KEY_COMM_GEMINI_API_KEY, clean).commit()
            check(saved) { "Could not save Communication & Live Gemini API key to encrypted storage." }
        }

    /** Returns dedicated JARVIS VoIP Gemini key if set, otherwise falls back to primary App Voice key (zero server fallback). */
    fun effectiveCommGeminiApiKey(): String = resolveCommGeminiKey(commGeminiApiKey, apiKey).first

    /** Alias for [effectiveCommGeminiApiKey] reflecting that the dedicated key belongs to JARVIS VoIP. */
    fun effectiveVoipGeminiApiKey(): String = effectiveCommGeminiApiKey()

    /** Returns `"dedicated"`, `"voice_fallback"`, or `"none"` without revealing any key value. */
    fun commGeminiKeySource(): String = resolveCommGeminiKey(commGeminiApiKey, apiKey).second

    /** Alias for [commGeminiKeySource] reflecting that the dedicated key belongs to JARVIS VoIP. */
    fun voipGeminiKeySource(): String = commGeminiKeySource()

    var voipTurnUrl: String
        get() = secureApiPrefs?.getString(KEY_VOIP_TURN_URL, "")?.trim() ?: ""
        set(value) = saveSecureString(KEY_VOIP_TURN_URL, value, "Could not save TURN server URL.")

    var voipTurnUsername: String
        get() = secureApiPrefs?.getString(KEY_VOIP_TURN_USERNAME, "")?.trim() ?: ""
        set(value) = saveSecureString(KEY_VOIP_TURN_USERNAME, value, "Could not save TURN username.")

    var voipTurnCredential: String
        get() = secureApiPrefs?.getString(KEY_VOIP_TURN_CREDENTIAL, "")?.trim() ?: ""
        set(value) = saveSecureString(KEY_VOIP_TURN_CREDENTIAL, value, "Could not save TURN password.")

    var voipSignalingUrl: String
        get() = secureApiPrefs?.getString(KEY_VOIP_SIGNALING_URL, "")?.trim() ?: ""
        set(value) = saveSecureString(KEY_VOIP_SIGNALING_URL, value, "Could not save VoIP signaling URL.")

    private fun saveSecureString(key: String, value: String, errorMsg: String) {
        val secure = checkNotNull(secureApiPrefs) { "Secure storage is unavailable on this device." }
        val clean = value.trim()
        val saved = if (clean.isEmpty()) secure.edit().remove(key).commit()
        else secure.edit().putString(key, clean).commit()
        check(saved) { errorMsg }
    }

    val canStoreApiKeySecurely: Boolean get() = secureApiPrefs != null

    private fun migrateApiKeyToEncryptedStorage() {
        val legacyKey = prefs.getString(KEY_API_KEY, null)?.trim().orEmpty()
        if (legacyKey.isEmpty()) return
        val secure = secureApiPrefs ?: run {
            // D32: never destroy the user's legacy key when encrypted storage is temporarily unavailable.
            Log.w(TAG, "Encrypted storage unavailable; keeping legacy API key untouched until retry.")
            return
        }
        try {
            val existing = secure.getString(KEY_API_KEY, null)
            if (existing.isNullOrEmpty()) {
                check(secure.edit().putString(KEY_API_KEY, legacyKey).commit())
            }
            if (!secure.getString(KEY_API_KEY, null).isNullOrEmpty()) prefs.edit().remove(KEY_API_KEY).commit()
        } catch (e: Exception) {
            Log.e(TAG, "Legacy API-key migration to encrypted storage failed", e)
        }
    }

    var aiModel: String
        get() {
            val stored = prefs.getString(KEY_MODEL, GeminiConstants.DEFAULT_MODEL) ?: GeminiConstants.DEFAULT_MODEL
            if (stored !in GeminiConstants.SUPPORTED_MODELS) {
                prefs.edit().putString(KEY_MODEL, GeminiConstants.DEFAULT_MODEL).apply()
                return GeminiConstants.DEFAULT_MODEL
            }
            return stored
        }
        set(value) {
            val toSave = if (value in GeminiConstants.SUPPORTED_MODELS) value else GeminiConstants.DEFAULT_MODEL
            prefs.edit().putString(KEY_MODEL, toSave).apply()
        }

    var language: String
        get() {
            val stored = prefs.getString(KEY_LANGUAGE, GeminiConstants.DEFAULT_LANGUAGE) ?: GeminiConstants.DEFAULT_LANGUAGE
            return if (stored.contains("Auto", ignoreCase = true)) "Auto" else stored
        }
        set(value) {
            val clean = if (value.contains("Auto", ignoreCase = true)) "Auto" else value.trim()
            prefs.edit().putString(KEY_LANGUAGE, clean).apply()
        }

    var voice: String
        get() = prefs.getString(KEY_VOICE, GeminiConstants.DEFAULT_VOICE) ?: GeminiConstants.DEFAULT_VOICE
        set(value) = prefs.edit().putString(KEY_VOICE, value).apply()

    var personality: String
        get() = prefs.getString(KEY_PERSONALITY, GeminiConstants.PERSONALITY_ASSISTANT) ?: GeminiConstants.PERSONALITY_ASSISTANT
        set(value) = prefs.edit().putString(KEY_PERSONALITY, value).apply()

    var userName: String
        get() {
            val name = prefs.getString(KEY_USER_NAME, "") ?: ""
            return if (name.isBlank() || name == "Salaam") "♪Sukant♪Codes♪" else name
        }
        set(value) {
            prefs.edit().putString(KEY_USER_NAME, value.trim()).commit()
        }

    var profilePhotoUri: String
        get() = prefs.getString(KEY_PROFILE_PHOTO_URI, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PROFILE_PHOTO_URI, value).apply()

    /** Account-supplied identity claims are kept separate from manually chosen profile details. */
    val accountDisplayName: String
        get() = prefs.getString(KEY_ACCOUNT_DISPLAY_NAME, "").orEmpty()

    val accountAvatarUrl: String
        get() = prefs.getString(KEY_ACCOUNT_AVATAR_URL, "").orEmpty()

    var profileNameOverride: String
        get() = prefs.getString(KEY_PROFILE_NAME_OVERRIDE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PROFILE_NAME_OVERRIDE, value.trim()).apply()

    fun syncAccountProfile(userId: String, displayName: String, avatarUrl: String) {
        val previousUserId = prefs.getString(KEY_ACCOUNT_PROFILE_USER_ID, "").orEmpty()
        val sameAccount = previousUserId == userId
        prefs.edit()
            .putString(KEY_ACCOUNT_PROFILE_USER_ID, userId)
            .putString(KEY_ACCOUNT_DISPLAY_NAME, displayName.trim().ifBlank {
                if (sameAccount) accountDisplayName else ""
            })
            .putString(KEY_ACCOUNT_AVATAR_URL, avatarUrl.trim().ifBlank {
                if (sameAccount) accountAvatarUrl else ""
            })
            .apply()
        if (!sameAccount) profileNameOverride = ""
    }

    fun clearAccountProfile() {
        prefs.edit()
            .remove(KEY_ACCOUNT_PROFILE_USER_ID)
            .remove(KEY_ACCOUNT_DISPLAY_NAME)
            .remove(KEY_ACCOUNT_AVATAR_URL)
            .apply()
    }

    var appTheme: String
        get() {
            // One-time move to the Clean look (Gemini / ChatGPT / Claude style). Deliberate custom, red and crystal
            // choices are left alone; fresh installs start clean too.
            if (!prefs.getBoolean(KEY_CLEAN_UI_MIGRATED, false)) {
                val old = prefs.getString(KEY_APP_THEME, null)
                val edit = prefs.edit().putBoolean(KEY_CLEAN_UI_MIGRATED, true)
                if (old == null || old == "sunset" || old == "light" || old == "dark" || old == "pearl_white") edit.putString(KEY_APP_THEME, "clean_dark")
                edit.apply()
            }
            val stored = prefs.getString(KEY_APP_THEME, "clean_dark") ?: "clean_dark"
            return when (stored) {
                "clean_dark" -> "clean_dark"
                "clean_light" -> "clean_light"
                "venom" -> "venom"
                "light", "pearl_white" -> "light"
                "dark", "midnight_onyx", "cyberpunk_neon", "emerald_obsidian" -> "dark"
                "red" -> "red"
                "ultron" -> "ultron"
                "vision", "edith", "ares", "friday", "k2", "hal", "venom_ai" -> stored
                "sunset", "rose_gold" -> "sunset"
                "crystal", "crystal_mirror" -> "crystal"
                "custom" -> "custom"
                else -> "clean_dark"
            }
        }
        set(value) = prefs.edit().putString(KEY_APP_THEME, value).apply()

    /**
     * Transparent (Crystal Mirror) theme: the picture behind the glass. An id from CrystalBackdrop.OPTIONS (the 4K "Daydream"
     * scenes) or "system" for the phone's own wallpaper.
     */
    var crystalBackground: String
        get() = prefs.getString("crystal_background", "dd_crystal_prism") ?: "dd_crystal_prism"
        set(value) { prefs.edit().putString("crystal_background", value).apply() }

    /** Transparent theme: soften the background picture. */
    var crystalBlurEnabled: Boolean
        get() = prefs.getBoolean("crystal_blur_enabled", false)
        set(value) { prefs.edit().putBoolean("crystal_blur_enabled", value).apply() }

    /** Transparent theme: how strong the blur is, 0..100. */
    var crystalBlurStrength: Int
        get() = prefs.getInt("crystal_blur_strength", 55).coerceIn(0, 100)
        set(value) { prefs.edit().putInt("crystal_blur_strength", value.coerceIn(0, 100)).apply() }

    /** Transparent theme: how much the background is darkened for readability, 0..70 percent. */
    var crystalDim: Int
        get() = prefs.getInt("crystal_dim", 28).coerceIn(0, 70)
        set(value) { prefs.edit().putInt("crystal_dim", value.coerceIn(0, 70)).apply() }

    var customThemeColor: String
        get() = prefs.getString(KEY_CUSTOM_THEME_COLOR, "#FFFFFF") ?: "#FFFFFF"
        set(value) = prefs.edit().putString(KEY_CUSTOM_THEME_COLOR, value.trim()).apply()

    /** Manual Ultron orb colours (#RRGGBB). Empty = follow the app theme. */
    var ultronOrbColor1: String
        get() = prefs.getString("ultron_orb_color_1", "") ?: ""
        set(value) = prefs.edit().putString("ultron_orb_color_1", value.trim()).apply()

    var ultronOrbColor2: String
        get() = prefs.getString("ultron_orb_color_2", "") ?: ""
        set(value) = prefs.edit().putString("ultron_orb_color_2", value.trim()).apply()

    /** Second colour of a two-colour blend; empty for a plain single-colour theme. */
    var customThemeColor2: String
        get() = prefs.getString(KEY_CUSTOM_THEME_COLOR_2, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CUSTOM_THEME_COLOR_2, value.trim()).apply()

    /** Changes whenever either custom colour changes, so screens know when to repaint. */
    val customThemeSignature: String get() = customThemeColor + "|" + customThemeColor2

    var liquidGlassStrength: Int
        get() = prefs.getInt("liquid_glass_strength", 60).coerceIn(0, 100)
        set(value) = prefs.edit().putInt("liquid_glass_strength", value.coerceIn(0, 100)).apply()

    /**
     * Master switch for the liquid glass look of the whole app (on by default). Turning it off brings back the original simple
     * design everywhere except the bottom dock bar, which always keeps its glass. The app restarts when this changes.
     */
    var liquidGlassEnabled: Boolean
        get() = prefs.getBoolean("liquid_glass_enabled", true)
        set(value) { prefs.edit().putBoolean("liquid_glass_enabled", value).commit() }

    /** The font used across the whole app: "inter" (default), "space", "sora", "newsreader" or "jetbrains". */
    var appFont: String
        get() = prefs.getString("app_font", "inter") ?: "inter"
        set(value) { prefs.edit().putString("app_font", value).apply() }

    /** Headings, labels, values and captions each get their own colour everywhere in the app (default on). */
    var coloredText: Boolean
        get() = prefs.getBoolean("colored_text", true)
        set(value) { prefs.edit().putBoolean("colored_text", value).apply() }

    /**
     * The animated scene behind every Settings screen: "auto" (see-through on the Transparent theme, Aurora otherwise),
     * "aurora", "nebula", "waves", "constellation", "prism", "silk", "mesh", "bokeh", "ripples", "fireflies", "dusk",
     * "arc_reactor", "neural_pulse", "quantum_orbit", "cyber_matrix", "solar_corona", "holo_helix" or "seethrough".
     */
    var settingsScene: String
        get() = prefs.getString("settings_scene", "auto") ?: "auto"
        set(value) { prefs.edit().putString("settings_scene", value).apply() }

    /** Liquid ripple on every touch plus the jelly squish of pressed buttons. */
    var liquidTouchEnabled: Boolean
        get() = prefs.getBoolean("liquid_touch_enabled", true)
        set(value) = prefs.edit().putBoolean("liquid_touch_enabled", value).apply()

    /** 3D glass-bubble shading on buttons and glass cards. */
    var bubble3dEnabled: Boolean
        get() = prefs.getBoolean("bubble_3d_enabled", true)
        set(value) = prefs.edit().putBoolean("bubble_3d_enabled", value).apply()

    var orbAnimation: String
        get() {
            val valid = listOf("default", "alpha_orb", "eleptical_orb", "aurora_orb", "iron_man_head", "full_human", "quantum_core", "siri_glow", "crystal_orb", "ultron_orb")
            val stored = prefs.getString(KEY_ORB_ANIMATION, DEFAULT_ORB) ?: DEFAULT_ORB
            if (!prefs.getBoolean(KEY_ORB_ELEPTICAL_MIGRATED, false)) {
                prefs.edit().apply {
                    if (stored == "default") putString(KEY_ORB_ANIMATION, DEFAULT_ORB)
                    putBoolean(KEY_ORB_ELEPTICAL_MIGRATED, true)
                }.commit()
                if (stored == "default") return DEFAULT_ORB
            }
            // Promote the former default once, while preserving users who selected a different orb.
            if (!prefs.getBoolean(KEY_ALPHA_ORB_DEFAULT_MIGRATED, false)) {
                val promote = stored == "default" || stored == "eleptical_orb"
                prefs.edit().apply {
                    if (promote) putString(KEY_ORB_ANIMATION, DEFAULT_ORB)
                    putBoolean(KEY_ALPHA_ORB_DEFAULT_MIGRATED, true)
                }.commit()
                if (promote) return DEFAULT_ORB
            }
            return if (stored in valid) stored else DEFAULT_ORB
        }
        set(value) { prefs.edit().putString(KEY_ORB_ANIMATION, value).apply() }

    var orbSpeed: Float
        get() = prefs.getFloat(KEY_ORB_SPEED, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_ORB_SPEED, value).apply()

    var orbGlow: Float
        get() = prefs.getFloat(KEY_ORB_GLOW, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_ORB_GLOW, value).apply()

    var orbScale: Float
        get() = prefs.getFloat(KEY_ORB_SCALE, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_ORB_SCALE, value).apply()

    var orbHue: Float
        get() = prefs.getFloat(KEY_ORB_HUE, -1f)
        set(value) = prefs.edit().putFloat(KEY_ORB_HUE, value).apply()

    /** Glow strength of one orb style, 0.0 (off) to 2.0 (intense). Each orb remembers its own value. */
    fun getOrbGlow(style: String): Float =
        prefs.getFloat(KEY_ORB_GLOW + "_" + style, 1.0f).coerceIn(ORB_GLOW_MIN, ORB_GLOW_MAX)

    fun setOrbGlow(style: String, value: Float) {
        prefs.edit().putFloat(KEY_ORB_GLOW + "_" + style, value.coerceIn(ORB_GLOW_MIN, ORB_GLOW_MAX)).apply()
    }

    /** Size of one orb style as a multiplier, 0.6 (small) to 1.4 (large). Each orb remembers its own value. */
    fun getOrbSize(style: String): Float =
        prefs.getFloat(KEY_ORB_SCALE + "_" + style, 1.0f).coerceIn(ORB_SIZE_MIN, ORB_SIZE_MAX)

    fun setOrbSize(style: String, value: Float) {
        prefs.edit().putFloat(KEY_ORB_SCALE + "_" + style, value.coerceIn(ORB_SIZE_MIN, ORB_SIZE_MAX)).apply()
    }

    /**
     * Shape of the tile behind each Settings icon: 0 = plain (no tile, the original look), 1 = rectangular,
     * 2 = pillowy (soft squircle), 3 = circular.
     */
    var settingsIconShape: Int
        get() = prefs.getInt(KEY_SETTINGS_ICON_SHAPE, 0).coerceIn(0, 3)
        set(value) = prefs.edit().putInt(KEY_SETTINGS_ICON_SHAPE, value.coerceIn(0, 3)).apply()

    /** Preferred window refresh rate in Hz, or "system" to let Android/ColorOS decide. */
    /** Origin-inspired touch halo; enabled by default because the user requested the visual effect. */
    var touchGlowEnabled: Boolean
        get() = prefs.getBoolean(KEY_TOUCH_GLOW_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TOUCH_GLOW_ENABLED, value).apply()

    /** The Alpha ORB's cinematic welcome sequence has played once. */
    var alphaOrbIntroShown: Boolean
        get() = prefs.getBoolean(KEY_ALPHA_ORB_INTRO_SHOWN, false)
        set(value) = prefs.edit().putBoolean(KEY_ALPHA_ORB_INTRO_SHOWN, value).apply()

    /** The orb's "WELCOME TO J.A.R.V.I.S BY SUKANT" particle greeting has played once. */
    var orbGreetingShown: Boolean
        get() = prefs.getBoolean(KEY_ORB_GREETING_SHOWN, false)
        set(value) = prefs.edit().putBoolean(KEY_ORB_GREETING_SHOWN, value).apply()

    /** The cinematic welcome sequence is shown once after the first successful app entry. */
    var hasSeenWelcomeIntro: Boolean
        get() = prefs.getBoolean(KEY_WELCOME_INTRO_SHOWN, false)
        set(value) = prefs.edit().putBoolean(KEY_WELCOME_INTRO_SHOWN, value).apply()

    /** A fresh app process or removal from Recents requests the logo-only opening animation. */
    var openingAnimationPending: Boolean
        get() = prefs.getBoolean(KEY_OPENING_ANIMATION_PENDING, true)
        set(value) = prefs.edit().putBoolean(KEY_OPENING_ANIMATION_PENDING, value).apply()

    /** Tracks the revised pre-login cinematic so existing installs see the new sequence once. */
    var hasSeenPreLoginIntro: Boolean
        get() = prefs.getBoolean(KEY_PRE_LOGIN_INTRO_SHOWN, false)
        set(value) = prefs.edit().putBoolean(KEY_PRE_LOGIN_INTRO_SHOWN, value).apply()

    var uiRefreshRate: String
        get() {
            val stored = prefs.getString(KEY_UI_REFRESH_RATE, "system") ?: "system"
            if (stored == "system") return stored
            return stored.toIntOrNull()?.takeIf { it in 60..144 }?.toString() ?: "system"
        }
        set(value) {
            val normalized = if (value == "system") "system"
                else value.toIntOrNull()?.takeIf { it in 60..144 }?.toString() ?: "system"
            prefs.edit().putString(KEY_UI_REFRESH_RATE, normalized).apply()
        }

    var customEndpoint: String
        get() = prefs.getString(KEY_CUSTOM_ENDPOINT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CUSTOM_ENDPOINT, value.trim()).apply()

    var userBirthday: String
        get() = prefs.getString(KEY_USER_BIRTHDAY, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_BIRTHDAY, value.trim()).commit()
        }

    var userLocation: String
        get() = prefs.getString(KEY_USER_LOCATION, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_LOCATION, value.trim()).commit()
        }

    var userAge: String
        get() = prefs.getString(KEY_USER_AGE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_AGE, value.trim()).commit()
        }

    var dailyRoutine: String
        get() = prefs.getString(KEY_DAILY_ROUTINE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_DAILY_ROUTINE, value.trim()).commit()
        }

    var favoriteSong: String
        get() = prefs.getString(KEY_FAVORITE_SONG, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_FAVORITE_SONG, value.trim()).commit()
        }

    var favoriteApp: String
        get() = prefs.getString(KEY_FAVORITE_APP, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_FAVORITE_APP, value.trim()).commit()
        }

    /** Explicit opt-in for local-only ambient speech context while Jarvis is in standby. */
    var isAmbientContextEnabled: Boolean
        get() = prefs.getBoolean(KEY_AMBIENT_CONTEXT_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_AMBIENT_CONTEXT_ENABLED, value).apply()

    var isMicMuted: Boolean
        get() = prefs.getBoolean(KEY_MIC_MUTED, false)
        set(value) = prefs.edit().putBoolean(KEY_MIC_MUTED, value).apply()

    /** Lets Gemini voice sessions use the workspace tools (files, web, website preview, GitHub...). */
    var voiceWorkspaceTools: Boolean
        get() = prefs.getBoolean("voice_workspace_tools", true)
        set(value) = prefs.edit().putBoolean("voice_workspace_tools", value).apply()

    var isSilentExecutionMode: Boolean
        get() = prefs.getBoolean(KEY_SILENT_EXECUTION_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_SILENT_EXECUTION_MODE, value).apply()

    var selfAwareMode: Boolean
        get() = prefs.getBoolean("key_self_aware_mode", true)
        set(value) = prefs.edit().putBoolean("key_self_aware_mode", value).apply()

    var isTaskOverlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_TASK_OVERLAY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TASK_OVERLAY_ENABLED, value).apply()

    var taskOverlayAvatar: String
        get() = prefs.getString(KEY_TASK_OVERLAY_AVATAR, "ghost") ?: "ghost"
        set(value) {
            val available = listOf("alien", "blob", "cat", "circle", "cloud", "droid", "drop", "flower", "ghost", "hexagon", "mech", "pebble", "pill", "puddle", "square", "star", "triangle")
            prefs.edit().putString(KEY_TASK_OVERLAY_AVATAR, value.takeIf { it in available } ?: "ghost").apply()
        }

    /** always keeps the avatar visible while the service is alive; working limits it to active tasks. */
    var taskOverlayMode: String
        get() = prefs.getString(KEY_TASK_OVERLAY_MODE, "always") ?: "always"
        set(value) = prefs.edit().putString(KEY_TASK_OVERLAY_MODE, if (value == "working") "working" else "always").apply()

    /** Preferred dock edge. Dragging the overlay updates this to the closest edge. */
    var taskOverlayEdge: String
        get() = prefs.getString(KEY_TASK_OVERLAY_EDGE, "right") ?: "right"
        set(value) = prefs.edit().putString(KEY_TASK_OVERLAY_EDGE, value.takeIf { it in setOf("left", "right", "top", "bottom") } ?: "right").apply()

    var taskOverlayFreePosition: Boolean
        get() = prefs.getBoolean(KEY_TASK_OVERLAY_FREE_POSITION, false)
        set(value) = prefs.edit().putBoolean(KEY_TASK_OVERLAY_FREE_POSITION, value).apply()

    var taskOverlayX: Int
        get() = prefs.getInt(KEY_TASK_OVERLAY_X, -1)
        set(value) = prefs.edit().putInt(KEY_TASK_OVERLAY_X, value.coerceAtLeast(0)).apply()

    var taskOverlayY: Int
        get() = prefs.getInt(KEY_TASK_OVERLAY_Y, -1)
        set(value) = prefs.edit().putInt(KEY_TASK_OVERLAY_Y, value.coerceAtLeast(0)).apply()

    fun getSongPlayCounts(): MutableMap<String, Int> {
        val json = prefs.getString(KEY_SONG_COUNTS, null) ?: return mutableMapOf()
        return try {
            val type = TypeToken.getParameterized(MutableMap::class.java, String::class.java, Int::class.javaObjectType).type
            gson.fromJson(json, type) ?: mutableMapOf()
        } catch (e: Exception) {
            mutableMapOf()
        }
    }

    fun recordSongPlay(rawSong: String): String {
        val cleanSong = rawSong.trim()
        if (cleanSong.isBlank()) return favoriteSong

        val counts = getSongPlayCounts()
        val currentCount = counts.getOrDefault(cleanSong.lowercase(), 0) + 1
        counts[cleanSong.lowercase()] = currentCount

        // Update stored JSON
        prefs.edit().putString(KEY_SONG_COUNTS, gson.toJson(counts)).apply()

        // Auto-promote to favorite song if played at least 2 times, or if favoriteSong is empty
        val currentFav = favoriteSong
        if (currentFav.isBlank() || currentCount >= 2) {
            // Find most played song
            val topSong = counts.maxByOrNull { it.value }?.key
            if (!topSong.isNullOrBlank()) {
                favoriteSong = cleanSong
            }
        }
        return favoriteSong
    }

    fun loadChatHistory(): List<ChatTurn> {
        val json = prefs.getString(KEY_CHAT_HISTORY, null) ?: return emptyList()
        return try {
            val type = TypeToken.getParameterized(List::class.java, ChatTurn::class.java).type
            gson.fromJson(json, type) ?: emptyList()
        } catch (e: Exception) {
            // D30: preserve corrupt history aside so user data is never silently overwritten.
            runCatching {
                prefs.edit().putString("${KEY_CHAT_HISTORY}_corrupt_${System.currentTimeMillis()}", json).commit()
            }
            Log.e(TAG, "Chat history JSON corrupt; backed up copy before returning empty.", e)
            emptyList()
        }
    }

    fun saveChatHistory(history: List<ChatTurn>) {
        val json = gson.toJson(history)
        // D31: commit synchronously so process kill right after save/delete never reverses history state.
        prefs.edit().putString(KEY_CHAT_HISTORY, json).commit()
    }

    fun clearChatHistory() {
        prefs.edit().remove(KEY_CHAT_HISTORY).commit()
        resetChatTokens()
    }

    var cumulativeChatTokens: Int
        get() = prefs.getInt(KEY_CUMULATIVE_CHAT_TOKENS, 0)
        set(value) = prefs.edit().putInt(KEY_CUMULATIVE_CHAT_TOKENS, value.coerceAtLeast(0)).apply()

    fun addChatTokens(tokens: Int) {
        if (tokens > 0) {
            cumulativeChatTokens = (cumulativeChatTokens + tokens)
        }
    }

    /** True when part of [cumulativeChatTokens] is an estimate because a provider reported no usage. */
    var chatTokensApproximate: Boolean
        get() = prefs.getBoolean(KEY_CHAT_TOKENS_APPROXIMATE, false)
        set(value) = prefs.edit().putBoolean(KEY_CHAT_TOKENS_APPROXIMATE, value).apply()

    /** Owner setting (#64A): light Muse-style vibration on special emoji reactions (default ON). */
    var emojiVibrationEnabled: Boolean
        get() = prefs.getBoolean(KEY_EMOJI_VIBRATION_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_EMOJI_VIBRATION_ENABLED, value).commit() }

    fun resetChatTokens() {
        prefs.edit().putInt(KEY_CUMULATIVE_CHAT_TOKENS, 0).putBoolean(KEY_CHAT_TOKENS_APPROXIMATE, false).apply()
    }

    var hasCompletedSetupTutorial: Boolean
        get() = prefs.getBoolean(KEY_SETUP_TUTORIAL_COMPLETED, false)
        set(value) { prefs.edit().putBoolean(KEY_SETUP_TUTORIAL_COMPLETED, value).apply() }

    var setupTutorialStep: Int
        get() = prefs.getInt(KEY_SETUP_TUTORIAL_STEP, 0).coerceIn(0, 7)
        set(value) { prefs.edit().putInt(KEY_SETUP_TUTORIAL_STEP, value.coerceIn(0, 7)).apply() }

}
