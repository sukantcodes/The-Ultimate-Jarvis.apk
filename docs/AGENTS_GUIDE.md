# Jarvis agents

Built in: explore, plan, debug, security, review (all read-only) and worker (writes only the files it is given).
Up to 4 run at once. Agents cannot run programs or start other agents. They need an active custom provider.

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
