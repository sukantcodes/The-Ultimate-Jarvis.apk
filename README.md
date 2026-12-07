<div align="center">

<img src="assets/readme/hero.svg" width="100%" alt="The Ultimate JARVIS — a voice-first AI assistant that runs on your phone">

<br>

[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-C97B5A?style=flat-square&labelColor=F3E3CE&logo=android&logoColor=6B4A34)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-native-D9B15E?style=flat-square&labelColor=F3E3CE&logo=kotlin&logoColor=6B4A34)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack-Compose-8FA98C?style=flat-square&labelColor=F3E3CE&logo=jetpackcompose&logoColor=6B4A34)](https://developer.android.com/jetpack/compose)
[![Supabase](https://img.shields.io/badge/Supabase-optional-5E8C8C?style=flat-square&labelColor=F3E3CE&logo=supabase&logoColor=6B4A34)](https://supabase.com)
[![Version](https://img.shields.io/badge/version-1.8.7-8E6A87?style=flat-square&labelColor=F3E3CE)](https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/latest)
[![License](https://img.shields.io/badge/license-TAMCL_v1.0-B0693F?style=flat-square&labelColor=F3E3CE)](LICENSE)

**[↓ Download the APK](https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/latest)** &nbsp;·&nbsp;
**[Documentation](docs/README.md)** &nbsp;·&nbsp;
**[Built-in skills](app/src/main/assets/skills)** &nbsp;·&nbsp;
**[License](LICENSE)**

</div>

<img src="assets/readme/divider.svg" width="100%" alt="">

<img src="assets/readme/ribbon-01-start.svg" width="100%" alt="Section 01 — start here">

## Overview

**The Ultimate JARVIS** is a fully native Android assistant, not a chat wrapper. You speak to it or hand it a request, it answers out loud and then actually does the work — placing calls, setting alarms, reading what is on screen, running multi-step playbooks and remembering what matters.

Conversation happens over a live WebSocket. Heavy state lives in your own Supabase project instead of a server you have to run yourself. One APK, no cloud dashboard, no subscription.

> [!IMPORTANT]
> Released under the **♪Sukant♪Codes♪ SOURCE CODE & CONTENT CREATOR LICENSE (TAMCL v1.0)**, © 2026 ♪Sukant♪Codes♪.
> Any video, livestream, course or post that demonstrates this project must credit the author **verbally, in the description, and on screen**. See [License](#license) before you fork.

<img src="assets/readme/stats.svg" width="100%" alt="Version 1.8.7 · Android 8.0+ · 11 built-in skills · 2 live transports">

### Quick start

| Step | What to do |
|:---:|---|
| **1** | **Install the APK.** Grab the latest release and sideload it — Android will ask you to allow installs from your file manager the first time. |
| **2** | **Grant the permissions you actually want.** Microphone for voice, notifications for awareness, plus any device controls you intend to use. Anything you withhold stops working on its own instead of breaking the assistant. |
| **3** | **Give it a model.** A Gemini API key drives the Live session; a Groq key enables the low-latency path. Keys are never bundled with the APK — see [Configuration](#configuration). |
| **4** | **Optional: connect Supabase.** Add your project URL and publishable key to enable sign-in and memory that follows the account. |

## Contents

| | |
|---|---|
| [Overview](#overview) | [Configuration](#configuration) |
| [What it does](#what-it-does) | [Built-in skills](#built-in-skills) |
| [How a request flows](#how-a-request-flows) | [Troubleshooting](#troubleshooting) |
| [Requirements](#requirements) | [Documentation](#documentation) |
| [Project layout](#project-layout) | [Privacy and trust](#privacy-and-trust) |
| [Build from source](#build-from-source) | [License](#license) |

<img src="assets/readme/divider.svg" width="100%" alt="">

<img src="assets/readme/ribbon-02-capabilities.svg" width="100%" alt="Section 02 — capabilities">

## What it does

| Capability | How it works |
|---|---|
| **Talks both ways** | Full-duplex speech over a Gemini Live WebSocket (`GeminiLiveWebSocket.kt`), with a low-latency Groq session (`GroqLiveSession.kt`) for fast turns on poor networks. Replies stream back with barge-in, so you can interrupt mid-sentence. |
| **Acts on the phone** | An automation engine built from an action catalogue, phrase matcher and default automations (`Studio/`), covering calls, alarms, notifications, power and file operations. |
| **Sees the screen** | Screen and notification awareness in `vision/` and `Notification/`, used to answer "what am I looking at" questions instead of guessing. |
| **Runs playbooks** | A skill loader (`skills/SkillParser.kt`, `SkillStore.kt`) reads Markdown playbooks and turns them into multi-step, resumable tasks. |
| **Works offline** | An on-device fallback path in `offline/` keeps common commands working when the network or the model is unavailable. |
| **Keeps accounts** | Supabase-backed authentication (`auth/`, `data/`) with durable memory per account; working files stay in app-private storage. |
| **Never acts silently** | Every capability sits behind an explicit Settings switch *and* an explicit Android permission (`security/`, `Power/`). A missing permission degrades the request to plain conversation — it does not improvise. |

<img src="assets/readme/ribbon-03-loop.svg" width="100%" alt="Section 03 — the loop">

## How a request flows

<img src="assets/readme/flow.svg" width="100%" alt="Listen, reason, act, speak, remember — one loop with no dashboard and no server to run">

| Stage | What happens |
|:---:|---|
| **1 · Listen** | A foreground service keeps the microphone open and streams audio upward. |
| **2 · Reason** | The audio meets either the Gemini Live session or the Groq session, which decides between answering directly and calling a tool. |
| **3 · Act** | Tool and automation calls run on device through the action catalogue, each returning a real result. |
| **4 · Speak** | The reply is streamed back as audio, interruptible at any point. |
| **5 · Remember** | Durable state is written to Supabase per account; everything else stays local. |

<img src="assets/readme/ribbon-04-specs.svg" width="100%" alt="Section 04 — specifications">

## Requirements

| | |
|---|---|
| **Android** | 8.0 (API 26) or newer — `targetSdk` / `compileSdk` 34 |
| **Device** | `arm64-v8a` or `x86_64`; the NDK filters out 32-bit ABIs |
| **Model access** | A Gemini API key for the Live session, or a Groq key for the fast path |
| **Accounts** *(optional)* | A Supabase project if you want sign-in and synced memory |
| **Build tools** | Android Studio Ladybug or newer with **JDK 17** |

<img src="assets/readme/ribbon-05-layout.svg" width="100%" alt="Section 05 — source map">

## Project layout

```text
The-Ultimate-Jarvis.apk/
├── app/
│   ├── build.gradle.kts                com.jarvis.assistant · versionName 1.8.7 · versionCode 143
│   └── src/main/
│       ├── java/com/jarvis/assistant/  application core
│       │   ├── Voice/  audio/          capture, streaming, playback
│       │   ├── network/                GeminiLiveWebSocket.kt · GroqLiveSession.kt
│       │   ├── automation/  Studio/    action catalogue and automation engine
│       │   ├── Macro/  clock/          recorded flows and scheduled work
│       │   ├── vision/  Notification/  screen and notification awareness
│       │   ├── skills/                 Markdown playbook parser and store
│       │   ├── offline/                on-device fallback path
│       │   ├── auth/  data/  security/ accounts, storage, permission layer
│       │   └── ui/  background/  util/ Compose surface, services, helpers
│       ├── java/com/arm/aichat/        auxiliary chat package
│       ├── assets/skills/              11 built-in Markdown playbooks
│       └── res/                        themes, icons, layouts
├── docs/                               architecture notes and diagnostics
├── gradle/                             version catalogue and wrapper
├── scripts/                            helper scripts
├── .github/workflows/                  CI definitions (Build, google, aws, …)
├── local.properties.example            template for local keys
└── LICENSE                             TAMCL v1.0
```

<img src="assets/readme/ribbon-06-build.svg" width="100%" alt="Section 06 — get running">

## Build from source

```bash
git clone https://github.com/sukantcodes/The-Ultimate-Jarvis.apk.git
cd The-Ultimate-Jarvis.apk
./gradlew assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/`.

> [!NOTE]
> Release builds are signed only if you supply your own keystore. The repository never ships one, and the release properties below are read from `local.properties` or the environment.

<img src="assets/readme/ribbon-07-secrets.svg" width="100%" alt="Section 07 — secrets and configuration">

## Configuration

Copy `local.properties.example` to `local.properties` and fill in your values. Secrets are read from Gradle properties or environment variables and are never committed:

| Property | Purpose |
|---|---|
| `JARVIS_RELEASE_STORE_FILE` | Path to your release keystore |
| `JARVIS_RELEASE_STORE_PASSWORD` | Keystore password |
| `JARVIS_RELEASE_KEY_ALIAS` | Signing key alias |
| `JARVIS_RELEASE_KEY_PASSWORD` | Key password |
| `JARVIS_RELEASE_CERT_SHA256` | Pins the expected signing certificate |
| `SUPABASE_URL` | Your Supabase project URL |
| `SUPABASE_PUBLISHABLE_KEY` | Client (publishable) key — never a service-role key |

> [!NOTE]
> If the Supabase values are unset the build still succeeds, and authentication simply reports *not configured*.

> [!CAUTION]
> Never commit API keys, keystore files or a Supabase service-role token. Anything pushed to a public branch is public forever. `local.properties` is git-ignored — keep it that way.

<img src="assets/readme/ribbon-08-playbooks.svg" width="100%" alt="Section 08 — built-in playbooks">

## Built-in skills

<details>
<summary><strong>Expand the eleven playbooks in <code>app/src/main/assets/skills</code></strong></summary>

<br>

| Playbook | Covers |
|---|---|
| `amazon-shopping.md` | Finding and ordering products on Amazon |
| `blinkit-shopping.md` | Quick-commerce grocery orders on Blinkit |
| `rapido-rides.md` | Booking and tracking Rapido rides |
| `call-secretary.md` | Placing calls and handling call context |
| `whatsapp-pro.md` | Composing and sending WhatsApp messages |
| `daily-briefing.md` | Assembling a spoken daily briefing |
| `study-focus.md` | Structured study and focus sessions |
| `music-dj.md` | Music playback and DJ-style control |
| `photo-share.md` | Selecting and sharing photos |
| `chatgpt-image-gen.md` | Image generation requests |
| `phone-care.md` | Device housekeeping and maintenance |

</details>

> [!TIP]
> Each file is plain Markdown that states when the skill applies and how to execute it — you can edit or add a playbook without touching a line of Kotlin.

<img src="assets/readme/ribbon-09-troubleshooting.svg" width="100%" alt="Section 09 — troubleshooting">

## Troubleshooting

| Symptom | Likely cause | What to do |
|---|---|---|
| Authentication reports *not configured* | `SUPABASE_URL` / `SUPABASE_PUBLISHABLE_KEY` unset | Expected behaviour — set both values, or run without accounts |
| It answers, but nothing happens on the phone | A required Android permission was never granted | Grant it in Settings; unsupported requests fall back to conversation by design |
| No reply, session never opens | No model key, or the network blocked the socket | Check the Gemini/Groq key first, then the connection; the offline path still handles common commands |
| `adb install` rejects the APK | 32-bit device, or Android older than 8.0 | The build ships `arm64-v8a` and `x86_64` only, `minSdk` 26 |
| Build fails in `:app:compileDebugKotlin` | JDK below 17 | Use JDK 17 with Android Studio Ladybug or newer |
| Sign-in fails silently against Supabase | A service-role key was used as the publishable key | Use `SUPABASE_PUBLISHABLE_KEY` — the service-role key must never ship in a client |

<img src="assets/readme/ribbon-10-reference.svg" width="100%" alt="Section 10 — reference">

## Documentation

Durable project notes live in [`docs/`](docs/README.md):

- [Voice architecture research](docs/architecture/voice-architecture-research.md) — background service behaviour, interaction states, platform constraints
- [Settings screen structure](docs/architecture/settings-structure.md) — how Settings is grouped and how to add a setting
- [Voice issue recordings](docs/diagnostics/voice-videos/README.md) — recordings tied to reported voice and automation issues

### Branches

| Branch | Purpose |
|---|---|
| `main` ![default](https://img.shields.io/badge/default-C97B5A?style=flat-square&labelColor=F3E3CE) | Default branch; documentation source of truth |
| `Google` ![ci](https://img.shields.io/badge/CI_pipeline-D9B15E?style=flat-square&labelColor=F3E3CE) | CI and Play-pipeline target |
| `Antigravity` ![release](https://img.shields.io/badge/1.8.8_release_line-8FA98C?style=flat-square&labelColor=F3E3CE) | Active release line (1.8.8 build) |

Feature work lands on `Antigravity` first, is validated through the `Google` pipeline, and documentation is kept current on `main`.

<img src="assets/readme/ribbon-11-trust.svg" width="100%" alt="Section 11 — trust model">

## Privacy and trust

Conversations, tool audit entries and long-term memory are stored per account. Speech is streamed to whichever model provider you configure and is not retained by this app beyond the local audit log, which exists so every action can be traced. Uninstalling clears local data; server-side records live in your own Supabase project, under your control.

> [!WARNING]
> Speech leaves the device as soon as a live session opens. Choose your model provider with the same care you would apply to any cloud voice service.

<img src="assets/readme/ribbon-12-terms.svg" width="100%" alt="Section 12 — terms">

## License

**♪Sukant♪Codes♪ SOURCE CODE & CONTENT CREATOR LICENSE (TAMCL v1.0)** — © 2026 ♪Sukant♪Codes♪. All rights reserved.

| | |
|---|---|
| **Permitted** | Use, copy, modify, merge, publish, distribute, sublicense and sell — provided the attribution conditions are honoured. |
| **Required** | The copyright and permission notices must stay in all copies, forks and substantial portions. Remove neither them nor the ♪Sukant♪Codes♪ credit in manifests, UI or documentation. |
| **Content rule** | Any video, short, livestream, reel, course, blog or podcast that uses or demonstrates this codebase must credit the author **verbally**, **in the description**, and **on screen**. |

Read [LICENSE](LICENSE) for the exact terms — the licence file is the authority, not this summary.

<img src="assets/readme/divider.svg" width="100%" alt="">

<img src="assets/readme/footer.svg" width="100%" alt="One APK. No cloud dashboard. No subscription.">
