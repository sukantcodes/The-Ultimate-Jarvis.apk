package com.jarvis.assistant.util

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherReportTest {

    private fun sampleReport(
        now: LocalDateTime = LocalDateTime.of(2026, 6, 15, 10, 0),
        hourlyPressures: List<Double> = listOf(1012.0, 1013.0, 1014.0, 1015.5),
        nowcast: List<Double> = listOf(0.0, 0.0, 0.6, 1.4, 0.0),
        precipNowMm: Double = 0.0
    ): WeatherReport {
        val hourly = (0 until 12).map { idx ->
            HourPoint(
                time = now.plusHours(idx.toLong()),
                temp = 22.0 + idx * 0.4,
                feels = 22.0 + idx * 0.3,
                precipProb = if (idx in 4..5) 60 else 5,
                precipMm = if (idx in 4..5) 1.5 else 0.0,
                code = if (idx in 4..5) 61 else 0,
                windKmh = 10.0,
                isDay = idx in 0..8,
                windDeg = 180,
                humidity = 52,
                uv = if (idx in 1..5) 6.5 else 1.0,
                pressure = hourlyPressures.getOrElse(idx) { hourlyPressures.last() },
                cloudCover = 15
            )
        }
        val daily = listOf(
            DayPoint(
                date = now.toLocalDate(),
                max = 28.0,
                min = 18.0,
                code = 0,
                precipProb = 15,
                precipMm = 0.0,
                windMaxKmh = 16.0,
                uvMax = 7.5,
                sunrise = now.withHour(5).withMinute(30),
                sunset = now.withHour(19).withMinute(15),
                feelsMax = 29.0,
                feelsMin = 17.5,
                windGustMaxKmh = 24.0,
                precipHours = 0.5,
                daylightSec = 49500L,
                sunshineSec = 38000L
            ),
            DayPoint(
                date = now.toLocalDate().plusDays(1),
                max = 31.5,
                min = 20.0,
                code = 2,
                precipProb = 10,
                precipMm = 0.0,
                windMaxKmh = 14.0,
                uvMax = 8.0,
                sunrise = now.plusDays(1).withHour(5).withMinute(30),
                sunset = now.plusDays(1).withHour(19).withMinute(16)
            )
        )
        return WeatherReport(
            city = "Bengaluru",
            lat = 12.9716,
            lon = 77.5946,
            updated = now,
            temp = 24.4,
            feels = 24.9,
            code = 1,
            isDay = true,
            humidity = 55,
            dewPoint = 14.5,
            pressure = 1012.0,
            windKmh = 12.0,
            windGustKmh = 21.0,
            windDeg = 225,
            cloudCover = 20,
            visibilityKm = 12.0,
            uv = 6.2,
            precipNowMm = precipNowMm,
            sunrise = daily[0].sunrise,
            sunset = daily[0].sunset,
            hourly = hourly,
            daily = daily,
            air = AirQuality(
                aqi = 42,
                pm25 = 10.2,
                pm10 = 18.4,
                o3 = 36.0,
                no2 = 14.0,
                so2 = 4.5,
                co = 240.0,
                trend = listOf(42, 44, 48, 50, 45)
            ),
            nowcast = nowcast
        )
    }

    @Test
    fun parseReport_parsesFullOpenMeteoAndAirQualityPayloads() {
        val fc = JSONObject().apply {
            put("current", JSONObject().apply {
                put("time", "2026-06-15T10:00")
                put("temperature_2m", 25.6)
                put("apparent_temperature", 26.2)
                put("relative_humidity_2m", 58)
                put("weather_code", 2)
                put("is_day", 1)
                put("pressure_msl", 1013.4)
                put("wind_speed_10m", 14.2)
                put("wind_gusts_10m", 23.5)
                put("wind_direction_10m", 210)
                put("cloud_cover", 35)
                put("precipitation", 0.0)
            })
            put("hourly", JSONObject().apply {
                put("time", JSONArray(listOf("2026-06-15T10:00", "2026-06-15T11:00", "2026-06-15T12:00", "2026-06-15T13:00")))
                put("temperature_2m", JSONArray(listOf(25.6, 26.8, 27.9, 28.4)))
                put("apparent_temperature", JSONArray(listOf(26.2, 27.1, 28.0, 28.5)))
                put("precipitation_probability", JSONArray(listOf(10, 15, 25, 40)))
                put("precipitation", JSONArray(listOf(0.0, 0.0, 0.2, 0.8)))
                put("weather_code", JSONArray(listOf(2, 2, 3, 61)))
                put("wind_speed_10m", JSONArray(listOf(14.2, 15.0, 16.5, 18.0)))
                put("wind_direction_10m", JSONArray(listOf(210, 215, 220, 225)))
                put("is_day", JSONArray(listOf(1, 1, 1, 1)))
                put("visibility", JSONArray(listOf(15000.0, 15000.0, 12000.0, 9000.0)))
                put("dew_point_2m", JSONArray(listOf(16.0, 16.1, 16.4, 17.0)))
                put("uv_index", JSONArray(listOf(5.8, 7.1, 8.2, 7.4)))
                put("relative_humidity_2m", JSONArray(listOf(58, 56, 55, 62)))
                put("pressure_msl", JSONArray(listOf(1013.4, 1012.8, 1011.9, 1010.2)))
                put("cloud_cover", JSONArray(listOf(35, 45, 70, 85)))
            })
            put("minutely_15", JSONObject().apply {
                put("precipitation", JSONArray(listOf(0.0, 0.0, 0.3, 0.9)))
            })
            put("daily", JSONObject().apply {
                put("time", JSONArray(listOf("2026-06-15")))
                put("temperature_2m_max", JSONArray(listOf(29.0)))
                put("temperature_2m_min", JSONArray(listOf(19.5)))
                put("weather_code", JSONArray(listOf(61)))
                put("precipitation_probability_max", JSONArray(listOf(40)))
                put("precipitation_sum", JSONArray(listOf(1.0)))
                put("wind_speed_10m_max", JSONArray(listOf(18.0)))
                put("uv_index_max", JSONArray(listOf(8.2)))
                put("sunrise", JSONArray(listOf("2026-06-15T05:52")))
                put("sunset", JSONArray(listOf("2026-06-15T18:47")))
                put("apparent_temperature_max", JSONArray(listOf(30.1)))
                put("apparent_temperature_min", JSONArray(listOf(19.0)))
                put("wind_gusts_10m_max", JSONArray(listOf(28.0)))
                put("precipitation_hours", JSONArray(listOf(2.0)))
                put("daylight_duration", JSONArray(listOf(46500L)))
                put("sunshine_duration", JSONArray(listOf(32000L)))
            })
        }
        val aq = JSONObject().apply {
            put("current", JSONObject().apply {
                put("us_aqi", 54)
                put("pm2_5", 13.5)
                put("pm10", 24.0)
                put("ozone", 48.0)
                put("nitrogen_dioxide", 19.0)
                put("sulphur_dioxide", 6.0)
                put("carbon_monoxide", 310.0)
            })
            put("hourly", JSONObject().apply {
                put("time", JSONArray(listOf("2026-06-15T10:00", "2026-06-15T11:00")))
                put("us_aqi", JSONArray(listOf(54, 58)))
            })
        }

        val parsed = WeatherRepository.parseReport(fc, aq, 12.97, 77.59, "Bengaluru")
        assertNotNull(parsed)
        parsed!!
        assertEquals("Bengaluru", parsed.city)
        assertEquals(25.6, parsed.temp, 0.01)
        assertEquals(15.0, parsed.visibilityKm, 0.01)
        assertEquals(5.8, parsed.uv, 0.01)
        assertEquals(4, parsed.hourly.size)
        assertEquals(1, parsed.daily.size)
        assertEquals(32000L, parsed.daily[0].sunshineSec)
        assertEquals(54, parsed.air?.aqi)
        assertEquals(listOf(54, 58), parsed.air?.trend)
        assertEquals(listOf(0.0, 0.0, 0.3, 0.9), parsed.nowcast)
    }

    @Test
    fun parseReport_returnsNullOnMalformedJson() {
        assertNull(WeatherRepository.parseReport(JSONObject(), null, 0.0, 0.0, "Broken"))
    }

    @Test
    fun weatherCache_roundTripsCompleteReportAcrossPersistence() {
        val ctx = RuntimeEnvironment.getApplication()
        val original = sampleReport()
        WeatherCache.save(ctx, original)
        val loaded = WeatherCache.load(ctx)
        assertNotNull(loaded)
        val restored = loaded!!.first
        assertEquals(original.city, restored.city)
        assertEquals(original.temp, restored.temp, 0.001)
        assertEquals(original.hourly.size, restored.hourly.size)
        assertEquals(original.daily.size, restored.daily.size)
        assertEquals(original.air?.aqi, restored.air?.aqi)
        assertEquals(original.air?.trend, restored.air?.trend)
        assertEquals(original.nowcast, restored.nowcast)
        assertEquals(original.daily[0].sunshineSec, restored.daily[0].sunshineSec)
    }

    @Test
    fun weatherText_computesTrendsWindowsSummaryAndLunarCycles() {
        val risingReport = sampleReport(hourlyPressures = listOf(1010.0, 1011.0, 1012.0, 1013.2))
        assertEquals(PressureTrend.RISING_FAST, WeatherText.pressureTrend(risingReport))

        val fallingReport = sampleReport(hourlyPressures = listOf(1015.0, 1014.0, 1012.5, 1011.5))
        assertEquals(PressureTrend.FALLING_FAST, WeatherText.pressureTrend(fallingReport))

        val win = WeatherText.bestOutdoorWindow(risingReport)
        assertNotNull(win)
        assertTrue(win!!.score >= 70)

        val uvSpan = WeatherText.uvWindow(risingReport)
        assertNotNull(uvSpan)
        assertEquals(11, uvSpan!!.first.hour)

        val rainSummary = WeatherText.smartSummaryLine(risingReport)
        assertTrue(rainSummary.contains("30 min"))

        val moonFull = WeatherText.moonPhase(LocalDate.of(2026, 6, 30))
        assertTrue(moonFull in 0.0..1.0)
        assertTrue(WeatherText.moonIllumination(0.5) >= 99)
        assertEquals(0, WeatherText.moonIllumination(0.0))
    }
}
