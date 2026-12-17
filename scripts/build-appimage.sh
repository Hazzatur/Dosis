#!/usr/bin/env bash
# Builds dist/Dosis-<version>-x86_64.AppImage from :desktopApp (see docs/desktop.md).
#
#   scripts/build-appimage.sh            build (Gradle createReleaseDistributable + appimagetool)
#   scripts/build-appimage.sh --smoke    build, then run it under Xvfb with a private D-Bus and private XDG folders
#   scripts/build-appimage.sh --smoke-only   only the smoke run (AppImage already built)
#
# Pinned tools are downloaded into build/tools/appimage and checked by sha256: appimagetool 1.9.1 and the type-2
# runtime 20251108 (passed with --runtime-file, so appimagetool never downloads anything itself). The AppStream file
# is validated here with `appstreamcli validate --no-net` (only E: lines fail the build): appimagetool would only look
# for .appdata.xml and goes online. Nothing is installed system-wide.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
VERSION="0.8.0"
OUT="dist/Dosis-$VERSION-x86_64.AppImage"
TOOLS="$ROOT/build/tools/appimage"
APPIMAGETOOL_URL="https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage"
APPIMAGETOOL_SHA="ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0"
RUNTIME_URL="https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64"
RUNTIME_SHA="2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d"
PKG="$ROOT/desktopApp/packaging"

fetch() { # url sha256 file
    local url="$1" sha="$2" file="$3"
    if [ ! -f "$file" ] || ! echo "$sha  $file" | sha256sum -c --status; then
        mkdir -p "$(dirname "$file")"
        curl -sSfL -o "$file.part" "$url"
        echo "$sha  $file.part" | sha256sum -c --status || { echo "sha256 mismatch: $url" >&2; rm -f "$file.part"; exit 1; }
        mv "$file.part" "$file"
    fi
    chmod +x "$file"
}

