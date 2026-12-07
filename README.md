<div align="center">

<img src="docs/assets/readme/hero-banner.svg" alt="J.A.R.V.I.S. Voice &amp; Carbon Assistant — Antigravity Branch" width="100%" />

<br/><br/>

<a href="#carbon-chatbox"><img src="https://img.shields.io/badge/ChatBox-Gemini_4_Carbon_Core-FFF3DC?style=for-the-badge&amp;labelColor=18131E&amp;color=FDE0B6" alt="Carbon Core" /></a>
<a href="#topology"><img src="https://img.shields.io/badge/Android-API_26_to_34-FFE9DC?style=for-the-badge&amp;labelColor=18131E&amp;color=FBC9B5" alt="Android API 26-34" /></a>
<a href="#build-release"><img src="https://img.shields.io/badge/Kotlin-2.0.20_%C2%B7_JDK_17-F4EAFF?style=for-the-badge&amp;labelColor=18131E&amp;color=E2C6FA" alt="Kotlin 2.0.20" /></a>
<a href="#ecosystem"><img src="https://img.shields.io/badge/Release-v1.8.8_(144)-FFF5DF?style=for-the-badge&amp;labelColor=18131E&amp;color=FAD39F" alt="Version 1.8.8" /></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/Publisher-%E2%99%AASukant%E2%99%AACodes%E2%99%AA-FFF8EC?style=for-the-badge&amp;labelColor=18131E&amp;color=F6C99E" alt="Publisher" /></a>

<br/><br/>

