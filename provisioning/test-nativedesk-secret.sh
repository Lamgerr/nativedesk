#!/usr/bin/env bash
# Headless contract test for the standalone nativedesk-secret CLI.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/.nativedesk/bridge"

HOME="$tmp" python3 - "$tmp" <<'PY' &
import json, sys, time
from pathlib import Path
bridge = Path(sys.argv[1]) / ".nativedesk" / "bridge"
for _ in range(120):
    try:
        request = json.loads((bridge / "request.json").read_text())
        (bridge / "response.json").write_text(json.dumps({
            "id": request["id"],
            "ok": True,
            "entries": [{"service": "demo", "account": "tester"}],
        }))
        break
    except Exception:
        time.sleep(0.05)
PY
responder=$!
out=$(HOME="$tmp" python3 "$here/nativedesk-secret" list)
wait "$responder"
[ "$out" = $'demo\ttester' ] || { echo "unexpected output: $out" >&2; exit 1; }
HOME="$tmp" python3 "$here/nativedesk-secret" --help >/dev/null
echo "nativedesk-secret list: ok"
