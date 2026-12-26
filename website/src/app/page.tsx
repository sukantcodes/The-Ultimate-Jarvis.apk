"use client";

import React, { useEffect, useState } from "react";
import Link from "next/link";
import { motion } from "framer-motion";
import {
  ArrowRight,
  Bot,
  CheckCircle2,
  Cloud,
  Download,
  KeyRound,
  Layers,
  Mic,
  ShieldCheck,
  Smartphone,
  Sparkles,
  Zap,
} from "lucide-react";
import { OrbCanvas } from "@/components/OrbCanvas";

const FREE_CORE = [
  { icon: Mic, title: "Live Voice & Wake Word", desc: "Real-time Gemini Live voice conversations, offline Vosk wake word & hands-free control." },
  { icon: Smartphone, title: "Full Phone Automation", desc: "Accessibility actions, calling, WhatsApp, Blinkit, Rapido, Clock, alarms & Gallery." },
  { icon: Sparkles, title: "Unlimited BYOK AI Keys", desc: "Use free provider presets (Token Harbor, NVIDIA NIM, Google AI Studio, Groq) or paid keys." },
  { icon: Layers, title: "ChatBox & Core Themes", desc: "Markdown chat, file previews (PPTX/PDF/Excel), Light/Dark themes & core 3D orbs." },
];

const PRO_POWER = [
  { icon: Bot, title: "Unlimited Agent Team Mode", desc: "Run parallel multi-agent builders, reviewers & judges without daily caps." },
  { icon: Zap, title: "10x Higher Quotas & Auto-Rotation", desc: "1,000 req/day · 10,000 req/mo hosted accounting + automatic multi-key pool failover." },
  { icon: Cloud, title: "Encrypted Cloud Sync & 5 Devices", desc: "Sync Lifetime Skills & Neural Memory across up to 5 paired Android devices." },
  { icon: KeyRound, title: "30 Voices & Exclusive Orbs", desc: "Full 30-voice Live Call picker, Pro WebGL orbs, 4K Daydream scenes & icon packs." },
];

const FAQS = [
  {
    q: "Are basic JARVIS features locked behind a paywall?",
    a: "Never. Voice conversations, wake word, ChatBox, phone automation, Clock, Gallery, local skills, core themes, core orbs, and unlimited BYOK API keys are free forever.",
  },
  {
    q: "Does JARVIS Pro auto-charge my card every month?",
    a: "No! JARVIS Pro uses a Prepaid Pass model (30-day or 365-day). Days stack cleanly if you renew early, and you get reminders before expiry — zero surprise auto-debits.",
  },
  {
    q: "How do Activation Keys work?",
    a: "If you receive a manual Pro Activation Key (JRV-PRO-XXXX-XXXX-XXXX) from the owner or a campaign, sign in with the same account used on Android and activate it on /redeem, /account, or inside Settings → Jarvis Pro & Subscription.",
  },
  {
    q: "What is the refund policy?",
    a: "Try every Pro feature free with the 7-day trial first. Prepaid Pro passes are non-refundable after activation.",
  },
];

