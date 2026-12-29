#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
"""Ronin sword-draw boot intro: make-ronin.py GIF WALLPAPER OUTDIR [WIDTH] [--zip PATH]
The owner's five-beat animation, cut on its clean poses, with moving rain, blade trail, name and a seamless loop.
30 fps, shown on 1260x2800."""
import argparse, io, math, os, subprocess, zipfile
from multiprocessing import get_context
import cv2, numpy as np
from PIL import Image, ImageDraw, ImageSequence
from scipy.interpolate import CubicSpline
cv2.setNumThreads(1)
ap = argparse.ArgumentParser(); ap.add_argument("gif"); ap.add_argument("wall"); ap.add_argument("out"); ap.add_argument("width", nargs="?", type=int, default=945); ap.add_argument("--zip"); ap.add_argument("--quality", type=int, default=84)
A = ap.parse_args()
W = A.width; H = W * 20 // 9; K = W / 720; tau = 2 * math.pi
ease = lambda x: (lambda c: c * c * (3 - 2 * c))(min(1.0, max(0.0, x)))
step = lambda a, b, x: (lambda c: c * c * (3 - 2 * c))(np.clip((x - a) / (b - a), 0, 1))
screen = lambda a, b: 1 - (1 - a) * (1 - np.clip(b, 0, 1))
blur = lambda m, r: cv2.GaussianBlur(m.astype(np.float32), (0, 0), r)
FLAT = np.array([5, 8, 10], np.float32) / 255
EMERALD = np.array([.16, .97, .66], np.float32); CYAN = np.array([.20, .93, .92], np.float32); STEEL = np.array([.80, 1, 1], np.float32)

G = [np.asarray(f.convert("RGB")) for f in ImageSequence.Iterator(Image.open(A.gif))]
assert len(G) == 128 and G[0].shape == (1600, 720, 3), "made for the 128-frame 720x1600 five-beat GIF"
med = lambda idx: np.median(np.stack([G[i - 1] for i in idx]), 0).astype(np.uint8)
Y, X = np.mgrid[0:1600, 0:720].astype(np.float32)
bg = med(range(11, 129, 3))
# the painted rain in the sky stands still: take it out, the edit draws rain that falls
op = cv2.GaussianBlur(cv2.morphologyEx(bg, cv2.MORPH_OPEN, np.ones((1, 13), np.uint8)), (0, 0), 3)
sk = (1 - step(230, 505, Y))[..., None]
clean = (bg * (1 - sk) + op * sk).astype(np.float32)

def plate(idx, force=None):
    """One pose without GIF grain: the still background from all frames, the figure from its own."""
    p = med(idx) if len(idx) > 1 else G[idx[0] - 1]
    p = cv2.fastNlMeansDenoisingColored(p, None, 2.2, 5, 3, 13)
    d = blur(np.abs(p.astype(np.float32) - bg).max(-1), 2.2)
    m = blur(step(5, 11, d), 1.6)
    if force is not None: m = m * (1 - blur(force.astype(np.float32), 3))
    o = clean * (1 - m[..., None]) + p * m[..., None]
    o = cv2.resize(o / 255, (W, H), interpolation=cv2.INTER_LANCZOS4)
    return np.clip(o + .55 * (o - blur(o, 1.3 * K)), 0, 1).astype(np.float32)

sky = Y < 440
CALM = plate(range(13, 20), sky); GLOW = plate(range(39, 46), sky)
POSE = {50: plate([49, 50], (X < 243) & (Y > 480) & (Y < 660)), 56: plate([56], (X < 325) & (Y < 625)), 62: plate([61, 62]), 68: plate([68]),
        76: plate([76], (X > 440) & (Y < 612)), 82: plate([82], (X > 380) & (Y < 612)), 88: plate([88], sky), 0: plate(range(114, 129), sky)}

