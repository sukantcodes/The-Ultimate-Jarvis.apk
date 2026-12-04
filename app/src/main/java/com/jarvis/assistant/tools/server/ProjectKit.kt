package com.jarvis.assistant.tools.server

import com.jarvis.assistant.tools.files.XmlEvents
import com.jarvis.assistant.tools.files.XmlScan
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Starter websites including plain HTML/CSS/JS and real interactive Three.js 0.187.0 3D templates. */
object ProjectScaffolder {
    enum class Template(val label: String) {
        STATIC("Blank page"),
        LANDING("Landing page"),
        APP("Interactive app (to-do list)"),
        GAME("Canvas game (Snake, touch + keyboard)"),
        SHOWCASE_3D("Interactive 3D showcase (Three.js + PBR + GLSL shader + scroll camera)"),
        PRODUCT_VIEWER_3D("3D product viewer & configurator (Three.js PBR + hotspots + exploded view)")
    }

    fun create(dir: File, template: Template, title: String): List<String> {
        val t = title.trim().ifEmpty { "My site" }.replace("<", "&lt;").replace(">", "&gt;")
        val files = when (template) {
            Template.STATIC -> mapOf("index.html" to page(t, "<main><h1>$t</h1><p>Start building here.</p></main>"), "style.css" to baseCss(), "script.js" to "// Your code goes here.\n")
            Template.LANDING -> mapOf("index.html" to page(t, """<header class="hero"><h1>$t</h1><p>A short sentence that says what you do.</p><a class="btn" href="#contact">Get in touch</a></header>
<section class="cards"><article><h2>Fast</h2><p>Loads instantly with no build step.</p></article><article><h2>Simple</h2><p>Plain HTML and CSS you can edit.</p></article><article><h2>Yours</h2><p>Export it and host it anywhere.</p></article></section>
<footer id="contact"><p>Contact: hello@example.com</p></footer>"""), "style.css" to baseCss() + "\n.hero{padding:4rem 1rem;text-align:center;background:linear-gradient(135deg,#1e293b,#334155);color:#fff}\n.btn{display:inline-block;margin-top:1rem;padding:.75rem 1.5rem;border-radius:.5rem;background:#38bdf8;color:#0f172a;text-decoration:none;font-weight:600}\n.cards{display:grid;gap:1rem;grid-template-columns:repeat(auto-fit,minmax(14rem,1fr));padding:2rem 1rem;max-width:60rem;margin:auto}\n.cards article{border:1px solid #cbd5e1;border-radius:.75rem;padding:1rem}\nfooter{text-align:center;padding:2rem 1rem;color:#475569}\n", "script.js" to "")
            Template.APP -> mapOf("index.html" to page(t, "<main><h1>$t</h1><form id=\"f\"><input id=\"in\" placeholder=\"Add a task\" aria-label=\"New task\" required><button>Add</button></form><ul id=\"list\"></ul></main>"), "style.css" to baseCss() + "\nform{display:flex;gap:.5rem}input{flex:1;padding:.6rem}li{padding:.4rem 0;cursor:pointer}li.done{text-decoration:line-through;opacity:.6}\n",
                "script.js" to "const list=document.getElementById('list');let items=[];try{items=JSON.parse(localStorage.getItem('items')||'[]')}catch(e){}\nfunction save(){try{localStorage.setItem('items',JSON.stringify(items))}catch(e){}}\nfunction render(){list.innerHTML='';items.forEach((it,i)=>{const li=document.createElement('li');li.textContent=it.text;if(it.done)li.className='done';li.onclick=()=>{it.done=!it.done;save();render()};list.appendChild(li)})}\ndocument.getElementById('f').onsubmit=e=>{e.preventDefault();const v=document.getElementById('in');items.push({text:v.value,done:false});v.value='';save();render()};render();\n")
            Template.GAME -> mapOf("index.html" to page(t, "<main class=\"g\"><h1>$t</h1><p id=\"score\"></p><canvas id=\"game\" width=\"400\" height=\"400\"></canvas><p class=\"hint\">Arrow keys / WASD, or swipe on the screen.</p></main>"),
                "style.css" to baseCss() + "\n.g{text-align:center;max-width:26rem}canvas{width:100%;max-width:400px;aspect-ratio:1;border-radius:.75rem;touch-action:none;background:#0f172a}.hint{color:#64748b;font-size:.9rem}\n",
                "script.js" to GAME_JS)
            Template.SHOWCASE_3D -> mapOf(
                "index.html" to showcase3dHtml(t),
                "style.css" to showcase3dCss(),
                "src/scene.js" to SHOWCASE_3D_SCENE_JS,
                "src/main.js" to SHOWCASE_3D_MAIN_JS
            )
            Template.PRODUCT_VIEWER_3D -> mapOf(
                "index.html" to productViewer3dHtml(t),
                "style.css" to productViewer3dCss(),
                "src/viewer.js" to PRODUCT_VIEWER_JS,
                "src/main.js" to PRODUCT_VIEWER_MAIN_JS
            )
        }
        dir.mkdirs()
        files.forEach { (n, c) ->
            val target = File(dir, n)
            target.parentFile?.mkdirs()
            target.writeText(c)
        }
        return files.keys.toList()
    }

