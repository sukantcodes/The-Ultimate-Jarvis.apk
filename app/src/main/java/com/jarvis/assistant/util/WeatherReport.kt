package com.jarvis.assistant.util

import android.content.Context
import android.graphics.Color
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

/** Broad condition families used to pick icons, backdrops and advice. */
enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM }

/** Barometric pressure trajectory over the upcoming/current 3-hour window. */
enum class PressureTrend(val arrow: String, val label: String, val hint: String) {
    RISING_FAST("\u2191\u2191", "Rising fast", "Rapidly clearing skies and brisk wind possible."),
    RISING("\u2191", "Rising", "High pressure building; weather is stabilising."),
    STEADY("\u2192", "Steady", "Stable atmospheric pressure over the next few hours."),
    FALLING("\u2193", "Falling", "Clouds or unsettled weather may approach."),
    FALLING_FAST("\u2193\u2193", "Falling fast", "Storm or front approaching; keep watch on radar.")
}

data class HourPoint(
    val time: LocalDateTime,
    val temp: Double,
    val feels: Double,
    val precipProb: Int,
    val precipMm: Double,
    val code: Int,
    val windKmh: Double,
    val isDay: Boolean,
    val windDeg: Int = 0,
    val humidity: Int = 0,
    val uv: Double = 0.0,
    val pressure: Double = 1013.0,
    val cloudCover: Int = 0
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
    val sunset: LocalDateTime?,
    val feelsMax: Double = max,
    val feelsMin: Double = min,
    val windGustMaxKmh: Double = windMaxKmh,
    val precipHours: Double = 0.0,
    val daylightSec: Long = 0L,
    val sunshineSec: Long = 0L
)

data class AirQuality(
    val aqi: Int,
    val pm25: Double,
    val pm10: Double,
    val o3: Double,
    val no2: Double,
    val so2: Double,
    val co: Double,
    val trend: List<Int> = emptyList()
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
    val nowcast: List<Double> = emptyList()
) {
    val sky: Sky get() = WeatherText.sky(code)
    val today: DayPoint? get() = daily.firstOrNull()
}

data class OutdoorWindow(
    val start: LocalDateTime,
    val end: LocalDateTime,
    val score: Int,
    val summary: String
)

