# JARVIS Question-Type Structure Module — Pure Mathematical Problem / Proof (`mathematical_problem`)

## Metadata
- **Question Type ID**: `mathematical_problem`
- **Trigger Signals**: "solve for", "evaluate", "integrate", "differentiate", "prove", "find the roots"
- **Forbidden Incompatible Templates**: `essay`, `compare_contrast`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Pure Mathematical Problem / Proof (`mathematical_problem`)

MANDATORY SECTION BLUEPRINT:
1. Problem Statement
2. Method / Identity Selected
3. Step-by-Step Symbolic Solution (Aligned Equations)
4. Domain / Extraneous-Root Verification
5. Boxed Final Answer
6. Optional Geometric Graph or Alternative Method Note

VISUAL PRESENTATION RULE:
- Clean mathematical typesetting with crisp aligned equals signs (`=`) and a boxed final answer.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, compare_contrast.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
