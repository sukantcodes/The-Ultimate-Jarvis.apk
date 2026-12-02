"""The guard: reads a unified git diff and decides whether the rulebook allows it.

It never trusts the model. The same function runs once while the change is being written and again, from a
fresh checkout, right before anything is pushed, so a bug on the way can not slip a change past it.
"""

from __future__ import annotations

import difflib
import os
import re
from dataclasses import dataclass, field
from pathlib import Path

from .rules import Rules

_SAFE_PATH = re.compile(r"^[A-Za-z0-9._/+-]+$")
_HUNK = re.compile(r"^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@")
_URL_HOST = re.compile(r"https?://([A-Za-z0-9][A-Za-z0-9.-]*)", re.IGNORECASE)
_TEST_ANNOTATION = re.compile(r"@Test\b")
_CODE_SUFFIXES = (".kt", ".java", ".xml")


@dataclass
class FileChange:
    path: str
    old_path: str
    status: str = "modified"          # added | modified | deleted | renamed
    added: list[tuple[int, str]] = field(default_factory=list)
    removed: list[str] = field(default_factory=list)
    binary: bool = False
    mode_change: bool = False
    symlink: bool = False


@dataclass(frozen=True)
class Violation:
    code: str
    path: str
    message: str

    def __str__(self) -> str:
        where = f"{self.path}: " if self.path else ""
        return f"[{self.code}] {where}{self.message}"


class DiffError(Exception):
    """The diff text could not be understood. Treated as a rejection."""


# --------------------------------------------------------------------------------------------------------------
# Parsing
# --------------------------------------------------------------------------------------------------------------

def parse_diff(text: str) -> list[FileChange]:
    changes: list[FileChange] = []
    current: FileChange | None = None
    new_ln = 0
    in_hunk = False
    for raw in text.splitlines():
        if raw.startswith("diff --git "):
            in_hunk = False
            m = re.match(r"^diff --git a/(\S+) b/(\S+)$", raw)
            if not m:
                raise DiffError(f"unreadable diff header: {raw[:120]!r}")
            current = FileChange(path=m.group(2), old_path=m.group(1))
            changes.append(current)
            continue
        if current is None:
            continue
        hunk = _HUNK.match(raw)
        if hunk:
            in_hunk = True
            new_ln = int(hunk.group(2))
            continue
        if in_hunk:
            # Inside a hunk every line is content, even one that looks like a '--- ' or '+++ ' header.
            if raw.startswith("+"):
                current.added.append((new_ln, raw[1:]))
                new_ln += 1
            elif raw.startswith("-"):
                current.removed.append(raw[1:])
            elif raw.startswith("\\"):
                pass  # "\ No newline at end of file"
            else:
                new_ln += 1  # context line (a blank one may have lost its leading space)
            continue
        if raw.startswith("new file mode"):
            current.status = "added"
            if raw.split()[-1] == "120000":
                current.symlink = True
        elif raw.startswith("deleted file mode"):
            current.status = "deleted"
        elif raw.startswith(("old mode", "new mode")):
            current.mode_change = True
        elif raw.startswith(("rename from", "rename to")):
            current.status = "renamed"
        elif raw.startswith(("Binary files", "GIT binary patch")):
            current.binary = True
        elif raw.startswith("+++ "):
            target = raw[4:].strip()
            if target != "/dev/null" and target.startswith("b/"):
                current.path = target[2:]
        elif raw.startswith("--- "):
            source = raw[4:].strip()
            if source != "/dev/null" and source.startswith("a/"):
                current.old_path = source[2:]
    return changes


def changes_from_contents(old: dict[str, str | None], new: dict[str, str | None]) -> list[FileChange]:
    """Build the same structure from in-memory file contents (``None`` means the file does not exist)."""
    out: list[FileChange] = []
    for path in sorted(set(old) | set(new)):
        before, after = old.get(path), new.get(path)
        if before == after:
            continue
        ch = FileChange(path=path, old_path=path)
        if before is None:
            ch.status = "added"
        elif after is None:
            ch.status = "deleted"
        a = (before or "").splitlines()
        b = (after or "").splitlines()
        sm = difflib.SequenceMatcher(a=a, b=b, autojunk=False)
        for tag, i1, i2, j1, j2 in sm.get_opcodes():
            if tag in ("replace", "delete"):
                ch.removed.extend(a[i1:i2])
            if tag in ("replace", "insert"):
                for offset, line in enumerate(b[j1:j2]):
                    ch.added.append((j1 + offset + 1, line))
        out.append(ch)
    return out


# --------------------------------------------------------------------------------------------------------------
# Rules
# --------------------------------------------------------------------------------------------------------------

