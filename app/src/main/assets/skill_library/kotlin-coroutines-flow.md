---
name: kotlin-coroutines-flow
description: Apply safe Kotlin Coroutines and Flow patterns: structured concurrency, CancellationException rethrow, StateFlow, and dispatcher rules.
---
# Kotlin Coroutines and Flow Best Practices

Use this playbook when writing or reviewing asynchronous Kotlin code, network layers, repositories, or UI collectors.

## Golden Rules
1. **Always rethrow `CancellationException`.** In any `catch (e: Exception)` inside a `suspend` function or coroutine, immediately rethrow `CancellationException` so cancellation propagates cleanly.
2. **Never use `GlobalScope`.** Tie every coroutine to a lifecycle-aware scope (`viewModelScope`, `lifecycleScope`) or an explicitly managed `SupervisorJob` scope.
3. **Inject dispatchers** for testability; default to main-safe `suspend` functions using `withContext(Dispatchers.IO)` for disk/blocking calls and `Dispatchers.Default` for CPU-heavy parsing.
4. **Never block threads** with `runBlocking` or `Thread.sleep` on the main thread.

## Flow Selection Guide
- **`StateFlow<T>`:** hot, single latest state value, conflated, distinct-until-changed; use for UI state and observable snapshots.
- **`SharedFlow<T>`:** hot broadcast stream for one-time events (avoid dropping events when collectors momentarily detach).
- **Cold `flow { ... }`:** on-demand data streams (DB queries, SSE streams, paging); share safely with `stateIn` / `shareIn` using `SharingStarted.WhileSubscribed(5_000L)`.

## Error Handling & Concurrency
- Wrap independent sibling jobs inside `supervisorScope` so one failed child does not cancel unrelated siblings.
- Protect shared mutable state with `Mutex.withLock` rather than `synchronized` across suspension points (never call `suspend` inside `synchronized`).
- Bound parallel fan-out with a `Semaphore` or chunking when hitting remote APIs.
- Use `combine` for multiple independent state streams and `flatMapLatest` for debounced search queries so stale responses are canceled automatically.

## Testing Tips
- Use `runTest` with `StandardTestDispatcher` / `UnconfinedTestDispatcher` and Turbine (or explicit list collection) to verify ordering, cancellation, and error propagation.
- Test timeout and cancellation paths explicitly, not only the happy path.
