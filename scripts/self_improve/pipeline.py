"""Generation, repair and review, with the checks in the middle.

Everything the model writes is untrusted until it has passed every step, and nothing touches the disk until then.

Writing a new change, in two small steps (a weak model does one easy job at a time):

  locate files (model, or a plain keyword search if the model can not do it)
  step 1: the app code    ask -> parse -> apply IN MEMORY -> structure check -> guard -> reference check
  step 2: the unit test   same, on top of step 1, and it is shown the code that was actually written
  write to disk -> git diff -> (separate job, no secrets) compile + test -> independent review

Each ask has a ladder: SEARCH/REPLACE blocks first, then, if the model keeps getting the format wrong, numbered line edits.
If one model can not do it, the next model in the list gets the whole job.

Repairing a failed change is a different job and is kept strictly small: the model sees only the errors and the code around
them, may change only the files named there, and only a few lines, and the repaired result is checked from scratch again.
"""

from __future__ import annotations

import dataclasses
import os
import re
import subprocess
import tempfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable, Sequence

from . import edits as edits_mod
from . import guard, kotlin_check, prompts, refcheck
from .llm import BudgetExceeded, LlmClient, LlmError, lenient_json_object
from .rules import Rules

ROUNDS = {"blocks": 3, "lines": 3}
_MAP_PREFIXES = ("app/src/main/java/", "app/src/main/res/layout/", "app/src/main/res/values/strings")
_STOP = frozenset(
    "this that with from have should would could about into when then than where which while there their these those make made "
    "using used does done fix fixes fixed bug issue code file files class function method returns return value values small "
    "only also each other such more most some over under after before without within because change changes need needs "
    "wrong correct correctly currently instead add adds added remove removes".split()
)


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


@dataclass
class Plan:
    edit: list[str]
    tests: list[str]
    new_tests: list[str]
    reason: str = ""


@dataclass
class Ctx:
    root: Path
    proposal: Proposal
    rules: Rules
    llm: LlmClient
    index: refcheck.RepoIndex
    known_hosts: set[str]
    hint: str = ""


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


def head_text(root: Path, path: str) -> str | None:
    """The file as committed (``None`` when it does not exist there)."""
    proc = subprocess.run(["git", "-C", str(root), "show", f"HEAD:{path}"], capture_output=True)
    if proc.returncode != 0:
        return None
    return proc.stdout.decode("utf-8", errors="replace").replace("\r\n", "\n")


def apply_patch(root: Path, patch_text: str) -> list[str] | None:
    """Apply a patch to the working tree. Returns the paths it touched, or ``None`` if it does not apply cleanly."""
    try:
        changes = guard.parse_diff(patch_text)
    except guard.DiffError:
        return None
    if not changes:
        return None
    with tempfile.NamedTemporaryFile("w", suffix=".patch", delete=False, encoding="utf-8") as fh:
        fh.write(patch_text if patch_text.endswith("\n") else patch_text + "\n")
        name = fh.name
    try:
        if subprocess.run(["git", "-C", str(root), "apply", "--check", name], capture_output=True).returncode != 0:
            return None
        if subprocess.run(["git", "-C", str(root), "apply", name], capture_output=True).returncode != 0:
            return None
    finally:
        os.unlink(name)
    return [c.path for c in changes]


def reset_tree(root: Path) -> None:
    """Throw away every uncommitted change under app/src so a failed attempt leaves nothing behind."""
    git(root, "checkout", "-q", "HEAD", "--", "app", check=False)
    git(root, "clean", "-fdq", "--", "app/src", check=False)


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


def default_new_test(source_path: str) -> str:
    """Where a new test for a source file belongs, mirroring its package."""
    stem = source_path.rsplit("/", 1)[-1][:-3]
    folder = source_path.rsplit("/", 1)[0].replace("app/src/main/java/", "app/src/test/java/", 1)
    return f"{folder}/{stem}Test.kt"


# --------------------------------------------------------------------------------------------------------------
# Stage 1: locate (model first, keyword search as the safety net)
# --------------------------------------------------------------------------------------------------------------

def _words(text: str) -> set[str]:
    return {w.lower() for w in re.findall(r"[A-Za-z][A-Za-z0-9]{3,}", text)} - _STOP


def _camel_parts(stem: str) -> set[str]:
    return {p.lower() for p in re.findall(r"[A-Z][a-z0-9]+|[A-Z]+(?![a-z])|[a-z0-9]+", stem) if len(p) >= 3}


