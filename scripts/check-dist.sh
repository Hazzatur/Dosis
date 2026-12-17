#!/usr/bin/env bash
# Checks what Dosis ships for desktop and web before it is published: no personal seed, no private folder, no source
# maps, no local.properties — at any depth, including inside the AppImage's jars and the web tarball.
#
#   scripts/check-dist.sh [file ...]     default: dist/Dosis-*-x86_64.AppImage and dist/dosis-web-*.tar.gz
#
# Fails (exit 1) on any path with a component named `private` or `seed`, a `*.map` file, `local.properties`, a
# `*.receta.json` or a bundled `prescription.json`. Uses build/tmp for scratch space.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
BAD='(^|/)(private|seed)(/|$)|\.map$|(^|/)local\.properties$|\.receta\.json$|(^|/)prescription\.json$'
WORK="$ROOT/build/tmp/check-dist"
fail=0

# (check_listing runs in a pipeline, i.e. a subshell: it returns 1 and the caller sets fail.)
# Paths inside a jar/zip, prefixed with the archive's own path.
list_jar() { unzip -Z1 "$1" 2>/dev/null | sed "s|^|$2!/|"; }

check_listing() { # name, listing on stdin
    local hits
    hits="$(grep -E "$BAD" || true)"
    if [ -n "$hits" ]; then
        echo "FAIL $1: forbidden files:" >&2
        echo "$hits" | head -20 | sed 's/^/  /' >&2
        return 1
    else
        echo "ok   $1"
    fi
}

check_appimage() {
    local img="$1" dir="$WORK/appimage" abs
    abs="$(realpath "$img")"
    rm -rf "$dir"
    mkdir -p "$dir"
    # Extract with the AppImage's own runtime (no FUSE needed).
    (cd "$dir" && TMPDIR="$WORK" "$abs" --appimage-extract >/dev/null 2>&1) || { echo "FAIL $img: cannot extract" >&2; fail=1; return; }
    local root="$dir/squashfs-root"
    {
        (cd "$root" && find . -mindepth 1 | sed 's|^\./||')
        while IFS= read -r jar; do list_jar "$root/$jar" "$jar"; done < <(cd "$root" && find . -name '*.jar' | sed 's|^\./||')
    } | check_listing "$img" || fail=1
    [ -f "$root/usr/share/doc/dosis/THIRD_PARTY_NOTICES.txt" ] || { echo "FAIL $img: no THIRD_PARTY_NOTICES" >&2; fail=1; }
    [ -f "$root/usr/share/doc/dosis/LICENSE" ] || { echo "FAIL $img: no LICENSE" >&2; fail=1; }
    [ -d "$root/usr/lib/dosis/lib/runtime/legal" ] || { echo "FAIL $img: no Java runtime legal/ notices" >&2; fail=1; }
    [ -f "$root/usr/share/metainfo/dosis.metainfo.xml" ] && [ -f "$root/usr/share/applications/dosis.desktop" ] \
        || { echo "FAIL $img: missing desktop entry or metainfo" >&2; fail=1; }
    rm -rf "$dir"
}

check_tarball() {
    local tgz="$1"
    tar -tzf "$tgz" | sed 's|^\./||' | check_listing "$tgz" || fail=1
    # The listing is read once: `tar | grep -q` would fail under pipefail when grep stops early (tar gets SIGPIPE).
    local listing
    listing=$(tar -tzf "$tgz")
    for f in LICENSE THIRD_PARTY_NOTICES.txt; do
        grep -qx "\./$f" <<<"$listing" || { echo "FAIL $tgz: no $f" >&2; fail=1; }
    done
}

files=("$@")
if [ ${#files[@]} -eq 0 ]; then
    shopt -s nullglob
    files=(dist/Dosis-*-x86_64.AppImage dist/dosis-web-*.tar.gz)
fi
[ ${#files[@]} -gt 0 ] || { echo "nothing to check in dist/" >&2; exit 1; }
mkdir -p "$WORK"
for f in "${files[@]}"; do
    case "$f" in
        *.AppImage) check_appimage "$f" ;;
        *.tar.gz) check_tarball "$f" ;;
        *) echo "FAIL $f: unknown kind" >&2; fail=1 ;;
    esac
done
exit $fail
