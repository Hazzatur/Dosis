#!/usr/bin/env bash
# Checks that every piece of third-party code Dosis ships is listed with its license. Run from anywhere:
#   JAVA_HOME=... scripts/check-licenses.sh            (resolves the runtime classpaths with Gradle; ~1 min warm)
#   GRADLE_ARGS="-Dorg.gradle.jvmargs=-Xmx3g" scripts/check-licenses.sh
#   LICENSE_FILES=build/check-licenses/files.txt scripts/check-licenses.sh   (reuse the last Gradle listing)
# Fails (exit 1) when:
#   - a resolved runtime dependency of the Android (fossRelease), desktop or web app, or a bundled npm package of the
#     web app, matches no entry for that platform in ui/.../settings/LicenseList.kt (`groups`);
#   - an entry claims a platform where none of its groups is resolved (stale or wrong `platforms`);
#   - an artifact carries an Apache NOTICE file (META-INF/NOTICE*, also inside an AAR's jars) that is not shipped:
#     in-app as files/licenses/notices/<notice> (Android/desktop/web) and in the desktop/web/server notices file;
#   - an MIT or BSD entry has no copyright line, or a desktop/web entry (name + copyright lines) is missing from
#     desktopApp/packaging/THIRD_PARTY_NOTICES.txt or webApp/THIRD_PARTY_NOTICES.txt;
#   - a resolved server dependency is not covered by a "Coordinates:" line of server/THIRD_PARTY_NOTICES.txt;
#   - files/licenses/GPL-3.0.txt is not byte-identical to LICENSE, or a license text file is missing.
# Scratch files go to build/check-licenses/ (never /tmp).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
WORK="$ROOT/build/check-licenses"
mkdir -p "$WORK"

cat > "$WORK/files.init.gradle.kts" <<'EOF'
// Prints every resolved external artifact of the shipped runtime classpath: "DOSISFILE <path> <g:a:v> <file>".
val dosisConfs = mapOf(
    ":androidApp" to "fossReleaseRuntimeClasspath",
    ":desktopApp" to "runtimeClasspath",
    ":webApp" to "wasmJsRuntimeClasspath",
    ":server" to "runtimeClasspath",
)
allprojects {
    val conf = dosisConfs[path] ?: return@allprojects
    val projectPath = path
    tasks.register("dosisLicenseFiles") {
        notCompatibleWithConfigurationCache("prints resolved files")
        doLast {
            configurations.getByName(conf).incoming.artifactView { lenient(true) }.artifacts.forEach { a ->
                val id = a.id.componentIdentifier
                if (id is org.gradle.api.artifacts.component.ModuleComponentIdentifier) {
                    println("DOSISFILE $projectPath ${id.group}:${id.module}:${id.version} ${a.file}")
                }
            }
        }
    }
}
EOF

if [ -n "${LICENSE_FILES:-}" ]; then
    # Reuse a listing from an earlier run (faster when only LicenseList.kt or the notices changed).
    cp "$LICENSE_FILES" "$WORK/files.txt.reuse" && mv "$WORK/files.txt.reuse" "$WORK/files.txt"
else
# shellcheck disable=SC2086
./gradlew -q --no-configuration-cache -PnoSeed=true ${GRADLE_ARGS:-} -I "$WORK/files.init.gradle.kts" \
    :androidApp:dosisLicenseFiles :desktopApp:dosisLicenseFiles :webApp:dosisLicenseFiles :server:dosisLicenseFiles \
    > "$WORK/files.txt"
fi
grep -q '^DOSISFILE ' "$WORK/files.txt" || { echo "FAIL: Gradle listed no artifacts" >&2; exit 1; }

python3 -I - "$ROOT" "$WORK/files.txt" <<'PY'
import io, os, re, sys, zipfile