def heuristic_locate(root: Path, proposal: Proposal, rules: Rules, sources: list[str], tests: list[str]) -> Plan | None:
    """Pick files without any model: file names and words that the proposal mentions. Returns ``None`` when not confident."""
    text = " ".join([proposal.title, proposal.problem, proposal.plan])
    lower = text.lower()
    words = _words(text)
    scored: list[tuple[float, str]] = []
    for path in sources:
        if not path.endswith(".kt"):
            continue
        stem = path.rsplit("/", 1)[-1][:-3]
        score = 0.0
        if any(path == h or path.endswith(h) for h in proposal.files_hint):
            score += 20
        if len(stem) >= 4 and stem.lower() in lower:
            score += 12
        score += 2 * len(_camel_parts(stem) & words)
        try:
            body = (root / path).read_text(encoding="utf-8", errors="ignore").lower()
        except OSError:
            continue
        score += min(sum(1 for w in words if w in body), 8) * 0.5
        if score > 0:
            scored.append((score, path))
    scored.sort(key=lambda x: (-x[0], x[1]))
    if not scored or scored[0][0] < 6:
        return None
    top = scored[0][0]
    edit = [p for s, p in scored if s >= max(6.0, 0.6 * top)][: rules.max_source_files]
    test_set = set(tests)
    chosen_tests = []
    for p in edit:
        candidate = default_new_test(p)
        if candidate in test_set:
            chosen_tests.append(candidate)
    new_tests = [] if chosen_tests else [default_new_test(edit[0])]
    return Plan(edit, chosen_tests, new_tests, "chosen by keyword search")


def _locate_data(reply: str) -> dict | None:
    try:
        return lenient_json_object(reply)
    except LlmError:
        pass
    found = list(dict.fromkeys(re.findall(r"app/src/[A-Za-z0-9_/.\-]+\.kt", reply)))
    if not found:
        return None
    return {"edit": [p for p in found if "/src/test/" not in p], "tests": [p for p in found if "/src/test/" in p], "new_tests": []}


def locate(ctx: Ctx, model: str) -> Plan:
    sources, tests = list_files(ctx.root, ctx.rules)
    source_set, test_set = set(sources), set(tests)
    messages = [
        {"role": "system", "content": prompts.LOCATE_SYSTEM},
        {"role": "user", "content": prompts.locate_user(ctx.proposal, ctx.rules, sources, tests)},
    ]
    problem = ""
    for _ in range(2):
        try:
            reply = ctx.llm.complete(messages, model=model, temperature=0.0, max_tokens=1200)
        except BudgetExceeded:
            raise
        except LlmError as exc:
            problem = str(exc)
            break
        data = _locate_data(reply)
        if data is None:
            problem = "the reply had no file paths"
            messages += [{"role": "assistant", "content": reply},
                         {"role": "user", "content": "Reply with ONE JSON object only, in the exact shape requested."}]
            continue

        def paths(key: str) -> list[str]:
            raw = data.get(key)
            return [p.strip() for p in raw if isinstance(p, str)] if isinstance(raw, list) else []

        edit = [p for p in dict.fromkeys(paths("edit")) if p in source_set][: ctx.rules.max_source_files]
        existing = [p for p in dict.fromkeys(paths("tests")) if p in test_set]
        new = [
            p for p in dict.fromkeys(paths("new_tests"))
            if p.startswith("app/src/test/java/") and p.endswith("Test.kt") and not (ctx.root / p).exists() and not ctx.rules.path_verdict(p)
        ]
        if edit:
            if not existing and not new:
                new = [default_new_test(edit[0])]
            return Plan(edit, existing, new, str(data.get("reason", ""))[:300])
        problem = "none of the chosen files exist in the list"
        messages += [{"role": "assistant", "content": reply},
                     {"role": "user", "content": problem + ". Choose again, only from the lists given."}]
    fallback = heuristic_locate(ctx.root, ctx.proposal, ctx.rules, sources, tests)
    if fallback:
        return fallback
    raise GenerationFailed(f"Could not decide which files to change: {problem or 'no file matched the description'}")


# --------------------------------------------------------------------------------------------------------------
# Checks on a candidate, before anything is written
# --------------------------------------------------------------------------------------------------------------

def disk_reader(root: Path) -> Callable[[str], str | None]:
    return lambda path: edits_mod._read(root, path)