def scan_known_hosts(root: Path) -> set[str]:
    """Every web host already used by the app's own sources. A new host is only allowed if it is on the rulebook list."""
    hosts: set[str] = set()
    base = root / "app" / "src" / "main"
    if not base.is_dir():
        return hosts
    for dirpath, _dirs, files in os.walk(base):
        for name in files:
            if not name.endswith((".kt", ".xml", ".java", ".json", ".html")):
                continue
            try:
                data = (Path(dirpath) / name).read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            for m in _URL_HOST.finditer(data):
                hosts.add(m.group(1).lower().rstrip("."))
    return hosts


def check(
    changes: list[FileChange],
    rules: Rules,
    root: Path | None = None,
    known_hosts: set[str] | None = None,
) -> list[Violation]:
    """Return every rule the change breaks. An empty list means the rulebook allows it."""
    v: list[Violation] = []
    if not changes:
        return [Violation("empty", "", "The change is empty.")]

    source_files = [c for c in changes if c.path.startswith("app/src/main/") and c.path.endswith(".kt")]
    test_files = [c for c in changes if rules.is_test_path(c.path)]
    plain_source = [c for c in changes if not rules.is_test_path(c.path)]

    for c in changes:
        if not _SAFE_PATH.match(c.path) or "//" in c.path:
            v.append(Violation("unsafe-path", c.path, "Unusual characters in the file path."))
            continue
        if c.binary:
            v.append(Violation("binary", c.path, "Binary files are not allowed."))
        if c.symlink:
            v.append(Violation("symlink", c.path, "Symbolic links are not allowed."))
        if c.mode_change:
            v.append(Violation("mode-change", c.path, "File permission changes are not allowed."))
        if c.status == "renamed" or c.old_path != c.path:
            v.append(Violation("rename", c.path, "Renaming or moving files is not allowed."))
        if c.status == "deleted" and rules.forbid_deleting_files:
            v.append(Violation("delete", c.path, "Deleting files is not allowed."))
        for p in {c.path, c.old_path}:
            reason = rules.path_verdict(p)
            if reason:
                v.append(Violation("path", p, f"Not allowed to change this file ({reason})."))
        if root is not None and c.status in {"modified", "deleted"}:
            target = root / c.old_path
            try:
                size = target.stat().st_size
            except OSError:
                size = 0
            if size > rules.max_editable_file_bytes:
                v.append(Violation("file-too-large", c.path,
                                   f"File is {size} bytes; the limit for automatic edits is {rules.max_editable_file_bytes}."))

    if len(plain_source) > rules.max_source_files:
        v.append(Violation("too-many-files", "", f"{len(plain_source)} code files changed; the limit is {rules.max_source_files}."))
    if len(test_files) > rules.max_test_files:
        v.append(Violation("too-many-tests", "", f"{len(test_files)} test files changed; the limit is {rules.max_test_files}."))

    added_total = sum(len(c.added) for c in changes)
    removed_total = sum(len(c.removed) for c in changes)
    if added_total + removed_total > rules.max_changed_lines:
        v.append(Violation("too-large", "", f"{added_total + removed_total} changed lines; the limit is {rules.max_changed_lines}."))
    if removed_total > rules.max_removed_lines:
        v.append(Violation("too-many-removed", "", f"{removed_total} removed lines; the limit is {rules.max_removed_lines}."))

    tests_added = sum(len(_TEST_ANNOTATION.findall(t)) for c in test_files for _n, t in c.added)
    tests_removed = sum(len(_TEST_ANNOTATION.findall(t)) for c in test_files for t in c.removed)
    if rules.forbid_removing_tests and tests_removed > tests_added:
        v.append(Violation("tests-removed", "", "The number of @Test methods went down."))
    if rules.require_tests and source_files and tests_added < 1:
        v.append(Violation("no-tests", "", "App code changed without adding a new @Test."))

    hosts = known_hosts or set()
    for c in changes:
        if not c.path.endswith(_CODE_SUFFIXES):
            continue
        is_test = rules.is_test_path(c.path)
        for line_no, text in c.added:
            for rule in rules.code_rules:
                if rule.scope == "main" and is_test:
                    continue
                if rule.scope == "test" and not is_test:
                    continue
                if rule.pattern.search(text):
                    v.append(Violation(rule.id, f"{c.path}:{line_no}", rule.message))
            for m in _URL_HOST.finditer(text):
                host = m.group(1).lower().rstrip(".")
                if host not in rules.allowed_hosts and host not in hosts:
                    v.append(Violation("new-host", f"{c.path}:{line_no}", f"New web address host '{host}' is not on the approved list."))
    return v


def summarize(violations: list[Violation], limit: int = 20) -> str:
    lines = [str(x) for x in violations[:limit]]
    if len(violations) > limit:
        lines.append(f"... and {len(violations) - limit} more")
    return "\n".join(lines)
