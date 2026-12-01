package com.jarvis.assistant.ui.weather

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.util.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Jarvis Weather: the full forecast screen, opened by long-pressing the Home weather card. */
class WeatherActivity : AppCompatActivity(), JarvisHandlesInsets {

    private val prefs by lazy { getSharedPreferences("jarvis_weather", Context.MODE_PRIVATE) }
    private var fahrenheit: Boolean
        get() = prefs.getBoolean("fahrenheit", false)
        set(v) { prefs.edit().putBoolean("fahrenheit", v).apply() }

    private lateinit var backdrop: WeatherBackdropView
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var header: LinearLayout
    private lateinit var cityLabel: TextView
    private lateinit var unitBtn: TextView
    private lateinit var status: TextView
    private var report: WeatherReport? = null
    private var loadJob: Job? = null
    private var extrasJob: Job? = null
    private var radarWeb: android.webkit.WebView? = null

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { load(useDevice = true) }

    // ---- unit helpers ----
    private fun t(c: Double) = (if (fahrenheit) c * 9 / 5 + 32 else c).roundToInt()
    private fun tStr(c: Double) = "${t(c)}°"
    private fun speed(kmh: Double) = if (fahrenheit) "${(kmh * 0.621371).roundToInt()} mph" else "${kmh.roundToInt()} km/h"
    private fun dist(km: Double) = if (fahrenheit) "%.1f mi".format(km * 0.621371) else "%.1f km".format(km)
    private fun press(h: Double) = if (fahrenheit) "%.2f inHg".format(h * 0.02953) else "${h.roundToInt()} hPa"

    private val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false

