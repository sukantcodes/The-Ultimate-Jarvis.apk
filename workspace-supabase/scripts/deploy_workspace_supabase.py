#!/usr/bin/env python3
"""Deploys workspace-supabase migrations and Edge Functions to the dedicated
"Jarvis WorkSpace OTA" Supabase project via the official Supabase Management API.

Designed specifically to work on Android Termux (as well as Linux/macOS/CI) without
requiring the Supabase CLI binary or altering the Node.js environment.

Usage:
  export SUPABASE_ACCESS_TOKEN=...
  python3 workspace-supabase/scripts/deploy_workspace_supabase.py --verify-only
  python3 workspace-supabase/scripts/deploy_workspace_supabase.py --deploy
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

EXPECTED_REF = "iytmispszoiueaxqbtrg"
EXPECTED_NAME = "Jarvis WorkSpace OTA"
EXPECTED_URL = f"https://{EXPECTED_REF}.supabase.co"
API_BASE = "https://api.supabase.com/v1"


def load_env_file(path: str) -> None:
    if not os.path.isfile(path):
        return
    with open(path, encoding="utf-8") as fh:
        for raw in fh:
            line = raw.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, val = line.split("=", 1)
            key = key.strip()
            val = val.strip().strip('"').strip("'")
            if key and val and key not in os.environ:
                os.environ[key] = val


def api_json(method: str, path: str, token: str, payload: dict | None = None) -> tuple[int, object]:
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/json",
        "User-Agent": "Jarvis-WorkSpace-Deploy/1.0",
    }
    data = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(f"{API_BASE}{path}", data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"Supabase Management API {method} {path} failed with HTTP {err.code}: {raw[:300]}") from err


def encode_multipart(fields: dict[str, str], files: list[tuple[str, str, bytes]]) -> tuple[bytes, str]:
    boundary = f"----JarvisBoundary{uuid.uuid4().hex}"
    chunks: list[bytes] = []
    for name, value in fields.items():
        chunks.append(f"--{boundary}\r\n".encode("utf-8"))
        chunks.append(f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode("utf-8"))
        chunks.append(value.encode("utf-8"))
        chunks.append(b"\r\n")
    for field_name, filename, content in files:
        chunks.append(f"--{boundary}\r\n".encode("utf-8"))
        chunks.append(
            f'Content-Disposition: form-data; name="{field_name}"; filename="{filename}"\r\n'
            f"Content-Type: application/typescript\r\n\r\n".encode("utf-8")
        )
        chunks.append(content)
        chunks.append(b"\r\n")
    chunks.append(f"--{boundary}--\r\n".encode("utf-8"))
    return b"".join(chunks), f"multipart/form-data; boundary={boundary}"


def verify_identity(token: str) -> dict:
    status, data = api_json("GET", f"/projects/{EXPECTED_REF}", token)
    if status != 200 or not isinstance(data, dict):
        raise RuntimeError(f"Unexpected project identity response (HTTP {status}).")
    ref = data.get("ref") or data.get("id")
    name = str(data.get("name", ""))
    if ref != EXPECTED_REF:
        raise RuntimeError(f"Project ref mismatch: expected {EXPECTED_REF}, got {ref}")
    if name.lower() != EXPECTED_NAME.lower():
        raise RuntimeError(f"Project name mismatch: expected '{EXPECTED_NAME}', got '{name}'")
    print(f"Verified target project: {name} (ref={ref}, region={data.get('region')}, status={data.get('status')})")
    return data


def apply_migrations(token: str, root: str) -> None:
    mig_dir = os.path.join(root, "migrations")
    files = sorted(glob.glob(os.path.join(mig_dir, "*.sql")))
    if not files:
        raise RuntimeError("No SQL migrations found.")
    for path in files:
        name = os.path.basename(path)
        with open(path, encoding="utf-8") as fh:
            sql = fh.read()
        status, _ = api_json("POST", f"/projects/{EXPECTED_REF}/database/query", token, {"query": sql})
        if status not in (200, 201):
            raise RuntimeError(f"Migration {name} failed with HTTP {status}")
        print(f"Applied migration: {name} (HTTP {status})")


def deploy_function(token: str, slug: str, func_dir: str, verify_jwt: bool) -> None:
    ts_files = sorted(
        f for f in os.listdir(func_dir) if f.endswith(".ts") and not f.endswith(".test.ts")
    )
    if "index.ts" not in ts_files:
        raise RuntimeError(f"Function {slug} is missing index.ts")
    metadata = json.dumps({
        "name": slug,
        "entrypoint_path": "index.ts",
        "verify_jwt": verify_jwt,
    })
    files_payload = []
    for fname in ts_files:
        with open(os.path.join(func_dir, fname), "rb") as fh:
            files_payload.append(("file", fname, fh.read()))
    body, content_type = encode_multipart({"metadata": metadata}, files_payload)
    req = urllib.request.Request(
        f"{API_BASE}/projects/{EXPECTED_REF}/functions/deploy?slug={slug}",
        data=body,
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": content_type,
            "Accept": "application/json",
            "User-Agent": "Jarvis-WorkSpace-Deploy/1.0",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            res = json.loads(resp.read().decode("utf-8"))
            print(f"Deployed Edge Function: {slug} (HTTP {resp.status}, version={res.get('version')}, verify_jwt={res.get('verify_jwt')})")
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"Deploy {slug} failed with HTTP {err.code}: {raw[:400]}") from err


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify & deploy workspace-supabase via Management API.")
    parser.add_argument("--verify-only", action="store_true", help="Run read-only project identity verification only.")
    parser.add_argument("--deploy", action="store_true", help="Verify identity, apply SQL migrations, and deploy Edge Functions.")
    args = parser.parse_args()

    ws_supa_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    load_env_file(os.path.join(ws_supa_root, ".env.local"))
    load_env_file(os.path.join(ws_supa_root, ".env"))

    token = os.environ.get("SUPABASE_ACCESS_TOKEN", "").strip()
    if not token:
        print("ERROR: SUPABASE_ACCESS_TOKEN is not set in environment or workspace-supabase/.env.local", file=sys.stderr)
        return 1

    verify_identity(token)
    if args.deploy and not args.verify_only:
        apply_migrations(token, ws_supa_root)
        deploy_function(token, "workspace-ota-updates", os.path.join(ws_supa_root, "functions", "workspace-ota-updates"), verify_jwt=False)
        deploy_function(token, "workspace-ota-publish", os.path.join(ws_supa_root, "functions", "workspace-ota-publish"), verify_jwt=False)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
