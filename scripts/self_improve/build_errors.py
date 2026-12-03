"""Turns a failed Gradle run into a short, useful message for the next repair attempt.

The model only needs the compiler errors and the failing tests, not 40,000 lines of log. The output is capped so a
broken build can never flood the next prompt (or the model budget).
"""

from __future__ import annotations

import glob
import re
import xml.etree.ElementTree as ET
from pathlib import Path

MAX_CHARS = 6000
_KOTLIN_ERROR = re.compile(r"^e: (?:file://)?(?P<path>\S+?):(?P<line>\d+):(?P<col>\d+):? (?P<msg>.+)$")
_WENT_WRONG = re.compile(r"^\* What went wrong:\s*$")


def _clean_path(path: str) -> str:
    marker = "app/src/"
    i = path.find(marker)
    return path[i:] if i >= 0 else path


def compile_errors(log: str, limit: int = 15) -> list[str]:
    seen: list[str] = []
    for raw in log.splitlines():
        m = _KOTLIN_ERROR.match(raw.strip())
        if not m:
            continue
        item = f"{_clean_path(m['path'])}:{m['line']}: {m['msg'].strip()}"
        if item not in seen:
            seen.append(item)
        if len(seen) >= limit:
            break
    return seen


def went_wrong(log: str) -> str:
    lines = log.splitlines()
    for i, raw in enumerate(lines):
        if _WENT_WRONG.match(raw):
            chunk = [x.strip() for x in lines[i + 1 : i + 6] if x.strip() and not x.startswith("* ")]
            return " ".join(chunk)[:500]
    return ""


def failing_tests(results_dir: str, limit: int = 10) -> list[str]:
    found: list[str] = []
    for path in sorted(glob.glob(f"{results_dir}/**/*.xml", recursive=True)):
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError):
            continue
        for case in root.iter("testcase"):
            for kind in ("failure", "error"):
                node = case.find(kind)
                if node is not None and len(found) < limit:
                    detail = ((node.get("message") or "") + " " + (node.text or "")[:250]).replace("\n", " ").strip()
                    found.append(f"{case.get('classname')}.{case.get('name')}: {detail[:400]}")
    return found


def summarize(log: str, results_dir: str) -> str:
    parts: list[str] = []
    errors = compile_errors(log)
    if errors:
        parts.append("Kotlin compile errors:\n" + "\n".join(errors))
    tests = failing_tests(results_dir)
    if tests:
        parts.append("Failing unit tests:\n" + "\n".join(tests))
    if not parts:
        reason = went_wrong(log)
        parts.append("The build failed." + (f" Gradle says: {reason}" if reason else " No compiler error or failing test was found in the log."))
    return "\n\n".join(parts)[:MAX_CHARS]


def summarize_files(log_path: str, results_dir: str) -> str:
    p = Path(log_path)
    log = p.read_text(encoding="utf-8", errors="replace") if p.is_file() else ""
    return summarize(log, results_dir)
