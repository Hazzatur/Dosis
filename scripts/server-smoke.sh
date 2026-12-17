#!/usr/bin/env bash
# Smoke test for the Dosis sync-server container image. Uses ONLY synthetic data.
#
#   scripts/server-smoke.sh                     # podman: build the image, then test it
#   SKIP_BUILD=1 scripts/server-smoke.sh        # test an image that is already built
#   DOCKER=docker scripts/server-smoke.sh       # use docker instead of podman
#   IMAGE=localhost/dosis-server:0.8.0 scripts/server-smoke.sh
#
# What it checks: gen-token, /health, /info with a good and a bad token, the image's HEALTHCHECK,
# non-root uid 10001, push with one token and pull with another token of the same user, user
# isolation, persistence across a restart, DELETE /api/v1/data (epoch rotation, other user untouched),
# and that the logs contain no token or record content.
#
# Everything it creates is named dosis-smoke-<pid>-* and is removed on exit, success or not.
# Needs: bash, curl, jq, sha256sum and podman (or docker).
set -euo pipefail

DOCKER="${DOCKER:-podman}"
IMAGE="${IMAGE:-localhost/dosis-server:dev}"
SKIP_BUILD="${SKIP_BUILD:-0}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

PREFIX="dosis-smoke-$$"
NAME="$PREFIX"
VOLUME="$PREFIX-data"
SECRET="$PREFIX-tokens"
TMP=""
USE_SECRET=0

log() { printf '==> %s\n' "$*"; }
ok() { printf '    ok: %s\n' "$*"; }
fail() {
    printf 'FAIL: %s\n' "$*" >&2
    if "$DOCKER" inspect "$NAME" >/dev/null 2>&1; then
        printf -- '--- container logs ---\n' >&2
        "$DOCKER" logs "$NAME" 2>&1 | tail -40 >&2 || true
    fi
    exit 1
}

