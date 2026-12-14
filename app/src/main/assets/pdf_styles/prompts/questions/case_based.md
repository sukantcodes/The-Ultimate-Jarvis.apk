# JARVIS Question-Type Structure Module — Case-Based / Passage-Based Questions (`case_based`)

## Metadata
- **Question Type ID**: `case_based`
- **Trigger Signals**: "case study question", "case-based", "passage based", "read the following passage"
- **Forbidden Incompatible Templates**: `flashcard_grid_printable`, `dense_cheat_sheet`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Case-Based / Passage-Based Questions (`case_based`)

MANDATORY SECTION BLUEPRINT:
1. Shaded Case Study / Stimulus Passage Box (with Data/Chart if any)
2. Numbered Sub-Questions (i, ii, iii, iv) with Mark Weights
3. Structured Model Answers Tied Directly to Case Evidence

VISUAL PRESENTATION RULE:
- Distinct tinted stimulus card at top clearly separated from sub-questions and model solutions below.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: flashcard_grid_printable, dense_cheat_sheet.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
