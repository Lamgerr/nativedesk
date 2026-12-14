#!/data/data/com.termux/files/usr/bin/python3
"""NativeDesk Settings — the desktop control panel for NativeDesk.

Runs inside the X11 desktop (XFCE & friends) and manages everything from
here: Termux properties and package mirror, PulseAudio devices for Linux
apps, and — through the Android device bridge
($HOME/.nativedesk/bridge/*.json, served by NativeDeskDeviceBridge in the
Android app) — Bluetooth microphone/speaker routing, Wi-Fi scan/connect,
camera capture, battery and permissions. Bluetooth audio inputs do not
exist in Termux/PulseAudio, so they are enumerated and selected on the
Android side and tested with a live microphone level measurement.

GTK3/PyGObject, no other dependencies beyond pactl (PulseAudio) at runtime.
"""

import getpass
import json
import os
import re
import shutil
import socket
import struct
import subprocess
import sys
import threading
import time
import uuid
from pathlib import Path

if __name__ == "__main__" and len(sys.argv) > 1 and sys.argv[1] in ("-h", "--help"):
    print("usage: nativedesk-settings [--help]")
    print("Open the NativeDesk control panel inside the desktop.")
    raise SystemExit(0)

import gi

gi.require_version("Gtk", "3.0")
from gi.repository import GLib, Gtk  # noqa: E402

HOME = Path(os.environ.get("HOME", "~")).expanduser()
PREFIX = Path(os.environ.get("PREFIX") or (HOME.parent / "usr"))
BRIDGE_DIR = HOME / ".nativedesk" / "bridge"
STATE_DIR = HOME / ".nativedesk"
PROFILE = STATE_DIR / "nativedesk-minimal.conf"
PROPS_FILE = HOME / ".termux" / "termux.properties"
APT_SOURCES = [
    PREFIX / "etc/apt/sources.list",
    *sorted((PREFIX / "etc/apt/sources.list.d").glob("*.list")),
    *sorted((PREFIX / "etc/apt/sources.list.d").glob("*.sources")),
]
TERMUX_MIRRORS = PREFIX / "etc/termux/mirrors"
CHOSEN_MIRROR = PREFIX / "etc/termux/chosen_mirrors"
MIRROR_FILES = {
    "grimler.se": TERMUX_MIRRORS / "europe/grimler.se",
    "packages-cf.termux.dev": TERMUX_MIRRORS / "default",
}
MIRROR_URLS = {
    "grimler.se": "https://grimler.se/termux/termux-{}",
    "packages-cf.termux.dev": "https://packages-cf.termux.dev/apt/termux-{}",
}
MIRROR_URL_RE = re.compile(r"https?://[^\s]*/termux-(main|x11|root)")


def selected_mirror():
    """Return the mirror pkg will use, following chosen_mirrors when present."""
    try:
        text = CHOSEN_MIRROR.resolve().read_text(errors="ignore")
    except OSError:
        text = ""
    if "grimler.se" in text:
        return "grimler.se"
    if "packages-cf.termux.dev" in text or "packages.termux.dev" in text:
        return "packages-cf.termux.dev"
    for source in APT_SOURCES:
        try:
            text = source.read_text(errors="ignore")
        except OSError:
            continue
        if "grimler.se" in text:
            return "grimler.se"
    return "packages-cf.termux.dev"


def pin_mirror(mirror):
    """Point chosen_mirrors at the mirror file so pkg stops choosing randomly."""
    mirror_file = MIRROR_FILES.get(mirror)
    if mirror_file is None:
        return
    if not mirror_file.is_file():
        mirror_file = TERMUX_MIRRORS / f"{mirror}.mirror"
        mirror_file.parent.mkdir(parents=True, exist_ok=True)
        lines = [f'MAIN="{MIRROR_URLS[mirror].format("main")}"',
                 f'ROOT="{MIRROR_URLS[mirror].format("root")}"',
                 f'X11="{MIRROR_URLS[mirror].format("x11")}"']
        mirror_file.write_text("WEIGHT=4\n" + "\n".join(lines) + "\n")
    try:
        if CHOSEN_MIRROR.is_symlink() or CHOSEN_MIRROR.is_file():
            CHOSEN_MIRROR.unlink()
        elif CHOSEN_MIRROR.is_dir():
            shutil.rmtree(CHOSEN_MIRROR)
        CHOSEN_MIRROR.symlink_to(mirror_file)
    except OSError:
        pass

def read_profile_value(key, fallback=""):
    """Read a shell-style KEY=value line without executing the profile."""
    try:
        for line in PROFILE.read_text(errors="ignore").splitlines():
            line = line.strip()
            if line.startswith(f"{key}="):
                value = line.split("=", 1)[1].strip()
                return value.strip('"').strip("'") or fallback
    except OSError:
        pass
    return fallback


def write_profile_value(key, value):
    try:
        STATE_DIR.mkdir(parents=True, exist_ok=True)
        lines = PROFILE.read_text(errors="ignore").splitlines() if PROFILE.is_file() else []
    except OSError:
        lines = []
    replaced = False
    for index, line in enumerate(lines):
        if line.strip().startswith(f"{key}="):
            lines[index] = f"{key}={value}"
            replaced = True
            break
    if not replaced:
        lines.append(f"{key}={value}")
    PROFILE.write_text("\n".join(lines) + "\n")


def recommended_graphics_backend():
    """Use Android GPU properties when the user leaves the backend on Auto."""
    for prop in ("ro.hardware.vulkan", "ro.hardware"):
        rc, output = run_cmd(["getprop", prop], timeout=2)
        hint = output.lower() if rc == 0 else ""
        if "adreno" in hint or "freedreno" in hint:
            return "adreno"
        if "mali" in hint or "powervr" in hint:
            return "virgl"
    return "virgl"


CSS = b"""
.nativedesk-window { }
.sidebar { background: rgba(128,128,128,0.10); border-radius: 18px; padding: 10px; }
.nav-button { border-radius: 12px; padding: 10px 14px; transition: all 180ms ease-in-out; }
.nav-button:hover { background: rgba(47,125,225,0.16); }
.nav-button.active { background: #2f7de1; color: #ffffff; }
.card { background: rgba(128,128,128,0.12); border-radius: 16px; padding: 14px; transition: all 180ms ease-in-out; }
.card-title { font-weight: bold; font-size: 15px; }
.section-accent { color: #2f7de1; font-weight: bold; }
.dim { opacity: 0.65; }
levelbar trough { border-radius: 8px; }
levelbar block { border-radius: 8px; }
"""


def run_cmd(args, timeout=10):
    try:
        proc = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
        return proc.returncode, (proc.stdout or "") + (proc.stderr or "")
    except Exception as exc:  # noqa: BLE001 - settings UI must not crash
        return -1, str(exc)


# --------------------------------------------------------------------- bridge


class Bridge:
    """File protocol with NativeDeskDeviceBridge (Android side)."""

    def __init__(self):
        BRIDGE_DIR.mkdir(parents=True, exist_ok=True)

    def status(self):
        try:
            return json.loads((BRIDGE_DIR / "status.json").read_text())
        except Exception:
            return {}

    def request(self, payload, callback, timeout=30):
        request_id = uuid.uuid4().hex
        payload = dict(payload)
        payload["id"] = request_id
        tmp = BRIDGE_DIR / "request.json.tmp"
        try:
            tmp.write_text(json.dumps(payload))
            tmp.replace(BRIDGE_DIR / "request.json")
        except Exception as exc:  # noqa: BLE001
            GLib.idle_add(callback, {"ok": False, "message": f"Could not write bridge request: {exc}"})
            return

        def poll():
            deadline = time.time() + timeout
            while time.time() < deadline:
                try:
                    response = json.loads((BRIDGE_DIR / "response.json").read_text())
                    if response.get("id") == request_id:
                        GLib.idle_add(callback, response)
                        return
                except Exception:
                    pass
                time.sleep(0.25)
            GLib.idle_add(
                callback,
                {
                    "ok": False,
                    "message": "Device bridge did not respond. Open the NativeDesk app once so the bridge service starts, then try again.",
                },
            )

        threading.Thread(target=poll, daemon=True).start()

    def request_sync(self, payload, timeout=30):
        request_id = uuid.uuid4().hex
        payload = dict(payload)
        payload["id"] = request_id
        tmp = BRIDGE_DIR / "request.json.tmp"
        tmp.write_text(json.dumps(payload))
        tmp.replace(BRIDGE_DIR / "request.json")
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                response = json.loads((BRIDGE_DIR / "response.json").read_text())
                if response.get("id") == request_id:
                    return response
            except Exception:
                pass
            time.sleep(0.25)
        return {"ok": False, "message": "Device bridge did not respond. Open the NativeDesk app once so the bridge service starts."}


