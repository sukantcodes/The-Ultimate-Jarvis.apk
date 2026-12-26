"use client";

import React, { useCallback, useEffect, useState } from "react";
import {
  Ban,
  Check,
  Copy,
  Crown,
  Download,
  KeyRound,
  Lock,
  Pause,
  Play,
  Plus,
  RefreshCw,
  Shield,
  Tag,
  Users,
} from "lucide-react";
import { useApp } from "@/components/AppProviders";

type AdminTab = "overview" | "keys" | "users" | "promos" | "releases" | "settings" | "tickets";

interface KeyItem {
  id: string;
  keyPrefix: string;
  revealedKey: string | null;
  batchId: string;
  label: string;
  notes: string;
  isLifetime: boolean;
  durationDays: number | null;
  grantsFounderBadge: boolean;
  maxRedemptions: number;
  redeemedCount: number;
  boundEmail: string | null;
  expiresAt: string | null;
  status: string;
  computedStatus: string;
  createdAt: string;
  redemptions: Array<{ id: string; userId: string; emailSnapshot: string; redeemedAt: string; revokedAt: string | null }>;
}

interface OverviewPayload {
  configured: boolean;
  ownerPermanentConfiguredCount: number;
  kpis: {
    totalAccounts: number;
    freeAccounts: number;
    trialAccounts: number;
    proAccounts: number;
    permanentAccounts: number;
    activeKeys: number;
    totalKeyRedemptions: number;
    pendingOrders: number;
    openTickets: number;
  };
  entitlements: Array<{
    userId: string;
    emailSnapshot: string;
    planCode: string;
    status: string;
    source: string;
    isPermanent: boolean;
    isFounder: boolean;
    currentPeriodEnd: string | null;
  }>;
  promos: Array<{ code: string; grantType: string; discountValue: number; isActive: boolean; redeemedCount: number; maxRedemptions: number | null }>;
  tickets: Array<{ id: string; email: string; category: string; message: string; status: string; createdAt: string }>;
  auditLog: Array<{ id: string; action: string; targetType: string; targetId: string; createdAt: string }>;
  releases: Array<{ versionName: string; versionCode: number; channel: string; isLatest: boolean }>;
  catalog: {
    config: {
      trialEnabled: boolean;
      trialDays: number;
      gracePeriodHours: number;
      checkoutEnabled: boolean;
      announcementBanner: string;
      freeGatewayMode: string;
    };
  };
}

