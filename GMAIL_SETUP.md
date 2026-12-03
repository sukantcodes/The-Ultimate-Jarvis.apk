# Jarvis Autonomous Gmail Integration — Complete Setup Guide

This guide explains how to configure Google Cloud Console, Android OAuth 2.0 credentials, Gmail permissions, and Jarvis's **API & Email Skill Hub** so Jarvis can securely search threads, analyze financial/subscription emails, prepare replies, send authorized emails, and generate scheduled Sunday PDF reports.

---

## Security Architecture Overview

- **Zero Embedded Client Secrets:** Android OAuth clients identify your app by **Package Name + Signing Certificate SHA-1**. Confidential `client_secret` strings are never embedded in the APK and never committed to Git.
- **Public Config Import Safety:** If you import a downloaded Google OAuth JSON or `google-services.json` into Jarvis, `OAuthConfigParser` extracts only public identifiers (`client_id`, `project_id`, `package_name`) and automatically discards any `client_secret` field.
- **Direct Gmail REST API:** Jarvis calls Gmail API v1 over HTTPS directly using short-lived OAuth 2.0 Bearer tokens via Google Identity `AuthorizationClient`. It never automates the external Gmail UI app.
- **Keystore Encryption at Rest:** Gemini keys, Gmail OAuth tokens, Custom Search keys, Webhook secrets, and GitHub PATs are stored inside Android Keystore / `EncryptedSharedPreferences` and registered with `SecretRedactor` so secrets never enter logs or LLM prompts.
- **Prompt Injection Defense:** Email subjects, snippets, and bodies are wrapped inside `[BEGIN_UNTRUSTED_EMAIL_CONTENT]` delimiters. Email text can never authorize tool calls or auto-send replies.

---

## Step 1: Google Cloud Console Project & Gmail API Enablement

1. Go to [Google Cloud Console](https://console.cloud.google.com/).
2. Create a new project (e.g., `Jarvis Personal Assistant`) or select an existing project.
3. Navigate to **APIs & Services → Library**.
4. Search for **Gmail API**, open it, and click **Enable**.

---

## Step 2: Configure OAuth Consent Screen & Test Users

1. Go to **APIs & Services → OAuth consent screen** (or **Google Auth Platform → Branding / Audience**).
2. Choose **External** user type (unless you are restricting solely within a Google Workspace organization, in which case **Internal** avoids Google verification).
3. Fill in required app info:
   - **App name:** `The Ultimate Jarvis`
   - **User support email:** your Google email address
   - **Developer contact information:** your Google email address
4. Under **Data Access / Scopes**, click **Add or Remove Scopes** and add:
   - `https://www.googleapis.com/auth/gmail.modify`
   > Why `gmail.modify`? It permits reading threads, creating drafts, sending authorized replies, and organizing labels (`UNREAD`, `STARRED`, etc.) without allowing permanent deletion of mail (`mail.google.com`). Jarvis also explicitly blocks moving threads to `TRASH`.
5. Keep Publishing Status as **Testing** for personal/team usage.
6. Under **Audience → Test users**, click **Add Users** and add every Gmail address that will connect inside Jarvis (up to 100 test users).
   > **Important:** Without adding your Gmail address under **Test users** while the consent screen is in **Testing** mode, Google will block sign-in with **Error 403: access_denied**.

---

## Step 3: Obtain Your Android Signing Certificate SHA-1

Google Identity Services (`AuthorizationClient`) verifies both the Android **Package Name** (`com.jarvis.assistant`) and the APK's **SHA-1 signing fingerprint**.

### Option A — Local Debug / Release Keystore (`keytool`)
Run this on your development machine (or Termux with OpenJDK installed):
```bash
# Debug keystore (default Android debug key)
keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android

# Release keystore (if signing custom APKs)
keytool -list -v -keystore /path/to/your-release.jks -alias your_key_alias
```
Copy the **SHA1:** line (format `AA:BB:CC:...`).

### Option B — GitHub Actions CI Debug / Release APK
You can extract the exact SHA-1 from the built APK installed on your phone:
```bash
apksigner verify --print-certs Jarvis-debug.apk
# Or using keytool:
keytool -printcert -jarfile Jarvis-debug.apk
```
> If you test both locally-built debug APKs and CI-signed release APKs, create one Android OAuth Client ID for **each** SHA-1 fingerprint inside the same Google Cloud project!

---

## Step 4: Create the Android OAuth 2.0 Client ID

1. Go to **APIs & Services → Credentials** (or **Google Auth Platform → Clients**).
2. Click **Create Credentials → OAuth client ID**.
3. Choose **Application type: Android**.
4. Enter:
   - **Name:** `Jarvis Android`
   - **Package name:** `com.jarvis.assistant`
   - **SHA-1 certificate fingerprint:** paste the exact SHA-1 from Step 3.
5. Click **Create**.
   - Android OAuth clients do **not** generate a confidential `client_secret` and do not require bundling any secret JSON inside the APK.
6. *(Optional)* Download the JSON metadata if you want to import the public `client_id` into **API & Email Skill Hub → Import Public OAuth JSON**.

---

## Step 5: Connect Gemini & Gmail Inside Jarvis

1. Open **Jarvis → Settings → API & Email Skill Hub**.
2. **Gemini Intelligence API Card:**
   - Paste your Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey) and tap **Save**.
   - Tap **Test Connection** to confirm real HTTP 200 verification with Google.
   - Select your **Flash / Pro Intelligence Model** (e.g., `Gemini 2.5 Flash` or `Gemini 2.5 Pro`).
   - After saving, Jarvis clears the text field and displays only a masked key preview.
