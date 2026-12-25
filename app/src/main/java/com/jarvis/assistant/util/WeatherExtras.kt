package com.jarvis.assistant.util

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Pollen level scale shared by every source: 0 none .. 5 very high. */
data class PollenItem(val name: String, val level: Int, val category: String, val inSeason: Boolean = true)
data class PollenDay(val date: LocalDate, val topLevel: Int)
data class PollenReport(
    val source: String,
    val types: List<PollenItem>,      // Grass / Tree / Weed (or Europe species)
    val plants: List<PollenItem>,     // individual plants when the source has them
    val forecast: List<PollenDay>,
    val tips: List<String>
)

/** severity: 0 minor, 1 moderate, 2 severe, 3 extreme */
data class WeatherAlert(val title: String, val severity: Int, val body: String, val source: String, val period: String = "", val advice: String = "")

object WeatherKeys {
    private fun legacy(c: Context) = c.getSharedPreferences("jarvis_weather", Context.MODE_PRIVATE)

    private fun secure(c: Context): SharedPreferences? = try {
        val master = MasterKey.Builder(c.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            c.applicationContext, "jarvis_weather_keys", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.w("WeatherKeys", "Encrypted storage unavailable: ${e.javaClass.simpleName}")
        null
    }

    /** Reads the encrypted copy and moves a key saved in plain text by an older version. */
    private fun read(c: Context, name: String): String {
        val old = legacy(c).getString(name, null)?.trim().orEmpty()
        val store = secure(c) ?: return old
        if (old.isNotEmpty() && store.edit().putString(name, old).commit()) legacy(c).edit().remove(name).apply()
        return store.getString(name, "").orEmpty()
    }

    fun pollen(c: Context): String = read(c, "key_pollen")
    fun weatherApi(c: Context): String = read(c, "key_weatherapi")
    fun save(c: Context, pollen: String, weatherApi: String) {
        val store = secure(c) ?: return
        store.edit().putString("key_pollen", pollen.trim()).putString("key_weatherapi", weatherApi.trim()).apply()
        legacy(c).edit().remove("key_pollen").remove("key_weatherapi").apply()
    }
}

object WeatherExtras {
    private const val TAG = "WeatherExtras"
    private val http = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()

