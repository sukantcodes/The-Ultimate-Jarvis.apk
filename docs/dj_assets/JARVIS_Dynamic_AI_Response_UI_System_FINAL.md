# JARVIS Dynamic AI Response UI System

## Complete UI Styles, Component Specifications, Implementation Prompts, and Master Integration Brief

**Purpose:** Turn the JARVIS Android chatbox into a rich, context-aware
AI interface that automatically chooses the best presentation for each
user query.

This document describes 31 foundational response styles plus 58 expanded
patterns (89 total), with selection rules, global query coverage, architecture,
visual/motion requirements, and a master integration brief for JARVIS.

> **Important:** This is a proposed component catalogue inspired by
> common rich conversational UI patterns. It is not a list of ChatGPT's
> private or internal implementation details. Build the components as
> reusable JARVIS-native UI elements and preserve the existing project
> architecture.

------------------------------------------------------------------------

# 1. Core Product Goal

JARVIS should not present every answer as one long plain-text message.
It should select a presentation that makes the answer easier to
understand and use.

Examples:

  -----------------------------------------------------------------------
  User query                          Suitable response components
  ----------------------------------- -----------------------------------
  "What is entropy?"                  Definition Card, Formula Card,
                                      Example

  "Explain the Born--Haber cycle"     Step-by-Step Cards, Equations,
                                      Diagram

  "Compare Java and Python"           Comparison Table, Pros and Cons

  "Write a C program"                 Code Block, Explanation, Sample
                                      Output

  "What is 25% of 800?"               Calculation / Worked Example

  "Explain photosynthesis"            Rich Text, Labeled Diagram,
                                      Flowchart

  "Make a study quiz"                 Interactive Quiz Cards

  "Show these sales statistics"       KPI Cards, Charts, Data Table

  "Find a place"                      Map, Location Cards, Directions
                                      when available

  "Create a PDF"                      Document / File Card
  -----------------------------------------------------------------------

The system must choose components based on intent, subject, complexity,
available data, and the user's requested format. It must not force a
card, chart, or diagram when ordinary text is clearer.

# 2. Component Catalogue and Individual Implementation Prompts

## A. Text and Information Components

### 1. Rich Text Response

**Purpose:** Present ordinary answers with clear hierarchy and readable
formatting.

**Features** - Headings and subheadings - Paragraphs and spacing - Bold,
italic, underline, and strikethrough - Ordered and unordered lists -
Nested lists and blockquotes - Inline code and hyperlinks - Selectable
text and copy action - Markdown streaming support - Dark and light theme
support

**Implementation prompt**

> Implement a reusable Rich Text Renderer for JARVIS supporting Markdown
> headings, paragraphs, bold, italic, inline code, hyperlinks, nested
> lists, blockquotes, and proper spacing. Support incremental streaming,
> selectable text, copy actions, and dark/light themes. Ensure
> consistent typography and safe link handling. Do not render arbitrary
> HTML or execute embedded scripts.

### 2. Step-by-Step Cards

**Purpose:** Break a process or explanation into ordered, digestible
steps.

**Features** - Numbered indicators - Step title and explanation -
Optional icon, image, or equation - Expand/collapse details - Progress
or completion state when relevant - Responsive vertical layout

**Implementation prompt**

> Create reusable Step-by-Step Response Cards. Each step should have a
> numbered indicator, title, explanation, and optional icon, image, or
> formula. Support expandable details, smooth restrained transitions,
> and a clear visual hierarchy. Preserve the order supplied by the
> response data.

### 3. FAQ / Q&A Cards

**Purpose:** Present multiple questions and answers in an organized,
expandable format.

**Features** - Separate question and answer regions - Expand/collapse
interaction - Optional numbering - Keyboard and accessibility support -
Smooth transitions

**Implementation prompt**

> Build an interactive FAQ component with separate question and answer
> sections, expandable and collapsible answers, accessible controls,
> optional numbered questions, and restrained animations. Support
> multiple FAQ items in one response and preserve their supplied order.

### 4. Definition Cards

**Purpose:** Explain terms and concepts clearly.

**Features** - Term or concept name - Simple definition - Detailed
explanation - Example - Related terms - Optional pronunciation or
translation

**Implementation prompt**

> Create a Definition Card containing the term, simple definition,
> detailed explanation, example, and related terms when available.
> Highlight the main terminology and support mathematical and scientific
> notation. Do not invent examples or related facts that are not
> supported by the model response.

### 5. Callout / Highlight Cards

**Purpose:** Make important supporting information easy to notice.

**Variants** - Information - Important - Warning - Tip - Success - Key
takeaway

**Features** - Appropriate icon - Subtle variant styling - Accessible
contrast - Optional title and body - Compact spacing

**Implementation prompt**

> Implement reusable callout components with Information, Important,
> Warning, Tip, Success, and Key Takeaway variants. Use appropriate
> icons, subtle backgrounds, and accessible contrast. Avoid excessive
> visual emphasis. Choose the variant from validated response data and
> do not style ordinary metadata as an alert.

### 6. Pros & Cons Cards

**Purpose:** Compare advantages and disadvantages.

**Features** - Two clearly labeled sections - Positive and negative
points - Optional icons - Responsive side-by-side layout - Stack
vertically on narrow screens

**Implementation prompt**

> Build responsive side-by-side Advantages and Disadvantages cards.
> Support icons, descriptions, bullet points, and automatic vertical
> stacking on smaller screens. Keep both sides visually balanced and do
> not imply that one option is better unless the supplied evidence
> supports that conclusion.

### 7. Comparison Tables

**Purpose:** Compare two or more items across common criteria.

**Features** - Dynamic rows and columns - Highlight meaningful
differences - Optional best-value indicator when justified - Horizontal
scrolling on narrow screens - Missing-data handling - Accessible table
headers

**Implementation prompt**

> Implement responsive comparison tables with dynamic columns,
> highlighted differences, horizontal scrolling when needed, readable
> typography, and optional best-value indicators. Never invent missing
> comparison data. Represent unavailable values explicitly and keep
> headers associated with their columns.

### 8. Timeline Cards

**Purpose:** Show events, milestones, or processes in chronological
order.

**Features** - Vertical and horizontal layouts - Date or time labels -
Event title and description - Milestone markers and connectors -
Chronological or reverse chronological ordering

**Implementation prompt**

> Create vertical and horizontal timeline components with dates, event
> titles, descriptions, milestone indicators, and connecting lines.
> Support chronological and reverse chronological ordering. Adapt the
> layout to available screen width and avoid truncating important event
> details.

## B. Education and Study Components

### 9. Formula Cards

**Purpose:** Present scientific or mathematical formulas with context.

**Features** - Prominent formula rendering - Variable definitions - SI
units - Assumptions and conditions - Worked example - Proper fractions,
roots, superscripts, and subscripts

**Implementation prompt**

> Create educational Formula Cards. Display the formula prominently,
> explain every variable, include SI units, assumptions, applicable
> conditions, and one solved example when requested or useful. Use a
> reliable mathematical typesetting renderer such as MathJax or an
> equivalent native solution. Preserve the mathematical meaning and do
> not silently alter formulas.

### 10. Equation / Reaction Cards

**Purpose:** Display mathematical equations and scientific or chemical
reactions.

**Features** - Mathematical notation - Chemical formulas - Subscripts
and superscripts - Ionic charges - Reaction arrows - States of matter -
Optional balancing and explanation

**Implementation prompt**

> Implement a scientific equation renderer supporting chemical
> equations, mathematical equations, reaction arrows, subscripts,
> superscripts, ionic charges, and states of matter. Support balanced
> reaction presentation and optional explanations below equations. Use a
> structured, validated representation rather than fragile string
> substitutions.

### 11. Flowcharts

**Purpose:** Explain a sequence, workflow, or decision process visually.

**Features** - Start and end nodes - Process nodes - Decision nodes -
Directional arrows - Branching - Responsive layout - Zoom or pan for
large diagrams

**Implementation prompt**

> Build a dynamic flowchart renderer using structured nodes and edges.
> Support process, decision, start, and end nodes, directional arrows,
> branching, and responsive layouts. Use an appropriate
> diagram-rendering library. Validate node references and prevent
> malformed or disconnected structures from crashing the chat renderer.

### 12. Mind Maps

**Purpose:** Show how a central topic connects to related concepts.

