# Security Policy

## Reporting a vulnerability

Please do not open a public issue for a security problem. Use **GitHub → Security → Report a vulnerability** on this repository (private advisory), and include the steps to reproduce, the affected version and the impact. You will get a reply as soon as the developer, DeveloperSukant, can review it.

## Handling of secrets

- API keys, tokens, signing keys and passwords are never committed. Provide them through local `local.properties`, environment variables or GitHub Actions secrets.
- If a secret is ever pasted into a chat, an issue or a commit, treat it as leaked: revoke it immediately and create a new one.
- Provider keys inside the app are kept in Android encrypted preferences.

## Data and permissions

- Account data and synced skills are stored per user in Supabase with Row Level Security, so one account cannot read another's rows.
- Screen capture, accessibility automation, microphone and other sensitive features run only after explicit Android permission from the user.
- Guest Mode never forces sign-in.

## Supported version

Security fixes are made on the latest release only.
