---
name: superpowers-brainstorm-debug
description: Design before coding, trace root causes systematically, build minimal reproducers, and apply red-green verification loops.
---
# Design Framing and Root-Cause Debugging

Use this playbook when designing a new feature with open trade-offs or investigating a non-trivial bug that resisted a quick fix.

## Part A: Feature Framing Before Code
1. **Clarify the user outcome** in one sentence (who does what, and what proves it worked).
2. **Identify constraints** (offline behavior, theme rules, API quotas, backward compatibility, platform minSdk).
3. **Compare 2-3 approaches** briefly with concrete trade-offs (complexity, failure modes, maintenance).
4. **Commit to the smallest complete design** that handles real edge cases cleanly with zero stubs.
5. **Write the verification plan** before writing implementation code.

## Part B: Systematic Root-Cause Debugging

### Step 1: Reproduce Reliably
- Capture exact inputs, state, device/OS version, and full error trace.
- Reduce the failure to the smallest deterministic case that still breaks.

### Step 2: Trace the Data Flow
- Work backward from the symptom to the first point where actual state diverges from expected state.
- Check recent changes, boundary conversions (units, JSON types, nullability, timezones), and concurrency interleavings.
- Form one explicit hypothesis at a time: "If X is the cause, changing/inspecting Y will show Z."

### Step 3: Fix the Cause, Not the Symptom
- Do not mask bugs with silent catch blocks, arbitrary delays, or duplicate guards.
- Fix the broken invariant at its source so callers cannot re-trigger it.

### Step 4: Red-Green Verification
- Confirm a test or reproducer fails before the fix (or accurately models the broken case).
- Apply the fix and verify the test passes plus neighboring regression checks stay green.

### Step 5: Prevent Recurrence
- Add a focused regression test covering the exact boundary condition.
- Note any related call sites checked so similar bugs are not left behind.