export default function AdminPage() {
  const { session } = useApp();
  const [authed, setAuthed] = useState(false);
  const [checking, setChecking] = useState(true);
  const [password, setPassword] = useState("");
  const [loginError, setLoginError] = useState("");
  const [tab, setTab] = useState<AdminTab>("keys");
  const [overview, setOverview] = useState<OverviewPayload | null>(null);
  const [keys, setKeys] = useState<KeyItem[]>([]);
  const [keyFilter, setKeyFilter] = useState("all");
  const [keySearch, setKeySearch] = useState("");
  const [toast, setToast] = useState<{ kind: "ok" | "error"; text: string } | null>(null);
  const [copiedText, setCopiedText] = useState<string | null>(null);

  // Create key form state
  const [newCount, setNewCount] = useState(1);
  const [newLabel, setNewLabel] = useState("");
  const [newBatchId, setNewBatchId] = useState("");
  const [newLifetime, setNewLifetime] = useState(false);
  const [newDays, setNewDays] = useState(30);
  const [newMaxUses, setNewMaxUses] = useState(1);
  const [newBoundEmail, setNewBoundEmail] = useState("");
  const [newFounder, setNewFounder] = useState(false);
  const [newExpires, setNewExpires] = useState("");
  const [lastBatch, setLastBatch] = useState<{ batchId: string; csv: string; keys: Array<{ key: string; keyPrefix: string }> } | null>(null);

  // Manual grant form
  const [grantUserId, setGrantUserId] = useState("");
  const [grantEmail, setGrantEmail] = useState("");
  const [grantDays, setGrantDays] = useState(30);

  // Promo form
  const [promoCode, setPromoCode] = useState("");
  const [promoType, setPromoType] = useState<"free_days" | "percent_off" | "fixed_off">("free_days");
  const [promoVal, setPromoVal] = useState(7);
  const [promoDesc, setPromoDesc] = useState("");

  // Release form
  const [relVer, setRelVer] = useState("");
  const [relCode, setRelCode] = useState(145);
  const [relUrl, setRelUrl] = useState("");
  const [relHash, setRelHash] = useState("");
  const [relNotes, setRelNotes] = useState("");

  // Banner / Config
  const [bannerText, setBannerText] = useState("");

  const loadAll = useCallback(async () => {
    const [ovRes, kRes] = await Promise.all([
      fetch("/api/admin/overview"),
      fetch(`/api/admin/keys?status=${encodeURIComponent(keyFilter)}&search=${encodeURIComponent(keySearch)}`),
    ]);
    if (ovRes.status === 401) {
      setAuthed(false);
      setChecking(false);
      return;
    }
    const ov = (await ovRes.json()) as OverviewPayload & { ok: boolean };
    if (ov.ok) {
      setOverview(ov);
      setBannerText(ov.catalog.config.announcementBanner ?? "");
      setAuthed(true);
    }
    if (kRes.ok) {
      const kj = (await kRes.json()) as { ok: boolean; keys?: KeyItem[] };
      if (kj.ok && kj.keys) setKeys(kj.keys);
    }
    setChecking(false);
  }, [keyFilter, keySearch]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const notify = (kind: "ok" | "error", text: string) => {
    setToast({ kind, text });
    setTimeout(() => setToast(null), 4000);
  };

  const copy = async (text: string) => {
    await navigator.clipboard.writeText(text).catch(() => {});
    setCopiedText(text);
    setTimeout(() => setCopiedText(null), 1600);
  };

  async function handleLogin(e: React.FormEvent) {
    e.preventDefault();
    setLoginError("");
    const res = await fetch("/api/admin/login", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        // OWNER_ADMIN_USER_IDS checks this Supabase identity on the server.
        ...(session?.accessToken ? { Authorization: `Bearer ${session.accessToken}` } : {}),
      },
      body: JSON.stringify({ password }),
    });
    const j = (await res.json()) as { ok: boolean; error?: string };
    if (!res.ok || !j.ok) {
      setLoginError(j.error || "Access denied.");
      return;
    }
    setPassword("");
    setAuthed(true);
    void loadAll();
  }

  async function generateKeys(e: React.FormEvent) {
    e.preventDefault();
    const res = await fetch("/api/admin/keys", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        count: newCount,
        label: newLabel,
        batchId: newBatchId,
        isLifetime: newLifetime,
        durationDays: newLifetime ? null : newDays,
        grantsFounderBadge: newFounder,
        maxRedemptions: newMaxUses,
        boundEmail: newBoundEmail || "",
        expiresAt: newExpires ? new Date(newExpires).toISOString() : "",
      }),
    });
    const j = (await res.json()) as {
      ok: boolean;
      message?: string;
      batchId?: string;
      csv?: string;
      keys?: Array<{ key: string; keyPrefix: string }>;
    };
    if (!res.ok || !j.ok || !j.keys) {
      notify("error", j.message || "Failed to generate keys.");
      return;
    }
    setLastBatch({ batchId: j.batchId ?? "", csv: j.csv ?? "", keys: j.keys });
    setNewLabel("");
    setNewBoundEmail("");
    notify("ok", `Generated ${j.keys.length} activation key(s)!`);
    void loadAll();
  }

  async function keyAction(id: string, action: "pause" | "resume" | "revoke", cascadeRevokeUsers = false) {
    const res = await fetch(`/api/admin/keys/${id}`, {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ action, cascadeRevokeUsers }),
    });
    const j = (await res.json()) as { ok: boolean; message?: string };
    if (!res.ok || !j.ok) notify("error", j.message || "Action failed.");
    else {
      notify("ok", `Key ${action}d.`);
      void loadAll();
    }
  }

  function downloadCsv(filename: string, csv: string) {
    const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    a.click();
    URL.revokeObjectURL(url);
  }

  async function mutateUser(action: "grant_days" | "grant_permanent" | "revoke", userId: string, email?: string) {
    const res = await fetch("/api/admin/entitlements", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        action,
        userId,
        email: email || undefined,
        durationDays: action === "grant_days" ? grantDays : undefined,
        reason: `Admin panel ${action}`,
      }),
    });
    const j = (await res.json()) as { ok: boolean; message?: string };
    notify(res.ok && j.ok ? "ok" : "error", j.message || `Updated ${userId}`);
    if (res.ok && j.ok) void loadAll();
  }

  async function saveConfig(key: string, value: unknown) {
    const res = await fetch("/api/admin/config", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ key, value }),
    });
    if (res.ok) {
      notify("ok", `Updated ${key}`);
      void loadAll();
    } else notify("error", "Failed to update config.");
  }

  if (checking) {
    return <div className="py-24 text-center text-sm text-[var(--text-muted)]">Verifying owner session...</div>;
  }

  if (!authed) {
    return (
      <div className="mx-auto max-w-md px-4 py-16 sm:py-24">
        <div className="glass-card rounded-3xl p-8">
          <div className="text-center">
            <span className="pill-badge inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold">
              <Lock className="h-3.5 w-3.5" /> Protected Owner Console
            </span>
            <h1 className="mt-4 text-2xl font-extrabold">JARVIS Admin Login</h1>
            <p className="mt-1.5 text-xs text-[var(--text-muted)]">
              Create & control Pro Activation Keys, manage your 2 permanent Pro owner accounts, promos, releases & kill switches.
            </p>
          </div>
          <form onSubmit={handleLogin} className="mt-6 space-y-4">
            <input
              type="password"
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Owner admin password"
              className="input-glass w-full rounded-2xl px-4 py-3 text-sm"
            />
            {loginError && (
              <div className="rounded-2xl border border-rose-400/35 bg-rose-400/10 px-4 py-2.5 text-xs text-rose-300">
                {loginError}
              </div>
            )}
            <button type="submit" className="accent-btn w-full rounded-full py-3.5 text-sm">
              Unlock Admin Console
            </button>
          </form>
        </div>
      </div>
    );
  }

  const tabs: Array<{ id: AdminTab; label: string; icon: React.ComponentType<{ className?: string }> }> = [
    { id: "keys", label: "Activation Keys", icon: KeyRound },
    { id: "overview", label: "Overview", icon: Crown },
    { id: "users", label: "Users & Pro", icon: Users },
    { id: "promos", label: "Promo Codes", icon: Tag },
    { id: "releases", label: "APK Releases", icon: Download },
    { id: "settings", label: "Controls", icon: Shield },
    { id: "tickets", label: "Tickets", icon: RefreshCw },
  ];

  return (
    <div className="mx-auto max-w-7xl space-y-6 px-4 py-10 sm:px-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-3xl font-extrabold">Owner Admin Console</h1>
          <p className="text-xs text-[var(--text-muted)]">
            Neon Backend · {overview?.ownerPermanentConfiguredCount ?? 0} permanent owner allowlist entries configured
          </p>
        </div>
        <div className="flex gap-2">
          <button
            type="button"
            onClick={() => void loadAll()}
            className="inline-flex items-center gap-1.5 rounded-full border border-[var(--border)] px-4 py-2 text-xs font-semibold"
          >
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </button>
          <button
            type="button"
            onClick={async () => {
              await fetch("/api/admin/logout", { method: "POST" });
              setAuthed(false);
            }}
            className="rounded-full border border-rose-400/30 px-4 py-2 text-xs font-semibold text-rose-300"
          >
            Lock
          </button>
        </div>
      </div>

      {toast && (
        <div
          className={`fixed bottom-6 right-6 z-50 rounded-2xl border px-5 py-3 text-xs font-semibold shadow-2xl backdrop-blur-xl ${
            toast.kind === "ok"
              ? "border-emerald-400/40 bg-emerald-950/90 text-emerald-200"
              : "border-rose-400/40 bg-rose-950/90 text-rose-200"
          }`}
        >
          {toast.text}
        </div>
      )}

      {/* Tabs */}
      <div className="flex gap-2 overflow-x-auto pb-1">
        {tabs.map((t) => (
          <button
            key={t.id}
            type="button"
            onClick={() => setTab(t.id)}
            className={`inline-flex shrink-0 items-center gap-1.5 rounded-full px-4 py-2.5 text-xs font-semibold transition ${
              tab === t.id ? "accent-btn" : "glass-card text-[var(--text-muted)] hover:text-[var(--text)]"
            }`}
          >
            <t.icon className="h-3.5 w-3.5" /> {t.label}
          </button>
        ))}
      </div>

      {/* ACTIVATION KEYS TAB */}
      {tab === "keys" && (
        <div className="space-y-6">
          <div className="glass-card rounded-3xl p-6">
            <h2 className="flex items-center gap-2 text-lg font-bold">
              <Plus className="h-5 w-5" style={{ color: "var(--accent)" }} /> Generate Activation Keys
            </h2>
            <form onSubmit={generateKeys} className="mt-4 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
              <div>
                <label className="mb-1 block text-xs text-[var(--text-muted)]">Quantity (1–100)</label>
                <input
                  type="number"
                  min={1}
                  max={100}
                  value={newCount}
                  onChange={(e) => setNewCount(Number(e.target.value))}
                  className="input-glass w-full rounded-xl px-3 py-2.5 text-sm"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-[var(--text-muted)]">Label / Buyer Name</label>
                <input
                  type="text"
                  value={newLabel}
                  onChange={(e) => setNewLabel(e.target.value)}
                  placeholder="e.g. UPI Order / Beta Tester"
                  className="input-glass w-full rounded-xl px-3 py-2.5 text-sm"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-[var(--text-muted)]">Batch ID (optional)</label>
                <input
                  type="text"
                  value={newBatchId}
                  onChange={(e) => setNewBatchId(e.target.value)}
                  placeholder="LAUNCH-DEC26"
                  className="input-glass w-full rounded-xl px-3 py-2.5 text-sm"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-[var(--text-muted)]">Max Uses / Key</label>
                <input
                  type="number"
                  min={1}
                  max={10000}
                  value={newMaxUses}
                  onChange={(e) => setNewMaxUses(Number(e.target.value))}
                  className="input-glass w-full rounded-xl px-3 py-2.5 text-sm"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-[var(--text-muted)]">Duration (Days)</label>
                <input
                  type="number"
                  min={1}
                  max={3650}
                  disabled={newLifetime}
                  value={newDays}
                  onChange={(e) => setNewDays(Number(e.target.value))}
                  className="input-glass w-full rounded-xl px-3 py-2.5 text-sm disabled:opacity-40"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-[var(--text-muted)]">Lock to Email (optional)</label>
                <input
                  type="email"
                  value={newBoundEmail}
                  onChange={(e) => setNewBoundEmail(e.target.value)}
                  placeholder="buyer@gmail.com"
                  className="input-glass w-full rounded-xl px-3 py-2.5 text-sm"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-[var(--text-muted)]">Redeem-By Expiry (optional)</label>
                <input
                  type="date"
                  value={newExpires}
                  onChange={(e) => setNewExpires(e.target.value)}
                  className="input-glass w-full rounded-xl px-3 py-2.5 text-sm"
                />
              </div>
              <div className="flex flex-col justify-end gap-2 pb-1 text-xs">
                <label className="flex cursor-pointer items-center gap-2">
                  <input type="checkbox" checked={newLifetime} onChange={(e) => setNewLifetime(e.target.checked)} className="h-4 w-4 accent-cyan-400" />
                  <span>Lifetime / Permanent Pro Key</span>
                </label>
                <label className="flex cursor-pointer items-center gap-2">
                  <input type="checkbox" checked={newFounder} onChange={(e) => setNewFounder(e.target.checked)} className="h-4 w-4 accent-amber-400" />
                  <span>Grant Founder Badge</span>
                </label>
              </div>
              <div className="sm:col-span-2 lg:col-span-4">
                <button type="submit" className="accent-btn rounded-full px-6 py-3 text-sm">
                  Generate {newCount} Pro Key{newCount > 1 ? "s" : ""}
                </button>
              </div>
            </form>

            {lastBatch && (
              <div className="mt-6 rounded-2xl border border-emerald-400/35 bg-emerald-400/10 p-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <p className="text-xs font-bold text-emerald-300">
                    Newly Generated Batch: {lastBatch.batchId} ({lastBatch.keys.length} key{lastBatch.keys.length > 1 ? "s" : ""})
                  </p>
                  <div className="flex gap-2">
                    <button
                      type="button"
                      onClick={() => void copy(lastBatch.keys.map((k) => k.key).join("\n"))}
                      className="rounded-full border border-emerald-400/40 px-3 py-1 text-xs font-semibold text-emerald-200"
                    >
                      Copy All
                    </button>
                    <button
                      type="button"
                      onClick={() => downloadCsv(`${lastBatch.batchId}.csv`, lastBatch.csv)}
                      className="rounded-full border border-emerald-400/40 px-3 py-1 text-xs font-semibold text-emerald-200"
                    >
                      Download CSV
                    </button>
                  </div>
                </div>
                <div className="mt-3 max-h-48 space-y-1.5 overflow-y-auto">
                  {lastBatch.keys.map((k) => (
                    <div key={k.key} className="flex items-center justify-between rounded-xl bg-black/30 px-3 py-2 font-mono text-xs">
                      <span>{k.key}</span>
                      <button type="button" onClick={() => void copy(k.key)} className="text-emerald-300">
                        {copiedText === k.key ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                      </button>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>

          <div className="glass-card rounded-3xl p-6">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <h2 className="text-lg font-bold">Manage Existing Keys ({keys.length})</h2>
              <div className="flex flex-wrap gap-2">
                <input
                  type="text"
                  value={keySearch}
                  onChange={(e) => setKeySearch(e.target.value)}
                  placeholder="Search label, batch, email..."
                  className="input-glass rounded-full px-3.5 py-1.5 text-xs"
                />
                <select
                  value={keyFilter}
                  onChange={(e) => setKeyFilter(e.target.value)}
                  className="input-glass rounded-full px-3 py-1.5 text-xs"
                >
                  <option value="all">All</option>
                  <option value="active">Active</option>
                  <option value="paused">Paused</option>
                  <option value="revoked">Revoked</option>
                  <option value="exhausted">Exhausted</option>
                  <option value="expired">Expired</option>
                </select>
              </div>
            </div>

            <div className="mt-4 overflow-x-auto">
              <table className="w-full min-w-[760px] text-left text-xs">
                <thead className="border-b border-[var(--border)] uppercase tracking-wider text-[var(--text-muted)]">
                  <tr>
                    <th className="py-3 pr-3">Key</th>
                    <th className="py-3 pr-3">Label / Batch</th>
                    <th className="py-3 pr-3">Duration</th>
                    <th className="py-3 pr-3">Uses</th>
                    <th className="py-3 pr-3">Status</th>
                    <th className="py-3 text-right">Controls</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[var(--border)]/50">
                  {keys.map((k) => (
                    <tr key={k.id}>
                      <td className="py-3 pr-3 font-mono">
                        <div className="flex items-center gap-1.5">
                          <span>{k.revealedKey ?? k.keyPrefix}</span>
                          {k.revealedKey && (
                            <button type="button" onClick={() => void copy(k.revealedKey!)} className="text-[var(--accent)]">
                              <Copy className="h-3.5 w-3.5" />
                            </button>
                          )}
                        </div>
                        {k.boundEmail && <p className="text-[10px] text-[var(--text-muted)]">Locked: {k.boundEmail}</p>}
                      </td>
                      <td className="py-3 pr-3">
                        <p className="font-semibold">{k.label || "—"}</p>
                        <p className="text-[10px] text-[var(--text-muted)]">{k.batchId}</p>
                      </td>
                      <td className="py-3 pr-3">
                        {k.isLifetime ? <span className="font-bold text-amber-300">LIFETIME</span> : `${k.durationDays}d`}
                        {k.grantsFounderBadge && <span className="ml-1 text-[10px] text-amber-300">★</span>}
                      </td>
                      <td className="py-3 pr-3">{k.redeemedCount} / {k.maxRedemptions}</td>
                      <td className="py-3 pr-3">
                        <span className="pill-badge rounded-full px-2.5 py-0.5 uppercase">{k.computedStatus}</span>
                      </td>
                      <td className="py-3 text-right">
                        <div className="inline-flex gap-1.5">
                          {k.status === "active" && (
                            <button type="button" onClick={() => void keyAction(k.id, "pause")} className="rounded-lg border border-[var(--border)] px-2.5 py-1 hover:bg-white/5" title="Pause">
                              <Pause className="h-3.5 w-3.5" />
                            </button>
                          )}
                          {k.status === "paused" && (
                            <button type="button" onClick={() => void keyAction(k.id, "resume")} className="rounded-lg border border-emerald-400/30 px-2.5 py-1 text-emerald-300" title="Resume">
                              <Play className="h-3.5 w-3.5" />
                            </button>
                          )}
                          {k.status !== "revoked" && (
                            <>
                              <button type="button" onClick={() => void keyAction(k.id, "revoke", false)} className="rounded-lg border border-rose-400/30 px-2.5 py-1 text-rose-300" title="Revoke key">
                                <Ban className="h-3.5 w-3.5" />
                              </button>
                              <button
                                type="button"
                                onClick={() => void keyAction(k.id, "revoke", true)}
                                className="rounded-lg border border-rose-400/50 bg-rose-500/15 px-2 py-1 text-[10px] font-bold text-rose-200"
                              >
                                Revoke + Users
                              </button>
                            </>
                          )}
                        </div>
                      </td>
                    </tr>
                  ))}
                  {keys.length === 0 && (
                    <tr>
                      <td colSpan={6} className="py-8 text-center text-[var(--text-muted)]">
                        No activation keys created yet. Generate your first key above.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      {/* OVERVIEW TAB */}
      {tab === "overview" && overview && (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          {[
            ["Total Accounts", overview.kpis.totalAccounts],
            ["Free Accounts", overview.kpis.freeAccounts],
            ["Active Trials", overview.kpis.trialAccounts],
            ["Active Pro", overview.kpis.proAccounts],
            ["Permanent Pro", overview.kpis.permanentAccounts],
            ["Active Keys", overview.kpis.activeKeys],
            ["Key Redemptions", overview.kpis.totalKeyRedemptions],
            ["Open Tickets", overview.kpis.openTickets],
          ].map(([label, val]) => (
            <div key={String(label)} className="glass-card rounded-2xl p-5">
              <p className="text-xs uppercase tracking-wider text-[var(--text-muted)]">{label}</p>
              <p className="mt-2 text-3xl font-extrabold" style={{ color: "var(--accent)" }}>{val}</p>
            </div>
          ))}
        </div>
      )}

      {/* USERS TAB */}
      {tab === "users" && overview && (
        <div className="space-y-6">
          <div className="glass-card rounded-3xl p-6">
            <h2 className="text-lg font-bold">Manual Grant / Permanent Pro Override</h2>
            <p className="mt-1 text-xs text-[var(--text-muted)]">
              Your two owner accounts are automatically protected by <code>OWNER_PERMANENT_PRO_EMAILS</code> / <code>OWNER_PERMANENT_PRO_USER_IDS</code>.
            </p>
            <div className="mt-4 grid gap-3 sm:grid-cols-4">
              <input value={grantUserId} onChange={(e) => setGrantUserId(e.target.value)} placeholder="Supabase User UUID" className="input-glass rounded-xl px-3 py-2.5 text-xs" />
              <input value={grantEmail} onChange={(e) => setGrantEmail(e.target.value)} placeholder="Email (optional)" className="input-glass rounded-xl px-3 py-2.5 text-xs" />
              <input type="number" min={1} max={3650} value={grantDays} onChange={(e) => setGrantDays(Number(e.target.value))} className="input-glass rounded-xl px-3 py-2.5 text-xs" />
              <div className="flex gap-2">
                <button type="button" onClick={() => void mutateUser("grant_days", grantUserId, grantEmail)} className="accent-btn flex-1 rounded-xl text-xs">Grant Days</button>
                <button type="button" onClick={() => void mutateUser("grant_permanent", grantUserId, grantEmail)} className="rounded-xl border border-amber-400/40 px-3 text-xs font-bold text-amber-300">Permanent</button>
              </div>
            </div>
          </div>

          <div className="glass-card overflow-x-auto rounded-3xl p-6">
            <table className="w-full min-w-[680px] text-left text-xs">
              <thead className="border-b border-[var(--border)] uppercase tracking-wider text-[var(--text-muted)]">
                <tr>
                  <th className="py-3">Account</th>
                  <th className="py-3">Plan</th>
                  <th className="py-3">Source</th>
                  <th className="py-3">Expiry</th>
                  <th className="py-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--border)]/50">
                {overview.entitlements.map((u) => (
                  <tr key={u.userId}>
                    <td className="py-3">
                      <p className="font-semibold">{u.emailSnapshot || u.userId}</p>
                      <p className="font-mono text-[10px] text-[var(--text-muted)]">{u.userId}</p>
                    </td>
                    <td className="py-3">
                      <span className="pill-badge rounded-full px-2.5 py-0.5 uppercase">
                        {u.isPermanent ? "PERMANENT PRO" : `${u.planCode} (${u.status})`}
                      </span>
                    </td>
                    <td className="py-3">{u.source}</td>
                    <td className="py-3">{u.isPermanent ? "Never" : u.currentPeriodEnd ? new Date(u.currentPeriodEnd).toLocaleDateString() : "—"}</td>
                    <td className="py-3 text-right">
                      {!u.isPermanent && (
                        <div className="inline-flex gap-1.5">
                          <button type="button" onClick={() => void mutateUser("grant_days", u.userId, u.emailSnapshot)} className="rounded-lg border border-[var(--border)] px-2.5 py-1">+30d</button>
                          <button type="button" onClick={() => void mutateUser("grant_permanent", u.userId, u.emailSnapshot)} className="rounded-lg border border-amber-400/35 px-2.5 py-1 text-amber-300">Perm</button>
                          <button type="button" onClick={() => void mutateUser("revoke", u.userId, u.emailSnapshot)} className="rounded-lg border border-rose-400/35 px-2.5 py-1 text-rose-300">Revoke</button>
                        </div>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* PROMOS TAB */}
      {tab === "promos" && overview && (
        <div className="glass-card space-y-5 rounded-3xl p-6">
          <h2 className="text-lg font-bold">Create / Update Promo Code</h2>
          <div className="grid gap-3 sm:grid-cols-5">
            <input value={promoCode} onChange={(e) => setPromoCode(e.target.value.toUpperCase())} placeholder="WELCOME7" className="input-glass rounded-xl px-3 py-2.5 text-xs uppercase" />
            <select value={promoType} onChange={(e) => setPromoType(e.target.value as "free_days" | "percent_off" | "fixed_off")} className="input-glass rounded-xl px-3 py-2.5 text-xs">
              <option value="free_days">Free Pro Days</option>
              <option value="percent_off">Percent Off</option>
              <option value="fixed_off">Fixed Off (minor units)</option>
            </select>
            <input type="number" min={1} value={promoVal} onChange={(e) => setPromoVal(Number(e.target.value))} className="input-glass rounded-xl px-3 py-2.5 text-xs" />
            <input value={promoDesc} onChange={(e) => setPromoDesc(e.target.value)} placeholder="Description" className="input-glass rounded-xl px-3 py-2.5 text-xs" />
            <button
              type="button"
              onClick={async () => {
                const res = await fetch("/api/admin/promos", {
                  method: "POST",
                  headers: { "Content-Type": "application/json" },
                  body: JSON.stringify({ code: promoCode, grantType: promoType, discountValue: promoVal, description: promoDesc, isActive: true }),
                });
                notify(res.ok ? "ok" : "error", res.ok ? "Promo saved." : "Invalid promo input.");
                if (res.ok) { setPromoCode(""); setPromoDesc(""); void loadAll(); }
              }}
              className="accent-btn rounded-xl text-xs"
            >
              Save Promo
            </button>
          </div>
          <div className="space-y-2 border-t border-[var(--border)] pt-4 text-xs">
            {overview.promos.map((p) => (
              <div key={p.code} className="flex items-center justify-between rounded-xl border border-[var(--border)] px-4 py-3">
                <div>
                  <span className="font-mono font-bold">{p.code}</span>
                  <span className="ml-2 text-[var(--text-muted)]">{p.grantType}: {p.discountValue} · used {p.redeemedCount}</span>
                </div>
                <button
                  type="button"
                  onClick={async () => {
                    await fetch("/api/admin/promos", {
                      method: "PATCH",
                      headers: { "Content-Type": "application/json" },
                      body: JSON.stringify({ code: p.code, isActive: !p.isActive }),
                    });
                    void loadAll();
                  }}
                  className="pill-badge rounded-full px-3 py-1"
                >
                  {p.isActive ? "Active" : "Paused"}
                </button>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* RELEASES TAB */}
      {tab === "releases" && overview && (
        <div className="glass-card space-y-5 rounded-3xl p-6">
          <h2 className="text-lg font-bold">Publish APK Release</h2>
          <div className="grid gap-3 sm:grid-cols-2">
            <input value={relVer} onChange={(e) => setRelVer(e.target.value)} placeholder="Version Name (e.g. 1.8.9)" className="input-glass rounded-xl px-3 py-2.5 text-xs" />
            <input type="number" value={relCode} onChange={(e) => setRelCode(Number(e.target.value))} placeholder="Version Code (e.g. 145)" className="input-glass rounded-xl px-3 py-2.5 text-xs" />
            <input value={relUrl} onChange={(e) => setRelUrl(e.target.value)} placeholder="https://github.com/.../jarvis.apk" className="input-glass rounded-xl px-3 py-2.5 text-xs sm:col-span-2" />
            <input value={relHash} onChange={(e) => setRelHash(e.target.value)} placeholder="SHA-256 checksum (optional)" className="input-glass rounded-xl px-3 py-2.5 text-xs sm:col-span-2" />
            <textarea rows={3} value={relNotes} onChange={(e) => setRelNotes(e.target.value)} placeholder="Changelog lines..." className="input-glass rounded-xl px-3 py-2.5 text-xs sm:col-span-2" />
            <button
              type="button"
              onClick={async () => {
                const res = await fetch("/api/admin/releases", {
                  method: "POST",
                  headers: { "Content-Type": "application/json" },
                  body: JSON.stringify({ versionName: relVer, versionCode: relCode, downloadUrl: relUrl, sha256: relHash, changelogMd: relNotes, isLatest: true }),
                });
                notify(res.ok ? "ok" : "error", res.ok ? "Release published!" : "Check URL and version fields.");
                if (res.ok) void loadAll();
              }}
              className="accent-btn rounded-xl py-3 text-xs sm:col-span-2"
            >
              Publish Release
            </button>
          </div>
        </div>
      )}

      {/* SETTINGS TAB */}
      {tab === "settings" && overview && (
        <div className="glass-card space-y-5 rounded-3xl p-6 text-sm">
          <h2 className="text-lg font-bold">Runtime Kill Switches & Config</h2>
          <div className="flex items-center justify-between border-b border-[var(--border)] pb-4">
            <div>
              <p className="font-semibold">7-Day Free Trial Enabled</p>
              <p className="text-xs text-[var(--text-muted)]">Allow eligible accounts to start a free Pro trial.</p>
            </div>
            <button type="button" onClick={() => void saveConfig("trial_enabled", !overview.catalog.config.trialEnabled)} className="pill-badge rounded-full px-4 py-1.5 text-xs font-bold">
              {overview.catalog.config.trialEnabled ? "ON" : "OFF"}
            </button>
          </div>
          <div className="flex items-center justify-between border-b border-[var(--border)] pb-4">
            <div>
              <p className="font-semibold">Online Checkout Enabled (Phase 5 Gateway)</p>
              <p className="text-xs text-[var(--text-muted)]">Current adapter: {overview.catalog.config.freeGatewayMode}</p>
            </div>
            <button type="button" onClick={() => void saveConfig("checkout_enabled", !overview.catalog.config.checkoutEnabled)} className="pill-badge rounded-full px-4 py-1.5 text-xs font-bold">
              {overview.catalog.config.checkoutEnabled ? "ON" : "OFF"}
            </button>
          </div>
          <div className="space-y-2">
            <label className="text-xs font-semibold text-[var(--text-muted)]">Website Announcement Banner</label>
            <div className="flex gap-2">
              <input value={bannerText} onChange={(e) => setBannerText(e.target.value)} placeholder="Leave blank to hide banner" className="input-glass flex-1 rounded-xl px-3.5 py-2.5 text-xs" />
              <button type="button" onClick={() => void saveConfig("announcement_banner", bannerText)} className="accent-btn rounded-xl px-5 py-2.5 text-xs">Save</button>
            </div>
          </div>
        </div>
      )}

      {/* TICKETS TAB */}
      {tab === "tickets" && overview && (
        <div className="glass-card space-y-3 rounded-3xl p-6 text-xs">
          <h2 className="text-lg font-bold">Support Tickets ({overview.tickets.length})</h2>
          {overview.tickets.length === 0 ? (
            <p className="text-[var(--text-muted)]">No open tickets.</p>
          ) : (
            overview.tickets.map((t) => (
              <div key={t.id} className="rounded-2xl border border-[var(--border)] p-4">
                <div className="flex items-center justify-between">
                  <span className="font-bold">{t.email || "guest"} · {t.category}</span>
                  <span className="pill-badge rounded-full px-2.5 py-0.5 uppercase">{t.status}</span>
                </div>
                <p className="mt-2 text-[var(--text-muted)]">{t.message}</p>
              </div>
            ))
          )}
        </div>
      )}
    </div>
  );
}
