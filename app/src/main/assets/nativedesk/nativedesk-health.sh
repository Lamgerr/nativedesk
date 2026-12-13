#!/data/data/com.termux/files/usr/bin/bash
# One JSON object of per-check results.
# Exit codes: 0 healthy, 1 degraded, 2 down.
set -u

HOME="${HOME:-/data/data/com.termux/files/home}"
PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
STATE_DIR="$HOME/.nativedesk"
STATE_FILE="$STATE_DIR/state.json"
DISPLAY_NUM=0
export DISPLAY=":$DISPLAY_NUM"
export PATH="$PREFIX/bin:/system/bin:/system/xbin:${PATH:-}"
export XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-$HOME/.cache/nativedesk-runtime}"
export XAUTHORITY="${XAUTHORITY:-$HOME/.Xauthority}"

overall=0
checks=""

json_escape() {
    printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' '
}

record() {
    local name="$1" status="$2" detail="$3"
    if [ -n "$checks" ]; then
        checks="$checks,"
    fi
    checks="$checks\"$name\":{\"status\":\"$status\",\"detail\":\"$(json_escape "$detail")\"}"
    case "$status" in
        fail) overall=2 ;;
        warn)
            if [ "$overall" -lt 1 ]; then
                overall=1
            fi
            ;;
    esac
}

have() { command -v "$1" >/dev/null 2>&1; }

check_prefix() {
    local missing=""
    for binary in bash apt dpkg termux-x11; do
        have "$binary" || missing="$missing $binary"
    done
    if [ -n "$missing" ]; then
        record prefix fail "missing:$missing"
        return
    fi
    local free_kb
    free_kb=$(df -Pk "$HOME" 2>/dev/null | awk 'NR==2 {print $4}')
    if [ -z "$free_kb" ] || [ "$free_kb" -lt 512000 ]; then
        record prefix warn "less than 500 MB free"
        return
    fi
    if [ ! -f "$STATE_FILE" ] || ! grep -q '"status"[[:space:]]*:[[:space:]]*"complete"' "$STATE_FILE"; then
        record prefix fail "setup is not complete"
        return
    fi
    record prefix pass "binaries, storage and setup state are healthy"
}

check_packages() {
    local audit
    if ! audit=$(dpkg --audit 2>&1); then
        record packages fail "$audit"
        return
    fi
    if [ -n "$audit" ]; then
        record packages fail "$audit"
        return
    fi
    record packages pass "dpkg --audit is clean"
}

check_display() {
    local socket="$PREFIX/tmp/.X11-unix/X$DISPLAY_NUM"
    local pidfile="$PREFIX/tmp/nativedesk-x11.pid"
    if [ ! -S "$socket" ]; then
        record display fail "X0 socket is missing"
        return
    fi
    if have xdpyinfo; then
        xdpyinfo -display ":$DISPLAY_NUM" >/dev/null 2>&1 || {
            record display fail "X server does not answer"
            return
        }
    elif have xset; then
        xset -display ":$DISPLAY_NUM" q >/dev/null 2>&1 || {
            record display fail "X server does not answer"
            return
        }
    else
        record display warn "xdpyinfo and xset are unavailable"
        return
    fi
    if [ ! -f "$pidfile" ]; then
        record display fail "X server pidfile is missing"
        return
    fi
    local pid
    pid=$(tr -dc '0-9' < "$pidfile")
    if [ -z "$pid" ] || ! kill -0 "$pid" 2>/dev/null; then
        record display fail "X server pid is not alive"
        return
    fi
    local name
    name=$(ps -p "$pid" -o comm= 2>/dev/null)
    case "$name" in
        *termux-x11*|*Xwayland*|*Xlorie*|*Loader*) ;;
        *)
            record display fail "pid does not match the X server"
            return
            ;;
    esac
    record display pass "X server answers on :$DISPLAY_NUM"
}

check_session() {
    local missing=""
    pgrep -f '[d]bus-daemon' >/dev/null 2>&1 || missing="$missing dbus"
    pgrep -f '[x]fwm4|[o]penbox|[m]etacity|[k]win|[m]utter|[i]3|[b]spwm|[a]wesome|[f]luxbox|[i]cewm|[m]arco|[c]innamon' >/dev/null 2>&1 || missing="$missing window-manager"
    pgrep -f '[x]fce4-panel|[p]olybar|[m]ate-panel|[l]xpanel|[t]int2|[p]lasma' >/dev/null 2>&1 || missing="$missing panel"
    pgrep -f '[t]hunar|[n]emo|[c]aja|[n]autilus|[p]cmanfm' >/dev/null 2>&1 || missing="$missing file-manager"
    if [ -n "$missing" ]; then
        record session fail "missing:$missing"
        return
    fi
    record session pass "desktop session is running"
}

check_audio_keyring() {
    local missing=""
    for binary in pulseaudio pactl dbus-daemon gnome-keyring-daemon; do
        have "$binary" || missing="$missing $binary"
    done
    if [ -n "$missing" ]; then
        record audio_keyring fail "missing:$missing"
        return
    fi
    if ! pactl info >/dev/null 2>&1; then
        record audio_keyring fail "PulseAudio does not answer"
        return
    fi
    if ! pgrep -f '[g]nome-keyring-daemon' >/dev/null 2>&1; then
        record audio_keyring fail "keyring daemon is not running"
        return
    fi
    record audio_keyring pass "audio and keyring are running"
}

check_rendering() {
    if ! have glxinfo; then
        record rendering pass "glxinfo is unavailable; render test skipped"
        return
    fi
    local output
    if have timeout; then
        output=$(timeout 5 glxinfo -B 2>&1) || {
            record rendering warn "render test failed; use software rendering"
            return
        }
    else
        output=$(glxinfo -B 2>&1) || {
            record rendering warn "render test failed; use software rendering"
            return
        }
    fi
    case "$(printf '%s' "$output" | tr '[:upper:]' '[:lower:]')" in
        *llvmpipe*|*softpipe*|*software*) record rendering pass "software rendering" ;;
        *) record rendering pass "GPU rendering" ;;
    esac
}

check_surface() {
    if [ "${NATIVEDESK_REQUIRE_SURFACE:-0}" != "1" ]; then
        record surface pass "display is not visible"
        return
    fi
    local surface="$STATE_DIR/surface.json"
    if [ ! -f "$surface" ] || ! grep -q '"attached"[[:space:]]*:[[:space:]]*true' "$surface"; then
        record surface fail "no display surface is attached"
        return
    fi
    local frame frame_seconds now
    frame=$(sed -n 's/.*"frameAt"[[:space:]]*:[[:space:]]*\([0-9]*\).*/\1/p' "$surface" | head -n 1)
    frame_seconds=$(( ${frame:-0} / 1000 ))
    now=$(date +%s)
    if [ "$frame_seconds" -eq 0 ] || [ $((now - frame_seconds)) -gt 15 ]; then
        record surface fail "no frame received recently"
        return
    fi
    record surface pass "a frame was received recently"
}

check_prefix
check_packages
check_display
check_session
check_audio_keyring
check_rendering
check_surface

case "$overall" in
    0) status="healthy" ;;
    1) status="degraded" ;;
    *) status="down" ;;
esac

printf '{"status":"%s","checks":{%s}}\n' "$status" "$checks"
exit "$overall"
