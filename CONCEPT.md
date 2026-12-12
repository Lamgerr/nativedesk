# NativeDesk

## Concept

**NativeDesk** is a proposed Android application that turns native Termux into a complete, reproducible XFCE desktop. The full standalone target is one APK, but a lower-cost companion-app MVP can orchestrate official Termux, Termux:X11, Termux:API, rendering, and desktop components. A user opens NativeDesk, answers a short first-run wizard, and lets it install, configure, render, and restore a desktop session. No root is required. Packaging choice determines which separate apps remain necessary.

The project name is NativeDesk. A full standalone custom-package release could use an organization-owned package name, but a custom name is **not required for one APK**. Keeping `com.termux`, shipping a companion app, or merging X11 into official Termux can reduce cost. If a custom name is chosen, it is not a renamed copy of an existing installation: every rebuilt binary, script, repository path, permission declaration, intent target, `$PREFIX`, and package prefix must match.

### Chosen packaging direction

**Keep Android `applicationId=com.termux`.** Do not rename Termux’s package id or `$PREFIX`. Preserve `$PREFIX=/data/data/com.termux/files/usr`, generated `/data/data/com.termux` paths, `com.termux.x11`, `com.termux.api`, package ids, bootstrap contents, repository paths, rendering references, permissions, intents, caches, and generated scripts. Reuse official signed per-architecture Termux packages and repository metadata.

- **Supported OS:** Android 8.0 or newer (`minSdkVersion=26`); build and target SDK remain aligned with Android 17 APIs.
- **Selected track:** **B — One APK, keeping `com.termux`.**
- **Product name:** NativeDesk, or another visible app label; visible branding can change without rebuilding Termux packages.
- **Display target:** embedded X11 merged into customized Termux; `com.termux.x11` no longer needs to be a separate app for NativeDesk.
- **Provisioning:** NativeDesk runs curated sabamdarif provisioning inside Termux while retaining `com.termux`.
- **Cost avoided:** no custom `$PREFIX`, no bootstrap rebuild, no package rebuild, no custom repository, no package-name migration, no transparent path remapping.
- **Tradeoff:** NativeDesk cannot install alongside stock Termux; it replaces stock Termux or requires removing it. Custom branding isolation and conflict-free coexistence are not provided.
- **Inactive alternatives:** Companion app, custom package name, transparent remapping, custom `$PREFIX`, and full rebuild are documented below as optional future tracks, not requirements.

NativeDesk is **native Termux userspace**, not full Linux, not an actual replacement Linux kernel, not a Debian virtual machine, and not rooted Android. XFCE runs through an embedded X11 display. Android continues to provide the kernel, security boundaries, drivers, services, and application sandbox. Hardware acceleration means using every suitable acceleration facility that Android and the device expose; it cannot create hardware support, root access, kernel features, or drivers that do not exist.

---

## Goal

Create a polished, reproducible, minimal-but-expandable Linux-style desktop experience for Android:

- One APK
- Native Termux runtime
- Embedded Termux:X11 display
- XFCE desktop
- Automatic first-run provisioning
- Full hardware acceleration when supported by the device
- Automatic renderer detection and tested per-device fallback
- A curated but optional full application profile
- Minimal Termux shell as the base
- Persistent user data
- Resume, retry, update, backup, and recovery
- No root requirement
- No mandatory proot or Debian container

The intended user should install the app, choose a profile, grant only requested permissions, wait while installation completes, and begin using the desktop. On later app launches, the app restores X11, rendering, audio, keyring, XFCE, and the previous session. A separate terminal remains available inside XFCE and in a native Termux mode.

---

## What the project should preserve from sabamdarif termux-desktop

The provisioning layer should reuse or fork `sabamdarif/termux-desktop`, rather than inventing an installer from scratch. Its actual `setup-termux-desktop` script shows that it can install native Termux desktop environments, themes, fonts, shells, apps, rendering drivers, X11 sessions, optional VNC, autostart, and optional containers.

### Desktop support

The upstream project currently offers XFCE, LXQt, Openbox, MATE, GNOME, Cinnamon, KDE Plasma, i3, dwm, bspwm, awesome, fluxbox, icewm, and WMaker, with styles where available. GNOME is marked buggy. NativeDesk should expose XFCE first; additional desktops and window managers can become optional profiles after clean testing.

### Installation profiles

The upstream installer offers Custom, Generic with hardware acceleration, Generic without hardware acceleration, and Lite modes. It also supports non-interactive configuration files, reinstallation, style changes, rendering changes, desktop changes, display changes, autostart changes, reset, and removal.

NativeDesk should retain these ideas in its own validated profile system. The first release can offer:

- **Minimal:** XFCE, terminal, shell, rendering, basic tools
- **Personal:** curated browser, editor, media, keyring, fonts, icons
- **Development:** Git, SSH, language servers, CodeOSS, Zed, Kitty, build tools
- **Full:** all tested optional apps and extras
- **Custom:** individual selections
- **Offline:** only locally bundled or cached packages
- **Recover:** reinstall configuration without touching user data

### Custom questions

The relevant upstream Custom questions include desktop, style, browser, IDE, media player, photo editor, Wine, hardware acceleration, extra wallpapers, shell, Zsh theme, Nerd Font, terminal utilities, file-manager enhancements, X11 versus X11 plus VNC, startup, microphone, camera, and optional Linux containers.

Suggested NativeDesk questions should be simpler:

- Curated profile
- XFCE style
- Shell and prompt
- Browser
- Editor set
- Media tools
- Image tools
- Hardware acceleration preference
- Fonts, emoji, symbols, CJK, and icons
- Shared-storage access
- Microphone, camera, notifications, and Bluetooth permissions
- Extra wallpapers
- Extra application pack
- Session restore
- Start on app launch
- Start on device boot when Android permits
- Backup policy
- Advanced renderer override

### Browser choices

The upstream browser choices include Firefox, Chromium, both, or skip. NativeDesk can add curated tested browser choices such as Zen Browser while keeping upstream choices as optional modules. Browser rendering must be tested independently; renderer environment intended for Kitty, Zed, CodeOSS, or XFCE must not leak into every app.

### Editor choices

The upstream IDE choices include VS Code, Geany, NeoVim, all, or skip. NeoVim profiles include Stock, NvChad, LazyVim, and a personal configuration. NativeDesk can add CodeOSS, Zed, Kitty-related development tools, Geany, NeoVim, and optional personal configuration packs. Every editor receives appropriate rendering, clipboard, font, keyring, file-access, and session support without forcing one renderer on all applications.

### Shell choices

The upstream shell choices include Zsh with zinit, Bash with ble.sh, custom Bash, and stock Termux Bash. Zsh themes include an upstream theme, Powerlevel10k, and Pure. NativeDesk can ship a curated **Zsh + Pure** profile while preserving Bash, Zsh + Powerlevel10k, Bash + ble.sh, stock Bash, and optional shell frameworks.

