# JARVIS Pro Companion Website & Neon Backend

Production-grade companion site, **Neon Serverless Postgres** billing backend, manual **Pro Activation Key Manager**, APK Download Hub, Legal pages, and **Owner Admin Console** for **The Ultimate JARVIS**.

## Key Features
- **Every basic JARVIS feature stays Free forever** (voice, wake word, ChatBox, phone automation, Clock, Gallery, core themes/orbs, unlimited BYOK API keys).
- **Prepaid Pro Pass** (30-day & 365-day stackable passes, dual INR ₹ / USD $ with region auto-detect + manual toggle, 7-day free trial, explicit no-refund-after-activation policy).
- **Two Permanent Pro Owner Accounts** enforced server-side via `OWNER_PERMANENT_PRO_EMAILS` / `OWNER_PERMANENT_PRO_USER_IDS`.
- **Manual Pro Activation Keys (`JRV-PRO-XXXX-XXXX-XXXX`)**:
  - Generate single or bulk batches (1–100) from `/admin`.
  - Choose duration (days) or **Lifetime / Permanent Pro**, max uses, redeem-by expiry, bound buyer email, and optional Founder badge.
  - Full live control: Search, filter, Copy / CSV export, **Pause, Resume, Revoke**, and **Revoke + cascade revoke granted Pro**.
- **Gateway-Agnostic Checkout**: `src/lib/payments/provider.ts` defines the `PaymentProvider` interface so any free gateway can be plugged in cleanly in Phase 5 without touching the Android app or DB schema.

## Quick Setup (with `pnpm`)

```bash
cd website
pnpm install
cp .env.example .env.local
# Fill in DATABASE_URL (Neon), SUPABASE_URL, SUPABASE_PUBLISHABLE_KEY,
# OWNER_PERMANENT_PRO_EMAILS (your 2 accounts), OWNER_ADMIN_PASSWORD_HASH, BRIDGE_HMAC_SECRET

# Apply schema & seed Free/Pro plans, INR/USD prices, feature matrix & release stub
pnpm db:seed

# Run checks & unit tests
pnpm typecheck && pnpm test && pnpm build
```

### Generate Admin Password Hash
```bash
node -e "console.log(require('bcryptjs').hashSync('YOUR_STRONG_PASSWORD', 12))"
```

### Wire Supabase Edge Function (`pro-bridge`)
Deploy `supabase/functions/pro-bridge` and set secrets in Supabase Dashboard (`yeggjbjcoaaoqntqyjdv`):
- `NEON_BRIDGE_URL=https://<your-deployed-site>/api/bridge`
- `BRIDGE_HMAC_SECRET=<same random 32+ byte secret as website>`
- `OWNER_PERMANENT_PRO_EMAILS=<owner1@example.com,owner2@example.com>`

Also run `supabase/migrations/20261226000000_pro_entitlement_mirror.sql` on Supabase so `owner-dashboard` & the read-only mirror stay in sync.
