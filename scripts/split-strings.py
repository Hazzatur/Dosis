#!/usr/bin/env python3
"""Copies the Android strings that the shared UI (:ui) shows into Compose resources.

For every area (today, prn, calendar, …) it collects the string/plurals/string-array names the area's Kotlin files
reference (R.string.x, Res.string.x, or an import of com.hazzatur.dosis.ui.res.x), and writes them to
ui/src/commonMain/composeResources/values{,-es}/strings_<area>.xml. A name used by two or more areas goes to
strings_common.xml.

Conversion (Compose resources only understand %N$s / %N$d and the \\n, \\t, \\uXXXX, \\\\ escapes):
  unpositioned %d / %s -> %1$d / %1$s (numbered in order), \\' -> ', \\" -> ", %% -> %, \\n kept.
Anything else (other escapes, markup, quoted strings, mixed positioned/unpositioned placeholders) is an error.

The Android XML is only read, never modified (androidApp keeps its strings until A6 deletes the orphans).
Run from the repository root:  scripts/split-strings.py [--check]
  --check  exit 1 if the generated files differ from what is on disk (CI / tests).
"""
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "androidApp/src/main/res")
OUT = os.path.join(ROOT, "ui/src/commonMain/composeResources")
A = "androidApp/src/main/kotlin/com/hazzatur/dosis/"
U = "ui/src/commonMain/kotlin/com/hazzatur/dosis/"

# Files per area: where the code lives now (androidApp) or already lives (:ui). Missing paths are skipped, so the
# script still works after a package has moved its files to :ui.
AREAS = {
    "today": [A + "ui/today/", U + "ui/today/"],
    "prn": [A + "ui/meds/PrnSheet.kt", U + "ui/meds/PrnSheet.kt"],
    "calendar": [A + "ui/calendar/", U + "ui/calendar/"],
    "meds": [A + f"ui/meds/{n}.kt" for n in ("MedsScreen", "MedicationEditor", "EditorCommon", "EditorModel")]
    + [U + f"ui/meds/{n}.kt" for n in ("MedsScreen", "MedicationEditor", "EditorCommon", "EditorModel")],
    "care": [A + "ui/meds/CarePlanScreen.kt", U + "ui/meds/CarePlanScreen.kt"],
    "vitals": [A + "ui/vitals/", U + "ui/vitals/"],
    "report_ui": [A + "ui/report/ReportScreen.kt", U + "ui/report/ReportScreen.kt", U + "ui/report/DoctorReportEntry.kt"],
    "settings": [A + f"ui/settings/{n}.kt" for n in ("SettingsScreen", "RestoreMode")]
    + [U + f"ui/settings/{n}.kt" for n in ("SettingsScreen", "RestoreMode")],
    "data": [A + "ui/settings/DataExtras.kt", U + "ui/settings/DataExtras.kt"],
    "sync_ui": [A + f"sync/{n}.kt" for n in ("SyncSection", "ConnectInput")]
    + [U + f"sync/{n}.kt" for n in ("SyncSection", "ConnectInput")],
    # Shared widgets, the tab shell (MainActivity.App → DosisRoot) and the PRN leaves.
    "common": [U + "ui/common/", U + "ui/meds/PrnText.kt", U + "ui/theme/", U + "platform/", A + "MainActivity.kt",
               U + "ui/DosisRoot.kt"],
}

KINDS = {"string": "string", "plurals": "plurals", "array": "string-array"}
REF = re.compile(r"\bR(?:es)?\.(string|plurals|array)\.([A-Za-z0-9_]+)")
RES_IMPORT = re.compile(r"^import com\.hazzatur\.dosis\.ui\.res\.([a-z0-9_]+)\s*$", re.M)


class SplitError(Exception):
    pass


def kotlin_files(path):
    p = os.path.join(ROOT, path)
    if os.path.isfile(p):
        return [p]
    if os.path.isdir(p):
        return sorted(os.path.join(d, f) for d, _, fs in os.walk(p) for f in fs if f.endswith(".kt"))
    return []


def load_res(folder):
    """name -> (tag, element, file) for every strings*.xml in res/<folder>."""
    out = {}
    d = os.path.join(RES, folder)
    for f in sorted(os.listdir(d)):
        if not (f.startswith("strings") and f.endswith(".xml")):
            continue
        for e in ET.parse(os.path.join(d, f)).getroot():
            if e.tag in ("string", "plurals", "string-array"):
                out[e.get("name")] = (e.tag, e, f)
    return out


def refs():
    """area -> set of names it references."""
    used = {}
    for area, paths in AREAS.items():
        names = set()
        for path in paths:
            for f in kotlin_files(path):
                text = open(f, encoding="utf-8").read()
                names.update(m.group(2) for m in REF.finditer(text))
                names.update(RES_IMPORT.findall(text))
        used[area] = names
    return used


PLACEHOLDER = re.compile(r"%(\d+\$)?([-#+ 0,(]*\d*(?:\.\d+)?)([a-zA-Z%])")


