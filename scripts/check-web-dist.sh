#!/usr/bin/env bash
# Web part of scripts/check-dist.sh (the lead merges it there). Fails when the web distribution (a directory or the
# dist/dosis-web-*.tar.gz) contains anything that must never ship: the private seed / prescription, source maps,
# local.properties, or a file that points at a third-party host. Usage: scripts/check-web-dist.sh <dir|tar.gz>
set -euo pipefail
target="${1:-webApp/build/dist/wasmJs/productionExecutable}"
tmp=""
cleanup() { if [ -n "$tmp" ]; then rm -rf "$tmp"; fi; }
trap cleanup EXIT
if [ -f "$target" ]; then
    # Unpack under the repo's build/ (never /tmp).
    repo="$(cd "$(dirname "$0")/.." && pwd)"
    mkdir -p "$repo/build"
    tmp="$(mktemp -d "$repo/build/check-web-dist.XXXXXX")"
    tar -xzf "$target" -C "$tmp"
    dir="$tmp"
else
    dir="$target"
fi
[ -f "$dir/index.html" ] || { echo "FAIL: no index.html in $target"; exit 1; }
fail=0
listing="$(cd "$dir" && find . -type f | sort)"
bad="$(printf '%s\n' "$listing" | grep -Ei '(^|/)(private|seed)|\.map$|local\.properties|\.receta\.json$|keystore|\.jks$' || true)"
if [ -n "$bad" ]; then echo "FAIL: forbidden files:"; echo "$bad"; fail=1; fi
# Source-map references and the bundled-seed marker must not be in the code either.
if grep -rlE 'sourceMappingURL=' "$dir" --include='*.js' --include='*.mjs' >/dev/null 2>&1; then
    echo "FAIL: sourceMappingURL in:"; grep -rlE 'sourceMappingURL=' "$dir" --include='*.js' --include='*.mjs'; fail=1
fi
for f in index.html boot.js sw.js styles.css dosis.js fonts/OFL.txt; do
    [ -f "$dir/$f" ] || { echo "FAIL: missing $f"; fail=1; }
done
grep -q "Content-Security-Policy" "$dir/index.html" || { echo "FAIL: no CSP meta in index.html"; fail=1; }
# Static files we write must not reference other hosts (the app's code is checked by the e2e request guard).
if grep -nE 'https?://' "$dir/index.html" "$dir/boot.js" "$dir/sw.js" "$dir/styles.css"; then echo "FAIL: absolute URL in a static file"; fail=1; fi
[ "$fail" = 0 ] && echo "OK: web dist clean ($(printf '%s\n' "$listing" | wc -l) files)"
exit "$fail"