yy, xx = np.mgrid[0:H, 0:W].astype(np.float32); u, v = xx / W, yy / H
def tattoo(p, cx, cy):
    r, g, b = p[..., 0], p[..., 1], p[..., 2]
    z = np.exp(-(((xx / K - cx) / 62) ** 4 + ((yy / K - cy) / 78) ** 4))
    m = np.clip((np.minimum(g, b) - r - .18) / .25, 0, 1) * z
    return m, blur(m, 12 * K)
T0, H0 = tattoo(GLOW, 412, 740); T1, H1 = tattoo(POSE[0], 412, 790)
EYE = np.exp(-(((xx / K - 350) / 9) ** 2 + ((yy / K - 660) / 7) ** 2))
B0, B1 = np.array([436, 889], np.float32) * K, np.array([681, 783], np.float32) * K
bd = (B1 - B0) / np.linalg.norm(B1 - B0); bn = np.array([-bd[1], bd[0]])

wall = np.asarray(Image.open(A.wall).convert("RGB").resize((W, H), Image.LANCZOS)).astype(np.float32) / 255
band = step(.775, .787, v) * (1 - step(.833, .845, v)) * step(.10, .13, u) * (1 - step(.87, .90, u))
w = np.roll(band * np.clip((wall.max(-1) - .32) / .4, 0, 1), int(.022 * H), 0)
WORD = w[..., None] * np.array([.20, .96, .62], np.float32); WGLOW = (blur(w, W * .012) * .8)[..., None] * EMERALD; UNDER = blur(w, W * .035)[..., None]
BIG = blur(w, W * .05)[..., None] * EMERALD

rng = np.random.default_rng(11)
DROPS = [(rng.uniform(-.05, 1.2) * W, rng.random(), int(rng.integers(2, 5)), rng.uniform(.018, .05) * H, rng.uniform(.18, .60)) for _ in range(190)]
RIP = [(rng.uniform(.05, .95) * W, rng.uniform(.70, .97) * H, rng.random()) for _ in range(20)]
def weather(t):
    im = Image.new("L", (W, H)); dr = ImageDraw.Draw(im); wd = max(1, round(W / 700))
    for x, ph, k, ln, al in DROPS:
        y = ((ph + k * t) % 1) * (H + 2 * ln) - ln; x2 = x - y * .10
        dr.line([x2, y, x2 - ln * .10, y + ln], fill=int(150 * al), width=wd)
    for x, y, ph in RIP:
        l = (t + ph) % 1; rx = l * .045 * W
        dr.ellipse([x - rx, y - rx * .24, x + rx, y + rx * .24], outline=int(70 * (1 - l) * min(1, l * 6)), width=wd)
    return np.asarray(im).astype(np.float32)[..., None] / 255 * np.array([.50, .86, .95], np.float32)

# the path of the blade, tip and middle, from straight up to the stance
q = [0, .34, .68, 1]
TIP = CubicSpline(q, np.array([[449, 465], [585, 535], [662, 655], [681, 783]]) * K)
MID = CubicSpline(q, np.array([[425, 560], [510, 625], [560, 720], [575, 832]]) * K)
# halfway the blade points at us and looks shorter, so its trail ends there
TIP1 = CubicSpline(q, np.array([[449, 465], [528, 515], [575, 610], [570, 731]]) * K)
MID1 = CubicSpline(q, np.array([[425, 560], [470, 600], [492, 680], [478, 782]]) * K)
def trail(s0, s1, amount, TIP=TIP, MID=MID):
    im = np.zeros((H, W), np.float32); n = 60; r = 12
    s = np.linspace(s0, s1, n + 1)
    for i in range(n):
        a, b, c, d = TIP(s[i]), TIP(s[i + 1]), MID(s[i + 1]), MID(s[i])
        for j in range(r):
            f0, f1 = (j / r) ** 1.5, ((j + 1) / r) ** 1.5
            poly = np.array([a + (d - a) * f0, b + (c - b) * f0, b + (c - b) * f1, a + (d - a) * f1])
            cv2.fillConvexPoly(im, np.round(poly * 16).astype(np.int32), float(((i + 1) / n) ** 1.6 * (1 - j / r) ** 1.8), cv2.LINE_AA, 4)
    im = np.clip(blur(im, 1.6 * K), 0, 1)
    return (im[..., None] * np.array([.55, 1, 1], np.float32) * .95 + blur(im, 14 * K)[..., None] * CYAN * .8) * amount

