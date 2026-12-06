"""Parses and applies the model's edits, tolerant of formatting slips but never of ambiguity.

Weak models rarely follow a format perfectly, so several shapes are understood and the usual slips are forgiven:

* SEARCH/REPLACE blocks (preferred), ``FILE: path`` ... ``<<<<<<< SEARCH`` ... ``=======`` ... ``>>>>>>> REPLACE``
* whole-file blocks, ``NEWFILE: path`` (or ``FILE: path``) followed by a fenced code block
* line edits, ``EDIT path`` with ``REPLACE 12-14``, ``INSERT_AFTER 30`` or ``DELETE 7-9`` (the fallback for the weakest models)
* markdown decoration around headers (``**FILE: x**``, ``### FILE: x``, backticks), 5-9 marker characters, chatter around blocks

What is forgiven: indentation or trailing-space differences in SEARCH text (matched line by line, re-indented to fit).
What never is: a SEARCH that matches nowhere or in more than one place, an edit to a missing file, a NEWFILE on top of an
existing file, overlapping line ranges. Nothing is written to disk here; :func:`apply_in_memory` returns new contents so
the guard can judge them first.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from pathlib import Path


class EditError(Exception):
    """An edit block is malformed or does not apply. The message is fed back to the model."""


@dataclass(frozen=True)
class Replace:
    path: str
    search: str
    replace: str


@dataclass(frozen=True)
class NewFile:
    path: str
    content: str


@dataclass(frozen=True)
class WholeFile:
    """The complete new text of a file that may already exist. The guard's size limits keep this honest."""
    path: str
    content: str


@dataclass(frozen=True)
class LineEdit:
    path: str
    kind: str          # replace | insert_after | delete
    start: int         # 1-based; for insert_after this is the line to insert after (0 = top of file)
    end: int
    text: str


Edit = Replace | NewFile | WholeFile | LineEdit

_PATH = re.compile(r"^[A-Za-z0-9._/+-]{1,240}$")
_HEADER = re.compile(
    r"^\s*(?:[#>*\-]+\s*)?\**\s*(?P<kw>FILE|NEWFILE|WHOLEFILE|EDIT)\s*\**\s*:?\s*\**\s*[`'\"]?(?P<path>[^\s`'\"*]+)[`'\"]?\s*\**\s*$",
    re.IGNORECASE,
)
_SEARCH = re.compile(r"^\s*<{5,9}\s*SEARCH\s*$", re.IGNORECASE)
_DIVIDER = re.compile(r"^\s*={5,9}\s*$")
_REPLACE_END = re.compile(r"^\s*>{5,9}\s*REPLACE\s*$", re.IGNORECASE)
_CONTENT = re.compile(r"^\s*<{5,9}\s*CONTENT\s*$", re.IGNORECASE)
_CONTENT_END = re.compile(r"^\s*>{5,9}\s*END\s*$", re.IGNORECASE)
_FENCE = re.compile(r"^\s*```[A-Za-z0-9_+-]*\s*$")
_LINE_CMD = re.compile(
    r"^\s*(?P<cmd>REPLACE|INSERT_AFTER|INSERT\s+AFTER|DELETE)\s+(?:LINES?\s+)?(?P<a>\d+)(?:\s*-\s*(?P<b>\d+))?\s*:?\s*$",
    re.IGNORECASE,
)
_END = re.compile(r"^\s*END\s*$", re.IGNORECASE)
_THINK = re.compile(r"<think>.*?</think>", re.DOTALL | re.IGNORECASE)


def _check_path(path: str) -> str:
    path = path.strip().strip("`'\"")
    if path.startswith("./"):
        path = path[2:]
    if not _PATH.match(path) or ".." in path.split("/") or path.startswith("/"):
        raise EditError(f"'{path}' is not a valid file path. Use a plain relative path such as app/src/main/java/...")
    return path


def _skip_blank_and_fence(lines: list[str], i: int) -> int:
    n = len(lines)
    while i < n and (not lines[i].strip() or _FENCE.match(lines[i])):
        i += 1
    return i