cleanup() {
    local rc=$?
    trap '' INT TERM  # a second Ctrl+C must not interrupt the cleanup
    "$DOCKER" rm -f "$NAME" >/dev/null 2>&1 || true
    "$DOCKER" volume rm -f "$VOLUME" >/dev/null 2>&1 || true
    if [[ "$USE_SECRET" == 1 ]]; then "$DOCKER" secret rm "$SECRET" >/dev/null 2>&1 || true; fi
    [[ -n "$TMP" ]] && rm -rf "$TMP"
    if [[ $rc -eq 0 ]]; then log "PASS (cleaned up)"; else log "cleaned up after failure (exit $rc)"; fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM

for tool in "$DOCKER" curl jq sha256sum; do
    command -v "$tool" >/dev/null || { echo "missing tool: $tool" >&2; exit 2; }
done
[[ "$(basename "$DOCKER")" == podman ]] && IS_PODMAN=1 || IS_PODMAN=0

# --- build -------------------------------------------------------------------------------------
if [[ "$SKIP_BUILD" != 1 ]]; then
    log "building $IMAGE with $DOCKER"
    build_args=(build -f "$ROOT/server/Dockerfile" -t "$IMAGE")
    # buildah's default OCI format drops HEALTHCHECK; the docker format keeps it.
    [[ $IS_PODMAN == 1 ]] && build_args+=(--format docker)
    "$DOCKER" "${build_args[@]}" "$ROOT"
fi
"$DOCKER" image inspect "$IMAGE" >/dev/null 2>&1 || fail "image $IMAGE not found (build it or unset SKIP_BUILD)"

# --- tokens ------------------------------------------------------------------------------------
TMP="$(mktemp -d "${TMPDIR:-/tmp}/dosis-smoke.XXXXXX")"
log "generating tokens (gen-token prints the token on stdout, the tokens-file lines on stderr)"
gen() { "$DOCKER" run --rm --log-driver=none "$IMAGE" gen-token "$1" 2>/dev/null; }
TOKEN_A="$(gen smoke-user)"   # device A of smoke-user
TOKEN_B="$(gen smoke-user)"   # device B of smoke-user
TOKEN_C="$(gen smoke-other)"  # a different user
for t in "$TOKEN_A" "$TOKEN_B" "$TOKEN_C"; do
    [[ "$t" =~ ^dsk_[A-Za-z0-9_-]{43}$ ]] || fail "gen-token stdout is not a single token"
done
hash() { printf '%s' "$1" | sha256sum | cut -d' ' -f1; }
cat >"$TMP/tokens.txt" <<EOF
# synthetic smoke-test tokens (hashed; this file holds no secret)
smoke-user:sha256:$(hash "$TOKEN_A")
smoke-user:sha256:$(hash "$TOKEN_B")
smoke-other:sha256:$(hash "$TOKEN_C")
EOF
chmod 644 "$TMP/tokens.txt"
ok "3 tokens, 2 users, hashed tokens file"

# --- run ---------------------------------------------------------------------------------------
"$DOCKER" volume create "$VOLUME" >/dev/null
# The hardened flags documented in docs/sync-server.md (read-only root, exec-able /tmp for the
# SQLite native library, no capabilities).
run_args=(run -d --name "$NAME" -p 127.0.0.1::8080 -v "$VOLUME:/data"
    --read-only --tmpfs /tmp:rw,exec,nosuid,nodev,size=64m
    --cap-drop ALL --security-opt no-new-privileges)
if [[ $IS_PODMAN == 1 ]]; then
    USE_SECRET=1
    "$DOCKER" secret create "$SECRET" "$TMP/tokens.txt" >/dev/null
    # Secrets are root-owned 0400 by default and the server runs as 10001. With --read-only a
    # uid/gid/mode secret needs an explicit target outside /run/secrets.
    run_args+=(--secret "$SECRET,uid=10001,gid=10001,mode=0400,target=/etc/dosis/tokens"
        -e DOSIS_TOKENS_FILE=/etc/dosis/tokens)
else
    # docker secrets need swarm; a read-only bind mount is the plain-docker equivalent.
    run_args+=(-v "$TMP/tokens.txt:/etc/dosis/tokens.txt:ro" -e DOSIS_TOKENS_FILE=/etc/dosis/tokens.txt)
    # Docker waits a full interval (30 s) before the first check; shorten it for the test only.
    run_args+=(--health-interval 2s)
fi
log "starting $NAME"
"$DOCKER" "${run_args[@]}" "$IMAGE" >/dev/null

BASE=""
wait_up() {
    local hostport
    for _ in $(seq 1 30); do
        hostport="$("$DOCKER" port "$NAME" 8080/tcp 2>/dev/null | head -n1 || true)"
        if [[ -n "$hostport" ]]; then
            BASE="http://127.0.0.1:${hostport##*:}"
            curl -fsS "$BASE/health" >/dev/null 2>&1 && return 0
        fi
        [[ "$("$DOCKER" inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null)" == true ]] || fail "container exited"
        sleep 1
    done
    fail "server did not answer /health within 30 s"
}
wait_up
ok "listening on $BASE"

# --- helpers -----------------------------------------------------------------------------------
# http METHOD PATH TOKEN [BODY] -> prints "<status>\n<body>"
http() {
    local method=$1 path=$2 token=$3 body=${4:-}
    local args=(-sS -X "$method" -o "$TMP/body" -w '%{http_code}')
    [[ -n "$token" ]] && args+=(-H "Authorization: Bearer $token")
    [[ -n "$body" ]] && args+=(-H 'Content-Type: application/json' --data-binary "$body")
    local code
    code="$(curl "${args[@]}" "$BASE$path")"
    printf '%s\n' "$code"
    cat "$TMP/body"
}
expect() { # expect STATUS METHOD PATH TOKEN [BODY] -> body on stdout
    local want=$1; shift
    local out code
    out="$(http "$@")"
    code="${out%%$'\n'*}"
    [[ "$code" == "$want" ]] || fail "$1 $2: expected HTTP $want, got $code: ${out#*$'\n'}"
    printf '%s' "${out#*$'\n'}"
}
pull() { # pull TOKEN DEVICE -> SyncResponse JSON
    expect 200 POST /api/v1/sync "$1" "$(jq -nc --arg d "$2" '{protocol:1, deviceId:$d, since:null, changes:[]}')"
}

# --- checks ------------------------------------------------------------------------------------
log "health and auth"
[[ "$(expect 200 GET /health "")" == '{"status":"ok"}' ]] || fail "/health body"
ok "/health"
info="$(expect 200 GET /api/v1/info "$TOKEN_A")"
version="$(jq -r .version <<<"$info")"
[[ "$(jq -r .protocol <<<"$info")" == 1 ]] || fail "/info protocol"
ok "/info with a good token: version $version, protocol 1"
expect 401 GET /api/v1/info "dsk_not_a_real_token" >/dev/null
expect 401 GET /api/v1/info "" >/dev/null
ok "/info with a bad or missing token: 401"

log "container hardening"
uid="$("$DOCKER" exec "$NAME" id -u)"
[[ "$uid" == 10001 ]] || fail "runs as uid $uid, expected 10001"
ok "runs as uid 10001"
if "$DOCKER" exec "$NAME" sh -c ': > /opt/dosis-server/probe' 2>/dev/null; then fail "root filesystem is writable"; fi
"$DOCKER" exec "$NAME" sh -c ': > /data/.probe && rm /data/.probe' || fail "/data is not writable by uid 10001"
ok "read-only root filesystem, writable /data"

log "healthcheck"
hc="$("$DOCKER" image inspect -f '{{if .Config.Healthcheck}}yes{{end}}' "$IMAGE" 2>/dev/null || true)"
if [[ "$hc" != yes ]]; then
    echo "    SKIP: image has no HEALTHCHECK (with podman, build with --format docker)"
elif [[ $IS_PODMAN == 1 ]]; then
    "$DOCKER" healthcheck run "$NAME" >/dev/null || fail "podman healthcheck run reported unhealthy"
    status="$("$DOCKER" inspect -f '{{.State.Health.Status}}' "$NAME")"
    [[ "$status" == healthy ]] || fail "health status is '$status'"
    ok "healthcheck: healthy"
else
    for _ in $(seq 1 30); do
        status="$("$DOCKER" inspect -f '{{.State.Health.Status}}' "$NAME")"
        [[ "$status" == healthy ]] && break
        sleep 1
    done
    [[ "$status" == healthy ]] || fail "health status is '$status'"
    ok "healthcheck: healthy"
fi

log "sync between two devices of one user"
now_ms=$(( $(date +%s) * 1000 ))
record() { # record ID DEVICE MEDICATION_ID
    jq -nc --arg id "$1" --arg dev "$2" --arg med "$3" --argjson t "$now_ms" '{
        table: "dose", id: $id, updatedAt: $t, updatedBy: $dev, deleted: false, enc: 0,
        data: ({medicationId: $med, status: "TAKEN", note: "synthetic smoke test"} | tojson)
    }'
}
push() { # push TOKEN DEVICE RECORD
    expect 200 POST /api/v1/sync "$1" "$(jq -nc --arg d "$2" --argjson r "$3" '{protocol:1, deviceId:$d, since:null, changes:[$r]}')"
}
resp="$(push "$TOKEN_A" smoke-device-a "$(record 'demo-med@1797134400' smoke-device-a demo-med)")"
[[ "$(jq '.rejected | length' <<<"$resp")" == 0 ]] || fail "push rejected: $(jq -c .rejected <<<"$resp")"
epoch1="$(jq -r .epoch <<<"$resp")"
ok "device A pushed one synthetic dose (epoch $epoch1)"

