# Jarvis agents

Built in: explore, plan, debug, security, review (all read-only) and worker (writes only the files it is given).
Up to 4 run at once. Agents cannot run programs. A first-level read-only agent may call read-only helpers, which can go no deeper. They need an active custom provider.

## Your own agents
Save a file in `.jarvis/agents/` inside the Jarvis workspace, for example `hinglish-writer.md`:

```markdown
---
name: hinglish-writer
description: Writes and polishes Hinglish captions and messages
tools: read_file, search_files
maxTurns: 10
---
You write natural Hinglish. Keep it short and friendly.
```

`tools` is optional (default: read-only). `model` is optional and must be a model on your active provider.
Add `memory: true` to let an agent keep notes between runs.

## Background, follow-ups and Stop
Say "in the background" and Jarvis keeps chatting while the agent works. Ask for its status later, or send it a follow-up.
Watch and stop agents from Workspace & Tools → Open agents. Android may end background work if it closes the app.

## Hooks
`.jarvis/hooks.json` blocks matching tool calls:

```json
{"block":[{"tool":"write_file","contains":".env","reason":"Secrets stay untouched"}]}
```
A broken file blocks nothing.

## Agent team
Say "use the agent team to build a car racing game". Four planners talk, specialists build in parallel, four reviewers
check, a fixer repairs and three judges score. A live board above the chat box shows each agent. It uses many model calls.
