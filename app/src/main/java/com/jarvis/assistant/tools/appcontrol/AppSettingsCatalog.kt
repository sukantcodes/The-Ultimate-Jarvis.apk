package com.jarvis.assistant.tools.appcontrol

import android.content.Context
import com.jarvis.assistant.notifications.MessageAlertSettings
import com.jarvis.assistant.power.AlertSettings
import com.jarvis.assistant.voice.VoiceGender
import com.jarvis.assistant.voice.VoiceGenderStore
import com.jarvis.assistant.audio.AutoSleepSettings
import com.jarvis.assistant.audio.NoiseCancelSettings
import com.jarvis.assistant.audio.NoiseLevel
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.security.AiEngineStore
import com.jarvis.assistant.security.VoiceModeStore
import com.jarvis.assistant.tools.PermissionPreferences
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.ui.glass.CrystalBackdrop
import com.jarvis.assistant.updates.OtaSettings
import com.jarvis.assistant.util.AppFont
import com.jarvis.assistant.util.ThemeManager
import java.util.Locale
import com.jarvis.assistant.activitylog.ActivityLogSettings

/**
 * Every setting Jarvis may read and change via ChatBox or Voice, wired directly to [AppPreferences]
 * and the app's specialized settings stores so voice control operates with zero taps required.
 */
object AppSettingsCatalog {
    private val HEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

    val ORB_STYLES = listOf(
        "default", "alpha_orb", "eleptical_orb", "aurora_orb", "iron_man_head",
        "full_human", "quantum_core", "siri_glow", "crystal_orb", "ultron_orb"
    )
    val OVERLAY_AVATARS = listOf(
        "alien", "blob", "cat", "circle", "cloud", "droid", "drop", "flower",
        "ghost", "hexagon", "mech", "pebble", "pill", "puddle", "square", "star", "triangle"
    )
    val APP_FONTS = listOf("inter", "space", "sora", "newsreader", "jetbrains")
    val SETTINGS_SCENES = listOf(
        "auto", "aurora", "nebula", "waves", "constellation", "prism", "silk",
        "mesh", "bokeh", "ripples", "fireflies", "dusk", "arc_reactor",
        "neural_pulse", "quantum_orbit", "cyber_matrix", "solar_corona", "holo_helix", "seethrough"
    )

