import crypto from "node:crypto";

interface ServiceAccount {
  client_email: string;
  private_key: string;
  project_id?: string;
}

const GOOGLE_OAUTH_TOKEN_URL = "https://oauth2.googleapis.com/token";

let cachedToken: { token: string; expiresAtMs: number } | null = null;
let inflightRefresh: Promise<string | null> | null = null;

function base64Url(input: string | Uint8Array): string {
  const buf = typeof input === "string" ? Buffer.from(input, "utf8") : Buffer.from(input);
  return buf
    .toString("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
}

function parseServiceAccount(): ServiceAccount | null {
  const raw = process.env.FCM_SERVICE_ACCOUNT_JSON?.trim();
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as ServiceAccount;
    if (!parsed.client_email || !parsed.private_key) return null;
    // Normalize escaped newlines frequently produced by env var stores.
    parsed.private_key = parsed.private_key.replace(/\\n/g, "\n");
    return parsed;
  } catch {
    return null;
  }
}

async function fetchAccessToken(sa: ServiceAccount): Promise<string | null> {
  const nowSec = Math.floor(Date.now() / 1000);
  const header = base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64Url(
    JSON.stringify({
      iss: sa.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: GOOGLE_OAUTH_TOKEN_URL,
      iat: nowSec,
      exp: nowSec + 3600,
    }),
  );
  const signer = crypto.createSign("RSA-SHA256");
  signer.update(`${header}.${claim}`);
  const signature = base64Url(signer.sign(sa.private_key));
  const assertion = `${header}.${claim}.${signature}`;

  const resp = await fetch(GOOGLE_OAUTH_TOKEN_URL, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    signal: AbortSignal.timeout(10_000),
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!resp.ok) return null;
  const data = (await resp.json()) as { access_token?: string; expires_in?: number };
  if (!data.access_token) return null;
  cachedToken = {
    token: data.access_token,
    expiresAtMs: Date.now() + (data.expires_in ?? 3600) * 1000,
  };
  return cachedToken.token;
}

async function getAccessToken(sa: ServiceAccount): Promise<string | null> {
  if (cachedToken && Date.now() < cachedToken.expiresAtMs - 60_000) {
    return cachedToken.token;
  }
  if (!inflightRefresh) {
    inflightRefresh = fetchAccessToken(sa).finally(() => {
      inflightRefresh = null;
    });
  }
  return inflightRefresh;
}

/** Sends a cloud-to-device FCM HTTP v1 notification if configured; otherwise no-ops gracefully. */
export async function sendFcmNotification(params: {
  deviceToken: string;
  title: string;
  body: string;
  data?: Record<string, string>;
}): Promise<{ sent: boolean; skipped?: boolean; unregistered?: boolean; error?: string }> {
  const sa = parseServiceAccount();
  const projectId = process.env.FCM_PROJECT_ID?.trim() || sa?.project_id;
  if (!sa || !projectId) {
    return { sent: false, skipped: true };
  }
  try {
    const accessToken = await getAccessToken(sa);
    if (!accessToken) return { sent: false, error: "fcm_oauth_failed" };

    const resp = await fetch(
      `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/messages:send`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${accessToken}`,
          "Content-Type": "application/json",
        },
        signal: AbortSignal.timeout(10_000),
        body: JSON.stringify({
          message: {
            token: params.deviceToken,
            notification: {
              title: params.title.slice(0, 100),
              body: params.body.slice(0, 240),
            },
            data: params.data ?? {},
            android: {
              priority: "HIGH",
              notification: { channel_id: "jarvis_needs_attention" },
            },
          },
        }),
      },
    );
    if (resp.ok) return { sent: true };
    const text = await resp.text().catch(() => "");
    const unregistered = resp.status === 404 || text.includes("UNREGISTERED");
    return { sent: false, unregistered, error: `fcm_http_${resp.status}` };
  } catch {
    return { sent: false, error: "fcm_network_error" };
  }
}
