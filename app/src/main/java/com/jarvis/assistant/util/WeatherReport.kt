package com.jarvis.assistant.util

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

/** Broad condition families used to pick icons, backdrops and advice. */
enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM }

data class HourPoint(
    val time: LocalDateTime,
    val temp: Double,
    val feels: Double,
    val precipProb: Int,
    val precipMm: Double,
    val code: Int,
    val windKmh: Double,
    val isDay: Boolean
)

data class DayPoint(
    val date: LocalDate,
    val max: Double,
    val min: Double,
    val code: Int,
    val precipProb: Int,
    val precipMm: Double,
    val windMaxKmh: Double,
    val uvMax: Double,
    val sunrise: LocalDateTime?,
    val sunset: LocalDateTime?
)

data class AirQuality(
    val aqi: Int,
    val pm25: Double,
    val pm10: Double,
    val o3: Double,
    val no2: Double,
    val so2: Double,
    val co: Double,
    val trend: List<Int> = emptyList()   // hourly US AQI for the next ~24h
)

data class WeatherReport(
    val city: String,
    val lat: Double,
    val lon: Double,
    val updated: LocalDateTime,
    val temp: Double,
    val feels: Double,
    val code: Int,
    val isDay: Boolean,
    val humidity: Int,
    val dewPoint: Double,
    val pressure: Double,
    val windKmh: Double,
    val windGustKmh: Double,
    val windDeg: Int,
    val cloudCover: Int,
    val visibilityKm: Double,
    val uv: Double,
    val precipNowMm: Double,
    val sunrise: LocalDateTime?,
    val sunset: LocalDateTime?,
    val hourly: List<HourPoint>,
    val daily: List<DayPoint>,
    val air: AirQuality?,
    val nowcast: List<Double> = emptyList()   // 15-minute precipitation (mm) for the next ~6h
) {
    val sky: Sky get() = WeatherText.sky(code)
    val today: DayPoint? get() = daily.firstOrNull()
}

object WeatherText {
    fun sky(code: Int): Sky = when (code) {
        0, 1 -> Sky.CLEAR
        2 -> Sky.PARTLY
        3 -> Sky.CLOUDY
        45, 48 -> Sky.FOG
        51, 53, 55, 56, 57 -> Sky.DRIZZLE
        61, 63, 65, 66, 67, 80, 81, 82 -> Sky.RAIN
        71, 73, 75, 77, 85, 86 -> Sky.SNOW
        95, 96, 99 -> Sky.STORM
        else -> Sky.CLEAR
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Clear sky"; 1 -> "Mainly clear"; 2 -> "Partly cloudy"; 3 -> "Overcast"
        45, 48 -> "Foggy"; 51, 53, 55 -> "Drizzle"; 56, 57 -> "Freezing drizzle"
        61 -> "Light rain"; 63 -> "Rain"; 65 -> "Heavy rain"; 66, 67 -> "Freezing rain"
        71 -> "Light snow"; 73 -> "Snow"; 75 -> "Heavy snow"; 77 -> "Snow grains"
        80 -> "Light showers"; 81 -> "Rain showers"; 82 -> "Violent showers"
        85, 86 -> "Snow showers"; 95 -> "Thunderstorm"; 96, 99 -> "Thunderstorm, hail"
        else -> "Clear"
    }

    fun aqiLabel(aqi: Int): String = when {
        aqi <= 50 -> "Good"; aqi <= 100 -> "Moderate"; aqi <= 150 -> "Unhealthy for sensitive"
        aqi <= 200 -> "Unhealthy"; aqi <= 300 -> "Very unhealthy"; else -> "Hazardous"
    }

    fun aqiColor(aqi: Int): Int = when {
        aqi <= 50 -> 0xFF4ADE80.toInt(); aqi <= 100 -> 0xFFFACC15.toInt()
        aqi <= 150 -> 0xFFFB923C.toInt(); aqi <= 200 -> 0xFFF87171.toInt()
        aqi <= 300 -> 0xFFC084FC.toInt(); else -> 0xFF9F1239.toInt()
    }

    fun uvLabel(uv: Double): String = when {
        uv < 3 -> "Low"; uv < 6 -> "Moderate"; uv < 8 -> "High"; uv < 11 -> "Very high"; else -> "Extreme"
    }

    fun uvColor(uv: Double): Int = when {
        uv < 3 -> 0xFF4ADE80.toInt(); uv < 6 -> 0xFFFACC15.toInt(); uv < 8 -> 0xFFFB923C.toInt()
        uv < 11 -> 0xFFF87171.toInt(); else -> 0xFFC084FC.toInt()
    }

