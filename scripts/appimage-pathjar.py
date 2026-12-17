#!/usr/bin/env python3
"""Shrinks a jpackage launcher config: its app.classpath lines become ONE small "classpath jar" whose manifest lists
the jars (relative, same folder). Called by scripts/build-appimage.sh.

Why: the JDK 21 jpackage launcher (bin/Dosis) gets its settings from a helper process through a pipe and reads them
with a single read(). With ~100 classpath lines the settings are ~16 KB, the read returns only 8 KB, and the launcher
crashes in setenv() before Java starts (seen on Arch, glibc 2.44, kernel 7.3, 2026-12-15). With one classpath line
they stay far below one pipe page.

usage: appimage-pathjar.py <path to lib/app/Dosis.cfg> <jar name>
"""
import os
import sys
import zipfile

cfg_path, jar_name = sys.argv[1], sys.argv[2]
prefix = "app.classpath=$APPDIR/"
lines = open(cfg_path, encoding="utf-8").read().split("\n")
jars = [l[len(prefix):] for l in lines if l.startswith(prefix)]
if not jars or any("/" in j or " " in j or not j.endswith(".jar") for j in jars):
    sys.exit("appimage-pathjar: unexpected app.classpath entries")
if any(l.startswith("app.classpath=") and not l.startswith(prefix) for l in lines):
    sys.exit("appimage-pathjar: app.classpath outside $APPDIR")

# Manifest lines are at most 72 bytes; continuation lines start with one space.
header, out, first = "Class-Path: " + " ".join(jars), [], True
while header:
    n = 72 if first else 71
    out.append(("" if first else " ") + header[:n])
    header, first = header[n:], False
manifest = "Manifest-Version: 1.0\r\n" + "\r\n".join(out) + "\r\nCreated-By: Dosis build-appimage.sh\r\n\r\n"

app_dir = os.path.dirname(cfg_path)
with zipfile.ZipFile(os.path.join(app_dir, jar_name), "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr(zipfile.ZipInfo("META-INF/MANIFEST.MF", (1980, 1, 1, 0, 0, 0)), manifest)  # fixed time: reproducible

new, done = [], False
for l in lines:
    if l.startswith("app.classpath="):
        if not done:
            new.append(prefix + jar_name)
            done = True
    else:
        new.append(l)
open(cfg_path, "w", encoding="utf-8").write("\n".join(new))
print(f"launcher classpath: {len(jars)} jars -> {jar_name} (config {os.path.getsize(cfg_path)} bytes)")
