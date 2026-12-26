---
name: android-adb-ui-testing
description: Run repeatable Android UI journey checks with ADB, uiautomator dumps, bounded polling, screenshots, and redacted JSON reports.
---
# Android ADB UI Journey Testing

Use this playbook to verify Android app flows end-to-end on an emulator or test device using ADB and `uiautomator`.

## Preparation
1. Confirm target device serial (`adb devices -l`) and explicitly pass `-s <serial>` when multiple devices exist.
2. Confirm app package and launcher activity before starting.
3. Capture starting state (current foreground activity, screen size, orientation, system font/animation scale).

## Deterministic Step Execution
For each journey step:
1. Capture UI hierarchy via `adb shell uiautomator dump /sdcard/ui.xml` and pull/read it.
2. Locate targets by `resource-id`, `content-desc`, or exact `text` (avoid fragile hardcoded pixel coordinates whenever XML bounds exist).
3. Compute the center `(x, y)` from element `bounds="[x1,y1][x2,y2]"` and run `adb shell input tap x y`.
4. Use bounded polling (for example, up to 10 attempts with short sleeps) waiting for the expected next screen element instead of blind long sleeps.
5. Capture a screenshot at key milestones (`adb exec-out screencap -p > step.png`) to catch visual clipping, overlap, or theme contrast bugs.

## Assertions & Redaction
- Assert expected texts, enabled/checked states, and absence of crash/ANR dialogs (`adb logcat -d -b crash`).
- Redact tokens, emails, phone numbers, cookies, and personal content before writing logs or JSON test reports.
- Return a structured outcome per step: `step`, `action`, `expected`, `actual`, `duration_ms`, `status` (`PASS`/`FAIL`/`BLOCKED`).

## Safety Rules
- Never run destructive account deletions, real payments, or external message sends during automated UI tests.
- Clean up temporary `/sdcard/ui.xml` dumps after finishing.
