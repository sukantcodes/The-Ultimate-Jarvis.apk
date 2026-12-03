"""Parses and applies the model's edits.

The model never writes a diff. It writes small search/replace blocks, which are far easier for a weaker model to get
right, and this module applies them with no tolerance:

* the SEARCH text must appear in the file exactly once, otherwise the edit is rejected;
* a NEWFILE may only create a file that does not exist yet;
* nothing is written to disk here. :func:`apply_in_memory` returns the new contents so the guard can judge them first.

Format::

    FILE: app/src/main/java/.../Thing.kt
    <<<<<<< SEARCH
    exact existing text
    =======
    replacement text
    >>>>>>> REPLACE

    NEWFILE: app/src/test/java/.../ThingTest.kt
    <<<<<<< CONTENT
    full file text
    >>>>>>> END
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


Edit = Replace | NewFile

_FILE = re.compile(r"^\s*FILE:\s*(\S+)\s*$")
_NEWFILE = re.compile(r"^\s*NEWFILE:\s*(\S+)\s*$")
_FENCE = re.compile(r"^\s*```[A-Za-z]*\s*$")


def parse(response: str) -> list[Edit]:
    """Read every edit block out of the model's reply. Commentary and markdown fences around blocks are ignored."""
    lines = response.replace("\r\n", "\n").split("\n")
    edits: list[Edit] = []
    i, n = 0, len(lines)
    while i < n:
        file_m = _FILE.match(lines[i])
        new_m = _NEWFILE.match(lines[i])
        if not file_m and not new_m:
            i += 1
            continue
        path = (file_m or new_m).group(1)
        i += 1
        while i < n and (not lines[i].strip() or _FENCE.match(lines[i])):
            i += 1
        if file_m:
            if i >= n or lines[i].strip() != "<<<<<<< SEARCH":
                raise EditError(f"FILE block for {path} must continue with '<<<<<<< SEARCH'.")
            i += 1
            search: list[str] = []
            while i < n and lines[i].strip() != "=======":
                search.append(lines[i])
                i += 1
            if i >= n:
                raise EditError(f"FILE block for {path} is missing the '=======' divider.")
            i += 1
            repl: list[str] = []
            while i < n and lines[i].strip() != ">>>>>>> REPLACE":
                repl.append(lines[i])
                i += 1
            if i >= n:
                raise EditError(f"FILE block for {path} is missing '>>>>>>> REPLACE'.")
            i += 1
            if not any(s.strip() for s in search):
                raise EditError(f"FILE block for {path} has an empty SEARCH section; copy the exact existing lines.")
            edits.append(Replace(path, "\n".join(search), "\n".join(repl)))
        else:
            if i >= n or lines[i].strip() != "<<<<<<< CONTENT":
                raise EditError(f"NEWFILE block for {path} must continue with '<<<<<<< CONTENT'.")
            i += 1
            body: list[str] = []
            while i < n and lines[i].strip() != ">>>>>>> END":
                body.append(lines[i])
                i += 1
            if i >= n:
                raise EditError(f"NEWFILE block for {path} is missing '>>>>>>> END'.")
            i += 1
            content = "\n".join(body).strip("\n")
            if not content.strip():
                raise EditError(f"NEWFILE block for {path} is empty.")
            edits.append(NewFile(path, content + "\n"))
    if not edits:
        raise EditError("No FILE or NEWFILE blocks were found in the reply.")
    return edits


def _read(root: Path, path: str) -> str | None:
    """Return the file text with LF endings, or None when the file does not exist."""
    target = root / path
    if not target.is_file():
        return None
    return target.read_bytes().decode("utf-8").replace("\r\n", "\n")


def apply_in_memory(root: Path, edits: list[Edit]) -> tuple[dict[str, str | None], dict[str, str | None]]:
    """Apply every edit to copies of the files. Returns (before, after) maps; ``None`` means "does not exist"."""
    before: dict[str, str | None] = {}
    after: dict[str, str | None] = {}
    for edit in edits:
        path = edit.path
        if path not in after:
            existing = _read(root, path)
            before[path], after[path] = existing, existing
        if isinstance(edit, NewFile):
            if after[path] is not None:
                raise EditError(f"NEWFILE {path}: the file already exists. Use a FILE block to change it.")
            after[path] = edit.content
        else:
            current = after[path]
            if current is None:
                raise EditError(f"FILE {path}: the file does not exist. Use NEWFILE to create it.")
            count = current.count(edit.search)
            if count == 0:
                raise EditError(f"FILE {path}: the SEARCH text was not found. Copy it exactly from the file, including spacing.\n"
                                f"First line searched: {edit.search.splitlines()[0][:160] if edit.search else ''}")
            if count > 1:
                raise EditError(f"FILE {path}: the SEARCH text matches {count} places. Add more surrounding lines so it is unique.\n"
                                f"First line searched: {edit.search.splitlines()[0][:160]}")
            after[path] = current.replace(edit.search, edit.replace, 1)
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
