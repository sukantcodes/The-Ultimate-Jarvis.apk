export default function RefundPage() {
  return (
    <div className="mx-auto max-w-3xl px-4 py-12 sm:px-6">
      <div className="glass-card space-y-5 rounded-3xl p-7 sm:p-10">
        <h1 className="text-3xl font-extrabold">Refund & Cancellation Policy</h1>
        <p className="text-xs text-[var(--text-muted)]">Effective: December 2026</p>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">Try Before You Pay</h2>
          <p>
            JARVIS provides a one-time <strong>7-day free Pro trial</strong> (when enabled) so you can thoroughly test
            every Pro capability before activating a prepaid pass.
          </p>
        </section>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">No Refunds After Activation</h2>
          <p>
            Because Prepaid Pro Passes and manual Activation Keys unlock digital entitlements immediately upon
            activation, <strong>all purchases are non-refundable once activated</strong>. There are zero automatic
            renewals or recurring surprise charges.
          </p>
        </section>
        <section className="space-y-2 text-sm leading-relaxed text-[var(--text-muted)]">
          <h2 className="text-base font-bold text-[var(--text)]">Technical Issues or Duplicate Payments</h2>
          <p>
            If a payment succeeded and your Pro Pass failed to activate, submit a ticket from your{" "}
            <strong>Account → Billing Help</strong> panel with your order ID so the owner can resolve or credit your
            account manually.
          </p>
        </section>
      </div>
    </div>
  );
}