### Chosen terminal and shell profile

- **Primary terminal:** Kitty, selected as XFCE’s `TerminalEmulator`.
- **Kitty rendering:** accelerated when supported, with tested per-device and safe `llvmpipe` fallbacks.
- **Kitty translucency:** `background_opacity 0.88`, `dynamic_background_opacity`, corrected `background_tint`, readable `text_composition_strategy`; enable `xfwm4` compositing.
- **Fonts:** `0xProto Nerd Font Mono`, Nerd Font glyphs, Noto Color Emoji, Noto Sans Symbols2, Noto Sans CJK SC; UTF-8; no-tofu `symbol_map`; honest ligature behavior.
- **Shell:** Zsh.
- **Prompt:** **Pure**, selected upstream as `pure_zsh`, with zinit; `0xProto` Nerd Font selected.
- **Existing configuration:** back up and preserve user Kitty and XFCE configuration; NativeDesk Kitty settings are a separate include rather than replacing `kitty.conf`.

The base app must remain minimal. Full shell enhancements, Nerd Fonts, emoji, CJK, symbols, Zsh plugins, Git prompts, completions, and utilities are installed only when selected. Fonts must not cause tofu in Kitty or other terminals. Basic shells and core utilities remain available even in Minimal mode.

### Apps and utilities

Optional modules can include:

- Kitty and other terminals
- Zed, CodeOSS, Geany, NeoVim, and other editors
- Firefox, Chromium, Zen Browser, and other tested browsers
- VLC, MPV, music, video, camera, and recording tools
- GIMP, Inkscape, image viewers, OCR, PDF, and document tools
- File-roller, file manager enhancements, scripts, encryption, checksums, conversion, PDF processing, archive tools, permissions, backup, and batch operations
- Office, LibreOffice, notes, Markdown, diagrams, and printing
- Git, SSH, GPG, remote development, containers, language servers, compilers, runtimes, package managers, cloud tools, and network utilities
- Bluetooth, audio, microphone, speaker, camera, scanner, USB, printer, gamepad, and peripheral tools where Android permits access
- App store, extension store, package search, and software center
- Optional Wine Hangover, native arm64 Wine, or other compatibility modules
- Optional proot or chroot Linux container for apps that cannot run in native Termux
- Optional VNC in addition to X11
- Optional vSouchi camera support
- Wallpapers, themes, icons, cursors, fonts, sound themes, and session customization

No optional component is promised merely because upstream lists it. Each component needs a tested Android-compatible build, license review, rendering test, permission test, upgrade test, and recovery test.

---

## X11 display versus Android rendering

### Short answer

**Yes. Display is X11, while rendering output onto Android can and should use Android-native accelerated rendering.** This does not require a second Android display app. NativeDesk can embed Termux:X11’s X11 server and renderer inside its X11 activity and add renderer selection, higher-quality output scaling, native-resolution matching, damage optimization, zero-copy buffer sharing, optional GLES3/Vulkan backends, color/filter options, rendering diagnostics, and safe fallbacks.

X11 applications render into X11 pixmaps or shared rendering targets; they do not automatically emit Android-native widgets. Android can accelerate **final frame output**, scaling, filtering, clipping, compositing, cursor rendering, buffer transfer, and display timing. It cannot infer an application’s original vector intent, improve pixels already rendered at low resolution, or transparently move rendering inside Kitty, XFCE, browsers, Zed, CodeOSS, Mesa, or other Linux applications onto Android unless those apps use a supported shared rendering path. Application-internal acceleration requires DRI3, shared-memory, `AHardwareBuffer`, VirGL, native GPU, or another supported rendering bridge inside the application.

### What Termux:X11 already does

The current Termux:X11 source confirms that Android rendering is already present; NativeDesk should extend it rather than duplicate it.

- `LorieView`, a `SurfaceView`, supplies an Android `Surface` / `ANativeWindow` to native rendering.
- The native renderer uses EGL + **OpenGL ES 2**, Android `Surface`, renderer thread, `eglSwapBuffers`, frame scheduling, `Choreographer`, viewport calculation, pan, zoom, scaling, `GL_NEAREST`, `GL_LINEAR`, and source cropping.
- The renderer receives `LorieBuffer` frames in regular memory, shared-memory/fd, or `AHardwareBuffer` form.
- Shared-memory frames can be uploaded to GPU textures; only damaged rows are uploaded when supported.
- `AHardwareBuffer` frames can avoid CPU copies by creating `EGLImageKHR` with `EGL_NATIVE_BUFFER_ANDROID` and binding it with `glEGLImageTargetTexture2DOES`.
- The X server has EXA pixmaps, Present, DRI3, shared-buffer transport, `lorieEnsureGpuSampleable`, `loriePresentFlip`, `lorieSyncRootForGpu`, and conversion from ordinary pixmaps to shareable output.
- DRI3 paths can receive raw `AHardwareBuffer` handles over Unix sockets.
- `AHardwareBuffer` output is preferred where supported; shared-memory + `glTexSubImage2D` + CPU rendering is an explicit legacy fallback.
- Runtime `needsLegacyDrawing()` checks whether `AHardwareBuffer` pixels reach the GPU correctly and automatically falls back.
- Separate cursor output can use `ASurfaceControl` overlay or GPU texture rendering.
- `TERMUX_X11_FORCE_FLIP`, force-flip testing, legacy-drawing mode, renderer diagnostics, and per-device testing exist.
- Pelya Debian NoRoot uses a separate XSDL X server + Android output app. That packaging pattern does not imply XSDL provides greater acceleration; Pelya’s own README explicitly lists no current OpenGL support. NativeDesk can borrow packaging ideas while retaining Termux:X11’s GLES renderer.

### What can improve display quality

