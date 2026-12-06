package com.jarvis.assistant.presentation

import com.google.gson.Gson
import com.jarvis.assistant.perf.JarvisPerformanceGovernor

/**
 * Generates the self-contained WebGL (`three.min.js`) + CSS Motion stage HTML for live
 * preview, interactive element selection, 12-transition choreography, timeline playback,
 * and 3D PNG snapshot capture inside Android WebView & Presentation Studio.
 */
object PresentationWebRenderer {

    fun buildStageHtml(deck: PresentationDeck, initialSlideIndex: Int = 0): String {
        val deckJson = Gson().toJson(deck)
        val tier = JarvisPerformanceGovernor.currentTier
        val dprCap = tier.webGlDprCap
        val targetFps = tier.orbTargetFps
        val p = deck.preset

        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"/>
<title>${escHtml(deck.title)}</title>
<script src="file:///android_asset/three.min.js"></script>
<style>
  :root {
    --bg: #${p.bgHex};
    --surface: #${p.surfaceHex};
    --accent: #${p.accentHex};
    --secondary: #${p.secondaryHex};
    --ink: #${p.textPrimaryHex};
    --muted: #${p.textMutedHex};
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  html, body {
    width: 100%; height: 100%; overflow: hidden;
    background: var(--bg); color: var(--ink);
    font-family: 'Inter', -apple-system, BlinkMacSystemFont, sans-serif;
    user-select: none; -webkit-tap-highlight-color: transparent;
  }
  #stageWrap {
    position: relative; width: 100vw; height: 100vh; overflow: hidden;
    background: radial-gradient(circle at 82% 20%, color-mix(in srgb, var(--accent) 18%, transparent), transparent 55%),
                radial-gradient(circle at 18% 82%, color-mix(in srgb, var(--secondary) 16%, transparent), transparent 55%),
                var(--bg);
  }
  #threeCanvas {
    position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; z-index: 1;
  }
  #slidesHost {
    position: relative; width: 100%; height: 100%; z-index: 2; perspective: 1400px;
  }
  .slide-layer {
    position: absolute; inset: 0; width: 100%; height: 100%;
    transition: transform 0.65s cubic-bezier(.22,.85,.3,1), opacity 0.65s ease, clip-path 0.68s ease, filter 0.65s ease;
    transform-style: preserve-3d;
  }
  .el-box {
    position: absolute; transition: transform 0.55s cubic-bezier(.2,.9,.25,1), opacity 0.55s ease;
    cursor: pointer; border-radius: 14px; padding: 6px 10px;
  }
  .el-box.selected { outline: 2px dashed var(--accent); background: rgba(255,255,255,0.05); }
  .el-heading { font-size: clamp(19px, 3.8vw, 38px); font-weight: 800; line-height: 1.12; letter-spacing: -0.02em; }
  .el-subtitle { font-size: clamp(11px, 1.8vw, 17px); color: var(--muted); line-height: 1.35; }
  .el-bullets ul { list-style: none; display: flex; flex-direction: column; gap: 10px; }
  .el-bullets li {
    position: relative; padding-left: 20px; font-size: clamp(11px, 1.65vw, 16px); line-height: 1.4;
    background: color-mix(in srgb, var(--surface) 78%, transparent);
    border: 1px solid color-mix(in srgb, var(--accent) 26%, transparent);
    border-radius: 12px; padding: 10px 14px 10px 28px;
  }
  .el-bullets li::before {
    content: ''; position: absolute; left: 11px; top: 50%; transform: translateY(-50%);
    width: 7px; height: 7px; border-radius: 50%; background: var(--accent);
    box-shadow: 0 0 10px var(--accent);
  }
  .metric-card {
    height: 100%; display: flex; flex-direction: column; justify-content: center; gap: 6px;
    background: color-mix(in srgb, var(--surface) 88%, transparent);
    border: 1px solid color-mix(in srgb, var(--accent) 42%, transparent);
    border-radius: 18px; padding: 14px 16px;
    box-shadow: 0 12px 28px rgba(0,0,0,0.28);
  }
  .metric-val { font-size: clamp(20px, 4vw, 40px); font-weight: 800; color: var(--accent); }
  .metric-lbl { font-size: clamp(10px, 1.5vw, 14px); color: var(--muted); }
  .chart-card, .table-card {
    height: 100%; background: color-mix(in srgb, var(--surface) 88%, transparent);
    border: 1px solid color-mix(in srgb, var(--secondary) 38%, transparent);
    border-radius: 16px; padding: 12px; display: flex; flex-direction: column;
  }
  .data-table { width: 100%; border-collapse: collapse; font-size: clamp(10px, 1.4vw, 13.5px); }
  .data-table th {
    text-align: left; padding: 8px 10px; color: var(--accent);
    border-bottom: 1px solid color-mix(in srgb, var(--accent) 45%, transparent);
  }
  .data-table td {
    padding: 8px 10px; border-bottom: 1px solid rgba(255,255,255,0.08);
  }
  .three-badge {
    position: absolute; bottom: 10px; right: 12px; font-size: 10px; padding: 4px 9px;
    border-radius: 99px; background: color-mix(in srgb, var(--surface) 85%, transparent);
    border: 1px solid color-mix(in srgb, var(--accent) 55%, transparent); color: var(--accent);
  }
  #hudFooter {
    position: absolute; bottom: 8px; left: 14px; font-size: 10px; color: var(--muted); z-index: 4; opacity: 0.75;
  }

  /* 12 Transition Enter States */
  .tr-PORTAL_MORPH.enter { transform: scale(0.84) rotateY(14deg); opacity: 0; }
  .tr-FOLD_UNFOLD.enter { transform: rotateX(-58deg); opacity: 0; }
  .tr-GLASS_SHATTER_SWEEP.enter { clip-path: inset(0 100% 0 0); opacity: 0.4; }
  .tr-DEPTH_ORBIT.enter { transform: translateZ(-260px) translateX(28%); opacity: 0; }
  .tr-LIQUID_IRIS.enter { clip-path: circle(2% at 50% 50%); opacity: 0; }
  .tr-KINETIC_WIPE.enter { transform: translateY(22%); opacity: 0; }
  .tr-PARALLAX_GLIDE.enter { transform: translateX(35%) scale(0.95); opacity: 0; }
  .tr-STAGGER_CASCADE.enter { clip-path: polygon(0 0, 0 0, 0 100%, 0 100%); opacity: 0; }
  .tr-WARP_DISSOLVE.enter { filter: blur(12px); transform: scale(1.06); opacity: 0; }
  .tr-ORIGAMI_PEEL.enter { transform: perspective(900px) rotateY(-40deg) translateX(18%); opacity: 0; }
  .tr-VORTEX_FLIP.enter { transform: rotateZ(-8deg) scale(0.82); opacity: 0; }
  .tr-NONE.enter { opacity: 1; }
  .slide-layer.active {
    transform: none; opacity: 1; filter: none; clip-path: inset(0 0 0 0);
  }