    fun compass(deg: Int): String {
        val names = arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
        return names[(((deg % 360) + 360) % 360 / 22.5 + 0.5).toInt() % 16]
    }

    fun humidityLabel(h: Int) = when { h < 30 -> "Dry"; h < 60 -> "Comfortable"; h < 80 -> "Humid"; else -> "Very humid" }

    fun visibilityLabel(km: Double) = when { km >= 10 -> "Excellent"; km >= 5 -> "Good"; km >= 2 -> "Reduced"; else -> "Poor" }

    fun windLabel(kmh: Double) = when {
        kmh < 6 -> "Calm"; kmh < 20 -> "Light breeze"; kmh < 39 -> "Breezy"
        kmh < 62 -> "Strong wind"; else -> "Storm force"
    }

    fun pressureLabel(hpa: Double) = when { hpa < 1000 -> "Low"; hpa < 1020 -> "Normal"; else -> "High" }

    /** Moon phase 0..1 (0 new, 0.5 full) from a known new moon reference. */
    fun moonPhase(date: LocalDate): Double {
        val ref = LocalDate.of(2000, 1, 6).toEpochDay()
        val synodic = 29.530588853
        val p = ((date.toEpochDay() - ref) % synodic) / synodic
        return if (p < 0) p + 1 else p
    }

    fun moonName(p: Double) = when {
        p < 0.03 || p > 0.97 -> "New moon"; p < 0.22 -> "Waxing crescent"; p < 0.28 -> "First quarter"
        p < 0.47 -> "Waxing gibbous"; p < 0.53 -> "Full moon"; p < 0.72 -> "Waning gibbous"
        p < 0.78 -> "Last quarter"; else -> "Waning crescent"
    }

    fun moonIllumination(p: Double) = ((1 - cos(2 * Math.PI * p)) / 2 * 100).roundToInt()

    /** Jarvis extras: scored lifestyle insights, 0..100 where higher is better. */
    data class Insight(val title: String, val emoji: String, val score: Int, val verdict: String, val note: String)

    fun insights(r: WeatherReport): List<Insight> {
        val rainSoon = r.hourly.take(6).maxOfOrNull { it.precipProb } ?: 0
        val aqi = r.air?.aqi ?: 40
        val heat = abs(r.feels - 22)
        val run = (100 - heat * 4 - aqi * 0.3 - rainSoon * 0.5 - (r.windKmh - 15).coerceAtLeast(0.0)).roundToInt().coerceIn(0, 100)
        val car = (100 - rainSoon * 1.2 - (r.daily.getOrNull(1)?.precipProb ?: 0) * 0.5).roundToInt().coerceIn(0, 100)
        val laundry = (100 - r.humidity * 0.6 - rainSoon * 0.8 + (r.windKmh.coerceAtMost(20.0)) * 0.8).roundToInt().coerceIn(0, 100)
        val stars = if (r.isDay) 0 else (100 - r.cloudCover - moonIllumination(moonPhase(r.updated.toLocalDate())) * 0.25).roundToInt().coerceIn(0, 100)
        val drive = (100 - (10 - r.visibilityKm).coerceAtLeast(0.0) * 8 - rainSoon * 0.4 - if (r.sky == Sky.STORM) 30 else 0).roundToInt().coerceIn(0, 100)
        fun v(s: Int) = when { s >= 75 -> "Great"; s >= 50 -> "Okay"; s >= 25 -> "Poor"; else -> "Avoid" }
        return listOf(
            Insight("Running", "\uD83C\uDFC3", run, v(run), "Based on comfort (${r.feels.roundToInt()}\u00B0 feels-like), air quality, wind and rain chance in the next hours."),
            Insight("Driving", "\uD83D\uDE97", drive, v(drive), "Based on visibility (${"%.1f".format(r.visibilityKm)} km), rain chance and storms."),
            Insight("Car wash", "\uD83E\uDDFD", car, v(car), "Looks at rain chance today and tomorrow so the shine lasts."),
            Insight("Drying clothes", "\uD83D\uDC55", laundry, v(laundry), "Low humidity (${r.humidity}%), wind and no rain dry clothes fastest."),
            Insight("Stargazing", "\u2728", stars, if (r.isDay) "After dark" else v(stars), "Cloud cover (${r.cloudCover}%) and moon brightness decide how many stars you see.")
        )
    }

