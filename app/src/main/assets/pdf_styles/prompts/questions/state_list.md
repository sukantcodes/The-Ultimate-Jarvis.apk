# JARVIS Question-Type Structure Module — State-and-List / Enumerative Question (`state_list`)

## Metadata
- **Question Type ID**: `state_list`
- **Trigger Signals**: "state", "list", "enumerate", "mention any", "name the"
- **Forbidden Incompatible Templates**: `essay`, `case_based`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: State-and-List / Enumerative Question (`state_list`)

MANDATORY SECTION BLUEPRINT:
1. Exact Numbered List matching requested count (e.g., 4 laws, 5 properties)
2. Bold Lead-In Label + Concise 1-Line Specification per Item
3. Optional Rapid-Scan Summary Table

VISUAL PRESENTATION RULE:
- Tight, clean numbered list with bold key terms and zero unnecessary narrative filler.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, case_based.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
