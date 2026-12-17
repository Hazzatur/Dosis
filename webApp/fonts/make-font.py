#!/usr/bin/env python3
"""Builds the web app's bundled font: Noto Sans (Regular, Medium, Bold) subset to Latin + the symbols Dosis shows,
with the few symbols Noto Sans lacks (≥ ≤ ▲ ▼ → ↔ ♥ …) merged in from Noto Sans Math. Both fonts: SIL OFL 1.1
(see webApp/src/wasmJsMain/resources/fonts/OFL.txt). Needs fontTools; reads the system's noto-fonts package.

Usage: python3 webApp/fonts/make-font.py [/usr/share/fonts/noto]  -> webApp/src/wasmJsMain/resources/fonts/*.ttf
Rerun only when the character set changes (the output is committed, so builds never need fontTools).
"""
import os
import sys
import tempfile

from fontTools import subset
from fontTools.merge import Merger
from fontTools.ttLib import TTFont

SRC = sys.argv[1] if len(sys.argv) > 1 else "/usr/share/fonts/noto"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "wasmJsMain", "resources", "fonts")

LATIN = (
    list(range(0x20, 0x7F)) + list(range(0xA0, 0x180))  # Basic Latin, Latin-1, Latin Extended-A
    + list(range(0x2010, 0x203B))  # dashes, quotes, bullet, ellipsis, per mille, guillemets
    + list(range(0x2070, 0x20A0))  # superscripts and subscripts (₂)
    + [0x20AC, 0x2122, 0x2212, 0x00D7, 0x00F7, 0x2116]
)
# Missing from Noto Sans: taken from Noto Sans Math.
SYMBOLS = [0x2190, 0x2191, 0x2192, 0x2193, 0x2194, 0x2264, 0x2265, 0x2248, 0x2260,
           0x25B2, 0x25B3, 0x25BC, 0x25BD, 0x25CF, 0x25CB, 0x2665, 0x2713, 0x2715]


def sub(path, unicodes, layout=True):
    f = TTFont(path)
    have = set(f.getBestCmap())
    opts = subset.Options()
    opts.layout_features = ["kern", "liga", "ccmp", "locl", "mark", "mkmk"] if layout else []
    opts.name_IDs = ["*"]
    opts.hinting = False
    opts.drop_tables += ["MATH", "DSIG"]
    s = subset.Subsetter(opts)
    s.populate(unicodes=[u for u in unicodes if u in have])
    s.subset(f)
    return f


def main():
    os.makedirs(OUT, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        sym = sub(os.path.join(SRC, "NotoSansMath-Regular.ttf"), SYMBOLS, layout=False)
        for t in ("GSUB", "GPOS", "GDEF"):
            if t in sym:
                del sym[t]
        sym_path = os.path.join(tmp, "sym.ttf")
        sym.save(sym_path)
        for weight in ("Regular", "Medium", "Bold"):
            base = sub(os.path.join(SRC, f"NotoSans-{weight}.ttf"), LATIN)
            have = set(base.getBestCmap())
            base_path = os.path.join(tmp, f"base-{weight}.ttf")
            base.save(base_path)
            merged = Merger().merge([base_path, sym_path])
            cmap = merged.getBestCmap()
            missing = [hex(u) for u in SYMBOLS + LATIN if u in have and u not in cmap]
            assert not missing, missing
            for ch in "₂°·≥≤▲▼→↔−♥½±×¿¡ñÁ“”…–—•":
                assert ord(ch) in cmap, f"{weight}: {ch} missing"
            dst = os.path.join(OUT, f"DosisSans-{weight}.ttf")
            merged.save(dst)
            print(dst, os.path.getsize(dst))


if __name__ == "__main__":
    main()
