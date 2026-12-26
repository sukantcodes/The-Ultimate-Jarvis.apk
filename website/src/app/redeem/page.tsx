"use client";

import React, { Suspense, useState } from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { CheckCircle2, KeyRound, Smartphone, Sparkles } from "lucide-react";
import { useApp } from "@/components/AppProviders";

function RedeemInner() {
  const params = useSearchParams();
  const { session } = useApp();
  const initialKey = params.get("key") ?? "";
  const initialPromo = params.get("code") ?? "";

  const [tab, setTab] = useState<"key" | "promo">(initialPromo && !initialKey ? "promo" : "key");
  const [keyInput, setKeyInput] = useState(initialKey);
  const [promoInput, setPromoInput] = useState(initialPromo);
  const [busy, setBusy] = useState(false);
  const [feedback, setFeedback] = useState<{ kind: "ok" | "error"; text: string } | null>(null);

  const deepLinkHref =
    tab === "key"
      ? `com.jarvis.assistant://pro-callback?key=${encodeURIComponent(keyInput.trim())}`
      : `com.jarvis.assistant://pro-callback?promo=${encodeURIComponent(promoInput.trim())}`;

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (!session) {
      setFeedback({ kind: "error", text: "Please sign in first using the same email as your Android app." });
      return;
    }
    setBusy(true);
    setFeedback(null);
    try {
      const url = tab === "key" ? "/api/keys/redeem" : "/api/promos/redeem";
      const payload = tab === "key" ? { key: keyInput.trim() } : { code: promoInput.trim() };
      const res = await fetch(url, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: `Bearer ${session.accessToken}`,
        },
        body: JSON.stringify(payload),
      });
      const data = (await res.json()) as { ok: boolean; message?: string; error?: string };
      if (!res.ok || !data.ok) {
        setFeedback({ kind: "error", text: data.message || data.error || "Redemption failed." });
      } else {
        setFeedback({ kind: "ok", text: data.message || "Activated successfully!" });
        if (tab === "key") setKeyInput("");
        else setPromoInput("");
      }
    } catch {
      setFeedback({ kind: "error", text: "Network error. Please try again." });
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="mx-auto max-w-lg px-4 py-14 sm:py-20">
      <div className="glass-card rounded-3xl p-7 sm:p-9">
        <div className="text-center">
          <span className="pill-badge inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold">
            <KeyRound className="h-3.5 w-3.5" /> Instant Activation
          </span>
          <h1 className="mt-4 text-3xl font-extrabold">Redeem Pro Access</h1>
          <p className="mt-2 text-sm text-[var(--text-muted)]">
            Enter a manual JARVIS Pro Activation Key or a free-days promo code. Time stacks automatically on top of
            any existing Pro days.
          </p>
        </div>

        <div className="mt-6 grid grid-cols-2 rounded-full border border-[var(--border)] p-1">
          <button
            type="button"
            onClick={() => setTab("key")}
            className={`rounded-full py-2 text-xs font-semibold transition ${tab === "key" ? "accent-btn" : "text-[var(--text-muted)]"}`}
          >
            Activation Key
          </button>
          <button
            type="button"
            onClick={() => setTab("promo")}
            className={`rounded-full py-2 text-xs font-semibold transition ${tab === "promo" ? "accent-btn" : "text-[var(--text-muted)]"}`}
          >
            Promo Code
          </button>
        </div>

        <form onSubmit={handleSubmit} className="mt-6 space-y-4">
          {tab === "key" ? (
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-[var(--text-muted)]">License Key</label>
              <input
                type="text"
                required
                value={keyInput}
                onChange={(e) => setKeyInput(e.target.value.toUpperCase())}
                placeholder="JRV-PRO-XXXX-XXXX-XXXX"
                className="input-glass w-full rounded-2xl px-4 py-3.5 text-center font-mono text-base tracking-wider"
              />
            </div>
          ) : (
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-[var(--text-muted)]">Promo Code</label>
              <input
                type="text"
                required
                value={promoInput}
                onChange={(e) => setPromoInput(e.target.value.toUpperCase())}
                placeholder="WELCOME7"
                className="input-glass w-full rounded-2xl px-4 py-3.5 text-center font-mono text-base tracking-wider"
              />
            </div>
          )}

          {feedback && (
            <div
              className={`flex items-start gap-2 rounded-2xl border px-4 py-3 text-xs font-medium ${
                feedback.kind === "ok"
                  ? "border-emerald-400/35 bg-emerald-400/10 text-emerald-300"
                  : "border-rose-400/35 bg-rose-400/10 text-rose-300"
              }`}
            >
              {feedback.kind === "ok" && <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" />}
              <span>{feedback.text}</span>
            </div>
          )}

          {!session ? (
            <Link href="/login" className="accent-btn block w-full rounded-full py-3.5 text-center text-sm">
              Sign In to Activate
            </Link>
          ) : (
            <button type="submit" disabled={busy} className="accent-btn w-full rounded-full py-3.5 text-sm">
              {busy ? "Activating..." : tab === "key" ? "Activate Pro Key" : "Apply Promo Code"}
            </button>
          )}
        </form>

        <div className="mt-5 border-t border-[var(--border)] pt-5 text-center">
          <a
            href={deepLinkHref}
            className="inline-flex items-center gap-2 text-xs font-semibold hover:underline"
            style={{ color: "var(--accent)" }}
          >
            <Smartphone className="h-4 w-4" /> Open directly in JARVIS Android App
          </a>
          <p className="mt-2 flex items-center justify-center gap-1 text-[11px] text-[var(--text-muted)]">
            <Sparkles className="h-3 w-3" /> Basic features remain free forever
          </p>
        </div>
      </div>
    </div>
  );
}

export default function RedeemPage() {
  return (
    <Suspense fallback={<div className="py-24 text-center text-sm text-[var(--text-muted)]">Loading...</div>}>
      <RedeemInner />
    </Suspense>
  );
}
