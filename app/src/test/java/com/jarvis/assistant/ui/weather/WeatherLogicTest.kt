package com.jarvis.assistant.ui.weather

import android.graphics.Color
import android.view.ContextThemeWrapper
import com.jarvis.assistant.R
import com.jarvis.assistant.util.AirQuality
import com.jarvis.assistant.util.DayPoint
import com.jarvis.assistant.util.HourPoint
import com.jarvis.assistant.util.PollenItem
import com.jarvis.assistant.util.PollenReport
import com.jarvis.assistant.util.WeatherAlert
import com.jarvis.assistant.util.WeatherReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherLogicTest {

    private fun repoFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.first { it.exists() }
    }

    @Test
    fun weatherSettings_handlesUnitsSectionsAndSavedPlaces() {
        val ctx = RuntimeEnvironment.getApplication()
        val cfg = WeatherSettings(ctx)
        cfg.resetLayout()
        cfg.fahrenheit = false
        assertEquals("25\u00B0", cfg.tempStr(25.0))

        cfg.fahrenheit = true
        assertEquals("77\u00B0", cfg.tempStr(25.0))
        assertEquals(18, cfg.tempDelta(10.0))

        cfg.windUnit = 1
        assertTrue(cfg.speed(100.0).endsWith("mph"))
        cfg.pressureUnit = 1
        assertTrue(cfg.pressure(1013.25).endsWith("inHg"))
        cfg.precipInch = true
        assertTrue(cfg.precip(25.4).endsWith("in"))

        // Reordering and visibility
        val originalOrder = cfg.order()
        val second = originalOrder[1]
        cfg.move(second, -1)
        assertEquals(second, cfg.order()[0])
        cfg.setVisible(Section.POLLEN, false)
        assertFalse(Section.POLLEN in cfg.visibleSections())
        cfg.resetLayout()
        assertTrue(Section.POLLEN in cfg.visibleSections())

        // Saved places
        cfg.saved().forEach { cfg.removeSaved(it.name) }
        assertTrue(cfg.toggleSaved("Tokyo", 35.68, 139.77))
        assertTrue(cfg.isSaved("tokyo"))
        assertFalse(cfg.toggleSaved("Tokyo", 35.68, 139.77))
    }

    @Test
    fun weatherTheme_synchronisesAcrossAllJarvisThemeStyles() {
        val app = RuntimeEnvironment.getApplication()
        val cfg = WeatherSettings(app)
        val styles = listOf(
            R.style.Theme_JarvisAssistant_Light,
            R.style.Theme_JarvisAssistant_Dark,
            R.style.Theme_JarvisAssistant_Sunset,
            R.style.Theme_JarvisAssistant_Red,
            R.style.Theme_JarvisAssistant_Crystal
        )
        for (style in styles) {
            val themed = ContextThemeWrapper(app, style)
            for (accIdx in WeatherSettings.ACCENT_NAMES.indices) {
                cfg.accentIndex = accIdx
                val pal = WeatherTheme.palette(themed, cfg)
                assertTrue("Expected opaque accent", Color.alpha(pal.accent) == 255)
                assertEquals(6, WeatherTheme.aqiSpectrumStops(pal).size)
                assertEquals(Color.WHITE, pal.skyInk)
            }
        }
        cfg.accentIndex = 0
    }

    @Test
    fun radarHtml_injectsDynamicAccentAndAccessibleTouchTargets() {
        val accent = Color.rgb(64, 196, 255)
        val html = RadarHtml.page(12.97, 77.59, zoom = 7, accentColor = accent)
        assertTrue(html.contains("#40C4FF"))
        assertTrue(html.contains("min-height:44px"))
        assertTrue(html.contains("--safe-top"))
        assertTrue(html.contains("nowcast"))
        assertTrue(html.contains("satellite.infrared"))
    }

    @Test
    fun weatherAiAssistant_localAnswersAreAccurateAcrossIntents() {
        val ctx = RuntimeEnvironment.getApplication()
        val cfg = WeatherSettings(ctx).apply { fahrenheit = false; windUnit = 0; precipInch = false }
        val now = LocalDateTime.of(2026, 6, 15, 9, 0)
        val report = WeatherReport(
            city = "Mumbai",
            lat = 19.07,
            lon = 72.87,
            updated = now,
            temp = 29.0,
            feels = 33.0,
            code = 61,
            isDay = true,
            humidity = 88,
            dewPoint = 26.0,
            pressure = 1006.0,
            windKmh = 20.0,
            windGustKmh = 35.0,
            windDeg = 250,
            cloudCover = 85,
            visibilityKm = 4.5,
            uv = 4.0,
            precipNowMm = 1.2,
            sunrise = now.withHour(6),
            sunset = now.withHour(19).withMinute(15),
            hourly = listOf(
                HourPoint(now, 29.0, 33.0, 80, 1.8, 61, 20.0, true, 250, 88, 4.0, 1006.0, 85),
                HourPoint(now.plusHours(1), 29.5, 33.5, 70, 1.0, 61, 18.0, true, 250, 86, 5.0, 1005.5, 80)
            ),
            daily = listOf(
                DayPoint(now.toLocalDate(), 31.0, 26.0, 61, 80, 12.0, 25.0, 6.0, null, null),
                DayPoint(now.toLocalDate().plusDays(1), 30.0, 25.5, 3, 40, 2.0, 18.0, 7.0, null, null)
            ),
            air = AirQuality(72, 22.0, 35.0, 40.0, 18.0, 5.0, 300.0),
            nowcast = listOf(0.0, 0.8, 1.5, 0.2)
        )
        val alerts = listOf(
            WeatherAlert(
                title = "Heavy rain advisory",
                severity = 2,
                body = "Expect intermittent showers.",
                source = "Test",
                period = "Today",
                advice = "Allow extra travel time."
            )
        )
        val pollen = PollenReport(
            source = "Test",
            types = listOf(PollenItem("Grass", 3, "High")),
            plants = emptyList(),
            forecast = emptyList(),
            tips = emptyList()
        )

        assertTrue(WeatherAiAssistant.localAnswer(report, alerts, pollen, cfg, "Do I need an umbrella?").contains("15 min"))
        assertTrue(WeatherAiAssistant.localAnswer(report, alerts, pollen, cfg, "What should I wear today?").contains("33\u00B0"))
        assertTrue(WeatherAiAssistant.localAnswer(report, alerts, pollen, cfg, "How is air and pollen?").contains("AQI is 72"))
        assertTrue(WeatherAiAssistant.localAnswer(report, alerts, pollen, cfg, "Weekend forecast?").contains("Mumbai"))
    }

    @Test
    fun weatherUiSources_haveZeroStaticHexColorLiterals() {
        val dir = repoFile("src/main/java/com/jarvis/assistant/ui/weather")
        val hexRegex = Regex("""(#[0-9A-Fa-f]{6,8}|0x[0-9A-Fa-f]{8}|Color\.parseColor)""")
        val files = dir.listFiles { f -> f.isFile && f.extension == "kt" } ?: emptyArray()
        assertTrue("Expected weather kotlin files", files.isNotEmpty())
        for (file in files) {
            val content = file.readText()
            val matches = hexRegex.findAll(content).map { it.value }.toList()
            assertTrue("Found static hex literal(s) $matches in ${file.name}", matches.isEmpty())
        }
    }
}