def validate(
    ctx: Ctx,
    after: dict[str, str | None],
    base_of: Callable[[str], str | None],
    rules: Rules,
) -> list[str]:
    """Every problem with a candidate, as plain sentences the model can act on. Empty means it may be written."""
    changed = {p: t for p, t in after.items() if t != base_of(p)}
    if not changed:
        return ["The edits changed nothing."]
    problems: list[str] = []
    for path, text in changed.items():
        if text is not None:
            problems += [f"{path}: {p}" for p in kotlin_check.file_problems(path, text)]
    if problems:
        return problems  # later checks need code that is structurally sound
    changes = guard.changes_from_contents({p: base_of(p) for p in changed}, changed)
    problems += [str(v) for v in guard.check(changes, rules, ctx.root, ctx.known_hosts)]
    index = refcheck.RepoIndex(files=dict(ctx.index.files), import_roots=set(ctx.index.import_roots))
    index.rebuild()
    problems += [str(v) for v in refcheck.check_changes(changes, changed, index)]
    return problems


def _ask(
    ctx: Ctx,
    model: str,
    system: str,
    user_for: Callable[[str], str],
    overlay: dict[str, str | None] | None,
    rules: Rules,
    base_of: Callable[[str], str | None],
    extra: Callable[[dict[str, str | None]], list[str]] | None = None,
) -> dict[str, str | None]:
    """Ask until a candidate passes every check. Blocks first; numbered line edits if the model keeps slipping on the format."""
    last = "no reply"
    for mode in ("blocks", "lines"):
        messages = [{"role": "system", "content": system}, {"role": "user", "content": user_for(mode)}]
        for _ in range(ROUNDS[mode]):
            reply = ctx.llm.complete(messages, model=model, temperature=0.1 if mode == "blocks" else 0.0, max_tokens=8000)
            try:
                parsed = edits_mod.parse(reply)
                _before, after = edits_mod.apply_in_memory(ctx.root, parsed, overlay)
                problems = (extra(after) if extra else []) or validate(ctx, after, base_of, rules)
            except edits_mod.EditError as exc:
                problems = [str(exc)]
            if not problems:
                return after
            last = "\n".join(problems)
            messages += [{"role": "assistant", "content": reply}, {"role": "user", "content": prompts.feedback_user(last[:3500], mode)}]
    raise GenerationFailed("The model could not produce a change that passes the checks:\n" + last[:1500])


def _commit_to_disk(ctx: Ctx, after: dict[str, str | None]) -> list[str]:
    before = {p: edits_mod._read(ctx.root, p) for p in after}
    return edits_mod.write_files(ctx.root, before, after)


# --------------------------------------------------------------------------------------------------------------
# Writing a new change
# --------------------------------------------------------------------------------------------------------------

def _content(ctx: Ctx, path: str, overlay: dict[str, str | None] | None = None) -> str:
    if overlay and overlay.get(path) is not None:
        return overlay[path] or ""
    return _read_capped(ctx.root, path, ctx.rules.max_editable_file_bytes + 2000)


def _fresh(ctx: Ctx, plan: Plan, model: str) -> Generated:
    disk = disk_reader(ctx.root)
    no_tests_yet = dataclasses.replace(ctx.rules, require_tests=False)
    files = {p: _content(ctx, p) for p in plan.edit}
    after = _ask(
        ctx, model, prompts.SOURCE_SYSTEM,
        lambda mode: prompts.source_user(ctx.proposal, ctx.rules, files, mode, ctx.hint),
        None, no_tests_yet, disk,
    )
    changed = {p: t for p, t in after.items() if t is not None and t != disk(p)}
    needs_tests = any(p.startswith("app/src/main/") and p.endswith(".kt") for p in changed)
    if needs_tests and ctx.rules.require_tests:
        main_changed = [p for p in changed if p.startswith("app/src/main/") and p.endswith(".kt")]
        tests = {p: _content(ctx, p, after) for p in plan.tests}
        new_tests = list(plan.new_tests) or ([] if plan.tests else [default_new_test(main_changed[0])])
        shown = {p: changed[p] for p in main_changed}
        style = _pick_style_test(ctx.root, list_files(ctx.root, ctx.rules)[1], main_changed[0])
        after = _ask(
            ctx, model, prompts.TEST_SYSTEM,
            lambda mode: prompts.test_user(ctx.proposal, ctx.rules, shown, tests, style, new_tests, mode),
            after, ctx.rules, disk,
        )
    written = _commit_to_disk(ctx, after)
    patch = make_patch(ctx.root, written)
    if not patch.strip():
        raise GenerationFailed("The model's edits changed nothing.")
    return Generated(patch=patch, paths=written, notes=plan.reason)


# --------------------------------------------------------------------------------------------------------------
# Repairing a failed change: small, targeted, and checked from scratch again
# --------------------------------------------------------------------------------------------------------------

