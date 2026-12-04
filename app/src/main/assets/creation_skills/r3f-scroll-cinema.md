---
name: r3f-scroll-cinema
description: Build React Three Fiber v9, Drei v10, GSAP ScrollTrigger, Lenis, Motion, rapier physics, and postprocessing 3D experiences with zero frame drops.
category: ANIMATION_MOTION
version: 1.0.0
license: MIT
attribution: Synthesized from vercel-labs/agent-skills (MIT), emiliodominguez/threejs-skills (MIT), nguyenanhducdeveloper86/animation-skill (MIT), and liuchiawei/agent-skills (Apache-2.0).
---

# R3F, Drei, GSAP Scroll & Motion Choreography

## 1. Pinned Compatible Ecosystem Versions
- Core R3F stack: `react@^19.0.0`, `three@0.187.0`, `@react-three/fiber@9.8.2`, `@react-three/drei@10.7.9`.
- Optional companions: `@react-three/postprocessing@3.2.2`, `@react-three/rapier@2.2.0` (physics), `lenis@1.3.30` (MIT smooth scroll), `motion@15.0.0` (MIT UI motion), `gsap@3.15.1` (note: GSAP Standard License — free for standard/non-exclusive commercial use; note licensing terms in README when distributing), `@theatre/core@0.7.2` (Apache-2.0 timeline choreography; legacy cadence caveat), `@google/model-viewer@4.4.0` (Apache-2.0 AR/product viewer).

## 2. React Three Fiber Performance Rules
- **Never call React `setState` inside `useFrame`**: mutate `ref.current` transforms, uniform `.value`s, and damped camera positions directly inside `useFrame((state, delta) => { const dt = Math.min(delta, 0.05); ... })`.
- Wrap async `useGLTF` / `<Environment>` assets in `<Suspense fallback={<LoadingSceneFallback />}>` and an Error Boundary so missing network assets fall back to procedural geometry instead of crashing the canvas.
- Dispose manually allocated textures/geometries/materials inside `useEffect(() => () => resource.dispose(), [resource])`.
- Share geometries and materials via `useMemo`; use `<Instances>` / `THREE.InstancedMesh` whenever rendering >= 20 similar meshes.
- Pin `<Canvas dpr={[1, 2]} shadows gl={{ antialias: true, powerPreference: 'high-performance' }}>` and adapt effects for mobile viewports (`width < 768px` disables heavy DOF/SSAO passes and drops bloom samples).

## 3. Scroll-Driven Camera & DOM Synchronization
- Drive multi-act hero-to-product-to-spec-to-CTA camera keyframes cleanly from normalized scroll progress `p in [0, 1]` using `CatmullRomCurve3` splines or keyframe interpolation with smooth damping.
- Keep pointer-events intentional: `.webgl-stage { pointer-events: none; position: fixed; inset: 0; }` on backdrop scroll narratives (enabling `pointer-events: auto` only in interactive inspect sections), so touch scrolling works naturally on phones without getting trapped inside the canvas.
- Honor `prefers-reduced-motion: reduce`: freeze scroll-driven camera sweeps and particle turbulence to an intentional high-craft hero still composition while preserving accessible DOM navigation.

## 4. Build Output Awareness
- If writing a Vite + React + R3F codebase on Android where Node/npm may not be installed in the sandbox, detect Node availability first. If `npm run build` cannot produce `dist/index.html`, either guide Termux build execution or produce a zero-bundler ESM browser app so the user gets an immediately playable preview!
