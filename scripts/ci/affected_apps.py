#!/usr/bin/env python3
"""Path-based CI/CD classifier for the dual-app Jarvis-WorkSpace branch.

Determines whether changed paths affect:
- `jarvis`: main assistant app (`com.jarvis.assistant`) in root `app/`
- `workspace`: independent JARVIS WorkSpace app (`ai.jarrvis`) in `workspace/`
- `workspace_supabase`: isolated WorkSpace OTA Supabase backend in `workspace-supabase/`

Scenarios enforced:
- A: Only WorkSpace files change -> workspace=true, jarvis=false
- B: Only JARVIS files change -> jarvis=true, workspace=false
- C: Both JARVIS & WorkSpace files change -> jarvis=true, workspace=true
- D: Shared CI/build infrastructure changes (`scripts/ci/**`, `.github/actions/**`) -> jarvis=true, workspace=true
- WorkSpace Supabase backend (`workspace-supabase/**`) -> workspace_supabase=true, jarvis=false
- Docs-only at repo root (`*.md`, `docs/**`) -> jarvis=false, workspace=false, workspace_supabase=false
  (Note: Markdown/docs inside `workspace/extension_docs/`, `workspace/mini_app_docs/`, or `workspace/CHANGELOG.md`
   are packaged into the WorkSpace APK and DO trigger WorkSpace builds.)
"""
from __future__ import annotations

import argparse
import json
import sys
from dataclasses import dataclass
from typing import Iterable, List


SHARED_PREFIXES = (
    "scripts/ci/",
    ".github/actions/",
)

IGNORED_EXACT = {
    ".gitignore",
    "LICENSE",
    "NOTICE",
}


def _normalize(path: str) -> str:
    p = path.strip().replace("\\", "/")
    while p.startswith("./"):
        p = p[2:]
    return p


def _is_root_ignored_doc(path: str) -> bool:
    if path in IGNORED_EXACT:
        return True
    if "/" not in path and path.lower().endswith(".md"):
        return True
    if path.startswith("docs/"):
        return True
    return False


def _is_shared(path: str) -> bool:
    return any(path.startswith(prefix) for prefix in SHARED_PREFIXES)


def _is_workspace(path: str) -> bool:
    return path.startswith("workspace/") or path == ".github/workflows/workspace-ci.yml"


def _is_workspace_supabase(path: str) -> bool:
    return path.startswith("workspace-supabase/")


@dataclass(frozen=True)
class ClassificationResult:
    jarvis: bool
    workspace: bool
    workspace_supabase: bool
    jarvis_paths: List[str]
    workspace_paths: List[str]
    workspace_supabase_paths: List[str]
    shared_paths: List[str]
    ignored_paths: List[str]

    def to_dict(self) -> dict:
        return {
            "jarvis": self.jarvis,
            "workspace": self.workspace,
            "workspace_supabase": self.workspace_supabase,
            "jarvis_paths": self.jarvis_paths,
            "workspace_paths": self.workspace_paths,
            "workspace_supabase_paths": self.workspace_supabase_paths,
            "shared_paths": self.shared_paths,
            "ignored_paths": self.ignored_paths,
        }


def classify_paths(paths: Iterable[str]) -> ClassificationResult:
    jarvis_paths: List[str] = []
    workspace_paths: List[str] = []
    workspace_supabase_paths: List[str] = []
    shared_paths: List[str] = []
    ignored_paths: List[str] = []

    for raw in paths:
        path = _normalize(raw)
        if not path:
            continue
        if _is_shared(path):
            shared_paths.append(path)
            jarvis_paths.append(path)
            workspace_paths.append(path)
        elif _is_root_ignored_doc(path):
            ignored_paths.append(path)
        elif _is_workspace_supabase(path):
            workspace_supabase_paths.append(path)
        elif _is_workspace(path):
            workspace_paths.append(path)
        else:
            jarvis_paths.append(path)

    return ClassificationResult(
        jarvis=bool(jarvis_paths),
        workspace=bool(workspace_paths),
        workspace_supabase=bool(workspace_supabase_paths),
        jarvis_paths=jarvis_paths,
        workspace_paths=workspace_paths,
        workspace_supabase_paths=workspace_supabase_paths,
        shared_paths=shared_paths,
        ignored_paths=ignored_paths,
    )


def main(argv: List[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Classify changed paths for dual-app CI/CD.")
    parser.add_argument("--files-from", help="Read newline-separated changed paths from file (or '-' for stdin).")
    parser.add_argument("--files", nargs="*", default=[], help="Changed paths passed as arguments.")
    parser.add_argument("--github-output", help="Path to $GITHUB_OUTPUT file to append jarvis/workspace booleans.")
    args = parser.parse_args(argv)

    paths: List[str] = list(args.files)
    if args.files_from == "-":
        paths.extend(sys.stdin.read().splitlines())
    elif args.files_from:
        with open(args.files_from, encoding="utf-8") as fh:
            paths.extend(fh.read().splitlines())

    result = classify_paths(paths)
    if args.github_output:
        with open(args.github_output, "a", encoding="utf-8") as out:
            out.write(f"jarvis={'true' if result.jarvis else 'false'}\n")
            out.write(f"workspace={'true' if result.workspace else 'false'}\n")
            out.write(f"workspace_supabase={'true' if result.workspace_supabase else 'false'}\n")

    print(json.dumps(result.to_dict(), indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