    fun build(p: AppPreferences): List<SettingDef> {
        fun bool(id: String, section: String, label: String, desc: String, get: () -> Boolean, set: (Boolean) -> Unit) =
            SettingDef(id, section, label, SettingType.BOOLEAN, desc, read = { get().toString() }, write = { set(it.toBoolean()) })

        fun text(id: String, section: String, label: String, desc: String, get: () -> String, set: (String) -> Unit, validator: ((String) -> String?)? = null) =
            SettingDef(id, section, label, SettingType.TEXT, desc, validator = validator, read = get, write = set)

        fun choice(id: String, section: String, label: String, desc: String, options: List<String>, get: () -> String, set: (String) -> Unit) =
            SettingDef(id, section, label, SettingType.CHOICE, desc, choices = options, read = get, write = set)

        fun float(id: String, section: String, label: String, desc: String, min: Double, max: Double, get: () -> Float, set: (Float) -> Unit) =
            SettingDef(id, section, label, SettingType.FLOAT, desc, min = min, max = max, read = { get().toString() }, write = { set(it.toFloat()) })

        fun int(id: String, section: String, label: String, desc: String, min: Double, max: Double, get: () -> Int, set: (Int) -> Unit) =
            SettingDef(id, section, label, SettingType.INT, desc, min = min, max = max, read = { get().toString() }, write = { set(it.toInt()) })

        val crystalScenes = listOf(CrystalBackdrop.SYSTEM) + CrystalBackdrop.OPTIONS.map { it.id }

        return listOf(
            // ---- Assistant ----
            text("user_name", "Assistant", "Your name", "What Jarvis calls you.", { p.userName }, { p.userName = it }),
            text("language", "Assistant", "Language", "Speech language, or Auto.", { p.language }, { p.language = it }),
            text(
                "voice",
                "Assistant",
                "Voice",
                "The Gemini voice Jarvis speaks with (any of the 30 VoiceCatalog voices).",
                {
                    runCatching {
                        val app = com.jarvis.assistant.JarvisApp.instance
                        com.jarvis.assistant.identity.AIVoiceManager.resolveGeminiVoiceName(
                            app,
                            com.jarvis.assistant.identity.AIIdentityManager.currentId(app)
                        )
                    }.getOrDefault(p.voice)
                },
                { raw ->
                    val canonical = com.jarvis.assistant.identity.AIVoiceManager.findCatalogVoiceName(raw) ?: raw.trim()
                    p.voice = canonical
                    runCatching {
                        com.jarvis.assistant.background.JarvisConversationService.switchVoiceLive(
                            com.jarvis.assistant.JarvisApp.instance,
                            canonical
                        )
                    }
                },
                validator = { candidate ->
                    if (com.jarvis.assistant.identity.AIVoiceManager.findCatalogVoiceName(candidate) != null) null
                    else "Unknown voice '$candidate'. Use a valid VoiceCatalog voice (e.g. Charon, Puck, Aoede, Kore, Sulafat)."
                }
            ),
            text("personality", "Assistant", "Personality", "Personality style.", { p.personality }, { p.personality = it }),
            text("ai_model", "Assistant", "Gemini model", "The built-in Gemini model. The app keeps only models it supports.", { p.aiModel }, { p.aiModel = it }),
            bool("mic_muted", "Assistant", "Microphone muted", "Mutes Jarvis's microphone.", { p.isMicMuted }, { muted ->
                p.isMicMuted = muted
                runCatching { com.jarvis.assistant.background.JarvisConversationService.setMicMuted(muted) }
            }),
            bool("ambient_context", "Assistant", "Ambient conversation context", "Lets Jarvis use recent surroundings as context.", { p.isAmbientContextEnabled }, { p.isAmbientContextEnabled = it }),
            bool("silent_execution", "Assistant", "Silent execution", "Runs tasks without speaking each step.", { p.isSilentExecutionMode }, { p.isSilentExecutionMode = it }),
            bool("voice_workspace_tools", "Assistant", "Workspace tools in voice", "Lets voice sessions use files, web, previews and GitHub tools.", { p.voiceWorkspaceTools }, { p.voiceWorkspaceTools = it }),
            bool("self_aware_mode", "Assistant", "Self-aware mode", "Jarvis may use knowledge of its own app and settings.", { p.selfAwareMode }, { p.selfAwareMode = it }),

            // ---- Voice security ----
            bool("owner_voice_enabled", "Voice security", "Owner voice check", "Only the enrolled voice can wake and unlock.", { p.isOwnerVoiceEnabled }, { p.isOwnerVoiceEnabled = it }),
            bool("owner_voice_only_wake_and_unlock", "Voice security", "Owner voice only for wake and unlock", "Limits the voice check to wake-up and unlock.", { p.ownerVoiceOnlyWakeAndUnlock }, { p.ownerVoiceOnlyWakeAndUnlock = it }),
            float("owner_voice_threshold", "Voice security", "Owner voice strictness", "Higher is stricter. Values at or below 0.70 are reset to 0.80 by the app.", 0.71, 0.99, { p.ownerVoiceThreshold }, { p.ownerVoiceThreshold = it }),

            // ---- Appearance ----
            choice("app_theme", "Appearance", "Theme", "The app theme.", listOf("clean_dark", "clean_light", "venom", "light", "dark", "red", "sunset", "crystal", "custom"), { p.appTheme }, {
                p.appTheme = it
                ThemeManager.notifyThemeChanged()
            }),
            text("custom_theme_color", "Appearance", "Custom theme colour", "Hex colour such as #12AB34 (used by the custom theme).", { p.customThemeColor }, {
                p.customThemeColor = it
                ThemeManager.notifyThemeChanged()
            }, validator = { if (HEX.matches(it)) null else "Use a hex colour like #12AB34." }),
            text("custom_theme_color_2", "Appearance", "Custom theme second colour", "Optional second hex colour for a blend. Empty for a single colour.", { p.customThemeColor2 }, {
                p.customThemeColor2 = it
                ThemeManager.notifyThemeChanged()
            }, validator = { if (it.isEmpty() || HEX.matches(it)) null else "Use a hex colour like #12AB34, or leave it empty." }),
            choice("crystal_background", "Appearance", "Crystal Mirror background", "Backdrop scene behind Crystal Mirror theme.", crystalScenes, { p.crystalBackground }, {
                p.crystalBackground = it
                runCatching { CrystalBackdrop.notifyChanged() }
                ThemeManager.notifyThemeChanged()
            }),
            bool("crystal_blur_enabled", "Appearance", "Crystal backdrop blur", "Soft blur on Crystal Mirror background.", { p.crystalBlurEnabled }, {
                p.crystalBlurEnabled = it
                runCatching { CrystalBackdrop.notifyChanged() }
            }),
            int("crystal_blur_strength", "Appearance", "Crystal blur strength", "Blur intensity (0-25).", 0.0, 25.0, { p.crystalBlurStrength }, {
                p.crystalBlurStrength = it
                runCatching { CrystalBackdrop.notifyChanged() }
            }),
            int("crystal_dim", "Appearance", "Crystal backdrop dim", "Backdrop dimming percentage (0-80).", 0.0, 80.0, { p.crystalDim }, {
                p.crystalDim = it
                runCatching { CrystalBackdrop.notifyChanged() }
            }),
            bool("liquid_glass_enabled", "Appearance", "Liquid Glass mode", "Master switch for translucent Liquid Glass styling.", { p.liquidGlassEnabled }, {
                p.liquidGlassEnabled = it
                ThemeManager.notifyThemeChanged()
            }),
            int("liquid_glass_strength", "Appearance", "Liquid glass strength", "Strength of the glass effect.", 0.0, 100.0, { p.liquidGlassStrength }, {
                p.liquidGlassStrength = it
                ThemeManager.notifyThemeChanged()
            }),
            choice("app_font", "Appearance", "App font", "Typography family across Jarvis.", APP_FONTS, { p.appFont }, { key ->
                val font = AppFont.values().firstOrNull { it.key == key } ?: AppFont.INTER
                runCatching { AppFont.select(font) }.onFailure { p.appFont = key }
                ThemeManager.notifyThemeChanged()
            }),
            bool("colored_text", "Appearance", "Colored hierarchy text", "Tinted headings and accent typography.", { p.coloredText }, {
                p.coloredText = it
                ThemeManager.notifyThemeChanged()
            }),
            choice("settings_scene", "Appearance", "Settings animated scene", "Animated background scene in Settings.", SETTINGS_SCENES, { p.settingsScene }, {
                p.settingsScene = it
                ThemeManager.notifyThemeChanged()
            }),
            int("settings_icon_shape", "Appearance", "Settings icon shape", "0 plain, 1 rectangular, 2 pillowy, 3 circular.", 0.0, 3.0, { p.settingsIconShape }, {
                p.settingsIconShape = it
                ThemeManager.notifyThemeChanged()
            }),
            bool("touch_glow", "Appearance", "Touch glow", "The halo that follows your touch.", { p.touchGlowEnabled }, {
                p.touchGlowEnabled = it
                ThemeManager.notifyThemeChanged()
            }),
            bool("liquid_touch_enabled", "Appearance", "Liquid touch ripple", "Fluid touch ripple on controls.", { p.liquidTouchEnabled }, { p.liquidTouchEnabled = it }),
            bool("bubble_3d_enabled", "Appearance", "3D bubble shading", "3D bubble highlight on interactive cards.", { p.bubble3dEnabled }, { p.bubble3dEnabled = it }),
            choice("ui_refresh_rate", "Appearance", "Refresh rate", "Preferred screen refresh rate in Hz, or system.", listOf("system", "60", "90", "120", "144"), { p.uiRefreshRate }, {
                p.uiRefreshRate = it
                ThemeManager.notifyThemeChanged()
            }),

            // ---- Orb ----
            choice("orb_animation", "Orb", "Orb style", "Which orb is shown.", ORB_STYLES, { p.orbAnimation }, {
                p.orbAnimation = it
                ThemeManager.notifyThemeChanged()
            }),
            float("orb_glow", "Orb", "Glow of the selected orb", "0 is off, 2 is intense. Applies to the orb style that is selected now.", 0.0, 2.0,
                { p.getOrbGlow(p.orbAnimation) }, { p.setOrbGlow(p.orbAnimation, it) }),
            float("orb_size", "Orb", "Size of the selected orb", "0.6 small to 1.4 large. Applies to the orb style that is selected now.", 0.6, 1.4,
                { p.getOrbSize(p.orbAnimation) }, { p.setOrbSize(p.orbAnimation, it) }),
            float("orb_speed", "Orb", "Orb animation speed", "1 is normal speed.", 0.5, 2.0, { p.orbSpeed }, { p.orbSpeed = it }),
            float("orb_hue", "Orb", "Orb hue", "Hue in degrees from 0 to 360, or -1 to follow the theme.", -1.0, 360.0, { p.orbHue }, { p.orbHue = it }),
            text("ultron_orb_color_1", "Orb", "Ultron orb primary color", "Hex color (or empty to follow theme).", { p.ultronOrbColor1 }, {
                p.ultronOrbColor1 = it
                ThemeManager.notifyThemeChanged()
            }, validator = { if (it.isEmpty() || HEX.matches(it)) null else "Use a hex colour like #00E5FF, or leave empty." }),
            text("ultron_orb_color_2", "Orb", "Ultron orb secondary color", "Hex color (or empty to follow theme).", { p.ultronOrbColor2 }, {
                p.ultronOrbColor2 = it
                ThemeManager.notifyThemeChanged()
            }, validator = { if (it.isEmpty() || HEX.matches(it)) null else "Use a hex colour like #7C4DFF, or leave empty." }),

            // ---- Task overlay ----
            bool("task_overlay_enabled", "Task overlay", "Task overlay", "The floating avatar shown while Jarvis works.", { p.isTaskOverlayEnabled }, { p.isTaskOverlayEnabled = it }),
            choice("task_overlay_avatar", "Task overlay", "Overlay avatar", "Which avatar floats on screen.", OVERLAY_AVATARS, { p.taskOverlayAvatar }, { p.taskOverlayAvatar = it }),
            choice("task_overlay_mode", "Task overlay", "Overlay visibility", "always, or only while working.", listOf("always", "working"), { p.taskOverlayMode }, { p.taskOverlayMode = it }),
            choice("task_overlay_edge", "Task overlay", "Overlay edge", "Which screen edge the avatar docks to.", listOf("left", "right", "top", "bottom"), { p.taskOverlayEdge }, { p.taskOverlayEdge = it }),
            bool("task_overlay_free_position", "Task overlay", "Overlay free position", "Lets the avatar stay wherever you drop it.", { p.taskOverlayFreePosition }, { p.taskOverlayFreePosition = it })
        ).also { list ->
            check(list.map { it.id }.toSet().size == list.size) { "Duplicate setting id" }
            check(list.all { it.id == it.id.lowercase(Locale.ROOT) })
        }
    }