**Features** - Central topic - Child branches - Expandable nodes -
Automatic layout - Zoom and pan - Readable labels

**Implementation prompt**

> Create an interactive mind-map component with a central topic and
> connected child branches. Support expandable nodes, zoom, pan,
> automatic layout, and readable labels. Keep the diagram navigable on
> small screens and provide a text fallback for accessibility.

### 13. Flashcards

**Purpose:** Support memorization and active recall.

**Features** - Front question / term - Back answer - Flip or reveal
interaction - Next and previous controls - Optional difficulty marker -
Session progress

**Implementation prompt**

> Implement interactive study flashcards with front and back sides, a
> flip animation, reveal answer, next/previous controls, and optional
> difficulty marking. Maintain smooth touch interactions, accessible
> labels, and session progress. Do not expose the answer on the front
> before the user reveals it.

### 14. Quiz Cards

**Purpose:** Ask questions and collect answers interactively.

**Features** - Multiple-choice questions - Selectable options - Submit /
check answer - Feedback and explanation - Score tracking - Next-question
navigation

**Implementation prompt**

> Create interactive MCQ cards with multiple options, answer selection,
> validation, explanations, score tracking, and next-question controls.
> Do not reveal the correct answer before submission unless requested.
> Clearly distinguish unanswered, selected, correct, and incorrect
> states.

### 15. Worked Example Cards

**Purpose:** Show a complete solution process.

**Features** - Given data - Required quantity - Formula - Substitution -
Calculation - Units - Final answer

**Implementation prompt**

> Build a detailed worked-example renderer with Given Data, Required
> Quantity, Formula, Substitution, Calculation, and Final Answer
> sections. Support equations, units, and intermediate steps. Preserve
> significant figures and show enough working for the requested academic
> level.

### 16. Labeled Diagram Cards

**Purpose:** Explain a supplied or generated educational diagram.

**Features** - Diagram or image - Labels and callouts - Arrows and
annotations - Zoom and pan - Supporting descriptions - Label-to-source
consistency

**Implementation prompt**

> Implement an educational diagram component supporting images, labels,
> arrows, annotations, zoom, and descriptions. Labels must correspond to
> the supplied source diagram, not invented details. Support a
> plain-text explanation when the image or diagram cannot be loaded.

## C. Developer and Coding Components

### 17. Code Blocks

**Purpose:** Present source code clearly and make it easy to copy.

**Features** - Syntax highlighting - Language label - Line numbers -
Copy action - Horizontal scrolling - Expand/collapse long code -
Selectable text

**Implementation prompt**

> Implement a professional syntax-highlighted code component supporting
> Kotlin, Java, Python, JavaScript, TypeScript, C, C++, HTML, CSS, SQL,
> JSON, YAML, Bash, and other common languages. Add line numbers, copy
> button, language badge, horizontal scrolling, selectable text, and
> expandable long code. Preserve whitespace and never modify code during
> rendering.

### 18. Terminal Output Cards

**Purpose:** Distinguish commands, logs, errors, and execution results
from prose.

**Features** - Terminal-style surface - Command prompt - Standard output
and error output - Exit status - Execution duration when actually
known - Copy controls

**Implementation prompt**

> Create a terminal-style output component with command prompt, stdout,
> stderr, exit status, execution duration, and copy controls.
> Distinguish logs and errors visually. Never pretend a command was
> actually executed when it was only suggested. Show unavailable
> execution metadata as unavailable rather than fabricating it.

### 19. Code Diff Cards

**Purpose:** Explain code changes between versions.

**Features** - Unified and side-by-side views - Added and removed line
highlighting - Line numbers - File name - Syntax highlighting - Copy
functionality

**Implementation prompt**

> Build a side-by-side and unified code-diff renderer. Highlight
> additions, deletions, and unchanged lines. Support file names, line
> numbers, language syntax highlighting, and copy functionality.
> Preserve the exact diff content and make the view usable on narrow
> displays.

### 20. Architecture Diagrams

**Purpose:** Show relationships between software components.

**Features** - Client, API, server, database, authentication, and
external service nodes - Labeled directional edges - Zoom and pan -
Grouping and legends - Textual fallback

**Implementation prompt**

> Create a technical architecture diagram renderer supporting client,
> API, server, database, authentication, external service, and network
> nodes. Connect nodes with labeled directional edges and support zoom
> and pan. Validate all node and edge references and provide a textual
> description for accessibility.

## D. Data Visualization Components

### 21. Bar Charts

**Purpose:** Compare quantities across categories.

**Features** - Vertical and horizontal orientations - Multiple
datasets - Axis labels - Legends and tooltips - Responsive sizing -
Animated rendering

**Implementation prompt**

> Implement interactive bar charts supporting vertical and horizontal
> orientation, multiple datasets, labels, legends, tooltips, responsive
> sizing, and restrained animated rendering. Use actual supplied data
> only and display units clearly.

### 22. Line Charts

**Purpose:** Show change over time or across ordered values.

**Features** - Multiple series - Time or numeric axes - Legends -
Data-point tooltips - Zoom - Missing-value handling

**Implementation prompt**

> Build interactive line charts supporting multiple series, time axes,
> legends, data points, tooltips, zoom, and trend visualization. Handle
> missing values without fabricating data. Clearly distinguish measured
> values from forecasts or estimates.

### 23. Pie / Donut Charts

**Purpose:** Show proportions and distributions.

**Features** - Pie and donut layouts - Percentage labels - Legends -
Interactive segments - Center statistics - Total validation

**Implementation prompt**

> Create responsive pie and donut charts with percentage labels,
> legends, interactive segments, and center statistics. Validate totals
> and distinguish actual values from estimates. Avoid misleading
> visualizations when categories do not form a meaningful whole.

### 24. Statistics Cards

**Purpose:** Highlight important metrics and numerical summaries.

**Features** - Large numerical values - Units - Descriptions -
Percentage changes - Optional trends - Timestamps and loading states

**Implementation prompt**

> Implement premium KPI cards supporting large numerical values, units,
> descriptions, percentage changes, timestamps, optional trends, and
> loading states. Only show trend comparisons when the underlying
> comparison data is available.

### 25. Map Cards

**Purpose:** Display real-world places and geographic relationships.

**Features** - Interactive map - Location markers and labels - Routes
when route data is available - Zoom controls - Place detail previews -
Location permission handling

**Implementation prompt**

> Build an interactive map component with location markers, labels,
> routes, zoom controls, user location only when permission is granted,
> and place detail previews. Integrate a suitable map SDK. Respect
> location permissions, avoid exposing precise location unnecessarily,
> and do not invent place coordinates or route information.

## E. Media, Files, and Interactive Components

### 26. Image Gallery / Carousel

**Purpose:** Present multiple images in a browsable layout.

**Features** - Swipe gestures - Image thumbnails - Pinch-to-zoom -
Fullscreen preview - Captions - Loading and error states

**Implementation prompt**

> Create an image gallery and carousel supporting multiple images, swipe
> gestures, pinch-to-zoom, fullscreen preview, image captions, loading
> placeholders, and error handling. Optimize image loading and memory
> usage. Use supplied image references or verified URLs; do not
> fabricate image sources.

### 27. File Cards

**Purpose:** Show uploaded, generated, or attached files and their
available actions.

**Features** - Filename, type, and size - Preview - Open and download
actions - Format-specific preview - Loading and failure states

**Implementation prompt**

> Implement file attachment cards for PDF, DOCX, XLSX, PPTX, TXT, CSV,
> and other supported formats. Show filename, file type, size, preview,
> download, and open actions. Add native document preview where
> possible. Only expose actions that are actually supported and handle
> unavailable previews gracefully.

### 28. Audio / Voice Cards

**Purpose:** Present generated or attached audio with playback and
transcript controls.

**Features** - Play and pause - Waveform - Progress and duration -
Playback speed - Transcript - Audio loading and error states

**Implementation prompt**

> Build an audio response component with play/pause, waveform
> visualization, progress, duration, playback speed, and transcript.
> Connect controls to actual audio playback. Handle interruptions,
> lifecycle changes, missing media, and playback errors.

### 29. Video Cards

**Purpose:** Preview and play video content.

**Features** - Thumbnail - Playback controls - Duration - Captions -
Fullscreen mode - Optional transcript

**Implementation prompt**