</style>
</head>
<body>
<div id="stageWrap">
  <canvas id="threeCanvas"></canvas>
  <div id="slidesHost"></div>
  <div id="hudFooter"></div>
</div>
<script>
(function(){
  const DECK = $deckJson;
  let currentIdx = Math.max(0, Math.min(${initialSlideIndex}, DECK.slides.length - 1));
  let selectedElId = null;
  let timelineTimer = null;
  let currentTimelineMs = 0;

  // WebGL Three.js 3D Engine
  let renderer = null, scene = null, camera = null, activeMeshGroup = null, rafId = 0, lastFrame = 0;
  const maxDpr = Math.min(window.devicePixelRatio || 1, $dprCap);
  const minFrameMs = 1000 / Math.max(24, $targetFps);
  const canvas = document.getElementById('threeCanvas');

  function initThree() {
    if (typeof THREE === 'undefined') return false;
    try {
      renderer = new THREE.WebGLRenderer({ canvas: canvas, alpha: true, antialias: true, preserveDrawingBuffer: true });
      renderer.setPixelRatio(maxDpr);
      renderer.setSize(window.innerWidth, window.innerHeight);
      scene = new THREE.Scene();
      camera = new THREE.PerspectiveCamera(45, window.innerWidth / Math.max(1, window.innerHeight), 0.1, 100);
      camera.position.set(0, 0.2, 6.2);
      const ambient = new THREE.AmbientLight(0xffffff, 0.75);
      const key = new THREE.DirectionalLight('#${p.accentHex}', 1.8);
      key.position.set(4, 5, 5);
      const rim = new THREE.PointLight('#${p.secondaryHex}', 2.2, 18);
      rim.position.set(-4, -3, 3);
      scene.add(ambient, key, rim);
      window.addEventListener('resize', () => {
        if (!renderer || !camera) return;
        camera.aspect = window.innerWidth / Math.max(1, window.innerHeight);
        camera.updateProjectionMatrix();
        renderer.setSize(window.innerWidth, window.innerHeight);
      });
      return true;
    } catch (e) { return false; }
  }

  function build3dModel(kind) {
    if (!scene || typeof THREE === 'undefined') return;
    if (activeMeshGroup) { scene.remove(activeMeshGroup); activeMeshGroup = null; }
    if (!kind || kind === 'NONE') { renderer.clear(); return; }
    const g = new THREE.Group();
    const accentMat = new THREE.MeshPhysicalMaterial({
      color: '#${p.accentHex}', emissive: '#${p.accentHex}', emissiveIntensity: 0.22,
      roughness: 0.18, metalness: 0.35, wireframe: false, transparent: true, opacity: 0.85
    });
    const wireMat = new THREE.MeshBasicMaterial({ color: '#${p.secondaryHex}', wireframe: true, transparent: true, opacity: 0.6 });

    if (kind === 'GLASS_PRISM') {
      g.add(new THREE.Mesh(new THREE.IcosahedronGeometry(1.45, 0), accentMat));
      g.add(new THREE.Mesh(new THREE.IcosahedronGeometry(1.75, 1), wireMat));
    } else if (kind === 'ORBITAL_ATOM') {
      g.add(new THREE.Mesh(new THREE.SphereGeometry(0.58, 24, 24), accentMat));
      for (let i = 0; i < 3; i++) {
        const ring = new THREE.Mesh(new THREE.TorusGeometry(1.55, 0.04, 12, 64), i % 2 === 0 ? accentMat : wireMat);
        ring.rotation.x = i * 0.9; ring.rotation.y = i * 0.65;
        g.add(ring);
      }
    } else if (kind === 'DATA_HELIX') {
      for (let i = -8; i <= 8; i++) {
        const angle = i * 0.45, y = i * 0.22;
        const n1 = new THREE.Mesh(new THREE.SphereGeometry(0.11, 12, 12), accentMat);
        n1.position.set(Math.cos(angle) * 1.1, y, Math.sin(angle) * 1.1);
        const n2 = new THREE.Mesh(new THREE.SphereGeometry(0.11, 12, 12), wireMat);
        n2.position.set(-Math.cos(angle) * 1.1, y, -Math.sin(angle) * 1.1);
        g.add(n1, n2);
      }
    } else if (kind === 'TERRAIN_WAVE') {
      const plane = new THREE.Mesh(new THREE.PlaneGeometry(3.4, 2.4, 16, 12), wireMat);
      plane.rotation.x = -0.75;
      const pos = plane.geometry.attributes.position;
      for (let i = 0; i < pos.count; i++) {
        const vx = pos.getX(i), vy = pos.getY(i);
        pos.setZ(i, Math.sin(vx * 2.1) * Math.cos(vy * 2.1) * 0.35);
      }
      plane.geometry.computeVertexNormals();
      g.add(plane);
    } else if (kind === 'ARCHITECTURAL_CUBE') {
      g.add(new THREE.Mesh(new THREE.BoxGeometry(1.65, 1.65, 1.65), accentMat));
      g.add(new THREE.Mesh(new THREE.BoxGeometry(2.1, 2.1, 2.1), wireMat));
    } else {
      g.add(new THREE.Mesh(new THREE.SphereGeometry(1.5, 22, 16), wireMat));
      g.add(new THREE.Mesh(new THREE.OctahedronGeometry(0.92, 0), accentMat));
    }
    // Offset cleanly right so text on left stays crisp
    g.position.set(1.55, 0.0, 0);
    activeMeshGroup = g;
    scene.add(g);
  }

  function animateThree(ts) {
    rafId = requestAnimationFrame(animateThree);
    if (!renderer || !scene || !camera) return;
    if (ts - lastFrame < minFrameMs) return;
    lastFrame = ts;
    if (activeMeshGroup) {
      activeMeshGroup.rotation.y += 0.008;
      activeMeshGroup.rotation.x = Math.sin(ts * 0.0007) * 0.22;
    }
    renderer.render(scene, camera);
  }

  function buildChartHtml(chart) {
    if (!chart || !chart.series || !chart.series.length) return '';
    const vals = chart.series[0].values || [];
    const cats = chart.categories || [];
    const maxV = Math.max(1, ...vals);
    if (chart.kind === 'DONUT') {
      let total = vals.reduce((a, b) => a + b, 0) || 1;
      const rows = vals.map((v, i) => '<div style="display:flex;justify-content:space-between;padding:4px 0;border-bottom:1px solid rgba(255,255,255,0.08)"><span>' + (cats[i] || ('Item ' + (i+1))) + '</span><strong style="color:var(--accent)">' + Math.round(v*100/total) + '%</strong></div>').join('');
      return '<div class="chart-card"><div style="font-weight:700;margin-bottom:8px">' + chart.title + '</div><div style="flex:1;display:flex;flex-direction:column;justify-content:center">' + rows + '</div></div>';
    }
    const bars = vals.map((v, i) => {
      const hPct = Math.max(8, Math.round((v / maxV) * 100));
      return '<div style="flex:1;display:flex;flex-direction:column;align-items:center;justify-content:flex-end;height:100%">' +
             '<span style="font-size:11px;color:var(--accent);margin-bottom:4px">' + v + '</span>' +
             '<div style="width:62%;height:' + hPct + '%;background:linear-gradient(180deg,var(--accent),var(--secondary));border-radius:8px 8px 3px 3px;transition:height .6s ease"></div>' +
             '<span style="font-size:10px;color:var(--muted);margin-top:5px">' + (cats[i] || '') + '</span></div>';
    }).join('');
    return '<div class="chart-card"><div style="font-weight:700;margin-bottom:8px;font-size:13px">' + chart.title + '</div><div style="flex:1;display:flex;align-items:flex-end;gap:10px;padding-top:10px">' + bars + '</div></div>';
  }

  function buildTableHtml(tbl) {
    if (!tbl) return '';
    const hdr = '<tr>' + (tbl.headers || []).map(h => '<th>' + h + '</th>').join('') + '</tr>';
    const rws = (tbl.rows || []).map(r => '<tr>' + r.map(c => '<td>' + c + '</td>').join('') + '</tr>').join('');
    return '<div class="table-card"><table class="data-table"><thead>' + hdr + '</thead><tbody>' + rws + '</tbody></table></div>';
  }

  function renderSlide(idx, immediate) {
    currentIdx = Math.max(0, Math.min(idx, DECK.slides.length - 1));
    const slide = DECK.slides[currentIdx];
    const host = document.getElementById('slidesHost');
    host.innerHTML = '';

    const layer = document.createElement('div');
    const trClass = 'tr-' + (slide.transition || 'DEPTH_ORBIT');
    layer.className = 'slide-layer ' + trClass + (immediate ? ' active' : ' enter');

    (slide.elements || []).forEach((el, eIdx) => {
      const box = document.createElement('div');
      box.className = 'el-box' + (el.id === selectedElId ? ' selected' : '');
      box.style.left = el.xPct + '%';
      box.style.top = el.yPct + '%';
      box.style.width = el.wPct + '%';
      box.style.height = el.hPct + '%';

      const anim = el.animation || { type: 'FADE_RISE', delayMs: 120, durationMs: 500 };
      if (!immediate && anim.type !== 'NONE') {
        box.style.opacity = '0';
        box.style.transform = anim.type === 'SCALE_SNAP' ? 'scale(0.88)' : 'translateY(18px)';
        setTimeout(() => {
          box.style.opacity = '1';
          box.style.transform = 'none';
        }, anim.delayMs || (100 + eIdx * 120));
      }

      if (el.kind === 'HEADING') {
        box.innerHTML = '<div class="el-heading">' + (el.text || el.title || '') + '</div>';
      } else if (el.kind === 'SUBTITLE' || el.kind === 'BODY') {
        box.innerHTML = '<div class="el-subtitle">' + (el.text || '') + '</div>';
      } else if (el.kind === 'BULLETS') {
        const lis = (el.bullets || []).map(b => '<li>' + b + '</li>').join('');
        box.innerHTML = '<div class="el-bullets"><ul>' + lis + '</ul></div>';
      } else if (el.kind === 'METRIC_CARD') {
        box.innerHTML = '<div class="metric-card"><div class="metric-val">' + (el.metricValue || '') + '</div><div class="metric-lbl">' + (el.title || '') + '</div></div>';
      } else if (el.kind === 'CHART') {
        box.innerHTML = buildChartHtml(el.chart);
      } else if (el.kind === 'TABLE') {
        box.innerHTML = buildTableHtml(el.table);
      } else if (el.kind === 'THREE_D_SCENE') {
        box.innerHTML = '<div class="three-badge">WebGL 3D: ' + (slide.threeDModel || 'Active') + '</div>';
      } else if (el.kind === 'IMAGE' && el.imagePath) {
        box.innerHTML = '<img src="file://' + el.imagePath + '" style="width:100%;height:100%;object-fit:cover;border-radius:12px"/>';
      }

      box.onclick = (ev) => {
        ev.stopPropagation();
        selectedElId = el.id;
        renderSlide(currentIdx, true);
        if (window.PresentationBridge && window.PresentationBridge.onElementTapped) {
          window.PresentationBridge.onElementTapped(currentIdx, el.id);
        }
      };
      layer.appendChild(box);
    });

    host.appendChild(layer);
    if (!immediate) {
      requestAnimationFrame(() => requestAnimationFrame(() => layer.classList.add('active')));
    }
    build3dModel(slide.threeDModel);
    document.getElementById('hudFooter').textContent =
      (currentIdx + 1) + ' / ' + DECK.slides.length + ' · ' + slide.transition + ' · ' + DECK.preset;
  }

  window.PresentationStage = {
    goToSlide: (idx) => { renderSlide(idx, false); },
    seekTimelineMs: (ms) => {
      currentTimelineMs = ms;
      const boxEls = document.querySelectorAll('.el-box');
      const slide = DECK.slides[currentIdx];
      (slide.elements || []).forEach((el, i) => {
        const dom = boxEls[i];
        if (!dom) return;
        const start = (el.animation && el.animation.delayMs) || 0;
        const visible = ms >= start;
        dom.style.opacity = visible ? '1' : '0.25';
        dom.style.transform = visible ? 'none' : 'translateY(14px)';
      });
    },
    capture3dPng: () => {
      try {
        if (renderer && scene && camera) renderer.render(scene, camera);
        return canvas.toDataURL('image/png');
      } catch (e) { return ''; }
    }
  };

  initThree();
  animateThree(0);
  renderSlide(currentIdx, false);
})();
</script>
</body>
</html>
""".trimIndent()
    }

    private fun escHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