    /** Context-backed settings across AI engine, voice pipeline, permissions, updates, power, and alerts. */
    fun buildContextSettings(context: Context): List<SettingDef> {
        val app = context.applicationContext
        fun bool(id: String, section: String, label: String, desc: String, get: () -> Boolean, set: (Boolean) -> Unit) =
            SettingDef(id, section, label, SettingType.BOOLEAN, desc, read = { get().toString() }, write = { set(it.toBoolean()) })

        fun text(id: String, section: String, label: String, desc: String, get: () -> String, set: (String) -> Unit) =
            SettingDef(id, section, label, SettingType.TEXT, desc, read = get, write = set)

        fun choice(id: String, section: String, label: String, desc: String, options: List<String>, get: () -> String, set: (String) -> Unit) =
            SettingDef(id, section, label, SettingType.CHOICE, desc, choices = options, read = get, write = set)

        fun int(id: String, section: String, label: String, desc: String, min: Double, max: Double, get: () -> Int, set: (Int) -> Unit) =
            SettingDef(id, section, label, SettingType.INT, desc, min = min, max = max, read = { get().toString() }, write = { set(it.toInt()) })

        return listOf(
            // ---- AI & Permissions ----
            choice("ai_engine", "AI & Updates", "Live voice engine", "Realtime voice backend: gemini or groq.", listOf("gemini", "groq"),
                { if (AiEngineStore(app).useGroq) "groq" else "gemini" },
                { AiEngineStore(app).useGroq = it == "groq" }),
            text("groq_chat_model", "AI & Updates", "Groq voice chat model", "Model ID used when Groq voice engine is active.",
                { AiEngineStore(app).groqChatModel }, { AiEngineStore(app).groqChatModel = it }),
            bool("auto_approve_all", "AI & Updates", "Auto-approve workspace tools", "Skip permission prompts for workspace/file tool actions.",
                { PermissionPreferences.isAutoApproveAll(app) }, { PermissionPreferences.setAutoApproveAll(app, it) }),
            bool("internet_enabled", "AI & Updates", "Workspace internet access", "Allow web search/fetch and network tools.",
                { ToolRuntime.get(app).policy.isInternetAllowed() }, { ToolRuntime.get(app).policy.setInternetAllowed(it) }),
            bool("ota_auto_check", "AI & Updates", "Automatic update checks", "Check GitHub releases automatically for new JARVIS builds.",
                { OtaSettings(app).autoCheck }, { OtaSettings(app).autoCheck = it }),
            bool("ota_auto_download", "AI & Updates", "Automatic update download", "Automatically download verified updates when available.",
                { OtaSettings(app).autoDownload }, { OtaSettings(app).autoDownload = it }),

            // ---- Voice Audio & Sleep ----
            choice("voice_gender", "Voice audio", "Voice gender profile", "Preferred spoken voice gender when customizable.", listOf("unspecified", "male", "female"),
                { VoiceGenderStore(app).gender.key }, { VoiceGenderStore(app).gender = VoiceGender.fromKey(it) }),
            choice("voice_noise_cancel", "Voice audio", "Noise cancellation", "Background noise filtering level.", listOf("off", "standard", "strong"),
                { NoiseCancelSettings(app).level.key }, { NoiseCancelSettings(app).level = NoiseLevel.fromKey(it) }),
            int("auto_sleep_seconds", "Voice audio", "Auto-sleep timeout (sec)", "Idle seconds before Jarvis enters standby (0 = never).", 0.0, 3600.0,
                { AutoSleepSettings(app).timeoutSeconds }, { AutoSleepSettings(app).timeoutSeconds = it }),
            bool("voice_mode_owner_only", "Voice security", "Voice mode owner restriction", "Require owner speaker match during active commands.",
                { VoiceModeStore(app).ownerOnly }, { VoiceModeStore(app).ownerOnly = it }),

            // ---- Notifications, Activity & Power ----
            bool("message_alerts", "Notifications & Power", "Message notification announcements", "Announce incoming important messages.",
                { MessageAlertSettings(app).enabled }, { MessageAlertSettings(app).enabled = it }),
            bool("message_announce_voice", "Notifications & Power", "Speak message triage with Jarvis voice", "Read triaged message summaries aloud.",
                { MessageAlertSettings(app).useJarvisVoice }, { MessageAlertSettings(app).useJarvisVoice = it }),
            bool("charging_alerts", "Notifications & Power", "Battery & charging alerts", "Spoken battery status and full-charge reminders.",
                { AlertSettings(app).chargingAlerts }, { AlertSettings(app).chargingAlerts = it }),
            bool("auto_battery_saver", "Notifications & Power", "Automatic low-battery saver", "Engage battery saver alerts automatically when low.",
                { AlertSettings(app).autoBatterySaver }, { AlertSettings(app).autoBatterySaver = it }),
            bool("activity_memory", "Notifications & Power", "On-device 48h activity log", "Record activity timeline for recall_activity.",
                { ActivityLogSettings(app).enabled }, { ActivityLogSettings(app).enabled = it })
        )
    }
}
