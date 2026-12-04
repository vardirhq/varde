#!/usr/bin/env python3
"""Checks the house rules in docs/CODE_RULES.md. Run from anywhere: python3 scripts/check_tidy.py

Exits non-zero and lists every violation. Standard library only, so CI needs nothing extra.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCES = [ROOT / "app/src/main/java", ROOT / "app/src/test/java"]
BASE_PACKAGE = "no.vardir.varde"

MAX_FILE_LINES = 400
MAX_LINE_LENGTH = 160

# Foundation packages must not reach up into feature packages: features depend on them, never the reverse.
FOUNDATION = {"github", "ui"}
FEATURES = {"inbox", "products", "delegation", "repository", "builds", "assist", "settings"}
# Classes Android or WorkManager create by name; moving them breaks installed apps or the manifest.
PINNED = {"InboxCheckWorker": BASE_PACKAGE, "InstallResultReceiver": BASE_PACKAGE, "MainActivity": BASE_PACKAGE}

# Imports used by Kotlin syntax rather than by name: property delegates (`by`) and operators.
IMPLICIT_USE = {"getValue", "setValue", "provideDelegate", "plus", "minus", "invoke", "contains", "get", "set", "iterator"}

FORBIDDEN = [
    (re.compile(r"\bandroid\.util\.Log\b|\bLog\.[dewiv]\("), "Android logging can leak tokens or private data; show errors in the UI."),
    (re.compile(r"\bprintln\(|\.printStackTrace\("), "No console output; report errors to the person instead."),
    (re.compile(r"GH_CLIENT_SECRET"), "The client secret never belongs in the app."),
    (re.compile(r"\b(TODO|FIXME)\b(?!.*#\d+)"), "TODO and FIXME need an issue reference such as #42."),
    (re.compile(r"\bGlobalScope\b"), "Use a lifecycle-bound scope; GlobalScope work outlives sign-out."),
]


def code_without_text(text: str) -> str:
    """Kotlin code with comments and string text removed, keeping expressions from string templates."""
    templates = " ".join(a or b for a, b in re.findall(r"\$\{([^}]*)\}|\$(\w+)", text))
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    text = re.sub(r'"""(?:.|\n)*?"""', '""', text)
    text = re.sub(r'"(?:[^"\\\n]|\\.)*"', '""', text)
    text = re.sub(r"//[^\n]*", " ", text)
    return text + "\n" + templates


def main() -> int:
    problems = []
    kt_files = sorted(p for src in SOURCES for p in src.rglob("*.kt"))
    if not kt_files:
        print("No Kotlin sources found.")
        return 1
    for path in kt_files:
        rel = path.relative_to(ROOT)
        src_root = next(s for s in SOURCES if s in path.parents)
        text = path.read_text(encoding="utf-8")
        lines = text.splitlines()
        if len(lines) > MAX_FILE_LINES:
            problems.append(f"{rel}: {len(lines)} lines; split it (max {MAX_FILE_LINES}).")
        for number, line in enumerate(lines, 1):
            # Tests embed GitHub's JSON verbatim, so the line limit is for app code.
            if len(line) > MAX_LINE_LENGTH and src_root == SOURCES[0]:
                problems.append(f"{rel}:{number}: {len(line)} characters (max {MAX_LINE_LENGTH}).")
            if "\t" in line:
                problems.append(f"{rel}:{number}: tab; indent with spaces.")
            if line != line.rstrip():
                problems.append(f"{rel}:{number}: trailing whitespace.")
            for pattern, why in FORBIDDEN:
                if pattern.search(line) and not line.lstrip().startswith("import"):
                    problems.append(f"{rel}:{number}: {why}")
        code = code_without_text(re.sub(r"^import .*$", "", text, flags=re.MULTILINE))
        for number, name in ((n, m.group(1)) for n, line in enumerate(lines, 1)
                             for m in [re.match(r"^import [\w.]+\.(\w+)(?: as (\w+))?$", line)] if m):
            alias = re.match(r"^import [\w.]+ as (\w+)$", lines[number - 1])
            used = alias.group(1) if alias else name
            if used not in IMPLICIT_USE and not re.search(rf"\b{used}\b", code):
                problems.append(f"{rel}:{number}: unused import {used}.")
        match = re.search(r"^package ([\w.]+)", text, re.MULTILINE)
        expected = ".".join(path.parent.relative_to(src_root).parts)
        if not match or match.group(1) != expected:
            problems.append(f"{rel}: package should be {expected}, matching its folder.")
            continue
        package = match.group(1)
        sub = package[len(BASE_PACKAGE) + 1:].split(".")[0] if package != BASE_PACKAGE else ""
        if src_root == SOURCES[0] and sub not in FOUNDATION | FEATURES | {""}:
            problems.append(f"{rel}: unknown package '{sub}'; add it to docs/CODE_RULES.md and this script first.")
        if sub in FOUNDATION and src_root == SOURCES[0]:
            for imported in re.findall(rf"^import {re.escape(BASE_PACKAGE)}\.(\w+)", text, re.MULTILINE):
                if imported in FEATURES:
                    problems.append(f"{rel}: foundation package '{sub}' imports feature package '{imported}'.")
                elif imported not in FOUNDATION and imported[0].isupper():
                    problems.append(f"{rel}: foundation package '{sub}' imports {imported} from the app package.")
        for name, pinned in PINNED.items():
            if re.search(rf"^(internal |private )?class {name}\b", text, re.MULTILINE) and package != pinned:
                problems.append(f"{rel}: {name} must stay in {pinned}; Android or WorkManager creates it by name.")
    for problem in problems:
        print(problem)
    print(f"{len(kt_files)} Kotlin files checked, {len(problems)} problems.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
