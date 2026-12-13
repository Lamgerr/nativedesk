#!/usr/bin/env python3
"""Fail the build when libXlorie is not packaged for arm64 or the only load
strategy is the compressed APK entry."""

import argparse
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENTRY = ROOT / "lorie/src/main/java/com/termux/x11/CmdEntryPoint.java"


def verify_apk(apk):
    failures = []
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        if "lib/arm64-v8a/libXlorie.so" not in names:
            failures.append(f"{apk}: lib/arm64-v8a/libXlorie.so is missing")
        dexes = [n for n in names if re.fullmatch(r"classes\d*\.dex", n)]
        if not dexes:
            failures.append(f"{apk}: no classes.dex is present")
            return failures
        dex = b"".join(archive.read(name) for name in dexes)

    for needle in (b"ND_X11_NATIVE_DIR", b"ND_X11_LOG", b"Xlorie"):
        if needle not in dex:
            failures.append(f"{apk}: compiled CmdEntryPoint is missing {needle.decode()}")
    return failures


def verify_source():
    text = ENTRY.read_text(encoding="utf-8")
    failures = []
    for needle in ("ND_X11_NATIVE_DIR", "X11NativeLoader.attempts", "System.loadLibrary"):
        if needle not in text:
            failures.append(f"{ENTRY}: missing {needle}")
    if "getResource(\"lib/" in text:
        failures.append(f"{ENTRY}: still uses the APK-internal resource as its load path")
    return failures


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", nargs="+", type=Path)
    args = parser.parse_args()
    failures = verify_source()
    for apk in args.apk:
        failures.extend(verify_apk(apk))
    if failures:
        print("X11 native loader check failed:", file=sys.stderr)
        for failure in failures:
            print("  " + failure, file=sys.stderr)
        return 1
    print("libXlorie.so is packaged for arm64 and the loader has absolute candidates")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
