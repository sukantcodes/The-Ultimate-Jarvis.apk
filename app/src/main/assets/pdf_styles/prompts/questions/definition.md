# JARVIS Question-Type Structure Module — Strict Definition & Terminology Question (`definition`)

## Metadata
- **Question Type ID**: `definition`
- **Trigger Signals**: "define", "state the definition", "glossary of"
- **Forbidden Incompatible Templates**: `essay`, `research_question`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Strict Definition & Terminology Question (`definition`)

MANDATORY SECTION BLUEPRINT:
1. Exact Formal Definition (Verbatim / Curriculum-Accurate)
2. Mathematical / Symbolic Expression (if applicable)
3. SI Unit / Dimension / Scope
4. One Concrete Example

VISUAL PRESENTATION RULE:
- Compact left-accented definition callout cards with bold headwords; rapid-scan layout for multi-definition sets.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, research_question.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