def _read_fenced(lines: list[str], i: int) -> tuple[str, int] | None:
    """A fenced code block starting at or after ``i`` (blank lines allowed before it)."""
    n = len(lines)
    j = i
    while j < n and not lines[j].strip():
        j += 1
    if j >= n or not _FENCE.match(lines[j]):
        return None
    body: list[str] = []
    j += 1
    while j < n and not re.match(r"^\s*```\s*$", lines[j]):
        body.append(lines[j])
        j += 1
    return "\n".join(body), min(j + 1, n)


def parse(response: str) -> list[Edit]:
    """Read every edit out of the model's reply. Commentary and markdown fences around blocks are ignored."""
    text = _THINK.sub("", response).replace("\r\n", "\n")
    lines = text.split("\n")
    edits: list[Edit] = []
    i, n = 0, len(lines)
    while i < n:
        m = _HEADER.match(lines[i])
        if not m:
            i += 1
            continue
        kw = m.group("kw").upper()
        path = _check_path(m.group("path"))
        i += 1
        j = _skip_blank_and_fence(lines, i)
        nxt = lines[j] if j < n else ""

        if kw == "EDIT":
            parsed, i = _parse_line_edits(lines, j, path)
            if not parsed:
                raise EditError(f"EDIT block for {path} has no REPLACE, INSERT_AFTER or DELETE command.")
            edits.extend(parsed)
        elif _SEARCH.match(nxt):
            i = j + 1
            search: list[str] = []
            while i < n and not _DIVIDER.match(lines[i]):
                search.append(lines[i])
                i += 1
            if i >= n:
                raise EditError(f"FILE block for {path} is missing the '=======' divider.")
            i += 1
            repl: list[str] = []
            while i < n and not _REPLACE_END.match(lines[i]):
                repl.append(lines[i])
                i += 1
            if i >= n:
                raise EditError(f"FILE block for {path} is missing '>>>>>>> REPLACE'.")
            i += 1
            if not any(s.strip() for s in search):
                raise EditError(f"FILE block for {path} has an empty SEARCH section; copy the exact existing lines.")
            edits.append(Replace(path, "\n".join(search), "\n".join(repl)))
        elif _CONTENT.match(nxt):
            i = j + 1
            body: list[str] = []
            while i < n and not _CONTENT_END.match(lines[i]):
                body.append(lines[i])
                i += 1
            if i >= n:
                raise EditError(f"NEWFILE block for {path} is missing '>>>>>>> END'.")
            i += 1
            content = "\n".join(body).strip("\n")
            if not content.strip():
                raise EditError(f"NEWFILE block for {path} is empty.")
            edits.append(NewFile(path, content + "\n") if kw in {"NEWFILE", "FILE"} else WholeFile(path, content + "\n"))
        else:
            fenced = _read_fenced(lines, i)
            if fenced is None:
                raise EditError(
                    f"{kw} block for {path} must continue with '<<<<<<< SEARCH' (to change a file) or '<<<<<<< CONTENT' / a code block "
                    "(to create a file)."
                )
            content, i = fenced
            content = content.strip("\n")
            if not content.strip():
                raise EditError(f"The code block for {path} is empty.")
            edits.append(NewFile(path, content + "\n") if kw == "NEWFILE" else WholeFile(path, content + "\n"))
    if not edits:
        raise EditError("No FILE, NEWFILE or EDIT blocks were found in the reply.")
    return edits


def _parse_line_edits(lines: list[str], i: int, path: str) -> tuple[list[Edit], int]:
    out: list[Edit] = []
    n = len(lines)
    while i < n:
        i = _skip_blank_and_fence(lines, i)
        if i >= n:
            break
        cmd = _LINE_CMD.match(lines[i])
        if not cmd:
            break
        kind_word = re.sub(r"\s+", "_", cmd.group("cmd").upper())
        a = int(cmd.group("a"))
        b = int(cmd.group("b") or a)
        i += 1
        body: list[str] = []
        while i < n and not _LINE_CMD.match(lines[i]) and not _END.match(lines[i]) and not _HEADER.match(lines[i]):
            body.append(lines[i])
            i += 1
        if i < n and _END.match(lines[i]):
            i += 1
        while body and (not body[-1].strip() or _FENCE.match(body[-1])):
            body.pop()
        while body and _FENCE.match(body[0]):
            body.pop(0)
        text = "\n".join(body)
        if kind_word == "DELETE":
            out.append(LineEdit(path, "delete", a, b, ""))
        elif kind_word == "REPLACE":
            out.append(LineEdit(path, "replace", a, b, text))
        else:
            out.append(LineEdit(path, "insert_after", a, a, text))
    return out, i


