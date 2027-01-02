<div align="center">

<img src="docs/assets/readme/hero-banner.svg" alt="J.A.R.V.I.S. Voice Assistant" width="100%" />

<br/>

<a href="#setup"><img src="docs/assets/readme/nav-1.svg" alt="Setup" height="30" /></a>
<a href="#project-status"><img src="docs/assets/readme/nav-2.svg" alt="Status" height="30" /></a>
<a href="#architecture"><img src="docs/assets/readme/nav-3.svg" alt="Architecture" height="30" /></a>
<a href="#features"><img src="docs/assets/readme/nav-4.svg" alt="Features" height="30" /></a>
<a href="#build-commands"><img src="docs/assets/readme/nav-5.svg" alt="Build" height="30" /></a>
<a href="#security"><img src="docs/assets/readme/nav-6.svg" alt="Security" height="30" /></a>
<a href="#license"><img src="docs/assets/readme/nav-7.svg" alt="License" height="30" /></a>
<a href="#docs"><img src="docs/assets/readme/nav-8.svg" alt="Docs" height="30" /></a>

<br/><br/>

[![Powered by EKOAHAM Cloud](https://img.shields.io/badge/%E2%98%81%EF%B8%8F_Powered_by-EKOAHAM_Cloud-7C3AED?style=for-the-badge&logo=icloud&logoColor=white&labelColor=1E1B4B)](https://ekoaham.com)

**Developed by [DeveloperSukant](https://github.com/sukantcodes)** · `@sukantcodes`

</div>

<br/>

<img src="docs/assets/readme/creamy-metrics-deck.svg" alt="JARVIS Platform Matrix" width="100%" />

<br/>

<img src="docs/assets/readme/feature-showcase.svg" alt="Everything JARVIS can do" width="100%" />

<br/>

<img src="docs/assets/readme/intro-panel.svg" alt="About JARVIS" width="100%" />

<br/>


<br/>

## 🚀 Antigravity Branch — Latest Features

> The **Antigravity** branch is where JARVIS evolves fastest. Everything below is live on that branch — talk to it, show it, let it create and act for you. ☁️

| | Feature | What it does |
|:-:|---|---|
| 🎙️ | **Live voice** | Real-time conversation with Gemini Live, plus on-device voice components (Vosk models) |
| 💬 | **ChatBox** | Text chat with 67 built-in writing, formatting and AI-prompt tools |
| 🧠 | **Multi-provider AI gateway** | OpenAI, Anthropic Claude and DeepSeek for text and document analysis, with model discovery, latency tracking and automatic fallback |
| 📱 | **Phone control** | Accessibility automation, screen capture and visual task execution, always behind explicit Android permissions |
| 📂 | **File previews** | In-chat previews for documents, **PowerPoint** (real slides with auto-playing animations) and **Excel** (column letters, row numbers, formula bar, sheet tabs and zoom) |
| 🛠️ | **Skill Store** | Switch skills on or off, install more from GitHub, and let the AI load them on demand |
| ♾️ | **Lifetime skills** | Install website, document and other skills once — saved on the phone and synced to your Google account, applied automatically on every such build |
| 👤 | **Accounts** | Email and password, Google sign-in through Supabase, or Guest Mode with no forced login |
| 🔮 | **3D orbs and themes** | Several WebGL orbs, adjustable glow and size, and a liquid-glass UI |
| 📧 | **Gmail tools** | OAuth Gmail integration |
| 💾 | **Backup & restore** | Password-protected export/import of all app data and settings |

**Tech stack:** Kotlin native Android · Gemini Live, Groq, OpenAI, Anthropic, DeepSeek · Supabase backend with Row Level Security · Gradle + GitHub Actions builds · Android 8.0+ (API 26), version 1.8.7.


<div align="center">

### ☁️ Powered by [EKOAHAM Cloud](https://ekoaham.com) ✨

[![Powered by EKOAHAM Cloud](https://img.shields.io/badge/%E2%98%81%EF%B8%8F_Powered_by-EKOAHAM_Cloud-7C3AED?style=for-the-badge&logo=icloud&logoColor=white&labelColor=1E1B4B)](https://ekoaham.com)
[![EKOAHAM Cloud for Startups](https://img.shields.io/badge/EKOAHAM_Cloud_for_Startups-Grant_Approved-059669?style=for-the-badge&logo=rocket&logoColor=white&labelColor=064E3B)](https://ekoaham.com/startups)

**JARVIS AI is proudly supported by the EKOAHAM Cloud for Startups program** 🚀
AI inference for JARVIS runs with support from [EKOAHAM Cloud](https://ekoaham.com) — thank you for believing in an indie builder! 💜

</div>

<br/>

<a id="setup"></a>
<img src="docs/assets/readme/h-setup.svg" alt="Complete Setup Guide" width="100%" />

<br/>

<img src="docs/assets/readme/setup-1.svg" alt="Phase 1: Install and sign in" width="100%" />

<br/>

<img src="docs/assets/readme/setup-2.svg" alt="Phase 2: Connect the AI brain" width="100%" />

<br/>

<img src="docs/assets/readme/setup-3.svg" alt="Phase 3: Grant the permissions" width="100%" />

<br/>

<img src="docs/assets/readme/setup-4.svg" alt="Phase 4: Make it your assistant" width="100%" />

<br/>

<img src="docs/assets/readme/setup-5.svg" alt="Phase 5: Personalize and protect" width="100%" />

<br/>

<img src="docs/assets/readme/setup-done.svg" alt="You are fully set up" width="100%" />

<br/>

<a id="project-status"></a>
<img src="docs/assets/readme/h-status.svg" alt="Project Status and Getting Started" width="100%" />

<br/>

<img src="docs/assets/readme/status-panel.svg" alt="Specification and getting started steps" width="100%" />

<br/>

<a id="architecture"></a>
<img src="docs/assets/readme/h-arch.svg" alt="Architecture" width="100%" />

<br/>

<img src="docs/assets/readme/architecture-constellation.svg" alt="JARVIS Architecture Constellation" width="100%" />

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
<img src="docs/assets/readme/h-cap.svg" alt="Core Capabilities" width="100%" />

<br/>

<img src="docs/assets/readme/cap-1.svg" alt="AI API Gateway" width="100%" />

<br/>

<img src="docs/assets/readme/cap-2.svg" alt="Accounts and Guest Mode" width="100%" />

<br/>

<img src="docs/assets/readme/cap-3.svg" alt="Skill Store" width="100%" />

<br/>

<img src="docs/assets/readme/cap-4.svg" alt="Orb Look and Icon Shape" width="100%" />

<br/>

<a id="build-commands"></a>
<img src="docs/assets/readme/h-build.svg" alt="Build and Release" width="100%" />

<br/>

<img src="docs/assets/readme/build-terminal.svg" alt="Build commands" width="100%" />

<br/>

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

<br/>

<img src="docs/assets/readme/privacy-panel.svg" alt="Configuration and privacy" width="100%" />

<br/>

<a id="security"></a>
<img src="docs/assets/readme/h-sec.svg" alt="Security" width="100%" />

<br/>

<img src="docs/assets/readme/security-pillars.svg" alt="Secure by design" width="100%" />

<br/>

<div align="center">Found a vulnerability? Please report it privately. See <a href="SECURITY.md"><b>SECURITY.md</b></a>.</div>

<br/>

<a id="docs"></a>
<img src="docs/assets/readme/h-docs.svg" alt="Documentation" width="100%" />

<br/>

<div align="center">

<a href="docs/README.md"><img src="docs/assets/readme/doc-1.svg" alt="Documentation Index" width="49%" /></a>
<a href="docs/architecture/authentication.md"><img src="docs/assets/readme/doc-2.svg" alt="Authentication Guide" width="49%" /></a>
<a href="docs/architecture/settings-structure.md"><img src="docs/assets/readme/doc-3.svg" alt="Settings Structure" width="49%" /></a>
<a href="docs/architecture/voice-architecture-research.md"><img src="docs/assets/readme/doc-4.svg" alt="Voice Architecture Research" width="49%" /></a>
<a href="docs/diagnostics/voice-videos/README.md"><img src="docs/assets/readme/doc-5.svg" alt="Voice Issue Recordings" width="49%" /></a>

</div>

<br/>

<a id="license"></a>
<img src="docs/assets/readme/h-lic.svg" alt="Developer and License" width="100%" />

<br/>

<img src="docs/assets/readme/developer-card.svg" alt="Developed by DeveloperSukant" width="100%" />

<br/>

<img src="docs/assets/readme/license-panel.svg" alt="License summary" width="100%" />

<div align="center">Read <a href="LICENSE"><b>LICENSE</b></a> for the full binding legal terms.</div>

<br/>

<img src="docs/assets/readme/footer-wave.svg" alt="Built for Autonomy" width="100%" />