    private val GAME_JS = """const c=document.getElementById('game'),x=c.getContext('2d'),N=20;let S,dir,next,food,score,best=0,timer,over;
try{best=+localStorage.getItem('best')||0}catch(e){}
function reset(){S=[{x:10,y:10},{x:9,y:10},{x:8,y:10}];dir={x:1,y:0};next=dir;score=0;over=false;place();clearInterval(timer);timer=setInterval(step,110);hud()}
function place(){do{food={x:Math.floor(Math.random()*N),y:Math.floor(Math.random()*N)}}while(S.some(s=>s.x===food.x&&s.y===food.y))}
function hud(){document.getElementById('score').textContent='Score '+score+'  Best '+best}
function step(){dir=next;const h={x:S[0].x+dir.x,y:S[0].y+dir.y};
 if(h.x<0||h.y<0||h.x>=N||h.y>=N||S.some(s=>s.x===h.x&&s.y===h.y)){over=true;clearInterval(timer);if(score>best){best=score;try{localStorage.setItem('best',best)}catch(e){}}hud();draw();return}
 S.unshift(h);if(h.x===food.x&&h.y===food.y){score++;place();hud()}else S.pop();draw()}
function draw(){const u=c.width/N;x.fillStyle='#0f172a';x.fillRect(0,0,c.width,c.height);x.fillStyle='#f43f5e';x.fillRect(food.x*u+2,food.y*u+2,u-4,u-4);
 S.forEach((s,i)=>{x.fillStyle=i?'#22c55e':'#86efac';x.fillRect(s.x*u+1,s.y*u+1,u-2,u-2)});
 if(over){x.fillStyle='rgba(0,0,0,.6)';x.fillRect(0,0,c.width,c.height);x.fillStyle='#fff';x.font='bold 28px system-ui';x.textAlign='center';x.fillText('Game over',c.width/2,c.height/2-6);x.font='16px system-ui';x.fillText('Tap or press Space to play again',c.width/2,c.height/2+22)}}
function turn(nx,ny){if(over){reset();return}if(nx===-dir.x&&ny===-dir.y)return;next={x:nx,y:ny}}
addEventListener('keydown',e=>{const k={ArrowUp:[0,-1],ArrowDown:[0,1],ArrowLeft:[-1,0],ArrowRight:[1,0],w:[0,-1],s:[0,1],a:[-1,0],d:[1,0]}[e.key];if(k){e.preventDefault();turn(k[0],k[1])}else if(e.key===' '&&over)reset()});
let t0=null;c.addEventListener('touchstart',e=>{t0=e.touches[0];e.preventDefault()},{passive:false});
c.addEventListener('touchend',e=>{if(!t0)return;const t=e.changedTouches[0],dx=t.clientX-t0.clientX,dy=t.clientY-t0.clientY;if(Math.max(Math.abs(dx),Math.abs(dy))<20){if(over)reset();return}Math.abs(dx)>Math.abs(dy)?turn(dx>0?1:-1,0):turn(0,dy>0?1:-1);t0=null});
c.addEventListener('click',()=>{if(over)reset()});reset();
"""

    private fun page(title: String, body: String) = "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n<title>$title</title>\n<link rel=\"stylesheet\" href=\"style.css\">\n</head>\n<body>\n$body\n<script src=\"script.js\"></script>\n</body>\n</html>\n"
    private fun baseCss() = "*{box-sizing:border-box}body{margin:0;font-family:system-ui,sans-serif;line-height:1.5;color:#0f172a;background:#f8fafc}main{max-width:40rem;margin:2rem auto;padding:0 1rem}"

