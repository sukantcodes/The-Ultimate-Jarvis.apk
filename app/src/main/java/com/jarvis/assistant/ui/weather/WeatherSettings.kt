package com.jarvis.assistant.ui.weather

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Sections of the Jarvis Weather screen the user can show, hide and reorder. */
enum class Section(val id: String, val title: String, val chip: String) {
    ALERTS("alerts", "Weather alerts", "Alerts"),
    NOWCAST("nowcast", "Rain next 6 hours", "Rain"),
    BRIEFING("briefing", "Jarvis briefing", "Briefing"),
    HOURLY("hourly", "Hourly forecast", "Hourly"),
    DAILY("daily", "10-day forecast", "10-day"),
    RADAR("radar", "Live radar", "Radar"),
    AIR("air", "Air quality", "Air"),
    POLLEN("pollen", "Pollen", "Pollen"),
    DETAILS("details", "Weather details", "Details"),
    SUNMOON("sunmoon", "Sun & moon", "Sun & Moon"),
    INSIGHTS("insights", "Jarvis insights", "Insights"),
    ADVICE("advice", "What to wear & carry", "Advice");

    companion object { fun byId(id: String) = values().firstOrNull { it.id == id } }
}

data class SavedPlace(val name: String, val lat: Double, val lon: Double)

/** All Jarvis Weather preferences in one place. */
class WeatherSettings(ctx: Context) {
    private val p = ctx.getSharedPreferences("jarvis_weather", Context.MODE_PRIVATE)

    companion object {
        val ACCENTS = intArrayOf(0xFF5EEAD4.toInt(), 0xFF38BDF8.toInt(), 0xFFFBBF24.toInt(), 0xFFA78BFA.toInt(), 0xFFFB7185.toInt())
        val ACCENT_NAMES = arrayOf("Aqua", "Sky", "Amber", "Violet", "Rose")
        val WIND_UNITS = arrayOf("km/h", "mph", "m/s", "kn")
        val PRESSURE_UNITS = arrayOf("hPa", "inHg", "mmHg")
    }

    var fahrenheit: Boolean get() = p.getBoolean("fahrenheit", false); set(v) = p.edit().putBoolean("fahrenheit", v).apply()
    var windUnit: Int get() = p.getInt("wind_unit", 0); set(v) = p.edit().putInt("wind_unit", v).apply()
    var pressureUnit: Int get() = p.getInt("pressure_unit", 0); set(v) = p.edit().putInt("pressure_unit", v).apply()
    var clock24: Boolean get() = p.getBoolean("clock24", false); set(v) = p.edit().putBoolean("clock24", v).apply()
    var animated: Boolean get() = p.getBoolean("animated", true); set(v) = p.edit().putBoolean("animated", v).apply()
    var accentIndex: Int get() = p.getInt("accent", 0).coerceIn(0, ACCENTS.size - 1); set(v) = p.edit().putInt("accent", v).apply()
    /** Card background strength 0..100 (default is nearly transparent so the animated sky shows through). */
    var panel: Int get() = p.getInt("panel", 8); set(v) = p.edit().putInt("panel", v).apply()
    val accent: Int get() = ACCENTS[accentIndex]

    var placeName: String? get() = p.getString("place_name", null); private set(v) { p.edit().putString("place_name", v).apply() }
    val placeLat: Double get() = p.getFloat("lat", 0f).toDouble()
    val placeLon: Double get() = p.getFloat("lon", 0f).toDouble()
    fun useDevicePlace() { p.edit().remove("place_name").apply() }
    fun usePlace(name: String, lat: Double, lon: Double) { p.edit().putString("place_name", name).putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat()).apply() }

    // ---- sections: order + visibility ----
    fun order(): List<Section> {
        val saved = (p.getString("order", null) ?: "").split(",").mapNotNull { Section.byId(it) }
        return (saved + Section.values().filter { it !in saved })
    }
    fun hidden(): Set<String> = (p.getString("hidden", null) ?: "").split(",").filter { it.isNotBlank() }.toSet()
    fun visibleSections(): List<Section> = order().filter { it.id !in hidden() }
    fun setVisible(s: Section, v: Boolean) { val h = hidden().toMutableSet(); if (v) h.remove(s.id) else h.add(s.id); p.edit().putString("hidden", h.joinToString(",")).apply() }
    fun move(s: Section, delta: Int) {
        val l = order().toMutableList(); val i = l.indexOf(s); val j = (i + delta).coerceIn(0, l.lastIndex)
        l.removeAt(i); l.add(j, s); p.edit().putString("order", l.joinToString(",") { it.id }).apply()
    }
    fun resetLayout() { p.edit().remove("order").remove("hidden").apply() }

    // ---- saved places ----
    fun saved(): List<SavedPlace> = try {
        val a = JSONArray(p.getString("saved", "[]")); (0 until a.length()).map { val o = a.getJSONObject(it); SavedPlace(o.getString("n"), o.getDouble("a"), o.getDouble("o")) }
    } catch (e: Exception) { emptyList() }
    private fun writeSaved(l: List<SavedPlace>) {
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("n", it.name).put("a", it.lat).put("o", it.lon)) }; p.edit().putString("saved", a.toString()).apply()
    }
    fun isSaved(name: String) = saved().any { it.name.equals(name, true) }
    fun toggleSaved(name: String, lat: Double, lon: Double): Boolean {
        val l = saved().toMutableList()
        val i = l.indexOfFirst { it.name.equals(name, true) }
        return if (i >= 0) { l.removeAt(i); writeSaved(l); false } else { l.add(0, SavedPlace(name, lat, lon)); writeSaved(l.take(12)); true }
    }
    fun removeSaved(name: String) { writeSaved(saved().filterNot { it.name.equals(name, true) }) }

    // ---- unit formatting ----
    fun temp(c: Double): Int = (if (fahrenheit) c * 9 / 5 + 32 else c).roundToInt()
    fun tempStr(c: Double) = "${temp(c)}\u00B0"
    fun speed(kmh: Double): String = when (windUnit) {
        1 -> "${(kmh * 0.621371).roundToInt()} mph"
        2 -> "%.1f m/s".format(Locale.US, kmh / 3.6)
        3 -> "${(kmh * 0.539957).roundToInt()} kn"
        else -> "${kmh.roundToInt()} km/h"
    }
    fun speedNum(kmh: Double): Double = when (windUnit) { 1 -> kmh * 0.621371; 2 -> kmh / 3.6; 3 -> kmh * 0.539957; else -> kmh }
    fun pressure(h: Double): String = when (pressureUnit) {
        1 -> "%.2f inHg".format(Locale.US, h * 0.02953)
        2 -> "${(h * 0.750062).roundToInt()} mmHg"
        else -> "${h.roundToInt()} hPa"
    }
    fun dist(km: Double): String = if (windUnit == 1) "%.1f mi".format(Locale.US, km * 0.621371) else "%.1f km".format(Locale.US, km)
    private fun fmt(pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    fun time(t: LocalDateTime): String = t.format(fmt(if (clock24) "HH:mm" else "h:mm a"))
    fun hour(t: LocalDateTime): String = t.format(fmt(if (clock24) "HH" else "ha")).lowercase()
}