_LOCATION = re.compile(r"(app/src/[A-Za-z0-9_/.\-]+\.kt):(\d+)")
_FAILED_TEST = re.compile(r"^\s*((?:[a-z][A-Za-z0-9_]*\.)+[A-Z][A-Za-z0-9_]*)\.([A-Za-z0-9_`' ]+?):", re.MULTILINE)


def error_targets(errors: str, patch_text: str, root: Path) -> dict[str, set[int]]:
    """Which files and lines the failure points at. Falls back to the regions the earlier change touched."""
    out: dict[str, set[int]] = {}
    for m in _LOCATION.finditer(errors):
        if (root / m.group(1)).is_file():
            out.setdefault(m.group(1), set()).add(int(m.group(2)))
    for m in _FAILED_TEST.finditer(errors):
        rel = "app/src/test/java/" + m.group(1).replace(".", "/") + ".kt"
        target = root / rel
        if not target.is_file():
            continue
        lines = out.setdefault(rel, set())
        for n, line in enumerate(target.read_text(encoding="utf-8", errors="ignore").split("\n"), start=1):
            if re.search(r"\bfun\s+`?" + re.escape(m.group(2).strip()) + r"`?\s*\(", line):
                lines.add(n)
    if not out:
        try:
            for c in guard.parse_diff(patch_text):
                if (root / c.path).is_file():
                    out.setdefault(c.path, set()).update(n for n, _t in c.added)
        except guard.DiffError:
            pass
    return out


def excerpt(text: str, lines: set[int], mode: str, radius: int = 12, cap: int = 9000) -> str:
    """Only the code around the given lines, with the real line numbers when the model edits by line."""
    rows = text.split("\n")
    if not lines:
        lines = {1}
    spans: list[list[int]] = []
    for n in sorted(lines):
        lo, hi = max(1, n - radius), min(len(rows), n + radius)
        if spans and lo <= spans[-1][1] + 1:
            spans[-1][1] = max(spans[-1][1], hi)
        else:
            spans.append([lo, hi])
    out: list[str] = []
    for lo, hi in spans:
        out.append(f"--- lines {lo}-{hi} ---")
        for i in range(lo, hi + 1):
            out.append(f"{i:4d}| {rows[i - 1]}" if mode == "lines" else rows[i - 1])
    return "\n".join(out)[:cap]


def _repair(ctx: Ctx, models: Sequence[str], patch_text: str, errors: str) -> Generated | None:
    paths = apply_patch(ctx.root, patch_text)
    if paths is None:
        return None
    base_of = lambda p: head_text(ctx.root, p)  # noqa: E731 - the committed state, so checks cover the whole change
    targets = error_targets(errors, patch_text, ctx.root)
    allowed = set(targets) | set(paths)

    def scope(after: dict[str, str | None]) -> list[str]:
        now = {p: edits_mod._read(ctx.root, p) for p in after}
        moved = [p for p, t in after.items() if t != now[p]]
        if not moved:
            return ["The edits changed nothing."]
        problems = []
        for p in moved:
            is_new_test = now[p] is None and p.startswith("app/src/test/")
            if p not in allowed and not is_new_test:
                problems.append(f"{p}: this file is not named in the errors. Only edit: {', '.join(sorted(allowed)[:6])}.")
        delta = guard.changes_from_contents({p: now[p] for p in moved}, {p: after[p] for p in moved})
        size = sum(len(c.added) + len(c.removed) for c in delta)
        if size > ctx.rules.max_repair_lines:
            problems.append(f"A repair may change at most {ctx.rules.max_repair_lines} lines; this changes {size}. Fix only what failed.")
        return problems

    current = {p: _content(ctx, p) for p in targets}
    # The checks must see the whole change (earlier code and earlier tests), not only the lines the repair touches.
    whole_change = {p: edits_mod._read(ctx.root, p) for p in paths}

    def user_for(mode: str) -> str:
        windows = "\n\n".join(f"=== FILE: {p} (excerpt) ===\n{excerpt(current[p], lines, mode)}" for p, lines in targets.items())
        return prompts.repair_user(ctx.proposal, errors[:5000], windows, patch_text[:7000], mode)

    last = "no model could repair it"
    for model in models:
        try:
            after = _ask(ctx, model, prompts.REPAIR_SYSTEM, user_for, whole_change, ctx.rules, base_of, extra=scope)
        except GenerationFailed as exc:
            last = str(exc)
            continue
        except BudgetExceeded:
            raise
        except LlmError as exc:
            last = str(exc)
            continue
        written = _commit_to_disk(ctx, after)
        everything = sorted(set(paths) | set(written))
        return Generated(patch=make_patch(ctx.root, everything), paths=everything, notes="repaired the failure")
    reset_tree(ctx.root)
    ctx.hint = f"A repair was tried and rejected: {last[:600]}"
    return None


