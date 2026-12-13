#!/usr/bin/env python3
"""Reject code that targets the old standalone Termux:X11 package.

`com.termux.x11` is still a legitimate Java package, action namespace and
activity class inside the merged app. It is not a package id any more. These
patterns catch the places that must use the host application id (com.termux).
"""
from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
SKIP_DIRS = {".git", "build", ".gradle", "node_modules", "__pycache__"}
TEXT_SUFFIXES = {
    ".java", ".kt", ".kts", ".gradle", ".xml", ".sh", ".py", ".properties",
    ".pro", ".c", ".cc", ".cpp", ".h", ".md",
}

BAD_PATTERNS = [
    ("loader target", re.compile(r'targetApplicationId\s*=\s*["\']com\.termux\.x11["\']')),
    ("embedded loader target", re.compile(r'embeddedApplicationId\s*=\s*["\']com\.termux\.x11["\']')),
    ("setPackage", re.compile(r'setPackage\s*\(\s*["\']com\.termux\.x11["\']')),
    ("package manager query", re.compile(r'pm\s+path\s+com\.termux\.x11(?:\s|$)')),
    ("am start target", re.compile(r'am\s+start[^\n]*\bcom\.termux\.x11/')),
    ("am broadcast target", re.compile(r'am\s+broadcast[^\n]*(?:-p|--user)\s+com\.termux\.x11(?:\s|$)')),
    ("component package", re.compile(r'ComponentName\s*\(\s*["\']com\.termux\.x11["\']')),
    ("provider authority", re.compile(r'authorities\s*=\s*["\']com\.termux\.x11(?:\.|["\'])')),
    ("manifest package", re.compile(r'package\s*=\s*["\']com\.termux\.x11["\']')),
]


def main() -> int:
    failures: list[str] = []
    for path in ROOT.rglob("*"):
        if not path.is_file() or path.suffix not in TEXT_SUFFIXES:
            continue
        if any(part in SKIP_DIRS for part in path.parts):
            continue
        try:
            lines = path.read_text(encoding="utf-8").splitlines()
        except UnicodeDecodeError:
            continue
        for number, line in enumerate(lines, 1):
            for name, pattern in BAD_PATTERNS:
                if pattern.search(line):
                    failures.append(f"{path.relative_to(ROOT)}:{number}: {name}: {line.strip()}")

    if failures:
        print("Hard-coded com.termux.x11 package target found:", file=sys.stderr)
        print("\n".join(failures), file=sys.stderr)
        return 1

    print("Package target check passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
