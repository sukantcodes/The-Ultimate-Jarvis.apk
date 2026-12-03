package com.jarvis.assistant.ui.weather

import android.content.Context
import com.jarvis.assistant.provider.*
import com.jarvis.assistant.util.PollenReport
import com.jarvis.assistant.util.WeatherAlert
import com.jarvis.assistant.util.WeatherReport
import com.jarvis.assistant.util.WeatherText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Contextual meteorological AI assistant for Jarvis Weather.
 * Uses the user's configured Jarvis AI provider when active & online, and automatically falls back
 * to rich local deterministic forecast analysis so answers always work instantaneously.
 */
internal object WeatherAiAssistant {

    data class Reply(val text: String, val poweredByAi: Boolean)

    suspend fun ask(
        ctx: Context,
        report: WeatherReport,
        alerts: List<WeatherAlert>,
        pollen: PollenReport?,
        cfg: WeatherSettings,
        question: String
    ): Reply = withContext(Dispatchers.IO) {
        val q = question.trim()
        val res = runCatching { ProviderRuntime.manager(ctx).resolveChat(WorkCategory.CHAT) }.getOrNull()
        if (res is ChatResolution.Ready) {
            val aiText = runCatching {
                val client = ChatClientFactory.create(res.provider.protocol, ProviderRuntime.transport())
                val completion = client.complete(
                    ChatRequest(
                        provider = res.provider,
                        system = buildSystemPrompt(report, alerts, pollen, cfg),
                        messages = listOf(ChatMessage(ChatRole.USER, q)),
                        maxTokens = 260,
                        thinking = Thinking.MINIMAL
                    )
                )
                completion.text.trim()
            }.getOrNull()
            if (!aiText.isNullOrBlank()) return@withContext Reply(aiText, poweredByAi = true)
        }
        Reply(localAnswer(report, alerts, pollen, cfg, q), poweredByAi = false)
    }

    private fun buildSystemPrompt(
        r: WeatherReport,
        alerts: List<WeatherAlert>,
        pollen: PollenReport?,
        cfg: WeatherSettings
    ): String {
        val next6 = r.hourly.take(6).joinToString("; ") {
            "${cfg.hour(it.time)} ${cfg.tempStr(it.temp)} ${WeatherText.describe(it.code)} ${it.precipProb}% rain"
        }
        val next3Days = r.daily.take(3).joinToString("; ") {
            "${it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${cfg.tempStr(it.min)}..${cfg.tempStr(it.max)} ${WeatherText.describe(it.code)} ${it.precipProb}%"
        }
        val trend = WeatherText.pressureTrend(r)
        return """
            You are JARVIS Weather Analyst. Give concise, helpful, actionable answers in 2-4 crisp sentences grounded ONLY in the live telemetry below.
            Location: ${r.city}
            Current: ${cfg.tempStr(r.temp)} (feels ${cfg.tempStr(r.feels)}), ${WeatherText.describe(r.code)}, Humidity ${r.humidity}%, Dew point ${cfg.tempStr(r.dewPoint)}, Wind ${cfg.speed(r.windKmh)} ${WeatherText.compass(r.windDeg)} (gusts ${cfg.speed(r.windGustKmh)}), UV ${r.uv.roundToInt()}, Visibility ${cfg.dist(r.visibilityKm)}, Pressure ${cfg.pressure(r.pressure)} (${trend.label}).
            AQI: ${r.air?.let { "${it.aqi} (${WeatherText.aqiLabel(it.aqi)}), PM2.5 ${it.pm25.roundToInt()}" } ?: "Unavailable"}
            Pollen: ${pollen?.types?.joinToString { "${it.name}:${it.category}" } ?: "Unavailable"}
            Alerts: ${if (alerts.isEmpty()) "None" else alerts.take(3).joinToString { "${it.title} (${it.advice})" }}
            Next hours: $next6
            Next 3 days: $next3Days
        """.trimIndent()
    }

    internal fun localAnswer(
        r: WeatherReport,
        alerts: List<WeatherAlert>,
        pollen: PollenReport?,
        cfg: WeatherSettings,
        question: String
    ): String {
        val q = question.lowercase(Locale.ROOT)
        val rainPeak = r.hourly.take(12).maxByOrNull { it.precipProb }
        val win = WeatherText.bestOutdoorWindow(r)
        return when {
            "rain" in q || "umbrella" in q || "wet" in q -> {
                val nowWet = r.nowcast.indexOfFirst { it >= 0.1 }
                val precipLine = if (nowWet >= 0) "Short-term radar shows rain starting around +${nowWet * 15} min."
                else "No immediate rain in the 6-hour 15-min nowcast."
                val peakLine = if (rainPeak != null && rainPeak.precipProb >= 30) {
                    " Peak chance in the next 12h is ${rainPeak.precipProb}% around ${cfg.hour(rainPeak.time)} (${cfg.precip(rainPeak.precipMm)})."
                } else " Overall precipitation risk remains low."
                "$precipLine$peakLine"
            }
            "run" in q || "workout" in q || "cycl" in q || "outside" in q || "walk" in q -> {
                val insights = WeatherText.insights(r)
                val run = insights.firstOrNull { it.title == "Running" }
                val winStr = if (win != null) " Best window is ${cfg.hour(win.start)}–${cfg.hour(win.end)} (comfort ${win.score}/100)." else ""
                "${run?.verdict ?: "Okay"} outdoor conditions (${run?.score ?: 60}/100): ${cfg.tempStr(r.feels)} feels-like, wind ${cfg.speed(r.windKmh)}, AQI ${r.air?.aqi ?: "--"}.$winStr"
            }
            "wear" in q || "cloth" in q || "pack" in q || "outfit" in q -> {
                val tips = WeatherText.structuredAdvice(r).take(3).joinToString(" ") { "${it.title}: ${it.detail}" }
                "For ${cfg.tempStr(r.temp)} (feels like ${cfg.tempStr(r.feels)}): $tips"
            }
            "air" in q || "aqi" in q || "mask" in q || "pollen" in q -> {
                val air = r.air?.let { "AQI is ${it.aqi} (${WeatherText.aqiLabel(it.aqi)}), PM2.5 ${"%.1f".format(Locale.US, it.pm25)} µg/m³. ${WeatherText.aqiAdvice(it.aqi).first}" }
                    ?: "Air quality telemetry is currently unavailable for ${r.city}."
                val pol = pollen?.types?.maxByOrNull { it.level }?.let { " Top pollen: ${it.name} (${it.category})." }.orEmpty()
                "$air$pol"
            }
            "tomorrow" in q || "week" in q || "weekend" in q -> {
                val days = r.daily.drop(1).take(3).joinToString(" • ") {
                    "${it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())}: ${cfg.tempStr(it.min)}/${cfg.tempStr(it.max)} (${WeatherText.describe(it.code)}, ${it.precipProb}%)"
                }
                if (days.isBlank()) WeatherText.briefing(r) else "Upcoming outlook in ${r.city}: $days."
            }
            else -> {
                val alertNote = alerts.firstOrNull()?.let { " Alert: ${it.title}." }.orEmpty()
                val trend = WeatherText.pressureTrend(r)
                val winStr = if (win != null) " Best outdoor slot: ${cfg.hour(win.start)}–${cfg.hour(win.end)}." else ""
                "${WeatherText.briefing(r)} Pressure is ${trend.label.lowercase()} (${cfg.pressure(r.pressure)}).$winStr$alertNote"
            }
        }
    }
}
