"use client";

import React, { Suspense, useEffect, useState } from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { CheckCircle2, ShieldAlert, Tag } from "lucide-react";
import { useApp, type CurrencyCode } from "@/components/AppProviders";
import { formatPriceMinor, type BillingInterval } from "@/lib/pricing";

interface PriceRow {
  interval: BillingInterval;
  durationDays: number;
  currency: CurrencyCode;
  amountMinor: number;
}

function CheckoutInner() {
  const params = useSearchParams();
  const { session, currency: defaultCurrency, setCurrency } = useApp();
  const [interval, setInterval] = useState<BillingInterval>(params.get("interval") === "month" ? "month" : "year");
  const [currency, setLocalCurrency] = useState<CurrencyCode>(
    params.get("currency") === "USD" ? "USD" : params.get("currency") === "INR" ? "INR" : defaultCurrency
  );
  const [prices, setPrices] = useState<PriceRow[]>([]);
  const [promoCode, setPromoCode] = useState("");
  const [promoPreview, setPromoPreview] = useState<{ discountMinor: number; totalMinor: number; code: string } | null>(null);
  const [accepted, setAccepted] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ kind: "ok" | "error" | "info"; text: string } | null>(null);

  useEffect(() => {
    fetch("/api/public/plans")
      .then((r) => r.json())
      .then((d: { ok: boolean; plans?: Array<{ code: string; prices: PriceRow[] }> }) => {
        const pro = d.plans?.find((p) => p.code === "pro");
        if (pro) setPrices(pro.prices);
      })
      .catch(() => {});
  }, []);

  const currentPrice = prices.find((p) => p.interval === interval && p.currency === currency) ?? {
    interval,
    durationDays: interval === "year" ? 365 : 30,
    currency,
    amountMinor: currency === "INR" ? (interval === "year" ? 149900 : 19900) : interval === "year" ? 3999 : 499,
  };

  async function applyPromo() {
    if (!promoCode.trim()) return;
    setMessage(null);
    const res = await fetch("/api/promos/preview", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ code: promoCode.trim(), interval, currency }),
    });
    const data = (await res.json()) as {
      ok: boolean;
      message?: string;
      preview?: { discountMinor: number; totalMinor: number; code: string };
    };
    if (!res.ok || !data.ok || !data.preview) {
      setPromoPreview(null);
      setMessage({ kind: "error", text: data.message || "Promo code not applicable." });
      return;
    }
    setPromoPreview(data.preview);
    setMessage({ kind: "ok", text: `Promo ${data.preview.code} applied!` });
  }

  async function submitOrder(e: React.FormEvent) {
    e.preventDefault();
    if (!session) {
      setMessage({ kind: "error", text: "Please sign in first to continue checkout." });
      return;
    }
    if (!accepted) {
      setMessage({ kind: "error", text: "Please confirm the no-refund policy before continuing." });
      return;
    }
    setBusy(true);
    setMessage(null);
    try {
      const res = await fetch("/api/checkout/create", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: `Bearer ${session.accessToken}`,
        },
        body: JSON.stringify({
          interval,
          currency,
          promoCode: promoPreview?.code ?? "",
          acceptedNoRefundPolicy: true,
        }),
      });
      const data = (await res.json()) as {
        ok: boolean;
        message?: string;
        checkout?: { checkoutUrl: string | null; message: string };
      };
      if (!res.ok || !data.ok) {
        setMessage({ kind: "error", text: data.message || "Could not create order." });
        return;
      }
      if (data.checkout?.checkoutUrl) {
        window.location.href = data.checkout.checkoutUrl;
        return;
      }
      setMessage({
        kind: "info",
        text: data.checkout?.message || "Order created cleanly with no charge. Gateway connection is scheduled for Phase 5.",
      });
    } catch {
      setMessage({ kind: "error", text: "Network error creating order." });
    } finally {
      setBusy(false);
    }
  }

  const finalTotal = promoPreview ? promoPreview.totalMinor : currentPrice.amountMinor;

  return (
    <div className="mx-auto max-w-2xl px-4 py-12 sm:px-6 sm:py-16">
      <div className="glass-card rounded-3xl p-7 sm:p-9">
        <h1 className="text-2xl font-extrabold sm:text-3xl">JARVIS Pro Prepaid Pass</h1>
        <p className="mt-1.5 text-sm text-[var(--text-muted)]">
          One-time stackable time block · zero automatic renewals.
        </p>

        <div className="mt-6 flex flex-wrap gap-3">
          {(["month", "year"] as const).map((intv) => (
            <button
              key={intv}
              type="button"
              onClick={() => {
                setInterval(intv);
                setPromoPreview(null);
              }}
              className={`rounded-full px-4 py-2 text-xs font-semibold ${
                interval === intv ? "accent-btn" : "border border-[var(--border)] text-[var(--text-muted)]"
              }`}
            >
              {intv === "year" ? "365 Days (Best Value)" : "30 Days"}
            </button>
          ))}
          {(["INR", "USD"] as const).map((c) => (
            <button
              key={c}
              type="button"
              onClick={() => {
                setLocalCurrency(c);
                setCurrency(c);
                setPromoPreview(null);
              }}
              className={`rounded-full px-3.5 py-2 text-xs font-semibold ${
                currency === c ? "pill-badge" : "border border-[var(--border)] text-[var(--text-muted)]"
              }`}
            >
              {c === "INR" ? "₹ INR" : "$ USD"}
            </button>
          ))}
        </div>

        <div className="mt-6 flex items-center gap-2">
          <div className="relative flex-1">
            <Tag className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[var(--text-muted)]" />
            <input
              type="text"
              value={promoCode}
              onChange={(e) => setPromoCode(e.target.value.toUpperCase())}
              placeholder="Discount promo code (optional)"
              className="input-glass w-full rounded-2xl py-2.5 pl-10 pr-3 text-sm uppercase"
            />
          </div>
          <button
            type="button"
            onClick={applyPromo}
            className="rounded-2xl border border-[var(--border-strong)] px-4 py-2.5 text-xs font-semibold hover:bg-white/5"
          >
            Apply
          </button>
        </div>

        <div className="mt-6 space-y-2 rounded-2xl border border-[var(--border)] bg-black/20 p-5 text-sm">
          <div className="flex justify-between">
            <span className="text-[var(--text-muted)]">JARVIS Pro ({currentPrice.durationDays} days)</span>
            <span>{formatPriceMinor(currentPrice.amountMinor, currency)}</span>
          </div>
          {promoPreview && (
            <div className="flex justify-between text-emerald-300">
              <span>Promo ({promoPreview.code})</span>
              <span>-{formatPriceMinor(promoPreview.discountMinor, currency)}</span>
            </div>
          )}
          <div className="flex justify-between border-t border-[var(--border)] pt-3 text-base font-extrabold">
            <span>Total Due</span>
            <span style={{ color: "var(--accent)" }}>{formatPriceMinor(finalTotal, currency)}</span>
          </div>
        </div>

        <div className="mt-5 rounded-2xl border border-amber-400/25 bg-amber-400/10 p-4 text-xs text-amber-200">
          <div className="flex items-start gap-2">
            <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0" />
            <span>
              Online free payment gateway integration is queued for the final step (Phase 5). Right now you can save
              your order intent, start a <strong>7-day free trial</strong>, or activate immediately with a{" "}
              <Link href="/redeem" className="underline">Pro Activation Key</Link>.
            </span>
          </div>
        </div>

        <form onSubmit={submitOrder} className="mt-5 space-y-4">
          <label className="flex cursor-pointer items-start gap-3 text-xs text-[var(--text-muted)]">
            <input
              type="checkbox"
              checked={accepted}
              onChange={(e) => setAccepted(e.target.checked)}
              className="mt-0.5 h-4 w-4 accent-cyan-400"
            />
            <span>
              I understand that Prepaid Pro Passes are <strong>non-refundable after activation</strong> (I can test Pro
              with the 7-day free trial first), and I agree to the{" "}
              <Link href="/legal/terms" className="underline">Terms</Link> and{" "}
              <Link href="/legal/refund" className="underline">Refund Policy</Link>.
            </span>
          </label>

          {message && (
            <div
              className={`flex items-start gap-2 rounded-2xl border px-4 py-3 text-xs font-medium ${
                message.kind === "ok"
                  ? "border-emerald-400/35 bg-emerald-400/10 text-emerald-300"
                  : message.kind === "info"
                  ? "border-cyan-400/35 bg-cyan-400/10 text-cyan-200"
                  : "border-rose-400/35 bg-rose-400/10 text-rose-300"
              }`}
            >
              {message.kind === "ok" && <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" />}
              <span>{message.text}</span>
            </div>
          )}

          {!session ? (
            <Link href="/login" className="accent-btn block w-full rounded-full py-3.5 text-center text-sm">
              Sign In to Continue
            </Link>
          ) : (
            <button type="submit" disabled={busy || !accepted} className="accent-btn w-full rounded-full py-3.5 text-sm">
              {busy ? "Creating Order..." : "Create Prepaid Order"}
            </button>
          )}
        </form>
      </div>
    </div>
  );
}

export default function CheckoutPage() {
  return (
    <Suspense fallback={<div className="py-24 text-center text-sm text-[var(--text-muted)]">Loading checkout...</div>}>
      <CheckoutInner />
    </Suspense>
  );
}