1. **Avoid double scaling.** Match X11 output resolution to Android native pixels; choose correct DPI, Xft DPI, XFCE scaling, app scaling, cursor size, font rendering, hinting, subpixel layout, and integer versus fractional scaling. A perfect renderer cannot restore detail lost before X11 output.
2. **Select output filtering.** Nearest-neighbor, bilinear, sharp bilinear, bicubic, Catmull-Rom, Lanczos, or tested high-quality scaling; optional edge-aware upscale or sharpening only after testing. Preserve exact pixels when X11 output already equals Android output.
3. **Match display timing.** Match refresh rate, remove frame-rate caps, correct VSYNC, frame pacing, `Choreographer`, `eglSwapInterval`, damage flush, scanout, latency, triple buffering, keyboard input latency, touch latency, and display refresh. Keep `eglSwapInterval(0)` only when another frame pacer owns timing.
4. **Match color output.** sRGB, correct BGRA/RGBA conversion, opaque-versus-transparent formats, 8-bit output, 10-bit output if exposed, HDR only if supported, color profile, dithering, gamma, contrast, and subpixel text. Avoid accidental BGRA swizzle, premultiplied-alpha errors, gamma errors, or Android view scaling.
5. **Reduce copies.** Prefer `AHardwareBuffer`, DRI3, Present flip, shared memory, damage regions, retained textures, partial uploads, row uploads, pixmap reuse, buffer pools, and GPU-sampleable pixmaps. Avoid full-frame CPU readback, `memcpy`, `glTexImage2D` replacement, format conversion, extra canvas layers, or screenshot rendering when zero-copy is possible.
6. **Separate layers.** Render cursor separately, use `ASurfaceControl` overlay where safe, preserve transparent cursor, render popups/menus correctly, punch correct holes in `SurfaceView`, keep keyboard insets, panels, fullscreen, external display, picture-in-picture, and multi-window overlays from obscuring output.
7. **Use native-quality XFCE rendering.** Test `xfwm4` compositing on and off, XFCE scaling, Kitty fonts, browser scaling, icons, wallpaper, screenshots, text selection, animation, scrolling, drag, resize, fullscreen, video, images, HDR, and transparency. XFCE must render at native resolution before Android output scaling.
8. **Select renderer backend.** Keep current GLES2 as baseline; test GLES3, Vulkan, `SurfaceFlinger`, `SurfaceControl`, hardware-composer output, or accelerated `AHardwareBuffer` pipelines only when measured on real devices. Do not replace a working baseline simply because newer APIs exist.

### Recommended rendering modes

- **Native X11:** current Termux:X11 renderer with automatic `AHardwareBuffer` or shared-memory fallback.
- **Native X11 + Zero Copy:** prefer shared `AHardwareBuffer`, DRI3, Present, EXA, GPU-sampleable pixmaps, damage tracking, no CPU readback; safe legacy fallback.
- **Native X11 + High Quality:** native resolution, correct DPI, advanced tested scaling, color-correct output, sharpening/dithering optional, filter selection, correct VSYNC; safe `GL_LINEAR` fallback.
- **Native X11 + GLES3:** optional renderer upgrade for richer shaders and output filters; retain GLES2 fallback.
- **Native X11 + Vulkan:** optional experimental backend on capable Android Vulkan devices; retain EGL/GLES fallback. No universal Vulkan acceleration claim.
- **Native X11 + Android Pane:** optional side-by-side, overlay, picture-in-picture, split view, or external-display output; X11 content and native Android content shown together, not confused as same rendering pipeline.
- **XSDL Compatibility:** optional XSDL-style output path if useful; no accuracy or acceleration claim without testing.
- **X11 + VirGL / Native Application Rendering:** accelerate rendering inside supported Linux applications separately from final X11 output. VirGL, ANGLE, Zink, native Mesa, DRI3, `AHardwareBuffer`, or app-specific rendering can complement but not replace Android output rendering.
- **Legacy:** shared-memory upload, `glTexSubImage2D`, `GL_NEAREST`, `GL_LINEAR`, software X11 rendering, CPU scaling, or no acceleration; safe recovery mode.

### What is not promised

- Android output acceleration cannot accelerate arbitrary application rendering.
- X11 itself doesn’t provide vector reconstruction or app-internal acceleration.
- Hardware acceleration remains conditional on Android EGL/GLES/Vulkan, `AHardwareBuffer`, DRI3, renderer, app, GPU, driver, format, and permission support.
- HDR, 10-bit color, advanced scaling, zero-copy, separate overlays, Vulkan, and perfect refresh can only ship after device-specific testing.
- A second Android rendering app is unnecessary for NativeDesk’s embedded X11 target.
- Display quality still depends on what XFCE and applications rendered before Android receives the frame.

### Required tests

- Compare X11 native-resolution output versus Android-scaled output.
- Test source width, height, stride, BGRA/RGBA, opaque/transparent format, color profile, dithering, gamma, scaling, filtering, sharpening, cursor, damage, partial updates, refresh, VSYNC, frame pacing, latency, fullscreen, rotation, external display, keyboard insets, picture-in-picture, `AHardwareBuffer`, FD/shared memory, regular memory, DRI3, Present flip, conversion, `legacyDrawing`, `TERMUX_X11_FORCE_FLIP`, screenshots, video, animation, scrolling, resizing, and transparency.
- Verify no full-frame CPU readback in accelerated mode.
- Verify `is_software_emulated`-style rendering diagnostics equivalent for X11 output: actual renderer backend, GPU, zero-copy status, output format, scaling mode, refresh rate, frame drops, CPU uploads, fallback reason, and safe retest.
- Benchmark frame rate, latency, CPU use, GPU use, memory, battery, artifacts, correctness, and sustained performance on Adreno, Mali, PowerVR, Xclipse, other supported devices, and software fallback.

---

## Full hardware acceleration according to device capability

NativeDesk must automatically inventory and use all acceleration available on the particular Android device. The renderer manager should probe rather than assume.

### Device discovery

Discovery should identify:

- CPU architecture and Android version
- GPU vendor and model
- Android Vulkan driver and supported Vulkan version
- OpenGL ES version and extensions
- Mesa renderer and driver
- Adreno, Mali, PowerVR, Xclipse, other supported GPU families, or unknown hardware
- Native Freedreno or Turnip possibilities
- KGSL or vendor acceleration possibilities
- VirGL availability
- ANGLE availability
- Zink availability
- Render-node or Android hardware acceleration exposure
- OpenCL, OpenGL, Vulkan, video encode/decode, image processing, or compute capabilities when exposed
- RAM, CPU, storage, display scaling, refresh rate, and thermal constraints
- Audio, microphone, camera, Bluetooth, USB, and sensor access where permission exists

### Rendering backends

The renderer manager should choose the best tested backend in this general order:

1. Native hardware Vulkan or hardware OpenGL acceleration
2. GPU-specific native drivers, including Adreno Freedreno/Turnip, Mali, PowerVR, Xclipse, KGSL, or other tested profiles
3. VirGL with ANGLE Vulkan
4. VirGL with ANGLE GL
5. Zink
6. Hardware-assisted alternatives supported by the device
7. Software rendering with llvmpipe or swrast
8. Basic X11 rendering without acceleration

The precise order must depend on measured results on the device, not a hardcoded assumption. On any device with usable hardware acceleration, NativeDesk-style rendering should not silently remain on `llvmpipe`. On unsupported devices, NativeDesk should choose a working software fallback and explain why.

### Renderer scope

Rendering acceleration applies not only to XFCE window compositing but, where supported, to:

- Terminal rendering
- X11 composition
- Browser rendering
- Editor rendering
- Games and graphical apps
- Image and video processing
- Media playback
- Video encode/decode
- Compute tasks
- 3D apps
- PRoot container apps when their rendering path supports it
- Optional Wine apps when supported

Each application receives an isolated rendering profile. Safe environment settings for Kitty must not inadvertently disable Zed acceleration; clearing VirGL variables for Kitty must not break another app; Zed-specific renderer servers must not replace session rendering for unrelated apps.

