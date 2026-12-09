# MindFresh foundation — Claude handoff

Target branch: `Antigravity`
Package: `com.jarvis.assistant.mindfresh.core`

## What this foundation provides
- Platform-independent game-engine contract: immutable state in/state out.
- Player identity and HUMAN/JARVIS player kinds.
- Shared in-progress/win/draw status.
- A complete two-player Tic-Tac-Toe rules engine with legal-move validation.
- A catalog that exposes only implemented games (no fake/placeholder game tiles).

## Architecture rules
1. Keep each game's rules in a pure Kotlin engine. Android Activities/Fragments/Views must not own game rules.
2. UI observes immutable state and submits a move to its engine; only the engine decides whether it is legal.
3. Keep the local game loop independent of Gemini, Supabase, authentication, and internet. AI conversation is an optional sidecar.
4. Add engines to the catalog only after rules and tests are complete.
5. Do not refactor unrelated JARVIS code. Do not modify protected `Main`; all work stays on `Antigravity`.
6. Before integrating, inspect the existing navigation, theme/dynamic-colour system, voice pipeline, and test conventions. Do not assume a particular Activity or navigation architecture.

## Claude's next steps
- Add unit tests for Tic-Tac-Toe: all winning lines, draw, occupied-cell rejection, wrong-turn rejection, post-game rejection, and reset/new game.
- Inspect and wire a minimal MindFresh launcher into existing navigation, using the app's existing theme and back-navigation conventions.
- Add the next game engines one by one (Ludo, Chess, Checkers, Connect Four, Snake, Memory Match, Reversi, Dots and Boxes). Implement actual rules before showing a game in the catalog.
- Add local multiplayer and a deterministic local JARVIS opponent. Never call a cloud model to validate or execute a move.
- Add the conversational playmate, humour, multilingual voice, boredom suggestions, and on-board Game Coach as optional layers that cannot block or break gameplay.
- Test offline mode, lifecycle/background-resume, accessibility, and build the debug APK.