data class AdviceItem(
    val iconKey: String,
    val title: String,
    val detail: String,
    val priority: Int = 0
)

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

    /** Theme-safe HSV semantic AQI color without static hex constants. */
    fun aqiColor(aqi: Int): Int = when {
        aqi <= 50 -> Color.HSVToColor(floatArrayOf(142f, 0.72f, 0.88f))
        aqi <= 100 -> Color.HSVToColor(floatArrayOf(48f, 0.88f, 0.98f))
        aqi <= 150 -> Color.HSVToColor(floatArrayOf(27f, 0.78f, 0.98f))
        aqi <= 200 -> Color.HSVToColor(floatArrayOf(0f, 0.56f, 0.97f))
        aqi <= 300 -> Color.HSVToColor(floatArrayOf(272f, 0.48f, 0.98f))
        else -> Color.HSVToColor(floatArrayOf(343f, 0.88f, 0.62f))
    }

    fun uvLabel(uv: Double): String = when {
        uv < 3 -> "Low"; uv < 6 -> "Moderate"; uv < 8 -> "High"; uv < 11 -> "Very high"; else -> "Extreme"
    }

    /** Theme-safe HSV semantic UV color without static hex constants. */
    fun uvColor(uv: Double): Int = when {
        uv < 3 -> Color.HSVToColor(floatArrayOf(142f, 0.72f, 0.88f))
        uv < 6 -> Color.HSVToColor(floatArrayOf(48f, 0.88f, 0.98f))
        uv < 8 -> Color.HSVToColor(floatArrayOf(27f, 0.78f, 0.98f))
        uv < 11 -> Color.HSVToColor(floatArrayOf(0f, 0.56f, 0.97f))
        else -> Color.HSVToColor(floatArrayOf(272f, 0.48f, 0.98f))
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

    fun pressureDelta(r: WeatherReport): Double {
        val h0 = r.hourly.firstOrNull()?.pressure ?: r.pressure
        val h3 = r.hourly.getOrNull(3)?.pressure ?: r.hourly.lastOrNull()?.pressure ?: h0
        return h3 - h0
    }

    fun pressureTrend(r: WeatherReport): PressureTrend {
        val d = pressureDelta(r)
        return when {
            d >= 2.5 -> PressureTrend.RISING_FAST
            d >= 0.8 -> PressureTrend.RISING
            d <= -2.5 -> PressureTrend.FALLING_FAST
            d <= -0.8 -> PressureTrend.FALLING
            else -> PressureTrend.STEADY
        }
    }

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

    /** Finds the most comfortable 2-hour outdoor activity window in the next 16 hours. */
    fun bestOutdoorWindow(r: WeatherReport): OutdoorWindow? {
        val horizon = r.hourly.take(18)
        if (horizon.size < 2) return null
        fun comfort(h: HourPoint): Int {
            val tempPenalty = abs(h.feels - 21.5) * 3.0
            val rainPenalty = h.precipProb * 0.7 + h.precipMm * 15.0
            val windPenalty = (h.windKmh - 18.0).coerceAtLeast(0.0) * 1.4
            val stormPenalty = if (sky(h.code) == Sky.STORM) 45.0 else 0.0
            val nightBias = if (h.isDay) 0.0 else 8.0
            return (100.0 - tempPenalty - rainPenalty - windPenalty - stormPenalty - nightBias).roundToInt().coerceIn(0, 100)
        }
        var bestIdx = 0
        var bestScore = -1
        for (i in 0 until horizon.size - 1) {
            val avg = (comfort(horizon[i]) + comfort(horizon[i + 1])) / 2
            if (avg > bestScore) {
                bestScore = avg
                bestIdx = i
            }
        }
        if (bestScore < 35) return null
        val start = horizon[bestIdx].time
        val end = horizon[bestIdx + 1].time.plusHours(1)
        return OutdoorWindow(start, end, bestScore, "${horizon[bestIdx].temp.roundToInt()}° avg comfort")
    }

    /** Exact daytime span where UV index reaches 3 or higher (sun protection needed). */
    fun uvWindow(r: WeatherReport): Pair<LocalDateTime, LocalDateTime>? {
        val today = r.updated.toLocalDate()
        val risky = r.hourly.filter { it.time.toLocalDate() == today && it.uv >= 3.0 }
        if (risky.isEmpty()) return null
        return risky.first().time to risky.last().time.plusHours(1)
    }

    fun dayOverDayDelta(r: WeatherReport): Double? {
        val d0 = r.daily.getOrNull(0) ?: return null
        val d1 = r.daily.getOrNull(1) ?: return null
        return d1.max - d0.max
    }

    /** Crisp 1-line atmospheric highlight shown in the Hero section. */
    fun smartSummaryLine(r: WeatherReport, tempDeltaStr: (Double) -> String = { "${it.roundToInt()}°" }): String {
        val nowRain = r.nowcast.take(16)
        val firstWet = nowRain.indexOfFirst { it >= 0.1 }
        if (r.precipNowMm >= 0.2 || (firstWet in 0..1)) {
            val dryAt = nowRain.indexOfFirst { it < 0.1 }
            if (dryAt > 1) return "Rain tapering in ~${dryAt * 15} min"
            return "Active precipitation • ${"%.1f".format(Locale.US, r.precipNowMm)} mm/h"
        }
        if (firstWet in 2..12) return "Rain likely in ~${firstWet * 15} min"
        val trend = pressureTrend(r)
        if (trend == PressureTrend.FALLING_FAST) return "Pressure dropping rapidly • Storm watch"
        val delta = dayOverDayDelta(r)
        if (delta != null && abs(delta) >= 2.0) {
            val dir = if (delta > 0) "warmer" else "cooler"
            return "${tempDeltaStr(abs(delta))} $dir tomorrow • Pressure ${trend.label.lowercase()}"
        }
        val win = bestOutdoorWindow(r)
        if (win != null && win.score >= 70) {
            val fmt = DateTimeFormatter.ofPattern("ha", Locale.getDefault())
            return "Best outdoor window ${win.start.format(fmt).lowercase()}–${win.end.format(fmt).lowercase()}"
        }
        return "Pressure ${trend.label.lowercase()} ${trend.arrow} • Visibility ${"%.0f".format(Locale.US, r.visibilityKm)} km"
    }

    /** Jarvis extras: scored lifestyle insights, 0..100 where higher is better. */
    data class Insight(val title: String, val emoji: String, val score: Int, val verdict: String, val note: String, val bestTime: String = "")

    fun insights(r: WeatherReport): List<Insight> {
        val rainSoon = r.hourly.take(6).maxOfOrNull { it.precipProb } ?: 0
        val aqi = r.air?.aqi ?: 40
        val heat = abs(r.feels - 22)
        val run = (100 - heat * 4 - aqi * 0.3 - rainSoon * 0.5 - (r.windKmh - 15).coerceAtLeast(0.0)).roundToInt().coerceIn(0, 100)
        val car = (100 - rainSoon * 1.2 - (r.daily.getOrNull(1)?.precipProb ?: 0) * 0.5).roundToInt().coerceIn(0, 100)
        val laundry = (100 - r.humidity * 0.6 - rainSoon * 0.8 + (r.windKmh.coerceAtMost(20.0)) * 0.8).roundToInt().coerceIn(0, 100)
        val stars = if (r.isDay) (100 - (r.hourly.dropWhile { it.isDay }.firstOrNull()?.let { it.precipProb * 0.5 } ?: 20.0) - r.cloudCover * 0.6 - moonIllumination(moonPhase(r.updated.toLocalDate())) * 0.2).roundToInt().coerceIn(0, 100)
        else (100 - r.cloudCover - moonIllumination(moonPhase(r.updated.toLocalDate())) * 0.25).roundToInt().coerceIn(0, 100)
        val drive = (100 - (10 - r.visibilityKm).coerceAtLeast(0.0) * 8 - rainSoon * 0.4 - if (r.sky == Sky.STORM) 30 else 0).roundToInt().coerceIn(0, 100)
        val cycle = (100 - heat * 3.2 - aqi * 0.25 - rainSoon * 0.6 - (r.windGustKmh - 22).coerceAtLeast(0.0) * 1.2).roundToInt().coerceIn(0, 100)
        val win = bestOutdoorWindow(r)
        val hFmt = DateTimeFormatter.ofPattern("ha", Locale.getDefault())
        val winTag = win?.let { "${it.start.format(hFmt).lowercase()}–${it.end.format(hFmt).lowercase()}" } ?: ""
        val nightSlot = r.hourly.firstOrNull { !it.isDay && it.precipProb < 25 }?.time?.format(hFmt)?.lowercase() ?: ""
        fun v(s: Int) = when { s >= 75 -> "Great"; s >= 50 -> "Okay"; s >= 25 -> "Poor"; else -> "Avoid" }
        return listOf(
            Insight("Running", "\uD83C\uDFC3", run, v(run), "Comfort (${r.feels.roundToInt()}° feels-like), AQI, wind (${r.windKmh.roundToInt()} km/h) and short-term rain.", winTag),
            Insight("Cycling", "\uD83D\uDEB4", cycle, v(cycle), "Evaluates crosswind gusts (${r.windGustKmh.roundToInt()} km/h), air quality and road dryness.", winTag),
            Insight("Driving", "\uD83D\uDE97", drive, v(drive), "Visibility (${"%.1f".format(Locale.US, r.visibilityKm)} km), rain intensity and thunderstorm risk."),
            Insight("Car wash", "\uD83E\uDDFD", car, v(car), "Checks rain probability across today and tomorrow so the finish stays spotless."),
            Insight("Drying clothes", "\uD83D\uDC55", laundry, v(laundry), "Low humidity (${r.humidity}%), steady breeze and zero rain dry clothes fastest."),
            Insight("Stargazing", "\u2728", stars, if (r.isDay) "Tonight: ${v(stars)}" else v(stars), "Cloud cover (${r.cloudCover}%) and ${moonIllumination(moonPhase(r.updated.toLocalDate()))}% lunar glare determine sky clarity.", nightSlot)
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

    fun structuredAdvice(r: WeatherReport): List<AdviceItem> {
        val out = mutableListOf<AdviceItem>()
        val rain = r.hourly.take(12).maxOfOrNull { it.precipProb } ?: 0
        out += when {
            r.feels <= 5 -> AdviceItem("\uD83E\uDDE5", "Thermal layers", "Heavy jacket, gloves and a scarf for ${r.feels.roundToInt()}° feels-like.", 2)
            r.feels <= 14 -> AdviceItem("\uD83E\uDDE5", "Warm outer layer", "Wear a light jacket or sweater.", 1)
            r.feels <= 24 -> AdviceItem("\uD83D\uDC55", "Comfortable fit", "Light breathable clothing is ideal.", 0)
            r.feels <= 31 -> AdviceItem("\uD83D\uDCA7", "Light & hydrated", "Breathable cotton and carry water.", 1)
            else -> AdviceItem("\uD83C\uDF21", "Heat protection", "Stay in shade and hydrate often.", 3)
        }
        if (rain >= 40) out += AdviceItem("\u2602", "Carry an umbrella", "Up to $rain% chance of rain in the next 12 hours.", 2)
        if (r.uv >= 6) out += AdviceItem("\uD83D\uDD76", "SPF 30+ & shades", "UV reaches ${r.uv.roundToInt()} (${uvLabel(r.uv).lowercase()}).", 2)
        val aqi = r.air?.aqi
        if (aqi != null && aqi > 100) out += AdviceItem("\uD83D\uDE37", "Mask outdoors", "AQI is $aqi (${aqiLabel(aqi).lowercase()}). Keep windows shut.", 2)
        if (r.visibilityKm < 2) out += AdviceItem("\uD83D\uDE97", "Fog lights on", "Visibility dropped to ${"%.1f".format(Locale.US, r.visibilityKm)} km.", 2)
        if (r.windGustKmh > 45) out += AdviceItem("\uD83D\uDCA8", "Strong gusts", "Gusts up to ${r.windGustKmh.roundToInt()} km/h; secure loose items.", 1)
        if (r.humidity > 85 && r.temp > 24) out += AdviceItem("\uD83D\uDCA6", "Muggy air", "High humidity (${r.humidity}%) increases heat index.", 1)
        return out
    }

    /** What to wear / bring. */
    fun advice(r: WeatherReport): List<String> = structuredAdvice(r).map {
        if (it.iconKey == "\uD83D\uDC55" || it.iconKey == "\uD83E\uDDE5" || it.iconKey == "\uD83D\uDCA7" || it.iconKey == "\uD83C\uDF21") it.detail
        else "${it.title}: ${it.detail}"
    }

    fun briefing(r: WeatherReport): String {
        val t = r.today
        val hi = t?.max?.roundToInt()
        val lo = t?.min?.roundToInt()
        val rain = r.hourly.take(12).maxOfOrNull { it.precipProb } ?: 0
        val trend = pressureTrend(r)
        return buildString {
            append("It is ${r.temp.roundToInt()}° and ${describe(r.code).lowercase()} in ${r.city}")
            if (hi != null && lo != null) append(", with a high of $hi° and a low of $lo°")
            append(". ")
            append(if (rain >= 50) "Rain is likely later ($rain%). " else if (rain >= 25) "A small chance of rain ($rain%). " else "Dry skies expected. ")
            if (trend == PressureTrend.FALLING_FAST || trend == PressureTrend.RISING_FAST) append("${trend.hint} ")
            r.air?.let { append("Air quality is ${aqiLabel(it.aqi).lowercase()} (AQI ${it.aqi}).") }
        }.trim()
    }
}

data class GeoPlace(val name: String, val admin: String, val country: String, val lat: Double, val lon: Double) {
    val label get() = listOf(name, admin, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
}

object WeatherRepository {
    private const val TAG = "WeatherRepository"
    private val http = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME

    private fun get(url: String): JSONObject? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()?.let(::JSONObject)
        }
    } catch (e: Exception) {
        Log.w(TAG, "GET failed: ${e.message}"); null
    }

    private fun JSONArray?.d(i: Int, def: Double = 0.0) = if (this == null || i !in 0 until length() || isNull(i)) def else optDouble(i, def)
    private fun JSONArray?.i(i: Int, def: Int = 0) = if (this == null || i !in 0 until length() || isNull(i)) def else optInt(i, def)
    private fun JSONArray?.l(i: Int, def: Long = 0L) = if (this == null || i !in 0 until length() || isNull(i)) def else optLong(i, def)

    /** Full forecast + air quality for a coordinate fetched concurrently. Returns null when offline. */
    suspend fun fetch(lat: Double, lon: Double, city: String): WeatherReport? = withContext(Dispatchers.IO) {
        coroutineScope {
            val fcDeferred = async {
                get(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,weather_code,cloud_cover,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m" +
                        "&hourly=temperature_2m,apparent_temperature,precipitation_probability,precipitation,weather_code,wind_speed_10m,wind_direction_10m,is_day,visibility,dew_point_2m,uv_index,relative_humidity_2m,pressure_msl,cloud_cover" +
                        "&minutely_15=precipitation&forecast_minutely_15=24" +
                        "&daily=weather_code,temperature_2m_max,temperature_2m_min,apparent_temperature_max,apparent_temperature_min,sunrise,sunset,uv_index_max,precipitation_sum,precipitation_probability_max,precipitation_hours,wind_speed_10m_max,wind_gusts_10m_max,daylight_duration,sunshine_duration" +
                        "&forecast_days=10&timezone=auto"
                )
            }
            val aqDeferred = async {
                get(
                    "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon" +
                        "&current=us_aqi,pm10,pm2_5,carbon_monoxide,nitrogen_dioxide,sulphur_dioxide,ozone&hourly=us_aqi&forecast_days=2&timezone=auto"
                )
            }
            val fc = fcDeferred.await() ?: return@coroutineScope null
            val aqJson = aqDeferred.await()
            parseReport(fc, aqJson, lat, lon, city)
        }
    }

    /** Pure JSON parser exposed for direct unit testing. */
    internal fun parseReport(fc: JSONObject, aqJson: JSONObject?, lat: Double, lon: Double, city: String): WeatherReport? {
        return try {
            val c = fc.getJSONObject("current")
            val h = fc.getJSONObject("hourly")
            val dly = fc.getJSONObject("daily")
            val times = h.getJSONArray("time")
            val now = LocalDateTime.parse(c.getString("time"), ISO)
            val temps = h.optJSONArray("temperature_2m")
            val feels = h.optJSONArray("apparent_temperature")
            val probs = h.optJSONArray("precipitation_probability")
            val precs = h.optJSONArray("precipitation")
            val codes = h.optJSONArray("weather_code")
            val winds = h.optJSONArray("wind_speed_10m")
            val windDirs = h.optJSONArray("wind_direction_10m")
            val isDays = h.optJSONArray("is_day")
            val hums = h.optJSONArray("relative_humidity_2m")
            val uvs = h.optJSONArray("uv_index")
            val pressures = h.optJSONArray("pressure_msl")
            val clouds = h.optJSONArray("cloud_cover")

            val hour = (0 until times.length()).map { i ->
                HourPoint(
                    time = LocalDateTime.parse(times.getString(i), ISO),
                    temp = temps.d(i),
                    feels = feels.d(i),
                    precipProb = probs.i(i),
                    precipMm = precs.d(i),
                    code = codes.i(i),
                    windKmh = winds.d(i),
                    isDay = isDays.i(i, 1) == 1,
                    windDeg = windDirs.i(i, c.optInt("wind_direction_10m", 0)),
                    humidity = hums.i(i, c.optInt("relative_humidity_2m", 0)),
                    uv = uvs.d(i, 0.0),
                    pressure = pressures.d(i, c.optDouble("pressure_msl", 1013.0)),
                    cloudCover = clouds.i(i, c.optInt("cloud_cover", 0))
                )
            }
            val startIdx = hour.indexOfLast { !it.time.isAfter(now) }.coerceAtLeast(0)
            val upcoming = hour.drop(startIdx).take(48)
            val curIdx = startIdx.coerceIn(0, (hour.lastIndex).coerceAtLeast(0))
            val vis = h.optJSONArray("visibility").d(curIdx, 10000.0) / 1000.0
            val dew = h.optJSONArray("dew_point_2m").d(curIdx)
            val uvNow = uvs.d(curIdx)

            val dt = dly.getJSONArray("time")
            val dMax = dly.optJSONArray("temperature_2m_max")
            val dMin = dly.optJSONArray("temperature_2m_min")
            val dCode = dly.optJSONArray("weather_code")
            val dProb = dly.optJSONArray("precipitation_probability_max")
            val dSum = dly.optJSONArray("precipitation_sum")
            val dWind = dly.optJSONArray("wind_speed_10m_max")
            val dUv = dly.optJSONArray("uv_index_max")
            val dRise = dly.optJSONArray("sunrise")
            val dSet = dly.optJSONArray("sunset")
            val dFeelsMax = dly.optJSONArray("apparent_temperature_max")
            val dFeelsMin = dly.optJSONArray("apparent_temperature_min")
            val dGustMax = dly.optJSONArray("wind_gusts_10m_max")
            val dPrecHours = dly.optJSONArray("precipitation_hours")
            val dDaylight = dly.optJSONArray("daylight_duration")
            val dSunshine = dly.optJSONArray("sunshine_duration")

            val days = (0 until dt.length()).map { i ->
                val maxT = dMax.d(i)
                val minT = dMin.d(i)
                val windM = dWind.d(i)
                DayPoint(
                    date = LocalDate.parse(dt.getString(i)),
                    max = maxT,
                    min = minT,
                    code = dCode.i(i),
                    precipProb = dProb.i(i),
                    precipMm = dSum.d(i),
                    windMaxKmh = windM,
                    uvMax = dUv.d(i),
                    sunrise = dRise?.optString(i, "")?.takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) },
                    sunset = dSet?.optString(i, "")?.takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) },
                    feelsMax = dFeelsMax.d(i, maxT),
                    feelsMin = dFeelsMin.d(i, minT),
                    windGustMaxKmh = dGustMax.d(i, windM),
                    precipHours = dPrecHours.d(i, 0.0),
                    daylightSec = dDaylight.l(i, 0L),
                    sunshineSec = dSunshine.l(i, 0L)
                )
            }
            val trend: List<Int> = try {
                val ah = aqJson?.optJSONObject("hourly")
                val at = ah?.optJSONArray("time"); val av = ah?.optJSONArray("us_aqi")
                if (at == null || av == null) emptyList() else {
                    val from = (0 until at.length()).indexOfLast { !LocalDateTime.parse(at.getString(it), ISO).isAfter(now) }.coerceAtLeast(0)
                    (from until minOf(from + 24, av.length())).map { av.i(it) }
                }
            } catch (_: Exception) { emptyList() }
            val air = aqJson?.optJSONObject("current")?.let { a ->
                AirQuality(
                    a.optInt("us_aqi", 0), a.optDouble("pm2_5", 0.0), a.optDouble("pm10", 0.0),
                    a.optDouble("ozone", 0.0), a.optDouble("nitrogen_dioxide", 0.0),
                    a.optDouble("sulphur_dioxide", 0.0), a.optDouble("carbon_monoxide", 0.0), trend
                )
            }
            val nowcast: List<Double> = try {
                fc.optJSONObject("minutely_15")?.optJSONArray("precipitation")?.let { a -> (0 until a.length()).map { a.d(it) } } ?: emptyList()
            } catch (_: Exception) { emptyList() }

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