> Create video preview cards with thumbnail, playback controls,
> duration, captions, fullscreen mode, and optional transcript. Support
> the available Android playback framework. Handle buffering, lifecycle
> events, and unavailable media without blocking the chat.

### 30. Interactive Checklist Cards

**Purpose:** Let users track tasks and completion state inside a
response.

**Features** - Checkboxes - Task descriptions - Completion state -
Progress percentage - Persistent state where appropriate - Completion
animation

**Implementation prompt**

> Implement interactive task checklists with checkboxes, completion
> status, progress percentage, task descriptions, persistent state where
> appropriate, and smooth completion animations. Ensure state is
> correctly associated with the message and does not reset during
> ordinary chat recomposition.

### 31. Writing / Document Cards

**Purpose:** Preview and work with generated writing artifacts.

**Features** - Document preview - Rich text formatting - Edit mode -
Copy and save - Export - Document-specific actions

**Implementation prompt**

> Build editable document preview cards for emails, essays, notes, and
> reports. Support rich text formatting, editing, copy, save, export,
> and document-specific actions. Preserve the original generated content
> and clearly distinguish editable drafts from files that have actually
> been exported.

------------------------------------------------------------------------

# 3. Intelligent Automatic Style Selection Engine

This is the central intelligence layer. The AI should decide which
components are useful for each question.

## Example selection rules

  User asks                     Suggested component combination
  ----------------------------- -----------------------------------------------
  "Define entropy"              Definition + optional Formula
  "Explain Born--Haber cycle"   Rich Text + Steps + Equations + Diagram
  "Compare Java and Python"     Comparison Table + Pros and Cons
  "Write a C program"           Code Block + Explanation + Sample Output
  "Calculate 25% of 800"        Worked Example
  "Explain photosynthesis"      Definition + Diagram + Flowchart
  "Test me on gas laws"         Interactive Quiz
  "Show sales statistics"       KPI Cards + Charts + Table
  "Find restaurants nearby"     Map + Place Cards, using real place data
  "Create a PDF"                Document Card + File Card after file creation

## Implementation prompt

> Implement an intelligent response-style selection engine for JARVIS.
> Analyze every user query and automatically select the most suitable UI
> components from the available component library. Support multiple
> components in one response when necessary.
>
> Educational explanations may combine rich text, formulas, diagrams,
> and worked examples. Coding answers may combine code blocks,
> explanations, and terminal output. Comparisons may combine tables and
> pros/cons cards.
>
> Use semantic intent classification rather than simple keyword
> matching. Consider the user's question, subject, complexity, requested
> format, language, and available data. Avoid unnecessary cards for
> simple conversational messages. Never force a chart, table, or diagram
> when plain text is better.
>
> Support English, Hindi, and Hinglish. Preserve the language requested
> by the user.
>
> The AI must return structured response data with explicit component
> types, validated properties, and ordered content blocks. The Android
> application must render those blocks using reusable native UI
> components. Implement graceful fallback to Markdown/text if a
> component fails validation or is unsupported.
>
> Separate content generation from UI rendering. The model decides what
> content and component types are appropriate; the Android renderer
> validates and displays them.

# 4. Structured Response Protocol

Use a versioned, validated schema as the contract between the AI model
and the Android renderer.

A conceptual response could look like this:

``` json
{
  "schema_version": "1.0",
  "response_id": "unique-response-id",
  "language": "en",
  "blocks": [
    {
      "id": "block-1",
      "type": "definition_card",
      "data": {
        "term": "Entropy",
        "definition": "A measure of energy dispersal or the number of accessible microscopic arrangements, depending on context."
      }
    },
    {
      "id": "block-2",
      "type": "formula_card",
      "data": {
        "formula": "ΔS = q_rev / T",
        "variables": [
          {
            "symbol": "ΔS",
            "meaning": "Entropy change",
            "unit": "J K⁻¹"
          },
          {
            "symbol": "q_rev",
            "meaning": "Reversible heat transfer",
            "unit": "J"
          },
          {
            "symbol": "T",
            "meaning": "Absolute temperature",
            "unit": "K"
          }
        ]
      }
    }
  ]
}
```

This is an illustrative schema, not a claim that the formula applies to
every entropy process. The model must explain applicable conditions.

## Schema requirements

-   `schema_version`: version of the response contract.
-   `response_id`: stable identifier for the response.
-   `language`: response language.
-   `blocks`: ordered array of content blocks.
-   Each block has a stable `id`, a known `type`, and validated `data`.
-   Optional metadata can include citations, timestamps, and supported
    actions.
-   Define strict schemas for every component type.
-   Reject unknown or malformed fields safely.
-   Never execute model-provided HTML, JavaScript, shell commands, or
    arbitrary code as part of rendering.
-   Keep actions allowlisted and validate their arguments.
-   Preserve a Markdown or plain-text fallback.

# 5. Master Prompt: Integrate the Complete System into JARVIS

The following is the main implementation brief to give the coding agent
after it has access to the repository.

## JARVIS --- Dynamic AI Response UI Engine

### Objective

Transform the existing JARVIS Android chatbox into a rich, dynamic,
context-aware response interface inspired by modern conversational AI
interfaces.

Do not build a collection of disconnected UI screens. Build a unified
Dynamic Response Rendering Engine.

### 1. Component Library

Implement reusable components for:

1.  Rich Text
2.  Step-by-Step Cards
3.  FAQ Cards
4.  Definition Cards
5.  Highlight / Callout Cards
6.  Pros and Cons
7.  Comparison Tables
8.  Timeline Cards
9.  Formula Cards
10. Chemical and Mathematical Equations
11. Flowcharts
12. Mind Maps
13. Flashcards
14. Interactive Quizzes
15. Worked Examples
16. Labeled Diagrams
17. Syntax-Highlighted Code
18. Terminal Output
19. Code Diff
20. Architecture Diagrams
21. Bar Charts
22. Line Charts
23. Pie / Donut Charts
24. Statistics Cards
25. Interactive Maps
26. Image Galleries
27. File Preview Cards
28. Audio Players
29. Video Players
30. Interactive Checklists
31. Editable Document Cards

### 2. Intelligent UI Selection

Create an AI-powered component selection system.

For every user query:

-   Understand the user's intent.
-   Identify the subject and question category.
-   Determine the most suitable presentation format.
-   Select one or multiple components.
-   Generate the response in the correct order.
-   Render the components dynamically.

Never use the same response template for every question.

Simple questions should receive clean text responses. Complex questions
should receive richer visual explanations.

### 3. Structured Response Protocol

Create a versioned JSON response schema with:

-   `response_id`
-   `schema_version`
-   `language`
-   `blocks`
-   `component_type`
-   `component_data`
-   `actions`
-   `citations`

Validate all model-generated responses before rendering.

Do not render arbitrary AI-generated HTML or executable code.

Use safe, reusable Android components.

Support Markdown fallback for invalid or unsupported response blocks.

### 4. Streaming

Support incremental response rendering.

The user should see the answer as it is generated, rather than waiting
for the entire response to finish.

Handle:

-   Incomplete structured output
-   Streaming chunks
-   Interrupted generations
-   Recovery and retry
-   Duplicate block prevention
-   Partial component states

Do not parse and display incomplete JSON as if it were a completed
response. Use a streaming-safe protocol or buffer incomplete structured
blocks until they can be validated.

### 5. Visual Design

Use JARVIS's existing black liquid-glass design language.

Implement:

-   Subtle glass surfaces
-   Premium typography
-   Consistent spacing
-   Smooth, restrained animations
-   Proper iconography
-   Rounded component surfaces
-   Clear visual hierarchy
-   Responsive layouts
-   Dark and light theme compatibility

Avoid excessive borders, unnecessary gradients, and overly colorful
cards.

Every component must look like part of the same JARVIS design system.

### 6. Interactions

Support actual functional interactions:

-   Copy text and code
-   Expand and collapse sections
-   Open images
-   Zoom diagrams
-   Play audio and video
-   Select quiz answers
-   Flip flashcards
-   Interact with charts
-   Check task lists
-   Open documents
-   Navigate maps

Never create decorative buttons that do nothing. If an action is
unavailable, do not display it as an active control.

### 7. Android Architecture

First inspect the existing repository and identify:

-   Chat message models
-   AI provider abstraction
-   Streaming implementation
-   Existing chat UI
-   Existing theme system
-   Image and file handling
-   Navigation architecture
-   Persistence and message restoration
-   Current Android UI framework and dependencies

