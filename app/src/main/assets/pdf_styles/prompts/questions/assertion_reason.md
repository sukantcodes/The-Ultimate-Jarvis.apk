# JARVIS Question-Type Structure Module — Assertion-and-Reason Examination Questions (`assertion_reason`)

## Metadata
- **Question Type ID**: `assertion_reason`
- **Trigger Signals**: "assertion and reason", "assertion-reason", "a and r"
- **Forbidden Incompatible Templates**: `essay`, `numerical_problem`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Assertion-and-Reason Examination Questions (`assertion_reason`)

MANDATORY SECTION BLUEPRINT:
1. Standard 4-Choice Legend Box at Top (A: Both true & R explains A; B: Both true & R does not explain A; C: A true, R false; D: A false, R true)
2. Paired Assertion (A) and Reason (R) Question Cards
3. Trailing Answer Key with 1-Line Logical Justification

VISUAL PRESENTATION RULE:
- Top legend callout + crisp paired `A:` / `R:` bordered question items.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, numerical_problem.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
