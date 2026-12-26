export default function TermsPage() {
  return (
    <div className="mx-auto max-w-3xl px-4 py-12 sm:px-6">
      <div className="glass-card space-y-5 rounded-3xl p-7 sm:p-10">
        <h1 className="text-3xl font-extrabold">Terms of Service</h1>
        <p className="text-xs text-[var(--text-muted)]">Effective: December 2026</p>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">1. Free Forever Core & Prepaid Pro Passes</h2>
          <p>
            Every basic feature of JARVIS remains available on the Free plan. Optional JARVIS Pro passes are sold as
            prepaid 30-day or 365-day time blocks (or redeemed via owner-issued Activation Keys) with no recurring
            auto-debit unless explicitly opted in.
          </p>
        </section>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">2. Bring Your Own Key (BYOK)</h2>
          <p>
            JARVIS connects directly to third-party AI APIs using keys you supply. You are responsible for respecting
            each provider&apos;s terms, usage quotas, and privacy rules.
          </p>
        </section>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">3. Activation Keys & Abuse</h2>
          <p>
            Manual activation keys (JRV-PRO-...) are personal licenses and may not be resold, shared beyond their
            configured redemption limit, or brute-forced. Keys violating these terms may be revoked immediately.
          </p>
        </section>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">4. Device Permissions & Automation</h2>
          <p>
            Accessibility, microphone, notification, and calling capabilities run only after explicit Android user
            consent. You are solely responsible for actions you instruct JARVIS to perform on your device.
          </p>
        </section>
      </div>
    </div>
  );
}