def _cbor_decode(data, pos=0):
    """Minimal CBOR decoder for CTAP responses (ints, bytes, text, lists, maps)."""
    initial = data[pos]
    pos += 1
    major, info = initial >> 5, initial & 0x1F

    def argument(info, pos):
        if info < 24:
            return info, pos
        if info == 24:
            return data[pos], pos + 1
        if info == 25:
            return struct.unpack_from(">H", data, pos)[0], pos + 2
        if info == 26:
            return struct.unpack_from(">I", data, pos)[0], pos + 4
        if info == 27:
            return struct.unpack_from(">Q", data, pos)[0], pos + 8
        raise ValueError(f"unsupported CBOR info {info}")

    if major == 0:
        value, pos = argument(info, pos)
        return value, pos
    if major == 1:
        value, pos = argument(info, pos)
        return -1 - value, pos
    if major in (2, 3):
        length, pos = argument(info, pos)
        raw = data[pos:pos + length]
        return (raw if major == 2 else raw.decode("utf-8")), pos + length
    if major == 4:
        length, pos = argument(info, pos)
        items = []
        for _ in range(length):
            item, pos = _cbor_decode(data, pos)
            items.append(item)
        return items, pos
    if major == 5:
        length, pos = argument(info, pos)
        result = {}
        for _ in range(length):
            key, pos = _cbor_decode(data, pos)
            value, pos = _cbor_decode(data, pos)
            result[key] = value
        return result, pos
    if major == 7:
        if info == 20:
            return False, pos
        if info == 21:
            return True, pos
        if info == 22:
            return None, pos
    raise ValueError(f"unsupported CBOR major {major}")


# ------------------------------------------------------------------ termux.conf


BOOL_PROPS = [
    ("disable-file-share-receiver", "Disable file share receiver", "Don't offer NativeDesk as a share target."),
    ("disable-file-view-receiver", "Disable file view receiver", "Don't offer NativeDesk as a file viewer."),
    ("disable-hardware-keyboard-shortcuts", "Disable hardware keyboard shortcuts", "Don't intercept hardware keyboard shortcuts."),
    ("disable-terminal-session-change-toast", "No session-change toast", "Hide the toast when switching terminal sessions."),
    ("hide-soft-keyboard-on-startup", "Hide soft keyboard on startup", "Start with the soft keyboard hidden."),
    ("use-black-ui", "Black UI", "Use a pure-black terminal background."),
    ("ctrl-space-workaround", "Ctrl+Space workaround", "Work around Ctrl+Space handling."),
    ("fullscreen", "Fullscreen terminal", "Terminal activity uses fullscreen."),
    ("use-fullscreen-workaround", "Fullscreen workaround", "Work around fullscreen issues on some devices."),
    ("terminal-onclick-url-open", "Open links on tap", "Tap a URL in the terminal to open it."),
    ("extra-keys-text-all-caps", "Extra keys in ALL CAPS", "Show the extra-keys row in uppercase."),
    ("enforce-char-based-input", "Char-based input", "Suppress suggestions and CJK composition."),
]
ENUM_PROPS = {
    "bell-character": (["vibrate", "beep", "ignore"], "Terminal bell"),
    "terminal-cursor-style": (["block", "underline", "bar"], "Cursor style"),
    "volume-keys": (["virtual", "volume"], "Volume keys"),
    "back-key": (["back", "escape"], "Back key"),
}
TEXT_PROPS = [
    ("extra-keys", "Extra keys (JSON-like list)"),
    ("default-working-directory", "Default working directory"),
    ("shortcut.create-session", "New-session shortcut, e.g. ctrl+alt+n"),
]


def read_properties():
    props = {}
    try:
        for line in PROPS_FILE.read_text().splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            props[key.strip()] = value.strip()
    except FileNotFoundError:
        pass
    return props


def write_properties(updates):
    PROPS_FILE.parent.mkdir(parents=True, exist_ok=True)
    lines = []
    try:
        lines = PROPS_FILE.read_text().splitlines()
    except FileNotFoundError:
        pass
    remaining = dict(updates)
    out = []
    for line in lines:
        stripped = line.strip()
        key = stripped.split("=", 1)[0].strip() if "=" in stripped and not stripped.startswith("#") else None
        if key in remaining:
            out.append(f"{key}={remaining.pop(key)}")
        else:
            out.append(line)
    for key, value in remaining.items():
        out.append(f"{key}={value}")
    PROPS_FILE.write_text("\n".join(out) + "\n")


# ------------------------------------------------------------------------ pactl


def pactl_rows(kind):
    rc, out = run_cmd(["pactl", "list", kind, "short"])
    rows = []
    if rc != 0:
        return rows
    for line in out.splitlines():
        parts = line.split("\t") if "\t" in line else line.split(None, 4)
        if len(parts) >= 2:
            rows.append({"id": parts[0], "name": parts[1], "state": parts[4] if len(parts) > 4 else ""})
    return rows


def pactl_default(kind):
    rc, out = run_cmd(["pactl", f"get-default-{kind}"])
    if rc == 0 and out.strip():
        return out.strip().splitlines()[0].strip()
    rc, out = run_cmd(["pactl", "info"])
    wanted = "Default Sink:" if kind == "sink" else "Default Source:"
    for line in out.splitlines():
        if line.startswith(wanted):
            return line.split(":", 1)[1].strip()
    return ""


def sync_android_audio_defaults():
    """Point PulseAudio defaults at the Android sink/source after routing."""
    changed = False
    for kind, setter in (("sink", "set-default-sink"), ("source", "set-default-source")):
        rows = pactl_rows(kind)
        rows.sort(key=lambda row: 0 if "aaudio" in row["name"].lower() else 1)
        for row in rows:
            name = row["name"].lower()
            if "aaudio" in name or "sles" in name:
                rc, _ = run_cmd(["pactl", setter, row["name"]])
                changed = changed or rc == 0
                break
    return changed


# ------------------------------------------------------------------------- app


