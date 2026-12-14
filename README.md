<p align="center">
  <img src="app/src/main/res/drawable-nodpi/ic_nativedesk.png" width="144" alt="NativeDesk logo">
</p>

<h1 align="center">NativeDesk</h1>

<p align="center">
  A complete Linux desktop for Android in a single app — native Termux with an embedded X11 display.
</p>

<p align="center">
  <a href="https://github.com/Lamgerr/nativedesk/actions/workflows/build.yml"><img src="https://github.com/Lamgerr/nativedesk/actions/workflows/build.yml/badge.svg" alt="Build status"></a>
  <a href="https://github.com/Lamgerr/nativedesk/releases"><img src="https://img.shields.io/github/v/release/Lamgerr/nativedesk?label=release" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-brightgreen" alt="Android 8.0+">
  <a href="LICENSE.md"><img src="https://img.shields.io/badge/License-GPLv3-blue" alt="License: GPLv3"></a>
</p>

---

## Overview

NativeDesk merges Termux and Termux:X11 into one application that keeps
the Termux identity (`com.termux`, unchanged `$PREFIX`, same bootstrap
and package repositories) and adds a complete desktop environment on top:

- First launch runs a guided setup (desktop, shell, editor, rendering backend, permissions) — everything is asked **before** installation starts.
- Provisioning installs a minimal, non-interactive desktop derived from Sabamdarif's `termux-desktop` tooling.
- Every launch goes straight to the desktop display. The terminal is **Kitty, inside the desktop** — the stock Android terminal is never the default landing screen.
- **Zed** (editor) and **Yapfast** (Discord client) are always preinstalled, even if skipped during setup.
- The default package mirror is **grimler.se**, pinned non-interactively through `chosen_mirrors` (no `termux-change-repo` TUI).

No Linux VM or managed rootfs is required. (Yapfast, a glibc binary, runs in a minimal Debian proot container; the X11 display itself stays native.)

## Features

| Area | Details |
|---|---|
| Desktops | XFCE, LXQt, Openbox, MATE, GNOME, Cinnamon, KDE Plasma, i3, dwm, bspwm, awesome, Fluxbox, IceWM, WMaker |
| Terminal & shell | Kitty (translucent, primary terminal) · Zsh + Pure (primary theme) · other shells/themes selectable in setup |
| Rendering | Per-device backend selection (VirGL/ANGLE, Zink, Turnip/KGSL, Vulkan wrappers) with software fallback |
| Audio | PulseAudio device/volume control + Android routing, including **Bluetooth microphones** (see below) |
| Wi-Fi | Android Wi-Fi scan/connect/forget from the desktop, with gateway/DNS/link status |
| Camera | Android camera still capture to `~/Pictures/NativeDesk` |
| Passkeys | CTAP2 authenticator on a Unix socket, backed by Android Credential Manager |
| Secrets | AndroidKeyStore-backed vault, `nativedesk-secret` CLI, GNOME keyring integration |
| Input | Trackpad / simulated-touch / direct-touch modes, press-and-hold drag from the cursor, pinch zoom, cursor pan above the soft keyboard |
| Notifications | One unified notification (sessions, wake-lock toggle, exit, X11 actions) |

## Requirements

- Android **8.0+**
- Internet during setup; recommended **8 GB+ free storage** (APK ≈ 140 MB universal; desktop + apps add several GB)
- `arm64-v8a` recommended

> [!WARNING]
> NativeDesk uses the `com.termux` package identity. **Uninstall stock Termux and Termux:X11 before installing** — Android cannot co-install two apps with the same package name, and a different signature fails with `INSTALL_FAILED_SHARED_USER_INCOMPATIBLE`. Back up `$HOME` contents you need first.
>
> On Android 13+, NativeDesk no longer joins the `com.termux` shared UID for new installs (`sharedUserMaxSdkVersion="32"`), so Termux plugins do not block installation. On Android 12 and older, uninstall Termux plugins too.

## Installation

