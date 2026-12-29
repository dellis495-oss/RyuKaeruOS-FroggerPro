#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
"""Makes home.png, the ronin behind the home screen, from the wide ronin artwork (1672x941).

Usage: make-home-art.py ronin-art.png home.png
"""
import sys

from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

W, BG = 1260, (8, 8, 11)
art = Image.open(sys.argv[1]).convert("RGB").crop((505, 0, 1385, 941))
art = art.resize((W, int(941 * W / 880)), Image.LANCZOS)
hide = Image.new("L", art.size, 0)  # the ROM name was cut off here
ImageDraw.Draw(hide).rectangle((960, 1170, W + 90, 1450), fill=255)
art.paste((5, 9, 10), (0, 0), hide.filter(ImageFilter.GaussianBlur(38)))
r, g, b = art.split()  # teal glow to emerald, blacks to obsidian
art = Image.merge("RGB", (r, g.point(lambda v: int(v * .97)), Image.blend(b, r, .42)))
art = ImageEnhance.Brightness(art).enhance(.95)
mask = Image.new("L", art.size, 255)
draw, h = ImageDraw.Draw(mask), art.size[1]
for y in range(h):
    v = 255 if y < h - 420 else int(255 * (h - y) / 420)
    if y < 130:
        v = int(v * (.35 + .65 * y / 130))
    draw.line((0, y, W, y), fill=v)
out = Image.new("RGB", art.size, BG)
out.paste(art, (0, 0), mask)
out.save(sys.argv[2], optimize=True)
