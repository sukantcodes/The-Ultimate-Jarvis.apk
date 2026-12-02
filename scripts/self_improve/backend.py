"""Talks to the ``self-improve`` Supabase Edge Function from inside a GitHub Actions run.

Authentication is the run's own short-lived GitHub OIDC token (the same scheme ``ota-publish`` uses), so no long-lived
secret for Supabase lives in GitHub. The function checks which workflow file, branch, repository and actor produced
the token before it answers anything.
"""

from __future__ import annotations

import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_FUNCTION_URL = "https://yeggjbjcoaaoqntqyjdv.supabase.co/functions/v1/self-improve"


class BackendError(Exception):
    def __init__(self, message: str, status: int = 0) -> None:
        super().__init__(message)
        self.status = status


def _http(req: urllib.request.Request, timeout: int = 30) -> tuple[int, dict]:
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as exc:
        try:
            body = json.loads(exc.read().decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            body = {}
        return exc.code, body if isinstance(body, dict) else {}


def oidc_token(audience: str) -> str:
    url = os.environ.get("ACTIONS_ID_TOKEN_REQUEST_URL")
    bearer = os.environ.get("ACTIONS_ID_TOKEN_REQUEST_TOKEN")
    if not url or not bearer:
        raise BackendError("GitHub OIDC is not available in this job (id-token: write is missing)")
    full = url + ("&" if "?" in url else "?") + urllib.parse.urlencode({"audience": audience})
    status, body = _http(urllib.request.Request(full, headers={"Authorization": "Bearer " + bearer}))
    token = body.get("value")
    if status != 200 or not isinstance(token, str) or not token:
        raise BackendError("could not get a GitHub OIDC token", status)
    # Hide it from the log even if something prints it by mistake.
    print(f"::add-mask::{token}")
    return token


def call(action: str, payload: dict | None = None, function_url: str | None = None, retries: int = 3) -> dict:
    url = function_url or os.environ.get("SELF_IMPROVE_FUNCTION_URL") or DEFAULT_FUNCTION_URL
    if not url.startswith("https://"):
        raise BackendError("the function address must be https")
    body = json.dumps({"action": action, **(payload or {})}).encode("utf-8")
    last_status = 0
    for attempt in range(retries):
        token = oidc_token(url)
        req = urllib.request.Request(
            url, data=body, method="POST",
            headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"},
        )
        status, data = _http(req)
        if status in (200, 201):
            return data
        last_status = status
        if status in (429, 500, 502, 503, 504):
            time.sleep(3 * (attempt + 1))
            continue
        raise BackendError(f"the backend refused '{action}': {data.get('error', 'unknown')}", status)
    raise BackendError(f"the backend did not answer '{action}' (HTTP {last_status})", last_status)
