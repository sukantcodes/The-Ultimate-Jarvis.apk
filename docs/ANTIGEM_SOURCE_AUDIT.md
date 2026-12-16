# AntiGem Source Audit & Integration Blueprint (`Jarvis-WorkSpace`)

**Target Branch:** `Jarvis-WorkSpace`  
**Baseline Commit:** `3b739ccf` (matching `main` and `origin/Antigravity`)  
**Existing JARVIS App:** `com.jarvis.assistant` (root Gradle build, unchanged)  
**New Independent App:** **JARVIS WorkSpace** (`ai.jarrvis`, isolated in `workspace/`)

---

## 1. Archive & Upstream Source Comparison

| Source | Archive / Ref | SHA / Tag / Size | Verified Status |
| :--- | :--- | :--- | :--- |
| Supplied ZIP 1 | `workspace-source/antigem-standalone.zip` | Upstream `standalone` HEAD `a8045999a45b31b46e1d0f0f75bc543b85cd102b` (2026-12-14T16:35:04Z), ~15 MB (`14,797,594` bytes) | Passed `unzip -tq`; full working source except empty GitHub-archive submodule directories |
| Supplied ZIP 2 | `workspace-source/antigem-2.0.9-beta.7.zip` | `77853e8a...`, ~15 MB (`14,804,056` bytes) | Passed `unzip -tq` |
| Upstream Repo | `https://github.com/antigem/antigem` (`standalone`) | `a8045999a45b31b46e1d0f0f75bc543b85cd102b` | Audited via `git` / GitHub tree API |

### Diff Result (`antigem-standalone` vs `antigem-2.0.9-beta.7`)
- Recursive file comparison (`diff -rq`) found **only `CHANGELOG.md` differs** (`antigem-standalone` includes the finalized release changelog metadata matching `standalone` HEAD).
- All Kotlin/Java sources, Go modules (`agy_ide_bridge`, `netcap`), Android manifests, assets (`i18n/en.json`), Gradle files, scripts, and `version.json` (`version_code = 161` / `version_name = "2.0.8"` stable, `beta` `2.0.9-beta.7` code `168`) are identical.
- **`antigem-standalone`** was selected as the canonical integration baseline.

---

## 2. Submodules & Missing Archive Components

GitHub source archives omit gitlink (`160000`) submodule contents, leaving `termux-am/` and `termux-terminal-emulator/` empty inside both ZIPs. Upstream tree `a8045999a45b31b46e1d0f0f75bc543b85cd102b` pins them in `.gitmodules`:

| Submodule Path | Upstream URL | Pinned Commit SHA | Purpose in AntiGem / WorkSpace |
| :--- | :--- | :--- | :--- |
| `termux-am` | `https://github.com/termux/TermuxAm.git` | `fdc83ef1f3c70b04a19c04e5acd159609a7e5a1d` | Built via `termux-am-build/` into `am.apk` for Android `am` command inside Linux environment |
| `termux-terminal-emulator` | `https://github.com/termux/termux-app.git` | `43317b78c920a48254f8846f5e14b5f873faa271` | Built via `termux-terminal-emulator-build/` for terminal view + 16 KB-aligned `libtermux.so` JNI |

**Integration Strategy:** Both pinned commits are vendored directly as self-contained source trees under `workspace/termux-am/` and `workspace/termux-terminal-emulator/` (with original `LICENSE` / copyright headers intact and provenance documented in `NOTICE` / `.gitmodules.upstream`) so CI and offline builds never fail on shallow submodule fetches while remaining 100% faithful to upstream commits.

---

## 3. Build Toolchain & Architectural Isolation

| Dimension | Existing JARVIS (`./`) | JARVIS WorkSpace (`workspace/`) |
| :--- | :--- | :--- |
| Application ID | `com.jarvis.assistant` | `ai.jarrvis` (always `ai.jarrvis` in debug & release) |
| Gradle Wrapper | Gradle `8.11.1` | Gradle `9.6.1` |
| Android Gradle Plugin | `8.10.1` | `9.5.1` |
| Kotlin | `2.2.0` | `2.3.20` |
| Java Toolchain | JDK `17` | JDK `21` |
| SDK Levels | `compileSdk = 34`, `minSdk = 26`, `targetSdk = 34` | `compileSdk = 37` (`compileSdkMinor = 1`), `minSdk = 24`, `targetSdk = 28` |
| Native / Go | N/A | NDK `27.1.12297006`, Go `1.26.12` (`agy_ide_bridge`, `netcap`) |

