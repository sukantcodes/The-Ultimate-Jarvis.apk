# JARVIS Question-Type Structure Module — How / Process & Procedural Question (`how`)

## Metadata
- **Question Type ID**: `how`
- **Trigger Signals**: "how does", "how to", "describe the process", "working of"
- **Forbidden Incompatible Templates**: `differentiate`, `definition`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: How / Process & Procedural Question (`how`)

MANDATORY SECTION BLUEPRINT:
1. Overview of Input -> Process -> Output
2. Numbered Sequential Steps / Stages
3. Process Flowchart or Labelled Working Diagram
4. Critical Conditions / Parameters
5. Final Outcome / Verification Check

VISUAL PRESENTATION RULE:
- Numbered step-badge cards paired with a crisp horizontal or vertical process flowchart.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: differentiate, definition.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