    fun aqiAdvice(aqi: Int): Pair<String, String> = when {
        aqi <= 50 -> "Air is clean. Enjoy outdoor activities." to "No special precautions."
        aqi <= 100 -> "Air quality is acceptable for most people." to "Unusually sensitive people should reduce long, heavy outdoor exertion."
        aqi <= 150 -> "Fine for most, but prolonged outdoor effort may irritate." to "Asthma, heart or lung conditions, children and elders: take it easy outside."
        aqi <= 200 -> "Everyone may feel effects. Cut down strenuous outdoor activity." to "Sensitive groups should stay indoors and keep medication handy."
        aqi <= 300 -> "Health warning: avoid outdoor exercise and wear an N95 mask outside." to "Stay indoors with windows closed and an air purifier running."
        else -> "Hazardous air. Stay indoors." to "Avoid all outdoor exertion; seek clean indoor air."
    }

    fun nextPhaseDates(from: LocalDate): Pair<LocalDate, LocalDate> {
        val synodic = 29.530588853
        val p = moonPhase(from)
        val toFull = ((0.5 - p + 1) % 1.0) * synodic
        val toNew = ((1.0 - p) % 1.0) * synodic
        return from.plusDays(toFull.roundToInt().toLong()) to from.plusDays(toNew.roundToInt().toLong())
    }

    /** What to wear / bring, plus a one-line Jarvis briefing. */
    fun advice(r: WeatherReport): List<String> {
        val out = mutableListOf<String>()
        val rain = r.hourly.take(12).maxOfOrNull { it.precipProb } ?: 0
        out += when {
            r.feels <= 5 -> "Heavy jacket, gloves and a scarf."
            r.feels <= 14 -> "Wear a warm layer."
            r.feels <= 24 -> "Light clothing is perfect."
            r.feels <= 31 -> "Breathable cotton, stay hydrated."
            else -> "Dangerous heat: stay in shade, drink water often."
        }
        if (rain >= 40) out += "Carry an umbrella: up to $rain% chance of rain today."
        if (r.uv >= 6) out += "UV is ${uvLabel(r.uv).lowercase()}: sunscreen and sunglasses."
        val aqi = r.air?.aqi
        if (aqi != null && aqi > 100) out += "Air quality is ${aqiLabel(aqi).lowercase()}: consider a mask outdoors and keep windows shut."
        if (r.visibilityKm < 2) out += "Low visibility: drive slowly with fog lights on."
        if (r.windGustKmh > 45) out += "Strong gusts expected, secure loose items."
        if (r.humidity > 85 && r.temp > 24) out += "Muggy: it will feel hotter than the number says."
        return out
    }

    fun briefing(r: WeatherReport): String {
        val t = r.today
        val hi = t?.max?.roundToInt()
        val lo = t?.min?.roundToInt()
        val rain = r.hourly.take(12).maxOfOrNull { it.precipProb } ?: 0
        return buildString {
            append("It is ${r.temp.roundToInt()}° and ${describe(r.code).lowercase()} in ${r.city}")
            if (hi != null && lo != null) append(", with a high of $hi° and a low of $lo°")
            append(". ")
            append(if (rain >= 50) "Rain is likely later ($rain%). " else if (rain >= 25) "A small chance of rain ($rain%). " else "No rain expected. ")
            r.air?.let { append("Air quality is ${aqiLabel(it.aqi).lowercase()} (AQI ${it.aqi}).") }
        }.trim()
    }
}

data class GeoPlace(val name: String, val admin: String, val country: String, val lat: Double, val lon: Double) {
    val label get() = listOf(name, admin, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
}

object WeatherRepository {
    private const val TAG = "WeatherRepository"
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME

