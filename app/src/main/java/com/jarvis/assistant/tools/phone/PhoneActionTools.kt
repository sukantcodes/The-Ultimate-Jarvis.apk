package com.jarvis.assistant.tools.phone

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.google.gson.JsonObject
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/**
 * The phone actions Jarvis could already do by voice, given to the ChatBox AI as tools.
 *
 * Voice runs them inside its own service; these tools call the very same helpers (PhoneControlManager, the alarm clock,
 * JARVIS Home, WhatsApp, Amazon, Rapido, Blinkit) so a typed request does exactly what a spoken one does. They go through the
 * normal executor, so the same permission rules apply: harmless phone controls run directly, while placing a call, sending a
 * message, or ordering/booking always asks first.
 */
object PhoneActionTools {
    const val GROUP = PermissionPolicy.PHONE_GROUP

    /** What the person actually typed this turn. Order and clock tools check it before acting, as they do for voice. */
    @Volatile var lastUserText: String = ""

    private val NAME_OK = Regex("[a-z][a-z0-9_]{1,63}")

    /** Never throws: a tool that can not be built is left out so the rest of the app is unaffected. */
    fun all(app: Context): List<Tool> {
        val ctx = app.applicationContext
        val out = ArrayList<Tool>()
        fun add(build: () -> List<Tool>) { try { out += build() } catch (_: Throwable) { } }
        add { direct(ctx) }
        add { bridged(ctx, com.jarvis.assistant.clock.ClockTools.declarations(), null) { n, a, said ->
            com.jarvis.assistant.clock.ClockTools.execute(ctx, n, a, said)
        } }
        add { bridged(ctx, com.jarvis.assistant.home.HomeTools.declarations(), com.jarvis.assistant.home.HomeTools.TOOL_TIMEOUT_MS) { n, a, _ ->
            com.jarvis.assistant.home.HomeTools.execute(ctx, n, a)
        } }
        add { bridged(ctx, com.jarvis.assistant.automation.amazon.AmazonTools.declarations(), com.jarvis.assistant.automation.amazon.AmazonTools.TOOL_TIMEOUT_MS, risk = Risk.EXECUTE) { n, a, said ->
            com.jarvis.assistant.automation.amazon.AmazonTools.execute(ctx, n, a, said)
        } }
        add { bridged(ctx, com.jarvis.assistant.automation.rapido.RapidoTools.declarations(), com.jarvis.assistant.automation.rapido.RapidoTools.TOOL_TIMEOUT_MS, risk = Risk.EXECUTE) { n, a, said ->
            com.jarvis.assistant.automation.rapido.RapidoTools.execute(ctx, n, a, said)
        } }
        add { bridged(ctx, com.jarvis.assistant.automation.blinkit.BlinkitTools.declarations(), com.jarvis.assistant.automation.blinkit.BlinkitTools.TOOL_TIMEOUT_MS, risk = Risk.EXECUTE) { n, a, said ->
            com.jarvis.assistant.automation.blinkit.BlinkitTools.execute(ctx, n, a, said)
        } }
        return out
    }

