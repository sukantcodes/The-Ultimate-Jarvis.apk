# JARVIS Question-Type Structure Module — Why / Reasoning & Justification Question (`why`)

## Metadata
- **Question Type ID**: `why`
- **Trigger Signals**: "why does", "give reason", "account for", "justify why"
- **Forbidden Incompatible Templates**: `compare_contrast`, `mcq_collection`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Why / Reasoning & Justification Question (`why`)

MANDATORY SECTION BLUEPRINT:
1. Direct 1-Sentence Core Reason (Lead Answer)
2. Underlying Scientific / Logical Principle
3. Step-by-Step Causal Chain (Cause -> Mechanism -> Observed Effect)
4. Supporting Formula / Reaction / Evidence
5. Exception or Boundary Condition (if any)

VISUAL PRESENTATION RULE:
- Prominent 'Core Reason' callout followed by a clean numbered causal chain or mini cause-effect arrow diagram.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: compare_contrast, mcq_collection.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