def convert(raw, where):
    """Android string text (entities already decoded) -> Compose resources text."""
    if raw is None:
        return ""
    s = raw
    if s.startswith('"') or s.endswith('"') and not s.endswith('\\"'):
        raise SplitError(f"{where}: quoted Android string")
    if re.search(r"\s{2,}|\n|\t", s):
        raise SplitError(f"{where}: raw whitespace run/newline (Android collapses it; write \\n)")
    # Escapes.
    out = []
    i = 0
    while i < len(s):
        c = s[i]
        if c == "\\":
            nxt = s[i + 1] if i + 1 < len(s) else ""
            if nxt in ("'", '"'):
                out.append(nxt)
            elif nxt == "n":
                out.append("\\n")
            else:
                raise SplitError(f"{where}: unsupported escape \\{nxt}")
            i += 2
            continue
        out.append(c)
        i += 1
    s = "".join(out)
    # Placeholders.
    found = list(PLACEHOLDER.finditer(s))
    positioned = [m for m in found if m.group(3) != "%" and m.group(1)]
    plain = [m for m in found if m.group(3) != "%" and not m.group(1)]
    if positioned and plain:
        raise SplitError(f"{where}: mixes positioned and unpositioned placeholders")
    for m in found:
        if m.group(3) == "%":
            if m.group(1) or m.group(2):
                raise SplitError(f"{where}: odd %% placeholder {m.group(0)!r}")
            continue
        if m.group(2) or m.group(3) not in ("d", "s"):
            raise SplitError(f"{where}: placeholder {m.group(0)!r} is not %N$d / %N$s")
    n = 0

    def repl(m):
        nonlocal n
        if m.group(3) == "%":
            return "%"
        if m.group(1):
            return m.group(0)
        n += 1
        return f"%{n}${m.group(3)}"

    s = PLACEHOLDER.sub(repl, s)
    # A literal % left over must not look like a placeholder to Compose.
    for m in re.finditer(r"%", s):
        rest = s[m.start():]
        if not re.match(r"%\d+\$[ds]", rest) and re.match(r"%[0-9a-zA-Z]", rest):
            raise SplitError(f"{where}: literal % before {rest[:4]!r} would read as a placeholder")
    return s


def xml_text(s):
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def render(entries, lang, area):
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        f"<!-- Shared UI strings, area \"{area}\" ({lang}). Generated once by scripts/split-strings.py from the v0.4",
        "     Android strings; edit HERE from now on. Compose rules: only %1$s / %1$d placeholders, no escaped quotes. -->",
        "<resources>",
    ]
    for name, (tag, e, f) in entries:
        where = f"{lang}/{f}:{name}"
        extra = ' translatable="false"' if e.get("translatable") == "false" else ""
        if tag == "string":
            lines.append(f'    <string name="{name}"{extra}>{xml_text(convert(e.text, where))}</string>')
        elif tag == "plurals":
            lines.append(f'    <plurals name="{name}">')
            for it in e:
                q = it.get("quantity")
                lines.append(f'        <item quantity="{q}">{xml_text(convert(it.text, where + ":" + q))}</item>')
            lines.append("    </plurals>")
        else:
            lines.append(f'    <string-array name="{name}"{extra}>')
            for k, it in enumerate(e):
                lines.append(f"        <item>{xml_text(convert(it.text, f'{where}[{k}]'))}</item>")
            lines.append("    </string-array>")
    lines.append("</resources>")
    return "\n".join(lines) + "\n"


def plan():
    en = load_res("values")
    es = load_res("values-es")
    used = refs()
    owner = {}
    for area, names in used.items():
        for name in names:
            owner.setdefault(name, set()).add(area)
    missing = sorted(n for n in owner if n not in en)
    if missing:
        raise SplitError(f"referenced but not in res/values: {missing}")
    files = {}
    for name, areas in sorted(owner.items()):
        area = "common" if len(areas) > 1 or "common" in areas else next(iter(areas))
        files.setdefault(area, []).append(name)
    out = {}
    for area, names in sorted(files.items()):
        for lang, table, folder in (("en", en, "values"), ("es", es, "values-es")):
            entries = [(n, table[n]) for n in names if n in table]
            absent = [n for n in names if n not in table and en[n][1].get("translatable") != "false"]
            if absent:
                raise SplitError(f"{folder}: missing translations {absent}")
            out[os.path.join(OUT, folder, f"strings_{area}.xml")] = render(entries, lang, area)
    return out


def main():
    check = "--check" in sys.argv[1:]
    try:
        out = plan()
    except SplitError as e:
        print(f"split-strings: {e}", file=sys.stderr)
        return 2
    stale = []
    for path, text in sorted(out.items()):
        old = open(path, encoding="utf-8").read() if os.path.exists(path) else None
        if old != text:
            stale.append(os.path.relpath(path, ROOT))
            if not check:
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "w", encoding="utf-8") as f:
                    f.write(text)
    for path in stale:
        print(("stale: " if check else "wrote: ") + path)
    counts = {os.path.basename(p): t.count('name="') for p, t in out.items() if "/values/" in p}
    print("split-strings: " + ", ".join(f"{k} {v}" for k, v in sorted(counts.items())))
    return 1 if check and stale else 0


if __name__ == "__main__":
    sys.exit(main())