1. Download the latest `NativeDesk-vX.Y.Z.apk` from [GitHub Releases](https://github.com/Lamgerr/nativedesk/releases).
2. Uninstall any existing Termux-family apps (see warning above).
3. Install the APK and open **NativeDesk**.

> [!NOTE]
> Builds are signed with the shared Termux test key, as upstream Termux GitHub builds are. Only install APKs obtained from this repository.

### If Android says "App not installed"

- Uninstall stock Termux, Termux:X11, and all Termux plugins. NativeDesk uses the `com.termux` identity and cannot co-install with them.
- If an older NativeDesk build was signed by another builder, uninstall it first. Android will not replace an app with a different signing key.
- Keep at least 1 GB free for the APK download and package staging. Setup then needs 5 GB free.
- Releases from v0.11.21 are non-debuggable and signed with v1, v2, and v3 schemes. Re-download the APK from the latest GitHub release instead of reusing an older file.
- If the APK still says "App not installed", check for a leftover `com.termux` package or a Termux plugin signed with another key. Uninstall every Termux-family app, reboot, then install again.

## First launch

1. **Setup questionnaire** — desktop environment/style, browser, communication app, editor, shell/theme, fonts, graphics backend (auto-recommended from your device, or manual), display, permissions, startup behaviour, optional container. Nothing is prompted during installation.
2. **Review → Install** — clean streaming console with one progress bar, percentage, and time remaining.
3. **Boot animation** (full-black, centered logo) into the desktop. A one-time welcome window offers install-apps, bug-report, documentation, files, and terminal shortcuts.

The desktop then starts on every launch. If startup was set to *manual* (or the display fails to open), a home screen offers **Open desktop / Open terminal / Settings** — the terminal there is a recovery tool only. A long-press **New session** launcher shortcut also opens a terminal on request.

## NativeDesk Settings

`nativedesk-settings` (desktop menu or terminal) is the control panel inside the desktop:

| Page | What it manages |
|---|---|
| Overview | Display, current audio device, network, battery, bridge status, storage |
| Audio | Bluetooth/Android device selection, microphone level test, PulseAudio sinks/sources/volume/mute |
| Wi-Fi | Scan, connect, disconnect, forget saved networks, power, Android settings panel |
| Camera | Camera list, still capture with preview, permission |
| Passkeys | CTAP2 socket status + live authenticator test |
| Secrets | Keystore vault CRUD, GNOME keyring start/unlock/Seahorse |
| Termux | `termux.properties` editor, package mirror (grimler.se ⇄ default) |
| System | Desktop restart, display-settings shortcut, Kitty/Files, permissions |

### Bluetooth microphones

Termux/PulseAudio has no Bluetooth microphone source, so selection happens on the Android side:

1. Connect the headset in Android Bluetooth settings.
2. Settings → **Audio** → **Use as microphone** on your Bluetooth device (approve the mic permission if prompted).
3. Press **Test microphone** and speak — the level meter should move. This records from the routed input, proving Bluetooth audio is flowing.
4. Join your call (e.g. Yapfast). *Use automatic routing* resets Android routing.

PulseAudio defaults on the same page control what Linux apps record/play; they follow the Android route above.

### Wi-Fi

Scan shows nearby networks (signal, security). **Connect** prompts for a password if needed and submits through Android (system approval dialog on-device). **Forget** removes NativeDesk-saved networks. Status shows SSID, IP, gateway, DNS, link speed and frequency. **Wi-Fi power** attempts a toggle; on Android 10+ apps cannot toggle Wi-Fi directly, so use **Android Wi-Fi settings** on that page for full system control.

### Passkeys

Desktop apps get a FIDO2/CTAP2 authenticator at `~/.nativedesk/passkey.sock`, implemented via Android Credential Manager — `makeCredential`/`getAssertion` show the native Android passkey sheet and keys live in the system credential store. The Passkeys page tests the socket live (`authenticatorInfo`). Browsers/apps must speak CTAP2 to the socket; see *Developer protocols* below.

### Secrets and keyring

Secrets are AES-256-GCM encrypted under an **AndroidKeyStore** key (hardware-backed where available) and managed via the Secrets page or CLI:

```bash
nativedesk-secret set github lamgerr        # prompts for the value
nativedesk-secret get github lamgerr
nativedesk-secret list
nativedesk-secret delete github lamgerr
```

Writes mirror to the session keyring via `secret-tool` when installed. The same page starts/unlocks `gnome-keyring-daemon` and opens Seahorse (`pkg install seahorse`).

## Display controls

| Gesture | Trackpad mode (default) | Simulated touch |
|---|---|---|
| Tap | Click at the current cursor position | Click |
| Press & hold, then move | **Drag** from the current cursor position | Drag |
| 1 / 2 / 3 fingers | Left / right / middle click | Left / right / middle click |
| Pinch | Zoom (view follows cursor) | Zoom |
| 3-finger swipe | Configurable user actions (keyboard, extra-keys bar, …) | Same |

The extra-keys bar provides Esc/Ctrl/Alt/arrows, keyboard toggle, zoom, preferences, and exit. Display resolution, scale, filtering, orientation, idle timeout, and all gesture/wake behaviours are configured in the Android-side **display settings** (toolbar Preferences button, or Settings → System → *Open*).

## Command-line tools

| Command | Purpose |
|---|---|
| `nativedesk-settings` | Desktop settings app |
| `nativedesk-secret …` | Secrets vault CLI (above) |
| `nd-session` | Start or stop the one X11 display and desktop session |
| `kitty` | Primary terminal |
| `zed` | Zed editor |

## Troubleshooting

| Symptom | Fix |
|---|---|
| Black screen / stuck on boot | Reopen NativeDesk. Still stuck: home screen → *Open terminal*, check `~/.nativedesk/setup.log`. |
| Mic test stays silent | Reconnect headset, re-select it under Audio → Bluetooth, approve mic permission, retry test. |
| Wi-Fi scan empty | Grant nearby-Wi‑Fi/location permission (Settings → System); Android throttles scans — wait and rescan. |
| No/wrong sound in X11 apps | Set both layers in Settings → Audio: Android route (physical device) and PulseAudio default sink/source. |
| Camera capture fails | Grant camera permission; close other camera users. |
| apt repository errors | Switch mirror in Settings → Termux, or run the non-interactive grimler.se command below. |
| `curl` fails with `cannot locate symbol "ngtcp2_..."` | A package upgrade left `libcurl` newer than `libngtcp2`. Run the command below; the setup script now syncs the base system before installing packages and repairs `curl` automatically. |
| `Process completed (signal 9)` on Android 12+ | Android phantom-process limits (affects stock Termux too). Exempt NativeDesk from battery optimization in Android Settings. |

### Force grimler.se without the TUI

`termux-change-repo` is interactive only. Once NativeDesk has installed its helper, one command pins grimler.se, updates the indexes, and repairs a `curl`/`libngtcp2` mismatch:

```bash
nativedesk-mirror grimler.se
```

If the helper is not installed yet, the equivalent one-liner is:

```bash
ln -sfn "$PREFIX/etc/termux/mirrors/europe/grimler.se" "$PREFIX/etc/termux/chosen_mirrors" && sed -i -E 's#https?://[^[:space:]]*/termux-(main|x11|root)#https://grimler.se/termux/termux-\1#g' "$PREFIX/etc/apt/sources.list" "$PREFIX"/etc/apt/sources.list.d/*.list "$PREFIX"/etc/apt/sources.list.d/*.sources 2>/dev/null; apt-get update && apt-get -o Dpkg::Options::=--force-confold dist-upgrade -y
```

`chosen_mirrors` is what `pkg` reads; pinning it stops `pkg` from testing every mirror and replacing the sources with a random one. `apt` uses GnuTLS, so the command still works while `curl` is broken.

## Known limitations

- Wi-Fi power toggle and the full saved-networks list are restricted by Android for normal apps; use the system Wi-Fi panel / NativeDesk's saved list.
- Passkeys require apps to speak CTAP2 over the documented socket; there is no injected FIDO device for browsers that only look for kernel devices.
- Bluetooth SCO microphone quality depends on the headset/device negotiated profile.
- No root is required or used. Not distributed via Google Play.

## Building from source

GitHub Actions is the supported build path (`.github/workflows/build.yml`, JDK 17, SDK 36, NDK `29.0.14206865`, plus `bison` for the X11 CMake build):

```bash
./gradlew testDebugUnitTest assembleDebug
```

| Path | Contents |
|---|---|
| `app/` | Android app (`com.termux`): setup UI, Termux service/activity, X11 settings, device bridge, passkey bridge, provisioning |
| `lorie/`, `shell-loader/` | Vendored Termux:X11 display stack |
| `termux-shared/`, `terminal-emulator/`, `terminal-view/` | Termux libraries |
| `provisioning/` | Non-interactive provisioning script + `nativedesk-settings` source |
| `CONCEPT.md` | Design decisions and background |

<details>
<summary>Developer protocols (device bridge &amp; passkey socket)</summary>

**Device bridge** — desktop processes ↔ Android via atomic JSON files in `~/.nativedesk/bridge/`:
request (`{"id", "action", ...}`) → `response.json` (matching `id`, `ok`, `message`), plus periodically rewritten `status.json` (audio devices/routes, Wi-Fi + scan results, network transports/gateway/DNS, cameras, battery, permissions, passkey/vault state).
Actions: `status`, `set_audio_input`, `set_audio_output`, `clear_audio_route`, `mic_level`, `wifi_scan`, `wifi_connect`, `wifi_disconnect`, `wifi_forget`, `wifi_set_enabled`, `wifi_open_settings`, `camera_capture`, `request_permissions`, `secret_set`, `secret_get`, `secret_list`, `secret_delete`.

**Passkey socket** — abstract Unix socket named `/data/data/com.termux/files/home/.nativedesk/passkey.sock` (Linux clients connect with a leading `\0`).
Framing: 4-byte big-endian length, then 1 command byte + CBOR (request) / 1 CTAP status byte + CBOR (response).
Commands: `0x01` makeCredential, `0x02` getAssertion, `0x04` authenticatorInfo, `0x06` clientPin (reported not set). Registration/assertion run through Android Credential Manager.

</details>

## Credits

- **Termux** (`termux/termux-app`) — base app, terminal emulator, bootstrap. GPLv3 (`LICENSE.md`); terminal-emulator parts retain upstream Apache-2.0 notices.
- **Termux:X11** (`termux/termux-x11`) — vendored `lorie` display stack, GPLv3, with NativeDesk patches.
- **Sabamdarif `termux-desktop`** — provisioning derived from it, GPL-3.0-or-later (`provisioning/LICENSE.sabamdarif`).
- Packages installed during setup remain under their upstream licenses.

## Support

Bugs and requests: [GitHub Issues](https://github.com/Lamgerr/nativedesk/issues) — include device model, Android version, desktop environment, and `~/.nativedesk/setup.log` (plus `logcat` tags `NativeDeskBridge` / `NativeDeskPasskey` for bridge issues).
