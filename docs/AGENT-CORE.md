# Agent Core

Integrated from the owner's agent pack (system prompt, persona, connector
docs, guides). External skill packs and personal memory are deliberately NOT
bundled.

## What ships in the app

- `app/src/main/assets/agent/JARVIS-SYSTEM-PROMPT.md` — adapted rule-book.
  A compact version (`AgentCoreRules.CORE_RULES`) is appended to every chat
  system prompt in `ProviderChatEngine.TOOL_PROMPT`.
- `assets/agent/persona.md`, `operating-notes.md`, `memory-template.md`
  (empty — memory fills on-device, never in the repo/APK).
- `assets/agent/guides/` — integration + execution guides.
- `assets/agent/connectors/<name>/CONNECTOR.md` (+ references) — playbooks
  for connecting accounts the official way, with limits and error rules.

## Kotlin engine (`com.jarvis.assistant.agentcore`)

- `ConnectorRegistry` — lists/searches/reads the bundled connector guides.
- `ToolRegistry` — tool framework: name, description, input hint, write flag,
  approval flag, hard timeout, typed errors (InvalidInput / AuthRequired /
  RateLimited / ServerFailure / NeedsApproval). No automatic retry; writes
  must be verified before any retry.
- `ApprovalGate` — approval tools stop until the user confirms.
- `AgentMemory` — on-device notes (SharedPreferences), starts empty.
- `BuiltInTools` — working on-device tools, no backend needed: `date_time`,
  `calculator` (safe parser), `remember`, `recall`, `open_url` (approval),
  `share_text` (approval).
- `AgentCoreActivity` — Settings → search "Agent Core": Connectors / Tools /
  Guides tabs with search and detail view, themed via ThemeManager.

## Voice + background control

The existing background voice system is reused, not duplicated:
`JarvisWakeWordService` (microphone foreground service, wake phrase) →
command → `VoiceCommandRouter.tryHandle()` → Agent Core tool →
`JarvisVoiceController.speakTurnResponse()` (spoken reply) + notification.

Voice commands that work in background: time/date, calculator
("calculate 45*12"), remember/recall, connector guide lookup
("instagram connector guide"), open link and share text — the last two ask
aloud first and execute only after a spoken "haan/yes" (60-second window;
"nahi/no" cancels). Anything else falls through to the existing live
conversation flow unchanged.

## Honest limits

- Account connectors (Instagram, Gmail, Calendar, …) are playbooks plus the
  framework. They only work when the account is connected through the
  official login flow and, where required, a backend holds credentials
  server-side. Nothing here fakes a connected account.
- Background voice depends on the wake-word service being enabled, mic
  permission, and OEM battery restrictions; it needs an on-device test.
- Rate limits are hard stops: on 429 the correct behaviour is to stop and
  tell the user, never to retry harder.
