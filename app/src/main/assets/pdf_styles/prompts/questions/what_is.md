# JARVIS Question-Type Structure Module — What-Is Conceptual Question (`what_is`)

## Metadata
- **Question Type ID**: `what_is`
- **Trigger Signals**: "what is", "what are", "define and explain"
- **Forbidden Incompatible Templates**: `numerical_problem`, `derivation`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: What-Is Conceptual Question (`what_is`)

MANDATORY SECTION BLUEPRINT:
1. Concise 1-2 Sentence Core Definition Box
2. Plain-Language Intuitive Explanation
3. Key Characteristics / Components (3-5 Bullets)
4. Real-World Example / Analogy
5. Optional Quick Visual / Diagram

VISUAL PRESENTATION RULE:
- Highlighted definition card at top, crisp bulleted traits below, subtle tinted real-world example strip.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: numerical_problem, derivation.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
