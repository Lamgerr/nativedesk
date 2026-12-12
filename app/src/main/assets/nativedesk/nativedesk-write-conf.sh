#!/data/data/com.termux/files/usr/bin/bash
# Usage: nativedesk-write-conf.sh OUT.conf KEY=VALUE ...
set -euo pipefail

out="${1:?Usage: nativedesk-write-conf.sh OUT.conf KEY=VALUE ...}"
shift
tmp="${out}.tmp"
trap 'rm -f "$tmp"' EXIT

{
    printf '%s\n' '# NativeDesk generated configuration'
    for pair in "$@"; do
        key="${pair%%=*}"
        value="${pair#*=}"
        [[ "$pair" == *=* && "$key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] || {
            printf 'Invalid config entry: %s\n' "$pair" >&2
            exit 1
        }

        value="${value//\\/\\\\}"
        value="${value//\"/\\\"}"
        value="${value//\`/\\\`}"
        value="${value//\$/\\\$}"
        if [[ "$key" == themes_folder || "$key" == icons_folder ]]; then
            value="${value//\\\$HOME/\$HOME}"
            value="${value//\\\$PREFIX/\$PREFIX}"
        fi
        printf '%s="%s"\n' "$key" "$value"
    done
} >"$tmp"

bash -n "$tmp" || { printf '%s\n' 'Invalid generated config syntax.' >&2; exit 1; }
for key in enable_hw_acc enable_mic enable_vsouchi de_on_startup distro_add_answer fm_tools \
           terminal_utility_setup_answer ext_wall_answer; do
    value=$(bash -c 'source "$1" 2>/dev/null; printf %s "${!2}"' _ "$tmp" "$key")
    [[ -z "$value" || "$value" == y || "$value" == n ]] || {
        printf '%s must be y or n, got %s\n' "$key" "$value" >&2
        exit 1
    }
done

mv "$tmp" "$out"
trap - EXIT
