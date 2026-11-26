#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Ryū KaeruOS branding generator: emblem (dragon ring, katana, dot-matrix frog) + boot animation.

    python3 make-branding.py [outdir]      (default: this directory)

Writes kaeru-emblem.svg, kaeru-emblem-{512,1024}.png, kaeru-wordmark.png and bootanimation.zip
(stored zip: desc.txt + part0 intro, part1 loop, part2 outro, 30 fps, centered on 1260x2800).
Everything is drawn from the geometry below, so it can be regenerated or tweaked.
"""
import io, math, os, sys, zipfile
from PIL import Image, ImageDraw, ImageFont

_args = [a for a in sys.argv[1:] if a != "--fast"]
OUT = _args[0] if _args else os.path.dirname(os.path.abspath(__file__))
DARK = dict(bg=(11, 15, 20), dragon=(232, 38, 26), eye=(255, 212, 0), blade=(207, 214, 220),
            edge=(255, 255, 255), hilt=(28, 28, 28), wrap=(212, 160, 23), frog=(61, 220, 132),
            feye=(11, 15, 20), text=(236, 238, 240))
SCREEN = (1260, 2800)      # FroggerPro panel
FRAME = (900, 1240)        # animation frame, centered by bootanimation
FPS = 30

# ---------------------------------------------------------------- geometry (260-unit box)
CX = CY = 130.0
R = 104.0
A0, A1, STEPS = math.radians(-200), math.radians(110), 90


def dragon_dots(progress=1.0):
    """(x, y, radius) discs along the coil, plus spikes; progress 0..1 draws from the tail."""
    dots, spikes = [], []
    upto = max(1, int(STEPS * progress))
    for k in range(upto):
        t = k / (STEPS - 1)
        a = A0 + (A1 - A0) * t
        taper = 1.0 if t < 0.92 else (1 - t) / 0.08 + 0.3
        w = 4 + 11 * math.sin(min(1, t * 1.15) * math.pi * 0.5) * taper
        dots.append((CX + R * math.cos(a), CY + R * math.sin(a), w / 2))
        if k % 5 == 2 and 0.12 < t < 0.9:
            o = R + w / 2 + 7
            b = R + w / 2 - 1
            spikes.append([(CX + b * math.cos(a - .05), CY + b * math.sin(a - .05)),
                           (CX + o * math.cos(a), CY + o * math.sin(a)),
                           (CX + b * math.cos(a + .05), CY + b * math.sin(a + .05))])
    return dots, spikes


def dragon_head():
    ha = A1 + 0.02
    hx, hy = CX + R * math.cos(ha), CY + R * math.sin(ha)
    tx, ty, nx, ny = -math.sin(ha), math.cos(ha), math.cos(ha), math.sin(ha)
    P = lambda u, v: (hx + tx * u + nx * v, hy + ty * u + ny * v)
    head = [P(-6, -10), P(30, -4), P(36, 2), P(26, 6), P(30, 12), P(-6, 11)]
    horn = [P(2, -9), P(-10, -22), P(10, -9)]
    return head, horn, P(14, -2)


def blade_points(progress=1.0, n=60):
    """Quadratic katana curve M64 196 Q128 140 206 52, drawn from the hilt."""
    pts = []
    for i in range(int(n * progress) + 1):
        t = i / n
        x = (1 - t) ** 2 * 64 + 2 * (1 - t) * t * 128 + t * t * 206
        y = (1 - t) ** 2 * 196 + 2 * (1 - t) * t * 140 + t * t * 52
        pts.append((x, y))
    return pts


def frog_dots():
    N, size = 19, 118.0
    ox, oy, st = CX - size / 2, CY - size / 2 + 14, size / 19
    out = []
    for j in range(N):
        for i in range(N):
            x, y = (i + .5) / N, (j + .5) / N
            body = (((x - .5) / .43) ** 2 + ((y - .64) / .29) ** 2 <= 1 or
                    (x - .27) ** 2 + (y - .33) ** 2 <= .155 ** 2 or (x - .73) ** 2 + (y - .33) ** 2 <= .155 ** 2)
            if not body:
                continue
            pupil = (x - .27) ** 2 + (y - .33) ** 2 <= .06 ** 2 or (x - .73) ** 2 + (y - .33) ** 2 <= .06 ** 2
            my = .70 + .5 * (x - .5) ** 2
            if not pupil and abs(y - my) < .025 and abs(x - .5) < .27:
                continue
            out.append((ox + st * (i + .5), oy + st * (j + .5), st * .4, pupil, j))
    return out


# ---------------------------------------------------------------- rendering
def mix(c, bg, a):
    return tuple(int(bg[i] + (c[i] - bg[i]) * a) for i in range(3))


def render_emblem(px, p=DARK, dragon=1.0, blade=1.0, frog=1.0, glint=None, eye_glow=1.0, alpha=1.0, bg=True):
    """Emblem at px x px. Parameters 0..1 animate each element. Supersampled 3x."""
    ss = 3
    S = px * ss / 260.0
    img = Image.new("RGBA", (px * ss, px * ss), p["bg"] + (255,) if bg else (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    col = lambda c: mix(c, p["bg"], alpha) + (255,)
    sc = lambda pt: (pt[0] * S, pt[1] * S)

    dots, spikes = dragon_dots(dragon)
    for x, y, r in dots:
        d.ellipse([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], fill=col(p["dragon"]))
    for tri in spikes:
        d.polygon([sc(q) for q in tri], fill=col(p["dragon"]))
    if dragon >= 1.0:
        head, horn, eye = dragon_head()
        d.polygon([sc(q) for q in head], fill=col(p["dragon"]))
        d.polygon([sc(q) for q in horn], fill=col(p["dragon"]))
        er = 2.6 * (1 + 0.6 * (eye_glow - 1))
        d.ellipse([(eye[0] - er) * S, (eye[1] - er) * S, (eye[0] + er) * S, (eye[1] + er) * S],
                  fill=col(mix(p["eye"], p["dragon"], min(1, eye_glow))))

    if blade > 0:
        pts = blade_points(blade)
        if len(pts) > 1:
            d.line([sc(q) for q in pts], fill=col(p["blade"]), width=int(7 * S), joint="curve")
            d.line([(x * S + 2.5 * S, y * S + 2.5 * S) for x, y in pts], fill=col(p["edge"]), width=max(1, int(1.6 * S)))
        d.line([sc((46, 214)), sc((70, 190))], fill=col(p["hilt"]), width=int(10 * S))
        for q in range(4):
            hx, hy = 49 + q * 5.5, 211 - q * 5.5
            d.line([sc((hx - 4, hy - 4)), sc((hx + 4, hy + 4))], fill=col(p["wrap"]), width=int(2 * S))
        # tsuba (guard): rotated ellipse approximated by a polygon
        g = [(73 + 11 * math.cos(u) * math.cos(-math.pi / 4) - 4.5 * math.sin(u) * math.sin(-math.pi / 4),
              187 + 11 * math.cos(u) * math.sin(-math.pi / 4) + 4.5 * math.sin(u) * math.cos(-math.pi / 4))
             for u in [i * 2 * math.pi / 24 for i in range(24)]]
        d.polygon([sc(q) for q in g], fill=col(p["wrap"]))
        if glint is not None and blade >= 1.0:
            pts = blade_points(1.0)
            gi = int(glint * (len(pts) - 1))
            for k in range(max(0, gi - 3), min(len(pts), gi + 4)):
                a = 1 - abs(k - gi) / 4
                x, y = pts[k]
                r = 3.2 * a
                d.ellipse([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], fill=col(mix((255, 255, 255), p["blade"], a)))

    fd = frog_dots()
    rows = sorted({f[4] for f in fd}, reverse=True)
    shown = rows[:max(0, int(round(len(rows) * frog)))] if frog < 1 else rows
    # Solid silhouette behind the dots so the frog stands in front of the blade.
    half = 118.0 / 19 / 2 + 0.3
    for x, y, r, pupil, j in fd:
        if j in shown:
            d.rectangle([(x - half) * S, (y - half) * S, (x + half) * S, (y + half) * S], fill=p["bg"] + (255,))
    for x, y, r, pupil, j in fd:
        if j not in shown:
            continue
        d.ellipse([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], fill=col(p["feye"] if pupil else p["frog"]))
    return img.resize((px, px), Image.LANCZOS)


def font(sz):
    for f in ("/usr/share/fonts/TTF/DejaVuSans-Bold.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
              "/usr/share/fonts/dejavu/DejaVuSans-Bold.ttf", "/usr/share/fonts/noto/NotoSans-Bold.ttf"):
        if os.path.exists(f):
            return ImageFont.truetype(f, sz)
    return ImageFont.load_default()


def wordmark(width, p=DARK, alpha=1.0, bg=True):
    h = int(width * 0.22)
    img = Image.new("RGBA", (width, h), p["bg"] + (255,) if bg else (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    f = font(int(h * 0.55))
    txt = "RYŪ KAERUOS"
    tw = d.textlength(txt, font=f)
    d.text(((width - tw) / 2, h * 0.18), txt, font=f, fill=mix(p["text"], p["bg"], alpha) + (255,))
    return img


def frame(emblem, alpha_word=0.0, p=DARK):
    f = Image.new("RGB", FRAME, p["bg"])
    e = emblem.convert("RGB")
    f.paste(e, ((FRAME[0] - e.width) // 2, 60))
    if alpha_word > 0:
        w = wordmark(FRAME[0] - 160, p, alpha_word)
        f.paste(w.convert("RGB"), (80, 60 + e.width + 40))
    return f


def ease(x):
    x = max(0.0, min(1.0, x))
    return x * x * (3 - 2 * x)


def png_bytes(im):
    b = io.BytesIO()
    im.save(b, "PNG", optimize=True)
    return b.getvalue()


def _zi(name):
    """Fixed timestamp, stored (bootanimation needs stored entries): same art -> same zip bytes,
    so publish_bootanimation() keeps the same content-named file across runs."""
    return zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))


def bootanimation(path):
    E = FRAME[0] - 60
    parts = {"part0": [], "part1": [], "part2": []}
    n0 = 48                                  # 1.6 s intro
    for i in range(n0):
        t = i / (n0 - 1)
        em = render_emblem(E, dragon=ease(t / .45), blade=ease((t - .35) / .3), frog=ease((t - .55) / .35))
        parts["part0"].append(frame(em, ease((t - .7) / .3)))
    n1 = 36                                  # 1.2 s loop: eye pulse + blade glint
    for i in range(n1):
        t = i / n1
        em = render_emblem(E, glint=t, eye_glow=1 + 0.5 * math.sin(t * 2 * math.pi) ** 2)
        parts["part1"].append(frame(em, 1.0))
    n2 = 12                                  # 0.4 s fade out
    for i in range(n2):
        a = 1 - ease((i + 1) / n2)
        parts["part2"].append(frame(render_emblem(E, alpha=a), a))
    desc = f"{FRAME[0]} {FRAME[1]} {FPS}\nc 1 0 part0\nc 0 0 part1\nc 1 0 part2\n"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:   # bootanimation needs stored entries
        z.writestr(_zi("desc.txt"), desc)
        for name, frames in parts.items():
            for k, im in enumerate(frames):
                z.writestr(_zi(f"{name}/{k:03d}.png"), png_bytes(im))
    return {k: len(v) for k, v in parts.items()}


def svg(path, p=DARK):
    h = lambda c: "#%02x%02x%02x" % c
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 260 260" width="1024" height="1024">',
         f'<rect width="260" height="260" rx="40" fill="{h(p["bg"])}"/>']
    dots, spikes = dragon_dots(1.0)
    o += [f'<circle cx="{x:.1f}" cy="{y:.1f}" r="{r:.1f}" fill="{h(p["dragon"])}"/>' for x, y, r in dots]
    o += ['<polygon points="' + " ".join(f"{x:.1f},{y:.1f}" for x, y in t) + f'" fill="{h(p["dragon"])}"/>' for t in spikes]
    head, horn, eye = dragon_head()
    for poly in (head, horn):
        o.append('<polygon points="' + " ".join(f"{x:.1f},{y:.1f}" for x, y in poly) + f'" fill="{h(p["dragon"])}"/>')
    o.append(f'<circle cx="{eye[0]:.1f}" cy="{eye[1]:.1f}" r="2.6" fill="{h(p["eye"])}"/>')
    o.append(f'<path d="M64 196 Q128 140 206 52" stroke="{h(p["blade"])}" stroke-width="7" fill="none" stroke-linecap="round"/>')
    o.append(f'<path d="M66.5 198.5 Q130.5 142.5 208.5 54.5" stroke="{h(p["edge"])}" stroke-width="1.6" fill="none"/>')
    o.append(f'<line x1="46" y1="214" x2="70" y2="190" stroke="{h(p["hilt"])}" stroke-width="10" stroke-linecap="round"/>')
    for q in range(4):
        hx, hy = 49 + q * 5.5, 211 - q * 5.5
        o.append(f'<line x1="{hx-4}" y1="{hy-4}" x2="{hx+4}" y2="{hy+4}" stroke="{h(p["wrap"])}" stroke-width="2"/>')
    o.append(f'<ellipse cx="73" cy="187" rx="11" ry="4.5" transform="rotate(-45 73 187)" fill="{h(p["wrap"])}"/>')
    half = 118.0 / 19 / 2 + 0.3
    for x, y, r, pupil, _ in frog_dots():
        o.append(f'<rect x="{x-half:.2f}" y="{y-half:.2f}" width="{2*half:.2f}" height="{2*half:.2f}" fill="{h(p["bg"])}"/>')
    for x, y, r, pupil, _ in frog_dots():
        o.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="{r:.1f}" fill="{h(p["feye"] if pupil else p["frog"])}"/>')
    o.append("</svg>")
    open(path, "w").write("\n".join(o) + "\n")


# ---------------------------------------------------------------- artwork-based assets
ART = os.path.join(os.path.dirname(os.path.abspath(__file__)), "art", "ryu-kaeruos-art-2000.jpg")
ART_BG = (5, 8, 11)                      # deep obsidian backdrop
EMBLEM_BOX = (340, 110, 1740, 1510)      # square crop around emblem: full katana + head, above "Ryū"
# Geometry measured on the 2048 px art (circle fit on the red scales, PCA on the blade).
RING_C, RING_R = (1039, 846), 605
BLADE_P0, BLADE_P1 = (715, 1136), (1557, 196)
DRAGON_EYE = (752, 1383)                 # checked visually on a crop of the head


def _with_alpha(im):
    """RGBA with one pixel at alpha 254: bootanimation decodes fully opaque frames as RGB565,
    which bands the glow; libwebp drops alpha from fully opaque images, so keep one."""
    im = im.convert("RGBA")
    im.putpixel((0, 0), ART_BG + (254,))
    return im


def _webp(im, q=88):
    b = io.BytesIO()
    _with_alpha(im).save(b, "WEBP", quality=q, method=6, exact=True)
    return b.getvalue()


BOOT_TEX = (945, 2100)      # frame size: 75% of the screen, the GPU stretches it to desc.txt's
                            # 1260x2800 (linear filter). Looping parts keep every frame as a
                            # texture: 60 x 945x2100 RGBA = 476 MB, vs 847 MB at full size.


def _full_background(art, W, H, y0, seed=11):
    """Full-screen backdrop that continues the art's own edges: edge colours stretched outward,
    blurred, fading to ART_BG away from the art, plus the art's fine grain."""
    import numpy as np
    from PIL import ImageFilter
    S = art.width
    q = 8                                            # work at 1/8 scale, it is all blur anyway
    small = np.asarray(art.resize((S // q, S // q), Image.BILINEAR)).astype(np.float32)
    top, bot = y0 // q, (H - y0 - S) // q
    ext = np.pad(small, ((top, H // q - top - small.shape[0]), (0, W // q - small.shape[1]), (0, 0)),
                 mode="edge")
    # Average each stretched edge row first (box blur along x), or its grain becomes streaks.
    ext = np.asarray(Image.fromarray(np.uint8(np.clip(ext, 0, 255))).filter(
        ImageFilter.BoxBlur(10)).filter(ImageFilter.GaussianBlur(10)).resize(
        (W, H), Image.BILINEAR)).astype(np.float32)
    yy = np.arange(H, dtype=np.float32)[:, None]
    dist = np.maximum(np.maximum(y0 - yy, yy - (y0 + S)), 0)
    fade = np.exp(-dist / (0.22 * H))[..., None]
    base = np.array(ART_BG, np.float32)
    bg = base + (ext - base) * fade
    xx = np.arange(W, dtype=np.float32)[None, :]
    vig = 1 - 0.35 * (((xx - W / 2) / (W / 2)) ** 2)[..., None] * (1 - fade)
    bg = base + (bg - base) * vig
    rng = np.random.default_rng(seed)
    grain = rng.normal(0, 2.2, (H, W)).astype(np.float32)
    grain = np.asarray(Image.fromarray(np.uint8(np.clip(grain * 10 + 128, 0, 255))).filter(
        ImageFilter.GaussianBlur(0.7))).astype(np.float32) / 10 - 12.8
    return np.clip(bg + grain[..., None] * (1 - 0.5 * fade), 0, 255) / 255.0


def art_bootanimation(path, tex=BOOT_TEX, loop_frames=60):
    """Full-screen boot animation from the artwork, in the style of the reference GIF: the art
    at full width melting into a backdrop built from its own edges, fire flickering along the
    dragon ring, embers rising off it and up the whole screen, heat glow from the bottom, a
    glint sweeping up the blade, the eye pulsing. Every effect repeats a whole number of times
    per loop, so the loop is seamless."""
    import numpy as np
    from PIL import ImageFilter
    W, H = tex
    size = W                                  # art spans the full width
    y0 = int(H * 0.45) - size // 2            # art's top edge in the frame
    sc = size / 1100.0                        # effect sizes were tuned at 1100 px
    k = size / 2048.0
    base = Image.open(ART).convert("RGB").resize((size, size), Image.LANCZOS)
    A = np.asarray(base).astype(np.float32) / 255.0
    r, g, b = A[..., 0], A[..., 1], A[..., 2]
    yy, xx = np.mgrid[0:size, 0:size].astype(np.float32)
    cx, cy, R = RING_C[0] * k, RING_C[1] * k, RING_R * k
    blur = lambda m, rad: np.asarray(Image.fromarray(np.uint8(np.clip(m, 0, 1) * 255)).filter(
        ImageFilter.GaussianBlur(rad))).astype(np.float32) / 255.0
    red = ((r > 0.59) & (g < 0.35) & (b < 0.35) & (yy < 1480 * k)).astype(np.float32)
    src = blur(np.asarray(Image.fromarray(np.uint8(red * 255)).filter(ImageFilter.MaxFilter(5))) / 255.0, 3)
    halo = blur(src, 14)
    dx, dy = xx - cx, yy - cy
    rad, th = np.hypot(dx, dy), np.arctan2(dy, dx)
    outward = np.clip((rad - R * 0.93) / (R * 0.12), 0, 1)
    tau = 2 * math.pi

    # Embers: born on the outer edge of the scales, drift out and up, fade.
    rng = np.random.default_rng(7)
    ey, ex = np.nonzero((red > 0) & (rad > R * 0.97))
    pick = rng.choice(len(ex), size=min(90, len(ex)), replace=False)
    embers = [(ex[i], ey[i], rng.random(), int(rng.integers(1, 3)), rng.uniform(1.2, 2.8), rng.uniform(-1, 1))
              for i in pick]

    p0 = np.array(BLADE_P0, np.float32) * k
    p1 = np.array(BLADE_P1, np.float32) * k
    u = (p1 - p0) / np.linalg.norm(p1 - p0)
    nrm = np.array([-u[1], u[0]], np.float32)
    eye = np.array(DRAGON_EYE, np.float32) * k

    def loop_frame(t):
        # Fire: angular flicker that drifts, and radial tongues that flow outward.
        n = 0.5 + 0.5 * (0.5 * np.sin(9 * th - tau * 2 * t + 0.08 * rad)
                         + 0.3 * np.sin(17 * th + tau * 3 * t - 0.05 * rad)
                         + 0.2 * np.sin(31 * th - tau * 4 * t))
        f = 0.5 + 0.5 * np.sin(0.09 * rad - tau * 3 * t + 3 * th)
        flame = halo * (0.12 + 0.88 * (n * f) ** 1.4) * (0.55 + 0.45 * outward)
        v = np.clip(flame * 2.0, 0, 1)
        # Mostly red, turning orange/yellow only where the flicker peaks.
        col = np.stack([v, v * (0.10 + 0.55 * v ** 2.2), v * (0.03 + 0.18 * v ** 4)], -1)
        out = 1 - (1 - A) * (1 - col * 0.75)
        # Embers.
        layer = Image.new("RGB", (size, size))
        d = ImageDraw.Draw(layer)
        for x0, y0, ph, rate, sz, sway in embers:
            life = (t * rate + ph) % 1.0
            ox, oy = (x0 - cx), (y0 - cy)
            L = math.hypot(ox, oy) or 1
            x = x0 + ox / L * life * 55 * k * 2 + sway * 10 * math.sin(tau * life)
            y = y0 + oy / L * life * 55 * k * 2 - life * 130 * k * 2
            a = math.sin(math.pi * life) ** 1.5
            c = (int(255 * a), int(150 * a), int(40 * a))
            d.ellipse([x - sz, y - sz, x + sz, y + sz], fill=c)
        E = np.asarray(layer.filter(ImageFilter.GaussianBlur(1.1))).astype(np.float32) / 255.0
        out = 1 - (1 - out) * (1 - E)
        # Blade glint: one sweep hilt -> tip in the first 55% of the loop.
        if t < 0.55:
            s = t / 0.55
            P = p0 + (p1 - p0) * s
            al = (xx - P[0]) * u[0] + (yy - P[1]) * u[1]
            pe = (xx - P[0]) * nrm[0] + (yy - P[1]) * nrm[1]
            gl = np.exp(-(al ** 2 / (2 * (26.0 * sc) ** 2) + pe ** 2 / (2 * (4.0 * sc) ** 2))) * 0.9 \
                + np.exp(-((xx - P[0]) ** 2 + (yy - P[1]) ** 2) / (2 * (8.0 * sc) ** 2))
            gl *= math.sin(math.pi * s) ** 0.5
            out = 1 - (1 - out) * (1 - np.clip(gl, 0, 1)[..., None])
        # Dragon eye pulse.
        e = 0.5 + 0.5 * math.sin(tau * 2 * t)
        eg = np.exp(-((xx - eye[0]) ** 2 + (yy - eye[1]) ** 2) / (2 * (11.0 * sc) ** 2)) * e * 0.85
        out = 1 - (1 - out) * (1 - eg[..., None] * np.array([1.0, 0.75, 0.2], np.float32))
        return Image.fromarray(np.uint8(np.clip(out, 0, 1) * 255))

    # ---- full-screen composition
    BG = _full_background(base, W, H, y0)
    feather = int(size * 0.09)                       # soften the art's top and bottom edges
    m = np.ones(size, np.float32)
    ramp = np.linspace(0, 1, feather, dtype=np.float32)
    ramp = ramp * ramp * (3 - 2 * ramp)
    m[:feather], m[-feather:] = ramp, ramp[::-1]
    M = m[:, None, None]
    Y = np.arange(H, dtype=np.float32)[:, None]
    X = np.arange(W, dtype=np.float32)[None, :]
    heat_y = np.exp(-(H - Y) / (0.15 * H))           # glow rising from the bottom edge
    def smooth_noise(rng, h, w, sy, sx):            # periodic gaussian noise, std 1
        f = np.fft.fft2(rng.normal(size=(h, w)))
        ky, kx = np.fft.fftfreq(h)[:, None], np.fft.fftfreq(w)[None, :]
        r = np.real(np.fft.ifft2(f * np.exp(-2 * math.pi ** 2 * ((ky * sy) ** 2 + (kx * sx) ** 2))))
        return (r / r.std()).astype(np.float32)
    hrng = np.random.default_rng(31)
    HA = smooth_noise(hrng, H // 12, W // 12, 4.0, 2.0)
    HB = smooth_noise(hrng, H // 12, W // 12, 4.0, 2.0)
    wrng = np.random.default_rng(23)                 # embers over the whole screen
    sparks = [(wrng.uniform(0, W), wrng.uniform(0.30 * H, 1.02 * H), wrng.random(),
               int(wrng.integers(1, 3)), wrng.uniform(1.1, 2.8) * sc, wrng.uniform(-1, 1),
               wrng.uniform(0.18, 0.38) * H) for _ in range(130)]

    def compose(art_im, t, amount=1.0, scale=1.0):
        out = BG.copy()
        a = np.asarray(art_im).astype(np.float32) / 255.0
        mm = M
        if scale != 1.0:                             # intro zoom: shrink art + mask together
            s2 = int(size * scale)
            a = np.asarray(art_im.resize((s2, s2), Image.LANCZOS)).astype(np.float32) / 255.0
            mm = np.asarray(Image.fromarray(np.uint8(np.repeat(m[:, None], size, 1) * 255)).resize(
                (s2, s2), Image.BILINEAR)).astype(np.float32)[..., None] / 255.0
            pad = (size - s2) // 2
            reg = out[y0 + pad:y0 + pad + s2, pad:pad + s2]
            out[y0 + pad:y0 + pad + s2, pad:pad + s2] = reg * (1 - mm) + a * mm
        else:
            reg = out[y0:y0 + size]
            out[y0:y0 + size] = reg * (1 - mm) + a * mm
        tau = 2 * math.pi
        # Heat: smooth noise that "boils" (A cos + B sin loops seamlessly), tall like flames.
        n = HA * math.cos(tau * t) + HB * math.sin(tau * t)
        fl = 0.62 + 0.38 * np.clip(np.asarray(Image.fromarray(n, "F").resize(
            (W, H), Image.BILINEAR)) / 1.8, -1, 1)
        heat = (heat_y * fl * 0.30 * amount)[..., None] * np.array([1.0, 0.30, 0.06], np.float32)
        out = 1 - (1 - out) * (1 - heat)
        layer = Image.new("RGB", (W, H))
        d = ImageDraw.Draw(layer)
        for x0, ys, ph, rate, sz, sway, rise in sparks:
            life = (t * rate + ph) % 1.0
            x = x0 + sway * 14 * sc * math.sin(tau * life)
            y = ys - life * rise
            al = (math.sin(math.pi * life) ** 1.5) * amount * (0.45 + 0.55 * min(1.0, y / H + 0.3))
            d.ellipse([x - sz, y - sz, x + sz, y + sz],
                      fill=(int(255 * al), int(140 * al), int(35 * al)))
        E = np.asarray(layer.filter(ImageFilter.GaussianBlur(1.0))).astype(np.float32) / 255.0
        out = 1 - (1 - out) * (1 - E)
        return Image.fromarray(np.uint8(np.clip(out, 0, 1) * 255))

    art_loop = [loop_frame(i / loop_frames) for i in range(loop_frames)]
    loop = [compose(im, i / loop_frames) for i, im in enumerate(art_loop)]
    flat = Image.new("RGB", (W, H), ART_BG)
    parts = {"part0": [], "part1": loop, "part2": []}
    n0 = 36                                  # 1.2 s: fade in and settle onto loop frame 0
    for i in range(n0):
        t = ease(i / (n0 - 1))
        parts["part0"].append(Image.blend(flat, compose(art_loop[0], 0.0, t, 0.92 + 0.08 * t), t))
    for i in range(10):                      # 0.33 s fade out
        parts["part2"].append(Image.blend(loop[-1], flat, ease((i + 1) / 10)))
    c = "#%02x%02x%02x" % ART_BG
    # desc.txt carries the screen size; bootanimation stretches the 75% frames to it.
    desc = f"{SCREEN[0]} {SCREEN[1]} {FPS}\nc 1 0 part0 {c}\nc 0 0 part1 {c}\nc 1 0 part2 {c}\n"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:
        z.writestr(_zi("desc.txt"), desc)
        for name, frames in parts.items():
            for k2, im in enumerate(frames):
                z.writestr(_zi(f"{name}/{k2:03d}.webp"), _webp(im))
    return {k3: len(v) for k3, v in parts.items()}


def _crush_art_backdrop(rgb_arr, floor=0.145, ceil=0.28):
    """Smoothly pull the artwork's faint dark-navy square card down into ART_BG while leaving
    red scales, green LED frog dots, silver katana sheen and neon text untouched."""
    import numpy as np
    a = rgb_arr.astype(np.float32) / 255.0
    mx = a.max(axis=-1)
    mn = a.min(axis=-1)
    sat = (mx - mn) / np.maximum(mx, 1e-4)
    # Only affect dark, low-saturation background pixels (the subtle navy box around the art).
    bg_score = np.clip((mx - floor) / (ceil - floor), 0.0, 1.0)
    sat_keep = np.clip((sat - 0.24) / 0.28, 0.0, 1.0) * np.clip((mx - 0.08) / 0.12, 0.0, 1.0)
    keep = np.maximum(bg_score * bg_score * (3 - 2 * bg_score), sat_keep)
    base = np.array(ART_BG, np.float32) / 255.0
    return base + (a - base) * keep[..., None]


def art_wallpaper(path, w=1260, h=2800):
    """Polished full-screen Ryū KaeruOS wallpaper: seamless obsidian backdrop (no visible square
    border), crisp 4:4:4 red/green neon art, subtle crimson ring halo, warm lower forge glow,
    and sparse bokeh embers while keeping top (clock) and bottom (dock) dark and legible."""
    import numpy as np
    from PIL import ImageFilter
    art_im = Image.open(ART).convert("RGB").resize((w, w), Image.LANCZOS)
    A = _crush_art_backdrop(np.asarray(art_im))
    y0 = int(h * 0.48) - w // 2
    base = np.array(ART_BG, np.float32) / 255.0
    out = np.broadcast_to(base, (h, w, 3)).copy()

    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    # Subtle deep ambient halo behind the dragon ring + gentle crimson forge glow from the bottom.
    rcx = RING_C[0] * (w / 2048.0)
    rcy = y0 + RING_C[1] * (w / 2048.0)
    rr = np.hypot((xx - rcx) / (w * 0.56), (yy - rcy) / (w * 0.56))
    ring_glow = np.exp(-rr * rr * 1.45)[..., None] * np.array([0.085, 0.022, 0.018], np.float32)
    frog_glow = np.exp(-((xx - rcx) ** 2 + (yy - (rcy + w * 0.03)) ** 2) / (2 * (w * 0.20) ** 2))[..., None] * \
        np.array([0.010, 0.048, 0.026], np.float32)
    bottom_heat = (np.exp(-(h - yy) / (0.14 * h)) * (0.65 + 0.35 * np.exp(-((xx - w * 0.5) / (w * 0.45)) ** 2)))[..., None] * \
        np.array([0.14, 0.032, 0.008], np.float32)
    out = 1 - (1 - out) * (1 - ring_glow) * (1 - frog_glow) * (1 - bottom_heat)

    # Feather all 4 edges of the square art smoothly so zero seam can ever appear.
    fe = int(w * 0.11)
    ramp = np.linspace(0, 1, fe, dtype=np.float32)
    ramp = ramp * ramp * (3 - 2 * ramp)
    my = np.ones(w, np.float32)
    my[:fe], my[-fe:] = ramp, ramp[::-1]
    mx = np.ones(w, np.float32)
    fx = int(w * 0.05)
    rx = np.linspace(0, 1, fx, dtype=np.float32)
    rx = rx * rx * (3 - 2 * rx)
    mx[:fx], mx[-fx:] = rx, rx[::-1]
    M = (my[:, None] * mx[None, :])[..., None]

    # Blend the crushed art onto the obsidian atmosphere with screen-like lift for glows.
    reg = out[y0:y0 + w]
    art_diff = np.clip(A - base, 0.0, 1.0)
    out[y0:y0 + w] = np.clip(reg + art_diff * M, 0.0, 1.0)

    # Tasteful sparse embers drifting around the dragon ring and lower third (none over top clock).
    rng = np.random.default_rng(42)
    ember_layer = Image.new("RGB", (w, h))
    ed = ImageDraw.Draw(ember_layer)
    for _ in range(42):
        ex = float(rng.uniform(w * 0.06, w * 0.94))
        ey = float(rng.uniform(h * 0.32, h * 0.96))
        # Avoid crowding right on top of the frog or wordmark text.
        if abs(ex - w * 0.5) < w * 0.34 and (y0 + w * 0.25) < ey < (y0 + w * 0.92):
            continue
        sz = float(rng.uniform(1.4, 3.8))
        br = float(rng.uniform(0.35, 0.95))
        c = (int(255 * br), int((110 + 70 * rng.random()) * br), int(25 * br))
        ed.ellipse([ex - sz, ey - sz, ex + sz, ey + sz], fill=c)
    E_sharp = np.asarray(ember_layer.filter(ImageFilter.GaussianBlur(1.2))).astype(np.float32) / 255.0
    E_glow = np.asarray(ember_layer.filter(ImageFilter.GaussianBlur(5.5))).astype(np.float32) / 255.0
    out = 1 - (1 - out) * (1 - np.clip(E_sharp * 0.95 + E_glow * 0.45, 0.0, 1.0))

    # Subtle OLED anti-banding grain.
    grain = rng.normal(0, 1.4, (h, w)).astype(np.float32)
    out = np.clip(out * 255.0 + grain[..., None], 0, 255)
    Image.fromarray(np.uint8(out)).save(path, "JPEG", quality=95, subsampling=0, optimize=True)


def _emblem_rgba(px):
    """Extract the Ryū KaeruOS emblem on clean transparency (no square box or grey disc,
    preserving full katana tip, hilt, dragon head, and glowing frog)."""
    import numpy as np
    from PIL import ImageFilter
    crop = Image.open(ART).convert("RGB").crop(EMBLEM_BOX).resize((px, px), Image.LANCZOS)
    A = _crush_art_backdrop(np.asarray(crop), floor=0.145, ceil=0.28)
    base = np.array(ART_BG, np.float32) / 255.0
    # Smooth alpha from color/luminance distance above ART_BG so dark backdrop becomes transparent.
    diff = np.linalg.norm(A - base, axis=-1)
    alpha = np.clip((diff - 0.015) / 0.11, 0.0, 1.0)
    alpha = alpha * alpha * (3 - 2 * alpha)
    # Gentle edge feather only in the outermost 4% square margin (keeps katana tip & hilt intact).
    fe = max(2, int(px * 0.04))
    r = np.linspace(0, 1, fe, dtype=np.float32)
    r = r * r * (3 - 2 * r)
    edge = np.ones(px, np.float32)
    edge[:fe], edge[-fe:] = r, r[::-1]
    alpha = alpha * (edge[:, None] * edge[None, :])
    alpha = np.asarray(Image.fromarray(np.uint8(np.clip(alpha, 0, 1) * 255)).filter(
        ImageFilter.GaussianBlur(0.6))).astype(np.float32) / 255.0
    rgba = np.dstack([np.uint8(np.clip(A * 255.0, 0, 255)), np.uint8(np.clip(alpha * 255.0, 0, 255))])
    return Image.fromarray(rgba, "RGBA")


def _monochrome_icon(px=432):
    """Crisp single-color adaptive monochrome layer for Android 13+ Material You Themed Icons."""
    ss = 3
    S = px * ss
    # Safe zone is 66% (center 285px in 432px canvas); render geometric emblem into 276px centered.
    inner_px = int(round(px * 0.64))
    mono_p = dict(bg=(0, 0, 0), dragon=(255, 255, 255), eye=(0, 0, 0), blade=(255, 255, 255),
                  edge=(255, 255, 255), hilt=(255, 255, 255), wrap=(255, 255, 255),
                  frog=(255, 255, 255), feye=(0, 0, 0), text=(255, 255, 255))
    em = render_emblem(inner_px, p=mono_p, bg=False).convert("RGBA")
    # Convert luminance to clean white-with-alpha so the frog's eye cutouts stay transparent.
    import numpy as np
    arr = np.asarray(em).astype(np.float32)
    lum = (arr[..., 0] * 0.299 + arr[..., 1] * 0.587 + arr[..., 2] * 0.114) * (arr[..., 3] / 255.0)
    out_arr = np.zeros_like(arr, dtype=np.uint8)
    out_arr[..., 0] = 255
    out_arr[..., 1] = 255
    out_arr[..., 2] = 255
    out_arr[..., 3] = np.uint8(np.clip(lum, 0, 255))
    canvas = Image.new("RGBA", (px, px), (0, 0, 0, 0))
    off = (px - inner_px) // 2
    canvas.paste(Image.fromarray(out_arr, "RGBA"), (off, off))
    return canvas


def art_icons(outdir):
    """Adaptive launcher icon (foreground + monochrome) and legacy multi-density icons."""
    # Adaptive foreground (432x432 xxxhdpi): emblem centered cleanly inside the 66% safe zone.
    fg = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
    inner = _emblem_rgba(304)
    fg.alpha_composite(inner, (64, 64))
    os.makedirs(os.path.join(outdir, "mipmap-xxxhdpi"), exist_ok=True)
    fg.save(os.path.join(outdir, "mipmap-xxxhdpi", "ic_launcher_foreground.png"), optimize=True)
    _monochrome_icon(432).save(os.path.join(outdir, "mipmap-xxxhdpi", "ic_launcher_monochrome.png"), optimize=True)

    # Legacy icons across standard densities on obsidian + subtle crimson glow backdrop.
    import numpy as np
    base_sz = 192
    yy, xx = np.mgrid[0:base_sz, 0:base_sz].astype(np.float32)
    rr = np.hypot((xx - base_sz / 2) / (base_sz / 2), (yy - base_sz / 2) / (base_sz / 2))
    bg = np.broadcast_to(np.array(ART_BG, np.float32) / 255.0, (base_sz, base_sz, 3)).copy()
    bg += np.exp(-rr * rr * 2.2)[..., None] * np.array([0.07, 0.025, 0.02], np.float32)
    legacy_hi = Image.fromarray(np.uint8(np.clip(bg * 255, 0, 255)), "RGB").convert("RGBA")
    legacy_hi.alpha_composite(_emblem_rgba(178), (7, 7))
    legacy_hi = legacy_hi.convert("RGB")
    for dens, sz in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        d = os.path.join(outdir, f"mipmap-{dens}")
        os.makedirs(d, exist_ok=True)
        im = legacy_hi if sz == base_sz else legacy_hi.resize((sz, sz), Image.LANCZOS)
        im.save(os.path.join(d, "ic_launcher.png"), optimize=True)


AERA_SPLASH_SIZE = 880


def aera_splash(path, size=AERA_SPLASH_SIZE):
    """The artwork as an LVGL ARGB8888 C array for AERA recovery's boot splash
    (aeraui/scenes/boot_scene.cpp, patches/aera/0004). LVGL stores ARGB8888 as B, G, R, A."""
    import numpy as np
    im = Image.open(ART).convert("RGBA").resize((size, size), Image.LANCZOS)
    a = np.asarray(im)
    bgra = a[..., [2, 1, 0, 3]].reshape(-1).tobytes()
    with open(path, "w") as f:
        f.write("// Generated by device/nothing/FroggerPro/branding/make-branding.py (aera_splash).\n")
        f.write(f"// {size}x{size} ARGB8888 (B,G,R,A) Ryu KaeruOS splash for AERA recovery.\n")
        f.write("static const unsigned char _ryu_kaeruos_splash_raw[] = {\n")
        for i in range(0, len(bgra), 32):
            f.write(",".join("0x%02x" % c for c in bgra[i:i + 32]) + ",\n")
        f.write("};\n")
    return len(bgra)


def publish_bootanimation(path):
    """Copy bootanimation.zip to bootanimation-<sha256[:12]>.zip and drop older copies.

    vendor/lineage/bootanimation copies TARGET_BOOTANIMATION by a raw path without declaring it
    as an input, so the build only reruns that step when the path changes. A content-named file
    makes every new animation a new path (BoardConfig.mk picks it up with $(wildcard)).
    """
    import glob, hashlib, shutil
    with open(path, "rb") as f:
        digest = hashlib.sha256(f.read()).hexdigest()[:12]
    named = os.path.join(os.path.dirname(path), f"bootanimation-{digest}.zip")
    for old in glob.glob(os.path.join(os.path.dirname(path), "bootanimation-*.zip")):
        if old != named:
            os.remove(old)
    os.replace(path, named)
    return named


if __name__ == "__main__":
    fast = "--fast" in sys.argv
    args = [a for a in sys.argv[1:] if a != "--fast"]
    if args:
        OUT = args[0]
    os.makedirs(OUT, exist_ok=True)
    svg(os.path.join(OUT, "kaeru-emblem.svg"))
    for s in (512, 1024):
        render_emblem(s).save(os.path.join(OUT, f"kaeru-emblem-{s}.png"), optimize=True)
    wordmark(1600).save(os.path.join(OUT, "kaeru-wordmark.png"), optimize=True)
    if os.path.exists(ART):
        if not fast:
            counts = art_bootanimation(os.path.join(OUT, "bootanimation.zip"))
        art_wallpaper(os.path.join(OUT, "kaeru-wallpaper-1260x2800.jpg"))
        here = os.path.dirname(os.path.abspath(__file__))
        ov = os.path.join(here, "..", "overlay", "FroggerFrameworkOverlay", "res")
        app_res = os.path.join(here, "..", "apps", "FroggerChroots", "res")
        if OUT == here and os.path.isdir(ov):
            import shutil                    # the ROM's default wallpaper (all densities)
            for dens in ("nodpi", "xxhdpi", "xxxhdpi"):
                shutil.copyfile(os.path.join(OUT, "kaeru-wallpaper-1260x2800.jpg"),
                                os.path.join(ov, f"drawable-{dens}", "default_wallpaper.jpg"))
        art_icons(os.path.join(OUT, "icons"))
        if OUT == here and os.path.isdir(app_res):
            import shutil
            for dens in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
                src_d = os.path.join(OUT, "icons", f"mipmap-{dens}")
                dst_d = os.path.join(app_res, f"mipmap-{dens}")
                os.makedirs(dst_d, exist_ok=True)
                for fn in os.listdir(src_d):
                    shutil.copyfile(os.path.join(src_d, fn), os.path.join(dst_d, fn))
        if not fast:
            os.makedirs(os.path.join(OUT, "aera"), exist_ok=True)
            aera_splash(os.path.join(OUT, "aera", "ryu_kaeruos_splash.inc"))
        print("artwork:", ART)
    else:
        if not fast:
            counts = bootanimation(os.path.join(OUT, "bootanimation.zip"))
    if not fast:
        print("frames:", counts, "->", publish_bootanimation(os.path.join(OUT, "bootanimation.zip")))
    else:
        print("fast mode: regenerated wallpaper, icons, emblem & wordmark")
