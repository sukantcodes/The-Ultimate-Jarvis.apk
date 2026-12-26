export default function PrivacyPage() {
  return (
    <div className="mx-auto max-w-3xl px-4 py-12 sm:px-6">
      <div className="glass-card space-y-5 rounded-3xl p-7 sm:p-10">
        <h1 className="text-3xl font-extrabold">Privacy Policy</h1>
        <p className="text-xs text-[var(--text-muted)]">Effective: December 2026</p>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">1. Data Processors</h2>
          <p>
            Account authentication (Email / Google) and app usage telemetry are handled by <strong>Supabase</strong>{" "}
            (only for signed-in accounts; Guest Mode sends no telemetry). Subscription plans, prepaid orders, activation
            keys, and APK releases on this website run on <strong>Neon Serverless Postgres</strong>.
          </p>
        </section>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">2. What We Do Not Collect</h2>
          <p>
            We never collect IMEI, SIM numbers, contacts, SMS, call logs, hardware serials, or your BYOK AI API keys on
            our servers. Trial abuse checks store only one-way SHA-256 hashes of normalized emails and random per-install
            IDs.
          </p>
        </section>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">3. Security & Encryption</h2>
          <p>
            Tokens and cached entitlements on Android are stored inside Android Keystore-backed{" "}
            <code>EncryptedSharedPreferences</code>. Activation keys are hashed with SHA-256 before storage.
          </p>
        </section>
      </div>
    </div>
  );
}
