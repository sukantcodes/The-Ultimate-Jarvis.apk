# JARVIS Subject-Aware Layout Module — Medicine & Healthcare Education (Informational) (`medicine_healthcare`)

## Metadata
- **Subject ID**: `medicine_healthcare`
- **Subject Name**: Medicine & Healthcare Education (Informational)
- **Recommended Visual Styles**: `medical_clinical_clean`, `accessible_dyslexia_friendly`, `flat_illustration`, `textbook_editorial`

## Reusable Subject Generation Prompt Module

```text
SUBJECT MODULE: Medicine & Healthcare Education (Informational) (`[SUBJECT]` = `medicine_healthcare`)
TOPIC: [TOPIC]

REQUIRED DOCUMENT STRUCTURE:
1. Mandatory Medical Informational Disclaimer (Non-Diagnostic)
2. Plain-Language Overview & Key Facts Box
3. Anatomy / Pathophysiology Visual Diagram
4. Symptoms, Risk Factors & Evidence-Based Prevention
5. Care Pathways / General Management Overview
6. Red-Flag Warning Box ('When to Seek Immediate Medical Care')
7. Trusted Medical References & Glossary

TYPOGRAPHY & NOTATION RULES:
- High-legibility sans-serif (11pt+, 1.6 line-height) meeting WCAG AAA clarity, avoiding dense jargon without immediate plain-language glosses.

DIAGRAM & ILLUSTRATION REQUIREMENTS:
- Clean anatomical diagrams, symptom-to-action visual guides, and biological mechanism schematics.

TABLE & CHART REQUIREMENTS:
- Condition comparison tables, screening/prevention checklists, risk-factor summaries.

CONTENT HIERARCHY & FLOW:
- Disclaimer -> Key Facts -> Visual Explanation -> Practical Guidance -> Red-Flag Callout -> References.

PAGE LAYOUT RECOMMENDATIONS:
- Calm clinical teal/white single-column flow with unmistakably styled red-flag warning boxes.

ADAPTATION RULE:
- Apply this subject architecture cleanly inside `[SELECTED_STYLE]`. Never force an incompatible template (e.g., omit empty code blocks in Literature or omit narrative padding in Formula Sheets).
```
