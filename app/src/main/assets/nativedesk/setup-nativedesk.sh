#!/data/data/com.termux/files/usr/bin/bash

# NativeDesk first-run provisioning. Keeps applicationId com.termux and $PREFIX unchanged.
set -euo pipefail

export HOME="${HOME:-/data/data/com.termux/files/home}"
export PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
export TMPDIR="${TMPDIR:-$PREFIX/tmp}"
export PATH="$PREFIX/bin:$PATH"
export DISPLAY="${DISPLAY:-:0}"
export NATIVEDESK_ASSET_DIR="$HOME/.nativedesk"
export LITE=1
export NON_INTERACTIVE=1

mkdir -p "$NATIVEDESK_ASSET_DIR" "$TMPDIR"

log() {
    printf '\n[NativeDesk] %s\n' "$*"
}

require_command() {
    command -v "$1" >/dev/null 2>&1 || {
        printf '[NativeDesk] Required command not found: %s\n' "$1" >&2
        exit 1
    }
}

log "Checking native Termux runtime"
require_command pkg
require_command bash

log "Installing required provisioning infrastructure"
pkg update
pkg install -y \
    wget git jq curl tar xz-utils gzip libpopt \
    termux-am termux-api x11-repo tur-repo file

# Re-run repository configuration after x11-repo and tur-repo are installed.
pkg update

UPSTREAM="$TMPDIR/sabamdarif-termux-desktop"
if [ -d "$UPSTREAM/.git" ]; then
    log "Updating provisioning source"
    git -C "$UPSTREAM" pull --ff-only
elif [ -e "$UPSTREAM" ]; then
    printf '[NativeDesk] Upstream temporary path exists but is not a Git checkout: %s\n' "$UPSTREAM" >&2
    exit 1
else
    log "Cloning sabamdarif termux-desktop"
    git clone --depth 1 https://github.com/sabamdarif/termux-desktop.git "$UPSTREAM"
fi

PROFILE="$NATIVEDESK_ASSET_DIR/nativedesk-minimal.conf"
if [ ! -s "$PROFILE" ]; then
    printf '[NativeDesk] Missing provisioning profile: %s\n' "$PROFILE" >&2
    exit 1
fi

log "Installing Kitty + Zsh + Pure as primary terminal"
pkg install -y kitty zsh

KITTY_DIR="$HOME/.config/kitty"
KITTY_TEMPLATE="$NATIVEDESK_ASSET_DIR/kitty.conf"
mkdir -p "$KITTY_DIR"

if [ ! -s "$KITTY_TEMPLATE" ]; then
    printf '[NativeDesk] Missing Kitty profile: %s\n' "$KITTY_TEMPLATE" >&2
    exit 1
fi

cp "$KITTY_TEMPLATE" "$KITTY_DIR/nativedesk-kitty.conf"

if [ -f "$KITTY_DIR/kitty.conf" ]; then
    cp "$KITTY_DIR/kitty.conf" "$KITTY_DIR/kitty.conf.nativedesk.bak" 2>/dev/null || true
    if ! grep -q '^include nativedesk-kitty.conf$' "$KITTY_DIR/kitty.conf"; then
        printf '\ninclude nativedesk-kitty.conf\n' >> "$KITTY_DIR/kitty.conf"
    fi
else
    printf 'include nativedesk-kitty.conf\n' > "$KITTY_DIR/kitty.conf"
fi

log "Running non-interactive NativeDesk XFCE profile"
bash "$UPSTREAM/setup-termux-desktop" --local-config "$PROFILE"

# Make Kitty the primary XFCE terminal without removing other terminals.
XFCE_CONFIG="$HOME/.config/xfce4"
HELPERS="$XFCE_CONFIG/helpers.rc"
mkdir -p "$XFCE_CONFIG"
if [ -f "$HELPERS" ]; then
    cp "$HELPERS" "$HELPERS.nativedesk.bak" 2>/dev/null || true
    if grep -q '^TerminalEmulator=' "$HELPERS"; then
        sed -i 's/^TerminalEmulator=.*/TerminalEmulator=kitty/' "$HELPERS"
    else
        printf '\nTerminalEmulator=kitty\n' >> "$HELPERS"
    fi
else
    printf 'TerminalEmulator=kitty\n' > "$HELPERS"
fi

# Kitty translucency requires XFCE window-manager compositing.
if command -v xfconf-query >/dev/null 2>&1; then
    sleep 2
    xfconf-query -c xfwm4 -p /general/use_compositing -n -t bool -s true 2>/dev/null || \
        xfconf-query -c xfwm4 -p /general/use_compositing -s true 2>/dev/null || true
fi

# Require Pure + zinit, not merely any Zsh.
if command -v zsh >/dev/null 2>&1; then
    chsh -s "$(command -v zsh)" 2>/dev/null || chsh -s zsh 2>/dev/null || true
fi

log "Starting X11 + XFCE if Termux:X11 is available"
if command -v tx11start >/dev/null 2>&1; then
    tx11start
else
    printf '[NativeDesk] tx11start not installed; provisioning completed, X11 session not started.\n' >&2
fi

touch "$HOME/.nativedesk-provisioned"
log "Provisioning complete"