### Known tested starting point

A tested PowerVR Rogue GE8320 profile can include these findings:

- Session VirGL rendering with ANGLE GL can provide a working baseline.
- A private VirGL ANGLE Vulkan renderer can enable hardware rendering for Zed.
- Zed can run with `is_software_emulated` false.
- Conflicting Mesa GL version overrides can cause incorrect capability detection and must be removed.
- GLES and GLSL versions should be selected only after testing.
- Kitty’s hardware shader path failed with a missing `block_CellRenderData_0`, while a Kitty-only `llvmpipe` software fallback worked.
- CodeOSS can have its own rendering profile.
- This one-device result is not proof of acceleration on Adreno, Mali, Xclipse, newer PowerVR, x86_64, or other devices.

### Rendering verification

The app should show:

- Selected renderer
- Whether rendering is hardware or software
- GPU and driver name
- Backend type
- Reason for any fallback
- Required overrides
- Relevant errors
- A safe retest button
- A per-app override
- A global safe-mode switch
- Rendering diagnostics export

A clean diagnostic test should verify actual rendered output, not merely whether a window opened. Kitty should verify shader-block creation; Zed should verify `is_software_emulated=false`; XFCE should verify accelerated composition where available; media should verify actual accelerated playback; compute should verify a real compute operation where supported.

---

## Native Termux foundation

NativeDesk should embed a clean, minimal Termux runtime rather than cloning a personal `$PREFIX`.

### Minimal baseline

Possible baseline components include:

- Shells: Bash, Zsh, and optional shell frameworks
- Coreutils and basic Unix tools
- Package manager and repository configuration
- Git and SSH
- Curl and Wget
- Tar, XZ, gzip, zip, and archive tools
- Nano or Vim
- CA certificates
- Fonts
- XFCE minimal
- Embedded X11
- VirGL and renderer components
- PulseAudio or supported audio server
- GNOME Keyring or another Secret Service provider
- Clipboard integration
- Notifications
- Shared-storage helper
- Session and rendering scripts
- Provisioning engine
- Recovery shell

Full desktops, apps, language servers, extras, containers, Wine, media tools, and optional proot components are layered on afterward.

### Custom package name requirements

A custom Android package name requires more than changing the APK label:

- Rebuild app-private bootstrap assets
- Rebuild packages whose paths reference `com.termux`
- Rebuild generated scripts and symlinks
- Rebuild package repository metadata
- Rebuild shell wrappers
- Rebuild X11 launch intents
- Rebuild renderer service references
- Rebuild desktop package patches
- Rebuild optional Termux:API references
- Rebuild shared-memory or compatibility components where required
- Rebuild per-architecture packages
- Verify no hidden `/data/data/com.termux` paths remain

The current sabamdarif `check_termux` expects `$PREFIX` to contain `com.termux`, its scripts use `/data/data/com.termux`, and generated X11 commands currently target `com.termux.x11`. All must be adapted. Hardcoded paths in Termux packages must be rebuilt for NativeDesk’s actual `$PREFIX`.

### Supported architectures

Start with `aarch64` on real hardware. Validate `arm`, `x86_64`, and optional `x86` separately. Bundle per-architecture bootstrap and package caches. Do not reuse compiled binaries across incompatible Android targets or prefixes.

---

## Packaging decision: custom package name versus companion app

The custom package name is likely **the largest permanent cost**, but it is not the only way to reduce application count. “One APK” and “custom package id” are separate requirements. The full standalone goal can be pursued in stages instead of committing immediately to rebuilding Termux’s entire packaging universe.

### Four honestly compared tracks

| Track | Apps and package identity | Packaging and repository work | Maintenance | Product result |
|---|---|---|---|---|
| **A. Companion app** | NativeDesk has its own custom Android package id; official Termux, separate Termux:X11, and optional Termux:API remain installed. Sabamdarif provisioning runs inside official Termux. | Rebuild nothing in Termux. NativeDesk only patches provisioning to emit correct intents, environment, renderer choices, and session commands. Reuse official signed Termux repositories. No custom `$PREFIX`. | Lowest packaging burden. NativeDesk itself still needs updates and testing; upstream Termux, X11, sabamdarif, renderer, and app packages are maintained separately. Some upstream changes can break patch compatibility. | Fewer NativeDesk-built components, but **more than one app**. Display appears in separate X11 unless NativeDesk controls it externally. No conflict with existing Termux. |
| **B. One app, keep `com.termux`** | Customized Termux fork merged with X11; perhaps Termux:API functionality. Keep `com.termux`, existing `$PREFIX`, bootstrap format, package ids, generated paths, and external intent names or provide local replacements. | Reuse official Termux bootstrap, per-architecture packages, repository metadata, and signed repositories. Build custom app and X11 components, patch launchers, replace hardcoded `com.termux.x11` targets, and maintain only app/provisioning patches. No rebuild of every Termux package merely for a name change. | Moderate. Permanent rebasing on Termux, X11, sabamdarif, renderer, and packaging upstream. Must test X11 lifecycle, keyboard, rendering, keyring, permissions, package upgrades, and session restoration. | **One APK**, no separate Termux/X11 apps. No conflict-free coexistence with stock Termux. No custom package name, branding isolation, or custom `$PREFIX`. |
| **C. One app, custom name, reuse official packages** | Rename only Android `applicationId`; choose a new `$PREFIX`. | **Generally not viable.** Official packages contain hardcoded `/data/data/com.termux`, `com.termux`, generated shebangs, `RPATH`, symlinks, configure paths, repository metadata, and X11 targets. Reusing unpatched official binaries breaks. | Avoids permanent packaging rebuild only by accepting a non-working product. | Superficial one-APK rename; not recommended. |
| **D. One app, custom name, full rebuild** | Custom Android package id, custom app `$PREFIX`, custom X11 components, custom renderer targets, custom keyring/audio integration; no dependence on separate Termux or X11 apps. | Rebuild app-private bootstrap; rebuild every package whose contents reference old prefix or package id; regenerate scripts, symlinks, `RPATH`, `RUNPATH`, shebangs, repository metadata, package recipes, patches, assets, caches, X11 intents, renderer references, and API references. Build per-architecture. Host and sign a custom repository. Maintain offline caches, releases, rollback, provenance, and licenses. CI verifies no hidden old-package references. | **Highest initial and permanent cost.** Permanent rebasing on Termux upstream, Termux packages, X11, sabamdarif, renderer, app patches, Mesa/VirGL, and distribution tooling. Permanent package rebuilds for updates, security fixes, upstream changes, bugs, reproducibility, testing, and release engineering. | **True standalone conflict-free custom-branded one-APK desktop.** No reliance on official Termux or separate X11 app. |

### What the custom name actually buys

