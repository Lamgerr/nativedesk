#!/usr/bin/env python3
"""Fail when libXlorie registers a JNI method that its Java class does not declare."""

import argparse
import re
import struct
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
ACC_NATIVE = 0x0100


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


class Dex:
    def __init__(self, data):
        if data[:4] != b"dex\n":
            raise ValueError("not a dex file")
        self.data = data
        self.strings = self._read_strings()
        self.types = self._read_types()
        self.protos = self._read_protos()
        self.method_ids_size, self.method_ids_off = struct.unpack_from("<II", data, 0x58)

    def _read_strings(self):
        size, offset = struct.unpack_from("<II", self.data, 0x38)
        result = []
        for index in range(size):
            string_off = struct.unpack_from("<I", self.data, offset + index * 4)[0]
            _, string_off = read_uleb128(self.data, string_off)
            end = self.data.index(b"\0", string_off)
            result.append(self.data[string_off:end].decode("utf-8", "replace"))
        return result

    def _read_types(self):
        size, offset = struct.unpack_from("<II", self.data, 0x40)
        return [
            self.strings[struct.unpack_from("<I", self.data, offset + index * 4)[0]]
            for index in range(size)
        ]

    def _read_protos(self):
        size, offset = struct.unpack_from("<II", self.data, 0x48)
        result = []
        for index in range(size):
            _, return_type_idx, params_off = struct.unpack_from(
                "<III", self.data, offset + index * 12
            )
            params = []
            if params_off:
                count = struct.unpack_from("<I", self.data, params_off)[0]
                params = [
                    self.types[struct.unpack_from("<H", self.data, params_off + 4 + i * 2)[0]]
                    for i in range(count)
                ]
            result.append("(" + "".join(params) + ")" + self.types[return_type_idx])
        return result

    def class_descriptors(self):
        size, offset = struct.unpack_from("<II", self.data, 0x60)
        return [
            self.types[struct.unpack_from("<I", self.data, offset + index * 32)[0]]
            for index in range(size)
        ]

    def native_methods(self, class_name):
        descriptor = "L" + class_name.replace(".", "/") + ";"
        class_data_off = None
        size, offset = struct.unpack_from("<II", self.data, 0x60)
        for index in range(size):
            class_idx = struct.unpack_from("<I", self.data, offset + index * 32)[0]
            if self.types[class_idx] == descriptor:
                class_data_off = struct.unpack_from(
                    "<I", self.data, offset + index * 32 + 24
                )[0]
                break
        if class_data_off is None:
            return None
        if class_data_off == 0:
            return {}

        cursor = class_data_off
        static_fields, cursor = read_uleb128(self.data, cursor)
        instance_fields, cursor = read_uleb128(self.data, cursor)
        direct_methods, cursor = read_uleb128(self.data, cursor)
        virtual_methods, cursor = read_uleb128(self.data, cursor)

        for _ in range(static_fields + instance_fields):
            _, cursor = read_uleb128(self.data, cursor)
            _, cursor = read_uleb128(self.data, cursor)

        natives = {}
        for count, reset in ((direct_methods, True), (virtual_methods, True)):
            method_idx = 0
            for _ in range(count):
                diff, cursor = read_uleb128(self.data, cursor)
                method_idx += diff
                access_flags, cursor = read_uleb128(self.data, cursor)
                _, cursor = read_uleb128(self.data, cursor)
                if access_flags & ACC_NATIVE:
                    _, proto_idx, name_idx = struct.unpack_from(
                        "<HHI", self.data, self.method_ids_off + method_idx * 8
                    )
                    natives[self.strings[name_idx]] = self.protos[proto_idx]
        return natives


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


def verify_apk(apk):
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        dex_names = [n for n in names if re.fullmatch(r"classes\d*\.dex", n)]
        if not dex_names:
            raise SystemExit(f"{apk}: no classes.dex is present")
        dexes = [Dex(archive.read(name)) for name in dex_names]

        main_activity_count = sum(
            descriptor == "Lcom/termux/x11/MainActivity;"
            for dex in dexes
            for descriptor in dex.class_descriptors()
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
        natives = None
        for dex in dexes:
            found = dex.native_methods(class_name)
            if found is not None:
                natives = found
                break
        if natives is None:
            failures.append(f"{class_name}: class not found in the APK")
            continue
        for name, signature in methods:
            if name.encode() not in so_data:
                failures.append(f"{class_name}.{name}: name missing from libXlorie.so")
            actual = natives.get(name)
            if actual is None:
                failures.append(f"{class_name}.{name}{signature}: not declared native in the APK")
            elif actual != signature:
                failures.append(
                    f"{class_name}.{name}: expected {signature}, APK class has {actual}"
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
    print("JNI registrations match the compiled classes in the APK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
