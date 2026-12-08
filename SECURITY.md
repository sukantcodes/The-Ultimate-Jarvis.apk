# Security Policy

## Reporting a vulnerability

Please do not open a public issue for a security problem. Use **GitHub → Security → Report a vulnerability** on this repository to send a private advisory. Include the steps to reproduce, the affected version and the impact. DeveloperSukant will review it as soon as possible.

## Handling of secrets

- API keys, tokens, signing keys and passwords are never committed. Provide them through a local `local.properties`, environment variables or GitHub Actions secrets.
- If a secret is ever pasted into a chat, an issue or a commit, treat it as leaked: revoke it immediately and create a new one.
- Provider credentials and unlock data inside the app use Android encrypted storage.

## Release integrity

Release builds require a dedicated signing keystore and a pinned SHA-256 certificate fingerprint, and the app checks its own signing identity at runtime.

## Permissions

Screen capture, accessibility automation and the microphone run only after explicit Android permission from the user. Guest Mode never forces sign-in.

## Supported version

Security fixes are made on the latest release only.
