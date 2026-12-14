#!/usr/bin/env python3
"""Fail a release build when the packaged APK version does not match its tag."""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

PACKAGE_RE = re.compile(
    r"package: name='(?P<pkg>[^']+)' versionCode='(?P<code>\d+)' "
    r"versionName='(?P<vname>[^']+)'"
)


def version_code_from_name(version_name: str) -> int:
    match = re.match(r"^(\d+)\.(\d+)\.(\d+)", version_name)
    if not match:
        raise ValueError(f"Invalid semantic version: {version_name}")
    return (
        int(match.group(1)) * 10_000
        + int(match.group(2)) * 100
        + int(match.group(3))
    )


def parse_badging(text: str) -> tuple[str, int, str]:
    match = PACKAGE_RE.search(text)
    if not match:
        raise ValueError("aapt2 output has no package/version line")
    return match.group("pkg"), int(match.group("code")), match.group("vname")


def is_debuggable(badging: str) -> bool:
    return "application-debuggable" in badging


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--min-version-code", type=int, default=0)
    parser.add_argument("--require-not-debuggable", action="store_true")
    parser.add_argument("--aapt2", default="aapt2")
    args = parser.parse_args()

    if not args.apk.is_file():
        print(f"APK not found: {args.apk}", file=sys.stderr)
        return 1

    expected_code = version_code_from_name(args.version_name)
    badging = subprocess.run(
        [args.aapt2, "dump", "badging", str(args.apk)],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    package_name, actual_code, actual_name = parse_badging(badging)

    print(
        f"{args.apk}: package={package_name} versionName={actual_name} "
        f"versionCode={actual_code} (expected {args.version_name}/{expected_code})"
    )

    failures = []
    if actual_name != args.version_name:
        failures.append(
            f"versionName is {actual_name}, expected {args.version_name}"
        )
    if actual_code != expected_code:
        failures.append(
            f"versionCode is {actual_code}, expected {expected_code} "
            f"for {args.version_name}"
        )
    if actual_code < args.min_version_code:
        failures.append(
            f"versionCode {actual_code} is below the minimum installable "
            f"versionCode {args.min_version_code}"
        )
    if args.require_not_debuggable and is_debuggable(badging):
        failures.append("APK is debuggable; release APKs must set debuggable=false")

    for failure in failures:
        print(f"ERROR: {failure}", file=sys.stderr)
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
