"""Checks that what new Kotlin code refers to actually exists, before anything is written to disk.

Weak models most often fail the same few ways: an import that does not exist, a class used without importing it, a made-up
class, a ``package`` line that does not match the folder, or a second class with a name the package already has. Each of
those is a compile error that would otherwise cost a ten-minute build to discover. This module finds them in milliseconds
by indexing every declaration in the project once and checking only the lines the change added.

It is deliberately conservative: when it can not know (for example a wildcard import from a library), it stays quiet and
leaves the verdict to the compiler. It is calibrated against every existing file of the project, which must produce no
complaints.
"""

from __future__ import annotations

import os
import re
from dataclasses import dataclass, field
from pathlib import Path

from .guard import FileChange, Violation

ROOT_NAMESPACE = "com.jarvis.assistant"
# Generated at build time, so they are not in the sources.
GENERATED_PREFIXES = (ROOT_NAMESPACE + ".R", ROOT_NAMESPACE + ".BuildConfig", ROOT_NAMESPACE + ".databinding.")
STDLIB_ROOTS = ("kotlin", "kotlinx", "java", "javax", "android", "androidx")

# Types Kotlin and Java make available without an import (kotlin.*, kotlin.collections.*, kotlin.text.*, java.lang.*, ...).
DEFAULT_TYPES = frozenset("""
Any Nothing Unit String Char CharSequence Boolean Byte Short Int Long Float Double Number UByte UShort UInt ULong
Array BooleanArray ByteArray CharArray ShortArray IntArray LongArray FloatArray DoubleArray UIntArray ULongArray
List MutableList Set MutableSet Map MutableMap Collection MutableCollection Iterable MutableIterable Iterator MutableIterator
ListIterator MutableListIterator Sequence ArrayList HashMap HashSet LinkedHashMap LinkedHashSet ArrayDeque
Pair Triple Result Lazy Regex MatchResult MatchGroup RegexOption Comparable Comparator Enum Annotation Function
Throwable Exception Error RuntimeException IllegalArgumentException IllegalStateException NullPointerException
UnsupportedOperationException IndexOutOfBoundsException ArrayIndexOutOfBoundsException NumberFormatException
ClassCastException ArithmeticException ConcurrentModificationException NoSuchElementException AssertionError
NotImplementedError OutOfMemoryError StackOverflowError InterruptedException CloneNotSupportedException SecurityException
Object Class Math System Thread Runnable StringBuilder StringBuffer Process ProcessBuilder Runtime Void Character Integer
Appendable Readable Iterable Cloneable AutoCloseable Closeable Override Deprecated Suppress SuppressWarnings FunctionalInterface
JvmStatic JvmField JvmOverloads JvmName JvmSuppressWildcards JvmWildcard JvmRecord Volatile Synchronized Transient Strictfp
Throws Target Retention Repeatable MustBeDocumented SinceKotlin ExperimentalStdlibApi OptIn RequiresOptIn PublishedApi
DslMarker ReplaceWith DeprecationLevel Metadata ExtensionFunctionType ParameterName UnsafeVariance BuilderInference
AnnotationTarget AnnotationRetention Char Locale Duration DurationUnit TimeUnit Ordering CharProgression IntProgression
IntRange LongRange CharRange ClosedRange OpenEndRange ClosedFloatingPointRange Appendable Text StackTraceElement
Boolean KClass KProperty KFunction KProperty0 KProperty1 KMutableProperty0 KMutableProperty1 KCallable KType
Function0 Function1 Function2 Function3 Function4 Function5 CharIterator IntIterator LongIterator Charsets
LinkageError ClassNotFoundException NoSuchMethodException NoSuchFieldException IllegalAccessException InstantiationException
ReflectiveOperationException ExceptionInInitializerError UnsatisfiedLinkError VirtualMachineError IllegalMonitorStateException
NegativeArraySizeException ArrayStoreException TypeNotPresentException LazyThreadSafetyMode Throws Iterable
""".split())


def lib_root(fqn: str) -> str:
    """The library an import comes from: 'org.junit', 'com.google', 'okhttp3', 'kotlinx'."""
    parts = fqn.split(".")
    return ".".join(parts[:2]) if parts[0] in ("com", "org", "io", "net") and len(parts) > 1 else parts[0]


