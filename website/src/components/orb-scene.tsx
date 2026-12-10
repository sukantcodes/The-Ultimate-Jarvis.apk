"use client";

import { useEffect, useRef } from "react";

export function OrbScene() {
  const mount = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!mount.current) return;
    const target = mount.current;
    let disposed = false;
    let cleanup = () => undefined;
    void import("three").then((THREE) => {
      if (disposed) return;
      const scene = new THREE.Scene();
      scene.fog = new THREE.FogExp2(0x05070b, .085);
      const camera = new THREE.PerspectiveCamera(42, target.clientWidth / target.clientHeight, .1, 100);
      camera.position.set(0, .1, 7.4);
      const renderer = new THREE.WebGLRenderer({ antialias: window.devicePixelRatio < 2, alpha: true, powerPreference: "high-performance" });
      renderer.setPixelRatio(Math.min(window.devicePixelRatio, window.innerWidth < 700 ? 1.25 : 1.7));
      renderer.setSize(target.clientWidth, target.clientHeight);
      renderer.outputColorSpace = THREE.SRGBColorSpace;
      target.appendChild(renderer.domElement);

      const group = new THREE.Group();
      group.position.x = window.innerWidth < 800 ? .8 : 2.4;
      scene.add(group);
      const core = new THREE.Mesh(new THREE.IcosahedronGeometry(1.04, 5), new THREE.MeshPhysicalMaterial({ color: 0x70e7f4, emissive: 0x126574, emissiveIntensity: 1.25, roughness: .16, metalness: .12, transmission: .3, transparent: true, opacity: .9 }));
      group.add(core);
      const wire = new THREE.Mesh(new THREE.IcosahedronGeometry(1.2, 3), new THREE.MeshBasicMaterial({ color: 0xeaf2fa, wireframe: true, transparent: true, opacity: .12 }));
      group.add(wire);
      const rings: InstanceType<typeof THREE.Mesh>[] = [];
      [[1.65, .01], [2.05, .006], [2.52, .004]].forEach(([r, tube], i) => {
        const ring = new THREE.Mesh(new THREE.TorusGeometry(r, tube, 8, 180), new THREE.MeshBasicMaterial({ color: i === 1 ? 0x8a7cff : 0x70e7f4, transparent: true, opacity: .42 - i * .1 }));
        ring.rotation.set(1.05 + i * .34, i * .42, i * .2);
        group.add(ring); rings.push(ring);
      });
      const starCount = window.innerWidth < 700 ? 350 : 800;
      const positions = new Float32Array(starCount * 3);
      for (let i = 0; i < starCount * 3; i += 3) { positions[i] = (Math.random() - .5) * 18; positions[i+1] = (Math.random() - .5) * 12; positions[i+2] = (Math.random() - .5) * 10; }
      const geometry = new THREE.BufferGeometry(); geometry.setAttribute("position", new THREE.BufferAttribute(positions, 3));
      const stars = new THREE.Points(geometry, new THREE.PointsMaterial({ color: 0x70e7f4, size: .018, transparent: true, opacity: .48 }));
      scene.add(stars);
      scene.add(new THREE.PointLight(0x70e7f4, 15, 14).translateX(2));
      const violet = new THREE.PointLight(0x8a7cff, 9, 12); violet.position.set(4, -2, 3); scene.add(violet);
      let pointerX = 0, pointerY = 0, frame = 0;
      const pointer = (event: PointerEvent) => { pointerX = event.clientX / innerWidth - .5; pointerY = event.clientY / innerHeight - .5; };
      window.addEventListener("pointermove", pointer, { passive: true });
      const clock = new THREE.Clock();
      const animate = () => {
        const t = clock.getElapsedTime();
        core.rotation.y = t * .12; core.rotation.x = Math.sin(t * .3) * .08;
        wire.rotation.set(t * -.08, t * .11, t * .04);
        rings.forEach((ring, i) => { ring.rotation.z += .0014 * (i % 2 ? -1 : 1); ring.rotation.y += .0006; });
        group.rotation.y += (pointerX * .28 - group.rotation.y) * .025;
        group.rotation.x += (-pointerY * .18 - group.rotation.x) * .025;
        stars.rotation.y = t * .008;
        renderer.render(scene, camera); frame = requestAnimationFrame(animate);
      };
      animate();
      const resize = () => { camera.aspect = target.clientWidth / target.clientHeight; camera.updateProjectionMatrix(); renderer.setSize(target.clientWidth, target.clientHeight); group.position.x = window.innerWidth < 800 ? .8 : 2.4; };
      window.addEventListener("resize", resize);
      cleanup = () => { cancelAnimationFrame(frame); window.removeEventListener("pointermove", pointer); window.removeEventListener("resize", resize); renderer.dispose(); geometry.dispose(); target.replaceChildren(); };
    });
    return () => { disposed = true; cleanup(); };
  }, []);
  return <div className="hero-canvas" ref={mount} aria-hidden="true" />;
}
