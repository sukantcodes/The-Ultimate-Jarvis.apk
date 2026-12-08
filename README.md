<div align="center">

<img src="docs/assets/readme/hero-banner.svg" alt="J.A.R.V.I.S. Voice Assistant — Main Branch" width="100%" />

<br/><br/>

<a href="#features"><img src="https://img.shields.io/badge/Voice-Gemini_Live_%26_Vosk-FFF3DC?style=for-the-badge&amp;labelColor=18131E&amp;color=FDE0B6" alt="Gemini Live" /></a>
<a href="#architecture"><img src="https://img.shields.io/badge/Android-API_26_to_34-FFE9DC?style=for-the-badge&amp;labelColor=18131E&amp;color=FBC9B5" alt="Android API 26-34" /></a>
<a href="#build-commands"><img src="https://img.shields.io/badge/Kotlin-Java_17_%C2%B7_Gradle-F4EAFF?style=for-the-badge&amp;labelColor=18131E&amp;color=E2C6FA" alt="Kotlin Java 17" /></a>
<a href="#project-status"><img src="https://img.shields.io/badge/Version-1.8.7_(143)-FFF5DF?style=for-the-badge&amp;labelColor=18131E&amp;color=FAD39F" alt="Version 1.8.7" /></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/Publisher-%E2%99%AASukant%E2%99%AACodes%E2%99%AA-FFF8EC?style=for-the-badge&amp;labelColor=18131E&amp;color=F6C99E" alt="Publisher" /></a>

<br/><br/>

