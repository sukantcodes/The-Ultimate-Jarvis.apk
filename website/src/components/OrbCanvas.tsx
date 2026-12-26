"use client";

import React, { useEffect, useRef } from "react";
import { useApp } from "./AppProviders";

const PALETTES: Record<string, [string, string, string]> = {
  cyan: ["#38bdf8", "#22d3ee", "#818cf8"],
  violet: ["#a78bfa", "#f472b6", "#60a5fa"],
  emerald: ["#34d399", "#2dd4bf", "#38bdf8"],
  amber: ["#fbbf24", "#fb923c", "#f472b6"],
  rose: ["#fb7185", "#c084fc", "#38bdf8"],
};

export function OrbCanvas({ size = 360 }: { size?: number }) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const { accent } = useApp();

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    canvas.width = size * dpr;
    canvas.height = size * dpr;
    ctx.scale(dpr, dpr);

    const cx = size / 2;
    const cy = size / 2;
    const baseR = size * 0.3;
    const [c1, c2, c3] = PALETTES[accent] ?? PALETTES.cyan;

    let mx = 0;
    let my = 0;
    const onMove = (e: PointerEvent) => {
      const rect = canvas.getBoundingClientRect();
      mx = ((e.clientX - rect.left) / rect.width - 0.5) * 0.45;
      my = ((e.clientY - rect.top) / rect.height - 0.5) * 0.45;
    };
    window.addEventListener("pointermove", onMove, { passive: true });

    const pts = Array.from({ length: 140 }, (_, i) => {
      const u = Math.acos(1 - (2 * (i + 0.5)) / 140);
      const v = Math.PI * (1 + Math.sqrt(5)) * i;
      return { u, v, speed: 0.7 + (i % 5) * 0.08 };
    });

    let raf = 0;
    let t = 0;

    const render = () => {
      t += 0.012;
      ctx.clearRect(0, 0, size, size);

      // Ambient outer glow
      const halo = ctx.createRadialGradient(cx, cy, baseR * 0.15, cx, cy, baseR * 1.9);
      halo.addColorStop(0, `${c1}44`);
      halo.addColorStop(0.45, `${c2}22`);
      halo.addColorStop(1, "transparent");
      ctx.fillStyle = halo;
      ctx.beginPath();
      ctx.arc(cx, cy, baseR * 1.9, 0, Math.PI * 2);
      ctx.fill();

      // Core plasma sphere
      const core = ctx.createRadialGradient(
        cx - baseR * 0.25 + mx * 24,
        cy - baseR * 0.25 + my * 24,
        baseR * 0.1,
        cx,
        cy,
        baseR * 0.96
      );
      core.addColorStop(0, "#ffffffcc");
      core.addColorStop(0.28, `${c1}aa`);
      core.addColorStop(0.7, `${c3}44`);
      core.addColorStop(1, "transparent");
      ctx.fillStyle = core;
      ctx.beginPath();
      ctx.arc(cx, cy, baseR * (0.94 + Math.sin(t * 2.1) * 0.03), 0, Math.PI * 2);
      ctx.fill();

      // Rotating gyroscope rings
      [
        { r: baseR * 1.24, tilt: 0.45 + my, rot: t * 0.65 + mx, color: c1 },
        { r: baseR * 1.38, tilt: -0.62 - my, rot: -t * 0.42 + mx, color: c2 },
        { r: baseR * 1.12, tilt: 1.05, rot: t * 0.9, color: c3 },
      ].forEach((ring) => {
        ctx.save();
        ctx.translate(cx, cy);
        ctx.rotate(ring.rot);
        ctx.scale(1, Math.max(0.22, Math.abs(Math.cos(ring.tilt))));
        ctx.strokeStyle = `${ring.color}88`;
        ctx.lineWidth = 1.6;
        ctx.beginPath();
        ctx.arc(0, 0, ring.r, 0, Math.PI * 2);
        ctx.stroke();
        ctx.restore();
      });

      // Fibonacci 3D particle shell
      for (const p of pts) {
        const phi = p.v + t * 0.55 * p.speed + mx * 2;
        const theta = p.u + Math.sin(t * 0.4 + p.v) * 0.04 + my;
        const x = Math.sin(theta) * Math.cos(phi);
        const y = Math.cos(theta);
        const z = Math.sin(theta) * Math.sin(phi);
        const depth = (z + 1) / 2;
        const px = cx + x * baseR * 1.04;
        const py = cy + y * baseR * 1.04;
        ctx.fillStyle = z > 0 ? c1 : c2;
        ctx.globalAlpha = 0.18 + depth * 0.78;
        ctx.beginPath();
        ctx.arc(px, py, 1 + depth * 2.1, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.globalAlpha = 1;

      raf = requestAnimationFrame(render);
    };

    render();
    return () => {
      cancelAnimationFrame(raf);
      window.removeEventListener("pointermove", onMove);
    };
  }, [accent, size]);

  return (
    <canvas
      ref={canvasRef}
      style={{ width: size, maxWidth: "100%", aspectRatio: "1 / 1" }}
      className="pointer-events-none select-none"
      aria-label="Animated JARVIS 3D Orb"
    />
  );
}