# Nested types an Android class inherits from its parent, usable without a qualifier or an import.
INHERITED_NESTED = frozenset("""
MeasureSpec LayoutParams MarginLayoutParams OnClickListener OnLongClickListener OnTouchListener OnLayoutChangeListener
OnAttachStateChangeListener OnFocusChangeListener OnKeyListener OnGenericMotionListener OnScrollChangeListener
BaseSavedState DragShadowBuilder Callback ConstantState ActivityLifecycleCallbacks ComponentCallbacks ComponentCallbacks2
Ranking RankingMap PendingResult ViewHolder Adapter LayoutManager ItemDecoration AdapterDataObserver SimpleOnGestureListener
OnGestureListener OnDoubleTapListener SimpleOnScaleGestureListener OnScaleGestureListener Companion Builder Entry Key
State Mode Style Type Kind Status Role Result Event Action Config Options Params Info Item Holder Listener Observer Delegate
""".split())


@dataclass
class FileDecl:
    package: str
    types: set[str]
    callables: set[str]


@dataclass
class RepoIndex:
    files: dict[str, FileDecl] = field(default_factory=dict)
    import_roots: set[str] = field(default_factory=set)
    _types: dict[str, set[str]] = field(default_factory=dict, repr=False)
    _fqns: set[str] = field(default_factory=set, repr=False)
    _packages: set[str] = field(default_factory=set, repr=False)

    def rebuild(self) -> None:
        self._types, self._fqns, self._packages = {}, set(), set()
        for decl in self.files.values():
            self._packages.add(decl.package)
            for t in decl.types:
                self._types.setdefault(t, set()).add(decl.package)
                self._fqns.add(f"{decl.package}.{t}")
            for c in decl.callables:
                self._fqns.add(f"{decl.package}.{c}")

    def packages_of(self, name: str) -> set[str]:
        return self._types.get(name, set())

    def has_fqn(self, fqn: str) -> bool:
        return fqn in self._fqns

    def has_package(self, package: str) -> bool:
        return package in self._packages

    def overlay(self, path: str, text: str | None) -> None:
        """Make the index reflect a file's new contents (or its absence)."""
        if text is None:
            self.files.pop(path, None)
        else:
            self.files[path] = parse_decls(text)
        self.rebuild()


# --------------------------------------------------------------------------------------------------------------
# Source text helpers
# --------------------------------------------------------------------------------------------------------------

def _scan_template(text: str, j: int) -> int:
    """``j`` is just after '${'. Returns the index just after the matching '}', skipping nested strings."""
    depth, n = 1, len(text)
    while j < n and depth:
        c = text[j]
        if c == '"':
            j = _scan_string(text, j)
            continue
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
        j += 1
    return j


def _scan_string(text: str, i: int) -> int:
    """``i`` is at an opening quote (or triple quote). Returns the index just after the closing one."""
    n = len(text)
    if text.startswith('"""', i):
        j = i + 3
        while j < n:
            if text.startswith('"""', j):
                k = j + 3
                while k < n and text[k] == '"':
                    k += 1
                return k
            if text.startswith("${", j):
                j = _scan_template(text, j + 2)
                continue
            j += 1
        return n
    j = i + 1
    while j < n:
        c = text[j]
        if c == "\\":
            j += 2
            continue
        if c == '"':
            return j + 1
        if c == "\n":
            return j
        if text.startswith("${", j):
            j = _scan_template(text, j + 2)
            continue
        j += 1
    return n


def strip_code(text: str) -> str:
    """Blank out comments, string contents and char literals, keeping every newline and the text length."""
    out = list(text)
    i, n = 0, len(text)

    def blank(a: int, b: int) -> None:
        for k in range(a, min(b, n)):
            if out[k] != "\n":
                out[k] = " "

    while i < n:
        c, two = text[i], text[i : i + 2]
        if two == "//":
            j = text.find("\n", i)
            j = n if j == -1 else j
            blank(i, j)
            i = j
        elif two == "/*":
            depth, j = 1, i + 2
            while j < n and depth:
                if text[j : j + 2] == "/*":
                    depth += 1
                    j += 2
                elif text[j : j + 2] == "*/":
                    depth -= 1
                    j += 2
                else:
                    j += 1
            blank(i, j)
            i = j
        elif c == '"':
            j = _scan_string(text, i)
            blank(i, j)
            i = j
        elif c == "'":
            m = re.match(r"'(?:\\u[0-9A-Fa-f]{4}|\\.|[^\\'\n])'", text[i : i + 12])
            if m:
                blank(i, i + m.end())
                i += m.end()
            else:
                i += 1
        elif c == "`":
            j = text.find("`", i + 1)
            nl = text.find("\n", i)
            if j != -1 and (nl == -1 or j < nl):
                blank(i, j + 1)  # `backticked names`, such as test method names, are text
                i = j + 1
            else:
                i += 1
        else:
            i += 1
    return "".join(out)