Keeping `workspace/` as its own Gradle root inside the repository prevents toolchain conflicts with JARVIS (`com.jarvis.assistant`) and enables strict CI path isolation.

---

## 4. Package Relocation & Isolation Audit (`ai.jarrvis`)

Termux and AntiGem bootstrap paths depend on a **10-character package ID** (`com.termux` = 10 chars, `ai.antigem` = 10 chars, `ai.jarrvis` = 10 chars) because compiled binaries embed fixed-length `/data/data/<pkg>/files/...` strings.

| Item | Original AntiGem Value | JARVIS WorkSpace Value | Notes |
| :--- | :--- | :--- | :--- |
| `applicationId` (release & debug) | `ai.antigem` / `ai.antidev` (debug) | `ai.jarrvis` (all non-x86 variants) | Removed `ai.antidev` override so debug builds test real `ai.jarrvis` detection, relocation, and `am.apk` |
| Gradle `namespace` | `ai.antigem` | `ai.antigem` (internal code) or `BuildConfig.APPLICATION_ID` | Internal Kotlin packages preserved (`ai.antigem.*`) except Termux-compat shims (`ai.jarrvis.app.*`); providers/services use `${applicationId}` |
| `termux-am-build` `TERMUX_PACKAGE_NAME` | `"ai.antigem"` | `"ai.jarrvis"` | Matches `ai.jarrvis` (`am.apk` targets WorkSpace process) |
| Shim components (`app/`) | `ai.antigem.app.{TermuxService,TermuxOpenReceiver,TermuxSystemReceiver,TermuxOpenActivity}` | `ai.jarrvis.app.*` | Matches `<pkg>.app.*` expected by Termux tools (`am`, `termux-open`, `termux-open-url`) |
| `TermuxRelocation` (`rootfs-v2`) | Rewrites `/data/data/ai.antigem` -> `targetPackage` when pkg != `ai.antigem` | Keeps `RELEASE_PACKAGE = "ai.antigem"` so prebuilt `rootfs-v2` archives get binary-patched cleanly to `/data/data/ai.jarrvis`, PLUS script relocation for `ai.antigem/ai.antigem.app.` & `ai.antigem.app.` -> `ai.jarrvis` | Required because shipped `rootfs-v2` scripts target `ai.antigem.app.*` |
| Local Bridge & Proxy Ports | Release: `1236/1237/8767`, Debug: `1238/1239/8768` | Release: `1250/1251/8770`, Debug: `1252/1253/8771` | Zero port collision if AntiGem or JARVIS runs concurrently |
| Ubuntu Chroot `BASE_DIR` | `/data/local/antigem` | `/data/local/jarvis-workspace` | Isolated from upstream AntiGem chroots |
| Shared Storage Downloads / Backups | `Download/AntiGem` | `Download/JARVIS-WorkSpace` | Restore still supports legacy `Download/AntiGem/backups` when user picks manually |

---

## 5. Component Compatibility Audit

### Directly Integrated (Full Source Retained)
- **Android UI & Feature Modules (`app/src/main/java/ai/antigem/`)**:
  - Multi-agent chat, streaming, markdown/STEM rendering, message queue, checkpoints, shared chat viewer, artifacts & file explorer (`AntiGemDocumentsProvider` -> WorkSpace authority)
  - Terminal emulator (`termux-terminal-emulator`, `TerminalActivity`, extra keys, custom fonts/themes)
  - Linux environment manager (`LocalEnvironmentManager`, `TermuxRelocation`, root Ubuntu `ChrootManager`)
  - Code editor / IDE (`ui/ide`), project run configs (`ui/run`), Notes (`ui/notes`), Built-in browser + CDP (`ui/browser`), Voice/Live HUD (`ui/jarvis`, `ui/voice`, `ui/vscreen`), Teams/Routines (`ui/teams`), Mini-apps (`ui/miniapps`), Private Space AES-256-GCM vault (`ui/privatespace`), Network Interceptor (`ui/netcap`), ADB / Shizuku / Root bridge (`data/adb`)
  - Agent Integrations: Antigravity, Claude Code, Codex, OpenCode, DeepSeek Harness (`dsh`), MCP & Custom Plugins (`extensions/`, `data/skills`), Connect to PC (`ui/pc`), Remote SSH Server (`data/remote`), First-launch Setup & Onboarding (`ui/onboarding`), Settings (`ui/settings`)
