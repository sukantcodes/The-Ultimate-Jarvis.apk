# JARVIS Question-Type Structure Module — Compare-and-Contrast Question (`compare_contrast`)

## Metadata
- **Question Type ID**: `compare_contrast`
- **Trigger Signals**: "compare and contrast", "similarities and differences", "compare"
- **Forbidden Incompatible Templates**: `numerical_problem`, `derivation`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Compare-and-Contrast Question (`compare_contrast`)

MANDATORY SECTION BLUEPRINT:
1. Brief Framing Introduction
2. Key Similarities Box (2-4 Shared Traits)
3. Side-by-Side Comparison Table (Criterion | Entity A | Entity B)
4. Synthesis / When Each Applies

VISUAL PRESENTATION RULE:
- Clean structured comparison table with distinct Criterion column, balanced row heights, and a brief similarities callout above.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: numerical_problem, derivation.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