- Conflict-free installation alongside stock Termux
- Organization-owned branding and release identity
- Independent versioning, repository, package revision, permissions, storage, sessions, rendering, and upgrades
- Complete control over app-private files, hardcoded paths, generated scripts, X11 intents, rendering services, provisioning defaults, patches, and distribution
- Ability to ship curated modifications, fixes, additional packages, and rendering profiles
- No dependence on external Termux or X11 apps in the full track

### What it costs

- Full bootstrap and package rebuilds for new `$PREFIX`
- Per-architecture CI and testing
- Signed custom repository hosting and key management
- Continuous upstream rebasing
- Package-level source compliance, corresponding source, notices, checksums, reproducibility, security updates, rollback, migrations, and backups
- More difficult debugging when failures may come from custom-package rebuilds rather than NativeDesk itself
- Longer first MVP and recurring maintenance

### Can transparent remapping replace rebuilding?

Automated remapping can reduce migration work, but it cannot in general make an unrebuilt package access a new `$PREFIX` without the package being able to tell. The proposed rule “every attempt to access the old prefix is silently redirected” is attractive, but no complete safe implementation exists for arbitrary packages.

#### Android filesystem limits

- An unprivileged Android app can create files only inside its own app-private directory. It cannot create a symlink or directory named `/data/data/com.termux`, bind-mount it, or redirect Android’s `/data/data/com.termux` path to `/data/data/com.nativedesk`.
- A symlink created inside NativeDesk’s `$PREFIX` cannot make the old absolute `/data/data/com.termux` directory appear.
- If stock `com.termux` is also installed, `/data/data/com.termux` belongs to that app; NativeDesk cannot safely alias or rewrite it.
- Android package id and app-private directory are separate from a visible app name. Keeping only the visible name while changing `applicationId` still changes `$PREFIX`.

#### Partial mechanisms that can help

**App-side path rewriting** can replace old-prefix strings before launching commands. It can rewrite `$PREFIX`, `$HOME`, `$TMPDIR`, `PATH`, `LD_LIBRARY_PATH`, `XDG_*`, rendering socket variables, `PULSE_SERVER`, X11 socket variables, generated scripts, shebangs, symlinks, `RPATH`, `RUNPATH`, launcher intents, shell wrappers, configuration files, repository metadata, and references to `com.termux.x11`, `com.termux.api`, `com.termux`, `/data/data/com.termux`, and old `$PREFIX`. It cannot reach every string inside every package.

**An `LD_PRELOAD` compatibility shim** can intercept filesystem and process calls in dynamically linked Android/Linux programs launched with it. Typical candidates include `open`, `openat`, `creat`, `fopen`, `stat`, `lstat`, `fstatat`, `access`, `mkdir`, `unlink`, `rename`, `readlink`, `realpath`, `execve`, `execv`, `execvp`, `dlopen`, socket-related calls, and shared-memory calls. Paths passed to those calls beginning with `/data/data/com.termux` can be rewritten to `/data/data/com.nativedesk`, and `/data/data/com.termux/files` can be mapped to NativeDesk’s home and `$PREFIX`. Android intent calls can be routed through wrappers when possible.

This can help shell scripts, generated configuration, dynamically linked tools, libraries, rendering components, and packages whose only incompatibility is old absolute paths. It still requires testing per package. It cannot rewrite hardcoded `com.termux`, `com.termux.x11`, `com.termux.api`, old `$PREFIX`, old package ids, app permissions, app signatures, Android accounts, generated repository metadata, package-manager state, archive contents, binary string data, shared memory names, persistent caches, configuration already written with old paths, or references that never pass through an intercepted call. Statically linked binaries and direct syscalls bypass `LD_PRELOAD`. Package queries can still discover that `com.termux` is absent. Android intents, `am`, `pm`, `cmd`, `pkg`, `apt`, `dpkg`, `pkg-config`, shell expansion, process launching, library lookup, `RPATH`, `RUNPATH`, `/proc`, `dladdr`, `getcwd`, `realpath`, `readlink`, `uname`, environment inspection, `printenv`, `id`, app labels, UID/GID, keys, caches, sessions, sockets, X11 targets, renderer targets, keyring targets, and audio targets may reveal or break.

**PRoot-style path virtualization**, if PRoot is available, can bind NativeDesk’s new directory over `/data/data/com.termux`, translate file accesses, rewrite working directories, and provide an old-prefix view inside a PRoot session. No root is required, but processes must actually run inside PRoot. It can implement filesystem remapping more broadly than `LD_PRELOAD`, but it is not perfect invisibility. `/proc`, canonical paths, sockets, environment, process names, generated files, app intents, package-manager state, kernel-visible paths, permissions, Android package identity, already-persisted content, conflicts with stock `com.termux`, and PRoot-specific variables or artifacts can still be observed. Package `check_termux` implementations may explicitly reject PRoot. It also would not remove NativeDesk’s permanent requirement to rebase upstream.

**Automated content rewriting** can transform readable scripts, generated configuration, symlinks, `RPATH`, `RUNPATH`, shebangs, package recipes, repository files, and patch files. It cannot safely rewrite arbitrary binary machine code, shared libraries, compressed archives, databases, caches, keyring contents, already-installed package state, generated repository checksums, or opaque vendor components. Simply replacing `com.termux` in text is insufficient; generated binary content must be rebuilt, and package repository indexes and checksums must be regenerated.

#### What cannot be promised

- No arbitrary package can be made to believe it is still in `com.termux`.
- No path-redirection layer can make all packages work unchanged.
- No path-redirection layer can preserve perfect invisibility.
- No path-redirection layer removes custom repository or permanent rebasing requirements.
- No safe automatic remap can recreate missing functionality, packages, permissions, app ids, rendering drivers, X11 components, keyring components, audio components, or API apps.
- “Safe” requires testing, sandbox restrictions, conflict avoidance, rollback, secret protection, and verification; it cannot be assumed from interception alone.

#### Practical choice

Use partial `LD_PRELOAD`, PRoot, environment rewriting, or generated-script rewriting as a **migration test or compatibility layer for selected packages**, not as proof that full rebuilding can be skipped. First inventory every hardcoded old-prefix and `com.termux` reference. Run with stock Termux absent, inspect output and process-visible state, verify shader rendering, package management, shells, scripts, keyring, audio, X11, rendering, libraries, sockets, session restore, and generated configuration, and check that no package receives clues that remapping occurred.

- **Lowest risk:** keep Android package id `com.termux`; rename only app label and branding.
- **Cheaper one-app route:** merge X11 into customized Termux while retaining `com.termux` and `$PREFIX`.
- **Robust custom-name route:** rebuild bootstrap, packages, repository, generated content, X11 targets, rendering references, permissions, caches, and per-architecture releases.
- **Experimental route:** test transparent remapping on a subset; don’t promise it as a substitute for rebuilding.

### Recommended honest progression

