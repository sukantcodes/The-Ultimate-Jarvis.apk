# JARVIS Question-Type Structure Module — Multi-Topic Integrated Compendium (`multi_topic_document`)

## Metadata
- **Question Type ID**: `multi_topic_document`
- **Trigger Signals**: "multiple topics", "combined guide", "cover both", "complete handbook covering"
- **Forbidden Incompatible Templates**: `certificate_ceremonial`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Multi-Topic Integrated Compendium (`multi_topic_document`)

MANDATORY SECTION BLUEPRINT:
1. Unified Overview & Topic Navigation Matrix (TOC)
2. Consistent Modular Topic Sections (each following its own optimal subject sub-structure)
3. Cross-Topic Synthesis / Comparison Table
4. Unified Index / Glossary

VISUAL PRESENTATION RULE:
- Unified visual style wrapper across the whole PDF with adaptive inner modules per topic so the document looks cohesive without forcing one rigid micro-layout on every topic.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: certificate_ceremonial.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
