# JARVIS Question-Type Structure Module — Mathematical / Physical Derivation Question (`derivation`)

## Metadata
- **Question Type ID**: `derivation`
- **Trigger Signals**: "derive", "obtain an expression", "prove that", "show that"
- **Forbidden Incompatible Templates**: `essay`, `compare_contrast`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Mathematical / Physical Derivation Question (`derivation`)

MANDATORY SECTION BLUEPRINT:
1. Statement of Result to Derive (Target Formula)
2. Assumptions & Initial Setup
3. Labelled Diagram / Coordinate System (where applicable)
4. Numbered Algebraic / Calculus Steps with Justification at Each Step
5. Boxed Final Derived Expression with Variable Definitions
6. Special / Limiting Cases

VISUAL PRESENTATION RULE:
- Aligned multi-line KaTeX equations with right-side step annotations (`[by Newton's 2nd Law]`) and a double-bordered final boxed equation.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, compare_contrast.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