/** Lightweight persistence cache so Jarvis Weather opens instantly and survives offline restarts. */
object WeatherCache {
    private const val PREF_KEY = "cached_report_v2"
    private const val PREF_AT = "cached_report_at_ms"
    private val ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME

    const val EXTRA_PREVIEW_TEMP = "preview_temp"
    const val EXTRA_PREVIEW_CONDITION = "preview_condition"
    const val EXTRA_PREVIEW_CITY = "preview_city"
    const val EXTRA_PREVIEW_SKY = "preview_sky"

    fun save(ctx: Context, report: WeatherReport) {
        runCatching {
            val p = ctx.getSharedPreferences("jarvis_weather", Context.MODE_PRIVATE)
            p.edit()
                .putString(PREF_KEY, toJson(report).toString())
                .putLong(PREF_AT, System.currentTimeMillis())
                .apply()
        }
    }

    fun load(ctx: Context): Pair<WeatherReport, Long>? = runCatching {
        val p = ctx.getSharedPreferences("jarvis_weather", Context.MODE_PRIVATE)
        val raw = p.getString(PREF_KEY, null) ?: return@runCatching null
        val at = p.getLong(PREF_AT, 0L)
        val r = fromJson(JSONObject(raw)) ?: return@runCatching null
        r to at
    }.getOrNull()

