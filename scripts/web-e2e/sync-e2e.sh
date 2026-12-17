#!/usr/bin/env bash
# Same-origin sync check (gate G3): podman runs the Dosis server (image localhost/dosis-server:dev, untouched) and
# Caddy serving the web build + proxying /api/* and /health on https://localhost:18143; two browser profiles sync
# through it (tests/sync.spec.mjs). Synthetic data and throw-away tokens only; everything is removed on exit.
#   ./gradlew -PnoSeed=true :webApp:wasmJsBrowserDistribution && scripts/web-e2e/sync-e2e.sh
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"
IMAGE="${IMAGE:-localhost/dosis-server:dev}"
dist="$repo/webApp/build/dist/wasmJs/productionExecutable"
[ -f "$dist/index.html" ] || { echo "no web build"; exit 2; }
p="dosis-websync-$$"
work="$repo/build/web-e2e/sync-$$"
mkdir -p "$work"
cleanup() {
    podman rm -f "$p-caddy" "$p-server" >/dev/null 2>&1 || true
    podman network rm "$p" >/dev/null 2>&1 || true
    rm -rf "$work"
}
trap cleanup EXIT
hash() { printf '%s' "$1" | sha256sum | cut -d' ' -f1; }
gen() { podman run --rm --log-driver=none "$IMAGE" gen-token "$1" 2>/dev/null; }
A="$(gen webuser)"; B="$(gen webuser)"
printf 'webuser:sha256:%s\nwebuser:sha256:%s\n' "$(hash "$A")" "$(hash "$B")" > "$work/tokens.txt"
chmod 0644 "$work/tokens.txt"
podman network create "$p" >/dev/null
podman run -d --name "$p-server" --network "$p" -v "$work/tokens.txt:/etc/dosis/tokens.txt:ro,Z" \
    -e DOSIS_TOKENS_FILE=/etc/dosis/tokens.txt -e DOSIS_TRUST_PROXY=true "$IMAGE" >/dev/null
podman run -d --name "$p-caddy" --network "$p" -p 127.0.0.1:18143:18143 -e DOSIS_UPSTREAM="$p-server:8080" \
    -v "$here/Caddyfile.test:/etc/caddy/Caddyfile:ro,Z" -v "$dist:/srv/dosis:ro,Z" docker.io/library/caddy:2 >/dev/null
for i in $(seq 1 60); do
    curl -ksf -o /dev/null https://localhost:18143/health && break
    sleep 1
    [ "$i" = 60 ] && { echo "server/caddy not ready"; podman logs "$p-caddy" 2>&1 | tail -5; exit 1; }
done
DOSIS_SYNC_BASE="https://localhost:18143/" DOSIS_TOKEN_A="$A" DOSIS_TOKEN_B="$B" \
    "$here/run.sh" --config playwright.sync.config.mjs "$@"
