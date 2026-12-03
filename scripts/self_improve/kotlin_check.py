"""Fast structural checks for Kotlin and XML text, run before the (slow) Gradle build.

These are not a compiler. They catch the mistakes free models make most often (a dropped brace, an unclosed string,
a leftover markdown fence) in milliseconds, so a broken attempt is repaired immediately instead of after a
ten-minute build. A file that passes here can still fail to compile; Gradle remains the final judge.
"""

from __future__ import annotations

import re
from xml.etree import ElementTree

_PAIRS = {")": "(", "]": "[", "}": "{"}
_OPENERS = set(_PAIRS.values())


def kotlin_problems(text: str) -> list[str]:
    """Return human-readable problems, or an empty list when the text is structurally sound."""
    problems: list[str] = []
    if "\x00" in text:
        problems.append("contains a NUL character")
    stack: list[tuple[str, int]] = []
    i, n, line = 0, len(text), 1
    while i < n:
        c = text[i]
        two = text[i : i + 2]
        if c == "\n":
            line += 1
            i += 1
        elif two == "//":
            while i < n and text[i] != "\n":
                i += 1
        elif two == "/*":
            depth, start_line = 1, line
            i += 2
            while i < n and depth:
                if text[i : i + 2] == "/*":
                    depth += 1
                    i += 2
                elif text[i : i + 2] == "*/":
                    depth -= 1
                    i += 2
                else:
                    if text[i] == "\n":
                        line += 1
                    i += 1
            if depth:
                problems.append(f"comment opened on line {start_line} is never closed")
                return problems
        elif text[i : i + 3] == '"""':
            start_line = line
            end = text.find('"""', i + 3)
            if end == -1:
                problems.append(f"raw string opened on line {start_line} is never closed")
                return problems
            # Kotlin allows extra quotes at the end of a raw string: """a"""" is a" .
            while end + 3 < n and text[end + 3] == '"':
                end += 1
            line += text.count("\n", i, end + 3)
            i = end + 3
        elif c == '"':
            start_line = line
            i += 1
            closed = False
            depth = 0  # braces inside ${...} templates may contain quotes
            while i < n:
                ch = text[i]
                if ch == "\\":
                    i += 2
                    continue
                if depth == 0:
                    if ch == "\n":
                        break
                    if text[i : i + 2] == "${":
                        depth = 1
                        i += 2
                        continue
                    if ch == '"':
                        closed = True
                        i += 1
                        break
                    i += 1
                    continue
                # Inside ${ ... }: real code, so braces nest and a quote starts an inner string.
                if ch == "{":
                    depth += 1
                elif ch == "}":
                    depth -= 1
                elif ch == '"':
                    j = i + 1
                    while j < n and text[j] != '"' and text[j] != "\n":
                        j += 2 if text[j] == "\\" else 1
                    i = j
                i += 1
            if not closed:
                problems.append(f"string opened on line {start_line} is never closed")
                return problems
        elif c == "'":
            m = re.match(r"'(?:\\u[0-9A-Fa-f]{4}|\\.|[^\\'\n])'", text[i : i + 12])
            if m:
                i += m.end()
            else:
                i += 1  # a lone apostrophe (for example inside a generic or a label); ignore
        elif c in _OPENERS:
            stack.append((c, line))
            i += 1
        elif c in _PAIRS:
            if not stack or stack[-1][0] != _PAIRS[c]:
                problems.append(f"unexpected '{c}' on line {line}")
                return problems
            stack.pop()
            i += 1
        else:
            i += 1
    for opener, opened_line in stack[-3:]:
        problems.append(f"'{opener}' opened on line {opened_line} is never closed")
    if re.search(r"^\s*```", text, re.MULTILINE):
        problems.append("contains a markdown code fence")
    return problems


def xml_problems(text: str) -> list[str]:
    try:
        ElementTree.fromstring(text.encode("utf-8"))
    except ElementTree.ParseError as exc:
        return [f"XML is not well formed: {exc}"]
    return []


def file_problems(path: str, text: str) -> list[str]:
    if path.endswith(".kt"):
        return kotlin_problems(text)
    if path.endswith(".xml"):
        return xml_problems(text)
    return []
