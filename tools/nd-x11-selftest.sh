#!/data/data/com.termux/files/usr/bin/bash
# Runs nd-x11, waits for X0, connects with xdpyinfo/xset, and stops the server.
set -u

export HOME="${HOME:-/data/data/com.termux/files/home}"
export PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
export TMPDIR="${TMPDIR:-$PREFIX/tmp}"
export PATH="$PREFIX/bin:/system/bin:$PATH"
[ -f "$HOME/.nativedesk/app.env" ] && . "$HOME/.nativedesk/app.env"

DISPLAY_NAME="${1:-:0}"
SOCKET="$TMPDIR/.X11-unix/X${DISPLAY_NAME#:}"
LOG="${ND_X11_LOG:-$HOME/.nativedesk/logs/x11.log}"
ND_X11="$PREFIX/bin/nd-x11"
pid=""

cleanup() {
    if [ -n "$pid" ]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
    fi
    pkill -f '[C]mdEntryPoint.*'"$DISPLAY_NAME" 2>/dev/null || true
    rm -f "$SOCKET" "$TMPDIR/.X${DISPLAY_NAME#:}-lock" 2>/dev/null || true
}

finish() {
    status=$1
    cleanup
    if [ "$status" -eq 0 ]; then
        echo "PASS: $DISPLAY_NAME accepted a connection"
    else
        echo "FAIL: $DISPLAY_NAME did not become usable"
    fi
    echo "--- last 30 lines of $LOG ---"
    tail -n 30 "$LOG" 2>/dev/null || echo "(no log)"
    exit "$status"
}

if [ ! -x "$ND_X11" ]; then
    echo "FAIL: $ND_X11 is missing or not executable"
    exit 2
fi

mkdir -p "$(dirname "$LOG")" "$TMPDIR/.X11-unix"
rm -f "$SOCKET" "$TMPDIR/.X${DISPLAY_NAME#:}-lock" 2>/dev/null || true
"$ND_X11" "$DISPLAY_NAME" &
pid=$!

for _ in $(seq 1 100); do
    [ -S "$SOCKET" ] && break
    kill -0 "$pid" 2>/dev/null || finish 1
    sleep 0.1
done
[ -S "$SOCKET" ] || finish 1

if command -v xdpyinfo >/dev/null 2>&1; then
    timeout 5 xdpyinfo -display "$DISPLAY_NAME" >/dev/null 2>&1 || finish 1
elif command -v xset >/dev/null 2>&1; then
    timeout 5 xset -display "$DISPLAY_NAME" q >/dev/null 2>&1 || finish 1
else
    echo "FAIL: neither xdpyinfo nor xset is installed"
    finish 1
fi

finish 0
