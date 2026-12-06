#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
"""Pin a prebuilt recovery ramdisk's Android version / security patch props to the ROM's.

Recovery's KeyMint reports these props to the TEE. If any is higher than the ROM's, the
TEE upgrades the rollback-resistant /data metadata key and Android can never unlock /data
again (INVALID_KEY_BLOB -33, seen 2026-11-20). Prebuilt OrangeFox ships 99.87.36 / 2099-12-31.

Usage: kaeru-recovery-props.py <ramdisk.cpio> <overlay_root> <release> <spl> <vendor_spl>

Walks every concatenated newc segment like the kernel does (the last copy of a path wins),
rewrites each regular-file prop.default it finds and writes it under <overlay_root> at the
same path, so the overlay segment appended after the prebuilt ramdisk overrides it.
"""
import os
import sys

PROP_FILES = ("prop.default", "system/etc/prop.default")
RELEASE_KEYS = ("ro.build.version.release",
                "ro.build.version.release_or_codename",
                "ro.build.version.release_or_preview_display")


def last_files(data):
    out, pos = {}, 0
    while True:
        pos = data.find(b"070701", pos)
        if pos < 0:
            return out
        h = data[pos:pos + 110]
        try:
            mode, fsize, nsize = int(h[14:22], 16), int(h[54:62], 16), int(h[94:102], 16)
        except ValueError:
            pos += 6
            continue
        name = data[pos + 110:pos + 110 + nsize - 1].decode(errors="replace")
        body = (pos + 110 + nsize + 3) & ~3
        if name in PROP_FILES:
            # A later symlink or regular file replaces an earlier entry.
            out[name] = data[body:body + fsize] if mode & 0o170000 == 0o100000 else None
        pos = (body + fsize + 3) & ~3


def main():
    cpio, root, release, spl, vendor_spl = sys.argv[1:6]
    files = {n: b for n, b in last_files(open(cpio, "rb").read()).items() if b is not None}
    if not files:
        sys.exit("kaeru-recovery-props: no regular prop.default in recovery ramdisk")
    for name, body in files.items():
        lines = []
        for line in body.decode("utf-8", "replace").splitlines():
            key, sep, val = line.partition("=")
            k = key.strip()
            if sep and not k.startswith("#"):
                new = None
                if k in RELEASE_KEYS:
                    new = release
                elif k.endswith(".security_patch"):
                    new = vendor_spl if ".vendor." in k else spl
                if new is not None and val.strip() != new:
                    print(f"kaeru-recovery-props: {name}: {k} {val.strip()} -> {new}")
                    line = f"{k}={new}"
            lines.append(line)
        dst = os.path.join(root, name)
        os.makedirs(os.path.dirname(dst) or ".", exist_ok=True)
        with open(dst, "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
        os.chmod(dst, 0o644)


if __name__ == "__main__":
    main()
