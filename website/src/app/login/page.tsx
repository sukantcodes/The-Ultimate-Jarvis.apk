"use client";

import React, { useState } from "react";
import { useRouter } from "next/navigation";
import { Lock, Mail, ShieldCheck, Sparkles } from "lucide-react";
import { useApp } from "@/components/AppProviders";

type AuthMode = "signin" | "signup" | "reset";

export default function LoginPage() {
  const router = useRouter();
  const { supabaseUrl, supabaseKey, setSession, session } = useApp();
  const [mode, setMode] = useState<AuthMode>("signin");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState<{ kind: "error" | "ok"; text: string } | null>(null);

  if (session) {
    return (
      <div className="mx-auto max-w-md px-4 py-20 text-center">
        <div className="glass-card rounded-3xl p-8">
          <ShieldCheck className="mx-auto h-10 w-10" style={{ color: "var(--success)" }} />
          <h1 className="mt-4 text-2xl font-bold">Signed in</h1>
          <p className="mt-2 text-sm text-[var(--text-muted)]">{session.email}</p>
          <button
            type="button"
            onClick={() => router.push("/account")}
            className="accent-btn mt-6 w-full rounded-full py-3 text-sm"
          >
            Open My Account
          </button>
        </div>
      </div>
    );
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setStatus(null);
    if (!supabaseKey) {
      setStatus({
        kind: "error",
        text: "NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY is not configured yet on this website deployment.",
      });
      return;
    }
    setBusy(true);
    try {
      if (mode === "reset") {
        const res = await fetch(`${supabaseUrl}/auth/v1/recover`, {
          method: "POST",
          headers: { apikey: supabaseKey, "Content-Type": "application/json" },
          body: JSON.stringify({ email: email.trim() }),
        });
        if (!res.ok) throw new Error("Could not send password reset email.");
        setStatus({ kind: "ok", text: "If an account exists for that email, a reset link has been sent." });
        return;
      }

      const endpoint =
        mode === "signup" ? `${supabaseUrl}/auth/v1/signup` : `${supabaseUrl}/auth/v1/token?grant_type=password`;
      const res = await fetch(endpoint, {
        method: "POST",
        headers: { apikey: supabaseKey, "Content-Type": "application/json" },
        body: JSON.stringify({ email: email.trim(), password }),
      });
      const data = (await res.json()) as Record<string, unknown>;
      if (!res.ok) {
        const msg = (data.msg as string) || (data.error_description as string) || (data.error as string) || "Authentication failed.";
        throw new Error(msg);
      }

      if (mode === "signup" && !data.access_token) {
        setStatus({
          kind: "ok",
          text: "Account created! Check your inbox to confirm your email, then sign in.",
        });
        setMode("signin");
        return;
      }

      const user = (data.user ?? {}) as Record<string, unknown>;
      const meta = (user.user_metadata ?? {}) as Record<string, unknown>;
      setSession({
        accessToken: String(data.access_token),
        refreshToken: String(data.refresh_token ?? ""),
        userId: String(user.id ?? ""),
        email: String(user.email ?? email.trim()),
        displayName: String(meta.full_name ?? meta.name ?? email.split("@")[0] ?? "JARVIS Operator"),
        expiresAt: Math.floor(Date.now() / 1000) + Number(data.expires_in ?? 3600),
      });
      router.push("/account");
    } catch (err) {
      setStatus({ kind: "error", text: err instanceof Error ? err.message : "Sign-in failed." });
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="mx-auto max-w-md px-4 py-14 sm:py-20">
      <div className="glass-card rounded-3xl p-7 sm:p-9">
        <div className="text-center">
          <span className="pill-badge inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold">
            <Sparkles className="h-3.5 w-3.5" /> Shared Android + Web Identity
          </span>
          <h1 className="mt-4 text-2xl font-extrabold">
            {mode === "signin" ? "Sign in to JARVIS" : mode === "signup" ? "Create account" : "Reset password"}
          </h1>
          <p className="mt-1.5 text-xs text-[var(--text-muted)]">
            Use the exact same email as your JARVIS Android app so Pro unlocks instantly everywhere.
          </p>
        </div>

        <form onSubmit={submit} className="mt-6 space-y-4">
          <div>
            <label className="mb-1.5 block text-xs font-semibold text-[var(--text-muted)]">Email</label>
            <div className="relative">
              <Mail className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[var(--text-muted)]" />
              <input
                type="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="you@example.com"
                className="input-glass w-full rounded-2xl py-3 pl-10 pr-4 text-sm"
              />
            </div>
          </div>

          {mode !== "reset" && (
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-[var(--text-muted)]">Password</label>
              <div className="relative">
                <Lock className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[var(--text-muted)]" />
                <input
                  type="password"
                  required
                  minLength={8}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="At least 8 characters"
                  className="input-glass w-full rounded-2xl py-3 pl-10 pr-4 text-sm"
                />
              </div>
            </div>
          )}

          {status && (
            <div
              className={`rounded-2xl border px-4 py-3 text-xs font-medium ${
                status.kind === "ok"
                  ? "border-emerald-400/35 bg-emerald-400/10 text-emerald-300"
                  : "border-rose-400/35 bg-rose-400/10 text-rose-300"
              }`}
            >
              {status.text}
            </div>
          )}

          <button type="submit" disabled={busy} className="accent-btn w-full rounded-full py-3.5 text-sm">
            {busy ? "Please wait..." : mode === "signin" ? "Sign In" : mode === "signup" ? "Create Account" : "Send Reset Link"}
          </button>
        </form>

        <div className="mt-6 flex flex-wrap justify-between gap-2 text-xs text-[var(--text-muted)]">
          {mode !== "signin" && (
            <button type="button" onClick={() => setMode("signin")} className="hover:text-[var(--text)]">
              Back to Sign In
            </button>
          )}
          {mode === "signin" && (
            <>
              <button type="button" onClick={() => setMode("signup")} className="hover:text-[var(--text)]">
                Need an account? Sign up
              </button>
              <button type="button" onClick={() => setMode("reset")} className="hover:text-[var(--text)]">
                Forgot password?
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  );
}