Integrate the renderer into the existing chat architecture.

Do not replace the entire chatbox or rebuild JARVIS from scratch.

Use reusable components, shared design tokens, lifecycle-aware
rendering, and efficient image loading.

Avoid excessive recomposition, memory leaks, unnecessary GPU operations,
and blocking the main thread.

### 8. Quality Assurance

Test every component individually and in combination.

Test:

-   Long responses
-   Short responses
-   Hindi, English, and Hinglish
-   Mathematical notation
-   Chemical equations
-   Large code blocks
-   Streaming responses
-   Invalid structured output
-   Offline fallback
-   Screen rotation and different screen sizes
-   Slow devices and limited memory
-   Accessibility and selectable text
-   Restoring messages after app restart
-   Failure of images, files, and media
-   User interaction and state persistence

Ensure that existing JARVIS functionality remains intact. The response engine must work in Ask, Debug, Code, and Develop modes. Preserve all existing development animations in Debug, Code, and Develop modes, including their triggers, timing, sequencing, progress states, and visual behavior. Do not remove, replace, disable, or unintentionally modify them.

### Final requirement

Deliver a fully integrated Dynamic AI Response UI Engine, not just a
visual prototype.

All components must be reusable, functional, production-ready, and
automatically selected according to the user's question.

Inspect the current project before modifying it. Preserve existing
functionality and avoid unnecessary architectural changes.

Implement incrementally, run the relevant tests, and report exactly
which components are complete, partial, or not implemented. Do not claim
a feature is complete merely because its UI has been created.

------------------------------------------------------------------------

# 6. Recommended Architecture

A shared renderer is preferable to 31 independent response screens.

``` text
User Query
   |
   v
AI Intelligence Layer
(Intent + Subject + Complexity Detection)
   |
   v
Response Schema Generator
(Structured Output)
   |
   v
Schema Validation and Normalization
   |
   v
Dynamic Component Renderer
   |
   +--> Text Renderer
   +--> Education Renderer
   +--> Code Renderer
   +--> Chart Renderer
   +--> Media Renderer
   +--> Interactive Renderer
   |
   v
JARVIS Chat UI
```

## Architecture principles

1.  **Separate generation from rendering.** The AI selects and fills
    components; the Android app owns their visual implementation.
2.  **Use a component registry.** Map each allowed block type to a
    reusable renderer.
3.  **Validate every block.** A malformed component must not crash the
    whole message.
4.  **Preserve message identity.** Stable message and block IDs prevent
    duplicate rendering during streaming.
5.  **Support fallback.** Unknown components should degrade to readable
    text where possible.
6.  **Keep interactions real.** Buttons must perform their advertised
    actions.
7.  **Use lazy rendering.** Large diagrams, galleries, and documents
    should not unnecessarily load all resources at once.
8.  **Persist state intentionally.** Quiz progress, checklist state, and
    edited documents should have explicit persistence rules.
9.  **Protect user data.** Validate external links and file operations;
    request permissions only when needed.
10. **Keep the design consistent.** Components should share typography,
    spacing, surfaces, colors, and motion tokens.

# 7. Recommended Implementation Order

Implement the system in stages rather than attempting all 31 components
in one risky change.

  -----------------------------------------------------------------------
  Phase                   Components              Priority
  ----------------------- ----------------------- -----------------------
  1                       Rich Text, Callouts,    Foundation
                          Steps, Definitions,     
                          Comparison Tables       

  2                       Formula, Equations,     High
                          Worked Examples, Code   
                          Blocks                  

  3                       Flowcharts, Mind Maps,  High
                          Diagrams, Timelines     

  4                       Quiz, Flashcards,       High
                          Checklists, FAQ         

  5                       Charts, Statistics,     Medium
                          Maps                    

  6                       Files, Images, Audio,   Medium
                          Video, Documents        

  7                       Code Diff, Terminal,    Medium
                          Architecture Diagrams   

  8                       Automatic selection,    Essential integration
                          streaming hardening, QA 
  -----------------------------------------------------------------------

The selection engine and schema validation should be developed alongside
the component foundation, not postponed until the very end.


# 8. Availability Across All JARVIS Modes

The Dynamic AI Response UI Engine must be integrated into **all four JARVIS modes**:

- **Ask mode:** Use the response components for general questions, explanations, research, learning, and everyday assistance.
- **Debug mode:** Use suitable components for diagnostics, error explanations, logs, stack traces, code snippets, root-cause analysis, and proposed fixes.
- **Code mode:** Use code blocks, diffs, terminal output, file summaries, implementation explanations, and other relevant developer components.
- **Develop mode:** Use architecture diagrams, implementation plans, progress summaries, file and artifact cards, previews, and other components appropriate to multi-step development work.

Do not make the renderer available only in Ask mode. All four modes must use the same shared component library and rendering infrastructure, while each mode may apply its own context-aware selection rules and mode-specific tools.

## Preserve Existing Development Animations

**Critical requirement:** In Debug, Code, and Develop modes, JARVIS already has development-related animations and animated work/progress presentations. Retain these existing animations and their behavior.

- Do not remove, replace, flatten, disable, or unintentionally redesign existing development animations.
- Preserve their current triggers, timing, sequencing, state transitions, progress behavior, and visual identity.
- Integrate the new response components around the existing animations without interrupting them.
- If a new component needs to appear while a development animation is running, coordinate the layout so both can work together without overlap, flicker, duplicated progress indicators, or abrupt jumps.
- Preserve animations during streaming, tool execution, file operations, build/test activity, and multi-step development workflows wherever they currently apply.
- Do not treat an ordinary response-rendering update as permission to change development-mode animation behavior.
- Before changing related code, inspect and document the existing animation implementation and its dependencies.
- Add regression tests or a manual verification checklist confirming that the original animations still work in Debug, Code, and Develop modes.

### Additional implementation prompt

> Integrate the Dynamic AI Response UI Engine into all JARVIS modes: Ask, Debug, Code, and Develop. Do not restrict the component system to Ask mode. Use one shared, reusable component library and renderer, with mode-aware response selection and appropriate mode-specific behavior.
>
> **Preserve all existing development animations in Debug, Code, and Develop modes.** First inspect the current implementation, triggers, timing, transitions, progress states, and dependencies. Do not remove, replace, disable, flatten, or alter these animations as part of this task. Integrate the new cards and response blocks without breaking or interrupting existing animations. Prevent layout overlap, flicker, duplicated progress UI, and abrupt transitions.
>
> Treat animation preservation as a non-negotiable regression requirement. Test the existing development workflows after integration and report which animations were verified. If a change to an existing animation is genuinely required, do not make it silently; explain the reason and obtain approval first.


# 9. Expanded Global Query Coverage: Additional Response Patterns

The original 31 components form the foundation, but a worldwide assistant
must also handle research, current information, shopping, planning,
communication, multimodal input, personal productivity, and conversational
requests. Add the patterns below to the same shared renderer.

**Do not interpret this catalogue as a requirement to show a card for every
answer.** These are available presentation patterns. Choose the smallest
combination that makes the answer clearer. A plain conversational answer is
often the best UI.

## A. Everyday Conversation and General Knowledge

### 32. Direct Answer / Quick Answer
For simple factual questions, definitions, conversions, and short requests.
Show the answer first, then a short explanation only when useful. Support
one-line answers, concise paragraphs, and optional "More detail" expansion.

### 33. Conversational Reply
For greetings, follow-up questions, opinions, brainstorming, casual chat,
and context-dependent dialogue. Render naturally as chat text without
unnecessary cards, headings, or decorative UI. Preserve conversational
context and distinguish a follow-up from a new topic.

### 34. Key Takeaway / Summary Strip
For long explanations, reports, research, and multi-step answers. Present
a short, accurate takeaway with optional supporting points. Never replace
the full answer when the user requested detail.

### 35. Clarification Card
When a request is genuinely ambiguous and a wrong assumption would matter.
Ask one focused question, show only relevant choices if choices help, and
allow free-text clarification. Do not interrupt when a safe, useful answer
can be given with a clearly stated assumption.

### 36. Uncertainty / Assumption Note
For incomplete evidence, estimates, conflicting sources, or ambiguous
inputs. Separate confirmed facts, assumptions, estimates, and unknowns.
Do not express false certainty or fabricate precision.