    fun toJson(r: WeatherReport): JSONObject = JSONObject().apply {
        put("city", r.city)
        put("lat", r.lat)
        put("lon", r.lon)
        put("updated", r.updated.format(ISO))
        put("temp", r.temp)
        put("feels", r.feels)
        put("code", r.code)
        put("isDay", r.isDay)
        put("humidity", r.humidity)
        put("dewPoint", r.dewPoint)
        put("pressure", r.pressure)
        put("windKmh", r.windKmh)
        put("windGustKmh", r.windGustKmh)
        put("windDeg", r.windDeg)
        put("cloudCover", r.cloudCover)
        put("visibilityKm", r.visibilityKm)
        put("uv", r.uv)
        put("precipNowMm", r.precipNowMm)
        r.sunrise?.let { put("sunrise", it.format(ISO)) }
        r.sunset?.let { put("sunset", it.format(ISO)) }
        put("hourly", JSONArray().apply {
            r.hourly.forEach { h ->
                put(JSONObject().apply {
                    put("t", h.time.format(ISO)); put("tp", h.temp); put("fl", h.feels)
                    put("pp", h.precipProb); put("pm", h.precipMm); put("cd", h.code)
                    put("wk", h.windKmh); put("id", h.isDay); put("wd", h.windDeg)
                    put("hm", h.humidity); put("uv", h.uv); put("pr", h.pressure); put("cc", h.cloudCover)
                })
            }
        })
        put("daily", JSONArray().apply {
            r.daily.forEach { d ->
                put(JSONObject().apply {
                    put("dt", d.date.toString()); put("mx", d.max); put("mn", d.min)
                    put("cd", d.code); put("pp", d.precipProb); put("pm", d.precipMm)
                    put("wk", d.windMaxKmh); put("uv", d.uvMax)
                    d.sunrise?.let { put("sr", it.format(ISO)) }
                    d.sunset?.let { put("ss", it.format(ISO)) }
                    put("fx", d.feelsMax); put("fn", d.feelsMin); put("gk", d.windGustMaxKmh)
                    put("ph", d.precipHours); put("dl", d.daylightSec); put("sn", d.sunshineSec)
                })
            }
        })
        r.air?.let { a ->
            put("air", JSONObject().apply {
                put("aqi", a.aqi); put("pm25", a.pm25); put("pm10", a.pm10)
                put("o3", a.o3); put("no2", a.no2); put("so2", a.so2); put("co", a.co)
                put("trend", JSONArray(a.trend))
            })
        }
        put("nowcast", JSONArray(r.nowcast))
    }