    private fun showcase3dHtml(title: String) = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title>
<link rel="stylesheet" href="style.css">
<script type="importmap">
{
  "imports": {
    "three": "https://esm.sh/three@0.187.0",
    "three/addons/": "https://esm.sh/three@0.187.0/examples/jsm/"
  }
}
</script>
</head>
<body>
<div id="webgl-shell" aria-hidden="true">
  <canvas id="scene-canvas"></canvas>
</div>
<div id="webgl-fallback" class="fallback-card" hidden>
  <h2>WebGL Hardware Context Unavailable</h2>
  <p>Your browser context does not currently expose WebGL2/WebGL rendering. Interactive specifications remain available below.</p>
</div>
<header class="hud-bar">
  <span class="brand">$title</span>
  <div class="hud-controls" role="group" aria-label="3D engine quality controls">
    <button id="toggle-spin" type="button" class="pill-btn" aria-pressed="true">Orbit Motion</button>
    <button id="quality-btn" type="button" class="pill-btn">Quality: High</button>
  </div>
</header>
<main class="story">
  <section class="chapter" data-chapter="0">
    <p class="eyebrow">REAL-TIME PBR + CUSTOM GLSL</p>
    <h1>$title</h1>
    <p class="lead">Drag directly on the canvas to orbit the multi-ring core, tap to cast 3D inspection focus, or scroll to glide through camera keyframes.</p>
    <p id="telemetry-readout" class="telemetry" role="status" aria-live="polite">Initializing WebGL engine…</p>
  </section>
  <section class="chapter" data-chapter="1">
    <p class="eyebrow">MATHEMATICAL LIGHTING RIG</p>
    <h2>Studio PMREM &amp; Volumetric Fresnel Core</h2>
    <p>Key shadow directional lighting pairs with custom fragment shader Fresnel energy rims and instanced orbital debris calibrated cleanly to devicePixelRatio.</p>
  </section>
  <section class="chapter" data-chapter="2">
    <p class="eyebrow">RESPONSIVE &amp; RESILIENT</p>
    <h2>60 FPS Clamped Delta &amp; Mobile Fallbacks</h2>
    <p>Automatically respects prefers-reduced-motion, exposes adaptive quality tiers, handles WebGL context loss safely, and tears down GPU buffers cleanly.</p>
  </section>
</main>
<script type="module" src="src/main.js"></script>
</body>
</html>
"""

    private fun showcase3dCss() = """*{box-sizing:border-box}
:root{--bg:#060911;--surface:rgba(13,19,33,.76);--border:rgba(148,163,184,.24);--text:#f1f5f9;--muted:#94a3b8;--accent:#38bdf8}
html,body{margin:0;padding:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,sans-serif;overflow-x:clip}
#webgl-shell{position:fixed;inset:0;z-index:0}
#scene-canvas{width:100%;height:100%;display:block;touch-action:pan-y}
.hud-bar{position:sticky;top:0;z-index:20;display:flex;flex-wrap:wrap;gap:.5rem;align-items:center;justify-content:space-between;padding:.75rem 1rem;background:var(--surface);backdrop-filter:blur(14px);border-bottom:1px solid var(--border)}
.brand{font-weight:700;letter-spacing:.03em;font-size:1rem}
.hud-controls{display:flex;gap:.5rem;flex-wrap:wrap}
.pill-btn{min-width:44px;min-height:44px;padding:.55rem .9rem;border-radius:999px;border:1px solid var(--border);background:rgba(15,23,42,.85);color:var(--text);font:600 .85rem/1.1 system-ui,sans-serif;cursor:pointer}
.pill-btn:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.story{position:relative;z-index:10;max-width:42rem;margin:0 auto;padding:1.5rem 1rem 6rem;pointer-events:none}
.chapter{pointer-events:auto;margin:14vh 0 28vh;padding:1.5rem;border-radius:1.25rem;background:var(--surface);border:1px solid var(--border);backdrop-filter:blur(12px)}
.eyebrow{margin:0 0 .4rem;font-size:.75rem;letter-spacing:.14em;color:var(--accent);font-weight:700}
h1{margin:.2rem 0 .75rem;font-size:clamp(1.9rem,5vw,3.4rem);line-height:1.08}
h2{margin:.2rem 0 .6rem;font-size:clamp(1.35rem,3vw,2rem)}
.lead,p{margin:0;color:var(--muted);line-height:1.55;max-width:62ch}
.telemetry{margin-top:1rem;color:var(--accent);font-size:.85rem;font-family:ui-monospace,monospace}
.fallback-card{margin:4rem auto;max-width:34rem;padding:1.5rem;border-radius:1rem;border:1px solid var(--border);background:var(--surface)}
"""

    private const val SHOWCASE_3D_SCENE_JS = """import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';

export function mountShowcaseScene(canvas, telemetryEl) {
  const gl = canvas.getContext('webgl2') || canvas.getContext('webgl');
  if (!gl) return { supported: false, setQuality() {}, setSpin() {}, dispose() {} };

  let quality = window.innerWidth < 768 ? 'medium' : 'high';
  let spinEnabled = !window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  let scrollTarget = 0;
  let scrollSmooth = 0;
  let rafId = 0;
  let disposed = false;

  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: 'high-performance', alpha: false });
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.15;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;

  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x060911);
  scene.fog = new THREE.FogExp2(0x060911, 0.045);

  const pmrem = new THREE.PMREMGenerator(renderer);
  const envTex = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
  scene.environment = envTex;

  const camera = new THREE.PerspectiveCamera(45, 1, 0.1, 100);
  camera.position.set(0, 1.3, 6.2);

  const controls = new OrbitControls(camera, canvas);
  controls.enableDamping = true;
  controls.enableZoom = false;
  controls.minPolarAngle = 0.35;
  controls.maxPolarAngle = Math.PI * 0.58;

  const hemi = new THREE.HemisphereLight(0x93c5fd, 0x0f172a, 0.7);
  const key = new THREE.DirectionalLight(0xf8fafc, 2.6);
  key.position.set(4, 6, 4);
  key.castShadow = true;
  key.shadow.mapSize.set(1024, 1024);
  const rim = new THREE.PointLight(0x38bdf8, 12, 16);
  rim.position.set(-4, 2, -3);
  scene.add(hemi, key, rim);

  const assembly = new THREE.Group();
  const metalMat = new THREE.MeshPhysicalMaterial({ color: 0x1e293b, metalness: 0.9, roughness: 0.18, clearcoat: 0.9, clearcoatRoughness: 0.08 });
  const accentMat = new THREE.MeshStandardMaterial({ color: 0x38bdf8, emissive: 0x0284c7, emissiveIntensity: 0.55, metalness: 0.7, roughness: 0.2 });

  const shaderMat = new THREE.ShaderMaterial({
    uniforms: { uTime: { value: 0 }, uColor: { value: new THREE.Color(0x38bdf8) } },
    vertexShader: `varying vec3 vNorm; varying vec3 vView; void main(){ vec4 mv = modelViewMatrix * vec4(position,1.0); vNorm = normalize(normalMatrix * normal); vView = normalize(-mv.xyz); gl_Position = projectionMatrix * mv; }`,
    fragmentShader: `uniform float uTime; uniform vec3 uColor; varying vec3 vNorm; varying vec3 vView; void main(){ float fresnel = pow(1.0 - max(dot(normalize(vNorm), normalize(vView)), 0.0), 2.5); float wave = 0.55 + 0.45 * sin(uTime * 2.1 + vNorm.y * 5.0); gl_FragColor = vec4(uColor * (fresnel * 1.4 + 0.18) * wave, fresnel * 0.85 + 0.15); }`,
    transparent: true, blending: THREE.AdditiveBlending, depthWrite: false
  });

  const core = new THREE.Mesh(new THREE.IcosahedronGeometry(1.05, 3), metalMat);
  core.castShadow = true;
  const energyShell = new THREE.Mesh(new THREE.IcosahedronGeometry(1.18, 4), shaderMat);
  const ringA = new THREE.Mesh(new THREE.TorusGeometry(1.75, 0.06, 20, 96), metalMat);
  const ringB = new THREE.Mesh(new THREE.TorusGeometry(2.15, 0.035, 16, 96), accentMat);
  ringB.rotation.x = Math.PI * 0.35;
  assembly.add(core, energyShell, ringA, ringB);
  scene.add(assembly);

  const count = 240;
  const dustGeo = new THREE.OctahedronGeometry(0.035, 0);
  const dust = new THREE.InstancedMesh(dustGeo, accentMat, count);
  const dummy = new THREE.Object3D();
  for (let i = 0; i < count; i++) {
    const angle = (i / count) * Math.PI * 2 * 5;
    const rad = 2.6 + (i % 9) * 0.35;
    dummy.position.set(Math.cos(angle) * rad, ((i % 15) - 7) * 0.35, Math.sin(angle) * rad);
    dummy.updateMatrix();
    dust.setMatrixAt(i, dummy.matrix);
  }
  scene.add(dust);

  const raycaster = new THREE.Raycaster();
  const pointer = new THREE.Vector2();
  function onPointerDown(e) {
    const r = canvas.getBoundingClientRect();
    pointer.x = ((e.clientX - r.left) / r.width) * 2 - 1;
    pointer.y = -((e.clientY - r.top) / r.height) * 2 + 1;
    raycaster.setFromCamera(pointer, camera);
    if (raycaster.intersectObject(assembly, true).length > 0) {
      shaderMat.uniforms.uColor.value.setHSL(Math.random(), 0.85, 0.6);
      if (telemetryEl) telemetryEl.textContent = 'Core harmonic resonance shifted via 3D raycast.';
    }
  }
  canvas.addEventListener('pointerdown', onPointerDown);

  function applySize() {
    const maxDpr = quality === 'low' ? 1.15 : quality === 'medium' ? 1.5 : 2;
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, maxDpr));
    const w = canvas.clientWidth || window.innerWidth;
    const h = canvas.clientHeight || window.innerHeight;
    camera.aspect = w / Math.max(1, h);
    camera.updateProjectionMatrix();
    renderer.setSize(w, h, false);
  }
  applySize();

  const onResize = () => applySize();
  const onScroll = () => {
    const maxScroll = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
    scrollTarget = Math.min(1, Math.max(0, window.scrollY / maxScroll));
  };
  window.addEventListener('resize', onResize);
  window.addEventListener('scroll', onScroll, { passive: true });
  onScroll();

  let lost = false;
  const onLost = (e) => { e.preventDefault(); lost = true; if (telemetryEl) telemetryEl.textContent = 'WebGL context paused; awaiting restore…'; };
  const onRestored = () => { lost = false; applySize(); if (telemetryEl) telemetryEl.textContent = 'WebGL context restored.'; };
  canvas.addEventListener('webglcontextlost', onLost);
  canvas.addEventListener('webglcontextrestored', onRestored);

  const clock = new THREE.Clock();
  let frames = 0;
  let fpsWindow = 0;
  function frame() {
    if (disposed) return;
    rafId = requestAnimationFrame(frame);
    if (lost) return;
    const dt = Math.min(clock.getDelta(), 0.05);
    const t = clock.elapsedTime;
    scrollSmooth = THREE.MathUtils.damp(scrollSmooth, scrollTarget, 5, dt);
    shaderMat.uniforms.uTime.value = t;
    if (spinEnabled) {
      core.rotation.y += dt * 0.45;
      ringA.rotation.x = t * 0.35 + scrollSmooth * Math.PI;
      ringB.rotation.y = -t * 0.5 + scrollSmooth * 1.4;
      dust.rotation.y = t * 0.08;
    }
    camera.position.y = THREE.MathUtils.lerp(1.3, 0.25, scrollSmooth);
    camera.position.z = THREE.MathUtils.lerp(6.2, 4.4, Math.sin(scrollSmooth * Math.PI));
    controls.update();
    renderer.render(scene, camera);

    frames++; fpsWindow += dt;
    if (fpsWindow >= 1 && telemetryEl) {
      telemetryEl.textContent = `WebGL2 Active • ${'$'}{frames} FPS • Tier: ${'$'}{quality.toUpperCase()}`;
      frames = 0; fpsWindow = 0;
    }
  }
  rafId = requestAnimationFrame(frame);

  return {
    supported: true,
    setQuality(next) { quality = next; applySize(); },
    setSpin(next) { spinEnabled = !!next; },
    getStatus() { return { quality, spinEnabled, scroll: scrollSmooth }; },
    dispose() {
      disposed = true;
      cancelAnimationFrame(rafId);
      window.removeEventListener('resize', onResize);
      window.removeEventListener('scroll', onScroll);
      canvas.removeEventListener('pointerdown', onPointerDown);
      canvas.removeEventListener('webglcontextlost', onLost);
      canvas.removeEventListener('webglcontextrestored', onRestored);
      controls.dispose();
      pmrem.dispose();
      envTex.dispose();
      scene.traverse(obj => {
        if (obj.geometry) obj.geometry.dispose();
        if (obj.material) (Array.isArray(obj.material) ? obj.material : [obj.material]).forEach(m => m.dispose());
      });
      renderer.dispose();
    }
  };
}
"""

    private const val SHOWCASE_3D_MAIN_JS = """import { mountShowcaseScene } from './scene.js';

