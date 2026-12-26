---
name: mobile-touch-accessibility
description: Audit and design Android/mobile UIs for 48dp touch targets, TalkBack labels, dynamic theme contrast, font scaling, and 320dp+ layout.
---
# Mobile Touch and Accessibility Checklist

Use this playbook whenever creating or reviewing mobile screens, dialogs, bottom sheets, chips, or custom controls.

## Touch Targets & Ergonomics
- Enforce minimum interactive size of `48dp x 48dp` (never below `44dp`) even when the visual icon is `20dp-24dp`.
- Keep generous spacing (`8dp+`) between adjacent buttons, switches, and destructive actions so taps never misfire.
- Place primary frequent actions within thumb reach and destructive confirmations cleanly separated with explicit Cancel/Confirm labels.

## Visual Contrast & Dynamic Themes
- Never hardcode static hex colors (`#FFFFFF`, `#000000`, `@color/...`) when the app supports dynamic light/dark/custom themes.
- Resolve text, surface, border, and semantic colors from active theme attributes or centralized theme tokens.
- Verify body text contrast >= 4.5:1 and large text/icon contrast >= 3:1 against the actual composited background (especially translucent cards and tinted badges).
- Never convey status with color alone: pair status dots with clear text labels (`Live`, `Paused`, `Error`, `Needs login`).

## Screen Readers & Typography
- Provide meaningful `contentDescription` on icon-only buttons, status indicators, and toggles; mark purely decorative logos/dividers as `IMPORTANT_FOR_ACCESSIBILITY_NO`.
- Use `sp` for text sizes and allow lines to wrap cleanly up to 200% system font scale without overlapping or clipping.
- Use consistent typographic hierarchy (display/title, body, muted caption, monospace for IDs/URLs/metrics).

## Responsive Widths (`320dp` to `600dp+`)
- Wrap filter chips in a `HorizontalScrollView` or wrapping flow layout so narrow phones never truncate chips.
- Allow cards to give text `layout_weight = 1f` with `ellipsize = END` and wrap trailing actions gracefully on compact screens.
- Support landscape and keyboard-open states by placing forms inside scrollable containers with `fitsSystemWindows = true` or proper IME insets.