appstream_validate() {
    local cli
    cli="$(command -v appstreamcli || true)"
    if [ -z "$cli" ] && [ -x "$ROOT/build/tools/appstream/usr/bin/appstreamcli" ]; then cli="$ROOT/build/tools/appstream/usr/bin/appstreamcli"; fi
    if [ -z "$cli" ] && command -v apt-get >/dev/null && command -v dpkg-deb >/dev/null; then
        # Debian/Ubuntu CI without appstream: unpack the packages into build/tools (never system-wide).
        local d="$ROOT/build/tools/appstream"
        mkdir -p "$d/debs"
        (cd "$d/debs" && apt-get download appstream 'libappstream5' >/dev/null 2>&1 || apt-get download appstream 'libappstream4' >/dev/null)
        for deb in "$d"/debs/*.deb; do dpkg-deb -x "$deb" "$d"; done
        cli="$d/usr/bin/appstreamcli"
        export LD_LIBRARY_PATH="$d/usr/lib/x86_64-linux-gnu${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    fi
    [ -n "$cli" ] || { echo "appstreamcli not found (install appstream, or unpack it into build/tools/appstream)" >&2; exit 1; }
    local out
    out="$("$cli" validate --no-net "$1" 2>&1 || true)"
    echo "$out" | sed 's/^/  appstream: /'
    if grep -q '^E:' <<<"$out"; then echo "AppStream metadata has errors" >&2; exit 1; fi
}

build() {
    export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk-21}"
    ./gradlew -PnoSeed=true ${GRADLE_ARGS:-} :desktopApp:createReleaseDistributable -q
    local app="desktopApp/build/compose/binaries/main-release/app/Dosis"
    [ -x "$app/bin/Dosis" ] || { echo "no distributable at $app" >&2; exit 1; }

    local appdir="$ROOT/build/appimage/Dosis.AppDir"
    rm -rf "$appdir"
    mkdir -p "$appdir/usr/lib" "$appdir/usr/share/applications" "$appdir/usr/share/metainfo" \
        "$appdir/usr/share/icons/hicolor/256x256/apps" "$appdir/usr/share/doc/dosis"
    cp -a "$app" "$appdir/usr/lib/dosis"
    install -m 755 "$PKG/AppRun" "$appdir/AppRun"
    install -m 644 "$PKG/dosis.desktop" "$appdir/dosis.desktop"
    install -m 644 "$PKG/dosis.desktop" "$appdir/usr/share/applications/dosis.desktop"
    install -m 644 "$PKG/dosis.metainfo.xml" "$appdir/usr/share/metainfo/dosis.metainfo.xml"
    install -m 644 "$PKG/dosis.png" "$appdir/dosis.png"
    install -m 644 "$PKG/dosis.png" "$appdir/usr/share/icons/hicolor/256x256/apps/dosis.png"
    ln -s dosis.png "$appdir/.DirIcon"
    install -m 644 "$ROOT/LICENSE" "$appdir/usr/share/doc/dosis/LICENSE"
    {
        cat "$PKG/THIRD_PARTY_NOTICES.txt"
        (cd "$appdir/usr/lib/dosis/lib/app" && ls *.jar | sed -E 's/-[0-9a-f]{20,}\.jar$/.jar/; s/^/  /' | sort -u)
    } > "$appdir/usr/share/doc/dosis/THIRD_PARTY_NOTICES.txt"
    cp "$appdir/usr/share/doc/dosis/THIRD_PARTY_NOTICES.txt" "$appdir/THIRD_PARTY_NOTICES.txt"
    # The jpackage launcher crashes with a long classpath in its config (see the script): use one classpath jar.
    python3 -I "$ROOT/scripts/appimage-pathjar.py" "$appdir/usr/lib/dosis/lib/app/Dosis.cfg" dosis-classpath.jar

    if command -v desktop-file-validate >/dev/null; then desktop-file-validate "$appdir/dosis.desktop"; fi
    appstream_validate "$appdir/usr/share/metainfo/dosis.metainfo.xml"

    fetch "$APPIMAGETOOL_URL" "$APPIMAGETOOL_SHA" "$TOOLS/appimagetool-1.9.1-x86_64.AppImage"
    fetch "$RUNTIME_URL" "$RUNTIME_SHA" "$TOOLS/runtime-20251108-x86_64"
    chmod -x "$TOOLS/runtime-20251108-x86_64"

    mkdir -p dist "$ROOT/build/tmp"
    rm -f "$OUT"
    # --no-appstream: validated above. Extract-and-run: no FUSE needed to build.
    TMPDIR="$ROOT/build/tmp" ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 \
        "$TOOLS/appimagetool-1.9.1-x86_64.AppImage" --no-appstream \
        --runtime-file "$TOOLS/runtime-20251108-x86_64" "$appdir" "$OUT" >"$ROOT/build/appimage/appimagetool.log" 2>&1 \
        || { cat "$ROOT/build/appimage/appimagetool.log" >&2; exit 1; }
    chmod 755 "$OUT"
    sha256sum "$OUT" | sed "s|  .*/|  |" > "$OUT.sha256"
    echo "built $OUT ($(stat -c %s "$OUT") bytes)"
}

