#!/usr/bin/env bash
# Release hygiene checks for built APKs. Used by CI and before every release.
#
#   scripts/check-apk.sh                 # checks every APK under androidApp/build/outputs/apk
#   scripts/check-apk.sh path/to/a.apk … # checks the given APKs
#
# Checks (fails on the first problem):
#   1. Release APKs contain no assets/seed/ (personal prescription seed is debug-only).
#   2. foss APKs contain no Firebase / Google Play services code or manifest entries
#      (com.google.firebase, com.google.android.gms) — F-Droid requirement.
#   3. No Google "dependency info" block (0x504b4453) in the APK signing block — F-Droid rejects it.
#   4. No dex references java/awt/ (desktop-only APIs crash on Android; e.g. a library's AWT QR renderer).
#
# Paths decide what is checked: ".../release/...", "*-release*.apk" or anything under dist/ = release;
# ".../foss/..." or "*-foss*.apk" = foss.
# Needs only bash and python3.
set -euo pipefail

# Given paths are made absolute before the cd below, so relative paths work from any directory.
args=()
for a in "$@"; do
  case "$a" in /*) args+=("$a") ;; *) args+=("$PWD/$a") ;; esac
done

cd "$(dirname "$0")/.."

if [ "${#args[@]}" -gt 0 ]; then
  apks=("${args[@]}")
else
  mapfile -t apks < <(find androidApp/build/outputs/apk -name '*.apk' 2>/dev/null | sort)
fi
if [ "${#apks[@]}" -eq 0 ]; then
  echo "check-apk: no APKs found (build first, e.g. ./gradlew :androidApp:assembleFossRelease)" >&2
  exit 1
fi

exec python3 -I - "${apks[@]}" <<'PY'
import re, struct, sys, zipfile

# dex: class descriptors only. Plain string constants such as the AndroidX photo-picker intent action
# "com.google.android.gms.provider.action.PICK_IMAGES" or OkHttp's conscrypt probe are not Google code.
DEX_FORBIDDEN = [b"Lcom/google/firebase/", b"Lcom/google/android/gms/", b"Lcom/google/mlkit/"]
# AndroidManifest.xml / resources.arsc: components, meta-data and providers that Firebase/GMS libraries merge in.
XML_FORBIDDEN = ["com.google.firebase", "com.google.android.gms"]
SIG_BLOCK_MAGIC = b"APK Sig Block 42"
DEPENDENCY_INFO_BLOCK_ID = 0x504B4453

def signing_block_ids(data):
    """IDs of the pairs inside the APK signing block (empty if the APK is unsigned / has no block)."""
    eocd = data.rfind(b"PK\x05\x06")
    if eocd < 0:
        raise ValueError("not a zip (no end of central directory)")
    cd_offset = struct.unpack_from("<I", data, eocd + 16)[0]
    if cd_offset < 24 or data[cd_offset - 16:cd_offset] != SIG_BLOCK_MAGIC:
        return []
    size = struct.unpack_from("<Q", data, cd_offset - 24)[0]
    start = cd_offset - size - 8
    pos, end, ids = start + 8, cd_offset - 24, []
    while pos + 12 <= end:
        length = struct.unpack_from("<Q", data, pos)[0]
        ids.append(struct.unpack_from("<I", data, pos + 8)[0])
        pos += 8 + length
    return ids

SIGNATURE_BLOCK_IDS = {0x7109871A, 0xF05368C0, 0x1B93AD61}  # v2, v3, v3.1

failed = []
def fail(apk, msg):
    failed.append(apk)
    print(f"FAIL {apk}: {msg}")

for apk in sys.argv[1:]:
    norm = "/" + apk.replace("\\", "/")
    name = norm.rsplit("/", 1)[-1]
    # Gradle output dirs (.../foss/release/...), Gradle names (androidApp-foss-release-unsigned.apk)
    # and release-script names in dist/ (dosis-0.4.0-foss.apk, always release builds).
    is_release = "/release/" in norm or "/dist/" in norm or re.search(r"[-_.]release[-_.]", name) is not None
    is_foss = "/foss/" in norm or re.search(r"[-_.]foss[-_.]", name) is not None
    kind = ("release" if is_release else "debug") + (" foss" if is_foss else "")
    with open(apk, "rb") as f:
        data = f.read()
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        if is_release:
            seed = [n for n in names if n.startswith("assets/seed/")]
            if seed:
                fail(apk, f"release APK contains the personal seed: {seed[:3]}")
        for n in names:
            if re.fullmatch(r"classes\d*\.dex", n) and b"Ljava/awt/" in z.read(n):
                fail(apk, f"APK references java/awt/ in {n} (desktop-only API)")
                break
        if is_foss:
            for n in names:
                if not (re.fullmatch(r"classes\d*\.dex", n) or n in ("AndroidManifest.xml", "resources.arsc")):
                    continue
                blob = z.read(n)
                if n.endswith(".dex"):
                    needles = DEX_FORBIDDEN
                else:  # binary XML / arsc string pools are UTF-16LE or UTF-8
                    needles = [w.encode(enc) for w in XML_FORBIDDEN for enc in ("utf-16-le", "utf-8")]
                for needle in needles:
                    if needle in blob:
                        shown = needle.decode("utf-16-le" if b"\0" in needle else "utf-8")
                        fail(apk, f"foss APK references {shown} in {n}")
                        break
    try:
        ids = signing_block_ids(data)
    except ValueError as e:
        fail(apk, str(e)); continue
    if DEPENDENCY_INFO_BLOCK_ID in ids:
        fail(apk, "APK signing block contains Google's dependency-info block (set dependenciesInfo.includeInApk = false)")
    if apk not in failed:
        signed = "signed" if SIGNATURE_BLOCK_IDS & set(ids) else "unsigned"
        print(f"ok   {apk} ({kind}, {signed})")

if failed:
    sys.exit(1)
print("check-apk: all checks passed")
PY