root, listing = sys.argv[1], sys.argv[2]
LIST = os.path.join(root, "ui/src/commonMain/kotlin/com/hazzatur/dosis/ui/settings/LicenseList.kt")
RES = os.path.join(root, "ui/src/commonMain/composeResources/files/licenses")
NOTICES = {
    "desktop": os.path.join(root, "desktopApp/packaging/THIRD_PARTY_NOTICES.txt"),
    "web": os.path.join(root, "webApp/THIRD_PARTY_NOTICES.txt"),
    "server": os.path.join(root, "server/THIRD_PARTY_NOTICES.txt"),
}
PLATFORM = {":androidApp": "android", ":desktopApp": "desktop", ":webApp": "web", ":server": "server"}
CONST = {"A": "android", "D": "desktop", "W": "web"}
# npm packages that are in the lock file but never in the browser bundle (Ktor's Node.js WebSocket client).
NODE_ONLY = {"ws"}
fails = []

def fail(msg):
    fails.append(msg)

# ---- LicenseList.kt -------------------------------------------------------------------------------------------
src = open(LIST, encoding="utf-8").read()
strings = lambda s: re.findall(r'"((?:[^"\\]|\\.)*)"', s)
ids = dict(re.findall(r'^\s+([A-Z0-9_]+)\("[^"]*", "[^"]*", (null|"[^"]*")', src, re.M))
entries = []
for m in re.finditer(r"^\s+LibraryLicense\(\n", src, re.M):
    depth, i = 1, m.end()
    while depth:
        depth += {"(": 1, ")": -1}.get(src[i], 0)
        i += 1
    body = src[m.end():i - 1]
    def field(name):
        f = re.search(r"\b" + name + r"\s*=\s*", body)
        if not f:
            return None
        rest = body[f.end():]
        if rest.startswith("listOf(") or rest.startswith("setOf("):
            d, j = 0, 0
            while True:
                d += {"(": 1, ")": -1}.get(rest[j], 0)
                j += 1
                if d == 0 and rest[j - 1] == ")":
                    return rest[:j]
        return re.match(r'("(?:[^"\\]|\\.)*"|[A-Za-z0-9_.]+)', rest).group(1)
    plats = field("platforms")
    if plats == "ALL":
        platforms = {"android", "desktop", "web"}
    else:
        platforms = {CONST[c] for c in re.findall(r"\b([ADW])\b", plats or "")}
    lic = (field("license") or "").replace("LicenseId.", "")
    entries.append({
        "name": strings(field("name"))[0],
        "license": lic,
        "platforms": platforms,
        "groups": strings(field("groups") or ""),
        "copyright": strings(field("copyright") or ""),
        "notice": (strings(field("notice"))[0] if field("notice") not in (None, "null") else None),
        "hits": set(),
    })
if len(entries) < 20:
    fail(f"LicenseList.kt: parsed only {len(entries)} entries (did its shape change?)")

def matches(pattern, coord):
    if pattern.startswith("npm:") or coord.startswith("npm:"):
        return pattern == coord
    g, a = coord.split(":")[:2]
    if ":" in pattern:
        return f"{g}:{a}".startswith(pattern)
    return g == pattern or g.startswith(pattern + ".")

# ---- License texts ---------------------------------------------------------------------------------------------
if open(os.path.join(root, "LICENSE"), "rb").read() != open(os.path.join(RES, "GPL-3.0.txt"), "rb").read():
    fail("files/licenses/GPL-3.0.txt is not byte-identical to LICENSE")
for name, f in ids.items():
    if f != "null" and not os.path.isfile(os.path.join(RES, f.strip('"'))):
        fail(f"LicenseId.{name}: missing files/licenses/{f}")
for e in entries:
    if e["license"] not in ids:
        fail(f"{e['name']}: unknown license {e['license']}")
    if e["license"] in ("MIT", "BSD_3") and not e["copyright"]:
        fail(f"{e['name']}: {e['license']} entry without a copyright line")
    if e["notice"] and not os.path.isfile(os.path.join(RES, "notices", e["notice"])):
        fail(f"{e['name']}: missing files/licenses/notices/{e['notice']}")

# ---- Resolved artifacts ----------------------------------------------------------------------------------------
resolved = {p: {} for p in PLATFORM.values()}  # platform -> coord(g:a) -> [files]
for line in open(listing):
    if not line.startswith("DOSISFILE "):
        continue
    _, proj, gav, path = line.rstrip("\n").split(" ", 3)
    g, a, v = gav.split(":", 2)
    resolved[PLATFORM[proj]].setdefault(f"{g}:{a}", []).append(path)