const canvas = document.getElementById('scene-canvas');
const fallback = document.getElementById('webgl-fallback');
const telemetry = document.getElementById('telemetry-readout');
const spinBtn = document.getElementById('toggle-spin');
const qualityBtn = document.getElementById('quality-btn');

const tiers = ['high', 'medium', 'low'];
let tierIdx = window.innerWidth < 768 ? 1 : 0;
let spin = !window.matchMedia('(prefers-reduced-motion: reduce)').matches;

const engine = mountShowcaseScene(canvas, telemetry);
if (!engine.supported) {
  fallback.hidden = false;
  document.getElementById('webgl-shell').hidden = true;
}

function syncButtons() {
  spinBtn.setAttribute('aria-pressed', String(spin));
  spinBtn.textContent = spin ? 'Orbit Motion: On' : 'Orbit Motion: Off';
  qualityBtn.textContent = 'Quality: ' + tiers[tierIdx].toUpperCase();
}
syncButtons();

spinBtn.addEventListener('click', () => {
  spin = !spin;
  engine.setSpin(spin);
  syncButtons();
});

qualityBtn.addEventListener('click', () => {
  tierIdx = (tierIdx + 1) % tiers.length;
  engine.setQuality(tiers[tierIdx]);
  syncButtons();
});

window.addEventListener('pagehide', () => engine.dispose());
"""

    private fun productViewer3dHtml(title: String) = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title>
<link rel="stylesheet" href="style.css">
<script type="importmap">
{
  "imports": {
    "three": "https://esm.sh/three@0.187.0",
    "three/addons/": "https://esm.sh/three@0.187.0/examples/jsm/"
  }
}
</script>
</head>
<body>
<main class="studio">
  <section class="viewport-pane">
    <canvas id="viewer-canvas"></canvas>
    <div id="viewer-fallback" class="fallback" hidden>WebGL unavailable on this device.</div>
    <div id="hotspot-note" class="hotspot-pill" role="status" aria-live="polite">Drag to inspect 360° or tap a component</div>
  </section>
  <aside class="inspector">
    <h1>$title</h1>
    <p class="subtitle">Real-time PBR studio configurator with finish calibration and exploded mechanical inspection.</p>
    <div class="group">
      <h2>Chassis Finish</h2>
      <div class="row">
        <button type="button" class="chip active" data-color="0x1e293b">Obsidian Titanium</button>
        <button type="button" class="chip" data-color="0x1d4ed8">Cobalt Anodized</button>
        <button type="button" class="chip" data-color="0xb45309">Copper Satin</button>
      </div>
    </div>
    <div class="group">
      <h2>Inspection Mode</h2>
      <div class="row">
        <button id="explode-btn" type="button" class="chip" aria-pressed="false">Exploded View</button>
        <button id="reset-btn" type="button" class="chip">Reset Camera</button>
      </div>
    </div>
  </aside>
</main>
<script type="module" src="src/main.js"></script>
</body>
</html>
"""

    private fun productViewer3dCss() = """*{box-sizing:border-box}
:root{--bg:#0b1120;--panel:#111827;--border:#263248;--text:#f8fafc;--muted:#94a3b8;--accent:#38bdf8}
body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,sans-serif}
.studio{display:grid;grid-template-columns:minmax(0,1fr);min-height:100vh}
@media(min-width:820px){.studio{grid-template-columns:1.35fr 1fr}}
.viewport-pane{position:relative;min-height:52vh;background:radial-gradient(circle at 50% 40%,#1e293b,#090d16)}
#viewer-canvas{width:100%;height:100%;display:block;touch-action:none}
.hotspot-pill{position:absolute;left:1rem;right:1rem;bottom:1rem;padding:.65rem 1rem;border-radius:.85rem;background:rgba(15,23,42,.82);border:1px solid var(--border);font-size:.85rem;color:var(--accent)}
.inspector{padding:1.5rem;border-top:1px solid var(--border);background:var(--panel)}
@media(min-width:820px){.inspector{border-top:none;border-left:1px solid var(--border);padding:2.2rem}}
h1{margin:0 0 .4rem;font-size:clamp(1.5rem,3vw,2.2rem)}
.subtitle{margin:0 0 1.5rem;color:var(--muted);line-height:1.5}
.group{margin-bottom:1.5rem}
h2{margin:0 0 .6rem;font-size:.85rem;letter-spacing:.08em;text-transform:uppercase;color:var(--muted)}
.row{display:flex;flex-wrap:wrap;gap:.6rem}
.chip{min-width:44px;min-height:44px;padding:.55rem 1rem;border-radius:.75rem;border:1px solid var(--border);background:#1e293b;color:var(--text);font-weight:600;cursor:pointer}
.chip.active{border-color:var(--accent);box-shadow:0 0 0 1px var(--accent)}
"""

    private const val PRODUCT_VIEWER_JS = """import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';

export function mountProductViewer(canvas, statusEl) {
  if (!(canvas.getContext('webgl2') || canvas.getContext('webgl'))) return { supported: false, dispose() {} };
  let exploded = false, progress = 0, disposed = false, raf = 0;

  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: 'high-performance' });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.shadowMap.enabled = true;

  const scene = new THREE.Scene();
  const pmrem = new THREE.PMREMGenerator(renderer);
  const envTex = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
  scene.environment = envTex;

  const camera = new THREE.PerspectiveCamera(40, 1, 0.1, 60);
  camera.position.set(3.2, 2.1, 4.4);
  const controls = new OrbitControls(camera, canvas);
  controls.enableDamping = true;
  controls.minDistance = 2.2;
  controls.maxDistance = 8.5;

  const key = new THREE.DirectionalLight(0xffffff, 2.4);
  key.position.set(4, 6, 4); key.castShadow = true;
  scene.add(new THREE.HemisphereLight(0xcbd5e1, 0x0f172a, 0.65), key);

  const chassisMat = new THREE.MeshPhysicalMaterial({ color: 0x1e293b, metalness: 0.85, roughness: 0.22, clearcoat: 0.85 });
  const lensMat = new THREE.MeshPhysicalMaterial({ color: 0x38bdf8, metalness: 0.1, roughness: 0.05, transmission: 0.55, thickness: 0.4 });
  const baseRing = new THREE.Mesh(new THREE.CylinderGeometry(1.1, 1.2, 0.45, 48), chassisMat);
  baseRing.userData.part = 'Precision Alloy Base';
  const opticCore = new THREE.Mesh(new THREE.CylinderGeometry(0.68, 0.68, 0.55, 40), lensMat);
  opticCore.userData.part = 'Transmissive Optical Core';
  const cap = new THREE.Mesh(new THREE.CylinderGeometry(0.85, 0.95, 0.28, 48), chassisMat);
  cap.userData.part = 'Top Acoustic Cap';
  scene.add(baseRing, opticCore, cap);

  const raycaster = new THREE.Raycaster(), ptr = new THREE.Vector2();
  const onClick = (e) => {
    const r = canvas.getBoundingClientRect();
    ptr.x = ((e.clientX - r.left) / r.width) * 2 - 1;
    ptr.y = -((e.clientY - r.top) / r.height) * 2 + 1;
    raycaster.setFromCamera(ptr, camera);
    const hits = raycaster.intersectObjects([baseRing, opticCore, cap]);
    if (hits.length && statusEl) statusEl.textContent = 'Selected part: ' + hits[0].object.userData.part;
  };
  canvas.addEventListener('pointerdown', onClick);

  function resize() {
    const w = canvas.clientWidth || 400, h = canvas.clientHeight || 400;
    camera.aspect = w / Math.max(1, h);
    camera.updateProjectionMatrix();
    renderer.setSize(w, h, false);
  }
  resize();
  window.addEventListener('resize', resize);
  const clock = new THREE.Clock();
  function loop() {
    if (disposed) return;
    raf = requestAnimationFrame(loop);
    const dt = Math.min(clock.getDelta(), 0.05);
    progress = THREE.MathUtils.damp(progress, exploded ? 1 : 0, 7, dt);
    baseRing.position.y = -0.35 - progress * 0.55;
    opticCore.position.y = 0.15;
    cap.position.y = 0.65 + progress * 0.6;
    controls.update();
    renderer.render(scene, camera);
  }
  raf = requestAnimationFrame(loop);

  return {
    supported: true,
    setColor(hex) { chassisMat.color.setHex(hex); },
    toggleExplode() { exploded = !exploded; return exploded; },
    resetCamera() { camera.position.set(3.2, 2.1, 4.4); controls.target.set(0, 0.15, 0); controls.update(); },
    dispose() {
      disposed = true; cancelAnimationFrame(raf);
      window.removeEventListener('resize', resize); canvas.removeEventListener('pointerdown', onClick);
      controls.dispose(); pmrem.dispose(); envTex.dispose();
      [baseRing, opticCore, cap].forEach(m => m.geometry.dispose());
      chassisMat.dispose(); lensMat.dispose(); renderer.dispose();
    }
  };
}
"""

    private const val PRODUCT_VIEWER_MAIN_JS = """import { mountProductViewer } from './viewer.js';

const canvas = document.getElementById('viewer-canvas');
const status = document.getElementById('hotspot-note');
const viewer = mountProductViewer(canvas, status);
if (!viewer.supported) document.getElementById('viewer-fallback').hidden = false;

document.querySelectorAll('[data-color]').forEach(btn => {
  btn.addEventListener('click', () => {
    document.querySelectorAll('[data-color]').forEach(b => b.classList.remove('active'));
    btn.classList.add('active');
    viewer.setColor(parseInt(btn.dataset.color, 16));
  });
});

const explodeBtn = document.getElementById('explode-btn');
explodeBtn.addEventListener('click', () => {
  const on = viewer.toggleExplode();
  explodeBtn.classList.toggle('active', on);
  explodeBtn.setAttribute('aria-pressed', String(on));
});

document.getElementById('reset-btn').addEventListener('click', () => viewer.resetCamera());
window.addEventListener('pagehide', () => viewer.dispose());
"""
}