### 37. Citation and Source Cards
For research, factual claims, current information, and sourced answers.
Show source title, publisher/domain, date when available, short relevance
summary, and an open-source action. Attach citations to the claims they
support. Distinguish primary sources from secondary coverage and identify
when sources disagree.

### 38. Search Result Cards
For web searches and discovery tasks. Support grouped results, title,
source, snippet, date, thumbnail when verified, and open action. Keep
results ranked or grouped according to the user's intent, not arbitrary
decoration. Clearly label sponsored or promotional content if a connected
source provides that status.

### 39. News / Update Cards
For current events, product updates, sports updates, and other time-
sensitive information. Include publication time/date, publisher, concise
summary, and source link. Distinguish publication date from event date
and label developing or unconfirmed information.

### 40. Explanation-Level Selector
When a user asks to learn a subject, adapt the explanation to the requested
level: beginner, school, exam-ready, university, or professional. Use
clear prose and optional progressive disclosure. Do not add a selector
unless the user asks or the level is genuinely unclear and important.

## B. Research, Reading, and Knowledge Work

### 41. Article / Webpage Summary
Show the source title, a concise summary, key points, and optional
section-by-section expansion. Preserve the author's meaning, identify
missing or inaccessible content, and cite the source.

### 42. Document Summary and Key Sections
For PDFs and long files. Show filename, page count when known, executive
summary, key sections, important tables, and page references. Let users
jump to cited pages when supported.

### 43. Research Brief
For broad research tasks. Organize objective, findings, evidence,
limitations, disagreements, and sources. Clearly separate sourced facts
from analysis and recommendations.

### 44. Fact-Check / Claim Review
Show the claim, verdict phrased with appropriate nuance, supporting
evidence, counter-evidence, and sources. Avoid simplistic true/false
labels when the evidence is mixed or context-dependent.

### 45. Source Comparison
Compare what multiple sources say about the same subject. Show areas of
agreement, disagreement, source date, evidence quality, and unresolved
questions. Do not imply consensus when sources do not support it.

### 46. Glossary / Vocabulary List
For language learning, technical topics, and study material. Show term,
meaning, pronunciation or translation when available, and an example.
Support search and compact list layouts.

### 47. Translation / Localization View
Show original and translated text clearly, with language labels and
copy actions. Preserve paragraph alignment when useful. Support
transliteration separately from translation, and identify uncertain
idioms or context-sensitive phrases. Do not silently change names,
numbers, units, or intent.

### 48. Transcript / Speaker-Labeled Transcript
For audio, meetings, interviews, and voice notes. Show timestamps and
speaker labels only when reliably available. Mark uncertain transcription
rather than inventing words or speaker identities.

### 49. Notes / Outline / Study Guide
Turn source material into structured notes, headings, key terms, revision
points, and a short recap. Keep the content traceable to the supplied
source when summarizing a file or lecture.

## C. Shopping, Services, and Decision Support

### 50. Product Cards
For physical product discovery. Include verified product name, image,
price, merchant, key specifications, availability when known, and product
page. Distinguish current retrieved data from model-generated commentary.
Never invent price, stock, ratings, or merchant details.

### 51. Product Comparison Matrix
Compare products using criteria relevant to the request: price,
specifications, compatibility, size, warranty, and verified review
signals when available. Mark missing information and explain trade-offs.
Do not declare a universal "best" without defining the user's criteria.

### 52. Service / Business Cards
For local and online services. Include verified business name, category,
address or service area, contact details, hours/status when sourced,
rating when available, and official booking/contact link. Never invent
businesses, addresses, ratings, or opening hours.

### 53. Price / Deal Breakdown
Show item price, delivery, taxes, recurring fees, total, and date/source
when the information is available. Clearly distinguish an estimate from
a confirmed checkout total. Avoid misleading savings claims.

### 54. Recommendation Shortlist
Present a small, reasoned shortlist with a distinct reason each option
matches the stated requirements. Explain meaningful trade-offs and
include source links. Do not create a long generic list when a few strong
matches are more useful.

### 55. Booking / Reservation Summary
For appointments, restaurants, events, and other reservations. Show
venue/provider, date, local time, party or attendee count, price/fees,
and booking status. Clearly distinguish availability checked from a
confirmed reservation. Never claim a booking is complete until the
booking provider confirms it.

### 56. Order / Delivery Status
When connected order data is available, show order reference in a
privacy-conscious way, status, last update, expected delivery window,
and supported actions. Never fabricate tracking events or expose
sensitive account data unnecessarily.

## D. Live Information, Travel, and Location

### 57. Weather and Forecast Card
Show location, local time context, current conditions, forecast period,
temperature and units, precipitation/wind details when available, and
source/update time. Distinguish observed conditions from forecast values.

### 58. Sports Score / Schedule Card
Show teams or participants, competition, event status, score, date/time
with timezone, and source. Distinguish live scores from scheduled or
final results. Do not imply a match is live if the feed is stale.

### 59. Currency / Unit Conversion Card
Show input value and unit, converted value and unit, conversion rate or
formula, and timestamp/source when rates are time-sensitive. Preserve
precision and state rounding.

### 60. Travel Itinerary
Show days, dates, visit order, travel time, addresses, and practical
notes. Use verified place and route information. Make travel mode and
timezone explicit. Separate confirmed bookings from suggestions.

### 61. Route / Directions Card
Show origin, destination, selected travel mode, route steps, distance,
ETA, and alternatives only when supported by route data. Make clear
whether the ETA is an estimate and when it was checked.

### 62. Place / Map Detail Card
Show a map with grounded pins, place names, addresses, and relevant
details. Obtain location permission only when necessary. Do not expose
the user's precise location in shared content unless explicitly requested.

### 63. Event / Schedule Card
For events, classes, appointments, and public schedules. Show event
name, date, local start/end time, venue or meeting link, timezone,
status, and source. Distinguish a proposed event from a calendar entry
that was actually saved.

## E. Productivity, Planning, and Communication

### 64. Task Plan / Project Board
Show tasks, dependencies, owners only when known, priority, status,
and next action. Support compact list and grouped board layouts. Never
pretend a task was completed merely because it was suggested.

### 65. Agent Activity / Work Status
For multi-step JARVIS operations. Show current stage, completed stages,
active operation, queued work, and genuine blockers. Display progress
only when measurable; do not invent percentages or fake activity.
Preserve the existing Debug, Code, and Develop animations and progress
behavior.

### 66. Approval / Confirmation Card
For actions that change data, send messages, publish content, spend
money, delete files, or affect external services. Clearly summarize
the exact action and consequences, then request explicit confirmation
when required. Never hide consequential actions behind vague buttons.

### 67. Reminder / Calendar Action Card
Show reminder title, date, time, timezone, recurrence, and destination
calendar/service. Distinguish draft from saved state. Confirm success
only after the connected service reports it.

### 68. Email / Message Draft Card
Show recipient, subject when applicable, and editable message body.
Provide copy/edit/send actions only when supported and authorized.
Make the draft status clear; never imply a message was sent when it
was only generated.

### 69. Meeting Brief / Minutes
Show meeting title, attendees only when known, agenda, decisions,
action items, owners, and due dates. Distinguish explicit decisions
from inferred summaries and unresolved items.

### 70. Poll / Preference Collection
For situations where a group or user needs to select among options.
Show neutral choices, selection state, and results only when actual
responses exist. Do not fabricate votes or consensus.

### 71. Budget / Expense Breakdown
Show categories, totals, date range, and calculation details. Label
estimated versus imported/confirmed figures. Do not expose full account
numbers or sensitive financial identifiers in the UI.

## F. Multimodal and Creative Work

### 72. Image Analysis / Visual Findings
For user-supplied images. Show the image or selected crop alongside
grounded observations, labels, and uncertainty. Separate visible
evidence from inference. Provide an accessible text description and
avoid identifying people or inferring sensitive traits.

### 73. Image Generation Result Card
Show the generated image, generation status, and supported actions
such as regenerate or edit. Do not show a success state before the
image service returns a result. Preserve the prompt or settings only
when appropriate and user-visible.

### 74. OCR / Extracted Text Card
For text found in images or scans. Show extracted text with page/region
references when available, confidence or uncertainty where supported,
and copy/edit actions. Preserve line breaks and flag unclear portions.

### 75. Spreadsheet / Data Table Preview
Show sheet names, column headers, sortable/filterable rows, data types,
and summary statistics when computed. Handle large files with
pagination or virtualization. Do not silently omit rows from a result
described as complete.

