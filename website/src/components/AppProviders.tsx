"use client";

import React, { createContext, useCallback, useContext, useEffect, useState } from "react";

export type AccentTheme = "cyan" | "violet" | "emerald" | "amber" | "rose";
export type ColorMode = "dark" | "light";
export type CurrencyCode = "INR" | "USD";

export interface AuthSessionClient {
  accessToken: string;
  refreshToken: string;
  userId: string;
  email: string;
  displayName: string;
  expiresAt: number;
}

interface AppContextValue {
  accent: AccentTheme;
  setAccent: (a: AccentTheme) => void;
  mode: ColorMode;
  toggleMode: () => void;
  currency: CurrencyCode;
  setCurrency: (c: CurrencyCode) => void;
  session: AuthSessionClient | null;
  setSession: (s: AuthSessionClient | null) => void;
  logout: () => void;
  supabaseUrl: string;
  supabaseKey: string;
}

const SESSION_KEY = "jarvis_web_auth_session_v1";
const PREFS_KEY = "jarvis_web_ui_prefs_v1";

const AppContext = createContext<AppContextValue | null>(null);

export function AppProviders({ children }: { children: React.ReactNode }) {
  const [accent, setAccentState] = useState<AccentTheme>("cyan");
  const [mode, setMode] = useState<ColorMode>("dark");
  const [currency, setCurrencyState] = useState<CurrencyCode>("INR");
  const [session, setSessionState] = useState<AuthSessionClient | null>(null);

  const supabaseUrl = (
    process.env.NEXT_PUBLIC_SUPABASE_URL || "https://yeggjbjcoaaoqntqyjdv.supabase.co"
  ).replace(/\/+$/, "");
  const supabaseKey = (process.env.NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY || "").trim();

  useEffect(() => {
    try {
      const savedPrefs = JSON.parse(localStorage.getItem(PREFS_KEY) || "{}") as {
        accent?: AccentTheme;
        mode?: ColorMode;
        currency?: CurrencyCode;
      };
      if (savedPrefs.accent) {
        setAccentState(savedPrefs.accent);
        document.documentElement.setAttribute("data-accent", savedPrefs.accent);
      }
      if (savedPrefs.mode) {
        setMode(savedPrefs.mode);
        document.documentElement.setAttribute("data-mode", savedPrefs.mode);
      }
      if (savedPrefs.currency) {
        setCurrencyState(savedPrefs.currency);
      } else {
        fetch("/api/public/geo")
          .then((r) => r.json())
          .then((d: { currency?: CurrencyCode }) => {
            if (d.currency === "USD" || d.currency === "INR") setCurrencyState(d.currency);
          })
          .catch(() => {});
      }

      const rawSession = localStorage.getItem(SESSION_KEY);
      if (rawSession) {
        const parsed = JSON.parse(rawSession) as AuthSessionClient;
        if (parsed.accessToken && parsed.userId) setSessionState(parsed);
      }
    } catch {
      // ignore storage failures
    }
  }, []);

  const persistPrefs = useCallback((patch: Partial<{ accent: AccentTheme; mode: ColorMode; currency: CurrencyCode }>) => {
    try {
      const cur = JSON.parse(localStorage.getItem(PREFS_KEY) || "{}") as Record<string, string>;
      localStorage.setItem(PREFS_KEY, JSON.stringify({ ...cur, ...patch }));
    } catch {
      // ignore
    }
  }, []);

  const setAccent = useCallback(
    (next: AccentTheme) => {
      setAccentState(next);
      document.documentElement.setAttribute("data-accent", next);
      persistPrefs({ accent: next });
    },
    [persistPrefs]
  );

  const toggleMode = useCallback(() => {
    setMode((prev) => {
      const next = prev === "dark" ? "light" : "dark";
      document.documentElement.setAttribute("data-mode", next);
      persistPrefs({ mode: next });
      return next;
    });
  }, [persistPrefs]);

  const setCurrency = useCallback(
    (c: CurrencyCode) => {
      setCurrencyState(c);
      persistPrefs({ currency: c });
    },
    [persistPrefs]
  );

  const setSession = useCallback((s: AuthSessionClient | null) => {
    setSessionState(s);
    try {
      if (s) localStorage.setItem(SESSION_KEY, JSON.stringify(s));
      else localStorage.removeItem(SESSION_KEY);
    } catch {
      // ignore
    }
  }, []);

  const logout = useCallback(() => {
    setSession(null);
  }, [setSession]);

  return (
    <AppContext.Provider
      value={{
        accent,
        setAccent,
        mode,
        toggleMode,
        currency,
        setCurrency,
        session,
        setSession,
        logout,
        supabaseUrl,
        supabaseKey,
      }}
    >
      {children}
    </AppContext.Provider>
  );
}

export function useApp(): AppContextValue {
  const ctx = useContext(AppContext);
  if (!ctx) throw new Error("useApp must be used inside AppProviders");
  return ctx;
}
