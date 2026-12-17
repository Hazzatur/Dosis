#!/usr/bin/env python3
"""Writes ui/src/commonMain/kotlin/com/hazzatur/dosis/ui/icons/DosisIcons.kt from the Material icon sources.

Usage: scripts/gen-icons.py <dir with unzipped material-icons-{core,extended}-android 1.7.8 sources jars as core/ and
ext/> Filled.Add AutoMirrored.Filled.Undo ...
Sources: https://dl.google.com/android/maven2/androidx/compose/material/material-icons-core-android/1.7.8/
(Apache-2.0). Copying the path data keeps the 37 MB material-icons-extended artifact out of desktop and web.
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "ui/src/commonMain/kotlin/com/hazzatur/dosis/ui/icons/DosisIcons.kt")
SUB = {"Filled": "filled", "AutoMirrored.Filled": "automirrored/filled"}


def find(src, kind, name):
    for base in ("core", "ext"):
        p = os.path.join(src, base, "commonMain/androidx/compose/material/icons", SUB[kind], name + ".kt")
        if os.path.exists(p):
            return p
    sys.exit(f"missing {kind}.{name}")


def body(path, kind, name):
    t = open(path).read()
    m = re.search(r'materialIcon\(name = "([^"]+)"(,\s*autoMirror\s*=\s*true)?\) \{\n(.*?)\n        \}\n        return', t, re.S)
    if not m or m.group(1) != f"{kind}.{name}":
        sys.exit("cannot parse " + path)
    lines = [l[4:] if l.startswith("    ") else l for l in m.group(3).split("\n")]
    return m.group(2) is not None, lines


HEADER = '''/*
 * Copyright 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Path data copied unchanged from androidx.compose.material:material-icons-core / -extended 1.7.8 (Material Icons,
 * Apache-2.0) by scripts/gen-icons.py, so :ui does not need the 37 MB material-icons-extended artifact.
 */

package com.hazzatur.dosis.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The Material icons Dosis uses: `DosisIcons.Filled.Add` replaces `Icons.Filled.Add`. */
object DosisIcons {
'''

FOOTER = '''
private const val MATERIAL_ICON_SIZE = 24f

private inline fun materialIcon(
    name: String,
    autoMirror: Boolean = false,
    block: ImageVector.Builder.() -> ImageVector.Builder,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = MATERIAL_ICON_SIZE.dp,
    defaultHeight = MATERIAL_ICON_SIZE.dp,
    viewportWidth = MATERIAL_ICON_SIZE,
    viewportHeight = MATERIAL_ICON_SIZE,
    autoMirror = autoMirror,
).block().build()

private inline fun ImageVector.Builder.materialPath(
    fillAlpha: Float = 1f,
    strokeAlpha: Float = 1f,
    pathFillType: PathFillType = PathFillType.NonZero,
    pathBuilder: PathBuilder.() -> Unit,
) = path(
    fill = SolidColor(Color.Black),
    fillAlpha = fillAlpha,
    stroke = null,
    strokeAlpha = strokeAlpha,
    strokeLineWidth = 1f,
    strokeLineCap = StrokeCap.Butt,
    strokeLineJoin = StrokeJoin.Bevel,
    strokeLineMiter = 1f,
    pathFillType = pathFillType,
    pathBuilder = pathBuilder,
)
'''


def main():
    src, names = sys.argv[1], sys.argv[2:]
    groups = {"Filled": [], "AutoMirrored.Filled": []}
    for full in names:
        kind, name = full.removeprefix("Icons.").rsplit(".", 1)
        groups[kind].append(name)
    out = [HEADER]

    def emit(kind, indent):
        for name in sorted(set(groups[kind])):
            mirror, lines = body(find(src, kind, name), kind, name)
            b = "\n".join((indent + l) if l.strip() else l for l in lines)
            flag = ", autoMirror = true" if mirror else ""
            out.append(f'{indent}val {name}: ImageVector by lazy {{\n{indent}    materialIcon(name = "{kind}.{name}"{flag}) {{\n'
                       f"{b}\n{indent}    }}\n{indent}}}\n\n")

    out.append("    object Filled {\n")
    emit("Filled", "        ")
    out.append("    }\n\n    object AutoMirrored {\n        object Filled {\n")
    emit("AutoMirrored.Filled", "            ")
    out.append("        }\n    }\n}\n")
    out.append(FOOTER)
    text = "".join(out).replace("\n\n    }", "\n    }").replace("\n\n        }", "\n        }")
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    open(OUT, "w").write(text)
    print(f"gen-icons: {sum(len(set(v)) for v in groups.values())} icons")


if __name__ == "__main__":
    main()
