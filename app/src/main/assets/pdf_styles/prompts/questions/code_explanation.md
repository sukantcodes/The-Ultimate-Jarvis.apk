# JARVIS Question-Type Structure Module — Code Walkthrough & Explanation Question (`code_explanation`)

## Metadata
- **Question Type ID**: `code_explanation`
- **Trigger Signals**: "explain this code", "trace the output", "what does this code do", "walk through"
- **Forbidden Incompatible Templates**: `numerical_problem`, `essay`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Code Walkthrough & Explanation Question (`code_explanation`)

MANDATORY SECTION BLUEPRINT:
1. High-Level Purpose Summary
2. Annotated Code Listing with Line Numbers
3. Line-by-Line / Block-by-Block Explanation Table
4. Dry-Run Variable State Trace Table
5. Exact Output
6. Potential Bugs / Optimization Notes

VISUAL PRESENTATION RULE:
- Numbered code block paired with a crisp State-Trace table showing variable values across iterations.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: numerical_problem, essay.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