data class BuildReport(val ok: Boolean, val problems: List<String>, val notes: List<String>, val files: Int, val bytes: Long) {
    fun text(): String = (if (ok) "Project check passed" else "Project check found ${problems.size} problem(s)") + " ($files files, $bytes bytes).\n" +
        problems.joinToString("") { "Problem: $it\n" } + notes.joinToString("") { "Note: $it\n" }
}

/**
 * Checks a static site without running it: entry page present, HTML well-formed, every local link/script/stylesheet/
 * image it references exists. A framework project (package.json with a build script) is reported as needing a build,
 * which this phone workspace only does when Node is installed, and that is said plainly rather than faked.
 */
object ProjectBuilder {
    fun isUnbuiltSourceProject(dir: File): Boolean {
        val pkg = File(dir, "package.json")
        val hasDistOrBuild = File(dir, "dist/index.html").isFile || File(dir, "build/index.html").isFile
        if (hasDistOrBuild) return false
        if (pkg.isFile && Regex("\"build\"\\s*:").containsMatchIn(pkg.readText())) {
            val rootIndex = File(dir, "index.html")
            if (!rootIndex.isFile) return true
            val text = rootIndex.readText()
            if (Regex("""src=["'][^"']*\.(tsx?|jsx)["']""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                return true
            }
        }
        val rootIndex = File(dir, "index.html")
        if (rootIndex.isFile) {
            val text = rootIndex.readText()
            if (Regex("""<script[^>]+src=["'][^"']*\.(tsx?|jsx)["']""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                return true
            }
        }
        return false
    }

    fun check(dir: File, nodeAvailable: Boolean = false): BuildReport {
        val problems = ArrayList<String>(); val notes = ArrayList<String>()
        val all = dir.walkTopDown().filter { it.isFile && !it.relativeTo(dir).path.startsWith(".") }.toList()
        val pkg = File(dir, "package.json")
        if (pkg.isFile) {
            val hasBuild = Regex("\"build\"\\s*:").containsMatchIn(pkg.readText())
            if (hasBuild && !File(dir, "dist/index.html").isFile && !File(dir, "build/index.html").isFile)
                notes += if (nodeAvailable) "This project needs a build step (npm run build) before it can be previewed." else "This project needs a build step, and Node.js is not available on this device, so it can not be built or previewed here. Export it and build it on a computer."
        }
        val entry = listOf("dist/index.html", "build/index.html", "index.html").map { File(dir, it) }.firstOrNull { it.isFile }
        if (entry == null) { problems += "There is no index.html."; return BuildReport(false, problems, notes, all.size, all.sumOf { it.length() }) }
        if (isUnbuiltSourceProject(dir) && entry.name == "index.html" && entry.parentFile == dir) {
            problems += "index.html points to unbuilt TypeScript/JSX source modules (.ts/.tsx/.jsx) without a compiled dist/index.html bundle."
        }
        for (html in all.filter { it.extension.lowercase() in setOf("html", "htm") }) {
            val text = html.readText(); val rel = html.relativeTo(dir).path
            XmlScan.balancedError(text.replace(Regex("(?is)<!doctype[^>]*>"), "").let { stripVoid(it) })?.let { problems += "$rel is not well-formed: $it" }
            XmlScan.scan(text, object : XmlEvents {
                override fun start(name: String, attrs: String, selfClosing: Boolean) {
                    val n = XmlScan.local(name).lowercase()
                    val ref = when (n) { "script", "img", "source", "audio", "video", "iframe" -> XmlScan.attr(attrs, "src"); "link" -> XmlScan.attr(attrs, "href"); "a" -> XmlScan.attr(attrs, "href"); else -> null } ?: return
                    if (n == "a" && !(ref.endsWith(".html") || ref.endsWith("/"))) return
                    val t = localTarget(html.parentFile, dir, ref) ?: return
                    if (!t.exists()) problems += "$rel refers to ${ref.take(80)} but that file does not exist."
                }
            })
            if (html == entry && !pkg.isFile && text.length > 80 && !text.contains("viewport", ignoreCase = true)) {
                notes += "$rel lacks a mobile <meta name=\"viewport\"> tag for 320px-768px scaling."
            }
        }
        all.filter { it.extension.lowercase() == "css" }.forEach { css ->
            val content = css.readText()
            Regex("url\\(\\s*['\"]?([^)'\"]+)['\"]?\\s*\\)").findAll(content).forEach { m -> localTarget(css.parentFile, dir, m.groupValues[1])?.let { t -> if (!t.exists()) problems += "${css.relativeTo(dir).path} refers to ${m.groupValues[1].take(80)} which does not exist." } }
            val braceDelta = countOuterBraces(content)
            if (braceDelta != 0) problems += "${css.relativeTo(dir).path} has unbalanced braces (delta=$braceDelta)."
        }
        all.filter { it.extension.lowercase() in setOf("js", "mjs") }.forEach { js ->
            val content = js.readText()
            val relJs = js.relativeTo(dir).path
            val delta = countOuterBraces(content)
            if (delta != 0) problems += "$relJs has unbalanced braces (possible truncation, delta=$delta)."
            Regex("""import\s+(?:[\s\S]*?\s+from\s+)?['"](\.[^'"]+)['"]""").findAll(content).forEach { m ->
                localTarget(js.parentFile, dir, m.groupValues[1])?.let { t ->
                    if (!t.exists()) problems += "$relJs imports '${m.groupValues[1]}' which does not exist."
                }
            }
            Regex("""['"](\.?\.?/[^'"]+\.(?:glb|gltf|hdr|exr|bin|png|jpg|jpeg|webp|wasm|glsl))['"]""", RegexOption.IGNORE_CASE)
                .findAll(content).forEach { m ->
                    localTarget(js.parentFile, dir, m.groupValues[1])?.let { t ->
                        if (!t.exists()) problems += "$relJs references 3D/media asset '${m.groupValues[1]}' which does not exist."
                    }
                }
        }
        all.filter { it.extension.lowercase() == "json" }.forEach { j -> try { com.google.gson.JsonParser.parseString(j.readText()) } catch (e: Exception) { problems += "${j.relativeTo(dir).path} is not valid JSON." } }
        if (all.sumOf { it.length() } > 20L * 1024 * 1024) notes += "The project is larger than 20 MB."
        return BuildReport(problems.isEmpty(), problems.distinct(), notes, all.size, all.sumOf { it.length() })
    }

    private fun countOuterBraces(code: String): Int {
        var depth = 0
        var inSingle = false
        var inDouble = false
        var inBacktick = false
        var escape = false
        for (ch in code) {
            if (escape) { escape = false; continue }
            if (ch == '\\' && (inSingle || inDouble || inBacktick)) { escape = true; continue }
            when (ch) {
                '\'' -> if (!inDouble && !inBacktick) inSingle = !inSingle
                '"' -> if (!inSingle && !inBacktick) inDouble = !inDouble
                '`' -> if (!inSingle && !inDouble) inBacktick = !inBacktick
                '{' -> if (!inSingle && !inDouble && !inBacktick) depth++
                '}' -> if (!inSingle && !inDouble && !inBacktick) depth--
            }
        }
        return depth
    }

    private fun stripVoid(html: String) = html.replace(Regex("<(meta|link|img|br|hr|input|source|area|base|col|embed|wbr|track)\\b([^>]*?)/?>", RegexOption.IGNORE_CASE), "<$1$2/>")

    private fun localTarget(base: File, root: File, ref: String): File? {
        val r = ref.trim()
        if (r.isEmpty() || r.startsWith("#") || r.startsWith("data:") || r.startsWith("mailto:") || r.startsWith("javascript:") || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(r) || r.startsWith("//")) return null
        val path = try { URI(r).path } catch (e: Exception) { return null } ?: return null
        val f = if (path.startsWith("/")) File(root, path.trimStart('/')) else File(base, path)
        return if (f.isDirectory) File(f, "index.html") else f
    }
}

/** Snapshots and exports of a project, as ZIP files kept in the workspace. */
object ProjectArchive {
    private val skip = Regex("(^|/)(\\.git|node_modules|\\.snapshots)(/|$)")