### 76. Presentation / Slide Preview
Show slide thumbnails, slide count, and a readable preview. Support
opening or exporting the actual file when available. Distinguish a
preview from an exported presentation.

### 77. Generated Artifact / Workspace Card
For files, code artifacts, reports, and other generated outputs. Show
artifact name, format, creation state, preview, and verified open/save/
export actions. Never invent a file link or claim an artifact exists
before creation succeeds.

### 78. Creative Concept / Moodboard
For brainstorming visual directions, themes, and design concepts.
Present concept name, concise rationale, palette or reference assets
when supplied, and editable next steps. Do not imply generated assets
are editable source files unless they are.

### 79. Voice Session / Live Transcription
Show listening/speaking state, transcript, playback or mute controls,
and connection status. Respect microphone permission and Android
audio lifecycle. Provide clear controls to stop listening and avoid
showing a fake active state.

### 80. Multi-Modal Input Summary
When a user submits text plus images, audio, video, or documents, show
the attached inputs and what was successfully processed. Clearly
identify inaccessible or unsupported attachments rather than acting
as if they were analyzed.

## G. Trust, Safety, and System States

### 81. Loading / Thinking State
Use a calm, informative loading state while the model or a tool is
working. Where possible, identify the current stage without exposing
private internal reasoning. Avoid fake token streams, fake progress,
or endlessly looping activity that implies work is happening when it
is not.

### 82. Tool Execution / Connection State
Show the external service or operation being used, the action status,
and a concise result. Distinguish pending, succeeded, failed, and
cancelled states. Do not expose secrets, API keys, private tool payloads,
or unnecessary implementation details.

### 83. Error / Retry Card
Show a human-readable error, what failed, whether any changes were
saved, and a real retry or recovery action when available. Preserve
user input and generated work after recoverable errors. Never show
"success" for a failed operation.

### 84. Offline / Limited Capability Notice
Explain when the device is offline or a feature is unavailable.
Show what can still be done locally and whether data will sync later.
Do not imply that a cloud action happened while offline.

### 85. Permission Request Explanation
Before requesting microphone, camera, location, file, or notification
permissions, explain why the permission is needed and what feature
depends on it. Offer a non-permission fallback when practical.
Never repeatedly pressure the user to grant access.

### 86. Safety / Boundary Response
For requests JARVIS cannot safely or appropriately fulfill, use a
clear, respectful text response with a brief explanation and safe
alternative where appropriate. Do not use celebratory styling or
decorative cards that trivialize serious situations.

### 87. Privacy / Data Control Card
When users inspect or change data handling, show what data is involved,
where it is stored or sent, retention/control options when known, and
the exact effect of an action. Do not claim deletion or privacy guarantees
that the underlying system cannot verify.

### 88. Empty / No-Result State
When a search, filter, or history view has no results, explain that
nothing matched and offer a relevant adjustment. Distinguish no results
from a failed search or unavailable connection.

### 89. Unsupported Format / Fallback State
If a component, file, or media type is unsupported, preserve the content
and show the best available text or download/open fallback. Never render
a broken placeholder as if it were a successful preview.

---

# 10. Global Intent Coverage Matrix

The intent classifier must recognize the following broad families. These
are representative examples, not a closed vocabulary; classify by meaning,
not exact keyword matching.

| Query family | Example user requests | Typical presentation |
|---|---|---|
| Greeting and conversation | "Hi", "What do you think?", follow-up questions | Conversational Reply |
| Definitions and facts | "What is entropy?", "Who invented..." | Direct Answer, Definition |
| Learning and tutoring | "Explain this chapter", "Teach me step by step" | Steps, Formula, Diagram, Examples |
| Exam preparation | "Give a 3-mark answer", "Quiz me" | Exam Answer, Flashcards, Quiz |
| Calculation | "Calculate this", "Show working" | Worked Example, Formula |
| Comparison | "Compare these options" | Comparison Matrix, Pros/Cons |
| Coding | "Write a program", "Explain this code" | Code, Explanation, Output |
| Debugging | "Why is this crashing?" | Error, Logs, Diff, Steps |
| Software development | "Build this feature" | Plan, Architecture, Work Status, Diff |
| Research | "Research this topic" | Research Brief, Sources, Summary |
| Current events | "What happened today?" | News and Source Cards |
| Search and discovery | "Find official documentation" | Search Results, Citations |
| Shopping | "Which laptop should I buy?" | Product Cards, Comparison |
| Local services | "Find a nearby clinic" | Business Cards, Map |
| Reservations | "Book a table" | Availability and Booking Summary |
| Weather | "Will it rain tomorrow?" | Weather Card |
| Sports | "Show the latest score" | Sports Score / Schedule |
| Travel | "Plan a weekend trip" | Itinerary, Map, Directions |
| Translation | "Translate this into Hindi" | Translation View |
| Writing | "Draft an email" | Editable Writing Card |
| Summarization | "Summarize this PDF" | File Summary, Key Sections |
| Audio | "Transcribe this recording" | Audio, Transcript |
| Image understanding | "Explain this picture" | Image Analysis |
| Image creation | "Create an illustration" | Image Generation Result |
| Data analysis | "Analyze this spreadsheet" | Table, Statistics, Charts |
| Presentations | "Create slides" | Slide Preview, Artifact Card |
| Planning | "Make a project plan" | Task Plan, Checklist |
| External actions | "Send this message" | Draft, Approval, Action Status |
| Personal data | "Show my connected data" | Privacy-aware Data Cards |
| Troubleshooting | "Why did this fail?" | Error, Retry, Recovery |
| Offline use | "Can I do this without internet?" | Offline Capability Notice |

For every family, include follow-up intent detection. Examples include
"make it shorter", "explain the second step", "translate that", "show
the source", "continue", "compare with the previous one", "turn this
into a PDF", and "fix only that error". Preserve the relevant message,
file, selection, and task context.

# 11. Response Composition Rules

1. **Answer-first:** Put the direct answer or immediate result before
   supporting detail unless the user explicitly requests a different
   structure.
2. **Intent over decoration:** Select components because they improve
   comprehension or action, not because the component exists.
3. **Compose, do not duplicate:** A response may contain multiple blocks,
   but each block must add distinct value. Avoid repeating the same
   answer in a paragraph, card, and summary.
4. **Progressive disclosure:** Keep the initial view concise. Put
   optional detail, methodology, examples, and advanced settings behind
   expansion when appropriate.
5. **User-requested format wins:** Respect requests such as "only answer",
   "table", "3 marks", "in Hindi", "no code", or "step by step".
6. **Language consistency:** Detect and preserve the user's requested
   language, script, and level of formality. Support multilingual text,
   mixed-language responses, right-to-left scripts, and locale-aware
   dates/numbers/units.
7. **Source integrity:** Attach citations to supported claims. Do not
   invent sources, links, images, ratings, prices, timestamps, locations,
   or tool results.
8. **Evidence labels:** Distinguish facts, estimates, forecasts,
   assumptions, suggestions, and generated content.
9. **No false actions:** A proposed action, draft, preview, pending
   operation, and confirmed completion are different states.
10. **No hidden chain-of-thought UI:** Show concise explanations,
    calculations, evidence, and verifiable steps where useful; never
    expose private internal reasoning traces.
11. **Accessibility:** Support screen readers, semantic headings,
    content descriptions, scalable text, sufficient contrast, keyboard
    navigation where relevant, touch target sizing, and reduced motion.
12. **Privacy by default:** Minimize sensitive information in previews,
    logs, screenshots, notifications, and shared/exported content.
13. **Graceful degradation:** If rich rendering fails, preserve the
    complete answer as readable text. If media fails, preserve captions,
    descriptions, and available links.
14. **No forced interactivity:** A control must have a real action and a
    clear state. Do not add fake buttons, fake sliders, or inert menus.
15. **Small-screen-first:** Optimize for Android phones first, then
    tablets and larger screens. Avoid horizontal overflow and overlapping
    controls.
16. **Performance-aware:** Lazy-load expensive media and diagrams,
    virtualize long lists, cache safely, cancel obsolete work, and avoid
    blocking the main thread.
17. **State continuity:** Preserve message identity, scroll position,
    user edits, selected options, and task state through recomposition,
    streaming, navigation, and restoration where appropriate.