_PACKAGE = re.compile(r"^\s*package\s+([\w.]+)", re.MULTILINE)
_IMPORT = re.compile(r"^\s*import\s+([\w.]+?)(\.\*)?(?:\s+as\s+(\w+))?\s*$", re.MULTILINE)
_TYPE_DECL = re.compile(r"\b(?:class|interface|object|typealias)\s+([A-Za-z_][A-Za-z0-9_]*)")
_CALLABLE_TOP = re.compile(
    r"^(?:(?:public|private|internal|inline|suspend|operator|infix|tailrec|const|lateinit|external|expect|actual|override)\s+)*"
    r"(?:fun|val|var)\s+(?:<[^>]*>\s*)?(?:[A-Za-z_][\w<>?,\s.*]*?\.)?([A-Za-z_][A-Za-z0-9_]*)\s*[(:=<]",
    re.MULTILINE,
)
_TYPE_PARAMS = re.compile(r"<\s*((?:[A-Z]\w*)(?:\s*:\s*[^,>]+)?(?:\s*,\s*(?:[A-Z]\w*)(?:\s*:\s*[^,>]+)?)*)\s*>")
_TOKEN = re.compile(r"(?<![\w.])@?([A-Z][A-Za-z0-9_]*)\b")


_CAP_CALLABLE = re.compile(r"\b(?:fun|val|var)\s+(?:<[^>]*>\s*)?(?:[A-Za-z_][\w<>?,.*\s]*?\.)?([A-Z][A-Za-z0-9_]*)\b")
_ENUM = re.compile(r"\benum\s+class\s+\w+")


def _enum_entries(code: str) -> set[str]:
    """Names listed at the top of every ``enum class`` body (they can be used bare inside the enum)."""
    found: set[str] = set()
    for m in _ENUM.finditer(code):
        brace = code.find("{", m.end())
        if brace == -1:
            continue
        depth, j, flat = 1, brace + 1, []
        while j < len(code) and depth:
            ch = code[j]
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
            elif depth == 1:
                flat.append(ch)
            j += 1
        head = "".join(flat).split(";")[0]
        for part in re.split(r"[,\n]", head):
            token = re.match(r"\s*([A-Z][A-Za-z0-9_]*)\b", part)
            if token:
                found.add(token.group(1))
    return found


def parse_decls(text: str) -> FileDecl:
    code = strip_code(text)
    pkg = _PACKAGE.search(code)
    return FileDecl(
        package=pkg.group(1) if pkg else "",
        types=set(_TYPE_DECL.findall(code)) | set(_CAP_CALLABLE.findall(code)) | _enum_entries(code),
        callables=set(_CALLABLE_TOP.findall(code)),
    )


def build_index(root: Path) -> RepoIndex:
    index = RepoIndex()
    for sub in ("app/src/main/java", "app/src/test/java"):
        base = root / sub
        if not base.is_dir():
            continue
        for dirpath, _dirs, names in os.walk(base):
            for name in names:
                if not name.endswith(".kt"):
                    continue
                full = Path(dirpath) / name
                rel = full.relative_to(root).as_posix()
                try:
                    text = full.read_text(encoding="utf-8", errors="replace")
                except OSError:
                    continue
                index.files[rel] = parse_decls(text)
                for m in _IMPORT.finditer(strip_code(text)):
                    index.import_roots.add(lib_root(m.group(1)))
    index.rebuild()
    return index


# --------------------------------------------------------------------------------------------------------------
# Checks
# --------------------------------------------------------------------------------------------------------------

def _expected_package(path: str) -> str | None:
    for prefix in ("app/src/main/java/", "app/src/test/java/"):
        if path.startswith(prefix) and path.endswith(".kt"):
            folder = path[len(prefix):].rsplit("/", 1)[0] if "/" in path[len(prefix):] else ""
            return folder.replace("/", ".")
    return None


def _import_problem(fqn: str, wildcard: bool, index: RepoIndex) -> str | None:
    if fqn.startswith(ROOT_NAMESPACE + ".") or fqn == ROOT_NAMESPACE:
        if fqn.startswith(GENERATED_PREFIXES):
            return None
        parts = fqn.split(".")
        if wildcard:
            if index.has_package(fqn) or any(index.has_fqn(".".join(parts[:k])) for k in range(2, len(parts) + 1)):
                return None
            return f"'{fqn}.*' is not a package of this project."
        if index.has_fqn(fqn) or any(index.has_fqn(".".join(parts[:k])) for k in range(2, len(parts))):
            return None
        return f"'{fqn}' does not exist in this project."
    if fqn.split(".")[0] in STDLIB_ROOTS or lib_root(fqn) in index.import_roots:
        return None
    return f"'{fqn}' comes from a library this project does not use."