resp="$(pull "$TOKEN_B" smoke-device-b)"
[[ "$(jq -r '[.changes[].id] | join(",")' <<<"$resp")" == 'demo-med@1797134400' ]] || fail "device B did not get the dose: $resp"
[[ "$(jq -r '.changes[0].data | fromjson | .medicationId' <<<"$resp")" == demo-med ]] || fail "record data changed in transit"
[[ "$(jq -r .epoch <<<"$resp")" == "$epoch1" ]] || fail "epoch differs between tokens of one user"
ok "device B (second token, same user) pulled it"

resp="$(push "$TOKEN_C" smoke-other-device "$(record 'other-med@1797134400' smoke-other-device other-med)")"
[[ "$(jq -r '[.changes[].id] | join(",")' <<<"$resp")" == 'other-med@1797134400' ]] || fail "other user saw foreign data: $resp"
ok "the other user sees only its own record"

log "persistence across a restart"
"$DOCKER" restart "$NAME" >/dev/null
wait_up
resp="$(pull "$TOKEN_B" smoke-device-b)"
[[ "$(jq '.changes | length' <<<"$resp")" == 1 ]] || fail "data lost across restart: $resp"
[[ "$(jq -r .epoch <<<"$resp")" == "$epoch1" ]] || fail "epoch changed across restart"
ok "record and epoch survived the restart (volume $VOLUME)"

log "DELETE /api/v1/data"
del="$(expect 200 DELETE /api/v1/data "$TOKEN_A")"
[[ "$(jq -r .deleted <<<"$del")" == 1 ]] || fail "expected 1 deleted record: $del"
epoch2="$(jq -r .epoch <<<"$del")"
[[ -n "$epoch2" && "$epoch2" != "$epoch1" ]] || fail "epoch did not change: $del"
resp="$(pull "$TOKEN_B" smoke-device-b)"
[[ "$(jq '.changes | length' <<<"$resp")" == 0 ]] || fail "data still there after delete: $resp"
[[ "$(jq -r .epoch <<<"$resp")" == "$epoch2" ]] || fail "device B does not see the new epoch"
resp="$(pull "$TOKEN_C" smoke-other-device)"
[[ "$(jq '.changes | length' <<<"$resp")" == 1 ]] || fail "delete touched another user's data"
ok "deleted 1 record, epoch $epoch1 -> $epoch2, other user untouched"

log "logs hold no secrets or record content"
logs="$("$DOCKER" logs "$NAME" 2>&1)"
for needle in "$TOKEN_A" "$TOKEN_B" "$TOKEN_C" demo-med other-med "synthetic smoke test"; do
    if grep -qF -- "$needle" <<<"$logs"; then fail "container log contains '${needle:0:8}…'"; fi
done
ok "no tokens or record data in $(wc -l <<<"$logs") log lines"
