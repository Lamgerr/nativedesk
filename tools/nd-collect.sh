#!/data/data/com.termux/files/usr/bin/bash
# Collects the paths and logs needed to diagnose the NativeDesk X server.
set -u

export HOME="${HOME:-/data/data/com.termux/files/home}"
export PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
export TMPDIR="${TMPDIR:-$PREFIX/tmp}"
export PATH="$PREFIX/bin:/system/bin:$PATH"
[ -f "$HOME/.nativedesk/app.env" ] && . "$HOME/.nativedesk/app.env"

APK="${NATIVEDESK_APK_PATH:-}"
if [ -z "$APK" ] && command -v pm >/dev/null 2>&1; then
    APK=$(pm path com.termux 2>/dev/null | sed -n 's/^package://p' | head -n 1)
fi
NATIVE_DIR="${NATIVEDESK_NATIVE_LIB_DIR:-}"

echo "=== NativeDesk collect ==="
date
echo "HOME=$HOME"
echo "PREFIX=$PREFIX"
echo "TMPDIR=$TMPDIR"
echo "APK=$APK"
echo "NATIVE_DIR=$NATIVE_DIR"
echo "ABI=$(getprop ro.product.cpu.abi 2>/dev/null || uname -m)"
echo "=== pm path com.termux ==="
pm path com.termux 2>&1 || echo "(pm path unavailable)"
echo "=== APK libXlorie.so entries ==="
if [ -n "$APK" ] && [ -r "$APK" ] && command -v unzip >/dev/null 2>&1; then
    unzip -v "$APK" 2>&1 | grep -E 'libXlorie\.so|libtermux\.so' || echo "(no libXlorie.so in APK)"
else
    echo "(APK not readable or unzip unavailable)"
fi
echo "=== Extracted native libraries ==="
if [ -n "$NATIVE_DIR" ]; then
    ls -l "$NATIVE_DIR"/libXlorie.so "$NATIVE_DIR"/libtermux.so 2>&1 || true
else
    echo "(NATIVEDESK_NATIVE_LIB_DIR is not set)"
fi
echo "=== Storage ==="
df -h "$HOME" 2>&1 || true
echo "=== ~/.nativedesk/logs/*.log ==="
for log in "$HOME"/.nativedesk/logs/*.log; do
    [ -f "$log" ] || continue
    echo "--- $log (last 40) ---"
    tail -n 40 "$log"
done
echo "=== logcat (CmdEntryPoint, UnsatisfiedLink, FATAL, Xlorie) ==="
if command -v logcat >/dev/null 2>&1; then
    logcat -d 2>&1 | grep -E 'CmdEntryPoint|UnsatisfiedLink|FATAL|Xlorie' | tail -n 200 || true
else
    echo "(logcat is not available)"
fi