def check_file(
    path: str,
    text: str,
    index: RepoIndex,
    lines: set[int] | None,
    is_new: bool,
) -> list[Violation]:
    """Check one Kotlin file. ``lines`` are the 1-based lines the change added (``None`` means every line)."""
    out: list[Violation] = []
    code = strip_code(text)
    code_lines = code.split("\n")
    wanted = (lambda n: True) if lines is None else (lambda n: n in lines)
    me = parse_decls(text)

    expected = _expected_package(path)
    if is_new and expected is not None and me.package != expected:
        out.append(Violation("wrong-package", path, f"The package line says '{me.package}' but the folder means '{expected}'."))

    imports: dict[str, str] = {}      # simple name -> fqn
    wildcard_repo: set[str] = set()
    wildcard_unknown = False
    for m in _IMPORT.finditer(code):
        line_no = code.count("\n", 0, m.start(0) + len(m.group(0)) - len(m.group(0).lstrip())) + 1
        fqn, star, alias = m.group(1), bool(m.group(2)), m.group(3)
        if star:
            if fqn == ROOT_NAMESPACE or fqn.startswith(ROOT_NAMESPACE + "."):
                wildcard_repo.add(fqn)
            else:
                wildcard_unknown = True
        else:
            imports[alias or fqn.rsplit(".", 1)[-1]] = fqn
        if wanted(line_no):
            problem = _import_problem(fqn, star, index)
            if problem:
                out.append(Violation("bad-import", f"{path}:{line_no}", problem))

    declared_here = me.types | me.callables
    type_params: set[str] = set()
    for m in _TYPE_PARAMS.finditer(code):
        type_params.update(re.findall(r"\b([A-Z]\w*)\b(?=\s*(?::|,|$))", m.group(1)))

    reported: set[str] = set()
    for line_no, line in enumerate(code_lines, start=1):
        if not wanted(line_no) or re.match(r"\s*(import|package)\b", line):
            continue
        for m in _TOKEN.finditer(line):
            name = m.group(1)
            if name in reported or len(name) <= 2 or re.fullmatch(r"[A-Z][A-Z0-9_]*", name):
                continue
            if name in declared_here or name in type_params or name in imports or name in DEFAULT_TYPES or name in INHERITED_NESTED:
                continue
            if wildcard_unknown:
                continue  # it may come from a wildcard import of a library; only the compiler can tell
            owners = index.packages_of(name)
            if me.package in owners or any(o in wildcard_repo for o in owners):
                continue
            if name in ("R", "BuildConfig") and me.package == ROOT_NAMESPACE:
                continue
            if owners:
                reported.add(name)
                where = sorted(owners)[0]
                out.append(Violation("missing-import", f"{path}:{line_no}",
                                     f"'{name}' is used but not imported. It is declared in package {where}: add 'import {where}.{name}'."))
            else:
                reported.add(name)
                out.append(Violation("unknown-type", f"{path}:{line_no}",
                                     f"'{name}' is not declared anywhere in the project, not imported and not a Kotlin built-in. "
                                     "Do not invent classes: use one that exists, or import the real one."))

    if is_new:
        for t in sorted(me.types):
            clash = [p for p, d in index.files.items() if p != path and d.package == me.package and t in d.types]
            if clash:
                out.append(Violation("duplicate-type", path, f"The package already has a '{t}' (in {clash[0]}). Pick a different name or edit that file."))
        if path.startswith("app/src/test/") and path.endswith("Test.kt"):
            if "@Test" not in code:
                out.append(Violation("empty-test", path, "A new test file must contain at least one @Test method."))
            elif "org.junit.Test" not in imports.values() and "org.junit.*" not in text:
                out.append(Violation("test-import", path, "Add 'import org.junit.Test' (the tests use JUnit 4)."))
            stem = path.rsplit("/", 1)[-1][:-3]
            if stem not in me.types:
                out.append(Violation("test-name", path, f"The test class must be named '{stem}' to match its file."))
    return out


def check_changes(
    changes: list[FileChange],
    contents: dict[str, str | None],
    index: RepoIndex,
) -> list[Violation]:
    """Run the reference checks over a change. ``contents`` holds each changed file's new text (``None`` = deleted)."""
    for path, text in contents.items():
        if path.endswith(".kt"):
            index.overlay(path, text)
    problems: list[Violation] = []
    for c in changes:
        text = contents.get(c.path)
        if text is None or not c.path.endswith(".kt"):
            continue
        problems += check_file(c.path, text, index, {n for n, _t in c.added}, c.status == "added")
    return problems