1. **Selected starting point: Track B.** Keep `com.termux`, keep `$PREFIX`, merge X11, reuse official packages, implement in-app provisioning, preserve rendering patches, and ship one APK named NativeDesk. Accept that it replaces or cannot coexist with stock Termux.
2. **Optional lower-cost checkpoint: Track A.** If a companion app is acceptable, validate provisioning, rendering, XFCE, apps, keyring, audio, rendering, session restore, and user experience before merging X11; then add embedded X11.
3. **Optional future track: Track D.** Move to custom package name + full rebuild only when conflict-free installation, custom branding, independent packaging, custom patches, curated packages, independence, or full control justify permanent per-architecture rebuilds, signed repository hosting, testing, and upstream rebasing.
4. **Reject Track C.** A custom name cannot safely reuse official packages. Partial transparent remapping is experimental, not equivalent. Consider **custom name + selected rebuilt packages** only after inventorying hardcoded references; full rebuild remains safer unless proof shows otherwise.

The critique is accepted: custom package name should not be smuggled in as incidental work. It is the main price for a truly standalone conflict-free renamed product. Because the current direction is **`com.termux`**, that permanent packaging cost is avoided; Track B ships one app but not a second coexisting Termux; Track A reduces cost further but adds separate apps.

---

## What should be reused from Debian NoRoot by Pelya

Pelya’s `debian-noroot`, Play Store package `com.cuntubuntu`, proves that a no-root Android app can package a Linux-like userspace and XFCE in one app. Its relevant structure includes:

- APK-packaged app-private root files
- Per-architecture payloads
- First-run rootfs preparation
- Native compatibility libraries
- Patched `proot`
- `android-shmem`
- `fakechroot`
- Android shared-memory adaptations
- Custom loader support
- Rootfs and distribution asset construction
- Package scripts
- App-private storage
- Shared-storage links
- DBus and XFCE session preparation
- Persistent home directory

The upstream README explicitly says it is not full Debian, not rooted, not a full OS, no OpenGL, no current audio, no general hardware access, no app move to SD card, no root-only servers, and limited shared storage. NativeDesk should retain the app-packaging lessons but not inherit those rendering limitations; instead it can build on native Termux and modern VirGL, ANGLE, native GPU drivers, and tested rendering fallbacks.

NativeDesk’s core is **native Termux + X11**, not **PRoot + Debian + XSDL**. Pelya can inform packaging, asset extraction, permissions, and session restoration, but its PRoot requirement is not part of NativeDesk’s core.

---

## Reproducible provisioning

Provisioning must be deterministic, resumable, non-destructive, versioned, testable, and safe.

### Source control

Maintain separate versioned components:

- Android app
- Merged X11 component
- Native Termux package repository
- Bootstrap builder
- Sabamdarif-derived provisioning
- Curated profile definitions
- Renderer profiles
- Device test results
- Themes, icons, fonts, wallpapers, and configuration templates
- Patches for Kitty, Zed, Mesa, XFCE, renderer, or other packages
- Release packaging and signing policy
- Licensing notices and corresponding source materials

### Provisioning lifecycle

The app should track provisioning state across app restarts. Steps include:

1. Verify architecture, Android version, storage, battery, network, and app permissions.
2. Extract or download verified minimal bootstrap.
3. Initialize app-private home and `$PREFIX`.
4. Select package repositories and mirrors.
5. Install minimal shells and required infrastructure.
6. Save renderer profile.
7. Install X11 + XFCE.
8. Install shell and terminal.
9. Install fonts, icons, themes, and session configuration.
10. Install keyring, clipboard, audio, notifications, and shared-storage support.
11. Install selected applications.
12. Install optional modules.
13. Generate XFCE session, rendering scripts, launcher entries, and app associations.
14. Validate rendering, shaders, keyboard, mouse, touch, clipboard, audio, storage, keyring, and session restore.
15. Mark provisioning complete and save versioned checkpoints.

Every checkpoint must be safe to resume. Failure in one app must not force reinstalling the entire desktop. Retry only failed verified downloads or package steps. Provide readable logs, progress, disk-space checks, mirror testing, offline cache use, and recovery.

### Safe configuration rules

- Preserve existing user configuration by default.
- Show changes before replacing configuration.
- Keep backups.
- Separate shipped templates from user-owned files.
- Do not reset keyring.
- Do not delete home, projects, documents, shell history, repositories, extensions, or app data.
- Do not run uncontrolled remote scripts.
- Pin upstream commits, releases, checksums, package versions, repository snapshots, and patch sets.
- Verify downloads and package integrity.
- Make migrations explicit.
- Keep secrets out of logs, caches, backups, diagnostic exports, and provisioning checkpoints.
- Support clean install, upgrade, reinstall configuration, restore, reset rendering, and complete removal with a user data choice.

### Package repository

A custom package name requires a custom reproducible package repository. Package patches and generated bootstrap assets must be built in CI for every supported architecture. Users should receive signed releases and signed packages. Update mechanisms must preserve user data and allow rollback.

---

## XFCE and display

The first complete session should provide:

- Fullscreen embedded X11 display
- `DISPLAY` session configuration
- `:0` display number
- XFCE window manager
- Panel
- Desktop and wallpaper
- Application menu
- Application icons
- File manager
- Terminal
- Settings manager
- Session and startup manager
- Power and screensaver handling appropriate to Android
- Clipboard manager
- Notification service
- Sound control
- Keyring integration
- Scaling and DPI
- Fonts
- Themes
- Window position and size restoration
- Fullscreen and windowed modes
- Session restoration

### Input and output

Support keyboard, touch, mouse, stylus, scrolling, multi-touch where possible, gamepad, external display, clipboard, drag and drop, shared storage, screenshots, screen recording if permitted, Android share integration, printing if supported, audio output, microphone if permitted, camera if permitted, Bluetooth if permitted, USB if permitted, and clipboard synchronization. Provide safe keyboard modes for terminal, XFCE, browser, editing, and fullscreen games.

### Application integration

Install XFCE launchers, MIME associations, icons, URL handling, file-open handling, terminal integration, `xdg-open`, notifications, keyring, environment variables, session environment, and app-specific renderer wrappers. Validate that launchers launch the correct NativeDesk package components, not external `com.termux` or `com.termux.x11`.

---

## Android permissions and security

Request only permissions required by selected profiles. Possible permissions include shared storage, microphone, camera, notifications, Bluetooth, location only if chosen, USB, network, and boot restoration. Storage permission does not imply access to Android protected system locations. No root is required or requested.

Security requirements include:

- Keep app-private `$PREFIX`, home, renderer sockets, keyring, logs, caches, backups, and temporary files private.
- Protect shared-storage writes.
- Protect secrets and credentials.
- Avoid exporting diagnostic data containing secrets.
- Run provisioning only from trusted pinned sources.
- Verify checksums and signatures.
- Keep user data separate from replaceable system files.
- Support keyring unlocking without silently resetting it.
- Keep remote renderer and audio sockets local unless explicitly configured otherwise.
- Follow Android sandbox, app-permission, seccomp, SELinux, phantom-process, battery, and process-killer constraints.
- Explain Android limitations rather than attempting to bypass them.

