#!/usr/bin/env bash
# Runs the web e2e suite against the built distribution. Everything (node_modules, results) stays under build/.
#   ./gradlew -PnoSeed=true :webApp:wasmJsBrowserDistribution && scripts/web-e2e/run.sh [playwright args]
# Needs node + npm and Playwright's Chromium (npx playwright install chromium, once). Ports: DOSIS_PORT and
# DOSIS_UPGRADE_PORT (18100-18199).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"
work="$repo/build/web-e2e"
export DOSIS_DIST="${DOSIS_DIST:-$repo/webApp/build/dist/wasmJs/productionExecutable}"
export DOSIS_E2E_OUT="$work/test-results"
[ -f "$DOSIS_DIST/index.html" ] || { echo "no web build at $DOSIS_DIST (run :webApp:wasmJsBrowserDistribution)"; exit 2; }
mkdir -p "$work"
# OPFS upgrade test (tests/upgrade.spec.mjs): the v0.6 web dist, from DOSIS_V06_WEB (a dosis-web-0.6.0.tar.gz) or the
# lead's baseline in .claude/plan/apks (this checkout's, else the main checkout's). Skipped when none is found.
if [ -z "${DOSIS_V06_DIST:-}" ]; then
    common="$(git -C "$repo" rev-parse --path-format=absolute --git-common-dir 2>/dev/null || true)"
    for t in "${DOSIS_V06_WEB:-}" "$repo/.claude/plan/apks/dosis-web-0.6.0.tar.gz" "${common:+$common/../.claude/plan/apks/dosis-web-0.6.0.tar.gz}"; do
        if [ -n "$t" ] && [ -f "$t" ]; then
            rm -rf "$work/v06-dist" && mkdir -p "$work/v06-dist" && tar -xzf "$t" -C "$work/v06-dist"
            export DOSIS_V06_DIST="$work/v06-dist"
            break
        fi
    done
fi
cp "$here/package.json" "$work/package.json"
[ -d "$work/node_modules/playwright" ] || (cd "$work" && npm install --prefer-offline --no-audit --no-fund)
rm -rf "$work/suite" && mkdir -p "$work/suite" && cp -r "$here/serve.mjs" "$here"/playwright*.config.mjs "$here/tests" "$here/fixtures" "$work/suite/"
ln -sfn "$work/node_modules" "$work/suite/node_modules"
cd "$work/suite" && exec npx playwright test "$@"
