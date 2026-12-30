#!/usr/bin/env python3
"""Guard against API 35+ `SequencedCollection` member calls in production Kotlin.

`java.util.List` gained `removeFirst/removeLast/addFirst/addLast/getFirst/getLast/reversed`
with Java 21's `SequencedCollection`, and Android exposes them only from API 35
(Android 15). Our compile chain is JDK 21 + compileSdk 37, so Kotlin resolves these
names to the **Java members** (members win over stdlib extensions) and the dex ends up
referencing symbols that do not exist on the minSdk 26..34 devices we support.

That is exactly how 0.15.7 shipped a `NoSuchMethodError: ArrayList.removeLast()` crash
on Android 11 the first time the danmaku overlay attached (`ReverseScrollLayer`).
`ArrayDeque`/`LinkedList` are fine: those classes have had these methods since API 9.

The check is source-based and type-aware: it only reports a call when the receiver is
known, from the same file, to be a `List`/`MutableList`/`ArrayList`-ish declaration.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

MODULES = ("app", "danmaku-engine", "core-data", "core-database", "design-system", "ci-lint")
CALLS = ("removeLast", "removeFirst", "addFirst", "addLast", "getFirst", "getLast", "reversed")

SAFE_HINTS = (
    "ArrayDeque", "LinkedList", "IntRange", "LongRange", "CharRange", "IntProgression",
    "LongProgression", "CharProgression", "UInt",
)
DANGER_HINTS = (
    "ArrayList", "MutableList<", "List<", "MutableCollection", "Collection<",
    "listOf(", "mutableListOf(", "mutableStateListOf(", "SnapshotStateList",
)

IDENT = r"[A-Za-z_][A-Za-z0-9_]*"
DECL_PATTERNS = (
    re.compile(rf"\b(?:val|var)\s+({IDENT})\s*:\s*([^=\n]{{1,80}})"),
    re.compile(rf"\b(?:val|var)\s+({IDENT})\s*=\s*([A-Za-z_][A-Za-z0-9_.]{{0,60}})"),
    re.compile(rf"\b({IDENT})\s*:\s*([A-Za-z_][A-Za-z0-9_.]{{0,60}})\s*[,)=]"),
)
CALL_PATTERN = re.compile(rf"({IDENT})\s*\.\s*({'|'.join(CALLS)})\s*\(")


def classify(type_text: str) -> str | None:
    for hint in SAFE_HINTS:
        if hint in type_text:
            return "safe"
    for hint in DANGER_HINTS:
        if hint in type_text:
            return "danger"
    return None


def iter_sources() -> list[Path]:
    files: list[Path] = []
    for module in MODULES:
        for root in (Path(module) / "src" / "main" / "java", Path(module) / "src" / "main" / "kotlin"):
            if root.is_dir():
                files.extend(root.rglob("*.kt"))
    return files


def scan_file(path: Path) -> list[str]:
    lines = path.read_text(encoding="utf-8", errors="ignore").splitlines()
    kinds: dict[str, str] = {}
    for line in lines:
        for pattern in DECL_PATTERNS:
            match = pattern.search(line)
            if not match:
                continue
            kind = classify(match.group(2))
            if kind:
                kinds.setdefault(match.group(1), kind)
    problems: list[str] = []
    for index, line in enumerate(lines, 1):
        stripped = line.strip()
        if stripped.startswith("//") or stripped.startswith("*"):
            continue
        for match in CALL_PATTERN.finditer(line):
            receiver, call = match.group(1), match.group(2)
            # `list.indices.reversed()` targets an IntRange/IntProgression, not the list.
            before = line[: match.start()]
            if re.search(r"\.indices\s*\.\s*$", before):
                continue
            if call == "reversed" and receiver in {"indices"}:
                continue
            if kinds.get(receiver) != "danger":
                continue
            problems.append(
                f"{path}:{index}: {receiver}.{call}() resolves to the API 35 SequencedCollection "
                f"member on a List/ArrayList receiver -> NoSuchMethodError below API 35"
            )
    return problems


def main() -> int:
    sources = iter_sources()
    if not sources:
        print("check_android_api_compat: no production Kotlin sources found", file=sys.stderr)
        return 1
    findings: list[str] = []
    for path in sources:
        findings.extend(scan_file(path))
    if findings:
        print("API 35 SequencedCollection members are not available on minSdk 26..34.", file=sys.stderr)
        print("Use removeAt(0)/removeAt(lastIndex)/first()/last()/asReversed() instead:", file=sys.stderr)
        for finding in findings:
            print(f"  {finding}", file=sys.stderr)
        return 1
    print(f"check_android_api_compat: {len(sources)} production Kotlin files clean")
    return 0


if __name__ == "__main__":
    sys.exit(main())
