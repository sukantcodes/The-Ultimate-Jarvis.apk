# JARVIS Question-Type Structure Module — Physics / Chemistry / Applied Numerical Problem (`numerical_problem`)

## Metadata
- **Question Type ID**: `numerical_problem`
- **Trigger Signals**: "calculate", "find the value", "compute", "numerical", "how many grams", "velocity of"
- **Forbidden Incompatible Templates**: `essay`, `differentiate`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Physics / Chemistry / Applied Numerical Problem (`numerical_problem`)

MANDATORY SECTION BLUEPRINT:
1. Given Data (with Unit Conversions to SI)
2. To Find (Required Quantity)
3. Relevant Formula / Law
4. Step-by-Step Substitution
5. Arithmetic Calculation
6. Boxed Final Answer with Mandatory Units & Sign
7. Brief Physical Interpretation / Sanity Check
8. Supporting Schematic Diagram (where appropriate)

VISUAL PRESENTATION RULE:
- Structured left-labeled solution card (`Given` -> `To Find` -> `Formula` -> `Calculation` -> `Final Answer` highlighted box).

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, differentiate.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