    // ---- small helpers ----------------------------------------------------------------------------------------------------

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asString }.getOrNull() }?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() } ?: default

    private fun phone() = JarvisApp.instance.phoneControlManager

    private class PhoneTool(
        override val spec: ToolSpec,
        private val summary: (JsonObject) -> String,
        private val action: suspend (JsonObject) -> ToolResult
    ) : Tool {
        override fun describe(args: JsonObject): String = summary(args)
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult = try {
            action(args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolResult.Error(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun spec(name: String, description: String, risk: Risk, vararg params: ToolParam) =
        ToolSpec(name, description, params.toList(), risk, GROUP)

    private fun req(name: String, description: String, type: String = "string", vararg enum: String) =
        ToolParam(name, type, description, true, enum.toList())

    private fun opt(name: String, description: String, type: String = "string", vararg enum: String) =
        ToolParam(name, type, description, false, enum.toList())

    // ---- direct phone controls ----------------------------------------------------------------------------------------------

    private fun direct(ctx: Context): List<Tool> = listOf(
        PhoneTool(
            spec("phone_open_app", "Opens an app on the phone by its name (for example Camera, YouTube, WhatsApp, Settings).", Risk.WRITE,
                req("app_name", "The app's name as the person says it.")),
            { "Open the app \"${it.str("app_name")}\"" }
        ) { a ->
            val n = a.str("app_name"); if (n.isBlank()) ToolResult.Error("No app name was given.") else ToolResult.Ok(phone().openApp(n))
        },
        PhoneTool(
            spec("phone_open_website", "Opens a web address in the phone's browser.", Risk.WRITE, req("url", "The web address or site name.")),
            { "Open ${it.str("url")} in the browser" }
        ) { a ->
            val u = a.str("url"); if (u.isBlank()) ToolResult.Error("No address was given.") else ToolResult.Ok(phone().openUrl(u))
        },
        PhoneTool(
            spec("phone_search_in_app", "Searches inside another app on the phone (for example YouTube, Instagram, Amazon).", Risk.WRITE,
                req("app_name", "The app to search in."), req("query", "What to search for.")),
            { "Search \"${it.str("query")}\" in ${it.str("app_name")}" }
        ) { a ->
            val app = a.str("app_name"); val q = a.str("query")
            if (app.isBlank() || q.isBlank()) ToolResult.Error("An app name and a search query are both needed.") else ToolResult.Ok(phone().searchInApp(app, q))
        },
        PhoneTool(
            spec("phone_set_volume", "Changes the phone's media volume: set to a percentage, raise, lower, mute or unmute.", Risk.WRITE,
                req("action", "What to do.", "string", "set", "increase", "decrease", "mute", "unmute"),
                opt("percentage", "Target volume from 0 to 100, used with action set.", "integer")),
            { "Volume: ${it.str("action")} ${it.int("percentage")?.let { p -> "$p%" }.orEmpty()}".trim() }
        ) { a ->
            val pct = a.int("percentage")
            ToolResult.Ok(when (a.str("action").lowercase(Locale.ROOT)) {
                "set" -> if (pct != null) phone().setVolumePercent(pct.coerceIn(0, 100)) else return@PhoneTool ToolResult.Error("Volume action \"set\" needs a percentage from 0 to 100.")
                "increase" -> phone().adjustVolume(true)
                "decrease" -> phone().adjustVolume(false)
                "mute" -> phone().muteVolume(true)
                "unmute" -> phone().muteVolume(false)
                else -> return@PhoneTool ToolResult.Error("Unknown volume action \"${a.str("action")}\". Use set, increase, decrease, mute or unmute.")
            })
        },
        PhoneTool(
            spec("phone_set_brightness", "Changes the screen brightness: set to a percentage, raise or lower.", Risk.WRITE,
                req("action", "What to do.", "string", "set", "increase", "decrease"),
                opt("percentage", "Target brightness from 0 to 100, used with action set.", "integer")),
            { "Brightness: ${it.str("action")} ${it.int("percentage")?.let { p -> "$p%" }.orEmpty()}".trim() }
        ) { a ->
            val pct = a.int("percentage")
            ToolResult.Ok(when (a.str("action").lowercase(Locale.ROOT)) {
                "set" -> if (pct != null) phone().setBrightnessPercent(pct.coerceIn(0, 100)) else return@PhoneTool ToolResult.Error("Brightness action \"set\" needs a percentage from 0 to 100.")
                "increase" -> phone().adjustBrightness(true)
                "decrease" -> phone().adjustBrightness(false)
                else -> return@PhoneTool ToolResult.Error("Unknown brightness action \"${a.str("action")}\". Use set, increase or decrease.")
            })
        },
        PhoneTool(
            spec("phone_flashlight", "Turns the phone's flashlight on or off.", Risk.WRITE, req("enabled", "True for on, false for off.", "boolean")),
            { if (it.bool("enabled", true)) "Turn the flashlight on" else "Turn the flashlight off" }
        ) { a -> ToolResult.Ok(phone().setFlashlight(a.bool("enabled", true))) },
        PhoneTool(
            spec("phone_media_control", "Controls whatever is playing right now (YouTube, music): play, pause, next, previous or stop.", Risk.WRITE,
                req("action", "The media action.", "string", "play", "pause", "next", "previous", "stop")),
            { "Media: ${it.str("action")}" }
        ) { a ->
            val action = a.str("action")
            val ok = com.jarvis.assistant.automation.youtube.YouTubeController.sendMediaKey(ctx, action)
            if (ok) ToolResult.Ok("Media action '$action' performed.") else ToolResult.Error("The media action '$action' could not be sent.")
        },
        PhoneTool(
            spec("phone_device_status", "Reads the phone's battery level, charging state, time, Android version, model and free memory.", Risk.READ),
            { "Read the phone's status" }
        ) { _ -> ToolResult.Ok(deviceStatus(ctx).toString()) },
        PhoneTool(
            spec("phone_open_settings_page", "Opens one of the phone's system settings pages (wifi, bluetooth, display, sound, location, battery, storage and more).", Risk.WRITE,
                req("page", "main, wifi, bluetooth, display, sound, location, airplane, apps, accessibility, security, battery, date, language, storage, nfc, mobile_network, privacy, notifications or developer.")),
            { "Open the ${it.str("page")} settings page" }
        ) { a ->
            val page = a.str("page").lowercase(Locale.ROOT)
            val action = settingsAction(page)
            if (action == null) ToolResult.Error("Unknown settings page '$page'.")
            else {
                ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ToolResult.Ok("Opened the $page settings page.")
            }
        },
        PhoneTool(
            spec("phone_inspect_screen", "Reads what is on the phone's screen right now (needs the Jarvis accessibility service).", Risk.READ),
            { "Read the screen" }
        ) { _ ->
            ToolResult.Ok(com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance().inspectScreen(waitForContent = true))
        },
        PhoneTool(
            spec("phone_call", "Places a phone call to a saved contact or a number.", Risk.EXECUTE, req("contact_or_number", "A contact's name or a phone number.")),
            { "Call ${it.str("contact_or_number")}" }
        ) { a ->
            val who = a.str("contact_or_number"); if (who.isBlank()) ToolResult.Error("Who should be called?") else ToolResult.Ok(phone().makePhoneCall(who))
        },
        PhoneTool(
            spec("phone_send_whatsapp", "Sends a WhatsApp message to a saved contact.", Risk.EXECUTE,
                req("recipient_name", "The contact's name."), req("message", "The message text.")),
            { "WhatsApp to ${it.str("recipient_name")}: ${it.str("message").take(120)}" }
        ) { a ->
            val who = a.str("recipient_name"); val text = a.str("message")
            if (who.isBlank() || text.isBlank()) ToolResult.Error("A contact and a message are both needed.")
            else when (val r = com.jarvis.assistant.util.WhatsAppMessenger.sendMessage(ctx, who, text, null, true)) {
                is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.Success ->
                    ToolResult.Ok("Opened WhatsApp for ${r.contactName} and queued the send. Delivery is not verified: only say it was sent if the message is visible in the chat.")
                is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.RequiresConfirmation -> ToolResult.Error("Confirm sending the message to ${r.contactName} first.")
                is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MultipleAppsFound -> ToolResult.Error("More than one WhatsApp app is installed for ${r.contactName}.")
                is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.ContactNotFound -> ToolResult.Error("No contact called ${r.name} was found.")
                is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MultipleContactsFound -> ToolResult.Error("Several contacts match ${r.name}: ${r.matches.joinToString(", ")}.")
                com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MissingPermission -> ToolResult.Error("The contacts permission is not granted.")
                is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.Error -> ToolResult.Error(r.reason)
            }
        }
    )

    private fun deviceStatus(ctx: Context): JSONObject {
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = when {
            status == BatteryManager.BATTERY_STATUS_FULL -> "full"
            status == BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            plugged != 0 -> "connected to power"
            else -> "not charging"
        }
        val mem = android.app.ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.getMemoryInfo(mem)
        return JSONObject()
            .put("battery_percent", percent)
            .put("charging_state", charging)
            .put("current_time", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault()).format(java.util.Date()))
            .put("android_version", android.os.Build.VERSION.RELEASE ?: "unknown")
            .put("device_model", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim())
            .put("available_memory_mb", mem.availMem / (1024L * 1024L))
    }

    private fun settingsAction(page: String): String? = when (page) {
        "main", "settings" -> android.provider.Settings.ACTION_SETTINGS
        "wifi", "wi-fi", "wi fi" -> android.provider.Settings.ACTION_WIFI_SETTINGS
        "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
        "display", "brightness" -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
        "sound", "volume" -> android.provider.Settings.ACTION_SOUND_SETTINGS
        "location", "gps" -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
        "airplane", "flight mode", "airplane mode" -> android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS
        "apps", "applications" -> android.provider.Settings.ACTION_APPLICATION_SETTINGS
        "accessibility" -> android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
        "security" -> android.provider.Settings.ACTION_SECURITY_SETTINGS
        "battery", "battery saver" -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
        "date", "time", "date and time" -> android.provider.Settings.ACTION_DATE_SETTINGS
        "language", "locale" -> android.provider.Settings.ACTION_LOCALE_SETTINGS
        "storage" -> android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS
        "nfc" -> android.provider.Settings.ACTION_NFC_SETTINGS
        "mobile_network", "mobile network", "mobile data", "network" -> android.provider.Settings.ACTION_WIRELESS_SETTINGS
        "privacy" -> android.provider.Settings.ACTION_PRIVACY_SETTINGS
        "notifications", "notification access" -> android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
        "developer", "developer options" -> android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        else -> null
    }

    // ---- tools that voice already declares as JSON (alarms, smart home, shopping, rides) ------------------------------------

    private class BridgedTool(
        override val spec: ToolSpec,
        override val timeoutMs: Long?,
        private val runner: suspend (String, JSONObject, String) -> JSONObject
    ) : Tool {
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val input = try { JSONObject(args.toString()) } catch (_: Exception) { JSONObject() }
            return try {
                val result = withContext(Dispatchers.IO) { runner(spec.name, input, lastUserText) }
                // Bridged voice tools report failure inside the JSON (success:false / error /
                // status:failed). That must be a failed step, never a Done one.
                val failure = bridgedFailure(result)
                if (failure != null) ToolResult.Error(failure) else ToolResult.Ok(result.toString().take(12_000))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ToolResult.Error(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Why a bridged result is really a failure, or null when it succeeded. */
    private fun bridgedFailure(result: JSONObject): String? {
        val message = listOf("message", "error", "reason", "detail")
            .firstNotNullOfOrNull { k -> result.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" } }
        val status = result.optString("status").trim().lowercase(Locale.ROOT)
        val failed = (result.has("success") && !result.optBoolean("success", true)) ||
            (result.has("ok") && !result.optBoolean("ok", true)) ||
            status in setOf("failed", "failure", "error", "denied", "cancelled", "canceled") ||
            (result.has("error") && result.optString("error").isNotBlank() && result.optString("error") != "null")
        return if (failed) message ?: "The action did not succeed." else null
    }

    private fun bridged(
        ctx: Context,
        decls: List<JSONObject>,
        timeoutMs: Long?,
        risk: Risk? = null,
        runner: suspend (String, JSONObject, String) -> JSONObject
    ): List<Tool> = decls.mapNotNull { d ->
        val name = d.optString("name")
        if (!NAME_OK.matches(name)) return@mapNotNull null
        val effective = risk ?: when {
            name.contains("delete") -> Risk.DESTRUCTIVE
            name.contains("list") || name.contains("next") || name.contains("status") -> Risk.READ
            else -> Risk.WRITE
        }
        BridgedTool(ToolSpec(name, d.optString("description"), paramsOf(d), effective, GROUP), timeoutMs, runner)
    }

    private fun paramsOf(decl: JSONObject): List<ToolParam> {
        val parameters = decl.optJSONObject("parameters") ?: return emptyList()
        val props = parameters.optJSONObject("properties") ?: return emptyList()
        val required = parameters.optJSONArray("required")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
        val out = ArrayList<ToolParam>()
        val keys = props.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val p = props.optJSONObject(key) ?: continue
            val type = when (p.optString("type", "STRING").uppercase(Locale.ROOT)) {
                "INTEGER" -> "integer"
                "BOOLEAN" -> "boolean"
                "ARRAY" -> "array"
                "NUMBER" -> "number"
                "OBJECT" -> "object"
                else -> "string"
            }
            val enum = p.optJSONArray("enum")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            out += ToolParam(key, type, p.optString("description"), key in required, enum)
        }
        return out
    }
}
