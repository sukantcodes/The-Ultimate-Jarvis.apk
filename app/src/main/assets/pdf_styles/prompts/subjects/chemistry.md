# JARVIS Subject-Aware Layout Module — Chemistry (Physical, Organic & Inorganic) (`chemistry`)

## Metadata
- **Subject ID**: `chemistry`
- **Subject Name**: Chemistry (Physical, Organic & Inorganic)
- **Recommended Visual Styles**: `textbook_editorial`, `jarvis_hud_study`, `academic_formal`, `dense_cheat_sheet`

## Reusable Subject Generation Prompt Module

```text
SUBJECT MODULE: Chemistry (Physical, Organic & Inorganic) (`[SUBJECT]` = `chemistry`)
TOPIC: [TOPIC]

REQUIRED DOCUMENT STRUCTURE:
1. Concept / Law Statement & Scope
2. Balanced Chemical Equations & Reaction Conditions (catalysts, temperature, pressure)
3. Reaction Mechanism / Electron-Push Steps (for Organic)
4. Molecular Structure / Orbital / Energy Profile Diagrams
5. Formula & Constants Callout Box (R, ΔH, ΔG, K_p, K_c)
6. Worked Numerical Examples with SI Units
7. Exceptions, Trends & Common Exam Traps
8. Practice & Board-Aligned Questions

TYPOGRAPHY & NOTATION RULES:
- Clean sans-serif body with KaTeX/mhchem chemical notation (`\ce{2H2 + O2 -> 2H2O}`), distinct subscripts/superscripts, and monospace state symbols (s, l, g, aq).

DIAGRAM & ILLUSTRATION REQUIREMENTS:
- 2D skeletal molecular structures, Lewis dot structures, hybridization/MO diagrams, enthalpy/activation-energy reaction coordinate graphs, and lab apparatus schematics.

TABLE & CHART REQUIREMENTS:
- Periodic trends tables, thermodynamic standard values (ΔH°, ΔS°, ΔG°), functional group summary tables, and reagent-to-product comparison matrices.

CONTENT HIERARCHY & FLOW:
- Chapter -> Core Concept -> Balanced Reaction / Formula -> Mechanism / Reasoning -> Worked Example -> Exceptions.

PAGE LAYOUT RECOMMENDATIONS:
- Single-column main flow with highlighted amber Formula Boxes, mint Worked Example cards, and crisp centered reaction blocks.

ADAPTATION RULE:
- Apply this subject architecture cleanly inside `[SELECTED_STYLE]`. Never force an incompatible template (e.g., omit empty code blocks in Literature or omit narrative padding in Formula Sheets).
```