def lights(o, t, tat=1.0, txt=1.0, glint=None, M=None):
    m, h = M or (T1, H1)
    pulse = tat * (.12 + .60 * (.5 - .5 * math.cos(tau * t)))
    o = screen(o, (h * .9 + m * .28)[..., None] * pulse * CYAN)
    s = glint if glint is not None else (t - .30) / .42
    if 0 < s < 1:
        c = B0 + (B1 - B0) * s + bn * 7 * K * 4 * s * (1 - s)
        al = (xx - c[0]) * bd[0] + (yy - c[1]) * bd[1]; pe = (xx - c[0]) * bn[0] + (yy - c[1]) * bn[1]
        g = .8 * np.exp(-(al ** 2 / (2 * (26 * K) ** 2) + pe ** 2 / (2 * (3.2 * K) ** 2))) + .9 * np.exp(-(al ** 2 + pe ** 2) / (2 * (6 * K) ** 2))
        o = screen(o, (g * math.sin(math.pi * s) ** .5)[..., None] * STEEL)
    o = o * (1 - .60 * UNDER * min(1, txt))
    return screen(screen(o, WGLOW * txt * (1 + .18 * math.sin(tau * t))), WORD * min(1, txt))

def star(o, c, a):
    dx, dy = np.abs(xx - c[0]) / K, np.abs(yy - c[1]) / K
    g = np.exp(-(dx ** 2 + dy ** 2) / 90) + .8 * np.exp(-dx / 34 - (dy / 1.7) ** 2) + .8 * np.exp(-dy / 34 - (dx / 1.7) ** 2) + .30 * np.exp(-(dx ** 2 + dy ** 2) / 3500)
    return screen(o, (g * a)[..., None] * STEEL)

