# Operating Notes (AGENTS-style)

Durable conventions for working in this app. Add an entry whenever something
is worked out that a future session should know.

## Conventions
- Skills from external packs are NOT bundled; only the Agent Core (system
  prompt, persona, connector docs, guides, tool framework) ships in assets/agent.
- Personal memory never ships in the repo/APK. AgentMemory starts from the
  empty template in assets/agent/memory-template.md and fills on-device.
- Connector docs in assets/agent/connectors are reference playbooks. A
  connector only works when its account is connected through the official
  login flow and, where required, a backend holds the credentials.
- Writes (post/send/pay/delete) are never blindly retried. Reads may retry once.
- Rate limit (429) is a hard stop for that provider in that task.
- Every integration ships with a build verification before it is called done.
