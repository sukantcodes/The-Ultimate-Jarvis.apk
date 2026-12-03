package com.jarvis.assistant.ui.weather

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisAtmosphericScreen
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.ThemeManager

/** Live rain & cloud radar map powered by RainViewer (past + nowcast frames) and Leaflet. */
object RadarHtml {
    private fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)
    private fun rgba(c: Int, alpha: Float) =
        "rgba(${Color.red(c)},${Color.green(c)},${Color.blue(c)},$alpha)"

    fun page(lat: Double, lon: Double, zoom: Int = 6, accentColor: Int = Color.HSVToColor(floatArrayOf(172f, 0.72f, 0.92f))): String {
        val accHex = hex(accentColor)
        val accGlow = rgba(accentColor, 0.72f)
        val accZero = rgba(accentColor, 0f)
        val mapBgHex = hex(Color.HSVToColor(floatArrayOf(220f, 0.65f, 0.12f)))
        val darkInkHex = hex(Color.HSVToColor(floatArrayOf(216f, 0.71f, 0.11f)))
        val softInkHex = hex(Color.HSVToColor(floatArrayOf(214f, 0.12f, 0.92f)))
        val mutedInkHex = hex(Color.HSVToColor(floatArrayOf(214f, 0.14f, 0.85f)))
        val panelRgba = rgba(Color.HSVToColor(floatArrayOf(222f, 0.62f, 0.13f)), 0.86f)
        val legendStops = intArrayOf(
            Color.HSVToColor(floatArrayOf(190f, 0.43f, 0.93f)),
            Color.HSVToColor(floatArrayOf(204f, 1.0f, 1.0f)),
            Color.HSVToColor(floatArrayOf(140f, 1.0f, 0.80f)),
            Color.HSVToColor(floatArrayOf(56f, 1.0f, 1.0f)),
            Color.HSVToColor(floatArrayOf(32f, 1.0f, 1.0f)),
            Color.HSVToColor(floatArrayOf(0f, 1.0f, 1.0f)),
            Color.HSVToColor(floatArrayOf(288f, 1.0f, 1.0f))
        ).joinToString(",") { hex(it) }
        val whiteRgba = { a: Float -> rgba(Color.WHITE, a) }
        return """
<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.css">
<script src="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.js"></script>
<style>
:root{--safe-top:0px;--safe-bot:0px}
html,body,#map{height:100%;margin:0;background:$mapBgHex}
.bar{position:absolute;left:10px;right:10px;bottom:calc(10px + var(--safe-bot));z-index:1000;background:$panelRgba;border:1px solid ${whiteRgba(0.22f)};border-radius:18px;padding:6px 10px;color:${hex(Color.WHITE)};font:13px sans-serif;display:flex;align-items:center;gap:8px;backdrop-filter:blur(8px)}
.bar button{min-width:44px;min-height:44px;background:${whiteRgba(0.15f)};border:1px solid ${whiteRgba(0.14f)};color:${hex(Color.WHITE)};border-radius:12px;padding:6px 10px;font:600 13px sans-serif;cursor:pointer}
.bar button.on{background:$accHex;color:$darkInkHex;border-color:transparent}
.bar input[type=range]{flex:1;accent-color:$accHex;min-width:60px;min-height:44px}
#t{min-width:74px;text-align:right;font-variant-numeric:tabular-nums;font-weight:600}
.top-tools{position:absolute;top:calc(10px + var(--safe-top));right:10px;z-index:1000;display:flex;flex-direction:column;align-items:flex-end;gap:6px}
.legend{background:$panelRgba;border:1px solid ${whiteRgba(0.16f)};border-radius:12px;padding:6px 10px;color:${hex(Color.WHITE)};font:11px sans-serif}
.legend i{display:inline-block;width:34px;height:7px;border-radius:4px;background:linear-gradient(90deg,$legendStops);vertical-align:middle;margin:0 6px}
.modes{display:flex;gap:6px}
.modes button{min-width:44px;min-height:44px;padding:6px 12px;border-radius:14px;background:$panelRgba;border:1px solid ${whiteRgba(0.20f)};color:$softInkHex;font:600 12px sans-serif;cursor:pointer}
.modes button.on{background:$accHex;color:$darkInkHex;border-color:transparent}
#msg{position:absolute;top:50%;left:0;right:0;text-align:center;color:$mutedInkHex;font:14px sans-serif;z-index:1000}
.pulse{width:16px;height:16px;border-radius:50%;background:$accHex;border:3px solid ${hex(Color.WHITE)};box-shadow:0 0 0 0 $accGlow;animation:p 1.8s infinite}
@keyframes p{70%{box-shadow:0 0 0 18px $accZero}100%{box-shadow:0 0 0 0 $accZero}}
</style></head><body>
<div id="map"></div><div id="msg">Loading radar…</div>
<div class="top-tools">
  <div class="legend">Light<i></i>Heavy</div>
  <div class="modes">
    <button id="mRadar" class="on">Radar</button>
    <button id="mCloud">Clouds</button>
    <button id="mSpeed">1x</button>
  </div>
</div>
<div class="bar"><button id="play" aria-label="Play or pause">⏸</button><input id="slider" type="range" min="0" max="0" value="0"><span id="t"></span><button id="loc" aria-label="Center on location">◎</button></div>
<script>
var LAT=$lat, LON=$lon;
var map=L.map('map',{zoomControl:false,attributionControl:false,minZoom:3,maxZoom:10}).setView([LAT,LON],$zoom);
L.tileLayer('https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png',{subdomains:'abcd',maxZoom:19}).addTo(map);
L.control.attribution({prefix:false}).addAttribution('© OSM © CARTO • RainViewer').addTo(map);
L.marker([LAT,LON],{icon:L.divIcon({className:'',html:'<div class="pulse"></div>',iconSize:[16,16],iconAnchor:[8,8]})}).addTo(map);
var layers=[],radarFrames=[],cloudFrames=[],frames=[],pastCount=0,mode='radar',idx=0,playing=true,fast=false,timer=null,host='';
var slider=document.getElementById('slider'),tl=document.getElementById('t'),msg=document.getElementById('msg');
function show(i){
  if(!frames.length)return; idx=(i+frames.length)%frames.length;
  layers.forEach(function(l,k){ if(l) l.setOpacity(k===idx?0.76:0); });
  slider.value=idx;
  var d=new Date(frames[idx].time*1000);
  var tag='';
  if(mode==='radar'){
    if(idx===pastCount-1) tag=' • now';
    else if(idx>=pastCount) tag=' • fcst';
  }
  tl.textContent=d.toLocaleTimeString([], {hour:'2-digit',minute:'2-digit'})+tag;
}
function mk(f){
  var suffix = mode==='clouds' ? '/256/{z}/{x}/{y}/0/0_0.png' : '/256/{z}/{x}/{y}/2/1_1.png';
  return L.tileLayer(host+f.path+suffix,{opacity:0,maxNativeZoom:7,maxZoom:10,zIndex:5}).addTo(map);
}
function rebuild(){
  layers.forEach(function(l){map.removeLayer(l);});
  frames = mode==='clouds' ? cloudFrames : radarFrames;
  if(!frames.length){msg.style.display='block';msg.textContent='No frames available for this layer.';layers=[];return;}
  msg.style.display='none';
  layers=frames.map(mk);
  slider.max=frames.length-1;
  var startIdx = mode==='radar' ? Math.max(0, pastCount-1) : frames.length-1;
  show(startIdx);
}
function tick(){
  if(playing){ show(idx+1); }
  var delay = (idx===frames.length-1?1300:520) / (fast?2:1);
  timer=setTimeout(tick, delay);
}
function load(){
  fetch('https://api.rainviewer.com/public/weather-maps.json').then(function(r){return r.json();}).then(function(j){
    host=j.host||'';
    var past=(j.radar&&j.radar.past)||[];
    var nowcast=(j.radar&&j.radar.nowcast)||[];
    pastCount=past.length;
    radarFrames=past.concat(nowcast);
    cloudFrames=(j.satellite&&j.satellite.infrared)||[];
    rebuild();
    clearTimeout(timer); timer=setTimeout(tick,700);
  }).catch(function(){msg.style.display='block';msg.textContent='Radar unavailable. Check your connection.';});
}
document.getElementById('play').onclick=function(){playing=!playing;this.textContent=playing?'⏸':'▶';};
slider.oninput=function(){playing=false;document.getElementById('play').textContent='▶';show(parseInt(this.value));};
document.getElementById('loc').onclick=function(){map.flyTo([LAT,LON],7);};
document.getElementById('mRadar').onclick=function(){mode='radar';this.className='on';document.getElementById('mCloud').className='';rebuild();};
document.getElementById('mCloud').onclick=function(){mode='clouds';this.className='on';document.getElementById('mRadar').className='';rebuild();};
document.getElementById('mSpeed').onclick=function(){fast=!fast;this.textContent=fast?'2x':'1x';this.className=fast?'on':'';};
load(); setInterval(load, 600000);
</script></body></html>
""".trimIndent()
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun newRadarWebView(
    ctx: Context,
    lat: Double,
    lon: Double,
    zoom: Int,
    accentColor: Int = runCatching { ThemeManager.getThemeAccentColor() }.getOrDefault(Color.CYAN)
): WebView = WebView(ctx).apply {
    setBackgroundColor(Color.HSVToColor(floatArrayOf(220f, 0.65f, 0.12f)))
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.cacheMode = WebSettings.LOAD_DEFAULT
    webViewClient = WebViewClient()
    loadDataWithBaseURL("https://jarvis.local/", RadarHtml.page(lat, lon, zoom, accentColor), "text/html", "utf-8", null)
}

class RadarActivity : AppCompatActivity(), JarvisHandlesInsets, JarvisAtmosphericScreen {
    private var web: WebView? = null
    private var safeTopDp = 0
    private var safeBotDp = 0

    private fun applyRadarSafeInsets() {
        web?.evaluateJavascript(
            "document.documentElement.style.setProperty('--safe-top','${safeTopDp}px');" +
                "document.documentElement.style.setProperty('--safe-bot','${safeBotDp}px');",
            null
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ThemeManager.applyTheme(this)
        val cfg = WeatherSettings(this)
        val pal = WeatherTheme.palette(this, cfg)

        val lat = intent.getDoubleExtra("lat", 20.0)
        val lon = intent.getDoubleExtra("lon", 78.0)
        val root = FrameLayout(this)
        web = newRadarWebView(this, lat, lon, 7, pal.accent).also { wv ->
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    applyRadarSafeInsets()
                }
            }
            root.addView(wv, MATCH_PARENT, MATCH_PARENT)
        }

        val size = dp(48f).toInt()
        val back = IconView(this, Glyph.BACK, pal.skyInk).apply {
            contentDescription = "Back"
            background = WeatherTheme.pillDrawable(this@RadarActivity, pal.controlFill, pal.controlBorder, 24f)
            setOnClickListener {
                ViewSprings.pop(this, 0.9f, 1f)
                finish()
            }
        }
        root.addView(
            back,
            FrameLayout.LayoutParams(size, size).apply {
                gravity = Gravity.TOP or Gravity.START
                setMargins(dp(12f).toInt(), dp(12f).toInt(), 0, 0)
            }
        )
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            (back.layoutParams as FrameLayout.LayoutParams).topMargin = b.top + dp(12f).toInt()
            (back.layoutParams as FrameLayout.LayoutParams).marginStart = b.left + dp(12f).toInt()
            back.requestLayout()
            val d = resources.displayMetrics.density.coerceAtLeast(1f)
            safeTopDp = (b.top / d).toInt()
            safeBotDp = (b.bottom / d).toInt()
            applyRadarSafeInsets()
            ins
        }
    }

    override fun onResume() { super.onResume(); web?.onResume() }
    override fun onPause() { web?.onPause(); super.onPause() }
    override fun onDestroy() { web?.destroy(); web = null; super.onDestroy() }
}