export default function HomePage() {
  const [banner, setBanner] = useState("");

  useEffect(() => {
    fetch("/api/public/plans")
      .then((r) => r.json())
      .then((d: { config?: { announcementBanner?: string } }) => {
        if (d.config?.announcementBanner) setBanner(d.config.announcementBanner);
      })
      .catch(() => {});
  }, []);

  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      {banner && (
        <div className="mt-4 rounded-2xl border border-[var(--border-strong)] bg-[rgba(var(--accent-rgb),0.1)] px-4 py-2.5 text-center text-sm font-medium">
          {banner}
        </div>
      )}

      {/* Hero */}
      <section className="grid items-center gap-10 pb-16 pt-12 lg:grid-cols-12 lg:pt-20">
        <motion.div
          initial={{ opacity: 0, y: 18 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.55 }}
          className="lg:col-span-7"
        >
          <span className="pill-badge inline-flex items-center gap-2 rounded-full px-3.5 py-1.5 text-xs font-semibold uppercase tracking-wider">
            <Sparkles className="h-3.5 w-3.5" />
            Basic Features Free Forever · Prepaid Pro Pass
          </span>

          <h1 className="mt-6 text-4xl font-extrabold leading-tight tracking-tight sm:text-5xl lg:text-6xl">
            Your Voice-First AI.
            <br />
            <span className="text-gradient">Supercharged with Pro.</span>
          </h1>

          <p className="mt-5 max-w-2xl text-base leading-relaxed text-[var(--text-muted)] sm:text-lg">
            Talk naturally, automate your Android phone, run multi-agent coding teams, and sync skills across devices —
            all inside a fluid liquid-glass interface. Start free forever, or unlock power features with a stackable
            Prepaid Pro Pass or Activation Key.
          </p>

          <div className="mt-8 flex flex-wrap items-center gap-3.5">
            <Link href="/pricing" className="accent-btn inline-flex items-center gap-2 rounded-full px-6 py-3.5 text-sm">
              Explore Pro Plans <ArrowRight className="h-4 w-4" />
            </Link>
            <Link
              href="/redeem"
              className="glass-card glass-card-hover inline-flex items-center gap-2 rounded-full px-6 py-3.5 text-sm font-semibold"
            >
              <KeyRound className="h-4 w-4" style={{ color: "var(--accent)" }} />
              Activate a Key
            </Link>
            <Link
              href="/download"
              className="inline-flex items-center gap-2 rounded-full px-4 py-3 text-sm font-medium text-[var(--text-muted)] hover:text-[var(--text)]"
            >
              <Download className="h-4 w-4" /> Download APK
            </Link>
          </div>

          <div className="mt-8 flex flex-wrap gap-x-6 gap-y-2 text-xs text-[var(--text-muted)]">
            <span className="inline-flex items-center gap-1.5">
              <CheckCircle2 className="h-4 w-4" style={{ color: "var(--success)" }} /> No auto-debit surprises
            </span>
            <span className="inline-flex items-center gap-1.5">
              <CheckCircle2 className="h-4 w-4" style={{ color: "var(--success)" }} /> 7-day free trial
            </span>
            <span className="inline-flex items-center gap-1.5">
              <CheckCircle2 className="h-4 w-4" style={{ color: "var(--success)" }} /> BYOK API keys stay free
            </span>
            <span className="inline-flex items-center gap-1.5">
              <ShieldCheck className="h-4 w-4" style={{ color: "var(--accent)" }} /> Neon + Supabase verified
            </span>
          </div>
        </motion.div>

        <motion.div
          initial={{ opacity: 0, scale: 0.94 }}
          animate={{ opacity: 1, scale: 1 }}
          transition={{ duration: 0.65, delay: 0.08 }}
          className="flex flex-col items-center justify-center lg:col-span-5"
        >
          <div className="glass-card relative flex flex-col items-center rounded-[2.2rem] p-6 sm:p-8">
            <OrbCanvas size={320} />
            <div className="mt-2 flex items-center gap-2 rounded-full border border-[var(--border)] bg-black/20 px-4 py-1.5 text-xs font-medium text-[var(--text-muted)]">
              <span className="h-2 w-2 animate-pulse rounded-full" style={{ backgroundColor: "var(--success)" }} />
              Interactive Orb · Switch theme accents in the navbar
            </div>
          </div>
        </motion.div>
      </section>

      {/* Free Core */}
      <section className="py-12">
        <div className="mb-8 flex flex-wrap items-end justify-between gap-4">
          <div>
            <p className="text-xs font-bold uppercase tracking-widest" style={{ color: "var(--success)" }}>
              Always Free Tier
            </p>
            <h2 className="mt-2 text-2xl font-bold sm:text-3xl">Every basic JARVIS feature is free forever</h2>
          </div>
          <Link href="/download" className="text-sm font-semibold hover:underline" style={{ color: "var(--accent)" }}>
            Get the Android APK →
          </Link>
        </div>
        <div className="grid gap-5 sm:grid-cols-2 lg:grid-cols-4">
          {FREE_CORE.map((item) => (
            <div key={item.title} className="glass-card glass-card-hover rounded-3xl p-6">
              <div
                className="mb-4 flex h-11 w-11 items-center justify-center rounded-2xl border border-[var(--border)]"
                style={{ backgroundColor: "rgba(52, 211, 153, 0.12)" }}
              >
                <item.icon className="h-5 w-5" style={{ color: "var(--success)" }} />
              </div>
              <h3 className="font-bold">{item.title}</h3>
              <p className="mt-2 text-sm leading-relaxed text-[var(--text-muted)]">{item.desc}</p>
            </div>
          ))}
        </div>
      </section>

      {/* Pro Power */}
      <section className="py-12">
        <div className="mb-8">
          <p className="text-xs font-bold uppercase tracking-widest" style={{ color: "var(--accent)" }}>
            JARVIS Pro Power Pass
          </p>
          <h2 className="mt-2 text-2xl font-bold sm:text-3xl">Built for power users, builders & teams</h2>
        </div>
        <div className="grid gap-5 sm:grid-cols-2 lg:grid-cols-4">
          {PRO_POWER.map((item) => (
            <div key={item.title} className="glass-card glass-card-hover rounded-3xl p-6">
              <div
                className="mb-4 flex h-11 w-11 items-center justify-center rounded-2xl border border-[var(--border)]"
                style={{ backgroundColor: "rgba(var(--accent-rgb), 0.14)" }}
              >
                <item.icon className="h-5 w-5" style={{ color: "var(--accent)" }} />
              </div>
              <h3 className="font-bold">{item.title}</h3>
              <p className="mt-2 text-sm leading-relaxed text-[var(--text-muted)]">{item.desc}</p>
            </div>
          ))}
        </div>
      </section>

      {/* FAQ */}
      <section className="py-12">
        <h2 className="mb-6 text-2xl font-bold sm:text-3xl">Frequently Asked Questions</h2>
        <div className="grid gap-4 md:grid-cols-2">
          {FAQS.map((faq) => (
            <div key={faq.q} className="glass-card rounded-2xl p-6">
              <h3 className="font-semibold">{faq.q}</h3>
              <p className="mt-2 text-sm leading-relaxed text-[var(--text-muted)]">{faq.a}</p>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
