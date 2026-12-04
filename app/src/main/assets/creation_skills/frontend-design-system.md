---
name: frontend-design-system
description: Design bespoke, responsive, high-craft websites with coherent typography, color tokens, micro-interactions, and accessible layouts.
category: FRONTEND_DESIGN
version: 1.0.0
license: Apache-2.0
attribution: Synthesized from UI/UX Pro Max (MIT), Anthropic frontend-design (Apache-2.0), Vercel web-design-guidelines (MIT), and Impeccable (Apache-2.0).
---

# Frontend Design System & Impeccable Critique

## 1. Visual Direction & Layout Discipline
- Establish a clear visual identity tailored to the domain before writing CSS: editorial serif + geometric sans, Swiss technical grid, brutalist monolith, atmospheric spatial studio, or refined SaaS instrumentation.
- Avoid generic purple/neon gradients, cloned SaaS card walls, unmotivated glassmorphism, or wall-of-text hero banners.
- Enforce clear visual hierarchy: display headline (`clamp(2.25rem, 5vw, 4.75rem)`, tight tracking `-0.03em`), scannable deck copy (`max-width: 65ch`), decisive primary CTA, and generous whitespace.
- Define coherent CSS custom properties in `:root` (`--bg`, `--surface`, `--surface-elevated`, `--border`, `--text-primary`, `--text-muted`, `--accent`, `--accent-contrast`, `--radius`, `--shadow`). Never rely on browser defaults.

## 2. Responsive & Touch Engineering
- Always include `<meta name="viewport" content="width=device-width, initial-scale=1.0">` and `overflow-x: hidden` safely without breaking sticky positioning.
- Support viewports from **320px** mobile portrait to **768px** tablet and **1440px+** desktop using CSS Grid (`minmax(min(100%, 18rem), 1fr)`), Flexbox wrapping, and fluid `clamp()`.
- Keep navigation usable on 375px screens: collapse cleanly into an accessible menu toggle or horizontal scrollable pill nav with `min-height: 44px; min-width: 44px` hit areas.
- Never place interactive buttons outside the viewport or clip long text (`overflow-wrap: anywhere` where needed).

## 3. Accessibility & Motion Hygiene
- Meet WCAG AA contrast (>= 4.5:1 body text, >= 3:1 large headings & UI controls).
- Provide semantic landmarks (`<header>`, `<nav>`, `<main>`, `<section>`, `<footer>`), keyboard `:focus-visible` outlines, descriptive `alt` text, and `aria-label` on icon-only controls.
- Respect `@media (prefers-reduced-motion: reduce)`: disable non-essential parallax/loop transforms and use instant opacity/state transitions.
- Animate GPU-friendly properties (`transform`, `opacity`) rather than triggering layout thrash (`top`, `left`, `width`, `height`) every frame.

## 4. Pre-Delivery Critique Checklist
1. Does every link target an existing local anchor or real local file?
2. Are all external fonts/icons either resilient system fallbacks or valid HTTPS URLs that don't block rendering?
3. Are mobile (375px) and tablet (768px) layouts completely free of horizontal scroll (`scrollWidth <= innerWidth`)?
4. Do all interactive controls (tabs, drawers, modals, filters, forms, theme toggles) actually execute real JS state transitions?
