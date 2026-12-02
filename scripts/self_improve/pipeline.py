"""Generation and review, with the guard in the middle.

Order of events for one attempt (all model output is untrusted until it has passed every step):

  locate files -> model writes edit blocks -> parse -> apply IN MEMORY -> structure check -> guard -> write to disk
  -> git diff -> (separate job, no secrets) build + unit tests -> independent review

Any rejection before the write is sent back to the model together with the exact reason, a few times, which fixes most
slips without spending a build.
"""

from __future__ import annotations

import os
import subprocess
from dataclasses import dataclass, field
from pathlib import Path

from . import edits as edits_mod
from . import guard, kotlin_check, prompts
from .llm import LlmClient, LlmError, extract_json_object
from .rules import Rules

MAX_FORMAT_ROUNDS = 4
_SOURCE_SUFFIXES = (".kt",)
_MAP_PREFIXES = ("app/src/main/java/", "app/src/main/res/layout/", "app/src/main/res/values/strings")


class GenerationFailed(Exception):
    """No acceptable change could be produced. The run reports this reason to the owner."""


@dataclass
class Proposal:
    id: str
    title: str
    problem: str
    plan: str
    risk: str = "low"
    files_hint: list[str] = field(default_factory=list)

    @staticmethod
    def from_json(data: dict) -> "Proposal":
        def text(key: str, limit: int) -> str:
            value = data.get(key)
            return value.strip()[:limit] if isinstance(value, str) else ""

        hints = data.get("files_hint")
        return Proposal(
            id=text("id", 64),
            title=text("title", 160),
            problem=text("problem", 4000),
            plan=text("plan", 6000),
            risk=text("risk", 12) or "low",
            files_hint=[h.strip()[:200] for h in hints if isinstance(h, str)][:12] if isinstance(hints, list) else [],
        )


@dataclass
class Generated:
    patch: str
    paths: list[str]
    notes: str = ""


@dataclass
class Review:
    score: int
    blocking: list[str]
    notes: list[str]
    passed: bool


# --------------------------------------------------------------------------------------------------------------
# Git helpers
# --------------------------------------------------------------------------------------------------------------

