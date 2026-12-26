"use client";

import React, { useState } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { Menu, Moon, Sparkles, Sun, X } from "lucide-react";
import { useApp, type AccentTheme } from "./AppProviders";

const ACCENTS: Array<{ id: AccentTheme; swatch: string; label: string }> = [
  { id: "cyan", swatch: "#38bdf8", label: "Arc Cyan" },
  { id: "violet", swatch: "#a78bfa", label: "Nebula Violet" },
  { id: "emerald", swatch: "#34d399", label: "Bio Emerald" },
  { id: "amber", swatch: "#fbbf24", label: "Solar Amber" },
  { id: "rose", swatch: "#fb7185", label: "Kyraa Rose" },
];

const NAV_LINKS = [
  { href: "/", label: "Overview" },
  { href: "/pricing", label: "Pricing" },
  { href: "/download", label: "Download" },
  { href: "/redeem", label: "Redeem Key" },
  { href: "/admin", label: "Admin" },
];

export function Navbar() {
  const pathname = usePathname();
  const { accent, setAccent, mode, toggleMode, currency, setCurrency, session } = useApp();
  const [mobileOpen, setMobileOpen] = useState(false);

  return (
    <header className="sticky top-0 z-50 border-b border-[var(--border)] bg-[var(--bg-elev)] backdrop-blur-2xl">
      <div className="mx-auto flex max-w-7xl items-center justify-between gap-4 px-4 py-3 sm:px-6">
        <Link href="/" className="flex items-center gap-2.5 text-lg font-bold tracking-tight">
          <span
            className="flex h-9 w-9 items-center justify-center rounded-xl border border-[var(--border-strong)]"
            style={{ background: "linear-gradient(135deg, rgba(var(--accent-rgb),0.26), rgba(var(--accent-2-rgb),0.22))" }}
          >
            <Sparkles className="h-4 w-4" style={{ color: "var(--accent)" }} />
          </span>
          <span>
            JARVIS <span style={{ color: "var(--accent)" }}>Pro</span>
          </span>
        </Link>

        <nav className="hidden items-center gap-1 md:flex">
          {NAV_LINKS.map((link) => {
            const active = pathname === link.href;
            return (
              <Link
                key={link.href}
                href={link.href}
                className={`rounded-full px-3.5 py-2 text-sm font-medium transition ${
                  active
                    ? "pill-badge"
                    : "text-[var(--text-muted)] hover:bg-white/5 hover:text-[var(--text)]"
                }`}
              >
                {link.label}
              </Link>
            );
          })}
        </nav>

        <div className="hidden items-center gap-2.5 md:flex">
          <div className="flex items-center gap-1 rounded-full border border-[var(--border)] px-2 py-1">
            {ACCENTS.map((a) => (
              <button
                key={a.id}
                type="button"
                aria-label={a.label}
                onClick={() => setAccent(a.id)}
                className={`h-4 w-4 rounded-full transition ${accent === a.id ? "scale-125 ring-2 ring-white/80" : "opacity-65 hover:opacity-100"}`}
                style={{ backgroundColor: a.swatch }}
              />
            ))}
          </div>

          <button
            type="button"
            onClick={() => setCurrency(currency === "INR" ? "USD" : "INR")}
            className="rounded-full border border-[var(--border)] px-2.5 py-1.5 text-xs font-semibold text-[var(--text-muted)] hover:border-[var(--border-strong)] hover:text-[var(--text)]"
          >
            {currency === "INR" ? "₹ INR" : "$ USD"}
          </button>

          <button
            type="button"
            onClick={toggleMode}
            aria-label="Toggle color mode"
            className="flex h-9 w-9 items-center justify-center rounded-full border border-[var(--border)] text-[var(--text-muted)] hover:text-[var(--text)]"
          >
            {mode === "dark" ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
          </button>

          <Link
            href={session ? "/account" : "/login"}
            className="accent-btn rounded-full px-4 py-2 text-sm"
          >
            {session ? "My Account" : "Sign In"}
          </Link>
        </div>

        <button
          type="button"
          className="flex h-10 w-10 items-center justify-center rounded-xl border border-[var(--border)] md:hidden"
          onClick={() => setMobileOpen((v) => !v)}
          aria-label="Toggle menu"
        >
          {mobileOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
        </button>
      </div>

      {mobileOpen && (
        <div className="border-t border-[var(--border)] px-4 pb-5 pt-3 md:hidden">
          <div className="flex flex-col gap-1.5">
            {NAV_LINKS.map((link) => (
              <Link
                key={link.href}
                href={link.href}
                onClick={() => setMobileOpen(false)}
                className={`rounded-xl px-4 py-3 text-sm font-medium ${
                  pathname === link.href ? "pill-badge" : "text-[var(--text-muted)]"
                }`}
              >
                {link.label}
              </Link>
            ))}
            <div className="mt-2 flex items-center justify-between gap-2 border-t border-[var(--border)] pt-3">
              <div className="flex items-center gap-1.5">
                {ACCENTS.map((a) => (
                  <button
                    key={a.id}
                    type="button"
                    aria-label={a.label}
                    onClick={() => setAccent(a.id)}
                    className={`h-6 w-6 rounded-full ${accent === a.id ? "ring-2 ring-white" : "opacity-65"}`}
                    style={{ backgroundColor: a.swatch }}
                  />
                ))}
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setCurrency(currency === "INR" ? "USD" : "INR")}
                  className="rounded-full border border-[var(--border)] px-3 py-1.5 text-xs font-semibold"
                >
                  {currency === "INR" ? "₹ INR" : "$ USD"}
                </button>
                <button
                  type="button"
                  onClick={toggleMode}
                  className="flex h-9 w-9 items-center justify-center rounded-full border border-[var(--border)]"
                >
                  {mode === "dark" ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
                </button>
              </div>
            </div>
            <Link
              href={session ? "/account" : "/login"}
              onClick={() => setMobileOpen(false)}
              className="accent-btn mt-2 rounded-full py-3 text-center text-sm"
            >
              {session ? "My Account" : "Sign In"}
            </Link>
          </div>
        </div>
      )}
    </header>
  );
}
