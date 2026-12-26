---
name: gravitas-evidence-workflow
description: Enforce read-first grounding, strict scope control, and fresh post-change verification evidence before claiming any task is done.
---
# Evidence-First Engineering Workflow

Use this playbook on every coding, refactoring, debugging, or configuration task where accuracy and honesty matter more than speed.

## Core Rules

1. **Ground before changing anything.** Read target files, their callers, and relevant tests before proposing edits. Never assume signatures, paths, or behavior.
2. **Stay inside declared scope.** Touch only files required for the request. Leave unrelated formatting, comments, and adjacent modules alone.
3. **Never exact-retry a failure.** When a command or approach fails, diagnose the cause and change something material before trying again.
4. **Require fresh post-change evidence.** Do not claim a fix works from memory, stale runs, or self-review alone. Run an actual check after the last edit.
5. **State plainly what could not be verified.** If CI, devices, or external APIs were unavailable, downgrade confidence and list the unverified gap.

## Workflow Steps

### 1. Define the Contract
- State the exact acceptance criteria from the request.
- List the files you are allowed to edit and any off-limits boundaries.
- Identify the strongest local validator available (unit tests, linter, parser, schema check, or static invariant script).

### 2. Inspect Before Mutating
- Read full context around every symbol you plan to modify.
- Search for all callers and tests referencing changed APIs so backward compatibility is preserved.
- Record pre-existing failures separately so you do not misattribute them to your change.

### 3. Apply Minimal Targeted Edits
- Implement one coherent change per step.
- Preserve existing comments and docstrings unrelated to your edit.
- Avoid speculative abstractions, fallback hacks, or silent catch-all swallowing.

### 4. Verify Bottom-Up (Strongest Available First)
1. Deterministic CI / acceptance validator
2. Runtime or integration execution
3. Unit and UI tests
4. Compiler or type check
5. Schema, XML, JSON, or static invariant scripts
6. Structural diff review

### 5. Report Clearly
Include three concise sections:
- **Changed:** exact files modified and behavior delta.
- **Evidence:** command output observed after the final edit (`PASS` or `FAIL` with reason).
- **Unverified:** anything that still requires CI, a physical device, or live credentials.

## Red Flags to Catch
- Saying "should work now" without running a check after editing.
- Modifying shared config or manifest files when not strictly necessary.
- Treating a clean diff as proof that edge cases pass.