NativeDesk cannot provide arbitrary Android permission escalation, root-only kernel operations, device-owner capabilities, protected Android storage, hidden hardware access, or full Linux security behavior.

---

## Startup, restoration, and device boot

### App launch

On every launch:

1. Restore saved configuration.
2. Finish or resume provisioning.
3. Start required renderer processes.
4. Start audio and keyring.
5. Start X11 on `:0`.
6. Set `DISPLAY`.
7. Restore environment.
8. Start XFCE.
9. Restore session.
10. Enter fullscreen display or the first-run wizard.
11. Show a recovery screen if a required component fails.

**Launch target (decided):** launching NativeDesk never opens the Android Termux terminal (`TermuxActivity`) by default and never creates a default terminal session at boot. The launcher activity is a router: setup on first run, then the black boot animation, then the X11 display activity (`com.termux.x11.MainActivity`, merged in-app). The desktop is started with the background `APP_SHELL` runner (no terminal session, no terminal UI). The terminal is accessed inside the desktop as usual — Kitty is the primary terminal installed by provisioning. `TermuxActivity` remains only as an explicit recovery action (home screen button, "new session" shortcuts) and internal parent for Help/Settings; the foreground notification also routes through the launcher router to the display. If the user chose "Do not start display" during setup, or the display cannot be opened, the router shows a home screen with explicit **Open desktop / Open terminal / Settings** actions instead of silently showing a terminal.

A stale X11 socket, renderer socket, dead process, incomplete package installation, lost rendering server, or interrupted first run must be detected and repaired automatically where safe.

### Next boot

The minimum reliable promise is **restore NativeDesk and its display mode on next app launch**. An optional preference can request **start on device boot**. Implementation would need boot-completed permission, persistent preference, process restoration, X11 restart, XFCE restart, rendering restart, keyring restoration, audio restoration, and session restoration.

However, stock Android normally prevents an app from launching fullscreen activities from the background after boot. Foreground-service restrictions, OEM battery killers, Android version differences, and process death can intervene. Guaranteed fullscreen display at device boot requires user tapping the app, launcher replacement, device-owner provisioning, root, or OEM permission. NativeDesk can implement best-effort boot restoration and honestly report whether Android permitted activity launch; it cannot claim unconditional boot-to-desktop on every phone.

---

### Package mirror and desktop settings app

The default Termux package mirror is **grimler.se** (`https://grimler.se/termux/termux-main`, `termux-x11`, `termux-root` — the mirror set `termux-change-repo` offers). Provisioning pins `$PREFIX/etc/termux/chosen_mirrors` to the grimler mirror file and rewrites every apt source URL for the main/x11/root channels, so no `termux-change-repo` TUI is needed and `pkg` cannot overwrite the selection with a random mirror. Other repositories (tur etc.) keep their own mirrors; the desktop settings app can switch mirrors back and forth and re-run the index update.

NativeDesk ships **NativeDesk Settings**, a minimal GTK desktop app (installed to `$PREFIX/bin/nativedesk-settings` with a desktop entry) for managing the system from inside the desktop: Termux properties (`~/.termux/termux.properties`) and mirror, PulseAudio devices/volume for Linux apps, Android Wi-Fi (real SSID scan/connect through Android, with the system approval dialog — never a fake Ethernet device), Android camera still capture to `~/Pictures/NativeDesk`, battery/storage/permissions, and display settings launch. Android-only operations go through a file-based device bridge (`$HOME/.nativedesk/bridge/*.json`, atomic writes) served by `NativeDeskDeviceBridge` in the Android app.

**Bluetooth audio input:** Termux/PulseAudio has no Bluetooth microphone source to select. Bluetooth SCO/BLE headset microphones therefore appear in the desktop app from the Android bridge (real `AudioDeviceInfo` enumeration), and choosing one routes audio Android-side (`setCommunicationDevice` + Bluetooth SCO start, microphone permission requested in-flow) — this is the supported path for Bluetooth mics in communication apps such as Yapfast. A microphone level test in the same page records from the routed input and reports the measured level, so users can verify Bluetooth audio is actually flowing. Bluetooth A2DP outputs are selectable the same way.

## Hardware and software scope

### Supported within native Termux and Android permissions

The app can enable all tested native Termux, XFCE, X11, rendering, audio, keyring, package, shell, app, clipboard, storage, session, and hardware-acceleration features that work without root. Hardware acceleration should be enabled whenever the device provides a usable backend. Optional containers, Wine, VNC, camera, microphone, Bluetooth, USB, external display, app store, cloud tools, and other components can be included after validation.

### Not promised

NativeDesk does not turn Android into full Linux and cannot provide:

- Root access
- Kernel modules or kernel patches
- Real systemd
- Full Android replacement
- A Linux kernel inside the app
- Unrestricted Android hardware access
- Protected Android storage
- SELinux bypass
- Android permission bypass
- Device-owner or launcher privileges
- KVM or hardware virtualization unless exposed
- Docker containers using kernel namespaces in stock Android
- Universal GPU acceleration
- Universal driver injection
- Better capability than Android or the GPU exposes
- Arbitrary Windows, macOS, iOS, Android, or architecture compatibility
- Fully offline installation without bundled packages
- Every upstream app working perfectly

Proot or chroot can provide another userspace but cannot restore kernel features. Wine can run selected compatible programs but cannot emulate unavailable hardware, kernels, APIs, or architectures perfectly. Hardware acceleration remains device- and driver-dependent.

---

## Realistic product promise

> **NativeDesk gives Android users a single, reproducible, fullscreen XFCE desktop built on native Termux, with curated apps, shells, themes, audio, keyring, session restoration, and automatic best-supported hardware acceleration. Installation and configuration are automated, user data is preserved, and software fallback remains available when the device cannot provide a hardware renderer. Startup on next app launch is guaranteed by NativeDesk; startup on device boot is best-effort unless Android or the user grants additional launcher, boot, or device-owner permission.**

---

## First MVP

### Recommended starting point — One APK keeping `com.termux`