- **Go Local Backend & Network Capture**:
  - `agy_ide_bridge/` (local PTY, file, git, checkpoint, gRPC/HTTP/WS hub built into `libbridge.so` + `agy_ide_bridge-linux-*`)
  - `netcap/` (local traffic capture engine built with `scripts/netcap_release/`)

### Adapted for JARVIS WorkSpace
- **Branding & Identity**: App name (`JARVIS WorkSpace`), launcher icon, splash vector, Product labels in `strings.xml` & `en.json`, `CrashActivity` issue tracker URL (`sukantcodes/The-Ultimate-Jarvis.apk`), About screen with maintainer & upstream AntiGem attribution. **All AntiGem UI layouts, typography, themes, navigation, and animations are preserved intact.**
- **Local-First Architecture**: Zero required Supabase/Firebase/cloud account; all projects, secrets (EncryptedSharedPreferences / Private Space), checkpoints, and Linux rootfs live locally on device. External AI provider keys are user-configured only.
- **First-Launch Setup Wizard, Dependency Manager & Unified Backup/Restore**: Extended onboarding replay/repair, explicit dependency diagnostics (`DependencyManagerScreen`), and unified WorkSpace Backup/Restore (projects, chats, Linux rootfs, workspace settings — secrets excluded by default with explicit user opt-in warning).
- **Independent WorkSpace OTA**: Targets `sukantcodes/The-Ultimate-Jarvis.apk` GitHub Releases (`workspace-v*` + `workspace-manifest.json`) with SHA-256 verification, `ai.jarrvis` package identity verification, signing certificate compatibility check, downgrade protection, and Android `PackageInstaller` confirmation.

### External / Optional Runtime Dependencies (Detected via Dependency Manager)
- **Linux `rootfs-v2` bootstrap**: Downloaded on-device during setup (~350 MB, from AntiGem's bootstrap release or user-selected rootfs archive) with progress/resume/retry and 64-bit ABI validation (`arm64-v8a` / `x86_64`).
- **`netcap` binary engine**: Downloaded on demand if user enables Network Interceptor, SHA-256 pinned via `netcap/release.json` (`1.1.1`).
- **Companion Android APKs (Optional)**: `Termux:API` (hardware/sensor extras), `Termux:X11` (`sharedUid` build for graphical X11 desktop), `Shizuku` (non-root wireless ADB enhancements), or `Magisk`/`KernelSU`/`APatch` (optional rooted Ubuntu chroot). None are required to launch and use WorkSpace's core terminal, editor, chat, or agents.

### Components Blocked or Excluded
- **32-bit (`armeabi-v7a`) Linux / DSH**: AntiGem Linux rootfs and bridge require 64-bit (`arm64-v8a` or `x86_64`); handled cleanly with hardware capability check in onboarding/dependency manager.
- **AntiGem VS Code Desktop Extension source**: Not shipped in `antigem-standalone`; Connect-to-PC remains protocol-compatible for users pairing a desktop VS Code instance.
- **Google Flow / upstream CI-only signing scripts**: Adapted to independent `workspace-ci.yml` with secret gating (`WORKSPACE_RELEASE_*`).

---

## 6. Licensing & Upstream Attribution

- Upstream AntiGem is licensed under the **GNU General Public License v3.0 (GPL-3.0)** (`workspace/LICENSE`).
- Submodules `termux-am` and `termux-terminal-emulator` retain their original upstream Termux licenses and copyright headers (GPL-3.0 / Apache-2.0 as stated in their respective trees).
- Go dependencies under `agy_ide_bridge/` and `netcap/` retain their respective open-source licenses (`go.mod` / `go.sum`).
- JARVIS WorkSpace explicitly credits AntiGem (`https://github.com/antigem/antigem`) in `workspace/README.md`, `workspace/NOTICE`, `docs/ANTIGEM_SOURCE_AUDIT.md`, and the in-app **About** screen, and makes no claim that upstream AntiGem code is original JARVIS code.