    fun zip(dir: File): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(dir).path.replace(File.separatorChar, '/')
                if (skip.containsMatchIn(rel) || java.nio.file.Files.isSymbolicLink(f.toPath())) return@forEach
                z.putNextEntry(ZipEntry(rel)); z.write(f.readBytes()); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun snapshot(dir: File, label: String): File {
        val snaps = File(dir.parentFile, ".snapshots").also { it.mkdirs() }
        val f = File(snaps, "${dir.name}-${label.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { System.currentTimeMillis().toString() }}.zip")
        f.writeBytes(zip(dir)); return f
    }

    fun list(dir: File): List<File> = File(dir.parentFile, ".snapshots").listFiles { f -> f.name.startsWith(dir.name + "-") && f.extension == "zip" }?.sortedBy { it.name }.orEmpty()

    /** Replaces the project's files with the snapshot. Existing files not in the snapshot are removed. */
    fun restore(dir: File, snapshot: File) {
        val limits = com.jarvis.assistant.tools.files.ExtractionLimits()
        val data = com.jarvis.assistant.tools.files.SafeZip.read(snapshot.readBytes(), limits) { true }
        dir.walkTopDown().filter { it.isFile }.filter { !skip.containsMatchIn(it.relativeTo(dir).path.replace(File.separatorChar, '/')) }.forEach { it.delete() }
        val canon = dir.canonicalFile
        for ((name, bytes) in data) {
            val t = File(canon, name).canonicalFile
            if (!t.path.startsWith(canon.path + File.separator)) throw IllegalStateException("Unsafe entry in snapshot.")
            t.parentFile.mkdirs(); t.writeBytes(bytes)
        }
    }
}
