---
name: immersive-3d-web-architect
description: Build real, interactive, GPU-accelerated Three.js and WebGL2 3D websites with custom PBR lighting, shaders, animations, mobile fallbacks, and runtime checks.
category: THREE_D_WEB
version: 1.0.0
license: MIT
attribution: Synthesized from emiliodominguez/threejs-skills (MIT), cesartevisual/threejs-skills (MIT), deveshpunjabi/3d-website-skill (MIT), and Flaeren/immersive-3d-web (MIT).
---

# Immersive 3D Web Architect (Three.js v0.187+ & WebGL2)

## 1. Non-Negotiable Real 3D Standard
- Never fake a requested 3D experience with flat CSS `rotateY()` cards or static `<svg>` illustrations when the user asked for a 3D interactive website.
- Create real WebGL scenes powered by **Three.js** (`0.187.0`) via ES module `<script type="importmap">` (using `three` + `three/addons/...` from verified ESM CDN like `https://esm.sh/three@0.187.0` or bundled Vite build), or Babylon.js / `@google/model-viewer` when appropriate.
- Always distinguish runnable static+ESM browser bundles from unbuilt React/Vite JSX/TSX source: if writing Vite/R3F `.tsx` files and Node/Vite build cannot run, either build into `dist/` via terminal OR ship an immediately runnable ESM browser build!

## 2. Core Three.js Renderer, Camera & Lighting Pipeline
- Check WebGL support upfront (`canvas.getContext('webgl2') || canvas.getContext('webgl')`); if unavailable, activate a crisp, styled fallback container (never a blank black rectangle).
- Configure `THREE.WebGLRenderer({ canvas, antialias: quality !== 'low', powerPreference: 'high-performance', alpha: true })`:
  - `renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, quality === 'low' ? 1.25 : 2))`
  - `renderer.outputColorSpace = THREE.SRGBColorSpace`
  - `renderer.toneMapping = THREE.ACESFilmicToneMapping`
  - `renderer.toneMappingExposure = 1.1`
  - Enable `PCFSoftShadowMap` on high/medium tiers with capped shadow map sizes (`1024` mobile, `2048` desktop).
- Use `THREE.PMREMGenerator` to synthesize a studio procedural environment texture (`RoomEnvironment` or custom emissive sky dome scene) so metallic/clearcoat `MeshPhysicalMaterial` surfaces reflect crisp specular highlights without external HDR network dependencies!
- Build 3-point sculptural lighting: warm key `DirectionalLight` (casting shadows), cool fill light, high-contrast rim/back light, and subtle `HemisphereLight`.

## 3. Rich 3D Geometry, Materials, Shaders & Interactivity
- Construct layered multi-part procedural 3D assemblies (`THREE.Group`, extruded profiles, `LatheGeometry`, `TubeGeometry`, `IcosahedronGeometry`, instanced particle fields `THREE.InstancedMesh`) or load GLTF/GLB assets with `GLTFLoader` + `DRACOLoader` + `MeshoptDecoder` and proper progress/error UI.
- Write real custom GLSL `ShaderMaterial` / `onBeforeCompile` effects when called for: volumetric atmospheric frescoes, Fresnel energy shells, procedural FBM terrain/liquid waves, holographic scanlines, or starfield depth fog.
- Support direct user interaction:
  - `OrbitControls` with `enableDamping = true`, restrained polar angles, `enableZoom` configured carefully so page scroll isn't hijacked on multi-section sites (zoom enabled on canvas lock / showcase mode, scroll-driven progress outside).
  - Pointer raycasting (`THREE.Raycaster`) for 3D hotspot selection, hover cursors, part inspection/explosion toggles, camera focus tweening, and live configurator controls (material colorway, lighting preset, animation state, exploded view).

## 4. Scroll Choreography, Performance & Resilience
- Sync scroll progress (`window.scrollY` / GSAP ScrollTrigger / Lenis) into smooth damped targets (`THREE.MathUtils.damp(current, target, lambda, dt)`), clamping `dt = Math.min(clock.getDelta(), 0.05)` so tab switching never explodes animations.
- Handle `webglcontextlost` (`e.preventDefault()`, pause RAF, show recovery banner) and `webglcontextrestored` (resume loop).
- Attach `ResizeObserver` / `resize` listener updating `camera.aspect`, `camera.updateProjectionMatrix()`, and `renderer.setSize(...)`.
- Clean up GPU resources on teardown: traverse scene and call `.geometry.dispose()`, `.material.dispose()`, textures `.dispose()`, and `renderer.dispose()`.
- Implement dynamic **Quality Tiers** (`high` / `medium` / `low`) exposed or auto-detected via device memory/mobile viewport, plus `prefers-reduced-motion: reduce` support (pause continuous rotation/camera flythroughs while keeping manual OrbitControls working).
- Never allow synchronous errors, unawaited JSON parse crashes, or unhandled fetch rejections; surface asset errors cleanly in a subtle non-blocking HUD badge.
