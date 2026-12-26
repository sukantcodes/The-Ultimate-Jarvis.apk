---
name: scheduled-automation-design
description: Design reliable recurring or one-shot automations with idempotency, backoff retries, quiet hours, and explicit approval gates.
---
# Scheduled Automation Design

Use this playbook when designing cron jobs, reminders, webhooks, or recurring agent workflows that run unattended.

## Choosing the Trigger Type
- **One-off timer:** single action at an explicit timezone-aware timestamp.
- **Recurring cron:** periodic check or digest; keep consecutive runs spaced conservatively to avoid quota waste and rate limits.
- **Webhook/event-driven:** external push triggers; verify HMAC signatures and timestamps before executing.

## Reliability Checklist
1. **Self-contained prompt/payload:** unattended runs start without conversational context. Include every target ID, threshold, output format, and fallback rule.
2. **Idempotency key:** include a deterministic key (date + job ID + item ID) so retries never duplicate emails, tickets, payments, or database writes.
3. **Overlap protection:** skip or queue a run if the previous execution is still active.
4. **Bounded retries:** use exponential backoff with jitter for transient 429/5xx errors; fail loudly after a small retry budget instead of looping forever.
5. **Diff-only notifications:** emit alerts only when state actually changes or a threshold is crossed, preventing notification fatigue.

## Safety & Governance
- Respect quiet hours for non-urgent notifications.
- Never auto-execute irreversible financial, deletion, or external send actions without an explicit prior policy or human confirmation gate.
- Log concise run summaries (timestamp, duration, outcome, items processed) without secrets or full raw payloads.
- Provide a one-tap pause/resume toggle and a clean delete option so the user always retains control.

## Verification Steps
- Test the handler once manually with realistic dry-run data.
- Confirm timezone conversion (especially DST boundaries).
- Verify failure path produces an actionable error message naming which step failed.