    fun fromJson(o: JSONObject): WeatherReport? = try {
        val hArr = o.optJSONArray("hourly") ?: JSONArray()
        val hourly = (0 until hArr.length()).map { i ->
            val h = hArr.getJSONObject(i)
            HourPoint(
                time = LocalDateTime.parse(h.getString("t"), ISO),
                temp = h.getDouble("tp"), feels = h.getDouble("fl"),
                precipProb = h.optInt("pp"), precipMm = h.optDouble("pm"),
                code = h.optInt("cd"), windKmh = h.optDouble("wk"), isDay = h.optBoolean("id", true),
                windDeg = h.optInt("wd"), humidity = h.optInt("hm"),
                uv = h.optDouble("uv"), pressure = h.optDouble("pr", 1013.0), cloudCover = h.optInt("cc")
            )
        }
        val dArr = o.optJSONArray("daily") ?: JSONArray()
        val daily = (0 until dArr.length()).map { i ->
            val d = dArr.getJSONObject(i)
            DayPoint(
                date = LocalDate.parse(d.getString("dt")),
                max = d.getDouble("mx"), min = d.getDouble("mn"),
                code = d.optInt("cd"), precipProb = d.optInt("pp"), precipMm = d.optDouble("pm"),
                windMaxKmh = d.optDouble("wk"), uvMax = d.optDouble("uv"),
                sunrise = d.optString("sr", "").takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) },
                sunset = d.optString("ss", "").takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) },
                feelsMax = d.optDouble("fx", d.getDouble("mx")), feelsMin = d.optDouble("fn", d.getDouble("mn")),
                windGustMaxKmh = d.optDouble("gk", d.optDouble("wk")), precipHours = d.optDouble("ph"),
                daylightSec = d.optLong("dl"), sunshineSec = d.optLong("sn")
            )
        }
        val air = o.optJSONObject("air")?.let { a ->
            val tr = a.optJSONArray("trend")
            val trend = if (tr == null) emptyList() else (0 until tr.length()).map { tr.optInt(it) }
            AirQuality(a.optInt("aqi"), a.optDouble("pm25"), a.optDouble("pm10"), a.optDouble("o3"), a.optDouble("no2"), a.optDouble("so2"), a.optDouble("co"), trend)
        }
        val ncArr = o.optJSONArray("nowcast")
        val nowcast = if (ncArr == null) emptyList() else (0 until ncArr.length()).map { ncArr.optDouble(it) }
        WeatherReport(
            city = o.optString("city"),
            lat = o.getDouble("lat"),
            lon = o.getDouble("lon"),
            updated = LocalDateTime.parse(o.getString("updated"), ISO),
            temp = o.getDouble("temp"), feels = o.getDouble("feels"),
            code = o.optInt("code"), isDay = o.optBoolean("isDay", true),
            humidity = o.optInt("humidity"), dewPoint = o.optDouble("dewPoint"),
            pressure = o.optDouble("pressure", 1013.0), windKmh = o.optDouble("windKmh"),
            windGustKmh = o.optDouble("windGustKmh"), windDeg = o.optInt("windDeg"),
            cloudCover = o.optInt("cloudCover"), visibilityKm = o.optDouble("visibilityKm", 10.0),
            uv = o.optDouble("uv"), precipNowMm = o.optDouble("precipNowMm"),
            sunrise = o.optString("sunrise", "").takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) },
            sunset = o.optString("sunset", "").takeIf { it.isNotEmpty() }?.let { LocalDateTime.parse(it, ISO) },
            hourly = hourly, daily = daily, air = air, nowcast = nowcast
        )
    } catch (e: Exception) {
        Log.w("WeatherCache", "Cache parse failed: ${e.message}")
        null
    }
}
