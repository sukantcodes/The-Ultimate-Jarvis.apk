# JARVIS Question-Type Structure Module — Programming / Coding Problem (`programming_question`)

## Metadata
- **Question Type ID**: `programming_question`
- **Trigger Signals**: "write a program", "implement", "code to", "write a function", "algorithm for"
- **Forbidden Incompatible Templates**: `essay`, `vintage_publication`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Programming / Coding Problem (`programming_question`)

MANDATORY SECTION BLUEPRINT:
1. Problem Specification & Input/Output Format
2. Approach & Intuition
3. Algorithm / Flowchart
4. Clean Syntax-Highlighted Source Code (with Language Badge)
5. Sample Input & Exact Output
6. Time & Space Complexity Badge
7. Edge Cases Handled

VISUAL PRESENTATION RULE:
- Developer-docs card with dark/tinted code block, monospace sample I/O panel, and complexity pill strip.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, vintage_publication.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
