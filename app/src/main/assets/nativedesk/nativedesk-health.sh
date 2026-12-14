#!/data/data/com.termux/files/usr/bin/bash
# Prints one JSON object of desktop checks and exits 0 healthy, 1 degraded, 2 down.
set -u

export HOME="${HOME:-/data/data/com.termux/files/home}"
export PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
export TMPDIR="${TMPDIR:-$PREFIX/tmp}"
export PATH="$PREFIX/bin:$PATH"
# shellcheck source=/dev/null
[ -f "$HOME/.nativedesk/app.env" ] && . "$HOME/.nativedesk/app.env"

STATE="$HOME/.nativedesk"
SOCKET="$TMPDIR/.X11-unix/X0"
X_PID="$TMPDIR/nativedesk-x11.pid"
SESSION_PID="$TMPDIR/nativedesk-session.pid"
DOWN=2
DEGRADED=1
STATUS=$DOWN
FAILING=""
CHECKS=""
FIRST=1

json_escape() { printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr -d '\r\n' | tr '\t' ' '; }
add() {
    local name="$1" ok="$2" detail="$3" hard="$4"
    [ "$FIRST" -eq 1 ] && FIRST=0 || CHECKS="$CHECKS,"
    CHECKS="$CHECKS{\"name\":\"$(json_escape "$name")\",\"ok\":$ok,\"hard\":$hard,\"detail\":\"$(json_escape "$detail")\"}"
    if [ "$ok" = false ]; then
        [ -z "$FAILING" ] && FAILING="$name"
        if [ "$hard" = true ]; then STATUS=$DOWN; else [ "$STATUS" -ne "$DOWN" ] && STATUS=$DEGRADED; fi
    fi
}
finish() {
    local label="healthy" code=0
    if [ "$STATUS" -eq 2 ]; then label="down"; code=2; elif [ "$STATUS" -eq 1 ]; then label="degraded"; code=1; fi
    printf '{"status":"%s","exitCode":%d,"failingCheck":"%s","timestamp":%s,"checks":[%s]}\n' \
        "$label" "$code" "$(json_escape "$FAILING")" "$(date +%s)" "$CHECKS"
    exit "$code"
}

missing=""
for binary in bash apt dpkg nd-x11 nd-session; do
    command -v "$binary" >/dev/null 2>&1 || missing="$missing $binary"
done
if [ -n "$missing" ]; then
    add prefix false "Missing:$missing" true
    finish
fi
add prefix true "Required binaries are present." true

free_kb=$(df -Pk "$HOME" 2>/dev/null | awk 'NR==2 {print $4}')
free_kb=${free_kb:-0}
if [ "$free_kb" -lt 512000 ]; then
    add storage false "Less than 500 MB free." true
    finish
fi
add storage true "At least 500 MB free." true

if [ ! -f "$STATE/state.json" ] || ! grep -q '"status"[[:space:]]*:[[:space:]]*"complete"' "$STATE/state.json"; then
    add setup false "Setup is not complete." true
    finish
fi
add setup true "Setup is complete." true

audit=$(timeout 5 dpkg --audit 2>&1)
if [ -n "$audit" ]; then
    add packages false "$audit" false
else
    add packages true "dpkg --audit is clean." false
fi

if [ ! -S "$SOCKET" ]; then
    add display false "The X socket is missing." true
    finish
fi
if ! timeout 4 xdpyinfo >/dev/null 2>&1 && ! timeout 4 xset q >/dev/null 2>&1; then
    add display false "The X server does not answer." true
    finish
fi
x_pid=$(cat "$X_PID" 2>/dev/null || true)
if [ -z "$x_pid" ] || [ ! -r "/proc/$x_pid/comm" ]; then
    add display false "The X pid file is missing or stale." true
    finish
fi
if ! grep -Eq 'app_process|Xwayland|nd-x11' "/proc/$x_pid/comm" 2>/dev/null; then
    add display false "The X pid belongs to another process." true
    finish
fi
add display true "The X server answers on :0." true

session_pid=$(cat "$SESSION_PID" 2>/dev/null || true)
if [ -z "$session_pid" ] || ! kill -0 "$session_pid" 2>/dev/null; then
    add session false "The session process is not alive." true
    finish
fi
add session true "The session process is alive." true
for process in '[d]bus-daemon' '[x]fwm4|[o]penbox'; do
    if ! pgrep -f "$process" >/dev/null 2>&1; then
        add session false "A required session component is not running: $process" true
        finish
    fi
done
for process in '[x]fce4-panel|[p]olybar' '[t]hunar|[n]emo|[c]aja'; do
    if pgrep -f "$process" >/dev/null 2>&1; then
        add panel true "Optional session component is running: $process" false
    else
        add panel false "Optional session component is not running yet: $process" false
    fi
done

if timeout 4 pactl info >/dev/null 2>&1; then
    add audio true "Audio responds." false
else
    add audio false "Audio does not respond." false
fi
if pgrep -f '[g]nome-keyring-daemon' >/dev/null 2>&1; then
    add keyring true "Keyring is running." false
else
    add keyring false "Keyring is not running." false
fi
if timeout 5 xset q >/dev/null 2>&1; then
    add rendering true "Rendering path responds." false
else
    add rendering false "Rendering did not answer; software fallback is available." false
fi

finish
