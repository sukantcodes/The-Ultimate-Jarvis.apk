import Link from "next/link";

export function Footer() {
  return (
    <footer className="mt-20 border-t border-[var(--border)] bg-[var(--bg-elev)]/60">
      <div className="mx-auto grid max-w-7xl gap-10 px-4 py-12 sm:grid-cols-2 sm:px-6 lg:grid-cols-4">
        <div>
          <h3 className="text-base font-bold">
            JARVIS <span style={{ color: "var(--accent)" }}>Assistant</span>
          </h3>
          <p className="mt-2 text-sm leading-relaxed text-[var(--text-muted)]">
            Every basic voice, ChatBox, BYOK AI, and phone automation feature stays free forever.
            Prepaid Pro Passes run on Neon Serverless Postgres with zero auto-debit surprises.
          </p>
        </div>
        <div>
          <h4 className="text-xs font-semibold uppercase tracking-widest text-[var(--text-muted)]">Product</h4>
          <ul className="mt-3 space-y-2 text-sm">
            <li><Link href="/pricing" className="text-[var(--text-muted)] hover:text-[var(--text)]">Pricing & Plans</Link></li>
            <li><Link href="/download" className="text-[var(--text-muted)] hover:text-[var(--text)]">APK Download Hub</Link></li>
            <li><Link href="/redeem" className="text-[var(--text-muted)] hover:text-[var(--text)]">Activate Pro Key</Link></li>
            <li><Link href="/account" className="text-[var(--text-muted)] hover:text-[var(--text)]">Account & Billing</Link></li>
          </ul>
        </div>
        <div>
          <h4 className="text-xs font-semibold uppercase tracking-widest text-[var(--text-muted)]">Legal</h4>
          <ul className="mt-3 space-y-2 text-sm">
            <li><Link href="/legal/terms" className="text-[var(--text-muted)] hover:text-[var(--text)]">Terms of Service</Link></li>
            <li><Link href="/legal/privacy" className="text-[var(--text-muted)] hover:text-[var(--text)]">Privacy Policy</Link></li>
            <li><Link href="/legal/refund" className="text-[var(--text-muted)] hover:text-[var(--text)]">Refund Policy</Link></li>
          </ul>
        </div>
        <div>
          <h4 className="text-xs font-semibold uppercase tracking-widest text-[var(--text-muted)]">Platform</h4>
          <ul className="mt-3 space-y-2 text-sm">
            <li><Link href="/login" className="text-[var(--text-muted)] hover:text-[var(--text)]">Sign In / Register</Link></li>
            <li><Link href="/admin" className="text-[var(--text-muted)] hover:text-[var(--text)]">Owner Admin Console</Link></li>
            <li><span className="text-[var(--text-muted)]">Built by ♪Sukant♪Codes♪</span></li>
          </ul>
        </div>
      </div>
      <div className="border-t border-[var(--border)] px-4 py-5 text-center text-xs text-[var(--text-muted)]">
        © {new Date().getFullYear()} The Ultimate JARVIS · Android 8.0+ · Neon + Supabase Hybrid Architecture
      </div>
    </footer>
  );
}
