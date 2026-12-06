"""Loads and validates ``.jarvis/rules.yml``.

The rulebook fails closed: a missing key, a wrong type or a regular expression that does not compile raises
:class:`RulesError`, and the pipeline stops. Nothing here ever falls back to "allow".

A hard-coded floor of protected paths lives in this file. ``rules.yml`` can add to the deny list but can never
remove anything from the floor, so a typo in the rulebook can not unlock the pipeline, the workflows, the signing
keys or the self-improvement feature itself.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml

# Paths that no automatic change may ever touch, whatever rules.yml says.
MANDATORY_DENY: tuple[str, ...] = (
    ".github/**",
    ".jarvis/**",
    "scripts/**",
    "supabase/**",
    "gradle/**",
    "gradlew",
    "gradlew.bat",
    "*.gradle.kts",
    "**/*.gradle.kts",
    "gradle.properties",
    "local.properties",
    "local.properties.example",
    "**/AndroidManifest.xml",
    "app/proguard-rules.pro",
    "**/*.jks",
    "**/*.keystore",
    "**/*.p12",
    "**/*.pem",
    "**/google-services.json",
    "**/.env",
    "**/.env.*",
    "app/src/main/java/com/jarvis/assistant/selfimprove/**",
    "app/src/test/java/com/jarvis/assistant/selfimprove/**",
    "LICENSE",
)

_SCOPES = {"main", "test", "any"}
_BRANCH = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._/-]{0,98}$")
_EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


class RulesError(Exception):
    """The rulebook is missing, malformed or unsafe. The pipeline must stop."""


def glob_to_regex(pattern: str) -> "re.Pattern[str]":
    """Translate a path glob to a regex. ``*`` stays inside one folder, ``**`` crosses folders, ``?`` is one char."""
    out: list[str] = []
    i, n = 0, len(pattern)
    while i < n:
        c = pattern[i]
        if c == "*":
            if pattern[i : i + 2] == "**":
                i += 2
                if pattern[i : i + 1] == "/":
                    i += 1
                    out.append("(?:.*/)?")
                else:
                    out.append(".*")
                continue
            out.append("[^/]*")
        elif c == "?":
            out.append("[^/]")
        else:
            out.append(re.escape(c))
        i += 1
    return re.compile("^" + "".join(out) + "$")


def matches_any(path: str, patterns: "list[re.Pattern[str]]") -> bool:
    return any(p.match(path) for p in patterns)


@dataclass(frozen=True)
class CodeRule:
    id: str
    scope: str
    pattern: "re.Pattern[str]"
    message: str


@dataclass(frozen=True)
class Rules:
    owner_email: str
    base_branch: str
    work_branch_prefix: str
    merge_mode: str
    manual_merges_first: int
    max_attempts: int
    max_source_files: int
    max_test_files: int
    max_changed_lines: int
    max_removed_lines: int
    max_editable_file_bytes: int
    max_llm_calls_per_attempt: int
    max_repair_lines: int
    max_llm_input_chars_per_attempt: int
    llm_timeout_seconds: int
    require_tests: bool
    min_review_score: int
    forbid_deleting_files: bool
    forbid_removing_tests: bool
    allow_globs: tuple[str, ...]
    deny_globs: tuple[str, ...]
    allowed_hosts: frozenset[str]
    code_rules: tuple[CodeRule, ...]
    _allow: "list[re.Pattern[str]]" = field(default_factory=list, repr=False, compare=False)
    _deny: "list[re.Pattern[str]]" = field(default_factory=list, repr=False, compare=False)

    def path_verdict(self, path: str) -> str | None:
        """Return ``None`` when the path may be changed, otherwise a short reason it may not."""
        if not path or path.startswith("/") or ".." in path.split("/") or "\\" in path:
            return "unsafe path"
        if matches_any(path, self._deny):
            return "protected path"
        if not matches_any(path, self._allow):
            return "outside the allowed areas"
        return None

    def is_test_path(self, path: str) -> bool:
        return path.startswith("app/src/test/")


def _require(cond: bool, message: str) -> None:
    if not cond:
        raise RulesError(message)


def _section(data: dict[str, Any], key: str) -> dict[str, Any]:
    value = data.get(key)
    _require(isinstance(value, dict), f"rules.yml: '{key}' must be a section")
    return value


def _int(section: dict[str, Any], key: str, lo: int, hi: int, where: str) -> int:
    value = section.get(key)
    _require(isinstance(value, int) and not isinstance(value, bool), f"rules.yml: {where}.{key} must be a whole number")
    _require(lo <= value <= hi, f"rules.yml: {where}.{key} must be between {lo} and {hi}")
    return value


def _bool(section: dict[str, Any], key: str, where: str) -> bool:
    value = section.get(key)
    _require(isinstance(value, bool), f"rules.yml: {where}.{key} must be true or false")
    return value


def _str_list(section: dict[str, Any], key: str, where: str, allow_empty: bool = False) -> list[str]:
    value = section.get(key)
    _require(isinstance(value, list), f"rules.yml: {where}.{key} must be a list")
    _require(all(isinstance(v, str) and v.strip() for v in value), f"rules.yml: {where}.{key} must contain only text")
    _require(allow_empty or len(value) > 0, f"rules.yml: {where}.{key} must not be empty")
    return [v.strip() for v in value]


def parse(text: str) -> Rules:
    try:
        data = yaml.safe_load(text)
    except yaml.YAMLError as exc:  # pragma: no cover - message text varies by libyaml version
        raise RulesError(f"rules.yml is not valid YAML: {exc}") from exc
    _require(isinstance(data, dict), "rules.yml must contain a mapping")
    _require(data.get("version") == 1, "rules.yml: unsupported version (expected 1)")

    owner = _section(data, "owner")
    email = owner.get("email")
    _require(isinstance(email, str) and _EMAIL.match(email.strip()) is not None, "rules.yml: owner.email is missing or invalid")

    git = _section(data, "git")
    base = git.get("base_branch")
    prefix = git.get("work_branch_prefix")
    _require(isinstance(base, str) and _BRANCH.match(base) is not None, "rules.yml: git.base_branch is invalid")
    _require(base.lower() not in {"main", "master"}, "rules.yml: git.base_branch must not be main or master")
    _require(isinstance(prefix, str) and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*/", prefix) is not None,
             "rules.yml: git.work_branch_prefix must look like 'jarvis-auto/'")

    merge = _section(data, "merge")
    mode = merge.get("mode")
    _require(mode in {"auto", "pr"}, "rules.yml: merge.mode must be 'auto' or 'pr'")
    manual_first = _int(merge, "manual_merges_first", 0, 1000, "merge")

    lim = _section(data, "limits")
    qual = _section(data, "quality")
    paths = _section(data, "paths")

    allow = _str_list(paths, "allow", "paths")
    deny = _str_list(paths, "deny", "paths", allow_empty=True)
    for g in allow + deny:
        _require(not g.startswith("/") and ".." not in g.split("/"), f"rules.yml: unsafe path pattern '{g}'")
    deny_all = tuple(dict.fromkeys(list(MANDATORY_DENY) + deny))

    hosts = data.get("allowed_hosts", [])
    _require(isinstance(hosts, list) and all(isinstance(h, str) for h in hosts), "rules.yml: allowed_hosts must be a list of text")

    raw_rules = data.get("code_rules")
    _require(isinstance(raw_rules, list) and raw_rules, "rules.yml: code_rules must be a non-empty list")
    code_rules: list[CodeRule] = []
    seen: set[str] = set()
    for entry in raw_rules:
        _require(isinstance(entry, dict), "rules.yml: every code_rules entry must be a mapping")
        rid, scope, pat, msg = entry.get("id"), entry.get("scope"), entry.get("pattern"), entry.get("message")
        _require(isinstance(rid, str) and rid and rid not in seen, f"rules.yml: code rule id '{rid}' is missing or repeated")
        _require(scope in _SCOPES, f"rules.yml: code rule '{rid}' scope must be main, test or any")
        _require(isinstance(pat, str) and pat, f"rules.yml: code rule '{rid}' needs a pattern")
        _require(isinstance(msg, str) and msg, f"rules.yml: code rule '{rid}' needs a message")
        try:
            compiled = re.compile(pat)
        except re.error as exc:
            raise RulesError(f"rules.yml: code rule '{rid}' has an invalid pattern: {exc}") from exc
        seen.add(rid)
        code_rules.append(CodeRule(rid, scope, compiled, msg))

    return Rules(
        owner_email=email.strip().lower(),
        base_branch=base,
        work_branch_prefix=prefix,
        merge_mode=mode,
        manual_merges_first=manual_first,
        max_attempts=_int(lim, "max_attempts", 1, 5, "limits"),
        max_source_files=_int(lim, "max_source_files", 1, 10, "limits"),
        max_test_files=_int(lim, "max_test_files", 1, 10, "limits"),
        max_changed_lines=_int(lim, "max_changed_lines", 10, 2000, "limits"),
        max_removed_lines=_int(lim, "max_removed_lines", 0, 2000, "limits"),
        max_editable_file_bytes=_int(lim, "max_editable_file_bytes", 1000, 400_000, "limits"),
        max_llm_calls_per_attempt=_int(lim, "max_llm_calls_per_attempt", 2, 80, "limits"),
        max_repair_lines=_int(lim, "max_repair_lines", 5, 400, "limits"),
        max_llm_input_chars_per_attempt=_int(lim, "max_llm_input_chars_per_attempt", 10_000, 5_000_000, "limits"),
        llm_timeout_seconds=_int(lim, "llm_timeout_seconds", 20, 900, "limits"),
        require_tests=_bool(qual, "require_tests", "quality"),
        min_review_score=_int(qual, "min_review_score", 1, 10, "quality"),
        forbid_deleting_files=_bool(qual, "forbid_deleting_files", "quality"),
        forbid_removing_tests=_bool(qual, "forbid_removing_tests", "quality"),
        allow_globs=tuple(allow),
        deny_globs=deny_all,
        allowed_hosts=frozenset(h.strip().lower() for h in hosts if h.strip()),
        code_rules=tuple(code_rules),
        _allow=[glob_to_regex(g) for g in allow],
        _deny=[glob_to_regex(g) for g in deny_all],
    )


def load(path: str | Path) -> Rules:
    p = Path(path)
    if not p.is_file():
        raise RulesError(f"rules file not found: {p}")
    return parse(p.read_text(encoding="utf-8"))