def git(root: Path, *args: str, check: bool = True) -> str:
    proc = subprocess.run(
        ["git", "-c", "core.quotepath=false", "-C", str(root), *args],
        capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    if check and proc.returncode != 0:
        raise RuntimeError(f"git {' '.join(args[:2])} failed: {proc.stderr.strip()[:400]}")
    return proc.stdout


def make_patch(root: Path, paths: list[str]) -> str:
    """A plain unified diff of the given paths against HEAD, including files that are new."""
    if not paths:
        return ""
    git(root, "add", "-N", "--", *paths, check=False)
    return git(root, "diff", "--no-color", "--no-ext-diff", "--src-prefix=a/", "--dst-prefix=b/", "-U3", "HEAD", "--", *paths)


# --------------------------------------------------------------------------------------------------------------
# Context
# --------------------------------------------------------------------------------------------------------------

def list_files(root: Path, rules: Rules) -> tuple[list[str], list[str]]:
    """(editable source/resource files, existing test files). Protected, oversized or non-allowed files are never shown."""
    sources: list[str] = []
    tests: list[str] = []
    base = root / "app" / "src"
    for dirpath, _dirs, files in os.walk(base):
        for name in files:
            full = Path(dirpath) / name
            rel = full.relative_to(root).as_posix()
            if rules.is_test_path(rel):
                if rel.endswith(".kt") and rules.path_verdict(rel) is None:
                    tests.append(rel)
                continue
            if not rel.startswith(_MAP_PREFIXES) or rules.path_verdict(rel) is not None:
                continue
            try:
                if full.stat().st_size > rules.max_editable_file_bytes:
                    continue
            except OSError:
                continue
            sources.append(rel)
    return sorted(sources), sorted(tests)


def _read_capped(root: Path, rel: str, cap: int) -> str:
    text = (root / rel).read_bytes().decode("utf-8", errors="replace").replace("\r\n", "\n")
    if len(text) <= cap:
        return text
    return text[:cap] + "\n/* [file shortened for length: only edit inside the part you can see] */\n"


def _pick_style_test(root: Path, tests: list[str], near: str | None) -> tuple[str, str] | None:
    if not tests:
        return None
    chosen = None
    if near:
        stem = near.replace("app/src/main/java/", "app/src/test/java/").rsplit("/", 1)[0]
        for t in tests:
            if t.startswith(stem + "/"):
                chosen = t
                break
    chosen = chosen or tests[0]
    return chosen, _read_capped(root, chosen, 5000)


# --------------------------------------------------------------------------------------------------------------
# Stage 1: locate
# --------------------------------------------------------------------------------------------------------------

@dataclass
class Plan:
    edit: list[str]
    tests: list[str]
    new_tests: list[str]
    reason: str = ""


def locate(root: Path, proposal: Proposal, rules: Rules, llm: LlmClient, model: str) -> Plan:
    sources, tests = list_files(root, rules)
    source_set, test_set = set(sources), set(tests)
    messages = [
        {"role": "system", "content": prompts.LOCATE_SYSTEM},
        {"role": "user", "content": prompts.locate_user(proposal, rules, sources, tests)},
    ]
    last_problem = ""
    for _ in range(3):
        reply = llm.complete(messages, model=model, temperature=0.0, max_tokens=1200)
        try:
            data = extract_json_object(reply)
        except LlmError as exc:
            last_problem = str(exc)
            messages += [{"role": "assistant", "content": reply},
                         {"role": "user", "content": "Reply with ONE JSON object only, in the exact shape requested."}]
            continue
        def paths(key: str) -> list[str]:
            raw = data.get(key)
            return [p.strip() for p in raw if isinstance(p, str)] if isinstance(raw, list) else []
        edit = list(dict.fromkeys(paths("edit")))
        existing_tests = list(dict.fromkeys(paths("tests")))
        new_tests = list(dict.fromkeys(paths("new_tests")))
        bad = [p for p in edit if p not in source_set] + [p for p in existing_tests if p not in test_set]
        for p in new_tests:
            if not (p.startswith("app/src/test/java/") and p.endswith("Test.kt")) or (root / p).exists() or rules.path_verdict(p):
                bad.append(p)
        if not edit:
            bad.append("(the edit list is empty)")
        if len(edit) > rules.max_source_files:
            bad.append(f"(too many files: the limit is {rules.max_source_files})")
        if not bad:
            return Plan(edit, existing_tests, new_tests, str(data.get("reason", ""))[:300])
        last_problem = "These choices are not allowed or do not exist: " + ", ".join(bad[:10])
        messages += [{"role": "assistant", "content": reply},
                     {"role": "user", "content": last_problem + "\nChoose again, only from the lists given."}]
    raise GenerationFailed(f"Could not decide which files to change: {last_problem}")


# --------------------------------------------------------------------------------------------------------------
# Stage 2: write, validate, apply
# --------------------------------------------------------------------------------------------------------------

def _check_candidate(root: Path, rules: Rules, before: dict, after: dict, known_hosts: set[str]) -> list[str]:
    problems: list[str] = []
    for path, text in after.items():
        if text is not None and text != before.get(path):
            for p in kotlin_check.file_problems(path, text):
                problems.append(f"{path}: {p}")
    changes = guard.changes_from_contents(before, after)
    problems += [str(v) for v in guard.check(changes, rules, root, known_hosts)]
    return problems


def generate(
    root: Path,
    proposal: Proposal,
    rules: Rules,
    llm: LlmClient,
    model: str,
    previous: tuple[str, str] | None = None,
) -> Generated:
    """Write one attempt's change into ``root``'s working tree and return it as a patch."""
    plan = locate(root, proposal, rules, llm, model)
    files = {p: _read_capped(root, p, rules.max_editable_file_bytes + 2000) for p in plan.edit + plan.tests}
    style = _pick_style_test(root, list_files(root, rules)[1], plan.edit[0] if plan.edit else None)
    known_hosts = guard.scan_known_hosts(root)

    messages = [
        {"role": "system", "content": prompts.WRITE_SYSTEM},
        {"role": "user", "content": prompts.write_user(proposal, rules, files, style, plan.new_tests, previous)},
    ]
    problem = "no reply"
    for _round in range(MAX_FORMAT_ROUNDS):
        reply = llm.complete(messages, model=model, temperature=0.1, max_tokens=8000)
        try:
            parsed = edits_mod.parse(reply)
            before, after = edits_mod.apply_in_memory(root, parsed)
            found = _check_candidate(root, rules, before, after, known_hosts)
            problem = "\n".join(found)
        except edits_mod.EditError as exc:
            found, problem = [str(exc)], str(exc)
        if not found:
            written = edits_mod.write_files(root, before, after)
            patch = make_patch(root, written)
            if not patch.strip():
                raise GenerationFailed("The model's edits changed nothing.")
            return Generated(patch=patch, paths=written, notes=plan.reason)
        messages += [{"role": "assistant", "content": reply}, {"role": "user", "content": prompts.feedback_user(problem)}]
    raise GenerationFailed("The model could not produce a change that passes the checks:\n" + problem[:1500])


# --------------------------------------------------------------------------------------------------------------
# Stage 3: independent review
# --------------------------------------------------------------------------------------------------------------

def review(root: Path, proposal: Proposal, rules: Rules, patch: str, llm: LlmClient, model: str, paths: list[str]) -> Review:
    context_parts = []
    for p in paths:
        if p.endswith(".kt") and (root / p).is_file():
            context_parts.append(f"--- {p} (after the change, shortened) ---\n{_read_capped(root, p, 12000)}")
    messages = [
        {"role": "system", "content": prompts.REVIEW_SYSTEM},
        {"role": "user", "content": prompts.review_user(proposal, rules, patch[:60000], "\n\n".join(context_parts)[:60000])},
    ]
    try:
        data = extract_json_object(llm.complete(messages, model=model, temperature=0.0, max_tokens=1500))
    except LlmError as exc:
        return Review(0, [f"The review could not be read ({exc})"], [], False)  # fail closed
    score = data.get("score")
    blocking = [b.strip()[:400] for b in data.get("blocking", []) if isinstance(b, str) and b.strip()] if isinstance(data.get("blocking"), list) else []
    notes = [n.strip()[:300] for n in data.get("notes", []) if isinstance(n, str) and n.strip()] if isinstance(data.get("notes"), list) else []
    if isinstance(score, bool) or not isinstance(score, int) or not 0 <= score <= 10:
        return Review(0, blocking + ["The review gave no valid score"], notes, False)
    passed = score >= rules.min_review_score and not blocking
    return Review(score, blocking, notes, passed)
