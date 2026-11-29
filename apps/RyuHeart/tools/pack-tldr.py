#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Pack an extracted tldr-pages English release (tldr-pages.en.zip) into assets/tldr/pages.tsv.

One line per page: "<name>\t<page>", newlines in the page replaced by \x1e. linux/ pages
override common/ ones. Usage: pack-tldr.py <extracted-dir> <version> <out-dir>
"""
import os, shutil, sys

src, version, out = sys.argv[1], sys.argv[2], sys.argv[3]
pages = {}
for plat in ("common", "linux"):
    d = os.path.join(src, plat)
    for f in os.listdir(d):
        if f.endswith(".md"):
            with open(os.path.join(d, f), encoding="utf-8") as fh:
                pages[f[:-3]] = fh.read()
os.makedirs(out, exist_ok=True)
with open(os.path.join(out, "pages.tsv"), "w", encoding="utf-8") as o:
    for name in sorted(pages):
        o.write(name + "\t" + pages[name].replace("\t", " ").replace("\n", "\x1e") + "\n")
with open(os.path.join(out, "VERSION"), "w") as o:
    o.write(version + "\n")
shutil.copyfile(os.path.join(src, "LICENSE.md"), os.path.join(out, "LICENSE.md"))
print(len(pages), "pages")