    private fun get(url: String, headers: Map<String, String> = emptyMap()): JSONObject? = try {
        val b = Request.Builder().url(url); headers.forEach { (k, v) -> b.header(k, v) }
        http.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) { Log.w(TAG, "HTTP ${r.code} for ${url.substringBefore('?')}"); null }
            else r.body?.string()?.let(::JSONObject)
        }
    } catch (e: Exception) { Log.w(TAG, "GET failed: ${e.message}"); null }

    // ------------------------------------------------------------------ pollen
    /** Google Pollen API (worldwide) when a key exists, otherwise Open-Meteo (Europe only). Null = no data for this place. */
    suspend fun pollen(ctx: Context, lat: Double, lon: Double): PollenReport? = withContext(Dispatchers.IO) {
        val key = WeatherKeys.pollen(ctx)
        if (key.isNotEmpty()) googlePollen(key, lat, lon)?.let { return@withContext it }
        openMeteoPollen(lat, lon)
    }

    private fun googlePollen(key: String, lat: Double, lon: Double): PollenReport? {
        val j = get("https://pollen.googleapis.com/v1/forecast:lookup?location.latitude=$lat&location.longitude=$lon&days=5&languageCode=en", mapOf("x-goog-api-key" to key)) ?: return null
        val days = j.optJSONArray("dailyInfo") ?: return null
        if (days.length() == 0) return null
        fun lvl(o: JSONObject?) = o?.optJSONObject("indexInfo")
        val d0 = days.getJSONObject(0)
        val types = mutableListOf<PollenItem>(); val tips = mutableListOf<String>()
        d0.optJSONArray("pollenTypeInfo")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i); val idx = lvl(o)
                types += PollenItem(o.optString("displayName", o.optString("code")), idx?.optInt("value", 0) ?: 0, idx?.optString("category", "None") ?: "None", o.optBoolean("inSeason", idx != null))
                o.optJSONArray("healthRecommendations")?.let { h -> for (k in 0 until h.length()) tips += h.getString(k) }
            }
        }
        val plants = mutableListOf<PollenItem>()
        d0.optJSONArray("plantInfo")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i); val idx = lvl(o) ?: continue
                plants += PollenItem(o.optString("displayName", o.optString("code")).replaceFirstChar { it.uppercase() }, idx.optInt("value", 0), idx.optString("category", ""), o.optBoolean("inSeason", true))
            }
        }
        val fc = (0 until days.length()).mapNotNull { i ->
            val d = days.getJSONObject(i); val dt = d.optJSONObject("date") ?: return@mapNotNull null
            val top = d.optJSONArray("pollenTypeInfo")?.let { a -> (0 until a.length()).maxOfOrNull { lvl(a.getJSONObject(it))?.optInt("value", 0) ?: 0 } } ?: 0
            PollenDay(LocalDate.of(dt.getInt("year"), dt.getInt("month"), dt.getInt("day")), top)
        }
        if (types.isEmpty() && plants.isEmpty()) return null
        return PollenReport("Google Pollen API", types, plants.sortedByDescending { it.level }.take(8), fc, tips.distinct().take(4))
    }

    private fun openMeteoPollen(lat: Double, lon: Double): PollenReport? {
        val j = get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=alder_pollen,birch_pollen,grass_pollen,mugwort_pollen,olive_pollen,ragweed_pollen&timezone=auto") ?: return null
        val c = j.optJSONObject("current") ?: return null
        fun level(g: Double) = when { g <= 0.0 -> 0; g < 10 -> 1; g < 50 -> 2; g < 200 -> 3; g < 500 -> 4; else -> 5 }
        fun cat(l: Int) = arrayOf("None", "Very low", "Low", "Moderate", "High", "Very high")[l]
        val names = listOf("alder_pollen" to "Alder", "birch_pollen" to "Birch", "grass_pollen" to "Grass", "mugwort_pollen" to "Mugwort", "olive_pollen" to "Olive", "ragweed_pollen" to "Ragweed")
        val items = names.mapNotNull { (k, n) -> if (c.isNull(k)) null else level(c.getDouble(k)).let { PollenItem(n, it, cat(it)) } }
        if (items.isEmpty()) return null
        return PollenReport("Open-Meteo (Europe)", items, emptyList(), emptyList(), emptyList())
    }

    // ------------------------------------------------------------------ alerts
    /** Official alerts: NWS inside the US (no key) and WeatherAPI.com when a key exists, fetched concurrently. */
    suspend fun officialAlerts(ctx: Context, lat: Double, lon: Double): List<WeatherAlert> = withContext(Dispatchers.IO) {
        coroutineScope {
            val nwsDef = if (lat in 17.0..72.0 && lon in -179.0..-64.0) async { nws(lat, lon) } else null
            val key = WeatherKeys.weatherApi(ctx)
            val wapiDef = if (key.isNotEmpty()) async { weatherApiAlerts(key, lat, lon) } else null
            val out = mutableListOf<WeatherAlert>()
            nwsDef?.await()?.let { out += it }
            wapiDef?.await()?.let { out += it }
            out.distinctBy { it.title.lowercase() }
        }
    }

    /** Fetches official alerts and pollen concurrently. */
    suspend fun fetchAll(ctx: Context, lat: Double, lon: Double): Pair<List<WeatherAlert>, PollenReport?> = withContext(Dispatchers.IO) {
        coroutineScope {
            val a = async { officialAlerts(ctx, lat, lon) }
            val p = async { pollen(ctx, lat, lon) }
            a.await() to p.await()
        }
    }

    private fun sev(s: String?) = when (s?.lowercase()) { "extreme" -> 3; "severe" -> 2; "moderate" -> 1; else -> 0 }

    private fun nws(lat: Double, lon: Double): List<WeatherAlert> {
        val j = get("https://api.weather.gov/alerts/active?point=${"%.4f".format(java.util.Locale.US, lat)},${"%.4f".format(java.util.Locale.US, lon)}",
            mapOf("User-Agent" to "JarvisWeather/1.0 (jarvis-assistant)", "Accept" to "application/geo+json")) ?: return emptyList()
        val f = j.optJSONArray("features") ?: return emptyList()
        return (0 until f.length()).map {
            val p = f.getJSONObject(it).getJSONObject("properties")
            WeatherAlert(p.optString("event", "Weather alert"), sev(p.optString("severity")), p.optString("headline").ifBlank { p.optString("description").take(280) },
                "US National Weather Service", p.optString("ends", p.optString("expires")).take(16).replace('T', ' ').let { e -> if (e.isBlank()) "" else "Until $e" },
                p.optString("instruction").takeIf { s -> s != "null" }.orEmpty().take(300))
        }
    }

    private fun weatherApiAlerts(key: String, lat: Double, lon: Double): List<WeatherAlert> {
        val j = get("https://api.weatherapi.com/v1/forecast.json?key=$key&q=$lat,$lon&days=1&alerts=yes&aqi=no") ?: return emptyList()
        val a = j.optJSONObject("alerts")?.optJSONArray("alert") ?: return emptyList()
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            WeatherAlert(o.optString("event").ifBlank { o.optString("headline", "Weather alert") }, sev(o.optString("severity")),
                o.optString("desc").ifBlank { o.optString("headline") }.take(320), "WeatherAPI.com",
                o.optString("expires").take(16).replace('T', ' ').let { e -> if (e.isBlank()) "" else "Until $e" }, o.optString("instruction").take(300))
        }
    }

    /** Key-free alerts computed from the forecast itself; works anywhere in the world. */
    fun smartAlerts(r: WeatherReport): List<WeatherAlert> {
        val out = mutableListOf<WeatherAlert>()
        val s = "Jarvis forecast analysis"
        val next24 = r.hourly.take(24)
        val maxFeels = next24.maxOfOrNull { it.feels } ?: r.feels
        val minTemp = next24.minOfOrNull { it.temp } ?: r.temp
        val rainMm = next24.sumOf { it.precipMm }
        val peakRain = next24.maxOfOrNull { it.precipMm } ?: 0.0
        val storm = next24.firstOrNull { WeatherText.sky(it.code) == Sky.STORM }
        val gust = r.windGustKmh.coerceAtLeast(next24.maxOfOrNull { it.windKmh } ?: 0.0)
        if (maxFeels >= 41) out += WeatherAlert("Extreme heat", 3, "It will feel like ${maxFeels.roundToInt()}° today. Heat stroke risk is high.", s, advice = "Stay indoors at midday, drink water often, check on children and elders.")
        else if (maxFeels >= 35) out += WeatherAlert("Heat advisory", 1, "Feels-like temperature reaches ${maxFeels.roundToInt()}° today.", s, advice = "Hydrate, wear light clothes and limit strenuous outdoor activity.")
        if (minTemp <= -10) out += WeatherAlert("Severe cold", 3, "Temperature drops to ${minTemp.roundToInt()}°.", s, advice = "Cover exposed skin, limit time outside.")
        else if (minTemp <= 2) out += WeatherAlert("Frost risk", 1, "Temperature falls to ${minTemp.roundToInt()}° in the next 24 hours.", s, advice = "Protect plants and pipes; watch for icy roads.")
        if (storm != null) out += WeatherAlert("Thunderstorm possible", 2, "Thunderstorms are forecast around ${storm.time.hour}:00.", s, advice = "Avoid open areas and tall trees; unplug sensitive electronics.")
        if (peakRain >= 10 || rainMm >= 40) out += WeatherAlert("Heavy rain", if (rainMm >= 80) 3 else 2, "About ${rainMm.roundToInt()} mm of rain in the next 24 hours (peak ${peakRain.roundToInt()} mm/h).", s, advice = "Expect waterlogging; avoid low-lying roads and underpasses.")
        else if (rainMm >= 10) out += WeatherAlert("Rain expected", 0, "Around ${rainMm.roundToInt()} mm of rain in the next 24 hours.", s, advice = "Carry an umbrella.")
        if (gust >= 70) out += WeatherAlert("Damaging wind", 3, "Gusts up to ${gust.roundToInt()} km/h.", s, advice = "Stay away from trees and hoardings; secure loose objects.")
        else if (gust >= 50) out += WeatherAlert("Strong wind", 1, "Gusts up to ${gust.roundToInt()} km/h.", s, advice = "Take care driving high-sided vehicles and riding two-wheelers.")
        if (r.uv >= 8 || (r.today?.uvMax ?: 0.0) >= 8) out += WeatherAlert("High UV", if ((r.today?.uvMax ?: 0.0) >= 11) 2 else 1, "UV index reaches ${(r.today?.uvMax ?: r.uv).roundToInt()} today.", s, advice = "Sunscreen SPF 30+, sunglasses and a hat between 10 AM and 4 PM.")
        r.air?.let {
            if (it.aqi > 200) out += WeatherAlert("Very unhealthy air", if (it.aqi > 300) 3 else 2, "AQI is ${it.aqi}. PM2.5 is ${it.pm25.roundToInt()} µg/m³.", s, advice = "Avoid outdoor exercise, wear an N95 mask outside and run an air purifier.")
            else if (it.aqi > 150) out += WeatherAlert("Unhealthy air", 2, "AQI is ${it.aqi}.", s, advice = "Limit outdoor time and keep windows closed.")
            else if (it.aqi > 100) out += WeatherAlert("Air quality caution", 1, "AQI is ${it.aqi}: sensitive groups should take care.", s, advice = "People with asthma or heart conditions should reduce outdoor effort.")
        }
        if (r.visibilityKm < 1.0) out += WeatherAlert("Dense fog", 1, "Visibility is only ${"%.1f".format(r.visibilityKm)} km.", s, advice = "Drive slowly with low-beam or fog lights.")
        return out.sortedByDescending { it.severity }
    }
}