18. **Honest failure handling:** Explain what failed and what remains
    available. Never convert a timeout or partial result into success.

# 12. Visual Design System and Motion Specification

All components must feel like one premium JARVIS product rather than
unrelated third-party widgets.

## Visual system
- Reuse the existing JARVIS black liquid-glass visual language and
  existing design tokens before introducing new ones.
- Define consistent typography roles, spacing scale, corner radii,
  elevation, borders, icon sizes, and semantic colors.
- Use restrained accent colors to communicate meaning; do not make
  every card glow or use a different gradient.
- Establish clear visual hierarchy between user messages, assistant
  responses, citations, tool activity, and interactive content.
- Use consistent card padding and alignment; prevent nested cards from
  creating excessive visual clutter.
- Provide dark and light theme behavior if both themes exist in the app.
- Support dynamic font scaling and device display cutouts/insets.
- Ensure contrast remains readable over glass/translucent surfaces.

## Motion system
- Create shared motion tokens for duration, easing, distance, and
  spring behavior. Motion should be smooth and purposeful, not abrupt
  or excessively fast.
- Animate entry, expansion, collapse, selection, chart reveal, and
  completion only when motion clarifies state.
- Respect Android reduced-motion/accessibility settings where possible.
- Avoid animating large expensive surfaces continuously.
- Prevent layout shifts when streaming content grows.
- Keep animations coordinated when several response blocks appear.
- **Preserve all existing Debug, Code, and Develop animations exactly
  as required in Section 8.** New response animations must not replace
  or interfere with existing development progress animations.

## Layout and interaction quality
- No overlapping buttons, clipped text, inaccessible controls, or
  accidental tap targets.
- Keep primary actions visually distinct from secondary actions.
- Use bottom sheets or dedicated full-screen views for complex detail,
  not cramped nested cards.
- Keep charts, tables, code, and long documents navigable on narrow
  screens.
- Test portrait, landscape, tablet, split-screen, and large font sizes.

# 13. Technical Architecture Additions

Extend the existing architecture without replacing working project
systems.

## Recommended layers
1. **Intent and context layer:** classify request, mode, language,
   requested format, and relevant conversation context.
2. **Capability registry:** record which renderers, tools, media types,
   and actions are actually supported by this app build.
3. **Response composer:** order and combine content blocks.
4. **Versioned schema:** validate typed block data and supported actions.
5. **Renderer registry:** map each component type to a reusable Android
   renderer.
6. **Action dispatcher:** route allowlisted actions through existing
   app/plugin/service abstractions.
7. **State store:** preserve streaming, interaction, and restoration
   state by stable IDs.
8. **Fallback renderer:** render unknown or invalid content safely as
   text/Markdown.

## Required schema metadata
In addition to the original fields, consider:
- `mode`: Ask, Debug, Code, or Develop.
- `created_at`: timestamp when genuinely available.
- `status`: streaming, complete, partial, failed, or cancelled.
- `source_refs`: references to verified sources.
- `capabilities_required`: required renderer or action capabilities.
- `accessibility`: labels and descriptions where needed.
- `actions`: typed, allowlisted action descriptors.
- `state_key`: stable key for persisted interactive state.

Do not make every field mandatory. Define per-component schemas and
version migrations. Unknown optional fields should not crash older
clients; unsupported required capabilities must fall back safely.

## Streaming contract
- Prefer a transport that emits typed events or complete validated
  blocks, rather than trying to parse arbitrary partial JSON fragments.
- Support events such as response-start, text-delta, block-start,
  block-update, block-complete, tool-status, response-complete,
  response-error, and response-cancelled.
- Keep block IDs stable across updates.
- Do not duplicate blocks when reconnecting or retrying.
- Keep partial text visible while a rich block is still incomplete.
- Cancel stale generations when the user starts a new request, while
  preserving any completed content.
- Keep tool status truthful and distinguish model generation from
  external tool execution.

## Capability negotiation
Before asking the model for a component, tell it which component types
and actions the installed app version actually supports. The model must
not emit unsupported interactive controls. If a renderer is unavailable,
use a supported fallback and record the capability gap for diagnostics.

## Security and action boundaries
- Treat model output, imported files, web pages, and tool responses as
  untrusted data.
- Never execute arbitrary HTML, JavaScript, shell commands, or code
  merely because it appears in a response block.
- Validate URLs and use safe Android intents/browser handling.
- Require explicit user confirmation for consequential external actions.
- Keep API keys, access tokens, private prompts, and internal tool
  payloads out of rendered content and logs.
- Enforce authorization in the service/backend, not only by hiding UI.
- Validate file paths and content types; do not trust model-supplied
  file paths.
- Avoid leaking private content in notifications, analytics, or crash
  reports.

# 14. Expanded Master Prompt for the Coding Agent

Use this as an addendum to the master integration prompt in Section 5.
The coding agent must read the entire specification, inspect the actual
repository, and implement against the existing architecture.

> **Mission:** Upgrade the JARVIS chatbox into a comprehensive,
> beautiful, intelligent, multimodal response workspace. Support the
> broad range of everyday, educational, research, coding, debugging,
> development, shopping, local discovery, travel, productivity, writing,
> file, image, audio, video, and data-analysis requests listed in this
> specification.
>
> Do not assume the catalogue is closed. Build an extensible component
> registry and typed schema so new response types can be added without
> rewriting the chatbox. Use semantic intent classification and
> conversation context, not keyword-only templates.
>
> **First inspect the repository.** Identify the current UI framework,
> message models, provider abstraction, streaming path, modes, design
> tokens, navigation, media/file pipeline, persistence, and all existing
> animations. Produce a concise implementation plan and identify
> conflicts before changing code. Do not replace working architecture
> or remove existing features.
>
> Build the response engine as reusable native Android components with
> a consistent JARVIS visual and motion system. It must work in Ask,
> Debug, Code, and Develop. Use mode-aware selection while sharing the
> renderer and component registry.
>
> Cover all component patterns in this document, including the original
> 31 and expanded patterns 32–89. Prioritize components by actual
> capability and usage, but do not silently omit categories. Maintain a
> capability registry so the model only requests components the app can
> render. Provide graceful text/Markdown fallbacks.
>
> Responses must be answer-first, readable, accessible, multilingual,
> responsive, and appropriate to the user's requested format. Do not
> force cards into simple conversation. Combine blocks only when each
> contributes value. Use progressive disclosure for long content.
>
> All source citations, prices, ratings, locations, live scores,
> schedules, route ETAs, weather, booking states, and tool results must
> come from verified available data. Clearly label estimates, forecasts,
> assumptions, generated content, and unavailable information. Never
> fabricate a source, link, file, completed action, or progress percentage.
>
> Implement safe structured streaming, stable IDs, schema validation,
> action allowlists, cancellation, retries, persistence, and error
> recovery. Do not render arbitrary HTML or execute model-generated
> scripts or commands. Require confirmation for consequential actions.
>
> **Non-negotiable animation constraint:** Preserve existing development
> animations in Debug, Code, and Develop. Do not remove, replace, flatten,
> disable, retime, or unintentionally redesign their triggers, timing,
> sequencing, state transitions, progress behavior, or visual identity.
> Integrate the new renderer around them. Test the existing workflows
> and report the exact animations verified.
>
> Make the chatbox visually polished: consistent typography, spacing,
> glass surfaces, restrained color, smooth transitions, no overlapping
> controls, no clipped content, and excellent phone/tablet layouts.
> Optimize for real Android devices, including lower-memory devices.
>
> Implement in safe phases. Run builds and tests after each phase.
> Deliver a component support matrix with each type marked implemented,
> partial, unsupported, or deferred, and explain why. Do not claim
> production readiness based only on a visual mockup.

# 15. Final Expanded Acceptance Checklist

- [ ] Original 31 component patterns are accounted for.
- [ ] Expanded patterns 32–89 are accounted for in the registry/backlog.
- [ ] Everyday conversation remains natural and uncluttered.
- [ ] Direct answers appear before unnecessary supporting detail.
- [ ] Research claims have relevant, claim-level citations.
- [ ] Search, news, and source cards show trustworthy provenance.
- [ ] Product, service, price, and booking details are verified.
- [ ] Weather, sports, currency, and travel data show freshness/timezone.
- [ ] Translation preserves meaning, numbers, and requested language.
- [ ] Summaries retain source/page references where available.
- [ ] Image, audio, video, OCR, spreadsheet, and slide workflows have
  honest processing and failure states.