# --------------------------------------------------------------------------------------------------------------
# Applying
# --------------------------------------------------------------------------------------------------------------

def _indent(line: str) -> str:
    return line[: len(line) - len(line.lstrip(" \t"))]


def find_unique(text: str, search: str) -> tuple[int, int] | None:
    """Locate ``search`` in ``text`` exactly once. Returns character offsets (start, end) or ``None`` when absent.

    Exact text first (also without surrounding blank lines). Ambiguity raises."""
    count = text.count(search)
    if count > 1:
        raise EditError(f"the SEARCH text matches {count} places. Add more surrounding lines so it is unique.")
    if count == 1:
        start = text.index(search)
        return start, start + len(search)
    trimmed = search.strip("\n")
    if trimmed and trimmed != search:
        c2 = text.count(trimmed)
        if c2 > 1:
            raise EditError(f"the SEARCH text matches {c2} places. Add more surrounding lines so it is unique.")
        if c2 == 1:
            s2 = text.index(trimmed)
            return s2, s2 + len(trimmed)
    return None


def _fuzzy_replace(text: str, search: str, replacement: str) -> str | None:
    """Line-by-line match ignoring indentation and trailing spaces; re-indent the replacement to the file's style."""
    s_lines = search.strip("\n").split("\n")
    key = [ln.strip() for ln in s_lines]
    if not any(key):
        return None
    t_lines = text.split("\n")
    hits = [i for i in range(len(t_lines) - len(key) + 1) if [ln.strip() for ln in t_lines[i : i + len(key)]] == key]
    if len(hits) > 1:
        raise EditError(f"the SEARCH text matches {len(hits)} places. Add more surrounding lines so it is unique.")
    if not hits:
        return None
    at = hits[0]
    first_s = next(ln for ln in s_lines if ln.strip())
    first_t = next(ln for ln in t_lines[at : at + len(key)] if ln.strip())
    delta = len(_indent(first_t)) - len(_indent(first_s))
    use_tabs = "\t" in _indent(first_t)
    out: list[str] = []
    for ln in (replacement.split("\n") if replacement != "" else []):
        if not ln.strip():
            out.append("")
        elif use_tabs or delta == 0:
            out.append(ln)
        elif delta > 0:
            out.append(" " * delta + ln)
        else:
            cut = min(-delta, len(_indent(ln)))
            out.append(ln[cut:])
    return "\n".join(t_lines[:at] + out + t_lines[at + len(key) :])


def _fit_to_line(text: str, start: int, search: str, replacement: str) -> str:
    """When SEARCH was matched after the line's own indentation, give the replacement's later lines that indentation too."""
    if "\n" not in replacement or search[:1].isspace():
        return replacement
    line_start = text.rfind("\n", 0, start) + 1
    prefix = text[line_start:start]
    if not prefix or prefix.strip():
        return replacement
    first, *rest = replacement.split("\n")
    return "\n".join([first] + [(prefix + ln) if ln.strip() else ln for ln in rest])


def _read(root: Path, path: str) -> str | None:
    target = root / path
    if not target.is_file():
        return None
    return target.read_bytes().decode("utf-8").replace("\r\n", "\n")


