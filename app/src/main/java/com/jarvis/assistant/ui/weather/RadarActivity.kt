package com.jarvis.assistant.ui.weather

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.jarvis.assistant.util.JarvisHandlesInsets

/** Live rain radar map. RainViewer needs no API key; free tier = past ~2h of frames, zoom up to 7. */
object RadarHtml {
    fun page(lat: Double, lon: Double, zoom: Int = 6): String = """
<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.css">
<script src="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.js"></script>
<style>
html,body,#map{height:100%;margin:0;background:#0b1220}
.bar{position:absolute;left:10px;right:10px;bottom:10px;z-index:1000;background:rgba(12,18,32,.82);border:1px solid rgba(255,255,255,.2);border-radius:18px;padding:8px 12px;color:#fff;font:13px sans-serif;display:flex;align-items:center;gap:10px}
.bar button{background:rgba(255,255,255,.16);border:0;color:#fff;border-radius:12px;padding:7px 12px;font-size:15px}
.bar input[type=range]{flex:1;accent-color:#5eead4}
#t{min-width:74px;text-align:right}
.legend{position:absolute;top:10px;right:10px;z-index:1000;background:rgba(12,18,32,.82);border-radius:12px;padding:6px 10px;color:#fff;font:11px sans-serif}
.legend i{display:inline-block;width:34px;height:7px;border-radius:4px;background:linear-gradient(90deg,#88ddee,#0099ff,#00cc44,#ffee00,#ff8800,#ff0000,#cc00ff);vertical-align:middle;margin:0 6px}
#msg{position:absolute;top:50%;left:0;right:0;text-align:center;color:#cbd5e1;font:14px sans-serif;z-index:1000}
.pulse{width:16px;height:16px;border-radius:50%;background:#5eead4;border:3px solid #fff;box-shadow:0 0 0 0 rgba(94,234,212,.7);animation:p 1.8s infinite}
@keyframes p{70%{box-shadow:0 0 0 18px rgba(94,234,212,0)}100%{box-shadow:0 0 0 0 rgba(94,234,212,0)}}
</style></head><body>
<div id="map"></div><div id="msg">Loading radar…</div>
<div class="legend">Light<i></i>Heavy</div>
<div class="bar"><button id="play">⏸</button><input id="slider" type="range" min="0" max="0" value="0"><span id="t"></span><button id="loc">◎</button></div>
<script>
var LAT=$lat, LON=$lon;
var map=L.map('map',{zoomControl:false,attributionControl:false,minZoom:3,maxZoom:10}).setView([LAT,LON],$zoom);
L.tileLayer('https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png',{subdomains:'abcd',maxZoom:19}).addTo(map);
L.control.attribution({prefix:false}).addAttribution('© OpenStreetMap © CARTO • Radar RainViewer').addTo(map);
L.marker([LAT,LON],{icon:L.divIcon({className:'',html:'<div class="pulse"></div>',iconSize:[16,16],iconAnchor:[8,8]})}).addTo(map);
var layers=[],frames=[],idx=0,playing=true,timer=null,host='';
var slider=document.getElementById('slider'),tl=document.getElementById('t'),msg=document.getElementById('msg');
function show(i){
  if(!frames.length)return; idx=(i+frames.length)%frames.length;
  layers.forEach(function(l,k){ if(l) l.setOpacity(k===idx?0.75:0); });
  slider.value=idx;
  var d=new Date(frames[idx].time*1000);
  tl.textContent=d.toLocaleTimeString([], {hour:'2-digit',minute:'2-digit'}) + (idx===frames.length-1?' • now':'');
}
function mk(f){return L.tileLayer(host+f.path+'/256/{z}/{x}/{y}/2/1_1.png',{opacity:0,maxNativeZoom:7,maxZoom:10,zIndex:5}).addTo(map);}
function tick(){ if(playing){ show(idx+1); } timer=setTimeout(tick, idx===frames.length-1?1400:550); }
function load(){
  fetch('https://api.rainviewer.com/public/weather-maps.json').then(function(r){return r.json();}).then(function(j){
    host=j.host; frames=(j.radar&&j.radar.past)||[];
    if(!frames.length){msg.textContent='No radar frames available right now.';return;}
    layers.forEach(function(l){map.removeLayer(l);}); layers=frames.map(mk);
    slider.max=frames.length-1; msg.style.display='none'; show(frames.length-1); clearTimeout(timer); timer=setTimeout(tick,800);
  }).catch(function(){msg.textContent='Radar unavailable. Check your connection.';});
}
document.getElementById('play').onclick=function(){playing=!playing;this.textContent=playing?'⏸':'▶';};
slider.oninput=function(){playing=false;document.getElementById('play').textContent='▶';show(parseInt(this.value));};
document.getElementById('loc').onclick=function(){map.flyTo([LAT,LON],7);};
load(); setInterval(load, 600000);
</script></body></html>
""".trimIndent()
}

@SuppressLint("SetJavaScriptEnabled")
internal fun newRadarWebView(ctx: android.content.Context, lat: Double, lon: Double, zoom: Int): WebView = WebView(ctx).apply {
    setBackgroundColor(Color.parseColor("#0B1220"))
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.cacheMode = WebSettings.LOAD_DEFAULT
    webViewClient = WebViewClient()
    loadDataWithBaseURL("https://jarvis.local/", RadarHtml.page(lat, lon, zoom), "text/html", "utf-8", null)
}

class RadarActivity : AppCompatActivity(), JarvisHandlesInsets {
    private var web: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val lat = intent.getDoubleExtra("lat", 20.0); val lon = intent.getDoubleExtra("lon", 78.0)
        val root = FrameLayout(this)
        web = newRadarWebView(this, lat, lon, 7).also { root.addView(it, MATCH_PARENT, MATCH_PARENT) }
        val back = TextView(this).apply {
            text = "‹"; textSize = 28f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; contentDescription = "Back"
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xCC0C1220.toInt()); cornerRadius = 100f; setStroke(2, 0x44FFFFFF) }
            setOnClickListener { finish() }
        }
        val size = (44 * resources.displayMetrics.density).toInt()
        root.addView(back, FrameLayout.LayoutParams(size, size).apply { gravity = Gravity.TOP or Gravity.START; setMargins(size / 4, size / 4, 0, 0) })
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            (back.layoutParams as FrameLayout.LayoutParams).topMargin = b.top + size / 4; back.requestLayout(); ins
        }
    }

    override fun onDestroy() { web?.destroy(); web = null; super.onDestroy() }
}