**Developed by [DeveloperSukant](https://github.com/sukantcodes)** · `@sukantcodes` · **♪Sukant♪Codes♪**

<br/>

[**Carbon ChatBox**](#carbon-chatbox) &nbsp;·&nbsp; [**Topology**](#topology) &nbsp;·&nbsp; [**Capabilities**](#capabilities) &nbsp;·&nbsp; [**Ecosystem**](#ecosystem) &nbsp;·&nbsp; [**Build & CI**](#build-release) &nbsp;·&nbsp; [**License**](#license) &nbsp;·&nbsp; [**Docs**](docs/README.md)

</div>

<br/>

<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

<br/>

<img src="docs/assets/readme/creamy-metrics-deck.svg" alt="JARVIS Platform &amp; Telemetry Matrix" width="100%" />

<br/>

> **J.A.R.V.I.S.** (`com.jarvis.assistant`) is a full-stack autonomous Android intelligence suite engineered in **Kotlin**, combining **Gemini Live** duplex voice, a **Multi-Provider AI Gateway** (Gemini, OpenAI, Anthropic Claude, DeepSeek, Groq), **Gemini 4 Carbon Task Execution ChatBox** choreography, **Liquid Glass** dynamic theming, on-device **Vosk** wake-word & **Kokoro / Piper** neural TTS, **Accessibility & Screen-Capture Vision Automation**, a **Universal Creation Engine**, **Jarvis Home Hub**, **Windows UDN Agent**, and **OTA Self-Improvement**.

<br/>

<a id="carbon-chatbox"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ✦ Carbon ChatBox & UI Choreography

<img src="docs/assets/readme/carbon-chat-motion.svg" alt="Gemini 4 Carbon ChatBox &amp; Task Execution Motion Pipeline" width="100%" />

<br/>

<table>
<tr>
<td width="50%" valign="top">

### ✧ Gemini 4 Carbon Execution Motion
- **Neural Thinking Reactor (`ThinkingIndicatorView`)** — Dual counter-rotating telemetry rings, a morphing concave 4-point Carbon star core, orbital micro-particles, rolling phase verbs, and a 4-node neural compute trace filament.
- **Timeline Execution Spine (`InlineActivityView`)** — Chronological vertical step spine with a Carbon Photon Trace scanline, segmented energy progress rail (`GlowProgressBarView`), and 4-stage pipeline (`Plan → Create → Check → Deliver`).
- **Carbon Horizon Rim Sweep (`LiquidPane`)** — Luminous dual-tone border trace orbiting glass cards during active generation and arrival.
- **Sparkle Stream Materialization (`StreamFade`)** — Word-frontier color bloom paired with a rotating 4-point concave Carbon star caret.

</td>
<td width="50%" valign="top">

### ◈ Space-Efficient Adaptive Windows
- **IME-Aware Viewport Reclamation (`ChatOutputWindowSizer`)** — Collapses bottom composer clearance from `86dp` to `6dp` the instant the soft keyboard opens, reclaiming ~`80dp` of live screen height.
- **Line-Hugging & Viewport-Capped Code Cards** — Short snippets shrink snugly to content lines without blank padding; multi-line previews scale proportionally (`22%–32%` viewport height) and support fullscreen syntax-themed viewing (`CodeViewerBottomSheet`).
- **Smart Edge & Corner Allocation** — Integrated `⚡ TOOLS` hub (73 Chatbox actions + MD/PDF/TXT export) sits cleanly in the top-left composer corner opposite `WorkModeSwitcher` (`Ask · Debug · Code · Develop`), while turn timestamps anchor cleanly in the top-right card header.

</td>
</tr>
</table>

<br/>

<a id="topology"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ◈ System Topology & Modules

<img src="docs/assets/readme/architecture-constellation.svg" alt="Antigravity Multimodal System Architecture Constellation" width="100%" />

<br/>

<details>
<summary><b>Explore full repository layout & Kotlin package map</b></summary>

```text
.
├── app/                                 Android application module (com.jarvis.assistant)
│   └── src/main/
│       ├── java/com/jarvis/assistant/
│       │   ├── audio/                   Audio capture, Vosk wake-word, VAD, headset routing
│       │   ├── automation/              Accessibility service, Amazon/Blinkit/Maps/Rapido flows
│       │   ├── auth/                    Supabase email/Google sign-in & Guest Mode helpers
│       │   ├── background/              Foreground conversation & wake-word services
│       │   ├── clock/                   Alarms, timers, clock UI & voice command mappers
│       │   ├── creation/                3D Web architect, OOXML/ODF/PDF document craft, skills
│       │   ├── data/                    Preferences, chat repository, persistence models
│       │   ├── filesys/                 Universal file organizer & workspace management
│       │   ├── gallery/                 Smart gallery similarity & media tools
│       │   ├── gmail/                   Gmail audit PDF, reply approval cards, Skill Hub
│       │   ├── home/                    Jarvis Home automation state & device sync
│       │   ├── lifememory/ & memory/    Persistent contextual memory & lifetime skills
│       │   ├── network/                 Gemini Live WebSocket transport
│       │   ├── notifications/           Intelligent rich compact/expanded alerts
│       │   ├── onboarding/ & owner/     First-run experience & Owner Analytics Dashboard
│       │   ├── presentation/            Interactive PPTX slide player & charts
│       │   ├── provider/                Multi-Provider Gateway, Token Modes, WorkActivityStore
│       │   ├── security/                App lock, face lock, identity & signer verification
│       │   ├── selfaware/ & selfimprove/ App blueprint awareness & autonomous self-improve
│       │   ├── skills/                  27 built-in playbooks & GitHub Skill Store
│       │   ├── study/                   Interactive Study Board, canvas export & AI tutor
│       │   ├── telemetry/               Cybernetic hardware telemetry HUD
│       │   ├── tools/                   Terminal, web search, Cloudflare FLUX, local server, tunnels
│       │   ├── tts/                     Kokoro-82M & Piper offline neural TTS + Cloud TTS
│       │   ├── udn/                     Unified Device Network intent routing & mesh control
│       │   ├── ui/                      Liquid Glass & Carbon ChatBox, Settings, Weather, Orbs
│       │   ├── updates/                 Monotonic GitHub Releases OTA updater & installer
│       │   ├── util/                    ThemeManager, Dynamic Colors, Refresh Rate, Fonts
│       │   └── vision/                  Screen capture & UI grounding orchestrator
│       ├── assets/                      Orbs (3D/Aurora/Crystal/Ultron), Vosk models, skills, HUD
│       └── res/                         Layouts, dynamic theme styles, sw600dp/sw840dp dimens
├── hub/                                 Python Jarvis Home Hub (jarvis_home_hub.py)
├── windows-agent/                       Windows UDN companion agent (jarvis_udn_agent.py)
├── supabase/                            SQL migrations & 8 Deno Edge Functions
├── scripts/                             OTA versioning, Self-Improve pipeline, release tools
└── docs/                                Master blueprint, architecture guides, motion assets
```

</details>

<br/>

<a id="capabilities"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ⚡ Core Capabilities

| Domain | Highlights & Verified Components |
| :--- | :--- |
| **Multimodal AI & Gateway** | **Gemini Live** duplex streaming alongside OpenAI (Responses API), Anthropic/Claude (Messages API), DeepSeek, and Groq via encrypted credentials, latency-aware routing, and `WorkRoutingActivity`. |
| **Voice, Wake-Word & Neural TTS** | Offline **Vosk** wake-word detection, **Kokoro-82M** & **Piper VITS** neural synthesis, plus Gemini / ElevenLabs cloud voices and concise `SpokenSummaryGenerator` output. |
| **Universal Creation & Previews** | Generates & previews Three.js/WebGL 3D experiences, formatted **PDF**, **PPTX** (live slide player), **XLSX** (multi-sheet grid renderer), **ODF** docs, and **Cloudflare FLUX** / Gemini images. |
| **Autonomous Phone & App Control** | Accessibility-driven automation for **Blinkit**, **Rapido**, **Amazon**, **Google Maps**, **Gmail**, **WhatsApp**, **Clock/Alarms**, and **System Settings**, with task-scoped and auto-approve policies. |
| **Liquid Glass & Dynamic Themes** | Zero static hex colors: `ThemeManager` drives **Light**, **Dark**, **Red**, **Sunset**, **Crystal Mirror** (wallpaper-aware), and dual-swatch **Custom** themes with 60–144 Hz refresh control and 3D WebGL Orbs. |
| **Skill Store & Self-Awareness** | **27 built-in runtime skills** (`app/src/main/assets/skills/`), **8 creation craft skills** (`creation_skills/`), GitHub Skill Store sync, and runtime blueprint introspection (`app_blueprint.json`). |

<br/>

<a id="ecosystem"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ⬡ Ecosystem & Cloud Services

- **Accounts & Guest Mode** — Email/password login, Google Sign-In via Supabase project `JARVIS-CLOUD_CLI`, and frictionless Guest Mode (never blocks guests). Configured via `SUPABASE_PUBLISHABLE_KEY` Gradle property / CI secret ([authentication guide](docs/architecture/authentication.md)).
- **8 Supabase Edge Functions** (`supabase/functions/`) — `app-updates`, `device-telemetry`, `flux-proxy`, `ota-publish`, `ota-updates`, `owner-dashboard`, `self-improve`, and `udn-api`.
- **Jarvis Home Hub** ([`hub/README.md`](hub/README.md)) & **Windows UDN Agent** ([`windows-agent/README.md`](windows-agent/README.md)) — Cross-device command execution, telemetry, and home automation mesh ([UDN spec](docs/architecture/udn.md)).
- **Autonomous Self-Improvement & OTA** ([`docs/self-improvement.md`](docs/self-improvement.md)) — Guarded patch validation, monotonic release checks (`scripts/ota/`), and over-the-air APK delivery.

<br/>

<a id="build-release"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ⚙ Build & Release Pipeline

### Quick Start
1. Clone the repo on the `Antigravity` branch and open the root folder in Android Studio (JDK 17, Android SDK 34).
2. Create a local-only `local.properties` starting from [`local.properties.example`](local.properties.example) (never commit API keys or signing secrets).
3. Build or run unit tests with the included Gradle wrapper (`gradlew.bat` on Windows, `./gradlew` on macOS/Linux):

```bash
# Run unit tests (Debug)
./gradlew :app:testDebugUnitTest

# Build Debug APK (arm64-v8a & armeabi-v7a)
./gradlew :app:assembleDebug
```

<details>
<summary><b>Release Signing, Pinning & CI Workflows</b></summary>

`assembleRelease` enables R8 minification + resource shrinking and intentionally refuses to package unless a keystore, SHA-256 certificate pin, and publisher metadata are supplied externally:

```powershell
$env:JARVIS_RELEASE_STORE_FILE = 'C:\secure\jarvis-release.jks'
$env:JARVIS_RELEASE_STORE_PASSWORD = '<local secret>'
$env:JARVIS_RELEASE_KEY_ALIAS = 'jarvis-release'
$env:JARVIS_RELEASE_KEY_PASSWORD = '<local secret>'
$env:JARVIS_RELEASE_CERT_SHA256 = '<64 hex characters from keytool -list -v>'
$env:JARVIS_DEVELOPER_NAME = '♪Sukant♪Codes♪'
$env:JARVIS_COPYRIGHT_OWNER = 'Sukant Sir'
.\gradlew.bat :app:assembleRelease
```

GitHub Actions (`.github/workflows/build.yml`) automatically verifies `testDebugUnitTest`, `assembleDebug`, and a throwaway-signed R8 `minified-test-apk` on pushes to `Antigravity`.

</details>

### Configuration & Privacy
- Keep `local.properties`, keystores, API keys, and OAuth client secrets out of Git.
- Accessibility automation and screen capture require explicit Android user permissions.
- Bundled Vosk acoustic model directories inside `app/src/main/assets/` are runtime dependencies; keep directory names aligned with `VoskModelManager`.
- Theme & 3D Orb customization lives under **Settings → Appearance & Theme**, with per-orb Glow, Size, Speed, Hue, and Settings icon shape sliders.

<br/>

<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## 📚 Documentation Index

- [**Documentation Hub**](docs/README.md) — Central navigation across architecture & diagnostics
- [**Master Blueprint**](docs/architecture/JARVIS_MASTER_BLUEPRINT.md) — System blueprint & module integration
- [**Settings Structure**](docs/architecture/settings-structure.md) — Preference hierarchy & dynamic theme rules
- [**Authentication Architecture**](docs/architecture/authentication.md) — Supabase & Google OAuth setup
- [**Voice Architecture Research**](docs/architecture/voice-architecture-research.md) — Background service & audio pipeline
- [**ChatBox 67+ Tools Guide**](docs/CHATBOX_67_FEATURES.md) — Prompt templates, text transforms & exports
- [**Feature Roadmap**](docs/JARVIS_FEATURE_ROADMAP.md) — Completed phases & engineering milestones

<br/>

<a id="license"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## 📜 Developer & License (TAMCL v1.0)

**♪Sukant♪Codes♪ SOURCE CODE & CONTENT CREATOR LICENSE (TAMCL v1.0)** — Copyright © 2026 **DeveloperSukant (`@sukantcodes`) / ♪Sukant♪Codes♪**. All rights reserved.

| Requirement | Condition Summary |
| :--- | :--- |
| **Permitted** | Use, copy, modify, merge, publish, distribute, sublicense, and sell subject to strict attribution rules. |
| **Attribution Preservation** | Preserve all copyright, permission, and **♪Sukant♪Codes♪** attribution notices across manifests, UI, forks, and documentation. |
| **Content Creator Shoutout** | Videos, reels, courses, blogs, or livestreams showcasing this project must credit **♪Sukant♪Codes♪** **verbally**, **in the top 3 description lines**, and **on screen**. |

Read [LICENSE](LICENSE) for the full binding legal terms.

<br/>

<img src="docs/assets/readme/footer-wave.svg" alt="Built for Autonomy — Designed with Precision by ♪Sukant♪Codes♪" width="100%" />
