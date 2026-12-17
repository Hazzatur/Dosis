#!/usr/bin/env bash
# Packs the built web app as dist/dosis-web-<version>.tar.gz (+ .sha256) and checks it. Run from the repo root:
#   JAVA_HOME=... ./gradlew -PnoSeed=true :webApp:wasmJsBrowserDistribution && webApp/make-dist.sh
# The archive holds only static files (index.html at the top); serve it as described in docs/web.md.
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
version="${DOSIS_VERSION:-$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' "$repo/androidApp/build.gradle.kts")}"
src="$repo/webApp/build/dist/wasmJs/productionExecutable"
[ -f "$src/index.html" ] || { echo "no web build (run :webApp:wasmJsBrowserDistribution)"; exit 2; }
"$repo/scripts/check-web-dist.sh" "$src"
# GPL-3 §4/§6 and the third-party notices travel with the static files (top level, next to index.html).
install -m 644 "$repo/LICENSE" "$src/LICENSE"
install -m 644 "$repo/webApp/THIRD_PARTY_NOTICES.txt" "$src/THIRD_PARTY_NOTICES.txt"
mkdir -p "$repo/dist"
out="$repo/dist/dosis-web-$version.tar.gz"
# Reproducible archive: sorted names, fixed owner and time, no extended attributes.
(cd "$src" && find . -type f -print0 | LC_ALL=C sort -z | tar --null -T - --owner=0 --group=0 --numeric-owner \
    --mtime='2026-01-01 00:00:00Z' --no-xattrs --format=gnu -cf - | gzip -n -9 > "$out")
(cd "$repo/dist" && sha256sum "$(basename "$out")" > "$(basename "$out").sha256")
"$repo/scripts/check-web-dist.sh" "$out"
ls -l "$out"; cat "$out.sha256"
