"use client";

import React, { useEffect, useState } from "react";
import { Check, Copy, Download, ShieldCheck, Smartphone } from "lucide-react";

interface Release {
  id: string;
  versionName: string;
  versionCode: number;
  channel: string;
  downloadUrl: string;
  sha256: string;
  sizeBytes: number;
  minAndroidSdk: number;
  changelogMd: string;
  isLatest: boolean;
  publishedAt: string;
}

export default function DownloadPage() {
  const [releases, setReleases] = useState<Release[]>([]);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  useEffect(() => {
    fetch("/api/public/releases")
      .then((r) => r.json())
      .then((d: { ok: boolean; releases?: Release[] }) => {
        if (d.ok && d.releases) setReleases(d.releases);
      })
      .catch(() => {});
  }, []);

  const latest = releases.find((r) => r.isLatest && r.channel === "stable") ?? releases[0];

  const copyHash = async (id: string, hash: string) => {
    await navigator.clipboard.writeText(hash).catch(() => {});
    setCopiedId(id);
    setTimeout(() => setCopiedId(null), 2000);
  };

  return (
    <div className="mx-auto max-w-5xl px-4 py-12 sm:px-6 sm:py-16">
      <div className="text-center">
        <span className="pill-badge inline-flex items-center gap-1.5 rounded-full px-3.5 py-1 text-xs font-semibold uppercase tracking-wider">
          <Smartphone className="h-3.5 w-3.5" /> Official Android APK Hub
        </span>
        <h1 className="mt-4 text-3xl font-extrabold tracking-tight sm:text-5xl">
          Download <span className="text-gradient">JARVIS</span>
        </h1>
        <p className="mx-auto mt-3 max-w-xl text-sm text-[var(--text-muted)]">
          Android 8.0+ (ARM64 & ARMv7). Verify your download with SHA-256 and install updates cleanly without losing data.
        </p>
      </div>

      {latest && (
        <div
          className="glass-card mt-10 rounded-3xl p-7 sm:p-9"
          style={{ borderColor: "rgba(var(--accent-rgb), 0.45)" }}
        >
          <div className="flex flex-wrap items-start justify-between gap-4">
            <div>
              <span className="pill-badge rounded-full px-3 py-1 text-xs font-semibold uppercase">
                Latest {latest.channel}
              </span>
              <h2 className="mt-3 text-3xl font-extrabold">
                v{latest.versionName} <span className="text-base font-medium text-[var(--text-muted)]">({latest.versionCode})</span>
              </h2>
              <p className="mt-1 text-xs text-[var(--text-muted)]">
                Min Android SDK {latest.minAndroidSdk} (Android 8.0+)
                {latest.sizeBytes > 0 ? ` · ${(latest.sizeBytes / 1024 / 1024).toFixed(1)} MB` : ""}
              </p>
            </div>
            <a
              href={latest.downloadUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="accent-btn inline-flex items-center gap-2 rounded-full px-6 py-3.5 text-sm"
            >
              <Download className="h-4 w-4" /> Download APK
            </a>
          </div>

          {latest.sha256 && (
            <div className="mt-5 flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-[var(--border)] bg-black/20 px-4 py-3 text-xs">
              <div className="flex min-w-0 items-center gap-2">
                <ShieldCheck className="h-4 w-4 shrink-0" style={{ color: "var(--success)" }} />
                <code className="truncate text-[var(--text-muted)]">SHA-256: {latest.sha256}</code>
              </div>
              <button
                type="button"
                onClick={() => copyHash(latest.id, latest.sha256)}
                className="inline-flex items-center gap-1 font-semibold"
                style={{ color: "var(--accent)" }}
              >
                {copiedId === latest.id ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                {copiedId === latest.id ? "Copied" : "Copy"}
              </button>
            </div>
          )}

          <div className="mt-6 border-t border-[var(--border)] pt-5">
            <h3 className="text-sm font-bold">Release Notes</h3>
            <ul className="mt-2.5 space-y-1.5 text-sm text-[var(--text-muted)]">
              {latest.changelogMd
                .split("\\n")
                .flatMap((line) => line.split("\n"))
                .map((s) => s.trim())
                .filter(Boolean)
                .map((line, i) => (
                  <li key={i}>{line}</li>
                ))}
            </ul>
          </div>
        </div>
      )}

      {releases.length > 1 && (
        <div className="mt-10 space-y-4">
          <h3 className="text-lg font-bold">Release History</h3>
          {releases.slice(1).map((r) => (
            <div key={r.id} className="glass-card flex flex-wrap items-center justify-between gap-4 rounded-2xl p-5">
              <div>
                <div className="flex items-center gap-2">
                  <span className="font-bold">v{r.versionName}</span>
                  <span className="text-xs text-[var(--text-muted)]">({r.versionCode}) · {r.channel}</span>
                </div>
                <p className="mt-1 text-xs text-[var(--text-muted)]">
                  {new Date(r.publishedAt).toLocaleDateString()}
                </p>
              </div>
              <a
                href={r.downloadUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="rounded-full border border-[var(--border-strong)] px-4 py-2 text-xs font-semibold hover:bg-white/5"
              >
                Download
              </a>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
