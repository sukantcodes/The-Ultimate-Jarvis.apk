<div align="center">

<img src="https://capsule-render.vercel.app/api?type=waving&color=0:0B1020,50:123B5A,100:00B8D4&height=200&section=header&text=THE%20ULTIMATE%20JARVIS&fontSize=48&fontColor=E8F6FF&fontAlignY=38&desc=Voice-first%20AI%20assistant%20for%20Android&descAlignY=58&descSize=16" alt="The Ultimate JARVIS" width="100%" />

**It listens. It sees. It speaks. It acts — on your phone, in your own voice-driven flow.**

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-native-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Gemini Live](https://img.shields.io/badge/Gemini%20Live-voice-4285F4?style=for-the-badge&logo=googlegemini&logoColor=white)](https://ai.google.dev)
[![Supabase](https://img.shields.io/badge/Supabase-auth-3ECF8E?style=for-the-badge&logo=supabase&logoColor=white)](https://supabase.com)

[![Version](https://img.shields.io/badge/source-1.8.7-00B8D4?style=for-the-badge)](app/build.gradle.kts)
[![Latest Release](https://img.shields.io/github/v/release/sukantcodes/The-Ultimate-Jarvis.apk?style=for-the-badge&label=latest%20APK&color=blueviolet)](https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/latest)
[![License](https://img.shields.io/badge/license-TAMCL%20v1.0-orange?style=for-the-badge)](LICENSE)
[![Stars](https://img.shields.io/github/stars/sukantcodes/The-Ultimate-Jarvis.apk?style=for-the-badge&color=FFC857)](https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/stargazers)

<br />

**[⬇️ Download the APK](https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/latest)** &nbsp;·&nbsp;
**[📚 Documentation](docs/README.md)** &nbsp;·&nbsp;
**[🧩 Built-in skills](app/src/main/assets/skills)** &nbsp;·&nbsp;
**[📄 License](LICENSE)**

<sub>Built and maintained by <a href="https://github.com/sukantcodes"><b>♪Sukant♪Codes♪</b></a> · <code>com.jarvis.assistant</code></sub>

</div>

---

## Overview

**The Ultimate JARVIS** is a fully native Android assistant — not a chat wrapper. You speak to it, type to it, or hand it a document, and it answers out loud, controls apps on your phone, reads what is on screen, remembers what matters, and runs long-lived skills as step-by-step playbooks.

Everything is driven from an animated **3D orb** sitting on a glass-style home screen, with live voice streaming, an on-device fallback path for offline commands, and an eight-section Settings surface that puts every capability behind an explicit switch and an explicit Android permission.

> **Design rule of this project:** nothing acts on your phone silently. Voice security, screen control and notifications are each opt-in, and the assistant degrades to a plain conversation when a permission is missing.

<table>
<tr>
<td width="33%" valign="top">

**🎙️ Talk to it**
Live streaming voice, hands-free, with barge-in and spoken replies.

</td>
<td width="33%" valign="top">

**📱 Let it act**
Accessibility automation, app control, alarms — permission-gated.

</td>
<td width="33%" valign="top">

**🧠 It remembers**
Neural Memory Bank plus an activity memory you can wipe anytime.

</td>
</tr>
</table>

---

## Contents

| | Section | | Section |
|---|---|---|---|
| 1 | [Feature highlights](#feature-highlights) | 8 | [Project structure](#project-structure) |
| 2 | [Interface tour](#interface-tour) | 9 | [Getting started](#getting-started) |
| 3 | [Built-in skills](#built-in-skills) | 10 | [Build and release signing](#build-and-release-signing) |
| 4 | [How it works](#how-it-works) | 11 | [Configuration and secrets](#configuration-and-secrets) |
| 5 | [Tech stack](#tech-stack) | 12 | [Branches](#branches) |
| 6 | [Accounts and privacy](#accounts-and-privacy) | 13 | [Documentation](#documentation) |
| 7 | [Settings map](#settings-map) | 14 | [Developer and license](#developer-and-license) |

---

## Feature highlights

| | Capability | What it actually does |
|---|---|---|
| 🎙️ | **Live voice** | Real-time conversation over `GeminiLiveWebSocket`, plus a second streaming engine in `GroqLiveSession`. Voice and gender are switchable in Settings. |
| 🗣️ | **On-device voice** | Bundled **Vosk** models (`model-en-us`, `model-spk`) keep wake-word and offline commands working without a network round-trip. |
| 💬 | **Chat with documents** | Type instead of talk, attach a file, and `DocumentAnalysisClient` extracts its text for analysis — no upload of unrelated app data. |
| 👁️ | **Vision and screen tasks** | Screen capture and `VisualTaskOrchestrator` turn "do this in that app" into a grounded, step-by-step on-screen action plan. |
| 📱 | **Phone control** | Accessibility-driven automation and app launching through `PhoneControlManager`, plus a macro layer — every action behind an Android consent screen. |
| 🔐 | **Voice security** | An **Owner Voice Profile** with *Owner Voice Only* and *Screen Unlock*, so the assistant answers its owner and not a recording. |
| 🧠 | **Memory** | A Neural Memory Bank for durable facts and a separate activity memory with a one-tap **Clear Activity Memory**. |
| 🛠️ | **Skill Store** | Eleven built-in skills plus install/update from a trusted GitHub skill store. Only **enabled** skills are ever offered to the model. |
| ⏰ | **Real alarms** | A full clock hub — alarms, tones from your phone's own alarm sounds, display settings and behaviour — one engine, four screens. |
| 🔔 | **Alerts and announcements** | Notification access, message announcements **in JARVIS's voice**, battery and charging alerts, automatic battery saver. |
| 🔮 | **Orbs and themes** | WebGL three.js orbs with per-orb **Glow** (0–200%) and **Size** (60–140%), a Settings icon-shape slider, and overlay avatars. |
| 👤 | **Accounts, politely** | Email + password, Google via Supabase, or **Guest Mode**. Signing in never unlocks features; nobody is forced to log in. |

---

## Interface tour

| Screen | Code | What lives there |
|---|---|---|
| **Home** | `ui/home`, `ui/orb` | The live 3D orb, tap-to-talk, navigation drawer, glide-up chat. |
| **Chat** | `ui/chat` | Text conversation, document attachment and analysis. |
| **Settings** | `ui/settings` | Eight grouped sections, one card per topic — see the [settings map](#settings-map). |
| **Skill Store** | `ui/skills` | Installed skills with on/off switches, and a browsable GitHub store. |
| **Clock** | `ui/clock` | Alarms, Alarm Tones, Clock Display, Alarm Behaviour — all over one engine. |
| **Overlay** | `ui/overlay` | Floating orb and overlay avatars above other apps. |
| **Scan / Voice** | `ui/scan`, `ui/voice` | Screen reading and voice input surfaces. |
| **Widget** | `ui/widget` | Home-screen entry point into the assistant. |

---

## Built-in skills

Skills are markdown playbooks the model loads **on demand** with the `use_skill` tool — the system prompt only ever carries a one-line index, so context stays lean.

`app/src/main/assets/skills/`

| Skill | Skill | Skill |
|---|---|---|
| `amazon-shopping` | `blinkit-shopping` | `call-secretary` |
| `chatgpt-image-gen` | `daily-briefing` | `music-dj` |
| `phone-care` | `photo-share` | `rapido-rides` |
| `study-focus` | `whatsapp-pro` | |

**Installing more:** open **Settings → Permissions & Automation → Skill Store**. The default store is a GitHub repository (`index.json` + a `skills/` folder). Tap **Install** or **Update** — nothing updates silently, a store skill can never overwrite a built-in of the same name, and downloaded skills land in the app's private `files/skills/` directory.

> Only add stores you trust: an installed skill is a set of instructions given to an assistant that controls your phone.

---

## How it works

```mermaid
flowchart LR
    V[Voice] --> LV[Gemini Live]
    V --> GR[Groq Live]
    T[Text chat] --> LV
    F[Documents] --> LV
    LV --> TD[Tool dispatcher]
    GR --> TD
    TD --> AU[Automation]
    TD --> VI[Vision]
    TD --> CL[Clock]
    TD --> SK[Skills]
    TD --> ME[Memory]
    AU --> PH[Phone apps]
    VI --> PH
```

**The pipeline in words**

1. **Capture** — the conversation foreground service (`background/JarvisConversationService`) holds the audio session and keeps it alive while you talk.
2. **Stream** — audio and turns move over a WebSocket to Gemini Live (`network/GeminiLiveWebSocket`), or through the Groq session engine.
3. **Decide** — the model returns speech **and** structured tool calls. Tool names are declared once in `GeminiLiveWebSocket.kt` and are the single contract every skill is written against.
4. **Act** — automation, vision, clock, memory and skill code execute only behind the permission that guards them, then report back into the conversation.
5. **Fallback** — if the network is gone, the offline intent parser (`offline/OfflineIntentParser`) and on-device voice models still handle the common commands.

---

## Tech stack

| Layer | Choice |
|---|---|
| **Language / UI** | Kotlin, native Android Views, ViewBinding, Material Components |
| **AI** | Gemini Live (WebSocket), Groq live session |
| **On-device voice** | Vosk models shipped as assets (`model-en-us`, `model-spk`) |
| **Web surfaces** | WebView + three.js (`orb.html`, `aurora_orb.html`, `three.min.js`) |
| **Auth / backend** | Supabase Auth (email, Google PKCE), `EncryptedSharedPreferences` session store |
| **Vision** | ML Kit face detection, CameraX, screen capture pipeline |
| **Native code** | CMake `3.31.6`, NDK `27.2.12479018`, ABIs `arm64-v8a` + `x86_64` |
| **Build** | Gradle (Kotlin DSL), JDK 17, R8 + resource shrinking on release |
| **CI** | GitHub Actions workflows in `.github/workflows/` |

**Project facts** — application ID `com.jarvis.assistant` · minSdk **26** · compile/target SDK **34** · Java/Kotlin target **17** · version **1.8.7** (code **143**).

---

## Project structure

```text
.
├── app/
│   └── src/main/
│       ├── java/com/jarvis/assistant/
│       │   ├── audio/           Capture, playback, voice handling
│       │   ├── auth/            Supabase auth, PKCE, encrypted sessions
│       │   ├── automation/      Accessibility, app control, macros
│       │   ├── background/      Conversation foreground service
│       │   ├── clock/           Alarm engine, scheduler, tones
│       │   ├── data/            Preferences, persistence, models
│       │   ├── network/         Gemini Live + Groq transports
│       │   ├── offline/         On-device intent parsing
│       │   ├── security/        Voice profile and unlock logic
│       │   ├── skills/          Skill store, parser, prompt index
│       │   ├── ui/              Home, chat, settings, orb, overlay, clock
│       │   ├── util/            Shared utilities
│       │   └── vision/          Screen capture and visual task execution
│       ├── assets/              orbs, Vosk models, bundled skills
│       ├── cpp/                 Native sources (CMake)
│       └── res/                 Layouts, drawables, values, styles
├── docs/
│   ├── architecture/            Voice, auth, settings design notes
│   └── diagnostics/             Issue recordings and index
├── gradle/                      Gradle wrapper configuration
├── scripts/                     Helper scripts
├── build.gradle.kts             Root plugin declarations
├── settings.gradle.kts          Project and repository configuration
└── local.properties.example     Template for machine-specific setup
```

---

## Getting started

**Prerequisites:** Android Studio (Koala or newer), JDK 17, Android SDK **34**, NDK `27.2.12479018`, CMake `3.31.6`, and an Android 8.0+ device or emulator.

```bash
# 1. Clone
git clone https://github.com/sukantcodes/The-Ultimate-Jarvis.apk.git
cd The-Ultimate-Jarvis.apk

# 2. Point Gradle at your SDK
cp local.properties.example local.properties
#    then edit sdk.dir=/path/to/Android/Sdk

# 3. Let Android Studio sync, or build from the terminal
./gradlew :app:assembleDebug
```

Then launch the app and finish setup **in the app**: add your AI API key under **Settings → AI & Intelligence**, choose a voice, and grant the runtime permissions you actually want to use (mic, notifications, accessibility). Every one of them is optional and reversible.

```powershell
# Windows
.\gradlew.bat :app:assembleDebug
```

Build output: `app/build/outputs/apk/debug/`. Run the unit tests with `./gradlew testDebugUnitTest` (auth and parser logic is pure Kotlin and covered).

---

## Build and release signing

Release builds enable **R8** and **resource shrinking**, and `packageRelease` deliberately **refuses to package** unless a dedicated keystore, its SHA-256 pin and publisher metadata are supplied. Keystores and passwords never belong in this repository.

Set these **only** in your local shell or Gradle user properties:

```powershell
$env:JARVIS_RELEASE_STORE_FILE     = 'C:\secure\jarvis-release.jks'
$env:JARVIS_RELEASE_STORE_PASSWORD = '<local secret>'
$env:JARVIS_RELEASE_KEY_ALIAS      = 'jarvis-release'
$env:JARVIS_RELEASE_KEY_PASSWORD   = '<local secret>'
$env:JARVIS_RELEASE_CERT_SHA256    = '<64 hex chars from keytool -list -v>'
$env:JARVIS_DEVELOPER_NAME         = '♪Sukant♪Codes♪'
$env:JARVIS_COPYRIGHT_OWNER        = '♪Sukant♪Codes♪'
.\gradlew.bat :app:assembleRelease
```

The certificate fingerprint must come from the **same key** that signs the APK. Local signer pinning proves the APK was signed by that key — it is **not** server-side authentication, Play Integrity attestation or rate limiting. The App Identity screen reports remote verification as unavailable until such a service is deployed (optional: `JARVIS_VERIFICATION_ENDPOINT`).

---

## Configuration and secrets

| Value | Where it comes from | Notes |
|---|---|---|
| `sdk.dir` | `local.properties` | Machine-specific, git-ignored. Start from `local.properties.example`. |
| `SUPABASE_URL` | Gradle property / env / default | Public project URL. |
| `SUPABASE_PUBLISHABLE_KEY` | Gradle property, env, or the CI secret | **Publishable** key only. Never a `service_role` key. |
| AI API keys | Entered in the app | Stored on-device; never committed. |
| Release signing | Environment / Gradle user properties | See the section above. |

Without `SUPABASE_PUBLISHABLE_KEY` the app still builds and **Guest Mode works**; the sign-in screen simply reports that accounts are not configured.

**Privacy posture**

- `local.properties`, keystores, build outputs and Gradle caches are git-ignored.
- Sessions live in `EncryptedSharedPreferences` (Android Keystore); if secure storage is unavailable the session is memory-only — tokens are never written to plain preferences.
- Screen sharing, accessibility automation and notification access require explicit Android consent and can be revoked at any time.
- Bundled Vosk model directories are runtime dependencies: do not rename or remove them without updating the model-loading code.

---

## Accounts and privacy

Three ways in — **email + password**, **Google**, and **Guest Mode** — backed by the Supabase project `JARVIS-CLOUD_CLI`.

| Situation | Behaviour |
|---|---|
| Saved session exists | Straight into JARVIS, token refreshed if expired. |
| First launch | Auth screen: Log in · Register · Google · Continue as guest. |
| Guest chosen | Opens normally and never asks again. No account is created. |
| Offline refresh failure | Session is kept — nobody is logged out for being offline. |
| Token rejected by server | Session ends, you continue as a guest and are told. |

Signing in proves identity only and **never** grants Pro or any entitlement. Google and email-link flows use **PKCE**, so a link carrying bare tokens cannot forge a login. Full setup (redirect URLs, OAuth client, SMTP) is in **[docs/architecture/authentication.md](docs/architecture/authentication.md)**.

---

## Settings map

Eight sections, in this order — `ui/settings`, documented in [docs/architecture/settings-structure.md](docs/architecture/settings-structure.md):

| # | Section | Rows |
|---|---|---|
| 1 | **AI & Intelligence** | AI Engine · API Key & Model · Conversation Language · AI Persona · Silent Execution |
| 2 | **Voice & Listening** | Voice & Gender · Noise Cancellation · Auto-Sleep · Default Assistant |
| 3 | **Voice Security & Unlock** | Owner Voice Profile · Owner Voice Only · Screen Unlock |
| 4 | **Alerts & Announcements** | Notification Access · Message Announcements · Announce in JARVIS Voice · Battery & Charging Alerts · Auto Battery Saver |
| 5 | **Memory & Data** | Neural Memory Bank · Activity Memory · Clear Activity Memory |
| 6 | **Permissions & Automation** | System Permissions · App Control & Hands-Free · Automation Studio · Skill Store · Clock |
| 7 | **Appearance** | Theme & 3D Orb Colors · Overlay Avatars |
| 8 | **Privacy & About** | Privacy & Data Shield · App Identity & Integrity |

Switch rows toggle when you tap anywhere on the row, not just the switch.

---

## Branches

This repository is developed across several branches. **`main` is the default branch and the one this README describes.**

| Branch | Role |
|---|---|
| `main` | Default, documented branch — the code described above. |
| `Google` | Build target for the CI workflows in `.github/workflows/`; carries newer gateway and account work. |
| `Antigravity` | Newest development line and the source of the published **1.8.8** release APK. |
| `Gemini`, `Chatbox`, `Claude`, `Chatgpt`, `Fix`, `Vercel`, `Termux`, `Automation-Mapping`, `Before-*` | Feature and snapshot branches kept for reference. |

Because of that split, a feature you read about in a release note may live on a branch ahead of `main`. When in doubt, check `app/build.gradle.kts` on the branch you are reading — the version there is the truth.

---

## Documentation

- [Documentation index](docs/README.md)
- [Voice architecture research](docs/architecture/voice-architecture-research.md) — background service behaviour, interaction states, platform limits
- [Authentication setup](docs/architecture/authentication.md) — email, Google, guest, Supabase redirects
- [Settings screen structure](docs/architecture/settings-structure.md) — how Settings is grouped and how to add a row
- [Diagnostics](docs/diagnostics/voice-videos/README.md) — issue recordings and index

---

## Developer and license

<div align="center">

**♪Sukant♪Codes♪** — creator and lead developer of The Ultimate JARVIS

[![GitHub](https://img.shields.io/badge/GitHub-sukantcodes-181717?style=for-the-badge&logo=github&logoColor=white)](https://github.com/sukantcodes)
[![Repository](https://img.shields.io/badge/Repository-The%20Ultimate%20Jarvis-00B8D4?style=for-the-badge&logo=git&logoColor=white)](https://github.com/sukantcodes/The-Ultimate-Jarvis.apk)

Released under the **♪Sukant♪Codes♪ Source Code & Content Creator License (TAMCL v1.0)**.
Copyright © 2026 ♪Sukant♪Codes♪ (♪Sukant♪Codes♪ Tax) / Sukant. All rights reserved — see [LICENSE](LICENSE) for the full terms.

</div>

> **The one unusual condition, stated plainly:** if you use this codebase in any published video, stream, course or blog, TAMCL v1.0 requires a visible credit to **♪Sukant♪Codes♪** — spoken in the audio, in the first lines of the description, and on screen. Attribution must stay intact in every copy and fork.

<sub>⭐ If this project is useful to you, a star helps it reach more people.</sub>

<img src="https://capsule-render.vercel.app/api?type=waving&color=0:00B8D4,50:123B5A,100:0B1020&height=110&section=footer" alt="" width="100%" />