# JARVIS Question-Type Structure Module — Differentiate-Between / Distinguish Question (`differentiate`)

## Metadata
- **Question Type ID**: `differentiate`
- **Trigger Signals**: "differentiate between", "distinguish between", "differences between", "vs"
- **Forbidden Incompatible Templates**: `essay`, `numerical_problem`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Differentiate-Between / Distinguish Question (`differentiate`)

MANDATORY SECTION BLUEPRINT:
1. Direct Basis-of-Comparison Table (Basis | Item A | Item B — 1-to-1 aligned rows)
2. Key Distinguishing Example per Item
3. Optional High-Yield Exam Memory Cue

VISUAL PRESENTATION RULE:
- Zero fluff: immediate crisp 3-column table (`Basis` | `Item A` | `Item B`) where every row contrasts the exact same dimension.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, numerical_problem.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