class SettingsWindow(Gtk.Window):
    def __init__(self):
        super().__init__(title="NativeDesk Settings")
        self.set_default_size(940, 640)
        self.set_position(Gtk.WindowPosition.CENTER)
        self.bridge = Bridge()
        self._signatures = {}

        provider = Gtk.CssProvider()
        provider.load_from_data(CSS)
        Gtk.StyleContext.add_provider_for_screen(
            __import__("gi.repository", fromlist=["Gdk"]).Gdk.Screen.get_default(),
            provider,
            Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION,
        )

        header = Gtk.HeaderBar()
        header.set_show_close_button(True)
        header.set_title("NativeDesk Settings")
        header.set_subtitle("Termux · audio · Wi-Fi · camera")
        self.set_titlebar(header)

        body = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        body.set_margin_top(12)
        body.set_margin_bottom(12)
        body.set_margin_start(12)
        body.set_margin_end(12)
        self.add(body)

        self.stack = Gtk.Stack()
        self.stack.set_transition_type(Gtk.StackTransitionType.CROSSFADE)
        self.stack.set_transition_duration(250)
        self.stack.set_hexpand(True)

        pages = [
            ("overview", "Overview", self.build_overview),
            ("audio", "Audio", self.build_audio),
            ("wifi", "Wi-Fi", self.build_wifi),
            ("camera", "Camera", self.build_camera),
            ("passkey", "Passkeys", self.build_passkey),
            ("secrets", "Secrets", self.build_secrets),
            ("termux", "Termux", self.build_termux),
            ("system", "System", self.build_system),
        ]
        sidebar = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        sidebar.get_style_context().add_class("sidebar")
        sidebar.set_size_request(190, -1)
        self.nav_buttons = {}
        for page_id, title, builder in pages:
            button = Gtk.ToggleButton(label=title)
            button.set_alignment(0, 0.5)
            button.get_style_context().add_class("nav-button")
            button.connect("toggled", self._on_nav_toggled, page_id)
            sidebar.pack_start(button, False, False, 0)
            self.nav_buttons[page_id] = button
            self.stack.add_titled(builder(), page_id, title)
        body.pack_start(sidebar, False, False, 0)
        body.pack_start(self.stack, True, True, 0)
        self.nav_buttons["overview"].set_active(True)

        self.refresh_all()
        GLib.timeout_add(3000, self._refresh_timer)

    # ------------------------------------------------------------------ shell

    def _on_nav_toggled(self, button, page_id):
        if button.get_active():
            for other_id, other in self.nav_buttons.items():
                other.get_style_context().remove_class("active")
                if other_id != page_id:
                    other.set_active(False)
            button.get_style_context().add_class("active")
            self.stack.set_visible_child_name(page_id)
            self.refresh_all()

    def _refresh_timer(self):
        self.refresh_all()
        return True

    def show_message(self, text):
        dialog = Gtk.MessageDialog(
            transient_for=self, flags=0, message_type=Gtk.MessageType.INFO,
            buttons=Gtk.ButtonsType.OK, text=text,
        )
        dialog.run()
        dialog.destroy()

    def page_box(self):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=14)
        box.set_margin_top(6)
        box.set_margin_bottom(18)
        box.set_margin_start(6)
        box.set_margin_end(18)
        window = Gtk.ScrolledWindow()
        window.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        window.add(box)
        return box

    def card(self, parent, title):
        card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        card.get_style_context().add_class("card")
        heading = Gtk.Label(label=title)
        heading.get_style_context().add_class("card-title")
        heading.set_xalign(0)
        card.pack_start(heading, False, False, 0)
        parent.pack_start(card, False, False, 0)
        return card

    @staticmethod
    def label(text="", dim=False):
        label = Gtk.Label(label=text)
        label.set_xalign(0)
        label.set_line_wrap(True)
        if dim:
            label.get_style_context().add_class("dim")
        return label

    @staticmethod
    def clear(box):
        for child in box.get_children():
            box.remove(child)
            child.destroy()

    def switch_row(self, parent, title, subtitle, value, callback, sensitive=True):
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        texts = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
        texts.pack_start(self.label(title), False, False, 0)
        if subtitle:
            texts.pack_start(self.label(subtitle, dim=True), False, False, 0)
        texts.set_hexpand(True)
        switch = Gtk.Switch()
        switch.set_active(bool(value))
        switch.set_sensitive(sensitive)
        switch.connect("notify::active", lambda widget, _pspec: callback(widget.get_active()))
        row.pack_start(texts, True, True, 0)
        row.pack_end(switch, False, False, 0)
        parent.pack_start(row, False, False, 0)
        return row

    def choice_row(self, parent, title, subtitle, options, current, callback):
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        texts = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
        texts.pack_start(self.label(title), False, False, 0)
        if subtitle:
            texts.pack_start(self.label(subtitle, dim=True), False, False, 0)
        texts.set_hexpand(True)
        combo = Gtk.ComboBoxText()
        for label, value in options:
            combo.append(value, label)
        if not combo.set_active_id(current):
            combo.set_active(0)
        combo.connect("changed", lambda widget: callback(widget.get_active_id()))
        row.pack_start(texts, True, True, 0)
        row.pack_end(combo, False, False, 0)
        parent.pack_start(row, False, False, 0)
        return combo

    def button_row(self, parent, title, button_text, callback):
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        label = self.label(title)
        label.set_hexpand(True)
        button = Gtk.Button(label=button_text)
        button.get_style_context().add_class("nav-button")
        button.connect("clicked", lambda _widget: callback())
        row.pack_start(label, True, True, 0)
        row.pack_end(button, False, False, 0)
        parent.pack_start(row, False, False, 0)
        return button

    # --------------------------------------------------------------- overview

    def build_overview(self):
        page = self.page_box()
        self.overview_card = self.card(page, "Status")
        self.overview_labels = {}
        for key, title in [
            ("display", "Display"),
            ("audio", "Current audio device"),
            ("network", "Network"),
            ("battery", "Battery"),
            ("bridge", "Device bridge"),
        ]:
            value = self.label("…")
            self.overview_labels[key] = value
            row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
            name = self.label(title)
            name.set_size_request(150, -1)
            row.pack_start(name, False, False, 0)
            row.pack_start(value, True, True, 0)
            self.overview_card.pack_start(row, False, False, 0)
        storage_card = self.card(page, "Storage")
        self.storage_bar = Gtk.LevelBar(min_value=0, max_value=1)
        self.storage_text = self.label("", dim=True)
        storage_card.pack_start(self.storage_bar, False, False, 0)
        storage_card.pack_start(self.storage_text, False, False, 0)
        return page.get_parent()

    # ------------------------------------------------------------------ audio

    def build_audio(self):
        page = self.page_box()

        bt_card = self.card(page, "Bluetooth audio (Android routing)")
        bt_card.pack_start(
            self.label(
                "Termux/PulseAudio cannot see Bluetooth microphones, so they are selected here on the "
                "Android side. Pick your Bluetooth headset/mic once — recording apps then use it everywhere.",
                dim=True,
            ),
            False, False, 0,
        )
        self.bt_status = self.label("", dim=True)
        bt_card.pack_start(self.bt_status, False, False, 0)
        self.bt_inputs_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        self.bt_outputs_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        bt_card.pack_start(self.bt_inputs_box, False, False, 0)
        bt_card.pack_start(self.bt_outputs_box, False, False, 0)
        mic_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        test_button = Gtk.Button(label="Test microphone")
        test_button.get_style_context().add_class("nav-button")
        test_button.connect("clicked", lambda _w: self.test_microphone())
        self.mic_level = Gtk.LevelBar(min_value=-90, max_value=0, value=-90)
        self.mic_level.set_size_request(220, -1)
        self.mic_text = self.label("Mic test will record ~1s from the routed input (Bluetooth SCO included).", dim=True)
        mic_row.pack_start(test_button, False, False, 0)
        mic_row.pack_start(self.mic_level, False, False, 0)
        mic_row.pack_start(self.mic_text, True, True, 0)
        bt_card.pack_start(mic_row, False, False, 0)
        auto_button = Gtk.Button(label="Use automatic routing")
        auto_button.get_style_context().add_class("nav-button")
        auto_button.connect("clicked", lambda _w: self.bridge.request(
            {"action": "clear_audio_route"}, lambda resp: self._audio_route_done(resp)))
        bt_card.pack_start(auto_button, False, False, 0)

        android_card = self.card(page, "All Android audio devices")
        self.android_audio_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        android_card.pack_start(self.android_audio_box, False, False, 0)

        pa_card = self.card(page, "PulseAudio devices (Linux apps)")
        self.pa_status = self.label("", dim=True)
        pa_card.pack_start(self.pa_status, False, False, 0)
        self.pa_sinks_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        self.pa_sources_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        pa_card.pack_start(self.label("Outputs — click to set default"), False, False, 0)
        pa_card.pack_start(self.pa_sinks_box, False, False, 0)
        pa_card.pack_start(self.label("Inputs — click to set default"), False, False, 0)
        pa_card.pack_start(self.pa_sources_box, False, False, 0)
        volume_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        self.pa_volume = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 0, 150, 1)
        self.pa_volume.set_hexpand(True)
        self.pa_volume_label = self.label("")
        volume_row.pack_start(self.label("Default output volume"), False, False, 0)
        volume_row.pack_start(self.pa_volume, True, True, 0)
        volume_row.pack_start(self.pa_volume_label, False, False, 0)
        self.pa_volume.connect("button-release-event", self._on_volume_released)
        pa_card.pack_start(volume_row, False, False, 0)
        mute_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        self.pa_mute = Gtk.Switch()
        self.pa_mute.connect("notify::active", lambda w, _p: self._set_mute(w.get_active()))
        mute_texts = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
        mute_texts.set_hexpand(True)
        mute_texts.pack_start(self.label("Mute default output"), False, False, 0)
        mute_row.pack_start(mute_texts, True, True, 0)
        mute_row.pack_end(self.pa_mute, False, False, 0)
        pa_card.pack_start(mute_row, False, False, 0)
        pa_buttons = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        for text, args in (
            ("Start PulseAudio", ["pulseaudio", "--start", "--exit-idle-time=-1"]),
            ("Refresh devices", None),
        ):
            button = Gtk.Button(label=text)
            button.get_style_context().add_class("nav-button")
            if args:
                button.connect("clicked", lambda _w, a=args: (run_cmd(a, timeout=15), self.refresh_all()))
            else:
                button.connect("clicked", lambda _w: self.refresh_all())
            pa_buttons.pack_start(button, False, False, 0)
        pa_card.pack_start(pa_buttons, False, False, 0)
        return page.get_parent()

    def test_microphone(self):
        self.mic_text.set_text("Recording from the routed microphone… speak now.")
        self.bridge.request({"action": "mic_level"}, self._mic_done, timeout=20)

    def _mic_done(self, response):
        if response.get("ok"):
            level = float(response.get("levelDb", -90))
            self.mic_level.set_value(level)
            verdict = "audio is flowing" if level > -55 else "very quiet — check the mic is unmuted / SCO connected"
            self.mic_text.set_text(f"{response.get('message', '')} — {verdict}.")
        else:
            self.mic_text.set_text(response.get("message", "Microphone test failed."))

    def _set_mute(self, muted):
        sink = pactl_default("sink")
        if sink:
            run_cmd(["pactl", "set-sink-mute", sink, "1" if muted else "0"])

    def _on_volume_released(self, _widget, _event):
        sink = pactl_default("sink")
        if sink:
            value = int(self.pa_volume.get_value())
            run_cmd(["pactl", "set-sink-volume", sink, f"{value}%"])
            self.pa_volume_label.set_text(f"{value}%")
        return False

    def _audio_signature_refresh(self, status):
        audio = status.get("audio", {})
        signature = json.dumps(audio, sort_keys=True)
        if self._signatures.get("audio") == signature:
            return
        self._signatures["audio"] = signature

        inputs = audio.get("inputs", [])
        outputs = audio.get("outputs", [])
        comm = audio.get("communicationDevice") or {}
        comm_label = comm.get("label") or comm.get("typeName") or "automatic"

        self.clear(self.bt_inputs_box)
        self.clear(self.bt_outputs_box)
        bt_inputs = [d for d in inputs if d.get("bluetooth")]
        bt_outputs = [d for d in outputs if d.get("bluetooth")]
        if bt_inputs:
            self.bt_inputs_box.pack_start(self.label("Bluetooth microphones — tap Use to select"), False, False, 0)
            for device in bt_inputs:
                self._device_row(
                    self.bt_inputs_box,
                    f"{device.get('label')} ({device.get('typeName')})",
                    "Use as microphone",
                    lambda _w, d=device: self.bridge.request(
                        {"action": "set_audio_input", "deviceId": d.get("id")},
                        lambda resp: self._audio_route_done(resp)),
                )
        if bt_outputs:
            self.bt_outputs_box.pack_start(self.label("Bluetooth speakers/headphones — tap Use to select"), False, False, 0)
            for device in bt_outputs:
                self._device_row(
                    self.bt_outputs_box,
                    f"{device.get('label')} ({device.get('typeName')})",
                    "Use as output",
                    lambda _w, d=device: self.bridge.request(
                        {"action": "set_audio_output", "deviceId": d.get("id")},
                        lambda resp: self._audio_route_done(resp)),
                )
        if not bt_inputs and not bt_outputs:
            self.bt_inputs_box.pack_start(
                self.label("No Bluetooth audio device is connected. Pair a headset in Android Bluetooth settings, then press Refresh.", dim=True),
                False, False, 0,
            )
        sco = "Bluetooth SCO is ON" if audio.get("bluetoothScoOn") else "Bluetooth SCO is off"
        self.bt_status.set_text(f"Current communication device: {comm_label} · {sco}")

        self.clear(self.android_audio_box)
        for device in inputs:
            self._device_row(
                self.android_audio_box,
                f"Mic: {device.get('label')} ({device.get('typeName')})",
                "Use input",
                lambda _w, d=device: self.bridge.request(
                    {"action": "set_audio_input", "deviceId": d.get("id")},
                    lambda resp: self._audio_route_done(resp)),
            )
        for device in outputs:
            self._device_row(
                self.android_audio_box,
                f"Out: {device.get('label')} ({device.get('typeName')})",
                "Use output",
                lambda _w, d=device: self.bridge.request(
                    {"action": "set_audio_output", "deviceId": d.get("id")},
                    lambda resp: self._audio_route_done(resp)),
            )
        if not inputs and not outputs:
            self.android_audio_box.pack_start(self.label("Device bridge offline — open the NativeDesk app once.", dim=True), False, False, 0)

    def _device_row(self, parent, text, button_text, callback):
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        label = self.label(text)
        label.set_hexpand(True)
        button = Gtk.Button(label=button_text)
        button.get_style_context().add_class("nav-button")
        button.connect("clicked", callback)
        row.pack_start(label, True, True, 0)
        row.pack_end(button, False, False, 0)
        parent.pack_start(row, False, False, 0)

    def _pulse_refresh(self):
        sinks = pactl_rows("sink")
        sources = pactl_rows("source")
        if not sinks and not sources:
            self.pa_status.set_text("PulseAudio is not reachable (no pactl devices). Start it above, or launch a desktop app that starts it.")
            return
        self.pa_status.set_text("Linux apps use these PulseAudio devices; Android routing above decides the physical device.")
        default_sink = pactl_default("sink")
        default_source = pactl_default("source")
        self.clear(self.pa_sinks_box)
        for row in sinks:
            mark = " ● default" if row["name"] == default_sink else ""
            self._device_row(
                self.pa_sinks_box, f"{row['name']} ({row['state']}){mark}", "Set default",
                lambda _w, name=row["name"]: (run_cmd(["pactl", "set-default-sink", name]), self.refresh_all()),
            )
        self.clear(self.pa_sources_box)
        for row in sources:
            mark = " ● default" if row["name"] == default_source else ""
            self._device_row(
                self.pa_sources_box, f"{row['name']} ({row['state']}){mark}", "Set default",
                lambda _w, name=row["name"]: (run_cmd(["pactl", "set-default-source", name]), self.refresh_all()),
            )
        if default_sink:
            rc, out = run_cmd(["pactl", "get-sink-volume", default_sink])
            match = re.search(r"(\d+)%", out)
            if rc == 0 and match:
                value = int(match.group(1))
                self.pa_volume.set_value(value)
                self.pa_volume_label.set_text(f"{value}%")
            rc, out = run_cmd(["pactl", "get-sink-mute", default_sink])
            self.pa_mute.set_active(out.strip().lower().endswith("yes"))

    # ------------------------------------------------------------------- wifi

    def build_wifi(self):
        page = self.page_box()
        card = self.card(page, "Wi-Fi (Android managed)")
        card.pack_start(
            self.label("Wi-Fi is managed by Android — this page talks to the real Android Wi-Fi service, not a fake Ethernet device. Connecting asks for approval in the Android system dialog.", dim=True),
            False, False, 0,
        )
        self.wifi_status = self.label("…")
        card.pack_start(self.wifi_status, False, False, 0)
        self.wifi_toggle = Gtk.Switch()
        toggle_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        toggle_texts = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
        toggle_texts.set_hexpand(True)
        toggle_texts.pack_start(self.label("Wi-Fi power"), False, False, 0)
        toggle_row.pack_start(toggle_texts, True, True, 0)
        toggle_row.pack_end(self.wifi_toggle, False, False, 0)
        self.wifi_toggle.connect("notify::active", self._on_wifi_toggled)
        card.pack_start(toggle_row, False, False, 0)

        actions = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        scan_button = Gtk.Button(label="Scan")
        scan_button.get_style_context().add_class("nav-button")
        scan_button.connect("clicked", lambda _w: self._wifi_scan())
        disconnect_button = Gtk.Button(label="Disconnect suggestions")
        disconnect_button.get_style_context().add_class("nav-button")
        disconnect_button.connect("clicked", lambda _w: self.bridge.request(
            {"action": "wifi_disconnect"}, lambda resp: self._bridge_done(resp, refresh=True)))
        actions.pack_start(scan_button, False, False, 0)
        actions.pack_start(disconnect_button, False, False, 0)
        settings_button = Gtk.Button(label="Android Wi-Fi settings")
        settings_button.get_style_context().add_class("nav-button")
        settings_button.connect("clicked", lambda _w: self.bridge.request(
            {"action": "wifi_open_settings"}, lambda resp: self._bridge_done(resp)))
        actions.pack_start(settings_button, False, False, 0)
        card.pack_start(actions, False, False, 0)

        list_card = self.card(page, "Network results")
        self.wifi_list_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        list_card.pack_start(self.wifi_list_box, False, False, 0)

        saved_card = self.card(page, "Saved by NativeDesk")
        saved_card.pack_start(self.label("Networks NativeDesk suggested. Forgetting one removes it from Android's suggestion list.", dim=True), False, False, 0)
        self.wifi_saved_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        saved_card.pack_start(self.wifi_saved_box, False, False, 0)
        return page.get_parent()

    def _on_wifi_toggled(self, widget, _pspec):
        if getattr(self, "_wifi_updating", False):
            return
        self.bridge.request(
            {"action": "wifi_set_enabled", "enabled": widget.get_active()},
            lambda resp: self._bridge_done(resp, refresh=True), timeout=15)

    def _wifi_scan(self):
        self.wifi_status.set_text("Scanning…")
        self.bridge.request({"action": "wifi_scan"}, lambda resp: self._bridge_done(resp, refresh=False))
        GLib.timeout_add(3500, lambda: (self.refresh_all(), False)[1])

    def _wifi_signature_refresh(self, status):
        wifi = status.get("wifi", {})
        signature = json.dumps(wifi, sort_keys=True)
        if self._signatures.get("wifi") == signature:
            return
        self._signatures["wifi"] = signature
        ssid = wifi.get("ssid") or ""
        connected = ssid and ssid != "<unknown ssid>"
        network = status.get("network", {})
        detail = ""
        if network.get("gateway"):
            detail += f" · gateway {network.get('gateway')}"
        if network.get("dns"):
            detail += f" · DNS {network.get('dns')}"
        self.wifi_status.set_text(
            f"{'Connected to ' + ssid if connected else 'Not connected'}"
            + (f" · {wifi.get('ip')}" if wifi.get("ip") else "")
            + (f" · {wifi.get('linkSpeedMbps')} Mbps · {wifi.get('frequencyMHz')} MHz" if wifi.get("frequencyMHz") else "")
            + detail
        )
        self._wifi_updating = True
        self.wifi_toggle.set_active(bool(wifi.get("enabled")))
        self._wifi_updating = False
        self.clear(self.wifi_saved_box)
        suggestions = wifi.get("suggestions") or []
        if suggestions:
            for item in suggestions:
                self._device_row(
                    self.wifi_saved_box, str(item.get("ssid")), "Forget",
                    lambda _w, s=item.get("ssid"): self.bridge.request(
                        {"action": "wifi_forget", "ssid": s},
                        lambda resp: self._bridge_done(resp, refresh=True)),
                )
        else:
            self.wifi_saved_box.pack_start(self.label("No networks saved by NativeDesk yet.", dim=True), False, False, 0)
        self.clear(self.wifi_list_box)
        results = wifi.get("scanResults") or []
        if not results:
            self.wifi_list_box.pack_start(self.label("No scan results yet — press Scan (nearby Wi-Fi permission may be required).", dim=True), False, False, 0)
            return
        for network in results:
            security = network.get("security", "open")
            title = f"{network.get('ssid')} · {network.get('level')} dBm · {'open' if security == 'open' else security.upper()}"
            self._device_row(
                self.wifi_list_box, title, "Connect",
                lambda _w, n=network: self._wifi_connect_dialog(n),
            )

    def _wifi_connect_dialog(self, network):
        ssid = network.get("ssid", "")
        security = network.get("security", "open")
        dialog = Gtk.Dialog(title=f"Connect to {ssid}", transient_for=self, flags=0)
        dialog.add_button("Cancel", Gtk.ResponseType.CANCEL)
        dialog.add_button("Connect", Gtk.ResponseType.OK)
        box = dialog.get_content_area()
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)
        entry = None
        if security != "open":
            box.pack_start(self.label("Password" + (" (WPA3)" if security == "wpa3" else "")), False, False, 0)
            entry = Gtk.Entry()
            entry.set_visibility(False)
            entry.set_invisible_char("●")
            box.pack_start(entry, False, False, 0)
        else:
            box.pack_start(self.label("Open network — no password needed."), False, False, 0)
        dialog.show_all()
        response = dialog.run()
        passphrase = entry.get_text() if entry else ""
        dialog.destroy()
        if response == Gtk.ResponseType.OK:
            self.bridge.request(
                {"action": "wifi_connect", "ssid": ssid, "passphrase": passphrase, "security": security},
                lambda resp: self._bridge_done(resp, refresh=True), timeout=30,
            )

    # ----------------------------------------------------------------- camera

    def build_camera(self):
        page = self.page_box()
        card = self.card(page, "Android camera")
        card.pack_start(
            self.label("Take a still photo with the real Android camera. Pictures are saved to ~/Pictures/NativeDesk.", dim=True),
            False, False, 0,
        )
        self.camera_status = self.label("", dim=True)
        card.pack_start(self.camera_status, False, False, 0)
        self.camera_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        card.pack_start(self.camera_box, False, False, 0)
        self.camera_image = Gtk.Image()
        card.pack_start(self.camera_image, False, False, 0)
        self.camera_path = self.label("", dim=True)
        card.pack_start(self.camera_path, False, False, 0)
        open_button = Gtk.Button(label="Open Pictures/NativeDesk folder")
        open_button.get_style_context().add_class("nav-button")
        open_button.connect("clicked", lambda _w: run_cmd(["xdg-open", str(HOME / "Pictures/NativeDesk")]))
        card.pack_start(open_button, False, False, 0)
        return page.get_parent()

    def _camera_signature_refresh(self, status):
        cameras = status.get("cameras", [])
        signature = json.dumps(cameras, sort_keys=True)
        if self._signatures.get("camera") == signature:
            return
        self._signatures["camera"] = signature
        permissions = status.get("permissions", {})
        granted = permissions.get("camera", False)
        self.camera_status.set_text(
            "Camera permission granted." if granted else "Camera permission not granted yet — press Use camera and approve the Android prompt."
        )
        self.clear(self.camera_box)
        for camera in cameras:
            max_jpeg = camera.get("maxJpeg") or []
            res_text = f"{max_jpeg[0]}×{max_jpeg[1]}" if len(max_jpeg) == 2 else "unknown"
            title = f"{camera.get('facing', 'camera')} camera {camera.get('id')} · up to {res_text}" + (" · flash" if camera.get("flash") else "")
            self._device_row(
                self.camera_box, title, "Take photo",
                lambda _w, cam=camera: self._take_photo(cam),
            )
        if not cameras:
            self.camera_box.pack_start(self.label("No cameras reported by the device bridge.", dim=True), False, False, 0)

    def _take_photo(self, camera):
        self.camera_path.set_text("Capturing…")
        self.bridge.request(
            {"action": "camera_capture", "cameraId": camera.get("id", ""), "facing": camera.get("facing", "back")},
            self._photo_done, timeout=35,
        )

    def _photo_done(self, response):
        path = response.get("path")
        if response.get("ok") and path and os.path.isfile(path):
            try:
                from gi.repository import GdkPixbuf

                pixbuf = GdkPixbuf.Pixbuf.new_from_file_at_scale(path, 560, 560, True)
                self.camera_image.set_from_pixbuf(pixbuf)
            except Exception as exc:  # noqa: BLE001
                self.camera_image.clear()
                self.camera_path.set_text(f"Saved {path} (preview failed: {exc})")
                return
            self.camera_path.set_text(f"Saved to {path}")
        else:
            self.camera_path.set_text(response.get("message", "Capture failed."))

    # ---------------------------------------------------------------- passkey

    def build_passkey(self):
        page = self.page_box()
        card = self.card(page, "Passkeys (Android Credential Manager)")
        card.pack_start(
            self.label(
                "Desktop apps have no platform passkey authenticator, so NativeDesk bridges one: a CTAP2 "
                "authenticator on a Unix socket, backed by Android's native Credential Manager. Create or use a "
                "passkey in any app that speaks CTAP2 to this socket and Android shows its passkey sheet — keys "
                "live in the system credential store, exactly like in Android apps.",
                dim=True,
            ),
            False, False, 0,
        )
        self.passkey_status = self.label("…", dim=True)
        card.pack_start(self.passkey_status, False, False, 0)
        test_button = Gtk.Button(label="Test authenticator (authenticatorInfo)")
        test_button.get_style_context().add_class("nav-button")
        test_button.connect("clicked", lambda _w: self._passkey_test())
        card.pack_start(test_button, False, False, 0)
        self.passkey_result = self.label("", dim=True)
        card.pack_start(self.passkey_result, False, False, 0)
        how = self.card(page, "How desktop apps use it")
        how.pack_start(
            self.label(
                "Socket: ~/.nativedesk/passkey.sock\n"
                "Framing: 4-byte big-endian length, then 1 command byte + CBOR (CTAP2) parameters.\n"
                "Commands: makeCredential (0x01), getAssertion (0x02), authenticatorInfo (0x04). "
                "Registration and sign-in prompt with the native Android passkey UI.",
                dim=True,
            ),
            False, False, 0,
        )
        return page.get_parent()

    def _passkey_status_refresh(self, status):
        passkey = status.get("passkey", {})
        if passkey:
            state = "available" if passkey.get("available") else "not listening yet (open NativeDesk so the bridge starts)"
            self.passkey_status.set_text(f"Socket: {passkey.get('socket', '')} — {state}")

    def _passkey_test(self):
        self.passkey_result.set_text("Talking to the authenticator…")

        def work():
            path = str(BRIDGE_DIR / "passkey.sock")
            try:
                sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
                sock.settimeout(10)
                # Android LocalServerSocket binds an abstract-namespace socket
                # named by the full path; Linux clients address it with a NUL.
                sock.connect("\0" + path)
                sock.sendall(struct.pack(">I", 1) + b"\x04")  # authenticatorInfo
                header = b""
                while len(header) < 4:
                    chunk = sock.recv(4 - len(header))
                    if not chunk:
                        break
                    header += chunk
                length = struct.unpack(">I", header)[0]
                body = b""
                while len(body) < length:
                    chunk = sock.recv(length - len(body))
                    if not chunk:
                        break
                    body += chunk
                sock.close()
                if not body:
                    raise OSError("empty reply")
                if body[0] != 0:
                    raise OSError(f"authenticator status 0x{body[0]:02x}")
                info, _pos = _cbor_decode(body, 1)
                versions = ", ".join(info.get(1, []))
                aaguid = info.get(3, b"")
                text = f"Authenticator OK — versions: {versions or 'FIDO_2_1'} · AAGUID: {aaguid.hex() if isinstance(aaguid, bytes) else aaguid}"
            except Exception as exc:  # noqa: BLE001
                text = f"Authenticator test failed: {exc}. Make sure NativeDesk is open so the bridge is running."
            GLib.idle_add(self.passkey_result.set_text, text)

        threading.Thread(target=work, daemon=True).start()

    # ----------------------------------------------------------------- secrets

    def build_secrets(self):
        page = self.page_box()
        vault_card = self.card(page, "NativeDesk vault (Android Keystore)")
        vault_card.pack_start(
            self.label(
                "Secrets are AES-256-GCM encrypted with a key held in the AndroidKeyStore; only ciphertext "
                "touches disk. Desktop apps can use them from the terminal: nativedesk-secret get|set|list|delete",
                dim=True,
            ),
            False, False, 0,
        )
        self.secret_count = self.label("", dim=True)
        vault_card.pack_start(self.secret_count, False, False, 0)
        fields = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        service_entry = Gtk.Entry()
        service_entry.set_placeholder_text("Service (e.g. discord, github)")
        account_entry = Gtk.Entry()
        account_entry.set_placeholder_text("Account (e.g. lamgerr)")
        secret_entry = Gtk.Entry()
        secret_entry.set_placeholder_text("Secret value")
        secret_entry.set_visibility(False)
        secret_entry.set_invisible_char("●")
        for entry in (service_entry, account_entry, secret_entry):
            fields.pack_start(entry, False, False, 0)
        save_button = Gtk.Button(label="Save secret")
        save_button.get_style_context().add_class("nav-button")

        def save(_w):
            service, account, value = service_entry.get_text().strip(), account_entry.get_text().strip(), secret_entry.get_text()
            if not service or not account:
                self.show_message("Service and account are required.")
                return
            self.bridge.request(
                {"action": "secret_set", "service": service, "account": account, "value": value},
                lambda resp: (self._secret_mirror(service, account, value) if resp.get("ok") else None,
                              self._bridge_done(resp, refresh=True), self._list_secrets()),
            )
            secret_entry.set_text("")

        save_button.connect("clicked", save)
        fields.pack_start(save_button, False, False, 0)
        vault_card.pack_start(fields, False, False, 0)
        self.secret_list_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        vault_card.pack_start(self.secret_list_box, False, False, 0)

        keyring_card = self.card(page, "GNOME keyring (session)")
        self.keyring_status = self.label("", dim=True)
        keyring_card.pack_start(self.keyring_status, False, False, 0)
        keyring_actions = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        for text, callback in (
            ("Start keyring service", self._start_keyring),
            ("Unlock keyring", self._unlock_keyring),
            ("Open Seahorse", self._open_seahorse),
        ):
            button = Gtk.Button(label=text)
            button.get_style_context().add_class("nav-button")
            button.connect("clicked", lambda _w, cb=callback: cb())
            keyring_actions.pack_start(button, False, False, 0)
        keyring_card.pack_start(keyring_actions, False, False, 0)
        keyring_card.pack_start(
            self.label("Linux apps using libsecret/gnome-keyring (browsers, git credential helpers) store here; the NativeDesk vault above mirrors to it when secret-tool is installed.", dim=True),
            False, False, 0,
        )
        return page.get_parent()

    def _secret_mirror(self, service, account, value):
        if shutil.which("secret-tool"):
            try:
                subprocess.run(
                    ["secret-tool", "store", "--label=nativedesk", "service", service, "account", account],
                    input=value + "\n", text=True, timeout=10, capture_output=True,
                )
            except Exception:
                pass

    def _secret_clear_mirror(self, service, account):
        if shutil.which("secret-tool"):
            run_cmd(["secret-tool", "clear", "service", service, "account", account])

    def _list_secrets(self):
        def done(response):
            self.clear(self.secret_list_box)
            entries = response.get("entries") or []
            if not entries:
                self.secret_list_box.pack_start(self.label("No secrets saved yet.", dim=True), False, False, 0)
                return
            for entry in entries:
                service, account = entry.get("service", ""), entry.get("account", "")
                row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
                label = self.label(f"{service} · {account}")
                label.set_hexpand(True)
                reveal = Gtk.Button(label="Reveal")
                reveal.get_style_context().add_class("nav-button")
                reveal.connect("clicked", lambda _w, s=service, a=account: self._reveal_secret(s, a))
                delete = Gtk.Button(label="Delete")
                delete.get_style_context().add_class("nav-button")
                delete.connect("clicked", lambda _w, s=service, a=account: self.bridge.request(
                    {"action": "secret_delete", "service": s, "account": a},
                    lambda resp: (self._secret_clear_mirror(s, a), self._bridge_done(resp, refresh=True), self._list_secrets())))
                row.pack_start(label, True, True, 0)
                row.pack_start(reveal, False, False, 0)
                row.pack_start(delete, False, False, 0)
                self.secret_list_box.pack_start(row, False, False, 0)
            self.secret_list_box.show_all()

        self.bridge.request({"action": "secret_list"}, done, timeout=15)

    def _reveal_secret(self, service, account):
        def done(response):
            if response.get("ok"):
                dialog = Gtk.Dialog(title=f"{service} / {account}", transient_for=self, flags=0)
                dialog.add_button("Copy", Gtk.ResponseType.OK)
                dialog.add_button("Close", Gtk.ResponseType.CANCEL)
                entry = Gtk.Entry()
                entry.set_text(response.get("value", ""))
                entry.set_visibility(False)
                entry.set_invisible_char("●")
                entry.set_size_request(360, -1)
                dialog.get_content_area().pack_start(entry, False, False, 0)
                dialog.show_all()
                choice = dialog.run()
                if choice == Gtk.ResponseType.OK:
                    try:
                        from gi.repository import Gdk

                        Gtk.Clipboard.get(Gdk.SELECTION_CLIPBOARD).set_text(entry.get_text(), -1)
                    except Exception:
                        pass
                dialog.destroy()
            else:
                self.show_message(response.get("message", "Could not read secret."))

        self.bridge.request({"action": "secret_get", "service": service, "account": account}, done, timeout=15)

    def _secrets_status_refresh(self, status):
        vault = status.get("secrets", {})
        if vault:
            self.secret_count.set_text(f"{vault.get('count', 0)} secret(s) · {vault.get('algorithm', '')}")
        entries = status.get("secrets", {}).get("count")
        if entries is not None and self._signatures.get("secret-count") != entries:
            self._signatures["secret-count"] = entries
            self._list_secrets()
        self._keyring_refresh()

    @staticmethod
    def _dbus_env():
        env = dict(os.environ)
        if not env.get("DBUS_SESSION_BUS_ADDRESS"):
            runtime = Path(env.get("XDG_RUNTIME_DIR", str(PREFIX / "tmp")))
            bus = runtime / "bus"
            if bus.exists():
                env["DBUS_SESSION_BUS_ADDRESS"] = f"unix:path={bus}"
        return env

    def _keyring_refresh(self):
        runtime = Path(os.environ.get("XDG_RUNTIME_DIR", str(PREFIX / "tmp")))
        running = (runtime / "keyring" / "control").exists()
        keyrings = list((HOME / ".local/share/keyrings").glob("*.keyring")) if (HOME / ".local/share/keyrings").exists() else []
        _rc, out = run_cmd(["pgrep", "-f", "gnome-keyring-daemon"], timeout=5)
        proc_running = bool(out.strip())
        self.keyring_status.set_text(
            f"gnome-keyring-daemon: {'running' if proc_running or running else 'not running'} · "
            f"{len(keyrings)} keyring file(s) in ~/.local/share/keyrings"
        )

    def _start_keyring(self):
        env = self._dbus_env()
        runtime = Path(env.get("XDG_RUNTIME_DIR", str(PREFIX / "tmp")))
        runtime.mkdir(parents=True, exist_ok=True)
        if not env.get("DBUS_SESSION_BUS_ADDRESS"):
            subprocess.run(["dbus-daemon", "--session", "--fork", f"--address=unix:path={runtime / 'bus'}"], capture_output=True)
            env["DBUS_SESSION_BUS_ADDRESS"] = f"unix:path={runtime / 'bus'}"
        subprocess.Popen(
            ["gnome-keyring-daemon", "--start", "--components=secrets"],
            env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
        GLib.timeout_add(1200, lambda: (self._keyring_refresh(), False)[1])

    def _unlock_keyring(self):
        dialog = Gtk.Dialog(title="Unlock keyring", transient_for=self, flags=0)
        dialog.add_button("Cancel", Gtk.ResponseType.CANCEL)
        dialog.add_button("Unlock", Gtk.ResponseType.OK)
        entry = Gtk.Entry()
        entry.set_visibility(False)
        entry.set_invisible_char("●")
        entry.set_placeholder_text("Keyring password")
        dialog.get_content_area().pack_start(entry, False, False, 0)
        dialog.show_all()
        response = dialog.run()
        password = entry.get_text()
        dialog.destroy()
        if response == Gtk.ResponseType.OK and password:
            try:
                subprocess.run(
                    ["gnome-keyring-daemon", "--unlock"], input=password + "\n", text=True,
                    timeout=15, capture_output=True, env=self._dbus_env(),
                )
            except Exception as exc:  # noqa: BLE001
                self.show_message(f"Unlock failed: {exc}")
                return
            self._keyring_refresh()

    def _open_seahorse(self):
        if shutil.which("seahorse"):
            subprocess.Popen(["seahorse"])
        else:
            self.show_message("Seahorse is not installed. Install it with: pkg install seahorse")

    # ------------------------------------------------------------------ termux

    def build_termux(self):
        page = self.page_box()
        props = read_properties()

        mirror_card = self.card(page, "Package mirror")
        current = selected_mirror()
        mirror_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        mirror_texts = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
        mirror_texts.set_hexpand(True)
        mirror_texts.pack_start(self.label("Termux repository mirror"), False, False, 0)
        mirror_texts.pack_start(self.label(f"Current: {current}. NativeDesk installs use grimler.se by default.", dim=True), False, False, 0)
        mirror_combo = Gtk.ComboBoxText()
        mirror_combo.append_text("grimler.se")
        mirror_combo.append_text("packages-cf.termux.dev")
        mirror_combo.set_active(0 if current == "grimler.se" else 1)
        mirror_row.pack_start(mirror_texts, True, True, 0)
        mirror_row.pack_end(mirror_combo, False, False, 0)
        mirror_card.pack_start(mirror_row, False, False, 0)
        mirror_apply = Gtk.Button(label="Apply mirror & update indexes")
        mirror_apply.get_style_context().add_class("nav-button")
        mirror_apply.connect("clicked", lambda _w: self._apply_mirror(mirror_combo.get_active_text()))
        mirror_card.pack_start(mirror_apply, False, False, 0)
        self.mirror_status = self.label("", dim=True)
        mirror_card.pack_start(self.mirror_status, False, False, 0)

        bool_card = self.card(page, "Terminal behaviour (~/.termux/termux.properties)")
        for key, title, subtitle in BOOL_PROPS:
            self.switch_row(
                bool_card, title, subtitle, props.get(key, "").lower() == "true",
                lambda value, k=key: (write_properties({k: "true" if value else "false"}), self._props_saved()),
            )

        enum_card = self.card(page, "Terminal options")
        for key, (values, title) in ENUM_PROPS.items():
            row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
            texts = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
            texts.set_hexpand(True)
            texts.pack_start(self.label(title), False, False, 0)
            row.pack_start(texts, True, True, 0)
            combo = Gtk.ComboBoxText()
            for value in values:
                combo.append_text(value)
            current_value = props.get(key, values[0])
            combo.set_active(values.index(current_value) if current_value in values else 0)
            combo.connect("changed", lambda widget, k=key: (write_properties({k: widget.get_active_text()}), self._props_saved()))
            row.pack_end(combo, False, False, 0)
            enum_card.pack_start(row, False, False, 0)

        text_card = self.card(page, "Advanced")
        for key, title in TEXT_PROPS:
            label = self.label(title)
            entry = Gtk.Entry()
            entry.set_text(props.get(key, ""))
            apply_button = Gtk.Button(label="Apply")
            apply_button.get_style_context().add_class("nav-button")
            apply_button.connect(
                "clicked",
                lambda _w, k=key, e=entry: (write_properties({k: e.get_text()}), self._props_saved()),
            )
            row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
            row.pack_start(label, False, False, 0)
            row.pack_start(entry, True, True, 0)
            row.pack_end(apply_button, False, False, 0)
            text_card.pack_start(row, False, False, 0)
        self.props_status = self.label("", dim=True)
        text_card.pack_start(self.props_status, False, False, 0)

        kitty_button = Gtk.Button(label="Open Kitty terminal")
        kitty_button.get_style_context().add_class("nav-button")
        kitty_button.connect("clicked", lambda _w: subprocess.Popen(["kitty"]))
        page.pack_start(kitty_button, False, False, 0)
        return page.get_parent()

    def _props_saved(self):
        self.props_status.set_text("Saved to ~/.termux/termux.properties — some keys apply on terminal restart.")

    def _apply_mirror(self, mirror):
        if not mirror:
            return
        self.mirror_status.set_text(f"Switching mirror to {mirror} and updating package indexes… (this can take a minute)")

        def work():
            base = MIRROR_URLS.get(mirror)
            if base is None:
                GLib.idle_add(self.mirror_status.set_text, f"Unknown mirror: {mirror}")
                return
            pin_mirror(mirror)

            def replace(match):
                return base.format(match.group(1))

            for source in APT_SOURCES:
                try:
                    text = source.read_text()
                except OSError:
                    continue
                new_text = MIRROR_URL_RE.sub(replace, text)
                if new_text != text:
                    try:
                        source.write_text(new_text)
                    except OSError:
                        pass
            # apt uses GnuTLS, so this also works while curl is being repaired.
            rc, _out = run_cmd(["apt-get", "update"], timeout=300)
            GLib.idle_add(self.mirror_status.set_text, f"Mirror: {mirror}. Package indexes {'updated' if rc == 0 else 'update failed — check your connection'}.")

        threading.Thread(target=work, daemon=True).start()

    # ------------------------------------------------------------------ system

    def build_system(self):
        page = self.page_box()
        actions = self.card(page, "Desktop")
        self.button_row(actions, "Restart the desktop session", "Restart", self._restart_desktop)
        self.button_row(
            actions, "Display & X11 settings (rotation, gestures, keyboard)", "Open",
            lambda: run_cmd(["am", "start", "--user", "0", "-n", "com.termux/com.termux.app.NativeDeskX11PreferencesActivity"]),
        )
        self.button_row(actions, "Terminal (Kitty, inside the desktop)", "Open", lambda: subprocess.Popen(["kitty"]))
        self.button_row(actions, "Files", "Open", lambda: run_cmd(["xdg-open", str(HOME)]))

        graphics = self.card(page, "Graphics backend")
        current = read_profile_value("graphics_backend", "auto")
        recommended = recommended_graphics_backend()
        graphics.pack_start(
            self.label(f"Auto recommends {recommended} for this device. The same backend is used by the desktop and the X server.", dim=True),
            False, False, 0,
        )
        self.choice_row(
            graphics, "Rendering backend", "Restart the desktop to apply.",
            [("Auto (recommended)", "auto"), ("Adreno / Zink", "adreno"),
             ("Mali, PowerVR / VirGL", "virgl"), ("Software (llvmpipe)", "software")],
            current, self._set_graphics_backend,
        )
        self.button_row(graphics, "Apply the backend and restart the desktop", "Apply & restart", self._restart_desktop)

        perm_card = self.card(page, "Android permissions")
        perm_card.pack_start(self.label("Grant device permissions NativeDesk needs for audio, camera and Wi-Fi features.", dim=True), False, False, 0)
        self.perm_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        perm_card.pack_start(self.perm_box, False, False, 0)

        about = self.card(page, "About")
        about.pack_start(self.label("NativeDesk Settings 1.0 — desktop control panel for NativeDesk (native Termux + embedded X11)."), False, False, 0)
        about.pack_start(self.label("Device bridge status is shown on the Overview page.", dim=True), False, False, 0)
        return page.get_parent()

    def _set_graphics_backend(self, value):
        if not value:
            return
        write_profile_value("graphics_backend", value)
        backend = recommended_graphics_backend() if value == "auto" else value
        self.show_message(f"Graphics backend set to {backend}. Restart the desktop to apply it.")

    def _restart_desktop(self):
        run_cmd(["bash", "-lc", "nd-session stop; sleep 1; nd-session start"])
        self.show_message("Desktop restart requested. If the display does not come back, reopen NativeDesk from the launcher.")

    # ------------------------------------------------------------------ shared

    def _audio_route_done(self, response):
        if response.get("ok"):
            sync_android_audio_defaults()
        self._bridge_done(response, refresh=True)

    def _bridge_done(self, response, refresh=False):
        if not response.get("ok"):
            self.show_message(response.get("message") or "The device bridge reported an error.")
        if refresh:
            self.refresh_all()

    def _permission_row(self, parent, title, granted, permissions):
        state = "Granted" if granted else "Not granted"
        self._device_row(
            parent, f"{title}: {state}", "Granted" if granted else "Grant",
            lambda _w: self.bridge.request(
                {"action": "request_permissions", "permissions": permissions},
                lambda resp: self._bridge_done(resp, refresh=True)),
        )

    def request_permissions(self, status, parent):
        permissions = status.get("permissions", {})
        rows = [
            ("Microphone (Bluetooth & built-in)", permissions.get("recordAudio", False), ["android.permission.RECORD_AUDIO"]),
            ("Camera", permissions.get("camera", False), ["android.permission.CAMERA"]),
            ("Notifications", permissions.get("postNotifications", False), ["android.permission.POST_NOTIFICATIONS"]),
        ]
        if "nearbyWifiDevices" in permissions:
            rows.append(("Nearby Wi-Fi devices (scan/connect)", permissions.get("nearbyWifiDevices", False), ["android.permission.NEARBY_WIFI_DEVICES"]))
        else:
            rows.append(("Location (Wi-Fi scan)", permissions.get("accessFineLocation", False), ["android.permission.ACCESS_FINE_LOCATION"]))
        for title, granted, perms in rows:
            self._permission_row(parent, title, granted, perms)

    def refresh_all(self):
        status = self.bridge.status()
        self._signatures.pop("overview-sig", None)
        age_text = "device bridge offline"
        if status:
            age = max(0, int(time.time() - status.get("ts", 0) / 1000))
            age_text = f"online (status {age}s old)"
        battery = status.get("battery", {})
        network = status.get("network", {})
        wifi = status.get("wifi", {})
        transports = ", ".join(network.get("transports") or []) or "none"
        ssid = wifi.get("ssid") or ""
        comm = (status.get("audio", {}).get("communicationDevice") or {}).get("label") or "automatic"
        self.overview_labels["display"].set_text(os.environ.get("DISPLAY", ":0"))
        self.overview_labels["audio"].set_text(str(comm))
        self.overview_labels["network"].set_text(
            f"{transports}" + (f" · {ssid}" if ssid and ssid != "<unknown ssid>" else "")
        )
        level = battery.get("level", -1)
        self.overview_labels["battery"].set_text(
            f"{level}%{' (charging)' if battery.get('charging') else ''}" if level >= 0 else "unknown"
        )
        self.overview_labels["bridge"].set_text(age_text)

        try:
            usage = shutil.disk_usage(HOME)
            used = usage.used / usage.total if usage.total else 0
            self.storage_bar.set_value(used)
            self.storage_text.set_text(f"{usage.used / 1e9:.1f} GB of {usage.total / 1e9:.1f} GB used in home")
        except Exception:
            pass

        self._audio_signature_refresh(status)
        self._wifi_signature_refresh(status)
        self._camera_signature_refresh(status)
        self._passkey_status_refresh(status)
        self._secrets_status_refresh(status)
        self._pulse_refresh()

        self.clear(self.perm_box)
        self.request_permissions(status, self.perm_box)
        return True


def cli_secret(argv):
    """nativedesk-secret CLI: set/get/list/delete against the Android vault."""
    bridge = Bridge()
    if not argv:
        argv = ["list"]
    command = argv[0]
    if command == "set":
        if len(argv) < 3:
            print("usage: nativedesk-secret set <service> <account> [value]", file=sys.stderr)
            return 2
        service, account = argv[1], argv[2]
        value = argv[3] if len(argv) > 3 else getpass.getpass("Secret: ")
        response = bridge.request_sync({"action": "secret_set", "service": service, "account": account, "value": value})
        if response.get("ok") and shutil.which("secret-tool"):
            subprocess.run(
                ["secret-tool", "store", "--label=nativedesk", "service", service, "account", account],
                input=value + "\n", text=True, capture_output=True,
            )
        print(response.get("message", ""))
        return 0 if response.get("ok") else 1
    if command == "get":
        if len(argv) < 3:
            print("usage: nativedesk-secret get <service> <account>", file=sys.stderr)
            return 2
        service, account = argv[1], argv[2]
        if shutil.which("secret-tool"):
            proc = subprocess.run(["secret-tool", "lookup", "service", service, "account", account],
                                  capture_output=True, text=True)
            if proc.returncode == 0 and proc.stdout.strip():
                print(proc.stdout.rstrip("\n"))
                return 0
        response = bridge.request_sync({"action": "secret_get", "service": service, "account": account})
        if response.get("ok"):
            print(response.get("value", ""))
            return 0
        print(response.get("message", ""), file=sys.stderr)
        return 1
    if command == "list":
        response = bridge.request_sync({"action": "secret_list"})
        if not response.get("ok"):
            print(response.get("message", ""), file=sys.stderr)
            return 1
        for entry in response.get("entries", []):
            print(f"{entry.get('service')}\t{entry.get('account')}")
        return 0
    if command == "delete":
        if len(argv) < 3:
            print("usage: nativedesk-secret delete <service> <account>", file=sys.stderr)
            return 2
        service, account = argv[1], argv[2]
        response = bridge.request_sync({"action": "secret_delete", "service": service, "account": account})
        if response.get("ok") and shutil.which("secret-tool"):
            run_cmd(["secret-tool", "clear", "service", service, "account", account])
        print(response.get("message", ""))
        return 0 if response.get("ok") else 1
    print("usage: nativedesk-secret set|get|list|delete ...", file=sys.stderr)
    return 2


def main():
    if len(sys.argv) > 1 and sys.argv[1] in ("-h", "--help"):
        print("usage: nativedesk-settings [--help]")
        print("Open the NativeDesk control panel inside the desktop.")
        return
    invoked_as_secret = "secret" in Path(sys.argv[0]).name
    if len(sys.argv) > 1 and sys.argv[1] == "secret":
        raise SystemExit(cli_secret(sys.argv[2:]))
    if invoked_as_secret:
        raise SystemExit(cli_secret(sys.argv[1:]))
    window = SettingsWindow()
    window.connect("destroy", Gtk.main_quit)
    window.show_all()
    Gtk.main()


if __name__ == "__main__":
    main()