lock = os.path.join(root, "kotlin-js-store/wasm/yarn.lock")
for line in open(lock):
    m = re.match(r'^"?((?:@[^@/"]+/)?[^@"]+)@', line)
    if m and not line.startswith(" ") and m.group(1) not in NODE_ONLY:
        resolved["web"].setdefault("npm:" + m.group(1), [])

def norm(s):
    return re.sub(r"\s+", " ", s).strip()

def notices_in(path):
    """NOTICE files inside a jar/aar/klib (and the jars inside an aar): [(entry name, text)]."""
    out = []
    def scan(z, prefix=""):
        for n in z.namelist():
            if re.search(r"(?i)(^|/)NOTICE[^/]*$", n) and not n.endswith("/"):
                out.append((prefix + n, z.read(n).decode("utf-8", "replace")))
            elif n.endswith(".jar") and path.endswith(".aar"):
                scan(zipfile.ZipFile(io.BytesIO(z.read(n))), prefix + n + "!/")
    if path.endswith((".jar", ".aar", ".klib")) and os.path.isfile(path):
        try:
            scan(zipfile.ZipFile(path))
        except zipfile.BadZipFile:
            pass
    return out

notice_files = {p: norm(open(f, encoding="utf-8").read()) for p, f in NOTICES.items() if os.path.isfile(f)}
for p in ("desktop", "web", "server"):
    if p not in notice_files:
        fail(f"missing {os.path.relpath(NOTICES[p], root)}")

server_patterns = []
for line in open(NOTICES["server"], encoding="utf-8") if os.path.isfile(NOTICES["server"]) else []:
    if line.strip().startswith("Coordinates:"):
        server_patterns += [s.strip() for s in line.split(":", 1)[1].split(",") if s.strip()]
server_hits = set()

for platform, coords in resolved.items():
    for coord, files in sorted(coords.items()):
        if platform == "server":
            hit = [p for p in server_patterns if matches(p, coord)]
            server_hits.update(hit)
            if not hit:
                fail(f"server: {coord} is not covered by a 'Coordinates:' line of server/THIRD_PARTY_NOTICES.txt")
        else:
            hit = [e for e in entries if platform in e["platforms"] and any(matches(g, coord) for g in e["groups"])]
            for e in hit:
                e["hits"].add(platform)
            if not hit:
                fail(f"{platform}: {coord} matches no entry in LicenseList.kt")
        for f in files:
            for name, text in notices_in(f):
                if not norm(text):
                    continue
                where = f"{platform}: {coord} has {name}"
                if platform != "server":
                    shipped = [e for e in hit if e["notice"]
                               and norm(open(os.path.join(RES, "notices", e["notice"]), encoding="utf-8").read()) == norm(text)]
                    if not shipped:
                        fail(f"{where}: not shipped as files/licenses/notices/<file> on its LicenseList entry")
                if platform in notice_files and norm(text) not in notice_files[platform]:
                    fail(f"{where}: its text is not in {os.path.relpath(NOTICES[platform], root)}")

for e in entries:
    if e["groups"]:
        for p in sorted(e["platforms"] - e["hits"]):
            fail(f"{e['name']}: claims {p}, but none of {e['groups']} is resolved there")
    for p in ("desktop", "web"):
        if p in e["platforms"] and p in notice_files:
            for needle in [e["name"]] + e["copyright"]:
                if norm(needle) not in notice_files[p]:
                    fail(f"{e['name']}: '{needle}' missing from {os.path.relpath(NOTICES[p], root)}")
for p in server_patterns:
    if p not in server_hits:
        fail(f"server/THIRD_PARTY_NOTICES.txt: Coordinates '{p}' matches no resolved server dependency")

counts = ", ".join(f"{p} {len(c)}" for p, c in resolved.items())
if fails:
    print("FAIL: third-party licenses:", file=sys.stderr)
    for f in fails:
        print("  " + f, file=sys.stderr)
    sys.exit(1)
print(f"OK: licenses cover every resolved dependency ({counts}; {len(entries)} entries)")
PY
