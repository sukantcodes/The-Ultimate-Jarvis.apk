---
name: android-compose-state-perf
description: Optimize Jetpack Compose state hoisting, stability, derivedStateOf, lazy lists, and recomposition cost for smooth 60-120fps UI.
---
# Jetpack Compose State and Performance

Use this playbook when building, reviewing, or optimizing Jetpack Compose screens for smooth frame times and clean unidirectional data flow.

## State Architecture
- Hoist state to the lowest common owner that needs to read or mutate it; keep leaf composables stateless and previewable.
- Model screen UI with a single immutable `UiState` data class exposed via `StateFlow` and collected with `collectAsStateWithLifecycle()`.
- Use `rememberSaveable` only for small user-facing UI state that should survive configuration changes and process death (queries, selected tab, scroll keys).
- Never mutate `var` properties directly inside composition; emit sealed events/callbacks to a ViewModel or state holder.

## Recomposition Discipline
- Keep parameter types stable (primitives, `String`, immutable data classes, `@Immutable`/`@Stable` holders). Avoid passing mutable lists or unstable lambdas to hot list items.
- Use `derivedStateOf` when converting high-frequency state (scroll offset, animations) into low-frequency booleans/indices (`showScrollToTop`).
- Defer state reads into layout or draw lambdas (`graphicsLayer { alpha = ... }`, `offset { ... }`) to skip recomposition entirely during gestures and animations.
- Always supply stable, unique `key = { it.id }` and `contentType` in `LazyColumn` / `LazyRow`.

## Side Effects & Coroutines
- `LaunchedEffect(key)`: tie coroutine work to composition lifecycle and exact inputs.
- `DisposableEffect(key)`: register and strictly clean up listeners/observers in `onDispose`.
- `rememberCoroutineScope()`: only for user-initiated event callbacks (clicks, snackbars), never called directly inside the composable body.

## Verification Checklist
- Check Layout Inspector recomposition counts while scrolling and typing.
- Test release/minified builds (debug builds are dramatically slower in Compose).
- Confirm large text scaling and landscape/compact widths (`320dp` to `600dp+`) do not clip controls.
