package com.jarvis.assistant.util

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.weather.WeatherSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

data class WeatherData(
    val temperature: String,
    val condition: String,
    val details: String,
    val iconResId: Int,
    val cityName: String,
    val aqi: Int? = null,
    val humidityPct: Int = 0,
    val windKmh: Int = 0,
    val uv: Int = 0,
    val sky: Sky = Sky.CLEAR,
    val lat: Double? = null,
    val lon: Double? = null,
    val tempC: Double = 0.0,
    val feelsC: Double = 0.0,
    val minC: Double = 0.0,
    val maxC: Double = 0.0,
    val windValue: String = "$windKmh",
    val windLabel: String = "km/h wind"
)

object LocationWeatherHelper {

    private const val TAG = "LocationWeatherHelper"
    private val httpClient = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @SuppressLint("MissingPermission")
    suspend fun fetchWeather(context: Context): WeatherData? = withContext(Dispatchers.IO) {
        if (!PermissionHelper.hasLocationPermission(context)) {
            Log.w(TAG, "Location permission not granted")
            return@withContext null
        }

        val location = getBestLocation(context)
        if (location == null) {
            Log.w(TAG, "No device location available; refusing to show weather for a hard-coded location")
            return@withContext null
        }
        val lat = location.latitude
        val lon = location.longitude

        val cityName = resolveCityName(context, lat, lon)
        fetchOpenMeteoWeather(context, lat, lon, cityName)
    }

    /** Re-formats an existing [WeatherData] snapshot with the user's current [WeatherSettings] units. */
    fun formatForSettings(context: Context, w: WeatherData): WeatherData {
        val cfg = WeatherSettings(context)
        val unitSym = if (cfg.fahrenheit) "\u00B0F" else "\u00B0C"
        val speedParts = cfg.speed(w.windKmh.toDouble()).split(" ", limit = 2)
        val wVal = speedParts.getOrElse(0) { "${w.windKmh}" }
        val wUnit = speedParts.getOrElse(1) { "km/h" } + " wind"
        return w.copy(
            temperature = "${cfg.temp(w.tempC)}$unitSym",
            details = "Feels ${cfg.tempStr(w.feelsC)} \u2022 H ${cfg.tempStr(w.maxC)} \u2022 L ${cfg.tempStr(w.minC)}",
            windValue = wVal,
            windLabel = wUnit
        )
    }

    /** Device coordinates + city name for the full Jarvis Weather screen; null without permission/location. */
    suspend fun currentPlace(context: Context): Triple<Double, Double, String>? = withContext(Dispatchers.IO) {
        if (!PermissionHelper.hasLocationPermission(context)) return@withContext null
        val loc = getBestLocation(context) ?: return@withContext null
        Triple(loc.latitude, loc.longitude, resolveCityName(context, loc.latitude, loc.longitude))
    }

    @SuppressLint("MissingPermission")
    private suspend fun getBestLocation(context: Context): Location? {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null

        // 1. Check last known location from GPS, Network, and Passive
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )

        var bestLocation: Location? = null
        for (provider in providers) {
            try {
                if (locationManager.isProviderEnabled(provider)) {
                    val loc = locationManager.getLastKnownLocation(provider)
                    if (loc != null) {
                        if (bestLocation == null || loc.time > bestLocation.time) {
                            bestLocation = loc
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error querying provider $provider: ${e.message}")
            }
        }

        // If last known location is fresh enough (within 15 minutes), use it immediately
        val fifteenMinutesAgo = System.currentTimeMillis() - 15 * 60 * 1000
        if (bestLocation != null && bestLocation.time > fifteenMinutesAgo) {
            return bestLocation
        }

        // 2. Request a quick single location update with 4-second timeout
        val freshLocation = withTimeoutOrNull(4000L) {
            suspendCoroutine<Location?> { cont ->
                try {
                    val request = LocationRequestCompat.Builder(1000L)
                        .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
                        .setMaxUpdates(1)
                        .build()

                    val listener = object : LocationListenerCompat {
                        override fun onLocationChanged(loc: Location) {
                            try {
                                LocationManagerCompat.removeUpdates(locationManager, this)
                            } catch (_: Exception) {}
                            cont.resume(loc)
                        }
                    }

                    val provider = if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        LocationManager.NETWORK_PROVIDER
                    } else if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        LocationManager.GPS_PROVIDER
                    } else {
                        null
                    }

                    if (provider != null) {
                        LocationManagerCompat.requestLocationUpdates(locationManager, provider, request, listener, Looper.getMainLooper())
                    } else {
                        cont.resume(null)
                    }
                } catch (e: Exception) {
                    cont.resume(null)
                }
            }
        }

        return freshLocation ?: bestLocation
    }