- [ ] Task plans, agent status, approvals, and external actions reflect
  real state only.
- [ ] Loading, offline, permission, error, empty, and fallback states
  are designed and tested.
- [ ] The renderer is available in Ask, Debug, Code, and Develop.
- [ ] Existing Debug, Code, and Develop animations are preserved and
  regression-tested.
- [ ] Components share one coherent JARVIS visual and motion system.
- [ ] No overlapping controls, fake buttons, fake progress, or broken
  layouts on supported screen sizes.
- [ ] Accessibility, localization, privacy, and reduced-motion behavior
  are covered.
- [ ] Unsupported block types degrade gracefully to readable content.
- [ ] Streaming, cancellation, retries, and message restoration work.
- [ ] Security tests cover untrusted content, URLs, files, and actions.
- [ ] A truthful implementation matrix identifies complete, partial,
  unsupported, and deferred capabilities.

**Final product standard:** JARVIS should feel like a polished,
adaptive AI workspace. It should respond naturally to a simple greeting,
teach with structured visual explanations, present research with sources,
help with code using developer tools, analyze supported media, organize
work, and perform connected actions with truthful status and appropriate
confirmation. The interface should adapt to the user's intent—not force
every user into the same card layout.

------------------------------------------------------------------------

# 16. Final Scope Lock and Maximum-Quality Execution Directive

This section is authoritative and must be read together with the complete
specification above. If any earlier wording appears to permit a broader
change, this section narrows the assignment to the chatbox only.

## 16.1 Exclusive scope: JARVIS chatbox only

The entire assignment is limited to the JARVIS chatbox and the response
presentation experience inside it. The goal is to upgrade how chat messages,
answers, tool results, and supported artifacts are composed, streamed,
rendered, and interacted with.

The new Dynamic AI Response UI Engine must be integrated into these four
existing chatbox modes:

- Ask
- Debug
- Code
- Develop

This does not authorize redesigning or rebuilding the rest of those modes,
their separate screens, or unrelated parts of the application. Each mode
should retain its existing purpose, workflows, controls, and behavior while
using the shared response renderer wherever appropriate.

Do not redesign, rewrite, replace, or make unrelated changes to:

- JARVIS home screen, navigation, drawer, or global app shell.
- Settings, account management, authentication, subscriptions, or owner
  dashboard.
- Voice assistant, wake-word detection, speech engine, or call features.
- Camera, device automation, Bluetooth, Wi-Fi, or smart-home features.
- OTA/update system, release workflows, signing, or build distribution.
- Existing backend services, database schemas, API providers, or cloud
  functions unless a narrowly scoped integration is demonstrably required
  for a chatbox response capability and is approved before modification.
- Any other application feature not required by this chatbox specification.

Do not use this task as an opportunity for broad refactoring. Do not rename,
move, delete, or replace unrelated modules. Avoid changing public interfaces
or persisted data formats unless strictly necessary and backward compatible.

## 16.2 Preserve existing mode behavior and animations

Existing Debug, Code, and Develop behavior is protected. In particular,
preserve all existing development animations, including their visual
identity, triggers, timing, sequencing, state transitions, progress
behavior, and completion/error states.

Do not remove, replace, flatten, disable, retime, or unintentionally redesign
these animations. Do not substitute generic loading indicators for existing
mode-specific animation sequences. Integrate the new response renderer
around existing behavior, not in place of it.

Before editing, identify the relevant animation implementations and record
their current behavior. After integration, run regression checks and report
which existing animations and workflows were verified. If a required change
could affect a protected animation or workflow, stop and explain the risk
rather than silently changing it.

## 16.3 Maximum-quality engineering standard

The objective is the strongest production-quality result achievable within
the existing repository, not the fastest implementation and not a superficial
visual demo. Use the strongest available reasoning and coding capability,
including the configured high-effort mode, but do not equate longer reasoning
or higher token consumption with better engineering.

The coding agent must:

1. Inspect the repository and trace the existing chatbox architecture before
   editing. Identify message models, state ownership, streaming, rendering,
   mode boundaries, theme tokens, navigation boundaries, and relevant tests.
2. Produce a concise implementation plan tied to actual repository files and
   existing abstractions. Do not invent modules or assume architecture that
   has not been inspected.
3. Establish a baseline: run relevant existing tests/build checks and record
   pre-existing failures separately from regressions introduced by this work.
4. Design a cohesive, reusable response-rendering system rather than
   implementing 89 unrelated screens or hard-coded one-off layouts.
5. Implement the 89 specified response patterns through a maintainable
   registry, shared primitives, composition rules, and appropriate fallbacks.
6. Make all displayed controls truthful and functional. Do not create fake
   buttons, fabricated progress, invented source details, or placeholder
   capabilities presented as complete features.
7. Support streaming, partial responses, cancellation, retries, restoration,
   long content, and mixed response compositions where the existing app
   architecture supports them.
8. Meet the visual and motion specification consistently, with careful
   typography, spacing, hierarchy, restrained effects, readable contrast,
   smooth but non-distracting transitions, and no overlapping controls.
9. Optimize for real supported Android devices, including constrained
   memory/performance conditions. Avoid unnecessary recomposition, expensive
   effects, unbounded image loading, and excessive view retention.
10. Cover accessibility, localization, text scaling, touch targets, reduced
    motion, privacy, and safe handling of untrusted model/tool content.
11. Test components individually and in realistic combinations across Ask,
    Debug, Code, and Develop. Include narrow-phone and larger-screen layouts
    where supported by the project.
12. Fix defects found during testing, rerun affected tests, and inspect the
    final UI rather than stopping when the project merely compiles.
13. Keep changes focused and review the final diff for unrelated edits,
    accidental deletions, duplicated implementations, and regressions.
14. Provide an honest completion report with changed files, implemented
    patterns, partial/unsupported items, tests run and their results, known
    limitations, and confirmation of protected behavior checked.

## 16.4 Implementation quality gates

Do not declare the task complete until the following gates have been
addressed:

- **Scope gate:** Changes are limited to the chatbox and strictly necessary
  chatbox integrations. Unrelated application features remain untouched.
- **Architecture gate:** The renderer fits the repository's real architecture
  and does not create a parallel, fragile rendering stack.
- **Coverage gate:** Every one of the 89 patterns is classified as
  implemented, partial, unsupported, or deferred, with reasons. No pattern
  is silently omitted.
- **Visual gate:** The result is cohesive, polished, responsive, readable,
  and free of clipping or overlapping controls in tested layouts.
- **Behavior gate:** Interactions, streaming, cancellation, retry, and
  fallback behavior work as claimed.
- **Regression gate:** Existing Ask, Debug, Code, and Develop workflows remain
  intact; protected development animations are preserved and checked.
- **Performance gate:** Rendering and media handling are measured or tested
  sufficiently to identify obvious jank, leaks, and unbounded work.
- **Security gate:** Untrusted content is rendered safely; model output is
  never treated as executable UI code or commands without an explicitly
  authorized, validated action path and appropriate confirmation.
- **Verification gate:** Relevant tests and builds pass, or failures are
  clearly identified as pre-existing/environmental with evidence.
- **Reporting gate:** The final report distinguishes verified completion
  from assumptions, partial implementations, and future work.

## 16.5 Required execution discipline

Work in controlled phases. First inspect and plan; then implement the shared
renderer and design primitives; then add pattern coverage; then integrate
into the four chatbox modes; then validate streaming, animations, layouts,
performance, and regression behavior. Run relevant checks after each
meaningful phase.

Do not stop after producing a plan, a mockup, a screenshot, or a compiling
build. Continue through implementation and verification. Do not repeatedly
rewrite whole files when a focused patch is safer. Preserve user changes and
avoid destructive repository operations. Do not commit, push, publish, or
modify protected branches unless explicitly instructed.

If a requirement cannot be implemented because the current codebase lacks
an API, data source, permission, or capability, explain the dependency and
implement only the truthful supported behavior. Do not expand the scope to
unrelated app systems to make the demo appear complete.

**Final acceptance standard:** Deliver the best cohesive, reliable,
production-quality Dynamic AI Response experience that can be built inside
the existing JARVIS chatbox, across Ask, Debug, Code, and Develop, while
preserving the rest of JARVIS and all protected existing development
animations and workflows.