        val root = FrameLayout(this)
        backdrop = WeatherBackdropView(this).also { root.addView(it, MATCH_PARENT, MATCH_PARENT) }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header = buildHeader()
        column.addView(header, MATCH_PARENT, WRAP_CONTENT)
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(32)) }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        column.addView(scroll, MATCH_PARENT, 0).also { (scroll.layoutParams as LinearLayout.LayoutParams).weight = 1f }
        root.addView(column, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val bars = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            header.setPadding(dp(12), bars.top + dp(8), dp(12), dp(4))
            scroll.setPadding(0, 0, 0, bars.bottom)
            ins
        }

        status = TextView(this).apply { text = "Reading the sky…"; setTextColor(0xCCFFFFFF.toInt()); textSize = 15f; gravity = Gravity.CENTER; setPadding(0, dp(120), 0, 0) }
        content.addView(status, MATCH_PARENT, WRAP_CONTENT)
        load(useDevice = prefs.getString("place_name", null) == null)
    }

    // ---- header: back, city (tap to search), units, refresh, share ----
    private fun buildHeader(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        fun icon(txt: String, desc: String, click: () -> Unit) = TextView(context).apply {
            text = txt; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; contentDescription = desc
            background = round(0x26FFFFFF, 22f, 0x33FFFFFF); setOnClickListener { click() }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).also { it.marginStart = dp(6) }
        }
        addView(icon("‹", "Back") { finish() }.also { it.textSize = 28f; (it.layoutParams as LinearLayout.LayoutParams).marginStart = 0 })
        cityLabel = TextView(context).apply {
            text = "Jarvis Weather"; setTextColor(Color.WHITE); textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { showSearch() }; contentDescription = "Change location"
        }
        addView(cityLabel, LinearLayout.LayoutParams(0, dp(44), 1f))
        unitBtn = icon(if (fahrenheit) "°F" else "°C", "Switch units") {
            fahrenheit = !fahrenheit; unitBtn.text = if (fahrenheit) "°F" else "°C"; report?.let { render(it) }
        }.also { it.textSize = 14f; it.typeface = Typeface.DEFAULT_BOLD }
        addView(unitBtn)
        addView(icon("⟳", "Refresh") { load(useDevice = prefs.getString("place_name", null) == null) })
        addView(icon("⇪", "Share forecast") {
            report?.let { r ->
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "${WeatherText.briefing(r)}\n— Jarvis Weather"), "Share forecast"))
            }
        })
    }

    // ---- loading ----
    private fun load(useDevice: Boolean) {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            if (report == null) { content.removeAllViews(); content.addView(status); status.text = "Reading the sky…" }
            var lat: Double; var lon: Double; var name: String
            if (useDevice) {
                if (!PermissionHelper.hasLocationPermission(this@WeatherActivity)) {
                    permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    status.text = "Location permission is needed for local weather.\nYou can also search a city at the top."
                    return@launch
                }
                val here = LocationWeatherHelper.currentPlace(this@WeatherActivity)
                if (here == null) { status.text = "Couldn't get your location.\nTap the city name to search instead."; return@launch }
                lat = here.first; lon = here.second; name = here.third
                prefs.edit().remove("place_name").apply()
            } else {
                lat = prefs.getFloat("lat", 0f).toDouble(); lon = prefs.getFloat("lon", 0f).toDouble()
                name = prefs.getString("place_name", "") ?: ""
            }
            val r = WeatherRepository.fetch(lat, lon, name)
            if (r == null) {
                if (report == null) status.text = "Couldn't reach the weather service.\nCheck your connection and tap ⟳."
                else Toast.makeText(this@WeatherActivity, "Couldn't refresh, showing last data", Toast.LENGTH_SHORT).show()
                return@launch
            }
            report = r; render(r)
        }
    }

    private fun showSearch() {
        val input = EditText(this).apply { hint = "Search city"; inputType = InputType.TYPE_TEXT_FLAG_CAP_WORDS; setSingleLine() ; setPadding(dp(24), dp(16), dp(24), dp(16)) }
        val list = ListView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(input); addView(list, MATCH_PARENT, dp(280)) }
        val dialog = AlertDialog.Builder(this).setTitle("Location").setView(box)
            .setPositiveButton("Use my location") { _, _ -> load(useDevice = true) }
            .setNegativeButton("Cancel", null).create()
        var results: List<GeoPlace> = emptyList(); var job: Job? = null
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                job?.cancel()
                val q = s?.toString().orEmpty()
                if (q.length < 2) return
                job = lifecycleScope.launch {
                    kotlinx.coroutines.delay(350)
                    results = WeatherRepository.search(q)
                    list.adapter = ArrayAdapter(this@WeatherActivity, android.R.layout.simple_list_item_1, results.map { it.label })
                }
            }
        })
        list.setOnItemClickListener { _, _, i, _ ->
            val p = results.getOrNull(i) ?: return@setOnItemClickListener
            prefs.edit().putString("place_name", p.name).putFloat("lat", p.lat.toFloat()).putFloat("lon", p.lon.toFloat()).apply()
            dialog.dismiss(); report = null; load(useDevice = false)
        }
        dialog.show()
    }

    // ---- rendering ----
    private fun render(r: WeatherReport) {
        backdrop.set(r.sky, r.isDay)
        cityLabel.text = "📍 ${r.city.ifBlank { "My location" }}"
        content.removeAllViews()
        content.addView(hero(r))
        val alertsHolder = holder(); content.addView(alertsHolder)
        fillAlerts(alertsHolder, WeatherExtras.smartAlerts(r), loading = true)
        content.addView(briefingCard(r))
        content.addView(hourlyCard(r))
        content.addView(dailyCard(r))
        content.addView(radarCard(r))
        content.addView(tileRow(airTile(r), uvTile(r)))
        content.addView(tileRow(windTile(r), humidityTile(r)))
        content.addView(sunCard(r))
        content.addView(tileRow(moonTile(r), simpleTile("Feels like", tStr(r.feels), feelsNote(r), "🌡")))
        content.addView(tileRow(simpleTile("Pressure", press(r.pressure), WeatherText.pressureLabel(r.pressure), "⏲"),
            simpleTile("Visibility", dist(r.visibilityKm), WeatherText.visibilityLabel(r.visibilityKm), "👁")))
        content.addView(tileRow(simpleTile("Dew point", tStr(r.dewPoint), if (r.dewPoint > 20) "Sticky" else if (r.dewPoint > 12) "Comfortable" else "Dry air", "💧"),
            simpleTile("Cloud cover", "${r.cloudCover}%", if (r.cloudCover < 20) "Clear" else if (r.cloudCover < 60) "Partly cloudy" else "Overcast", "☁")))
        val pollenHolder = holder(); content.addView(pollenHolder)
        fillPollen(pollenHolder, null, loading = true)
        r.air?.let { content.addView(pollutantCard(it)) }
        content.addView(insightsCard(r))
        content.addView(adviceCard(r))
        loadExtras(r, alertsHolder, pollenHolder)
        content.addView(TextView(this).apply {
            text = "⚙  API keys (pollen & official alerts)"; setTextColor(0xCCFFFFFF.toInt()); textSize = 13f; gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4)); setOnClickListener { showKeysDialog() }
        })
        content.addView(TextView(this).apply {
            text = "Weather & air quality by Open-Meteo • Updated ${r.updated.format(timeFmt)}"
            setTextColor(0x88FFFFFF.toInt()); textSize = 11f; gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0)
        })
    }

    private fun loadExtras(r: WeatherReport, alertsHolder: LinearLayout, pollenHolder: LinearLayout) {
        extrasJob?.cancel()
        extrasJob = lifecycleScope.launch {
            val smart = WeatherExtras.smartAlerts(r)
            val official = WeatherExtras.officialAlerts(this@WeatherActivity, r.lat, r.lon)
            fillAlerts(alertsHolder, (official + smart).sortedByDescending { it.severity }, loading = false)
            fillPollen(pollenHolder, WeatherExtras.pollen(this@WeatherActivity, r.lat, r.lon), loading = false)
        }
    }

    private fun hero(r: WeatherReport) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(8), 0, dp(20))
        val icon = WeatherIconView(context).apply { set(r.sky, r.isDay) }
        addView(icon, dp(84), dp(84))
        addView(label("${t(r.temp)}°", 84f, Color.WHITE, bold = false).apply { includeFontPadding = false; typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL) })
        addView(label(WeatherText.describe(r.code), 20f, Color.WHITE, bold = true))
        r.today?.let { addView(label("H ${tStr(it.max)}   L ${tStr(it.min)}   •   Feels ${tStr(r.feels)}", 14f, 0xCCFFFFFF.toInt())) }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
            r.air?.let { addView(chip("AQI ${it.aqi} • ${WeatherText.aqiLabel(it.aqi)}", WeatherText.aqiColor(it.aqi))) }
            addView(chip("💧 ${r.humidity}%", Color.WHITE)); addView(chip("💨 ${speed(r.windKmh)}", Color.WHITE)); addView(chip("UV ${r.uv.roundToInt()}", WeatherText.uvColor(r.uv)))
        })
    }

    private fun briefingCard(r: WeatherReport) = card("✨ Jarvis briefing") { body ->
        body.addView(label(WeatherText.briefing(r), 15f, Color.WHITE).apply { gravity = Gravity.START; setLineSpacing(0f, 1.15f) })
    }

    private fun hourlyCard(r: WeatherReport) = card("Hourly forecast") { body ->
        val chart = HourlyChartView(this)
        chart.items = r.hourly.take(36).map { HourlyChartView.Item(it.time, it.temp, it.precipProb, WeatherText.sky(it.code), it.isDay, tStr(it.temp)) }
        body.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(chart) })
    }

    private fun dailyCard(r: WeatherReport) = card("10-day forecast") { body ->
        val gMin = r.daily.minOf { it.min }.toFloat(); val gMax = r.daily.maxOf { it.max }.toFloat()
        r.daily.forEachIndexed { i, d ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(7), 0, dp(7)) }
            row.addView(label(if (i == 0) "Today" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 15f, Color.WHITE).apply { gravity = Gravity.START },
                LinearLayout.LayoutParams(dp(54), WRAP_CONTENT))
            row.addView(WeatherIconView(this).apply { set(WeatherText.sky(d.code), true) }, dp(28), dp(28))
            row.addView(label(if (d.precipProb >= 20) "${d.precipProb}%" else "", 11f, 0xFF8CCBFF.toInt()), LinearLayout.LayoutParams(dp(38), WRAP_CONTENT))
            row.addView(label(tStr(d.min), 14f, 0xAAFFFFFF.toInt()), LinearLayout.LayoutParams(dp(38), WRAP_CONTENT))
            row.addView(RangeBarView(this).apply { set(d.min.toFloat(), d.max.toFloat(), gMin, gMax) }, LinearLayout.LayoutParams(0, dp(14), 1f))
            row.addView(label(tStr(d.max), 14f, Color.WHITE, bold = true), LinearLayout.LayoutParams(dp(42), WRAP_CONTENT))
            row.setOnClickListener {
                Toast.makeText(this, "${WeatherText.describe(d.code)} • rain ${d.precipProb}% (${"%.1f".format(d.precipMm)} mm) • wind up to ${speed(d.windMaxKmh)} • UV ${d.uvMax.roundToInt()}", Toast.LENGTH_LONG).show()
            }
            body.addView(row)
        }
    }

    private fun airTile(r: WeatherReport) = tile("Air quality") { body ->
        val a = r.air
        val g = RingGaugeView(this)
        if (a != null) g.set((a.aqi / 300f), WeatherText.aqiColor(a.aqi), "${a.aqi}", "US AQI") else g.set(0f, Color.GRAY, "--")
        body.addView(g, MATCH_PARENT, dp(110))
        body.addView(label(a?.let { WeatherText.aqiLabel(it.aqi) } ?: "Unavailable", 13f, Color.WHITE, bold = true))
    }

    private fun uvTile(r: WeatherReport) = tile("UV index") { body ->
        val g = RingGaugeView(this).apply { set((r.uv / 11.0).toFloat(), WeatherText.uvColor(r.uv), "${r.uv.roundToInt()}", "of 11+") }
        body.addView(g, MATCH_PARENT, dp(110))
        body.addView(label("${WeatherText.uvLabel(r.uv)} • peak ${r.today?.uvMax?.roundToInt() ?: 0}", 13f, Color.WHITE, bold = true))
    }

    private fun humidityTile(r: WeatherReport) = tile("Humidity") { body ->
        val g = RingGaugeView(this).apply { set(r.humidity / 100f, 0xFF5AB4FF.toInt(), "${r.humidity}%", "RH") }
        body.addView(g, MATCH_PARENT, dp(110))
        body.addView(label(WeatherText.humidityLabel(r.humidity), 13f, Color.WHITE, bold = true))
    }

    private fun windTile(r: WeatherReport) = tile("Wind") { body ->
        body.addView(CompassView(this).apply { set(r.windDeg, speed(r.windKmh)) }, MATCH_PARENT, dp(110))
        body.addView(label("${WeatherText.compass(r.windDeg)} • gusts ${speed(r.windGustKmh)}", 12f, Color.WHITE, bold = true))
    }

    private fun sunCard(r: WeatherReport) = card("Sunrise & sunset") { body ->
        val rise = r.sunrise; val set = r.sunset
        val arc = SunArcView(this)
        var p = -1f
        if (rise != null && set != null && !r.updated.isBefore(rise) && !r.updated.isAfter(set))
            p = Duration.between(rise, r.updated).seconds.toFloat() / Duration.between(rise, set).seconds.coerceAtLeast(1)
        arc.set(p, rise?.format(timeFmt) ?: "--", set?.format(timeFmt) ?: "--")
        body.addView(arc, MATCH_PARENT, dp(120))
        if (rise != null && set != null) {
            val len = Duration.between(rise, set)
            body.addView(label("Daylight ${len.toHours()}h ${len.toMinutes() % 60}m", 13f, 0xCCFFFFFF.toInt()))
        }
    }

    private fun moonTile(r: WeatherReport) = tile("Moon") { body ->
        val ph = WeatherText.moonPhase(r.updated.toLocalDate())
        body.addView(MoonView(this).apply { set(ph) }, MATCH_PARENT, dp(110))
        body.addView(label("${WeatherText.moonName(ph)} • ${WeatherText.moonIllumination(ph)}%", 12f, Color.WHITE, bold = true))
    }

    private fun feelsNote(r: WeatherReport): String {
        val d = r.feels - r.temp
        return if (d > 1.5) "Feels warmer than actual" else if (d < -1.5) "Feels colder than actual" else "Similar to actual"
    }

    private fun simpleTile(title: String, value: String, note: String, emoji: String) = tile(title) { body ->
        body.addView(label(emoji, 26f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(4), 0, 0) })
        body.addView(label(value, 28f, Color.WHITE, bold = true).apply { gravity = Gravity.START; setPadding(0, dp(4), 0, dp(2)) })
        body.addView(label(note, 12f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.START })
    }

    private fun pollutantCard(a: AirQuality) = card("Air pollutants (µg/m³)") { body ->
        fun row(name: String, v: Double, limit: Double) {
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
            l.addView(label(name, 13f, Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(58), WRAP_CONTENT))
            val f = (v / limit).coerceIn(0.0, 1.0).toFloat()
            l.addView(RingBar(this, f, if (f < 0.5f) 0xFF4ADE80.toInt() else if (f < 0.8f) 0xFFFACC15.toInt() else 0xFFF87171.toInt()), LinearLayout.LayoutParams(0, dp(8), 1f))
            l.addView(label("%.1f".format(v), 13f, Color.WHITE, bold = true), LinearLayout.LayoutParams(dp(60), WRAP_CONTENT))
            body.addView(l)
        }
        row("PM2.5", a.pm25, 60.0); row("PM10", a.pm10, 150.0); row("Ozone", a.o3, 180.0)
        row("NO₂", a.no2, 200.0); row("SO₂", a.so2, 350.0); row("CO", a.co, 10000.0)
    }

    private fun insightsCard(r: WeatherReport) = card("✨ Jarvis insights") { body ->
        WeatherText.insights(r).forEach { ins ->
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            l.addView(label(ins.title, 14f, Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(110), WRAP_CONTENT))
            val col = if (ins.score >= 75) 0xFF4ADE80.toInt() else if (ins.score >= 50) 0xFFFACC15.toInt() else 0xFFF87171.toInt()
            l.addView(RingBar(this, ins.score / 100f, col), LinearLayout.LayoutParams(0, dp(8), 1f))
            l.addView(label(ins.verdict, 13f, Color.WHITE, bold = true), LinearLayout.LayoutParams(dp(90), WRAP_CONTENT))
            body.addView(l)
        }
    }

    private fun adviceCard(r: WeatherReport) = card("What to wear & carry") { body ->
        WeatherText.advice(r).forEach { body.addView(label("•  $it", 14f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(3), 0, dp(3)) }) }
    }

    // ---- alerts ----
    private fun holder() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun fillAlerts(h: LinearLayout, alerts: List<WeatherAlert>, loading: Boolean) {
        h.removeAllViews()
        if (alerts.isEmpty()) {
            h.addView(LinearLayout(this).apply {
                background = round(0x2A22C55E, 20f, 0x5522C55E); setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(12) }
                addView(label(if (loading) "Checking for weather alerts…" else "✅  No active weather alerts", 14f, Color.WHITE, bold = true))
            })
            return
        }
        val names = arrayOf("Minor", "Moderate", "Severe", "Extreme")
        val cols = intArrayOf(0xFF38BDF8.toInt(), 0xFFFACC15.toInt(), 0xFFFB923C.toInt(), 0xFFF87171.toInt())
        alerts.forEach { a ->
            val col = cols[a.severity.coerceIn(0, 3)]
            h.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
                background = round((col and 0x00FFFFFF) or 0x2E000000, 22f, (col and 0x00FFFFFF) or 0x99000000.toInt())
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(10) }
                addView(label("⚠  ${a.title}  •  ${names[a.severity.coerceIn(0, 3)]}", 15f, col, bold = true).apply { gravity = Gravity.START })
                addView(label(a.body, 13f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) })
                if (a.advice.isNotBlank()) addView(label("➜ ${a.advice}", 13f, 0xFFE2E8F0.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) })
                addView(label(listOf(a.source, a.period).filter { it.isNotBlank() }.joinToString("  •  "), 11f, 0x99FFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0) })
            })
        }
    }

    // ---- live radar ----
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun radarCard(r: WeatherReport) = card("Live rain radar") { body ->
        radarWeb?.destroy()
        val web = newRadarWebView(this, r.lat, r.lon, 6).also { radarWeb = it }
        // let the map pan/zoom inside the scrolling page
        web.setOnTouchListener { v, e -> v.parent.requestDisallowInterceptTouchEvent(true); if (e.action == android.view.MotionEvent.ACTION_UP) v.performClick(); false }
        val frame = FrameLayout(this).apply { clipToOutline = true; background = round(0xFF0B1220.toInt(), 18f, 0x33FFFFFF); addView(web, MATCH_PARENT, MATCH_PARENT) }
        body.addView(frame, MATCH_PARENT, dp(300))
        body.addView(label("⤢  Open full screen", 14f, Color.WHITE, bold = true).apply {
            setPadding(0, dp(12), 0, dp(2)); setOnClickListener {
                startActivity(Intent(this@WeatherActivity, RadarActivity::class.java).putExtra("lat", r.lat).putExtra("lon", r.lon))
            }
        })
    }

    // ---- pollen ----
    private fun fillPollen(h: LinearLayout, p: PollenReport?, loading: Boolean) {
        h.removeAllViews()
        h.addView(card("Pollen") { body ->
            if (loading) { body.addView(label("Checking pollen levels…", 14f, 0xCCFFFFFF.toInt())); return@card }
            if (p == null) {
                body.addView(label("No pollen data for this location yet.", 14f, Color.WHITE).apply { gravity = Gravity.START })
                if (WeatherKeys.pollen(this).isEmpty()) {
                    body.addView(label("Add a Google Pollen API key to get pollen worldwide, including India.", 13f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, dp(6)) })
                    body.addView(label("⚙  Add API key", 14f, 0xFF5EEAD4.toInt(), bold = true).apply { gravity = Gravity.START; setOnClickListener { showKeysDialog() } })
                }
                return@card
            }
            val cols = intArrayOf(0xFF4ADE80.toInt(), 0xFF4ADE80.toInt(), 0xFFA3E635.toInt(), 0xFFFACC15.toInt(), 0xFFFB923C.toInt(), 0xFFF87171.toInt())
            fun bar(it: PollenItem) = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5))
                addView(label(it.name, 14f, Color.WHITE).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(dp(86), WRAP_CONTENT))
                addView(RingBar(context, (it.level / 5f).coerceAtLeast(0.04f), cols[it.level.coerceIn(0, 5)]), LinearLayout.LayoutParams(0, dp(8), 1f))
                addView(label(if (it.category.isBlank()) "-" else it.category, 12f, Color.WHITE, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(84), WRAP_CONTENT))
            }
            p.types.forEach { body.addView(bar(it)) }
            if (p.plants.isNotEmpty()) {
                body.addView(label("TOP PLANTS", 10f, 0x99FFFFFF.toInt(), bold = true).apply { gravity = Gravity.START; letterSpacing = 0.08f; setPadding(0, dp(10), 0, dp(2)) })
                p.plants.forEach { body.addView(bar(it)) }
            }
            if (p.forecast.size > 1) {
                body.addView(label("NEXT DAYS", 10f, 0x99FFFFFF.toInt(), bold = true).apply { gravity = Gravity.START; letterSpacing = 0.08f; setPadding(0, dp(12), 0, dp(6)) })
                body.addView(LinearLayout(this).apply {
                    p.forecast.take(5).forEach { d ->
                        addView(LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                            addView(label(d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 12f, 0xCCFFFFFF.toInt()))
                            addView(TextView(context).apply { text = "●"; textSize = 20f; setTextColor(cols[d.topLevel.coerceIn(0, 5)]); gravity = Gravity.CENTER })
                            addView(label("${d.topLevel}/5", 11f, Color.WHITE))
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    }
                })
            }
            p.tips.forEach { body.addView(label("•  $it", 13f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) }) }
            body.addView(label("Source: ${p.source}", 11f, 0x88FFFFFF.toInt()).apply { gravity = Gravity.START; setPadding(0, dp(10), 0, 0) })
        })
    }

    // ---- API keys ----
    private fun showKeysDialog() {
        fun field(hint: String, value: String) = EditText(this).apply { this.hint = hint; setText(value); setSingleLine(); setPadding(dp(8), dp(12), dp(8), dp(12)) }
        val pollen = field("Google Pollen API key", prefs.getString("key_pollen", "") ?: "")
        val wapi = field("WeatherAPI.com key (official alerts)", prefs.getString("key_weatherapi", "") ?: "")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0)
            addView(TextView(context).apply { text = "Both are optional. Radar, forecast, air quality, US alerts and smart alerts already work without any key."; textSize = 12f; setPadding(0, 0, 0, dp(8)) })
            addView(pollen); addView(wapi)
        }
        AlertDialog.Builder(this).setTitle("API keys").setView(box)
            .setPositiveButton("Save") { _, _ -> WeatherKeys.save(this, pollen.text.toString(), wapi.text.toString()); report?.let { render(it) } }
            .setNegativeButton("Cancel", null).show()
    }

    // ---- small UI toolkit ----
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(fill: Int, radius: Float, stroke: Int) = GradientDrawable().apply {
        setColor(fill); cornerRadius = radius * resources.displayMetrics.density; setStroke(dp(1), stroke)
    }
    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun chip(text: String, color: Int) = TextView(this).apply {
        this.text = text; textSize = 12f; setTextColor(color); setPadding(dp(10), dp(5), dp(10), dp(5))
        background = round(0x33FFFFFF, 14f, 0x44FFFFFF)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.marginStart = dp(3); it.marginEnd = dp(3) }
    }
    private fun glass() = round(0x30101828, 24f, 0x33FFFFFF)

    private fun card(title: String, fill: (LinearLayout) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = glass(); setPadding(dp(16), dp(14), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(12) }
        addView(label(title.uppercase(), 11f, 0xB3FFFFFF.toInt(), bold = true).apply { gravity = Gravity.START; letterSpacing = 0.08f; setPadding(0, 0, 0, dp(8)) })
        fill(this)
    }

    private fun tile(title: String, fill: (LinearLayout) -> Unit): LinearLayout = card(title, fill).also {
        (it.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f; bottomMargin = 0 }
    }

    private fun tileRow(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(12) }
        (a.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
        (b.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        addView(a); addView(b)
    }

    override fun onDestroy() { radarWeb?.destroy(); radarWeb = null; super.onDestroy() }

    /** Thin horizontal progress bar. */
    private class RingBar(ctx: Context, val f: Float, val col: Int) : View(ctx) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: android.graphics.Canvas) {
            val h = height.toFloat()
            p.color = 0x33FFFFFF; c.drawRoundRect(0f, 0f, width.toFloat(), h, h, h, p)
            p.color = col; c.drawRoundRect(0f, 0f, (width * f).coerceAtLeast(h), h, h, h, p)
        }
    }
}
