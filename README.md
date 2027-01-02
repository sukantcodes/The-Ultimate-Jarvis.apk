<div align="center">

<img src="docs/assets/banner.svg" alt="The Ultimate JARVIS: a dreamy, voice-first AI assistant for Android" width="100%">

<br>

![Android](https://img.shields.io/badge/Android%208.0%2B-FFD6C0?style=for-the-badge&logo=android&logoColor=4A3F5C&labelColor=FFF6E5)
![Kotlin](https://img.shields.io/badge/Kotlin%20Native-D9C8F5?style=for-the-badge&logo=kotlin&logoColor=4A3F5C&labelColor=FFF6E5)
![Gemini](https://img.shields.io/badge/Gemini%20Live-BFE3F5?style=for-the-badge&logo=googlegemini&logoColor=4A3F5C&labelColor=FFF6E5)
![Supabase](https://img.shields.io/badge/Supabase%20Cloud-C8EBD9?style=for-the-badge&logo=supabase&logoColor=4A3F5C&labelColor=FFF6E5)
![Version](https://img.shields.io/badge/Version%201.8.7-F9C6D4?style=for-the-badge&labelColor=FFF6E5&color=F9C6D4)
![Security](https://img.shields.io/badge/Security%20Policy-E8DDF7?style=for-the-badge&logo=shield&logoColor=4A3F5C&labelColor=FFF6E5)
[![Powered by EKOAHAM Cloud](https://img.shields.io/badge/%E2%98%81%EF%B8%8F_Powered_by-EKOAHAM_Cloud-7C3AED?style=for-the-badge&logo=icloud&logoColor=white&labelColor=1E1B4B)](https://ekoaham.com)

### ☁️ Talk to it. Show it. Let it create and act for you. ☁️

**💜 Developed by [DeveloperSukant](https://github.com/sukantcodes) 💜**

</div>

<img src="docs/assets/divider.svg" alt="" width="100%">

## 🌸 What is JARVIS?

JARVIS is a fully native Android assistant. You talk to it, type to it, or hand it a file, and it answers, creates documents and websites, controls your phone and remembers what matters, all behind an animated 3D orb and a soft liquid-glass interface.


<img src="docs/assets/divider.svg" alt="" width="100%">

## 🍑 Highlights

| | Feature | What it does |
|:-:|---|---|
| 🎙️ | **Live voice** | Real-time conversation with Gemini Live, plus on-device voice components (Vosk models) |
| 💬 | **ChatBox** | Text chat with 67 built-in writing, formatting and AI-prompt tools |
| 🧠 | **Multi-provider AI gateway** | OpenAI, Anthropic Claude and DeepSeek for text and document analysis, with model discovery, latency tracking and automatic fallback |
| 📱 | **Phone control** | Accessibility automation, screen capture and visual task execution, always behind explicit Android permissions |
| 📂 | **File previews** | In-chat previews for documents, **PowerPoint** (real slides with auto-playing animations) and **Excel** (column letters, row numbers, formula bar, sheet tabs and zoom) |
| 🛠️ | **Skill Store** | Switch skills on or off, install more from GitHub, and let the AI load them on demand |
| ♾️ | **Lifetime skills** | Install website, document and other skills once. They are saved on the phone and in your Google account, and Website and Document skills are applied automatically on every such build |
| 👤 | **Accounts** | Email and password, Google sign-in through Supabase, or Guest Mode with no forced login |
| 🔮 | **3D orbs and themes** | Several WebGL orbs, adjustable glow and size, and a liquid-glass UI |
| 📧 | **Gmail tools** | OAuth Gmail integration (see [GMAIL_SETUP.md](GMAIL_SETUP.md)) |


<img src="docs/assets/divider.svg" alt="" width="100%">

## 💎 Lifetime skills

Open **Settings → Skill Store → Lifetime skills**, or tell JARVIS in the chat to install a skill.

- Three shelves: **Website generation**, **Document generation** and **Other**.
- Add a skill by pasting its text or giving a GitHub link to a `SKILL.md`.
- Skills are written to the phone immediately and synced to the signed-in Google account (the `jarvis_lifetime_skills` table in `supabase/migrations`).
- Built-in skills are shipped in `app/src/main/assets/lifetime_skills/website/` and `.../document/`.


<img src="docs/assets/divider.svg" alt="" width="100%">

## 🧱 Tech stack

- **Language and UI:** Kotlin, native Android views, WebView (three.js orbs, PPTX and spreadsheet viewers)
- **AI:** Gemini Live, Groq, OpenAI, Anthropic, DeepSeek
- **Backend:** Supabase (auth and per-user storage with Row Level Security)
- **Build:** Gradle, with GitHub Actions building the APK

## 🌿 Project status

- Android application module: `app`
- Application ID: `com.jarvis.assistant`
- Minimum Android version: Android 8.0 (API 26)
- Compile and target SDK: 34
- Java/Kotlin target: 17
- Current app version: 1.8.7 (version code 143)

## ⚡ Getting started

1. Open the project root in Android Studio and let Gradle sync.
2. Set the Android SDK path in your local `local.properties` (machine-specific, ignored by Git).
3. Launch the app on an Android 8.0+ device or emulator.
4. Add a Gemini API key in the app's Settings and grant the requested runtime permissions.

The Gradle wrapper is included. Use `gradlew.bat` on Windows or `./gradlew` on macOS/Linux.

## 🔨 Build commands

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

Build outputs are written under `app/build/outputs/` and are generated files, not source files. Release builds enable R8 and resource shrinking. `assembleRelease` intentionally refuses to package unless a dedicated keystore, its SHA-256 certificate pin, and publisher metadata are configured. Never commit keystores or passwords.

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

The certificate fingerprint must be calculated from the same key used to sign the APK. This project currently has no deployed verification backend or agreed verification API protocol. Local signer pinning and APK signatures do not provide server-side authentication, Play Integrity attestation, or rate limiting; the app identity screen reports remote verification as unavailable until that service is implemented and deployed.

## 🗂️ Repository layout

```text
.
├── app/                         Android application module
│   └── src/main/
│       ├── java/com/jarvis/assistant/
│       │   ├── audio/           Audio capture, playback, and voice handling
│       │   ├── automation/      Accessibility, actions, and app integrations
│       │   ├── background/      Conversation foreground service
│       │   ├── data/            Preferences, persistence, and data models
│       │   ├── network/         Gemini Live transport
│       │   ├── ui/              Activities, fragments, and adapters
│       │   ├── util/            Shared app utilities
│       │   └── vision/          Screen capture and visual task execution
│       ├── assets/              Bundled web UI and offline voice models
│       └── res/                 Android layouts, drawables, values, and config
├── docs/
│   ├── architecture/            Design notes and research
│   └── diagnostics/             User-provided issue recordings and index
├── gradle/                      Gradle wrapper configuration
├── build.gradle.kts             Root Gradle plugin declarations
├── settings.gradle.kts          Project and repository configuration
└── gradle.properties             Gradle runtime settings
```

## 📚 Documentation

- [Documentation index](docs/README.md)
- [Voice architecture research](docs/architecture/voice-architecture-research.md)
- [Voice issue recordings](docs/diagnostics/voice-videos/README.md)

## 🔒 Configuration and privacy

- Keep API keys, SDK paths, signing keys, and local machine settings out of source control.
- `local.properties` is local-only; start from `local.properties.example` when setting up a new machine.
- Screen sharing and accessibility automation require explicit Android user consent and permissions.
- Bundled Vosk model assets are runtime dependencies; do not remove or rename their directories without updating the model-loading code.

## 🧠 AI API Gateway

The Google branch includes a configurable text API gateway for OpenAI, Anthropic/Claude, and DeepSeek. OpenAI uses the Responses API; Claude uses the Messages API; DeepSeek uses its OpenAI-compatible chat endpoint. Provider credentials are stored with Android encrypted preferences. The gateway can discover models available to the supplied key, suggest a low-latency model, remember measured response latency, and fall back to another configured provider after a request error. General text chat and text/code/Office document analysis can use this gateway; live voice sessions, phone-control tools, and inline PDF/image/audio/video analysis continue through the existing Gemini/Groq paths until provider-specific tool and multimodal adapters are implemented.

## 👤 Accounts and Guest Mode

JARVIS offers email/password login and registration, Google sign-in (through Supabase) and Guest Mode. Guests are never forced to sign in, and signing in does not grant Pro. The Supabase publishable key is read from the `SUPABASE_PUBLISHABLE_KEY` Gradle property or environment variable (a GitHub Actions secret in CI). Setup steps, including the Supabase redirect URL and Google Cloud configuration, are in [docs/architecture/authentication.md](docs/architecture/authentication.md).

## 🛠️ Skill Store

Settings > Permissions & Automation > Skill Store lets you switch skills on or off and install more from a GitHub skill store. Skills are step-by-step playbooks the AI loads on demand with the `use_skill` tool. Eight Jarvis-adapted skills are built in (`app/src/main/assets/skills/`). See `docs/architecture/settings-structure.md` for how it works.

## 🔮 Orb look and icon shape

Theme & 3D Orb Colors in Settings has per-orb Glow and Size sliders and one slider for the Settings icon shape (Plain, Rectangular, Pillowy, Circular).


<img src="docs/assets/divider.svg" alt="" width="100%">

## 🛡️ Security

- **No secrets in the repo.** Keys, tokens and signing keystores stay in local files, environment variables or GitHub Actions secrets. Release builds refuse to package without a dedicated keystore and certificate pin.
- **Encrypted keys on device.** Provider credentials are kept in Android encrypted preferences.
- **Private by design.** Synced data is stored per user with Supabase Row Level Security, so one account cannot read another's.
- **You stay in control.** Screen capture, accessibility automation and the microphone only run after explicit Android permission.
- **Leaked a key?** Revoke it right away and create a new one.
- **Found a vulnerability?** Please report it privately. See [SECURITY.md](SECURITY.md).


<div align="center">

### ☁️ Powered by [EKOAHAM Cloud](https://ekoaham.com) ✨

[![Powered by EKOAHAM Cloud](https://img.shields.io/badge/%E2%98%81%EF%B8%8F_Powered_by-EKOAHAM_Cloud-7C3AED?style=for-the-badge&logo=icloud&logoColor=white&labelColor=1E1B4B)](https://ekoaham.com)
[![EKOAHAM Cloud for Startups](https://img.shields.io/badge/EKOAHAM_Cloud_for_Startups-Grant_Approved-059669?style=for-the-badge&logo=rocket&logoColor=white&labelColor=064E3B)](https://ekoaham.com/startups)

**JARVIS AI is proudly supported by the EKOAHAM Cloud for Startups program** 🚀
AI inference for JARVIS runs with support from [EKOAHAM Cloud](https://ekoaham.com) — thank you for believing in an indie builder! 💜

</div>

## 👨‍💻 Developer

<div align="center">

**DeveloperSukant**

Creator and lead developer of The Ultimate JARVIS ✨

[![GitHub](https://img.shields.io/badge/GitHub-sukantcodes-181717?style=for-the-badge&logo=github)](https://github.com/sukantcodes)

</div>

## 📄 License

Released under the **Source Code & Content Creator License (TAMCL v1.0)**. Copyright © 2026 DeveloperSukant. All rights reserved. See [LICENSE](LICENSE) for what you may and may not do.

---

<div align="center">Made with ❤️ by <b>DeveloperSukant</b></div>
