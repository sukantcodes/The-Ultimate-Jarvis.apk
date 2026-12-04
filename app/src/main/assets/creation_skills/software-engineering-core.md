---
name: software-engineering-core
description: Engineer clean, modular, null-safe, tested software across web, mobile, and CLI projects with strict verification and zero placeholders.
category: SOFTWARE_ENGINEERING
version: 1.0.0
license: MIT
attribution: JARVIS Core Creation Engineering Standard.
---

# Production Software Engineering & QA

## 1. Implementation Discipline
- Inspect existing files and dependencies before modifying code (`list_files`, `read_file`, `search_files`).
- Write complete, typed, compiling, runnable modules—never leave `TODO`, `FIXME`, stub methods, ellipsis placeholders (`... // rest of code`), or invented APIs.
- Validate inputs and handle IO/network/permission/parse failures cleanly with actionable error messages and zero silent catches.
- Never hardcode secrets, credentials, or tokens in generated artifacts; use env variables or app configuration prompts.

## 2. Project & Multi-File Organization
- Use multi-file modular directories via `project_create`, `write_file`, and `edit_file` when creating web apps, 3D showcases, or software systems—never cram complex 3D shaders, scenes, styles, and state logic into an unmaintainable blob unless a standalone single HTML file is explicitly needed or requested.
- Verify created projects with `project_check`, `project_validate_browser`, or terminal test/build execution before delivering preview links.
- Never present an unbuilt JSX/TSX/TypeScript Vite source tree as a live browser preview until built or verified runnable in-browser.