NL, N2 = 60, 10
CUT = [(38, 50), (41, 56), (44, 62), (47, 68), (54, 76), (56, 82), (59, 88), (62, 0)]   # frame each pose starts on
HIT, N0 = 56, 104
def intro(i):
    t = ((i - N0) / NL) % 1            # ends where the loop starts, rain included
    wake = ease((i - 18) / 14)
    if i < CUT[0][0]:
        o = CALM * (1 - wake) + GLOW * wake
        o = screen(o, (H0 * .9 + T0 * .25)[..., None] * CYAN * .9 * math.exp(-((i - 31) / 4.5) ** 2))
    else:
        o = POSE[[p for f, p in CUT if i >= f][-1]].copy()
    if CUT[0][0] <= i < CUT[4][0]: o = screen(o, (H0 * .35)[..., None] * CYAN)
    if i == 54: o = screen(o, trail(0, 1, .75, TIP1, MID1))
    if i == 55: o = screen(o, trail(.25, 1, .60, TIP1, MID1))
    if 56 <= i < 64: k = (i - 56) / 8; o = screen(o, trail(.10 + .80 * k, 1, (1 - k) ** 1.3))
    o = screen(o, weather(t) * .75)
    hit = i - HIT
    if hit >= 0:
        for lag, sz in ((0, 1.0), (5, .8)):
            l = (hit - lag) / 26
            if 0 < l < 1:
                for fx, fy in ((185, 1158), (500, 1150)):
                    e = np.hypot((xx / K - fx) / 1.0, (yy / K - fy) / .20)
                    o = screen(o, (np.exp(-((e - (20 + 270 * sz * l ** .7)) / 7) ** 2) * (1 - l) ** 1.5 * .55 * step(1085, 1120, yy / K))[..., None] * CYAN)
        if hit < 12: o = star(o, B1, 1.0 * (1 - hit / 12) ** 1.4)
        o = screen(o, np.full(3, .06 * math.exp(-hit / 2.0), np.float32) * CYAN)
        txt = ease((hit - 1) / 5); flare = 1.6 * math.exp(-max(0, hit - 3) / 7) * (hit > 1)
        o = screen(o, BIG * flare)
        settle = ease((i - 78) / (N0 - 78))
        o = lights(o, t, settle, txt, glint=-1 if t < .3 or i < 80 else None)
        o = screen(o, (H1 * .9 + T1 * .3)[..., None] * CYAN * (.9 * math.exp(-hit / 9)))
        o = screen(o, (EYE * .8 * math.exp(-hit / 10))[..., None] * EMERALD)
        z = 1 + .020 * math.exp(-hit / 3.5); dy = 7 * K * math.exp(-hit / 3) * math.cos(hit * 1.9)
        if z > 1.0004:
            o = cv2.warpAffine(o.astype(np.float32), np.array([[z, 0, W / 2 * (1 - z)], [0, z, H * .55 * (1 - z) + dy]], np.float32), (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)
    a = ease((i + 1) / 16); return FLAT * (1 - a) + o * a
def loop(i): t = i / NL; return lights(screen(POSE[0], weather(t) * .75), t)
def job(z):
    kind, i = z
    if kind == "part0": f = intro(i)
    elif kind == "part1": f = loop(i)
    else: a = ease((i + 1) / N2); f = loop(NL - 1) * (1 - a) + FLAT * a
    return np.uint8(np.clip(f, 0, 1) * 255 + .5)
def enc(a):
    b = io.BytesIO(); Image.fromarray(a).save(b, "WEBP", quality=A.quality, method=4); return b.getvalue()
if __name__ == "__main__":
    jobs = [("part0", i) for i in range(N0)] + [("part1", i) for i in range(NL)] + [("part2", i) for i in range(N2)]
    with get_context("fork").Pool(10) as pool:
        fr = pool.map(job, jobs, 2)
        if A.zip:
            data = pool.map(enc, fr, 2)
            def zi(name):
                z = zipfile.ZipInfo(name, (2009, 1, 1, 0, 0, 0)); z.external_attr = 0o644 << 16; return z
            with zipfile.ZipFile(A.zip, "w", zipfile.ZIP_STORED) as z:
                c = "#05080a"; z.writestr(zi("desc.txt"), f"1260 2800 30\nc 1 0 part0 {c}\nc 0 0 part1 {c}\nc 1 0 part2 {c}\n")
                for (kind, i), b in zip(jobs, data): z.writestr(zi(f"{kind}/{i:03d}.webp"), b)
    play = fr[:N0 + NL] + fr[N0:N0 + NL] + fr[N0 + NL:]
    w2, h2 = W // 2 * 2, H // 2 * 2
    ff = subprocess.Popen(["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{w2}x{h2}", "-r", "30", "-i", "-", "-c:v", "libx264", "-crf", "17", "-pix_fmt", "yuv420p", "-movflags", "+faststart", os.path.join(A.out, "sword-draw.mp4")], stdin=subprocess.PIPE)
    for f in play: ff.stdin.write(f[:h2, :w2].tobytes())
    ff.stdin.close(); assert ff.wait() == 0
    s = Image.new("RGB", (8 * 300, 2 * 660))
    for i, k in enumerate([4, 16, 30, 39, 42, 45, 50, 54, 55, 56, 58, 61, 66, 74, 103, N0 + 30]): s.paste(Image.fromarray(fr[k]).resize((292, 649), Image.LANCZOS), (i % 8 * 300 + 4, i // 8 * 660 + 5))
    s.save(os.path.join(A.out, "sword-draw-sheet.jpg"), quality=90); Image.fromarray(fr[N0 + 30]).save(os.path.join(A.out, "sword-draw-still.png"))
    diff = lambda a, b: round(float(np.abs(a.astype(int) - b.astype(int)).mean()), 2)
    print("seam", diff(fr[N0 - 1], fr[N0]), "loop wrap", diff(fr[N0 + NL - 1], fr[N0]), "normal", diff(fr[N0 + 10], fr[N0 + 11]))
