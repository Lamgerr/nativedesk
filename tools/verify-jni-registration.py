#!/usr/bin/env python3
"""Fail when libXlorie registers a JNI method that its Java class does not declare."""

import argparse
import re
import shutil
import struct
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

REGISTRATIONS = (
    ("com.termux.x11.LorieView", ROOT / "lorie/src/main/cpp/lorie/activity/activity.cpp",
     "static constexpr JNINativeMethod methods[]"),
    ("com.termux.x11.MainActivity", ROOT / "lorie/src/main/cpp/lorie/activity/activity.cpp",
     "static JNINativeMethod mainActivityMethods[]"),
    ("com.termux.x11.CmdEntryPoint", ROOT / "lorie/src/main/cpp/lorie/cmdentrypoint.cpp",
     "static JNINativeMethod methods[]"),
)

METHOD_RE = re.compile(r'\{\s*"([^"]+)"\s*,\s*"([^"]+)"')


def parse_registrations():
    result = []
    for class_name, source, marker in REGISTRATIONS:
        text = source.read_text(encoding="utf-8")
        start = text.index(marker)
        end = text.index("};", start)
        methods = METHOD_RE.findall(text[start:end])
        if not methods:
            raise SystemExit(f"no JNI methods found in {source}: {marker}")
        result.append((class_name, methods))
    return result


def find_class_file(class_name):
    relative = class_name.replace(".", "/") + ".class"
    for base in (ROOT / "app/build/intermediates", ROOT / "lorie/build/intermediates"):
        if not base.exists():
            continue
        for candidate in base.rglob(relative):
            return candidate
    return None


def javap_natives(class_name, class_file):
    javap = shutil.which("javap")
    if not javap:
        raise SystemExit("javap not found; install a JDK before running this check")
    classpath = class_file.parents[len(class_name.split(".")) - 1]
    output = subprocess.check_output(
        [javap, "-p", "-s", "-classpath", str(classpath), class_name],
        text=True,
    )
    natives = {}
    current = None
    for line in output.splitlines():
        match = re.search(r"\bnative\b[^;]*\b([A-Za-z_$][\w$]*)\s*\([^;]*\);", line)
        if match:
            current = match.group(1)
            continue
        match = re.match(r"\s*descriptor:\s*(\S+)", line)
        if match and current:
            natives[current] = match.group(1)
            current = None
    return natives


def read_uleb128(data, offset):
    result = 0
    shift = 0
    while True:
        byte = data[offset]
        offset += 1
        result |= (byte & 0x7f) << shift
        if not byte & 0x80:
            return result, offset
        shift += 7


def dex_class_descriptors(data):
    if data[:4] != b"dex\n":
        return []
    string_ids_size, string_ids_off = struct.unpack_from("<II", data, 0x38)
    type_ids_size, type_ids_off = struct.unpack_from("<II", data, 0x40)
    class_defs_size, class_defs_off = struct.unpack_from("<II", data, 0x60)

    strings = []
    for index in range(string_ids_size):
        string_off = struct.unpack_from("<I", data, string_ids_off + index * 4)[0]
        _, string_off = read_uleb128(data, string_off)
        end = data.index(b"\0", string_off)
        strings.append(data[string_off:end].decode("utf-8", "replace"))

    descriptors = []
    for index in range(class_defs_size):
        class_idx = struct.unpack_from("<I", data, class_defs_off + index * 32)[0]
        type_idx = struct.unpack_from("<I", data, type_ids_off + class_idx * 4)[0]
        descriptors.append(strings[type_idx])
    return descriptors


def verify_apk(apk):
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        dex_names = [n for n in names if re.fullmatch(r"classes\d*\.dex", n)]
        if not dex_names:
            raise SystemExit(f"{apk}: no classes.dex is present")
        main_activity_count = sum(
            descriptor == "Lcom/termux/x11/MainActivity;"
            for name in dex_names
            for descriptor in dex_class_descriptors(archive.read(name))
        )
        if main_activity_count == 0:
            raise SystemExit(f"{apk}: MainActivity is missing from the dex files")
        if main_activity_count > 1:
            raise SystemExit(f"{apk}: MainActivity is defined more than once")

        so_names = [n for n in names if n.startswith("lib/") and n.endswith("/libXlorie.so")]
        if not so_names:
            raise SystemExit(f"{apk}: libXlorie.so is missing")
        so_data = archive.read(so_names[0])

    failures = []
    for class_name, methods in parse_registrations():
        class_file = find_class_file(class_name)
        if class_file is None:
            failures.append(f"{class_name}: compiled class not found")
            continue
        natives = javap_natives(class_name, class_file)
        for name, signature in methods:
            if name.encode() not in so_data:
                failures.append(f"{class_name}.{name}: name missing from libXlorie.so")
            actual = natives.get(name)
            if actual is None:
                failures.append(f"{class_name}.{name}{signature}: not declared native in compiled class")
            elif actual != signature:
                failures.append(
                    f"{class_name}.{name}: expected {signature}, compiled class has {actual}"
                )
    return failures


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", nargs="+", type=Path)
    args = parser.parse_args()

    failures = []
    for apk in args.apk:
        failures.extend(verify_apk(apk))
    if failures:
        print("JNI registration check failed:", file=sys.stderr)
        for failure in failures:
            print("  " + failure, file=sys.stderr)
        return 1
    print("JNI registrations match compiled Java classes")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
