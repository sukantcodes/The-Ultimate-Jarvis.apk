---
name: gsd-fresh-context-plan
description: Break large multi-phase builds into written specs and isolated slices to prevent context drift and keep orchestration lean.
---
# Fresh-Context Phased Planning

Use this playbook for large multi-file features, migrations, or refactors where long single-thread execution causes drift, missed requirements, or regressions.

## When to Activate
- Tasks spanning more than 3 independent subsystems or 10+ files.
- Parallelizable feature slices (backend + UI + assets + tests).
- Long-running builds where early constraints risk being forgotten.

## Operating Model

### 1. Keep the Orchestrator Lean
- Do not dump raw large files or exhaustive logs into the main planning thread.
- Capture durable decisions in a concise spec: goal, strict file ownership per slice, interfaces, forbidden edits, and verification commands.

### 2. Partition Strict Non-Overlapping Ownership
- Assign every editable file to exactly one slice.
- Freeze shared contracts (data classes, JSON schemas, route names, resource keys) before slices begin editing.
- Explicitly list read-only files that no slice may modify.

### 3. Write Self-Contained Slice Briefs
Every slice handoff must include:
- Working directory, branch, and HEAD commit hash.
- Exact files owned and files forbidden.
- Concrete acceptance checklist (no vague "make it better").
- Project invariants (theme tokens, null safety, min touch target, test rules).
- Required verification output before returning.

### 4. Gate Between Phases
- Run interface/schema validation when slices finish before starting integration.
- Resolve mismatches at the contract boundary instead of silently patching another slice's files.
- Summarize each phase in compact bullet points: artifacts changed, verification status, open blockers.

## Anti-Patterns
- Two workers editing the same file concurrently.
- Passing verbal assumptions instead of exact paths, symbol names, and constraints.
- Merging a slice before checking its verification output against every acceptance item.