**Developed by [DeveloperSukant](https://github.com/sukantcodes)** · `@sukantcodes` · **♪Sukant♪Codes♪**

<br/>

[**Project Status**](#project-status) &nbsp;·&nbsp; [**Architecture**](#architecture) &nbsp;·&nbsp; [**Features**](#features) &nbsp;·&nbsp; [**Build Commands**](#build-commands) &nbsp;·&nbsp; [**Security**](#security) &nbsp;·&nbsp; [**License**](#license) &nbsp;·&nbsp; [**Docs**](docs/README.md)

</div>

<br/>

<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

<br/>

<img src="docs/assets/readme/creamy-metrics-deck.svg" alt="JARVIS Main Branch Platform Matrix" width="100%" />

<br/>

<img src="docs/assets/readme/feature-showcase.svg" alt="Everything JARVIS can do" width="100%" />

<br/>

> **J.A.R.V.I.S. Voice Assistant** (`com.jarvis.assistant`) is a native Kotlin Android assistant combining **Gemini Live** real-time voice interaction, on-device **Vosk** wake-word and voice handling, **Accessibility Automation**, **Screen Capture & Visual Task Execution**, an encrypted **AI API Gateway** (OpenAI, Claude, DeepSeek), **Supabase Auth & Guest Mode**, **Skill Store playbooks**, and customizable **3D Orb & Theme Studio** controls.

<br/>

<a id="project-status"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ✦ Project Status & Getting Started

| Specification | Value |
| :--- | :--- |
| **Android Module** | `app` (`com.jarvis.assistant`) |
| **Minimum / Target SDK** | Android 8.0 (`API 26`) → `API 34` |
| **Native ABIs** | `arm64-v8a`, `x86_64` |
| **Java / Kotlin Target** | `Java 17` |
| **Current App Version** | `1.8.7` (version code `143`) |

1. Open the project root in **Android Studio** and allow Gradle to sync.
2. Set the Android SDK path in your local `local.properties` file (start from [`local.properties.example`](local.properties.example); machine-specific and Git-ignored).
3. Launch the app on an Android 8.0+ device or emulator.
4. Add a Gemini API key in **Settings** and grant the requested runtime permissions.

<br/>

<a id="architecture"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ◈ Architecture & Repository Layout

<img src="docs/assets/readme/architecture-constellation.svg" alt="JARVIS Main Branch Architecture Constellation" width="100%" />

<br/>

<details>
<summary><b>Explore full repository layout</b></summary>

```text
.
├── app/                         Android application module
│   └── src/main/
│       ├── java/com/jarvis/assistant/
│       │   ├── Activity log/    Activity history & audit settings
│       │   ├── Macro/           Macro engine, library & screen text reader
│       │   ├── Notification/    Notification listener, parser & speech sanitizer
│       │   ├── Power/           Battery watcher & power actions
│       │   ├── Studio/          Automation rules, studio UI & phrase matcher
│       │   ├── Voice/           Voice controller, interaction service & catalog
│       │   ├── assistant/       Recognition & voice interaction services
│       │   ├── audio/           Audio capture, playback & Vosk wake-word handling
│       │   ├── auth/            Supabase email/Google sign-in & guest access helpers
│       │   ├── automation/      Accessibility, actions & app integrations
│       │   ├── background/      Conversation foreground service
│       │   ├── clock/           Alarms, timers & voice clock engine
│       │   ├── data/            Preferences, persistence & data models
│       │   ├── network/         Gemini Live transport
│       │   ├── offline/         Offline voice & fallback execution
│       │   ├── security/        App lock, face lock & signer identity checks
│       │   ├── skills/          Built-in playbooks & GitHub skill store loader
│       │   ├── ui/              Activities, fragments, adapters & 3D orb studio
│       │   ├── util/            Shared app utilities & ThemeManager
│       │   └── vision/          Screen capture & visual task execution
│       ├── assets/              Bundled web UI (orbs), skills & offline Vosk models
│       └── res/                 Android layouts, drawables, values & config
├── docs/
│   ├── architecture/            Design notes, authentication & research
│   └── diagnostics/             User-provided issue recordings and index
├── gradle/                      Gradle wrapper configuration
├── build.gradle.kts             Root Gradle plugin declarations
├── settings.gradle.kts          Project and repository configuration
└── gradle.properties            Gradle runtime settings
```

</details>

<br/>

<a id="features"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ⚡ Core Capabilities

### ✧ AI API Gateway
Includes a configurable text API gateway for **OpenAI**, **Anthropic/Claude**, and **DeepSeek**. OpenAI uses the Responses API; Claude uses the Messages API; DeepSeek uses its OpenAI-compatible chat endpoint. Provider credentials are stored with Android encrypted preferences. The gateway discovers available models, suggests a low-latency model, tracks measured response latency, and falls back to another configured provider on request failure. General text chat and text/code/Office document analysis use this gateway; live voice sessions, phone-control tools, and inline PDF/image/audio/video analysis continue through the Gemini/Groq paths.

### ◈ Accounts & Guest Mode
JARVIS offers email/password login and registration, Google sign-in (through Supabase), and **Guest Mode**. Guests are never forced to sign in, and signing in does not grant Pro. The Supabase publishable key is read from the `SUPABASE_PUBLISHABLE_KEY` Gradle property or environment variable (a GitHub Actions secret in CI). Setup steps—including the Supabase redirect URL and Google Cloud configuration—are documented in [docs/architecture/authentication.md](docs/architecture/authentication.md).

### ⬡ Skill Store
**Settings → Permissions & Automation → Skill Store** lets you switch skills on or off and install more from a GitHub skill store. Skills are step-by-step playbooks the AI loads on demand with the `use_skill` tool. **11 built-in skills** ship in `app/src/main/assets/skills/`. See [docs/architecture/settings-structure.md](docs/architecture/settings-structure.md) for how it works.

### ◎ Orb Look & Icon Shape
**Theme & 3D Orb Colors** in Settings provides per-orb **Glow** and **Size** sliders along with a slider for the Settings icon shape (*Plain*, *Rectangular*, *Pillowy*, *Circular*).

<br/>

<a id="build-commands"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## ⚙ Build Commands & Release Security

```powershell
# Windows: compile and package a debug APK
.\gradlew.bat :app:assembleDebug

# Windows: compile and package a release APK
.\gradlew.bat :app:assembleRelease
```

```bash
# macOS/Linux
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

<details>
<summary><b>Release Signing, Pinning & Security Notes</b></summary>

Build outputs are written under `app/build/outputs/` (generated artifacts, not source files). Release builds enable R8 and resource shrinking. `assembleRelease` intentionally refuses to package unless a dedicated keystore, its SHA-256 certificate pin, and publisher metadata are configured. **Never commit keystores or passwords.**

Create and protect a release key outside this repository, then supply these values only in the local shell or Gradle user properties:

```powershell
$env:JARVIS_RELEASE_STORE_FILE = 'C:\secure\jarvis-release.jks'
$env:JARVIS_RELEASE_STORE_PASSWORD = '<local secret>'
$env:JARVIS_RELEASE_KEY_ALIAS = 'jarvis-release'
$env:JARVIS_RELEASE_KEY_PASSWORD = '<local secret>'
$env:JARVIS_RELEASE_CERT_SHA256 = '<64 hex characters from keytool -list -v>'
$env:JARVIS_DEVELOPER_NAME = '♪Sukant♪Codes♪'
$env:JARVIS_COPYRIGHT_OWNER = '♪Sukant♪Codes♪'
.\gradlew.bat :app:assembleRelease
```

The certificate fingerprint must be calculated from the same key used to sign the APK. This branch currently has no deployed verification backend or agreed verification API protocol. Local signer pinning and APK signatures do not provide server-side authentication, Play Integrity attestation, or rate limiting; the app identity screen reports remote verification as unavailable until that service is implemented and deployed.

</details>

### Configuration & Privacy
- Keep API keys, SDK paths, signing keys, and local machine settings out of source control.
- `local.properties` is local-only; start from [`local.properties.example`](local.properties.example) when setting up a new machine.
- Screen sharing and accessibility automation require explicit Android user consent and permissions.
- Bundled Vosk model assets are runtime dependencies; do not remove or rename their directories without updating the model-loading code.

<br/>

<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## 📚 Documentation

- [**Documentation Index**](docs/README.md)
- [**Authentication Guide**](docs/architecture/authentication.md)
- [**Settings Structure**](docs/architecture/settings-structure.md)
- [**Voice Architecture Research**](docs/architecture/voice-architecture-research.md)
- [**Voice Issue Recordings**](docs/diagnostics/voice-videos/README.md)

<br/>

<a id="security"></a>
<img src="docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

## 🛡️ Security

<img src="docs/assets/readme/security-pillars.svg" alt="Secure by design" width="100%" />

<br/>

- **No secrets in the repository.** API keys, tokens and signing keystores live in local files, environment variables or GitHub Actions secrets, never in Git.
- **Release integrity.** Release builds refuse to package without a dedicated keystore and a pinned certificate fingerprint, and the app verifies its own signer.
- **Keys protected on the device.** Provider credentials and unlock data use Android encrypted storage.
- **You stay in control.** Screen capture, accessibility automation and the microphone only run after explicit Android permission.
- **Leaked a key?** Revoke it right away and create a new one.
- **Found a vulnerability?** Report it privately. See [SECURITY.md](SECURITY.md).

<br/>

<img src="docs/assets/readme/developer-card.svg" alt="Developed by DeveloperSukant" width="100%" />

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

<img src="docs/assets/readme/footer-wave.svg" alt="Built for Autonomy — ♪Sukant♪Codes♪" width="100%" />
