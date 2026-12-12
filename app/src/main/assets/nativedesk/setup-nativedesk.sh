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

log "Running non-interactive NativeDesk XFCE profile"
bash "$UPSTREAM/setup-termux-desktop" --local-config "$PROFILE"

log "Starting X11 + XFCE if Termux:X11 is available"
if command -v tx11start >/dev/null 2>&1; then
    tx11start
else
    printf '[NativeDesk] tx11start not installed; provisioning completed, X11 session not started.\n' >&2
fi

touch "$HOME/.nativedesk-provisioned"
log "Provisioning complete"