    private fun get(url: String): JSONObject? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()?.let(::JSONObject)
        }
    } catch (e: Exception) {
        Log.w(TAG, "GET failed: ${e.message}"); null
    }

    private fun JSONArray.d(i: Int, def: Double = 0.0) = if (isNull(i)) def else optDouble(i, def)
    private fun JSONArray.i(i: Int, def: Int = 0) = if (isNull(i)) def else optInt(i, def)

    /** Full forecast + air quality for a coordinate. Returns null when offline. */
    suspend fun fetch(lat: Double, lon: Double, city: String): WeatherReport? = withContext(Dispatchers.IO) {
        val fc = get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,weather_code,cloud_cover,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m" +
                "&hourly=temperature_2m,apparent_temperature,precipitation_probability,precipitation,weather_code,wind_speed_10m,is_day,visibility,dew_point_2m,uv_index" +
                "&minutely_15=precipitation&forecast_minutely_15=24" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max,precipitation_sum,precipitation_probability_max,wind_speed_10m_max" +
                "&forecast_days=10&timezone=auto"
        ) ?: return@withContext null
        val aqJson = get(
            "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon" +
                "&current=us_aqi,pm10,pm2_5,carbon_monoxide,nitrogen_dioxide,sulphur_dioxide,ozone&hourly=us_aqi&forecast_days=2&timezone=auto"
        )
        try {
            val c = fc.getJSONObject("current")
            val h = fc.getJSONObject("hourly")
            val dly = fc.getJSONObject("daily")
            val times = h.getJSONArray("time")
            val now = LocalDateTime.parse(c.getString("time"), ISO)
            val hour = (0 until times.length()).map { i ->
                HourPoint(
                    LocalDateTime.parse(times.getString(i), ISO),
                    h.getJSONArray("temperature_2m").d(i), h.getJSONArray("apparent_temperature").d(i),
                    h.getJSONArray("precipitation_probability").i(i), h.getJSONArray("precipitation").d(i),
                    h.getJSONArray("weather_code").i(i), h.getJSONArray("wind_speed_10m").d(i),
                    h.getJSONArray("is_day").i(i) == 1
                )
            }
            val startIdx = hour.indexOfLast { !it.time.isAfter(now) }.coerceAtLeast(0)
            val upcoming = hour.drop(startIdx).take(48)
            val curIdx = startIdx.coerceIn(0, hour.lastIndex)
            val vis = h.getJSONArray("visibility").d(curIdx, 10000.0) / 1000.0
            val dew = h.getJSONArray("dew_point_2m").d(curIdx)
            val uvNow = h.getJSONArray("uv_index").d(curIdx)
            val dt = dly.getJSONArray("time")
            val days = (0 until dt.length()).map { i ->
                DayPoint(
                    LocalDate.parse(dt.getString(i)),
                    dly.getJSONArray("temperature_2m_max").d(i), dly.getJSONArray("temperature_2m_min").d(i),
                    dly.getJSONArray("weather_code").i(i), dly.getJSONArray("precipitation_probability_max").i(i),
                    dly.getJSONArray("precipitation_sum").d(i), dly.getJSONArray("wind_speed_10m_max").d(i),
                    dly.getJSONArray("uv_index_max").d(i),
                    dly.getJSONArray("sunrise").optString(i, "").takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) },
                    dly.getJSONArray("sunset").optString(i, "").takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) }
                )
            }
            val trend: List<Int> = try {
                val ah = aqJson?.optJSONObject("hourly")
                val at = ah?.optJSONArray("time"); val av = ah?.optJSONArray("us_aqi")
                if (at == null || av == null) emptyList() else {
                    val from = (0 until at.length()).indexOfLast { !LocalDateTime.parse(at.getString(it), ISO).isAfter(now) }.coerceAtLeast(0)
                    (from until minOf(from + 24, av.length())).map { av.i(it) }
                }
            } catch (e: Exception) { emptyList() }
            val air = aqJson?.optJSONObject("current")?.let { a ->
                AirQuality(
                    a.optInt("us_aqi", 0), a.optDouble("pm2_5", 0.0), a.optDouble("pm10", 0.0),
                    a.optDouble("ozone", 0.0), a.optDouble("nitrogen_dioxide", 0.0),
                    a.optDouble("sulphur_dioxide", 0.0), a.optDouble("carbon_monoxide", 0.0), trend
                )
            }
            val nowcast: List<Double> = try {
                fc.optJSONObject("minutely_15")?.optJSONArray("precipitation")?.let { a -> (0 until a.length()).map { a.d(it) } } ?: emptyList()
            } catch (e: Exception) { emptyList() }
            WeatherReport(
                city, lat, lon, now,
                c.getDouble("temperature_2m"), c.getDouble("apparent_temperature"), c.getInt("weather_code"),
                c.getInt("is_day") == 1, c.getInt("relative_humidity_2m"), dew, c.optDouble("pressure_msl", 1013.0),
                c.optDouble("wind_speed_10m", 0.0), c.optDouble("wind_gusts_10m", 0.0), c.optInt("wind_direction_10m", 0),
                c.optInt("cloud_cover", 0), vis, uvNow,
                c.optDouble("precipitation", 0.0), days.firstOrNull()?.sunrise, days.firstOrNull()?.sunset,
                upcoming, days, air, nowcast
            )
        } catch (e: Exception) {
            Log.e(TAG, "Parse failed: ${e.message}"); null
        }
    }

    /** City search for the Jarvis Weather location picker. */
    suspend fun search(query: String): List<GeoPlace> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val json = get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=8&language=en&format=json")
        val arr = json?.optJSONArray("results") ?: return@withContext emptyList()
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            GeoPlace(o.optString("name"), o.optString("admin1"), o.optString("country"), o.getDouble("latitude"), o.getDouble("longitude"))
        }
    }
}