def _apply_line_edits(path: str, text: str, edits: list[LineEdit]) -> str:
    lines = text.split("\n")
    trailing_newline = text.endswith("\n")
    if trailing_newline:
        lines.pop()
    total = len(lines)
    spans: list[tuple[int, int]] = []
    for e in edits:
        if e.kind == "insert_after":
            if not 0 <= e.start <= total:
                raise EditError(f"EDIT {path}: INSERT_AFTER {e.start} is outside the file (it has {total} lines).")
        else:
            if not 1 <= e.start <= e.end <= total:
                raise EditError(f"EDIT {path}: lines {e.start}-{e.end} are outside the file (it has {total} lines).")
            spans.append((e.start, e.end))
    spans.sort()
    for (_a1, b1), (a2, _b2) in zip(spans, spans[1:]):
        if a2 <= b1:
            raise EditError(f"EDIT {path}: two edits overlap near line {a2}. Edit each line only once.")

    def position(e: LineEdit) -> int:
        return e.start if e.kind == "insert_after" else e.end

    # Bottom-up so earlier line numbers stay valid.
    for e in sorted(edits, key=position, reverse=True):
        new = e.text.split("\n") if e.text != "" else []
        if e.kind == "insert_after":
            lines[e.start : e.start] = new
        elif e.kind == "delete":
            del lines[e.start - 1 : e.end]
        else:
            lines[e.start - 1 : e.end] = new
    return "\n".join(lines) + ("\n" if (trailing_newline or not lines) else "")


def apply_in_memory(
    root: Path,
    edits: list[Edit],
    overlay: dict[str, str | None] | None = None,
) -> tuple[dict[str, str | None], dict[str, str | None]]:
    """Apply every edit to copies of the files. Returns (before, after) maps; ``None`` means "does not exist".

    ``before`` is always what is on disk. ``overlay`` holds contents already planned in memory (an earlier step), which the
    edits are applied on top of; the files in it are all included in ``after``."""
    overlay = overlay or {}
    before: dict[str, str | None] = {}
    after: dict[str, str | None] = {}

    def load(path: str) -> None:
        if path not in after:
            existing = _read(root, path)
            before[path] = existing
            after[path] = overlay[path] if path in overlay else existing

    for path in overlay:
        load(path)

    # Line edits refer to the file as the model saw it, so they go first, per file.
    by_file: dict[str, list[LineEdit]] = {}
    for e in edits:
        if isinstance(e, LineEdit):
            by_file.setdefault(e.path, []).append(e)
    for path, group in by_file.items():
        load(path)
        current = after[path]
        if current is None:
            raise EditError(f"EDIT {path}: the file does not exist.")
        after[path] = _apply_line_edits(path, current, group)

    for e in edits:
        if isinstance(e, LineEdit):
            continue
        path = e.path
        load(path)
        current = after[path]
        if isinstance(e, NewFile):
            if current is not None:
                raise EditError(f"NEWFILE {path}: the file already exists. Use a FILE block to change it.")
            after[path] = e.content
        elif isinstance(e, WholeFile):
            after[path] = e.content
        else:
            if current is None:
                raise EditError(f"FILE {path}: the file does not exist. Use NEWFILE to create it.")
            try:
                span = find_unique(current, e.search)
                if span is not None:
                    after[path] = current[: span[0]] + _fit_to_line(current, span[0], e.search, e.replace) + current[span[1] :]
                    continue
                fuzzy = _fuzzy_replace(current, e.search, e.replace)
            except EditError as exc:
                raise EditError(f"FILE {path}: {exc}") from None
            if fuzzy is None:
                first = e.search.strip("\n").splitlines()[0][:160] if e.search.strip() else ""
                raise EditError(f"FILE {path}: the SEARCH text was not found. Copy it exactly from the file.\nFirst line searched: {first}")
            after[path] = fuzzy
    return before, after


def write_files(root: Path, before: dict[str, str | None], after: dict[str, str | None]) -> list[str]:
    """Write the new contents to disk, keeping each file's original line endings. Returns the paths written."""
    written: list[str] = []
    for path, text in after.items():
        if text is None or text == before.get(path):
            continue
        target = root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        eol = "\n"
        if target.is_file() and b"\r\n" in target.read_bytes():
            eol = "\r\n"
        data = text.replace("\n", eol) if eol != "\n" else text
        target.write_bytes(data.encode("utf-8"))
        written.append(path)
    return written