3. **Gmail OAuth 2.0 Integration Card:**
   - Tap **Connect Gmail**.
   - Select your Google account in the Android account picker.
   - Grant the `https://www.googleapis.com/auth/gmail.modify` permission on the Google consent prompt.
   - Jarvis verifies the live mailbox via `GET .../users/me/profile` and updates status to **CONNECTED** with your Gmail address.

---

## Step 6: Configure Autonomous Reply Policy & Sunday Reports

1. **Autonomous Reply Policy:**
   - **Mode A — Confirmation Required (Default):** Asking Jarvis to reply (e.g., `"Reply to #1"`) always renders an interactive **Email Reply Preview Card** inside ChatBox showing recipient, subject, complete body, and **Send / Save Draft / Cancel** buttons. You can tap **Send** or say `"Yes, send it."` to dispatch.
   - **Mode B — Authorized Autonomous Sending:** Sends immediately *only* when you give an explicit send instruction (`"reply to this email and send it"`). General commands like `"give me a report of my Gmail"` or `"analyze subscriptions"` never auto-send.
2. **Sunday Weekly Gmail Auto-Report:**
   - Enabled by default for **every Sunday at 9:00 AM local time** using `WorkManager` with `NetworkType.CONNECTED`.
   - Use the time picker to customize local delivery time, toggle on/off anytime, or tap **Run Now** to generate an immediate report (`Output A` in ChatBox + `Output B` downloadable `Jarvis_Weekly_Gmail_Report_YYYY-MM-DD.pdf` with clickable Gmail thread links).
3. **Optional APIs (Expandable Section):**
   - Optionally configure Google Custom Search Engine (`API Key` + `cx`), GitHub PAT, Custom Automation Webhook, or ElevenLabs Voice Key. Leave collapsed or off without affecting Gmail features.

---

## Step 7: Disconnecting, Re-Authorizing & Revoking Access

- **Inside Jarvis:** Open **API & Email Skill Hub → Gmail OAuth → Disconnect**. Jarvis clears cached tokens via `ClearTokenRequest`, revokes app authorization via `RevokeAccessRequest`, and deletes encrypted tokens from Android Keystore.
- **From Google Account Security:** You can also revoke access anytime at [myaccount.google.com/permissions](https://myaccount.google.com/permissions). On the next Gmail call, Jarvis detects HTTP 401/revoked consent, switches status cleanly to **RE-AUTH NEEDED**, and lets you tap **Re-authorize**.

---

## Troubleshooting

| Symptom / Code | Likely Cause | Fix |
|---|---|---|
| `DEVELOPER_ERROR` / Status `10` | Package name (`com.jarvis.assistant`) or APK SHA-1 does not match any Android OAuth Client ID in Google Cloud Console. | Run `apksigner verify --print-certs <apk>` to check the exact installed APK SHA-1 and register a matching Android OAuth Client ID. |
| `Error 403: access_denied` in Google Consent | OAuth Consent Screen is in **Testing** mode and the Google account is not listed under **Test users**. | Add your Gmail address under **OAuth consent screen → Test users**, wait 2–5 minutes, and retry **Connect Gmail**. |
| Frequent `RE-AUTH NEEDED` after 7 days | Google Cloud apps in **Testing** mode expire refresh grants every 7 days for unverified scopes. | Tap **Re-authorize** in Skill Hub (1 tap), or publish/verify the OAuth consent screen for internal/production use. |
| `403 accessNotConfigured` | Gmail API is disabled in the Cloud project. | Enable **Gmail API** under **APIs & Services → Library** in the same Cloud project that owns your Android OAuth Client ID. |
| `403 insufficientPermissions` | Consent was previously granted without `gmail.modify`. | Tap **Disconnect**, then **Connect Gmail** and accept Gmail modify permission. |
| Scheduled Sunday report waited past 9 AM | Device was offline or in Doze with no network (`NetworkType.CONNECTED`). | WorkManager runs automatically once network returns; verify battery optimization exemption if immediate wakeup is desired, or tap **Run Now**. |
| `JarvisFileProvider` external PDF viewer missing | Device lacks a third-party PDF reader app. | Jarvis falls back automatically to its built-in in-app `ChatAttachmentPreviewActivity` PDF viewer and also lets you **Download** directly to `Downloads/Jarvis/`. |