# ---------------------------------------------------------------------------------------------------------------
# Smoke run: Xvfb + a private dbus-daemon (path socket, no service dirs) + a fake notification service + private
# HOME/XDG folders. Never touches the real desktop session, ~/.config/autostart or ~/.local/share/dosis, and plays
# no sound (DOSIS_SOUND=off). Checks: alive after 15 s in --background; a second launch exits 0; the 10 s test
# reminder reaches the notification service; a real dose rings, "Take all" (ActionInvoked) logs it as taken and
# closes the notification; no medicine name in stderr; data folder 0700, database 0600.
smoke() {
    local s="$ROOT/build/sm"
    rm -rf "$s"
    mkdir -p "$s/home" "$s/data" "$s/config" "$s/state" "$s/r" "$s/tmp"
    chmod 700 "$s/r"
    local xvfb
    xvfb="$(command -v Xvfb || true)"
    [ -n "$xvfb" ] || xvfb="$ROOT/build/tools/xvfb/root/usr/bin/Xvfb"
    [ -x "$xvfb" ] || { echo "Xvfb not found (install it, or unpack xorg-server-xvfb into build/tools/xvfb/root)" >&2; exit 1; }
    local disp=91
    while [ -e "/tmp/.X11-unix/X$disp" ]; do disp=$((disp + 1)); done
    # Globals (not local): the EXIT trap runs after this function has returned.
    SMOKE_DIR="$s"
    busdir="/tmp/claude-$(id -u)/dosis-smoke-$$"
    mkdir -p "$busdir"
    pids=()
    cleanup() {
        for p in "${pids[@]}"; do kill "$p" 2>/dev/null || true; done
        # The AppImage runtime may run Dosis as a child: stop it by its (private) extracted path.
        pkill -f "^$SMOKE_DIR/tmp/appimage_extracted_" 2>/dev/null || true
        sleep 1
        for p in "${pids[@]}"; do kill -9 "$p" 2>/dev/null || true; done
        pkill -9 -f "^$SMOKE_DIR/tmp/appimage_extracted_" 2>/dev/null || true
        rm -rf "$busdir"
    }
    trap cleanup EXIT

    "$xvfb" ":$disp" -screen 0 1280x800x24 -nolisten tcp >"$s/xvfb.log" 2>&1 &
    pids+=($!)
    cat >"$busdir/bus.conf" <<EOF
<!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN"
 "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
<busconfig>
  <type>session</type>
  <listen>unix:path=$busdir/bus</listen>
  <auth>EXTERNAL</auth>
  <policy context="default"><allow send_destination="*" eavesdrop="true"/><allow eavesdrop="true"/><allow own="*"/></policy>
</busconfig>
EOF
    dbus-daemon --config-file="$busdir/bus.conf" --nofork --print-address >"$busdir/addr" 2>/dev/null &
    pids+=($!)
    for _ in $(seq 50); do [ -s "$busdir/addr" ] && break; sleep 0.1; done
    local addr
    addr="$(head -1 "$busdir/addr")"
    python3 -I "$PKG/test/fake_notifications.py" "$addr" "$s/notifications.jsonl" take &
    pids+=($!)
    for _ in $(seq 50); do grep -q ready "$s/notifications.jsonl" 2>/dev/null && break; sleep 0.1; done

    # Synthetic prescription: one medicine at the next whole minute + 2, in this computer's time zone.
    local zone
    zone="${TZ:-$(readlink /etc/localtime | sed 's|.*zoneinfo/||')}"
    local at today
    at="$(date -d '+2 min' +%H:%M)"
    today="$(date +%Y-%m-%d)"
    cat >"$s/rx.json" <<EOF
{ "prescription": { "title": "Smoke" },
  "medications": [ { "name": "Testamol", "strength": "500 mg",
    "schedule": { "rule": { "type": "times", "startDate": "$today", "times": ["$at"] }, "end": { "type": "never" }, "zoneId": "$zone" } } ] }
EOF

    local envs=(env -i PATH="$PATH" HOME="$s/home" DISPLAY=":$disp" DBUS_SESSION_BUS_ADDRESS="$addr"
        XDG_DATA_HOME="$s/data" XDG_CONFIG_HOME="$s/config" XDG_STATE_HOME="$s/state" XDG_RUNTIME_DIR="$s/r"
        TMPDIR="$s/tmp" LANG="${SMOKE_LANG:-en_US.UTF-8}" DOSIS_SOUND=off)
    "${envs[@]}" "$ROOT/$OUT" --appimage-extract-and-run --background --test-reminder --import "$s/rx.json" \
        >"$s/stdout.log" 2>"$s/stderr.log" &
    local app=$!
    pids+=($app)
    sleep 15
    kill -0 "$app" 2>/dev/null || { echo "FAIL: not alive after 15 s"; cat "$s/stderr.log"; exit 1; }
    echo "ok: alive after 15 s (--background)"
    "${envs[@]}" "$ROOT/$OUT" --appimage-extract-and-run >"$s/second.log" 2>&1 && echo "ok: second launch exited 0" \
        || { echo "FAIL: second launch"; exit 1; }
    if grep -q "show_socket" "$s/stderr.log" "$s/second.log"; then echo "FAIL: the second launch could not reach the first"; exit 1; fi
    echo "ok: the second launch reached the running Dosis (show socket)"
    for _ in $(seq 30); do grep -q '"Test reminder"\|"Recordatorio de prueba"' "$s/notifications.jsonl" && break; sleep 1; done
    grep -q '"Test reminder"\|"Recordatorio de prueba"' "$s/notifications.jsonl" && echo "ok: test reminder reached the notification service" \
        || { echo "FAIL: no test reminder"; cat "$s/notifications.jsonl"; cat "$s/stderr.log"; exit 1; }
    local id=""
    for _ in $(seq 200); do
        id="$(python3 -I -c 'import json,sys
for l in open(sys.argv[1]):
    e=json.loads(l)
    if e.get("call")=="Notify" and "take" in e["actions"][0::2]: print(e["id"]); break' "$s/notifications.jsonl")"
        [ -n "$id" ] && break
        sleep 1
    done
    [ -n "$id" ] || { echo "FAIL: the dose did not ring"; cat "$s/stderr.log"; exit 1; }
    echo "ok: dose reminder with Take all (notification $id)"
    # v0.7: the person label is always in the title, even with names off ("Person 1" / "Persona 1" for an unnamed one).
    local summary
    summary="$(python3 -I -c 'import json,sys
for l in open(sys.argv[1]):
    e=json.loads(l)
    if e.get("call")=="Notify" and e.get("id")==int(sys.argv[2]) and "take" in e["actions"][0::2]: print(e["summary"]); break' "$s/notifications.jsonl" "$id")"
    case "$summary" in
        "Person 1 · "*|"Persona 1 · "*) echo "ok: person label in the title ($summary)" ;;
        *) echo "FAIL: no person label in the title: $summary"; exit 1 ;;
    esac
    for _ in $(seq 30); do grep -q "\"call\": \"CloseNotification\", \"id\": $id" "$s/notifications.jsonl" && break; sleep 1; done
    grep -q "\"call\": \"CloseNotification\", \"id\": $id" "$s/notifications.jsonl" || { echo "FAIL: not closed after Take all"; exit 1; }
    local db="$s/data/dosis/dosis.db"
    local taken
    taken="$(sqlite3 -readonly "file:$db?mode=ro" "SELECT count(*) FROM dose WHERE status='TAKEN'")"
    [ "$taken" = "1" ] && echo "ok: Take all logged the dose as taken" || { echo "FAIL: taken=$taken"; exit 1; }
    if grep -q "Testamol" "$s/notifications.jsonl"; then echo "FAIL: medicine name in a notification (names are off by default)"; exit 1; fi
    if grep -q "Testamol" "$s/stderr.log" "$s/stdout.log"; then echo "FAIL: medicine name in the log"; exit 1; fi
    echo "ok: no medicine names in notifications or logs"
    [ "$(stat -c %a "$s/data/dosis")" = "700" ] && [ "$(stat -c %a "$db")" = "600" ] && echo "ok: data folder 0700, database 0600" \
        || { echo "FAIL: permissions"; ls -la "$s/data/dosis"; exit 1; }
    [ ! -e "$s/config/autostart" ] && echo "ok: no autostart entry written" || { echo "FAIL: autostart written"; exit 1; }
    kill "$app" 2>/dev/null || true
    pkill -f "^$s/tmp/appimage_extracted_" 2>/dev/null || true
    for _ in $(seq 20); do pgrep -f "^$s/tmp/appimage_extracted_" >/dev/null || break; sleep 0.5; done
    pgrep -f "^$s/tmp/appimage_extracted_" >/dev/null && { echo "FAIL: Dosis did not exit on SIGTERM"; exit 1; }
    echo "ok: exits on SIGTERM"
    echo "smoke: all checks passed (stderr: $(wc -l <"$s/stderr.log") lines, codes only)"
}

case "${1:-}" in
    --smoke) build; smoke ;;
    --smoke-only) smoke ;;
    "") build ;;
    *) echo "usage: $0 [--smoke|--smoke-only]" >&2; exit 2 ;;
esac