- Create a customized Termux fork; rename app label/icon to NativeDesk if desired.
- Keep Android `applicationId=com.termux`; do not change `$PREFIX`, `com.termux`, `com.termux.x11`, `com.termux.api`, `/data/data/com.termux`, bootstrap contents, repository, package ids, generated paths, renderer targets, permissions, caches, or packaging prefix.
- Merge Termux:X11 into the app; replace external `com.termux.x11` launch intents with embedded X11 components.
- Add Termux:API functionality locally if needed.
- Reuse official Termux bootstrap, packages, repository, rendering packages, X11 components, package metadata, and rendering drivers.
- Run NativeDesk provisioning from inside the app.
- Fork or invoke sabamdarif without renaming Termux; replace interactive questions with a validated XFCE profile; patch only generated intents, environment, renderer selection, `PATH`, `DISPLAY`, keyring, audio, clipboard, shared-storage, app launchers, session restoration, and destination app id where required.
- Provision XFCE + Pebble + Kitty + Zsh/Pure + Kitty fonts + curated apps.
- Automatic renderer detection with safe software fallback.
- Support fullscreen embedded X11 + XFCE; start `:0`.
- Verify clean install, retry/resume, rendering, shaders, keyboard, mouse, touch, clipboard, scaling, audio, keyring, shared storage, app restoration, lifecycle, upgrades, backup, recovery, and removal.
- Verify keyring, audio, rendering, session restoration, generated launchers, and X11 intents still target `com.termux` or embedded components correctly.
- Accept inability to coexist with stock Termux.
- Cannot install alongside stock Termux; user removes stock Termux first or chooses companion mode.

### Optional alternative — Companion app

- Create NativeDesk with its own custom Android package id; leave `com.termux` as `$PREFIX`.
- Require or guide installation of official separate Termux, Termux:X11, and optional Termux:API.
- Reuse official packages and rendering components.
- Have NativeDesk launch and provision Termux + X11 + XFCE + rendering + apps without renaming `com.termux`.
- Display in separate Termux:X11 rather than embedded X11.
- Keep NativeDesk packaging costs limited to launcher, provisioning, renderer selection, and app integration.
- Accept separate required apps.

### Full custom-package standalone track

#### Phase one — custom standalone app

- Create a clean app named NativeDesk.
- Use a custom Android package name.
- Build custom app-private bootstrap.
- Rebuild one native Termux package for custom prefix.
- Rebuild repository metadata.
- Confirm no `com.termux`, `com.termux.x11`, or `/data/data/com.termux` references remain.
- Verify shell, terminal, keyboard, clipboard, storage, and process lifecycle.

#### Phase two — embedded X11 + XFCE

- Merge Termux:X11.
- Replace external X11 intents.
- Start `:0`.
- Start XFCE.
- Fullscreen display.
- Input, scaling, session restore.
- Renderer-independent baseline.

#### Phase three — reproducible provisioning

- Fork sabamdarif.
- Replace interactive questions with validated profiles.
- Patch custom package name and `$PREFIX`.
- Supply custom `setup-files`.
- Provision XFCE + Pebble + Kitty + Zsh/Pure + Kitty fonts.
- Resume checkpoints.
- Preserve user data.
- Clean-install test.

#### Phase four — rendering

- Implement renderer auto-detection.
- Add native GPU, VirGL ANGLE Vulkan, VirGL ANGLE GL, Zink, GPU-specific, and software profiles.
- Add per-app renderer isolation.
- Add PowerVR tested profile.
- Add Adreno and Mali profiles.
- Add rendering diagnostics.
- Verify Kitty shaders, Zed `is_software_emulated=false`, XFCE acceleration, media acceleration, and compute where supported.
- Never force unsupported Mesa capability overrides.

#### Phase five — complete profile

- Add Kitty, Zed, CodeOSS, Zen Browser, browser, media, image, documents, Git, SSH, LSP, build tools, app store, keyring, audio, shared storage, notifications, and session restore.
- Add optional Wine, proot, VNC, camera, Bluetooth, and other modules.
- Validate permissions.
- Validate upgrade, backup, recovery, and uninstall.
- Build signed per-architecture releases.

---

## Success criteria

A release should prove on clean devices:

- Single APK installation for the selected One APK track
- Companion-app track has explicitly required separate Termux and X11 apps
- No separate Termux or X11 app for full standalone tracks
- No root
- No mandatory proot
- Custom package name and prefix work when selected
- Official bootstrap and package reuse work in Companion and `com.termux` tracks
- Minimal bootstrap works
- First-run wizard works
- Provisioning resumes after failure
- Provisioning can retry without data loss
- XFCE opens fullscreen
- Selected apps open
- Shell and terminal work
- Fonts and icons render
- Keyboard, mouse, touch, clipboard, scaling, and shared storage work
- Audio and keyring work where permission exists
- Rendering profile matches device
- Hardware acceleration is used when available
- Software fallback works
- No forced unsupported renderer settings
- Kitty shader test passes or explicitly selects tested fallback
- Zed rendering test confirms hardware or reports tested fallback
- CodeOSS and browser rendering work
- Session restores
- Next app launch starts display
- Boot restoration behaves according to actual Android permission
- User files survive upgrade and reprovisioning
- Secrets are not exposed
- Diagnostics are readable
- Upgrades and rollback work
- Uninstall offers preservation or removal of user data
- All shipped components have license and source compliance
- Results are recorded per GPU, Android version, architecture, and rendering backend

---

## Licensing and source compliance

Before shipping, verify source and redistribution obligations for Termux, Termux:X11, sabamdarif termux-desktop, Pelya components, XFCE, Mesa, VirGL, ANGLE, PulseAudio, GNOME Keyring, Zed, Kitty, CodeOSS, browser components, fonts, icons, themes, shells, language servers, optional Wine components, optional proot components, generated package patches, and every added app.

Relevant upstream starting points include:

- `termux/termux-app`, GPLv3 only with documented exceptions
- `termux/termux-x11`, GPLv3
- `sabamdarif/termux-desktop`, GPLv3
- `pelya/debian-noroot`, review repository notices and all native submodule notices
- `termux/termux-packages`, Apache-licensed build infrastructure plus per-package licenses
- Per-app upstream licenses
- Fonts, emoji, CJK, symbols, wallpapers, icons, sounds, and themes

Patched components need corresponding source, license notices, build instructions, and preservation of recipient rights as required. Shipping binary packages does not eliminate source obligations. Signing keys and user secrets must never enter source control.

---

## Final concept

NativeDesk’s **selected target** is a **reproducible standalone Android shell**, not a copied Termux folder. It uses native Termux, embedded X11, XFCE, curated reproducible provisioning, Android `applicationId=com.termux`, unchanged `$PREFIX`, per-device best-supported hardware acceleration, safe software fallback, persistent user data, and transparent Android limitations. **Recommended MVP:** customized Termux + merged X11 keeping `com.termux`; rename app-facing branding only; reuse official packages + repository + bootstrap; provision XFCE + curated apps + rendering + keyring + audio + session restore. Custom package name + full rebuilds remain an optional future track, not an active requirement. The concept preserves sabamdarif’s flexibility, borrows Pelya’s single-app packaging lessons, incorporates tested rendering findings, explicitly weighs permanent packaging cost against reduced app count, and makes full acceleration conditional on actual device capability. Full Linux kernel capability, root, universal drivers, guaranteed boot fullscreen, conflict-free coexistence with stock Termux, and perfect compatibility are explicitly outside the promise.