    private fun resolveCityName(context: Context, lat: Double, lon: Double): String {
        return try {
            val geocoder = Geocoder(context, Locale.getDefault())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val addresses = geocoder.getFromLocation(lat, lon, 1)
                addresses?.firstOrNull()?.let {
                    it.locality ?: it.subAdminArea ?: it.adminArea ?: "My Location"
                } ?: "My Location"
            } else {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(lat, lon, 1)
                addresses?.firstOrNull()?.let {
                    it.locality ?: it.subAdminArea ?: it.adminArea ?: "My Location"
                } ?: "My Location"
            }
        } catch (e: Exception) {
            Log.w(TAG, "Geocoder failed: ${e.message}")
            "My Location"
        }
    }

    private fun fetchOpenMeteoWeather(context: Context, lat: Double, lon: Double, cityName: String): WeatherData? {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min,uv_index_max&timezone=auto"
        val request = Request.Builder().url(url).build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val json = JSONObject(body)

                val current = json.getJSONObject("current")
                val temp = current.getDouble("temperature_2m")
                val feelsLike = current.getDouble("apparent_temperature")
                val humidity = current.getInt("relative_humidity_2m")
                val code = current.getInt("weather_code")

                val daily = json.optJSONObject("daily")
                val maxTemp = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, temp) ?: temp
                val minTemp = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, temp) ?: temp

                val (condText, iconRes) = getWeatherCondition(code)
                val wind = current.optDouble("wind_speed_10m", 0.0)
                val uv = daily?.optJSONArray("uv_index_max")?.optDouble(0, 0.0) ?: 0.0
                val aqi = try {
                    val aq = Request.Builder().url("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi").build()
                    httpClient.newCall(aq).execute().use { r ->
                        if (r.isSuccessful) r.body?.string()?.let { JSONObject(it).optJSONObject("current")?.optInt("us_aqi", -1) }?.takeIf { it >= 0 } else null
                    }
                } catch (e: Exception) { null }

                val conditionStr = "$condText \u2022 $cityName"
                val raw = WeatherData(
                    temperature = "${Math.round(temp)}\u00B0C",
                    condition = conditionStr,
                    details = "Feels ${Math.round(feelsLike)}\u00B0 \u2022 H ${Math.round(maxTemp)}\u00B0 \u2022 L ${Math.round(minTemp)}\u00B0",
                    iconResId = iconRes,
                    cityName = cityName,
                    aqi = aqi,
                    humidityPct = humidity,
                    windKmh = Math.round(wind).toInt(),
                    uv = Math.round(uv).toInt(),
                    sky = WeatherText.sky(code),
                    lat = lat,
                    lon = lon,
                    tempC = temp,
                    feelsC = feelsLike,
                    minC = minTemp,
                    maxC = maxTemp
                )
                formatForSettings(context, raw)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch weather from Open-Meteo: ${e.message}")
            null
        }
    }

    private fun getWeatherCondition(code: Int): Pair<String, Int> {
        return when (code) {
            0 -> "Clear Sky" to R.drawable.ic_weather_sun
            1 -> "Mainly Clear" to R.drawable.ic_weather_sun
            2 -> "Partly Cloudy" to R.drawable.ic_weather_cloud
            3 -> "Overcast" to R.drawable.ic_weather_cloud
            45, 48 -> "Foggy" to R.drawable.ic_weather_cloud
            51, 53, 55 -> "Drizzle" to R.drawable.ic_weather_rain
            56, 57 -> "Freezing Drizzle" to R.drawable.ic_weather_rain
            61, 63, 65 -> "Rain" to R.drawable.ic_weather_rain
            66, 67 -> "Freezing Rain" to R.drawable.ic_weather_rain
            71, 73, 75, 77 -> "Snow" to R.drawable.ic_weather_cloud
            80, 81, 82 -> "Rain Showers" to R.drawable.ic_weather_rain
            85, 86 -> "Snow Showers" to R.drawable.ic_weather_cloud
            95, 96, 99 -> "Thunderstorm" to R.drawable.ic_weather_thunder
            else -> "Clear" to R.drawable.ic_weather_sun
        }
    }
}
