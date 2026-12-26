"use client";

import React, { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import {
  Crown,
  KeyRound,
  LogOut,
  RefreshCw,
  ShieldCheck,
  Smartphone,
  Sparkles,
  Trash2,
} from "lucide-react";
import { useApp } from "@/components/AppProviders";
import { formatPriceMinor } from "@/lib/pricing";

interface EntitlementData {
  userId: string;
  email: string;
  planCode: "free" | "pro";
  status: string;
  source: string;
  isPermanent: boolean;
  isFounder: boolean;
  isProActive: boolean;
  trialEligible: boolean;
  currentPeriodEnd: string | null;
  daysRemaining: number | null;
  dailyQuota: number;
  monthlyQuota: number;
  maxDevices: number;
}

interface BillingPayload {
  entitlement: EntitlementData;
  orders: Array<{ id: string; interval: string; totalMinor: number; currency: string; status: string; createdAt: string }>;
  redemptions: Array<{
    id: string;
    keyPrefix: string;
    label: string;
    grantedDays: number | null;
    grantedPermanent: boolean;
    redeemedAt: string;
  }>;
  devices: Array<{ id: string; installId: string; deviceLabel: string; appVersion: string; lastSeenAt: string }>;
}

export default function AccountPage() {
  const { session, logout } = useApp();
  const [data, setData] = useState<BillingPayload | null>(null);
  const [loading, setLoading] = useState(false);
  const [keyInput, setKeyInput] = useState("");
  const [ticketMsg, setTicketMsg] = useState("");
  const [notice, setNotice] = useState<{ kind: "ok" | "error"; text: string } | null>(null);

  const load = useCallback(async () => {
    if (!session) return;
    setLoading(true);
    try {
      const res = await fetch("/api/entitlement", {
        headers: { Authorization: `Bearer ${session.accessToken}` },
      });
      const json = (await res.json()) as BillingPayload & { ok: boolean };
      if (res.ok && json.ok) setData(json);
    } finally {
      setLoading(false);
    }
  }, [session]);

  useEffect(() => {
    void load();
  }, [load]);

  if (!session) {
    return (
      <div className="mx-auto max-w-md px-4 py-20 text-center">
        <div className="glass-card rounded-3xl p-8">
          <h1 className="text-2xl font-bold">Sign in to manage Pro</h1>
          <p className="mt-2 text-sm text-[var(--text-muted)]">
            Use the same account email as your JARVIS Android app.
          </p>
          <Link href="/login" className="accent-btn mt-6 block w-full rounded-full py-3 text-sm">
            Sign In / Register
          </Link>
        </div>
      </div>
    );
  }

  async function redeemKey(e: React.FormEvent) {
    e.preventDefault();
    if (!session || !keyInput.trim()) return;
    setNotice(null);
    const res = await fetch("/api/keys/redeem", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${session.accessToken}` },
      body: JSON.stringify({ key: keyInput.trim() }),
    });
    const j = (await res.json()) as { ok: boolean; message?: string };
    setNotice({ kind: res.ok && j.ok ? "ok" : "error", text: j.message || "Key redemption failed." });
    if (res.ok && j.ok) {
      setKeyInput("");
      void load();
    }
  }

  async function startTrial() {
    if (!session) return;
    setNotice(null);
    const res = await fetch("/api/trial/start", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${session.accessToken}` },
      body: JSON.stringify({}),
    });
    const j = (await res.json()) as { ok: boolean; message?: string };
    setNotice({ kind: res.ok && j.ok ? "ok" : "error", text: j.message || "Could not start trial." });
    if (res.ok && j.ok) void load();
  }

  async function removeDevice(installId: string) {
    if (!session) return;
    await fetch(`/api/devices?installId=${encodeURIComponent(installId)}`, {
      method: "DELETE",
      headers: { Authorization: `Bearer ${session.accessToken}` },
    });
    void load();
  }

  async function sendTicket(e: React.FormEvent) {
    e.preventDefault();
    if (!session || ticketMsg.trim().length < 10) return;
    const res = await fetch("/api/support", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${session.accessToken}` },
      body: JSON.stringify({ email: session.email, category: "billing", message: ticketMsg.trim() }),
    });
    const j = (await res.json()) as { ok: boolean; message?: string };
    setNotice({ kind: res.ok && j.ok ? "ok" : "error", text: j.message || "Could not submit ticket." });
    if (res.ok && j.ok) setTicketMsg("");
  }

  const ent = data?.entitlement;

  return (
    <div className="mx-auto max-w-5xl space-y-6 px-4 py-10 sm:px-6 sm:py-14">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-3xl font-extrabold">My Account</h1>
          <p className="text-sm text-[var(--text-muted)]">{session.email}</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void load()}
            className="inline-flex items-center gap-1.5 rounded-full border border-[var(--border)] px-4 py-2 text-xs font-semibold hover:bg-white/5"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} /> Sync
          </button>
          <a
            href="com.jarvis.assistant://pro-callback?status=updated"
            className="inline-flex items-center gap-1.5 rounded-full border border-[var(--border-strong)] px-4 py-2 text-xs font-semibold hover:bg-white/5"
          >
            <Smartphone className="h-3.5 w-3.5" style={{ color: "var(--accent)" }} /> Open App
          </a>
          <button
            type="button"
            onClick={logout}
            className="inline-flex items-center gap-1.5 rounded-full border border-rose-400/30 px-4 py-2 text-xs font-semibold text-rose-300 hover:bg-rose-400/10"
          >
            <LogOut className="h-3.5 w-3.5" /> Sign Out
          </button>
        </div>
      </div>

      {notice && (
        <div
          className={`rounded-2xl border px-4 py-3 text-xs font-medium ${
            notice.kind === "ok"
              ? "border-emerald-400/35 bg-emerald-400/10 text-emerald-300"
              : "border-rose-400/35 bg-rose-400/10 text-rose-300"
          }`}
        >
          {notice.text}
        </div>
      )}

      {/* Status Card */}
      <div
        className="glass-card rounded-3xl p-7"
        style={ent?.isProActive ? { borderColor: "rgba(var(--accent-rgb), 0.5)" } : undefined}
      >
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <span className="pill-badge inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-bold uppercase">
                {ent?.isPermanent ? <Crown className="h-3.5 w-3.5" /> : <Sparkles className="h-3.5 w-3.5" />}
                {ent?.isPermanent
                  ? "Permanent Pro"
                  : ent?.status === "trialing"
                  ? "Pro Trial"
                  : ent?.isProActive
                  ? "JARVIS Pro"
                  : "JARVIS Free"}
              </span>
              {ent?.isFounder && (
                <span className="rounded-full border border-amber-400/40 bg-amber-400/15 px-3 py-1 text-xs font-bold text-amber-300">
                  FOUNDER
                </span>
              )}
            </div>
            <h2 className="mt-3 text-2xl font-extrabold">
              {ent?.isPermanent
                ? "Lifetime Permanent Access"
                : ent?.isProActive
                ? `${ent.daysRemaining ?? 0} days remaining`
                : "All basic features unlocked forever"}
            </h2>
            <p className="mt-1 text-xs text-[var(--text-muted)]">
              {ent?.isPermanent
                ? `Source: ${ent.source} · Never expires`
                : ent?.currentPeriodEnd
                ? `Active until ${new Date(ent.currentPeriodEnd).toLocaleString()} · Source: ${ent.source}`
                : "Upgrade with a Prepaid Pass or Activation Key for expanded quotas, cloud sync & exclusive orbs."}
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            {ent?.trialEligible && (
              <button type="button" onClick={startTrial} className="accent-btn rounded-full px-5 py-2.5 text-xs">
                Start 7-Day Free Trial
              </button>
            )}
            {!ent?.isPermanent && (
              <Link href="/pricing" className="rounded-full border border-[var(--border-strong)] px-5 py-2.5 text-xs font-semibold hover:bg-white/5">
                View Plans
              </Link>
            )}
          </div>
        </div>

        <div className="mt-6 grid gap-3 sm:grid-cols-3">
          <div className="rounded-2xl border border-[var(--border)] bg-black/20 p-4">
            <p className="text-[11px] uppercase tracking-wider text-[var(--text-muted)]">Daily Quota</p>
            <p className="mt-1 text-lg font-bold">{(ent?.dailyQuota ?? 100).toLocaleString()} req/day</p>
          </div>
          <div className="rounded-2xl border border-[var(--border)] bg-black/20 p-4">
            <p className="text-[11px] uppercase tracking-wider text-[var(--text-muted)]">Monthly Quota</p>
            <p className="mt-1 text-lg font-bold">{(ent?.monthlyQuota ?? 500).toLocaleString()} req/mo</p>
          </div>
          <div className="rounded-2xl border border-[var(--border)] bg-black/20 p-4">
            <p className="text-[11px] uppercase tracking-wider text-[var(--text-muted)]">Device Seats</p>
            <p className="mt-1 text-lg font-bold">
              {data?.devices.length ?? 0} / {ent?.maxDevices ?? 1}
            </p>
          </div>
        </div>
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        {/* Activate License Key */}
        <div className="glass-card rounded-3xl p-6">
          <h3 className="flex items-center gap-2 text-lg font-bold">
            <KeyRound className="h-5 w-5" style={{ color: "var(--accent)" }} /> Activate Pro Key
          </h3>
          <p className="mt-1 text-xs text-[var(--text-muted)]">
            Redeem a license key generated from the owner panel. Days stack automatically.
          </p>
          <form onSubmit={redeemKey} className="mt-4 flex flex-col gap-3 sm:flex-row">
            <input
              type="text"
              value={keyInput}
              onChange={(e) => setKeyInput(e.target.value.toUpperCase())}
              placeholder="JRV-PRO-XXXX-XXXX-XXXX"
              className="input-glass flex-1 rounded-2xl px-4 py-3 font-mono text-sm"
            />
            <button type="submit" className="accent-btn rounded-2xl px-5 py-3 text-sm">
              Activate
            </button>
          </form>

          {(data?.redemptions.length ?? 0) > 0 && (
            <div className="mt-5 space-y-2 border-t border-[var(--border)] pt-4">
              <p className="text-xs font-semibold text-[var(--text-muted)]">Activated Keys</p>
              {data?.redemptions.map((r) => (
                <div key={r.id} className="flex items-center justify-between text-xs">
                  <span className="font-mono">{r.keyPrefix}</span>
                  <span className="text-[var(--text-muted)]">
                    {r.grantedPermanent ? "Lifetime" : `+${r.grantedDays}d`} · {new Date(r.redeemedAt).toLocaleDateString()}
                  </span>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Devices */}
        <div className="glass-card rounded-3xl p-6">
          <h3 className="flex items-center gap-2 text-lg font-bold">
            <ShieldCheck className="h-5 w-5" style={{ color: "var(--success)" }} /> Signed-in Devices
          </h3>
          <p className="mt-1 text-xs text-[var(--text-muted)]">Free: 1 device · Pro: up to 5 devices.</p>
          <div className="mt-4 space-y-2.5">
            {data?.devices.length === 0 ? (
              <p className="text-xs text-[var(--text-muted)]">No paired Android devices registered yet.</p>
            ) : (
              data?.devices.map((d) => (
                <div key={d.id} className="flex items-center justify-between rounded-2xl border border-[var(--border)] px-4 py-3 text-xs">
                  <div>
                    <p className="font-semibold">{d.deviceLabel}</p>
                    <p className="text-[var(--text-muted)]">v{d.appVersion || "—"} · {new Date(d.lastSeenAt).toLocaleDateString()}</p>
                  </div>
                  <button
                    type="button"
                    onClick={() => void removeDevice(d.installId)}
                    className="rounded-lg p-2 text-rose-300 hover:bg-rose-400/10"
                    title="Remove device"
                  >
                    <Trash2 className="h-4 w-4" />
                  </button>
                </div>
              ))
            )}
          </div>
        </div>
      </div>

      {/* Orders & Support */}
      <div className="grid gap-6 lg:grid-cols-2">
        <div className="glass-card rounded-3xl p-6">
          <h3 className="text-lg font-bold">Order History</h3>
          <div className="mt-4 space-y-2.5 text-xs">
            {data?.orders.length === 0 ? (
              <p className="text-[var(--text-muted)]">No orders yet.</p>
            ) : (
              data?.orders.map((o) => (
                <div key={o.id} className="flex items-center justify-between rounded-2xl border border-[var(--border)] px-4 py-3">
                  <div>
                    <p className="font-semibold capitalize">Pro {o.interval} Pass</p>
                    <p className="text-[var(--text-muted)]">{new Date(o.createdAt).toLocaleDateString()} · {o.status}</p>
                  </div>
                  <span className="font-bold">{formatPriceMinor(o.totalMinor, o.currency === "USD" ? "USD" : "INR")}</span>
                </div>
              ))
            )}
          </div>
        </div>

        <div className="glass-card rounded-3xl p-6">
          <h3 className="text-lg font-bold">Billing Help</h3>
          <p className="mt-1 text-xs text-[var(--text-muted)]">Report a key activation or payment issue directly to the owner.</p>
          <form onSubmit={sendTicket} className="mt-4 space-y-3">
            <textarea
              rows={3}
              required
              value={ticketMsg}
              onChange={(e) => setTicketMsg(e.target.value)}
              placeholder="Describe your issue (account email is attached automatically)..."
              className="input-glass w-full rounded-2xl p-3.5 text-sm"
            />
            <button type="submit" className="rounded-full border border-[var(--border-strong)] px-5 py-2.5 text-xs font-semibold hover:bg-white/5">
              Submit Support Ticket
            </button>
          </form>
        </div>
      </div>
    </div>
  );
}
