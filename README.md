# NativeDesk

[![NativeDesk Android CI](https://github.com/Lamgerr/nativedesk/actions/workflows/build.yml/badge.svg)](https://github.com/Lamgerr/nativedesk/actions/workflows/build.yml)
![Android](https://img.shields.io/badge/Android-8.0%2B-brightgreen)
![License](https://img.shields.io/badge/License-GPLv3-blue)

**A complete Linux desktop for Android — in one app.**

NativeDesk turns your phone or tablet into a real desktop environment:
native Termux, an embedded X11 display, curated desktop environments,
hardware-accelerated rendering where your device supports it, and a
desktop settings app that manages audio (including Bluetooth microphones),
Wi‑Fi, camera, passkeys, secrets, and Termux itself — all from inside the
desktop, all in a single APK.

> No Linux VM. No Debian rootfs you have to manage. No separate
> Termux + Termux:X11 juggling. Install NativeDesk, answer a short setup,
> and you land straight on the desktop — the terminal lives inside it
> (Kitty), exactly like a normal computer.

---

## Table of contents

- [What NativeDesk is](#what-nativedesk-is)
- [Highlights](#highlights)
- [Requirements](#requirements)
- [Installation](#installation)
- [First launch: setup](#first-launch-setup)
- [Everyday use](#everyday-use)
- [NativeDesk Settings (desktop app)](#nativedesk-settings-desktop-app)
  - [Audio and Bluetooth microphones](#audio-and-bluetooth-microphones)
  - [Wi‑Fi management](#wi-fi-management)
  - [Camera](#camera)
  - [Passkeys](#passkeys)
  - [Secrets and keyring](#secrets-and-keyring)
  - [Termux settings and package mirror](#termux-settings-and-package-mirror)
- [Display gestures and keyboard](#display-gestures-and-keyboard)
- [Notifications](#notifications)
- [Command-line tools](#command-line-tools)
- [For developers / app integrators](#for-developers--app-integrators)
  - [Device bridge protocol](#device-bridge-protocol)
  - [Passkey socket protocol](#passkey-socket-protocol)
- [Updating, backup, uninstall](#updating-backup-uninstall)
- [Troubleshooting](#troubleshooting)
- [Known limitations](#known-limitations)
- [Building from source](#building-from-source)
- [Credits and licenses](#credits-and-licenses)

---

## What NativeDesk is

NativeDesk is a customized Termux app with Termux:X11 merged into it:

- **Same identity as Termux** — package `com.termux`, same `$PREFIX`
  (`/data/data/com.termux/files/usr`), same bootstrap and package
  repositories. Your Termux packages, scripts, and `$HOME` layout keep
  working. ⚠️ Because of the shared identity, NativeDesk **replaces**
  stock Termux (and standalone Termux:X11) on a device — see
  [Installation](#installation).
- **Native Termux underneath** — no full VM and no mandatory PRoot/Debian
  system. (One exception: Yapfast, a glibc binary, runs inside a minimal
  Debian proot container while the display stays native — see below.)
- **Embedded X11 display** — the vendored Termux:X11 (`lorie`) renderer
  and input stack, adapted to the NativeDesk application lifecycle.
- **Provisioning derived from Sabamdarif's `termux-desktop`**, made
  minimal and fully non-interactive: every choice is collected in the
  setup UI *before* anything installs.
- **Android 8.0+** (`minSdkVersion 26`), compile/target SDK 36.

## Highlights

| Area | What you get |
|---|---|
| **Launch** | Black boot animation → desktop display. No default terminal on startup; use Kitty inside the desktop. |
| **Setup** | One clean Material-style questionnaire (desktop, browser, editor, shell, rendering, …) with device-based recommendations. Nothing is asked mid-install. Live console, one progress bar, percentage and time remaining. |
| **Desktops** | XFCE, LXQt, Openbox, MATE, GNOME, Cinnamon, KDE Plasma, i3, dwm, bspwm, awesome, Fluxbox, IceWM, WMaker — plus styles for XFCE. |
| **Always installed** | **Zed** editor and **Yapfast** Discord client, even if you skip editors/apps in setup. Kitty (translucent) is the primary terminal; Zsh **Pure** is the primary shell theme. |
| **Acceleration** | Per-device rendering backend recommendation (VirGL/ANGLE, Zink, Turnip/KGSL, Vulkan wrappers, software fallback) with tested fallbacks. |
| **Settings app** | `nativedesk-settings` GTK desktop app — overview, audio/Bluetooth, Wi‑Fi, camera, passkeys, secrets/keyring, Termux, system. |
| **Bluetooth mic** | Selectable from the desktop (Android-side routing), with a live microphone level test. |
| **Passkeys** | CTAP2 authenticator on a Unix socket backed by Android Credential Manager. |
| **Secrets** | AndroidKeyStore-backed vault + `nativedesk-secret` CLI + GNOME keyring integration. |
| **Mirror** | `grimler.se` is the default package mirror (switchable in the app). |
| **Notifications** | One unified notification: session/task state, wake-lock toggle, exit, and X11 actions. |
| **Gestures** | Trackpad / simulated-touch / direct-touch modes, hold-to-move dragging, pinch zoom, cursor-following pan (including above the soft keyboard). |

## Requirements

- Android **8.0 or newer**
- Internet connection during setup (downloads packages; several GB)
- Recommended free space: **8 GB+** (APK ≈ 140 MB universal debug build;
  the provisioned desktop, Zed, and the Yapfast container add a few GB)
- `arm64-v8a` recommended (other ABIs build the same native X11 stack)

> ⚠️ **Android 12+ phantom-process limits:** Android may kill background
> processes with `signal 9` ("Process completed (signal 9)"). This is an
> Android platform limit affecting all Termux-based apps; see
> [Troubleshooting](#troubleshooting).

## Installation

1. Download the NativeDesk APK from the
   [GitHub Actions build artifacts](https://github.com/Lamgerr/nativedesk/actions/workflows/build.yml)
   (open the latest successful run → Artifacts; you must be signed in to
   GitHub to download artifacts), or from a GitHub Release when available.
2. **First uninstall stock Termux, Termux:X11, and Termux plugin apps**
   if present. NativeDesk keeps the `com.termux` identity; Android will
   reject co-installation or signature-mismatched updates otherwise.
   Back up anything in `$HOME` you care about first (see
   [Updating, backup, uninstall](#updating-backup-uninstall)).
3. Install the APK and launch **NativeDesk**.

> 🔐 **Security note:** CI builds are signed with the shared Termux
> *test key* (`app/testkey_untrusted.jks`), as upstream Termux GitHub
> builds are. Only install builds obtained from this repository.

## First launch: setup

Nothing installs until you finish the questionnaire — there are **no
prompts during installation**:

1. **Install type** — custom, generic with/without hardware acceleration.
2. **Desktop environment & style**, browser, communication app, editor,
   media/photo/Wine apps — recommendations are computed from your device
   (RAM, CPU, ABI, GPU hints) and marked “Recommended”.
3. **Shell** (Zsh + Pure recommended), Nerd Fonts, file-manager tools.
4. **Graphics** — Auto / Software / Manual backend + GPU + Vulkan driver.
5. **Display** (Termux:X11), display number, wallpapers, terminal
   utilities, microphone/camera/storage/notification permissions, and
   startup behaviour (on app launch, on boot, or manual).
6. Optional Linux container (proot-distro/chroot-distro) settings.
7. **Review screen** → **Install**. You watch a clean streaming console
   with one progress bar, percentage, and time remaining.

When provisioning finishes you get the full-black NativeDesk boot
animation (centered logo → transition → booting) into the desktop, and on
the very first desktop boot a centered welcome window suggesting next
steps (install apps, report a bug, documentation, files, terminal).

**Always preinstalled, regardless of your answers:**

- **Zed** — from the Termux repositories (`zed` package).
- **Yapfast** — Lamgerr's rebuilt aarch64 binary
  ([`termux-aarch64` release](https://github.com/Lamgerr/yapfast/releases/tag/termux-aarch64)),
  run inside a minimal Debian proot container so the X11 display stays
  native. Launch it from the desktop menu or with `yapfast`.

Default package mirror is **grimler.se**
(`https://grimler.se/termux/termux-main`, `…/termux-x11`, `…/termux-root`),
applied non-interactively during provisioning and switchable later in
NativeDesk Settings.

## Everyday use

- **Launching NativeDesk** goes: boot animation → **display**. You never
  get the stock Android Termux terminal by default.
- **Terminal:** use **Kitty** inside the desktop (translucent by
  default, set as the system terminal). Your shell (Zsh + Pure by
  default) is ready there.
- **Recovery terminal:** if the display can't start, or you chose
  “Do not start display”, NativeDesk shows a home screen with
  *Open desktop / Open terminal / Settings* — the terminal is an explicit
  recovery action there, and via the launcher's long-press
  “New session” shortcuts. It's never the default landing screen.
- **On device boot** (if enabled in setup): the desktop starts in the
  background; opening NativeDesk shows the display. Android may not
  allow launching fullscreen UI from boot, so this is best-effort.
- **Welcome window** appears once, on the first successful desktop boot.

## NativeDesk Settings (desktop app)

Open **NativeDesk Settings** from the desktop menu (or run
`nativedesk-settings` in Kitty). It is a minimal GTK control panel with
animated page transitions and live status polling:

### Audio and Bluetooth microphones

Two layers, both managed here:

- **Android routing (physical devices)** — every real Android input and
  output (built-in mic/speaker, wired headset, USB, **Bluetooth SCO/BLE
  microphones**, Bluetooth A2DP speakers) with one-tap *Use as
  microphone/output*. This is the supported way to use a Bluetooth mic:
  Termux/PulseAudio **cannot see Bluetooth microphones at all**, so
  selection happens Android-side (`setCommunicationDevice` +
  Bluetooth SCO, microphone permission requested in-flow).
- **Mic test** — records ~1 second from the currently routed input and
  shows the measured level (dB) with a meter, so you can verify your
  Bluetooth mic is actually flowing before a call.
- **PulseAudio (Linux apps)** — sink/source lists with click-to-set
  default, default-output volume slider and mute, start/refresh. This is
  what X11 apps (Yapfast included) record/play through; it follows the
  Android route selected above.
- *Use automatic routing* resets Android audio routing.

**Using a Bluetooth mic for a call:** connect the headset in Android
Bluetooth settings → open NativeDesk Settings → Audio → *Use as
microphone* (approve the mic permission if asked) → *Test microphone*
(speak — level should move) → join your call.

### Wi-Fi management

Real Android Wi‑Fi, managed from the desktop — not a fake Ethernet
device:

- **Status:** connected SSID, IP, link speed, frequency, gateway, DNS,
  and active transports (Wi‑Fi/cellular/…).
- **Scan** to see nearby networks with signal level and security type;
  **Connect** asks for a password when needed and submits the network
  through Android (the system approval dialog appears on-device).
- **Disconnect** and **Forget** saved-by-NativeDesk networks.
- **Wi‑Fi power toggle** plus an **Android Wi‑Fi settings** button that
  opens the system panel for full control (Android 10+ restricts apps
  from toggling Wi‑Fi themselves — see [Known limitations](#known-limitations)).

### Camera

- Lists real Android cameras (facing, max JPEG resolution, flash).
- **Take photo** captures a still with Camera2 to `~/Pictures/NativeDesk/`
  and shows a preview in the app; *Open folder* browses captures.
- Camera permission can be granted from the app.

### Passkeys

Linux desktop apps have no platform passkey authenticator, so NativeDesk
**bridges Android's native Credential Manager**:

- A CTAP2 authenticator listens on `~/.nativedesk/passkey.sock`
  (abstract-namespace Unix socket; Linux clients connect with a leading
  NUL — see the [protocol](#passkey-socket-protocol)).
- `makeCredential` / `getAssertion` are performed by Android Credential
  Manager: the user sees the **native Android passkey sheet**, and keys
  live in the system credential store like any Android app's passkeys.
- The Passkeys page shows socket status and a live
  `authenticatorInfo` test button.

### Secrets and keyring

A native secrets system, like other operating systems have:

- **NativeDesk vault** — secrets encrypted with AES-256-GCM under a key
  held in the **AndroidKeyStore** (hardware-backed where available);
  only ciphertext and metadata touch disk. Manage them in the app or
  from any terminal with `nativedesk-secret` (below).
- **GNOME keyring** — status (daemon running, keyring files), *Start
  keyring service*, *Unlock keyring*, and *Open Seahorse*
  (`pkg install seahorse`). Vault writes mirror to libsecret via
  `secret-tool` when installed, so browsers and git credential helpers
  using the session keyring stay in sync.

### Termux settings and package mirror

- Edit `~/.termux/termux.properties` with switches, dropdowns (bell,
  cursor style, volume/back keys), and advanced text keys (extra keys,
  default working directory, session shortcut). Unknown lines and
  comments are preserved; some keys apply on terminal restart.
- Switch the package mirror between **grimler.se** (default) and
  `packages-cf.termux.dev`; updates apt indexes in place.
- One-click Kitty launch.

### System

Desktop restart, display-settings shortcut (the Android-side X11
preferences), Kitty/Files launchers, and per-permission grant buttons
(microphone, camera, notifications, nearby Wi‑Fi/location).

Display preferences (resolution/scale, gestures, keyboard, extra-keys
bar, user actions, About) live in the Android-side settings screen —
open it from the desktop Settings app or the X11 toolbar's Preferences
button.

## Display gestures and keyboard

Touch modes (configurable in display settings):

| Mode | Behaviour |
|---|---|
| **Trackpad** (default) | Finger drag moves the cursor relatively. Tap = move + click (tap-to-move). **Press-and-hold, then move = drag** (hold-to-move, grabs at the finger point). Double-tap-and-hold also drags. |
| **Simulated touch** | Touch acts like a touchscreen/mouse hybrid; drag after touch-slop presses and moves with the finger. |
| **Direct touch** | Raw touch events go to X11 clients (zoom via the extra-keys bar). |

- 1 finger tap = left click · 2 fingers = right click · 3 fingers =
  middle click · 3-finger swipe up/down and other gestures are
  configurable user actions.
- Pinch zooms the display; while zoomed, the view pans to follow the
  cursor — including keeping the cursor visible above the soft keyboard
  when the keyboard covers the bottom of the screen.
- On-screen extra-keys bar (extra keys, keyboard toggle, zoom, exit,
  preferences) with configurable layout (`extra_keys_config`).

## Notifications

One single foreground notification for everything:

- Session/task counts, wake-lock state, **Acquire/Release wakelock**,
  **Exit** (stops services and sessions).
- While the display is running it also carries your configured
  **X11 notification actions** (tap action and two buttons — by default
  tap/button opens display settings, second button exits the display).
  Tap targets are configurable in display settings.

There are no duplicate Termux/X11 notifications.

## Command-line tools

Installed into `$PREFIX/bin` by provisioning:

| Command | Purpose |
|---|---|
| `nativedesk-settings` | Open the desktop Settings app. |
| `nativedesk-secret set <service> <account> [value]` | Save a secret to the vault (prompts if value omitted; mirrors to libsecret). |
| `nativedesk-secret get <service> <account>` | Print a secret (libsecret first, then vault). |
| `nativedesk-secret list` | List service/account pairs (never values). |
| `nativedesk-secret delete <service> <account>` | Delete a secret. |
| `tx11start` | Start the X11 display + selected desktop (used at launch). |
| `kitty` | Primary terminal (inside the desktop). |
| `zed` | Zed editor (always installed). |
| `yapfast` | Yapfast Discord client (always installed; proot-Debian app container, native display). |

Example:

```bash
nativedesk-secret set github lamgerr          # prompts for the value
nativedesk-secret get github lamgerr
export TOKEN=$(nativedesk-secret get github lamgerr)
```

## For developers / app integrators

### Device bridge protocol

Desktop processes talk to Android exclusively through atomic JSON files
in `$HOME/.nativedesk/bridge/` (same app-private home the Android
service runs in):

- **Request:** write `request.json` atomically (tmp + rename):
  `{"id": "<uuid>", "action": "wifi_scan", ...}`
- **Response:** `response.json` with matching `id`, `ok`, `message`,
  plus action-specific fields.
- **Status:** `status.json`, refreshed by `NativeDeskDeviceBridge`
  (audio devices + communication route, Wi‑Fi info + scan results +
  NativeDesk suggestions, network transports/gateway/DNS, cameras,
  battery, permissions, passkey socket state, vault metadata).

Actions: `status`, `set_audio_input`, `set_audio_output`,
`clear_audio_route`, `mic_level`, `wifi_scan`, `wifi_connect`,
`wifi_disconnect`, `wifi_forget`, `wifi_set_enabled`,
`wifi_open_settings`, `camera_capture`, `request_permissions`,
`secret_set`, `secret_get`, `secret_list`, `secret_delete`.

### Passkey socket protocol

- **Address:** abstract Unix socket named by the full path string
  `/data/data/com.termux/files/home/.nativedesk/passkey.sock`
  (`~/.nativedesk/passkey.sock` in Termux). Linux clients connect to
  `"\0" + path`.
- **Framing:** request = 4-byte big-endian length + 1 command byte +
  CBOR parameters; response = 4-byte big-endian length + 1 CTAP status
  byte + CBOR result.
- **Commands:** `makeCredential` (`0x01`), `getAssertion` (`0x02`),
  `authenticatorInfo` (`0x04`), `clientPin` (`0x06`, reported not set).
- Registration/assertion run through Android Credential Manager, so the
  native Android passkey UI performs user consent/verification.

## Updating, backup, uninstall

- **Updating the app:** install the new APK over the old one (same
  signature). Your `$HOME`, Termux packages, and provisioning marker
  survive; re-running setup is not needed.
- **Back up** (before uninstalls or signature-source changes):
  copy `$HOME` (shell configs, projects, `~/.termux/`,
  `~/.nativedesk/`) somewhere safe. Note the Yapfast Debian container
  lives under `$PREFIX/var/lib/proot-distro/` and its re-download is
  automatic on a fresh setup.
- **Uninstall:** uninstall NativeDesk from Android settings. Removing
  the app removes its private storage (including `$PREFIX` and `$HOME`)
  like any Android app.

## Troubleshooting

**Black screen / stuck on boot animation**
Reopen NativeDesk — it restarts the display. If it persists, use the
home screen's *Open terminal* (recovery) and check
`~/.nativedesk/setup.log`, or restart the desktop from
NativeDesk Settings → System.

**Display didn't open; I'm on the home screen**
The home screen's *Open desktop* retries. The Android terminal there is
only a recovery tool; normally use Kitty inside the desktop.

**Bluetooth mic shows no level in the mic test**
1. Headset connected in Android Bluetooth settings (media + phone
   audio profiles enabled).
2. NativeDesk Settings → Audio → *Use as microphone* for the Bluetooth
   device; approve the microphone permission prompt.
3. Run *Test microphone* and speak — if SCO connected but silent, try
   automatic routing, then re-select; some headsets need their mic
   unmuted in their own app first.

**Wi‑Fi scan is empty**
Grant the nearby-Wi‑Fi/location permission (Settings → System →
permissions). Android may also throttle scans (a few per couple of
minutes) — wait and rescan.

**No sound / wrong device in X11 apps**
Check both layers in Settings → Audio: Android routing (physical
device) *and* PulseAudio default sink/source (Linux apps). PulseAudio
can be (re)started from that page.

**`repository is under maintenance or down` / apt errors**
NativeDesk defaults to grimler.se. Switch mirrors in Settings → Termux,
or run `pkg update`. See also the upstream Termux package-management
wiki linked in [Credits](#credits-and-licenses).

**Process completed (signal 9) on Android 12+**
Android's phantom-process/cpu limits kill long-running processes. This
affects stock Termux equally. Keeping the desktop in the foreground and
exempting NativeDesk from battery optimization (Android Settings)
reduces surprises.

**Camera capture fails**
Grant camera permission (Settings → Camera, or System permissions),
then retry. A second app using the camera exclusively can also block it.

## Known limitations

- **Wi‑Fi power toggle:** Android 10+ forbids apps (targeting modern
  SDKs) from toggling Wi‑Fi directly; the toggle reports this and the
  *Android Wi‑Fi settings* panel is the reliable path.
- **Saved Wi‑Fi networks:** Android does not expose the full saved list
  to normal apps; NativeDesk lists its own suggestions (with Forget) and
  the currently connected network.
- **Passkeys in browsers:** the CTAP2 socket is the authenticator
  transport; browsers/desktop apps must speak CTAP2 to it (no kernel
  FIDO device is injected). Android apps use Credential Manager directly
  as usual.
- **Bluetooth audio quality** depends on the headset profile the device
  negotiates (SCO is narrowband-ish by design; A2DP output is full-rate).
- **No root required or used.** Some Android settings remain Android-only
  by platform design.
- **Not on Google Play** — install from GitHub builds (test-key signed).

## Building from source

Official builds run on GitHub Actions (`.github/workflows/build.yml`);
that is the supported path.

Locally (if you want to build yourself):

- JDK 17, Android SDK platform 36 + build-tools 36, NDK
  `29.0.14206865`, and `bison` (required by the X11 CMake build).
- `./gradlew testDebugUnitTest assembleDebug`

Project layout:

| Path | Contents |
|---|---|
| `app/` | NativeDesk Android app (package `com.termux`): setup UI, Termux activity/service, X11 settings, device bridge, passkeys, provisioning glue. |
| `lorie/`, `shell-loader/` | Vendored Termux:X11 display stack (pinned upstream `1a7f6db`, with NativeDesk patches). |
| `termux-shared/`, `terminal-emulator/`, `terminal-view/` | Termux libraries. |
| `provisioning/` | Minimal non-interactive provisioning script + NativeDesk Settings app source. |
| `app/src/main/assets/nativedesk/` | Copies of provisioning assets bundled in the APK. |
| `CONCEPT.md` | Design background and decisions. |

## Credits and licenses

NativeDesk is built on the Termux ecosystem — thank you to those projects
and their contributors:

- **Termux app** (`termux/termux-app`) — the base app, terminal emulator,
  and bootstrap packaging. GPLv3 (see `LICENSE.md`); terminal-emulator
  portions retain their upstream Apache-2.0 notices.
- **Termux:X11** (`termux/termux-x11`, the `lorie` display stack) —
  vendored under GPLv3 with NativeDesk patches, including the native
  X server/renderer and input handling.
- **Sabamdarif's `termux-desktop`** (`sabamdarif/termux-desktop`) —
  provisioning is derived from it (GPL-3.0-or-later; see
  `provisioning/LICENSE.sabamdarif`).
- **Yapfast** (Lamgerr's rebuilt aarch64 binary,
  `Lamgerr/yapfast` release `termux-aarch64`) — distributed as a separate
  binary asset and fetched at setup time; not part of this repository's
  source license.
- Package contents installed at setup time remain under their respective
  upstream licenses (Termux packages, desktop environments, Zed, …).

Found a bug or have a feature request? Please open an issue on
[GitHub](https://github.com/Lamgerr/nativedesk/issues) with your device
model, Android version, desktop environment, and relevant log output
(`~/.nativedesk/setup.log`, `logcat` for the bridge/passkey tags
`NativeDeskBridge` / `NativeDeskPasskey`).

---

*NativeDesk keeps Android package `com.termux` and the Termux `$PREFIX`
unchanged by design: one app, native Termux, embedded X11, and a desktop
that behaves like a computer — terminal included, inside the display.*