# --------------------------------------------------------------------------------------------------------------
# Entry point
# --------------------------------------------------------------------------------------------------------------

def generate(
    root: Path,
    proposal: Proposal,
    rules: Rules,
    llm: LlmClient,
    models: "Sequence[str] | str",
    previous: tuple[str, str] | None = None,
) -> Generated:
    """Produce one attempt's change in ``root``'s working tree and return it as a patch.

    With ``previous`` (the earlier patch and what failed), the earlier change is restored and only the failure is repaired."""
    chain = [models] if isinstance(models, str) else [m for m in models if m]
    if not chain:
        raise GenerationFailed("No model is configured.")
    ctx = Ctx(root, proposal, rules, llm, refcheck.build_index(root), guard.scan_known_hosts(root))
    if previous:
        patch_text, errors = previous
        repaired = _repair(ctx, chain, patch_text, errors)
        if repaired:
            return repaired
        ctx.hint = (ctx.hint + "\n" if ctx.hint else "") + f"An earlier version failed with:\n{errors[:1500]}"
    last = "no model produced a change"
    for model in chain:
        try:
            plan = locate(ctx, model)
            return _fresh(ctx, plan, model)
        except BudgetExceeded:
            raise
        except (GenerationFailed, LlmError) as exc:
            last = str(exc)
            reset_tree(root)
    raise GenerationFailed(last)


# --------------------------------------------------------------------------------------------------------------
# Independent review
# --------------------------------------------------------------------------------------------------------------

_SCORE = re.compile(r"(?i)\bscore\b[^0-9\n]{0,14}(\d{1,2})(?:\s*/\s*10)?")


def parse_review(text: str) -> tuple[int, list[str], list[str]] | None:
    """Read a review from JSON, near-JSON or plain words. ``None`` when no score can be found at all."""
    data: dict = {}
    try:
        data = lenient_json_object(text)
    except LlmError:
        pass
    score = data.get("score")
    if isinstance(score, str):
        m = re.search(r"\d{1,2}", score)
        score = int(m.group(0)) if m else None
    if isinstance(score, float) and score == int(score):
        score = int(score)
    if score is None:
        m = _SCORE.search(text)
        score = int(m.group(1)) if m else None
    if isinstance(score, bool) or not isinstance(score, int) or not 0 <= score <= 10:
        return None

    def items(key: str) -> list[str]:
        raw = data.get(key)
        if isinstance(raw, list):
            return [x.strip()[:400] for x in raw if isinstance(x, str) and x.strip()]
        if isinstance(raw, str) and raw.strip() and raw.strip().lower() not in {"none", "n/a", "[]"}:
            return [raw.strip()[:400]]
        return []

    blocking = items("blocking")
    if not data:
        m = re.search(r"(?is)blocking[^\n]*\n((?:\s*[-*\d.]+[^\n]*\n?)+)", text)
        if m:
            blocking = [re.sub(r"^\s*[-*\d.]+\s*", "", ln).strip()[:400] for ln in m.group(1).splitlines() if ln.strip()]
            blocking = [b for b in blocking if b.lower() not in {"none", "n/a"}]
    return score, blocking, items("notes")


def review(root: Path, proposal: Proposal, rules: Rules, patch: str, llm: LlmClient, model: str, paths: list[str]) -> Review:
    context_parts = []
    for p in paths:
        if p.endswith(".kt") and (root / p).is_file():
            context_parts.append(f"--- {p} (after the change, shortened) ---\n{_read_capped(root, p, 12000)}")
    messages = [
        {"role": "system", "content": prompts.REVIEW_SYSTEM},
        {"role": "user", "content": prompts.review_user(proposal, rules, patch[:60000], "\n\n".join(context_parts)[:60000])},
    ]
    parsed = None
    reply = ""
    for attempt in range(2):
        try:
            reply = llm.complete(messages, model=model, temperature=0.0, max_tokens=1500)
        except BudgetExceeded:
            raise
        except LlmError as exc:
            return Review(0, [f"The review could not run ({exc})"], [], False)  # fail closed
        parsed = parse_review(reply)
        if parsed is not None:
            break
        if attempt == 0:
            messages += [{"role": "assistant", "content": reply}, {"role": "user", "content": prompts.REVIEW_RETRY}]
    if parsed is None:
        return Review(0, ["The review gave no readable score"], [], False)  # fail closed
    score, blocking, notes = parsed
    return Review(score, blocking, notes, score >= rules.min_review_score and not blocking)
