"use client";

import React, { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import { Check, KeyRound, Minus, ShieldCheck, Sparkles } from "lucide-react";
import { useApp } from "@/components/AppProviders";
import { computeSavingsPercent, formatPriceMinor, type BillingInterval } from "@/lib/pricing";

interface PlanFeature {
  key: string;
  category: string;
  label: string;
  description: string;
  enabled: boolean;
  limitValue: number | null;
}

interface PlanData {
  code: "free" | "pro";
  name: string;
  tagline: string;
  description: string;
  prices: Array<{
    id: string;
    interval: BillingInterval;
    durationDays: number;
    currency: "INR" | "USD";
    amountMinor: number;
    compareAtMinor: number | null;
  }>;
  features: PlanFeature[];
}

interface CatalogResponse {
  plans: PlanData[];
  config: { trialEnabled: boolean; trialDays: number; checkoutEnabled: boolean; noRefundPolicyText: string };
}

function renderFeatureVal(f: PlanFeature | undefined) {
  if (!f || !f.enabled) return <Minus className="mx-auto h-4 w-4 text-[var(--text-muted)] opacity-50" />;
  if (f.limitValue !== null) {
    if (f.limitValue >= 9999) return <span className="font-semibold" style={{ color: "var(--accent)" }}>Unlimited</span>;
    return <span className="font-semibold">{f.limitValue.toLocaleString()}</span>;
  }
  return <Check className="mx-auto h-4 w-4" style={{ color: "var(--success)" }} />;
}

export default function PricingPage() {
  const { currency, setCurrency } = useApp();
  const [interval, setInterval] = useState<BillingInterval>("year");
  const [catalog, setCatalog] = useState<CatalogResponse | null>(null);

  useEffect(() => {
    fetch("/api/public/plans")
      .then((r) => r.json())
      .then((d: CatalogResponse & { ok: boolean }) => {
        if (d.ok && d.plans) setCatalog(d);
      })
      .catch(() => {});
  }, []);

  const freePlan = catalog?.plans.find((p) => p.code === "free");
  const proPlan = catalog?.plans.find((p) => p.code === "pro");

  const proMonthly = proPlan?.prices.find((p) => p.interval === "month" && p.currency === currency);
  const proYearly = proPlan?.prices.find((p) => p.interval === "year" && p.currency === currency);
  const activeProPrice = interval === "year" ? proYearly : proMonthly;
  const savings = useMemo(
    () => (proMonthly && proYearly ? computeSavingsPercent(proMonthly.amountMinor, proYearly.amountMinor) : 37),
    [proMonthly, proYearly]
  );

  const groupedFeatures = useMemo(() => {
    const map = new Map<string, PlanFeature[]>();
    for (const f of proPlan?.features ?? []) {
      const list = map.get(f.category) ?? [];
      list.push(f);
      map.set(f.category, list);
    }
    return [...map.entries()];
  }, [proPlan]);

  return (
    <div className="mx-auto max-w-6xl px-4 py-12 sm:px-6 sm:py-16">
      <div className="text-center">
        <span className="pill-badge inline-flex items-center gap-1.5 rounded-full px-3.5 py-1 text-xs font-semibold uppercase tracking-wider">
          <Sparkles className="h-3.5 w-3.5" /> Prepaid Pass · Stackable Days
        </span>
        <h1 className="mt-4 text-3xl font-extrabold tracking-tight sm:text-5xl">
          Simple, honest <span className="text-gradient">pricing</span>
        </h1>
        <p className="mx-auto mt-3 max-w-2xl text-sm text-[var(--text-muted)] sm:text-base">
          Every basic feature in JARVIS stays free forever. Upgrade only when you want unlimited automation, higher
          quotas, cloud sync, all 30 voices, or exclusive 3D orbs.
        </p>

        <div className="mt-8 flex flex-wrap items-center justify-center gap-3">
          <div className="glass-card inline-flex rounded-full p-1">
            <button
              type="button"
              onClick={() => setInterval("month")}
              className={`rounded-full px-4 py-2 text-xs font-semibold transition sm:text-sm ${
                interval === "month" ? "accent-btn" : "text-[var(--text-muted)]"
              }`}
            >
              30 Days
            </button>
            <button
              type="button"
              onClick={() => setInterval("year")}
              className={`inline-flex items-center gap-1.5 rounded-full px-4 py-2 text-xs font-semibold transition sm:text-sm ${
                interval === "year" ? "accent-btn" : "text-[var(--text-muted)]"
              }`}
            >
              365 Days
              {savings > 0 && (
                <span className="rounded-full bg-black/20 px-2 py-0.5 text-[10px] font-bold">
                  SAVE {savings}%
                </span>
              )}
            </button>
          </div>

          <div className="glass-card inline-flex rounded-full p-1">
            {(["INR", "USD"] as const).map((c) => (
              <button
                key={c}
                type="button"
                onClick={() => setCurrency(c)}
                className={`rounded-full px-3.5 py-2 text-xs font-semibold transition ${
                  currency === c ? "pill-badge" : "text-[var(--text-muted)]"
                }`}
              >
                {c === "INR" ? "₹ INR" : "$ USD"}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* Cards */}
      <div className="mt-10 grid gap-6 lg:grid-cols-2">
        <div className="glass-card flex flex-col rounded-3xl p-7 sm:p-8">
          <div className="flex items-center justify-between">
            <h2 className="text-xl font-bold">{freePlan?.name ?? "JARVIS Free"}</h2>
            <span className="rounded-full border border-emerald-400/30 bg-emerald-400/10 px-3 py-1 text-xs font-semibold text-emerald-300">
              Free Forever
            </span>
          </div>
          <p className="mt-2 text-sm text-[var(--text-muted)]">
            {freePlan?.description ?? "All basic voice, ChatBox, phone control, core orbs & unlimited BYOK."}
          </p>
          <div className="mt-6 flex items-baseline gap-2">
            <span className="text-4xl font-extrabold">{currency === "INR" ? "₹0" : "$0"}</span>
            <span className="text-sm text-[var(--text-muted)]">/ forever</span>
          </div>
          <ul className="mt-6 flex-1 space-y-3 text-sm">
            {(freePlan?.features ?? []).filter((f) => f.category.startsWith("Core")).map((f) => (
              <li key={f.key} className="flex items-start gap-2.5">
                <Check className="mt-0.5 h-4 w-4 shrink-0" style={{ color: "var(--success)" }} />
                <span>{f.label}</span>
              </li>
            ))}
          </ul>
          <Link
            href="/download"
            className="mt-8 rounded-full border border-[var(--border-strong)] py-3 text-center text-sm font-semibold hover:bg-white/5"
          >
            Download Free APK
          </Link>
        </div>

        <div
          className="glass-card relative flex flex-col rounded-3xl p-7 sm:p-8"
          style={{ borderColor: "rgba(var(--accent-rgb), 0.55)", boxShadow: "0 24px 70px rgba(var(--accent-rgb), 0.16)" }}
        >
          <div className="flex items-center justify-between">
            <h2 className="text-xl font-bold">{proPlan?.name ?? "JARVIS Pro"}</h2>
            <span className="pill-badge rounded-full px-3 py-1 text-xs font-semibold">
              {interval === "year" ? "Best Value · 365d" : "Prepaid · 30d"}
            </span>
          </div>
          <p className="mt-2 text-sm text-[var(--text-muted)]">
            {proPlan?.description ?? "Everything in Free plus expanded quotas, agents, sync, voices & Pro orbs."}
          </p>
          <div className="mt-6 flex flex-wrap items-baseline gap-2.5">
            <span className="text-4xl font-extrabold">
              {activeProPrice ? formatPriceMinor(activeProPrice.amountMinor, currency) : currency === "INR" ? "₹1,499" : "$39.99"}
            </span>
            {activeProPrice?.compareAtMinor && (
              <span className="text-sm text-[var(--text-muted)] line-through">
                {formatPriceMinor(activeProPrice.compareAtMinor, currency)}
              </span>
            )}
            <span className="text-sm text-[var(--text-muted)]">
              / {interval === "year" ? "365 days" : "30 days"}
            </span>
          </div>
          {interval === "year" && activeProPrice && (
            <p className="mt-1 text-xs font-medium" style={{ color: "var(--accent)" }}>
              Works out to {formatPriceMinor(Math.round(activeProPrice.amountMinor / 12), currency)} / month
            </p>
          )}
          <ul className="mt-6 flex-1 space-y-3 text-sm">
            {(proPlan?.features ?? [])
              .filter((f) => !f.category.startsWith("Core"))
              .slice(0, 7)
              .map((f) => (
                <li key={f.key} className="flex items-start gap-2.5">
                  <Check className="mt-0.5 h-4 w-4 shrink-0" style={{ color: "var(--accent)" }} />
                  <span>
                    {f.label}
                    {f.limitValue !== null && (
                      <span className="ml-1.5 text-xs text-[var(--text-muted)]">
                        ({f.limitValue >= 9999 ? "Unlimited" : f.limitValue.toLocaleString()})
                      </span>
                    )}
                  </span>
                </li>
              ))}
          </ul>
          <div className="mt-8 grid gap-2.5 sm:grid-cols-2">
            <Link
              href={`/checkout?interval=${interval}&currency=${currency}`}
              className="accent-btn rounded-full py-3 text-center text-sm"
            >
              Get Pro Pass
            </Link>
            <Link
              href="/redeem"
              className="inline-flex items-center justify-center gap-1.5 rounded-full border border-[var(--border-strong)] py-3 text-center text-sm font-semibold hover:bg-white/5"
            >
              <KeyRound className="h-4 w-4" style={{ color: "var(--accent)" }} />
              Activate Key
            </Link>
          </div>
          <p className="mt-3 flex items-center justify-center gap-1.5 text-center text-[11px] text-[var(--text-muted)]">
            <ShieldCheck className="h-3.5 w-3.5" />
            {catalog?.config.trialEnabled
              ? `${catalog.config.trialDays}-day free trial available · No refunds after activation.`
              : "No auto-debit · No refunds after activation."}
          </p>
        </div>
      </div>

      {/* Full Comparison Matrix */}
      <div className="glass-card mt-12 overflow-hidden rounded-3xl">
        <div className="border-b border-[var(--border)] px-6 py-5">
          <h3 className="text-lg font-bold">Full Feature Comparison</h3>
          <p className="text-xs text-[var(--text-muted)]">Loaded live from Neon backend · editable remotely anytime</p>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[540px] text-left text-sm">
            <thead>
              <tr className="border-b border-[var(--border)] text-xs uppercase tracking-wider text-[var(--text-muted)]">
                <th className="px-6 py-3.5">Capability</th>
                <th className="px-4 py-3.5 text-center">Free</th>
                <th className="px-4 py-3.5 text-center" style={{ color: "var(--accent)" }}>Pro</th>
              </tr>
            </thead>
            <tbody>
              {groupedFeatures.map(([cat, list]) => (
                <React.Fragment key={cat}>
                  <tr className="bg-white/[0.03]">
                    <td colSpan={3} className="px-6 py-2 text-xs font-bold uppercase tracking-widest text-[var(--text-muted)]">
                      {cat}
                    </td>
                  </tr>
                  {list.map((pf) => {
                    const ff = freePlan?.features.find((x) => x.key === pf.key);
                    return (
                      <tr key={pf.key} className="border-t border-[var(--border)]/60">
                        <td className="px-6 py-3.5">
                          <div className="font-medium">{pf.label}</div>
                          <div className="text-xs text-[var(--text-muted)]">{pf.description}</div>
                        </td>
                        <td className="px-4 py-3.5 text-center">{renderFeatureVal(ff)}</td>
                        <td className="px-4 py-3.5 text-center">{renderFeatureVal(pf)}</td>
                      </tr>
                    );
                  })}
                </React.Fragment>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
