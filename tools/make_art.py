"""Original sample artwork for the UI screenshot walkthrough (no real titles or brands).

Usage: python make_art.py OUT_DIR
"""
import math
import os
import random
import sys

import cairo

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)

SERIF = "Noto Serif CJK SC"
SANS = "Noto Sans CJK SC"


def hexc(h, a=1.0):
    h = h.lstrip("#")
    return (int(h[0:2], 16) / 255, int(h[2:4], 16) / 255, int(h[4:6], 16) / 255, a)


def lin(ctx, x0, y0, x1, y1, stops):
    g = cairo.LinearGradient(x0, y0, x1, y1)
    for off, col in stops:
        g.add_color_stop_rgba(off, *col)
    return g


def rad(ctx, cx, cy, r, stops):
    g = cairo.RadialGradient(cx, cy, 0, cx, cy, r)
    for off, col in stops:
        g.add_color_stop_rgba(off, *col)
    return g


def ridge(ctx, w, h, base, amp, seed, color, freq=1.0):
    rnd = random.Random(seed)
    phases = [rnd.uniform(0, 6.28) for _ in range(4)]
    ctx.move_to(0, h)
    steps = 120
    for i in range(steps + 1):
        x = w * i / steps
        t = i / steps * freq
        y = base
        y -= amp * 0.55 * math.sin(t * 5.1 + phases[0])
        y -= amp * 0.30 * math.sin(t * 11.3 + phases[1])
        y -= amp * 0.15 * abs(math.sin(t * 23.7 + phases[2]))
        ctx.line_to(x, y)
    ctx.line_to(w, h)
    ctx.close_path()
    ctx.set_source_rgba(*color)
    ctx.fill()


def stars(ctx, w, h, n, seed, max_y=1.0, alpha=0.9):
    rnd = random.Random(seed)
    for _ in range(n):
        x, y = rnd.uniform(0, w), rnd.uniform(0, h * max_y)
        r = rnd.choice([0.6, 0.8, 1.0, 1.4]) * w / 900
        ctx.set_source_rgba(1, 1, 1, rnd.uniform(0.3, alpha))
        ctx.arc(x, y, r, 0, 6.283)
        ctx.fill()


# ---- scenes -----------------------------------------------------------------------------

def scene_mountains(ctx, w, h, sky, sun, layers, seed):
    ctx.set_source(lin(ctx, 0, 0, 0, h, [(0, hexc(sky[0])), (0.65, hexc(sky[1])), (1, hexc(sky[2]))]))
    ctx.paint()
    sx, sy = w * 0.68, h * 0.42
    ctx.set_source(rad(ctx, sx, sy, w * 0.45, [(0, hexc(sun, 0.55)), (1, hexc(sun, 0))]))
    ctx.paint()
    ctx.set_source_rgba(*hexc(sun, 0.95))
    ctx.arc(sx, sy, w * 0.07, 0, 6.283)
    ctx.fill()
    n = len(layers)
    for i, col in enumerate(layers):
        base = h * (0.52 + i * 0.12)
        ridge(ctx, w, h, base, h * (0.22 - i * 0.025), seed + i, hexc(col), freq=1.0 + i * 0.3)
        # Fog between layers.
        ctx.set_source(lin(ctx, 0, base - h * 0.05, 0, base + h * 0.12, [(0, hexc(sky[1], 0)), (1, hexc(sky[1], 0.18))]))
        ctx.rectangle(0, base - h * 0.05, w, h * 0.17)
        ctx.fill()


def scene_city(ctx, w, h, seed, sky=("#0b1026", "#2b1b4a", "#ff7a59"), window="#ffd27a"):
    ctx.set_source(lin(ctx, 0, 0, 0, h, [(0, hexc(sky[0])), (0.7, hexc(sky[1])), (1, hexc(sky[2]))]))
    ctx.paint()
    stars(ctx, w, h, 80, seed, max_y=0.5, alpha=0.6)
    ctx.set_source_rgba(1, 0.97, 0.9, 0.9)
    ctx.arc(w * 0.2, h * 0.22, w * 0.045, 0, 6.283)
    ctx.fill()
    rnd = random.Random(seed)
    for layer, (shade, top) in enumerate([("#1a1530", 0.42), ("#0f0c1f", 0.55)]):
        x = -10
        while x < w:
            bw = rnd.uniform(w * 0.05, w * 0.11)
            bh = rnd.uniform(h * 0.15, h * (0.62 - top * 0.3))
            y = h - bh - h * 0.02 * layer
            ctx.set_source_rgba(*hexc(shade))
            ctx.rectangle(x, y, bw, h)
            ctx.fill()
            if layer == 1:
                for wy in range(int(y + 8), int(h), max(6, int(h / 45))):
                    for wx in range(int(x + 5), int(x + bw - 5), max(6, int(w / 80))):
                        if rnd.random() < 0.28:
                            ctx.set_source_rgba(*hexc(window, rnd.uniform(0.5, 0.95)))
                            ctx.rectangle(wx, wy, w / 260, h / 110)
                            ctx.fill()
            x += bw + rnd.uniform(0, w * 0.01)


def scene_space(ctx, w, h, seed, nebula=("#6a3cff", "#ff4fa3"), planet=("#7ad7ff", "#1b3a8a")):
    ctx.set_source_rgb(0.02, 0.02, 0.06)
    ctx.paint()
    ctx.set_source(rad(ctx, w * 0.3, h * 0.35, w * 0.6, [(0, hexc(nebula[0], 0.45)), (1, hexc(nebula[0], 0))]))
    ctx.paint()
    ctx.set_source(rad(ctx, w * 0.75, h * 0.7, w * 0.5, [(0, hexc(nebula[1], 0.35)), (1, hexc(nebula[1], 0))]))
    ctx.paint()
    stars(ctx, w, h, 260, seed)
    px, py, pr = w * 0.68, h * 0.55, min(w, h) * 0.28
    ctx.set_source(rad(ctx, px - pr * 0.4, py - pr * 0.4, pr * 1.6, [(0, hexc(planet[0])), (1, hexc(planet[1]))]))
    ctx.arc(px, py, pr, 0, 6.283)
    ctx.fill()
    ctx.save()
    ctx.translate(px, py)
    ctx.scale(1, 0.28)
    ctx.set_line_width(pr * 0.09)
    ctx.set_source_rgba(1, 1, 1, 0.55)
    ctx.arc(0, 0, pr * 1.55, math.pi * 1.02, math.pi * 1.98 + 6.283)
    ctx.stroke()
    ctx.restore()


def scene_sea(ctx, w, h, seed, sky=("#1d2b64", "#f8a26a", "#ffd9a0"), sea=("#1b3c6b", "#081a33")):
    ctx.set_source(lin(ctx, 0, 0, 0, h * 0.58, [(0, hexc(sky[0])), (0.7, hexc(sky[1])), (1, hexc(sky[2]))]))
    ctx.rectangle(0, 0, w, h * 0.58)
    ctx.fill()
    ctx.set_source_rgba(1, 0.92, 0.7, 1)
    ctx.arc(w * 0.5, h * 0.58, w * 0.08, math.pi, 0)
    ctx.fill()
    ctx.set_source(lin(ctx, 0, h * 0.58, 0, h, [(0, hexc(sea[0])), (1, hexc(sea[1]))]))
    ctx.rectangle(0, h * 0.58, w, h)
    ctx.fill()
    rnd = random.Random(seed)
    for i in range(70):
        y = h * 0.6 + (h * 0.4) * (i / 70) ** 1.6
        lw = w * (0.04 + 0.25 * i / 70) * rnd.uniform(0.4, 1.0)
        ctx.set_source_rgba(1, 0.85, 0.6, 0.55 * (1 - i / 70))
        ctx.rectangle(w * 0.5 - lw / 2 + rnd.uniform(-w * 0.03, w * 0.03), y, lw, h / 260 + i * 0.05)
        ctx.fill()


def scene_snow(ctx, w, h, seed):
    ctx.set_source(lin(ctx, 0, 0, 0, h, [(0, hexc("#10203a")), (0.55, hexc("#6d8fb8")), (1, hexc("#e8eef7"))]))
    ctx.paint()
    ctx.set_source(rad(ctx, w * 0.3, h * 0.5, w * 0.5, [(0, hexc("#ffe7c2", 0.55)), (1, hexc("#ffe7c2", 0))]))
    ctx.paint()
    ridge(ctx, w, h, h * 0.62, h * 0.2, seed, hexc("#c9d6e8"), freq=0.8)
    ridge(ctx, w, h, h * 0.74, h * 0.12, seed + 1, hexc("#f2f6fb"), freq=1.2)
    rnd = random.Random(seed)
    for _ in range(9):
        x = rnd.uniform(w * 0.55, w * 0.95)
        y = h * rnd.uniform(0.74, 0.86)
        s = h * rnd.uniform(0.06, 0.12)
        ctx.set_source_rgba(*hexc("#1c2b3f", 0.85))
        ctx.move_to(x, y - s)
        ctx.line_to(x - s * 0.35, y)
        ctx.line_to(x + s * 0.35, y)
        ctx.close_path()
        ctx.fill()


def scene_train(ctx, w, h, seed):
    ctx.set_source(lin(ctx, 0, 0, 0, h, [(0, hexc("#05070f")), (0.6, hexc("#151d3b")), (1, hexc("#2c1f3d"))]))
    ctx.paint()
    stars(ctx, w, h, 120, seed, max_y=0.55)
    vx, vy = w * 0.62, h * 0.52
    ridge(ctx, w, h, h * 0.55, h * 0.06, seed, hexc("#0b0f1f"), freq=0.7)
    for i, off in enumerate([-0.9, -0.6, 0.6, 0.9]):
        ctx.set_source_rgba(0.75, 0.8, 1.0, 0.55)
        ctx.set_line_width(w / 400)
        ctx.move_to(vx, vy)
        ctx.line_to(vx + off * w * 0.9, h)
        ctx.stroke()
    for k in range(1, 18):
        t = (k / 18) ** 2
        y = vy + (h - vy) * t
        half = w * 0.6 * t
        ctx.set_source_rgba(0.5, 0.55, 0.7, 0.35)
        ctx.set_line_width(max(1, h / 300 * t * 3))
        ctx.move_to(vx - half, y)
        ctx.line_to(vx + half, y)
        ctx.stroke()
    ctx.set_source(rad(ctx, vx, vy, w * 0.35, [(0, hexc("#ffe2a8", 0.9)), (0.08, hexc("#ffb86b", 0.5)), (1, hexc("#ffb86b", 0))]))
    ctx.paint()


def scene_bokeh(ctx, w, h, seed, base=("#2a1208", "#120604"), tones=("#ff9f43", "#ffd27a", "#ff6b6b")):
    ctx.set_source(lin(ctx, 0, 0, w, h, [(0, hexc(base[0])), (1, hexc(base[1]))]))
    ctx.paint()
    rnd = random.Random(seed)
    for _ in range(46):
        r = rnd.uniform(w * 0.02, w * 0.11)
        x, y = rnd.uniform(0, w), rnd.uniform(0, h)
        col = hexc(rnd.choice(tones), rnd.uniform(0.08, 0.35))
        ctx.set_source(rad(ctx, x, y, r, [(0, col), (0.8, col), (1, (col[0], col[1], col[2], 0))]))
        ctx.arc(x, y, r, 0, 6.283)
        ctx.fill()


def scene_lighthouse(ctx, w, h, seed):
    scene_sea(ctx, w, h, seed, sky=("#0d1630", "#3b3f74", "#8a6fa6"), sea=("#15214a", "#060b1c"))
    stars(ctx, w, h, 90, seed, max_y=0.45)
    bx, by = w * 0.24, h * 0.58
    ctx.set_source(lin(ctx, bx, by, w, by - h * 0.25, [(0, (1, 0.95, 0.75, 0.45)), (1, (1, 0.95, 0.75, 0))]))
    ctx.move_to(bx, by - h * 0.25)
    ctx.line_to(w, by - h * 0.45)
    ctx.line_to(w, by - h * 0.1)
    ctx.close_path()
    ctx.fill()
    ctx.set_source_rgba(*hexc("#0a0f22"))
    ctx.move_to(bx - w * 0.03, by)
    ctx.line_to(bx - w * 0.015, by - h * 0.24)
    ctx.line_to(bx + w * 0.015, by - h * 0.24)
    ctx.line_to(bx + w * 0.03, by)
    ctx.close_path()
    ctx.fill()
    ctx.set_source_rgba(1, 0.92, 0.7, 1)
    ctx.rectangle(bx - w * 0.012, by - h * 0.275, w * 0.024, h * 0.035)
    ctx.fill()


def scene_forest(ctx, w, h, seed, sky=("#0d2a24", "#3f7a5e", "#cfe8c8")):
    ctx.set_source(lin(ctx, 0, 0, 0, h, [(0, hexc(sky[0])), (0.6, hexc(sky[1])), (1, hexc(sky[2]))]))
    ctx.paint()
    rnd = random.Random(seed)
    for layer, (shade, scale) in enumerate([("#2f5e4c", 0.7), ("#1c3d32", 0.85), ("#0c1f19", 1.0)]):
        for _ in range(26):
            x = rnd.uniform(-w * 0.05, w * 1.05)
            base = h * (0.7 + layer * 0.1)
            s = h * rnd.uniform(0.18, 0.32) * scale
            ctx.set_source_rgba(*hexc(shade))
            ctx.move_to(x, base - s)
            ctx.line_to(x - s * 0.28, base)
            ctx.line_to(x + s * 0.28, base)
            ctx.close_path()
            ctx.fill()
        ctx.set_source_rgba(*hexc(shade))
        ctx.rectangle(0, h * (0.7 + layer * 0.1), w, h)
        ctx.fill()
        ctx.set_source(lin(ctx, 0, h * 0.5, 0, h, [(0, hexc(sky[2], 0)), (1, hexc(sky[2], 0.12))]))
        ctx.paint()


def scene_dunes(ctx, w, h, seed):
    ctx.set_source(lin(ctx, 0, 0, 0, h, [(0, hexc("#ff9a5a")), (0.5, hexc("#ffcf8a")), (1, hexc("#f6e2b3"))]))
    ctx.paint()
    ctx.set_source_rgba(1, 0.97, 0.85, 0.95)
    ctx.arc(w * 0.72, h * 0.33, w * 0.09, 0, 6.283)
    ctx.fill()
    for i, col in enumerate(["#e9a15f", "#c97a3d", "#9b5427", "#6a3417"]):
        ridge(ctx, w, h, h * (0.55 + i * 0.11), h * 0.08, seed + i, hexc(col), freq=0.5 + i * 0.15)


SCENES = {
    "mountains_dawn": lambda c, w, h, s: scene_mountains(
        c, w, h, ("#24345f", "#e7a07a", "#f6d0a3"), "#fff2d6", ["#5a6a96", "#3d4a73", "#262f4f", "#141a30"], s),
    "mountains_teal": lambda c, w, h, s: scene_mountains(
        c, w, h, ("#0f3443", "#34e89e", "#bdfff3"), "#f2fff7", ["#2c7a7b", "#1d5c63", "#123c44", "#0a2229"], s),
    "mountains_violet": lambda c, w, h, s: scene_mountains(
        c, w, h, ("#1f1c48", "#a86bd1", "#f4b8d9"), "#fff0f7", ["#6b5aa6", "#4b3e7d", "#2f2654", "#181431"], s),
    "city": lambda c, w, h, s: scene_city(c, w, h, s),
    "city_blue": lambda c, w, h, s: scene_city(c, w, h, s, sky=("#030b1a", "#0f2c5c", "#2f7ff0"), window="#9fd8ff"),
    "space": lambda c, w, h, s: scene_space(c, w, h, s),
    "space_red": lambda c, w, h, s: scene_space(c, w, h, s, nebula=("#ff5f3c", "#ffb347"), planet=("#ffd3a1", "#8a3b12")),
    "sea": lambda c, w, h, s: scene_sea(c, w, h, s),
    "snow": lambda c, w, h, s: scene_snow(c, w, h, s),
    "train": lambda c, w, h, s: scene_train(c, w, h, s),
    "bokeh": lambda c, w, h, s: scene_bokeh(c, w, h, s),
    "bokeh_blue": lambda c, w, h, s: scene_bokeh(c, w, h, s, base=("#06142a", "#020812"), tones=("#4fc3ff", "#7a8cff", "#b06bff")),
    "lighthouse": lambda c, w, h, s: scene_lighthouse(c, w, h, s),
    "forest": lambda c, w, h, s: scene_forest(c, w, h, s),
    "dunes": lambda c, w, h, s: scene_dunes(c, w, h, s),
}


def canvas(w, h, alpha=False):
    surf = cairo.ImageSurface(cairo.FORMAT_ARGB32, w, h)
    return surf, cairo.Context(surf)


def text_center(ctx, text, family, size, y, w, color, weight=cairo.FONT_WEIGHT_BOLD, spacing=0.0):
    ctx.select_font_face(family, cairo.FONT_SLANT_NORMAL, weight)
    ctx.set_font_size(size)
    if spacing:
        widths = [ctx.text_extents(ch).x_advance for ch in text]
        total = sum(widths) + spacing * (len(text) - 1)
        x = (w - total) / 2
        ctx.set_source_rgba(*color)
        for ch, adv in zip(text, widths):
            ctx.move_to(x, y)
            ctx.show_text(ch)
            x += adv + spacing
    else:
        ext = ctx.text_extents(text)
        ctx.move_to((w - ext.x_advance) / 2, y)
        ctx.set_source_rgba(*color)
        ctx.show_text(text)


def poster(name, scene, title, tagline, seed):
    w, h = 464, 696
    surf, ctx = canvas(w, h)
    SCENES[scene](ctx, w, h, seed)
    ctx.set_source(lin(ctx, 0, h * 0.55, 0, h, [(0, (0, 0, 0, 0)), (1, (0, 0, 0, 0.78))]))
    ctx.paint()
    size = 64 if len(title) <= 3 else (54 if len(title) <= 4 else 44)
    text_center(ctx, title, SERIF, size, h * 0.86, w, (1, 1, 1, 0.96), spacing=size * 0.12)
    text_center(ctx, tagline, SANS, 17, h * 0.92, w, (1, 1, 1, 0.7), weight=cairo.FONT_WEIGHT_NORMAL, spacing=3)
    surf.write_to_png(f"{OUT}/poster_{name}.png")


def landscape(prefix, name, scene, seed, w, h, label=None):
    surf, ctx = canvas(w, h)
    SCENES[scene](ctx, w, h, seed)
    surf.write_to_png(f"{OUT}/{prefix}_{name}.png")


def logo(name, title, english):
    w, h = 680, 180
    surf, ctx = canvas(w, h)
    ctx.select_font_face(SERIF, cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_BOLD)
    ctx.set_font_size(96)
    spacing = 14
    widths = [ctx.text_extents(ch).x_advance for ch in title]
    x = 4
    ctx.set_source_rgba(0, 0, 0, 0.35)
    for ch, adv in zip(title, widths):
        ctx.move_to(x + 3, 112 + 4)
        ctx.show_text(ch)
        x += adv + spacing
    x = 4
    ctx.set_source_rgba(1, 1, 1, 1)
    for ch, adv in zip(title, widths):
        ctx.move_to(x, 112)
        ctx.show_text(ch)
        x += adv + spacing
    total = x - spacing
    ctx.select_font_face(SANS, cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_NORMAL)
    ctx.set_font_size(20)
    ctx.set_source_rgba(1, 1, 1, 0.8)
    ex = ctx.text_extents(english)
    ctx.move_to(4, 156)
    ctx.show_text(english)
    ctx.set_source_rgba(1, 1, 1, 0.5)
    ctx.rectangle(4 + ex.x_advance + 14, 149, max(20, total - ex.x_advance - 18), 1.5)
    ctx.fill()
    surf.write_to_png(f"{OUT}/logo_{name}.png")


def banner(name, label, colors, glyph):
    w, h = 320, 180
    surf, ctx = canvas(w, h)
    ctx.set_source(lin(ctx, 0, 0, w, h, [(0, hexc(colors[0])), (1, hexc(colors[1]))]))
    ctx.paint()
    ctx.set_source_rgba(1, 1, 1, 0.95)
    cx, cy, r = 70, 90, 30
    if glyph == "play":
        ctx.move_to(cx - r * 0.6, cy - r)
        ctx.line_to(cx + r, cy)
        ctx.line_to(cx - r * 0.6, cy + r)
        ctx.close_path()
        ctx.fill()
    elif glyph == "note":
        ctx.arc(cx - 8, cy + 16, 12, 0, 6.283)
        ctx.fill()
        ctx.rectangle(cx + 2, cy - 30, 5, 46)
        ctx.fill()
        ctx.rectangle(cx + 2, cy - 30, 24, 8)
        ctx.fill()
    elif glyph == "down":
        ctx.set_line_width(7)
        ctx.move_to(cx, cy - r)
        ctx.line_to(cx, cy + r * 0.6)
        ctx.stroke()
        ctx.move_to(cx - 20, cy + 2)
        ctx.line_to(cx, cy + r * 0.75)
        ctx.line_to(cx + 20, cy + 2)
        ctx.stroke()
    elif glyph == "swap":
        ctx.set_line_width(6)
        ctx.arc(cx, cy, r * 0.8, 0.3, 2.8)
        ctx.stroke()
        ctx.arc(cx, cy, r * 0.8, 3.4, 5.9)
        ctx.stroke()
    elif glyph == "globe":
        ctx.set_line_width(5)
        ctx.arc(cx, cy, r, 0, 6.283)
        ctx.stroke()
        ctx.save()
        ctx.scale(0.45, 1)
        ctx.arc(cx / 0.45, cy, r, 0, 6.283)
        ctx.restore()
        ctx.stroke()
        ctx.move_to(cx - r, cy)
        ctx.line_to(cx + r, cy)
        ctx.stroke()
    else:  # tiles
        for i in range(2):
            for j in range(2):
                ctx.rectangle(cx - 28 + i * 30, cy - 28 + j * 30, 24, 24)
        ctx.fill()
    ctx.select_font_face(SANS, cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_BOLD)
    ctx.set_font_size(30)
    ctx.move_to(122, 101)
    ctx.show_text(label)
    surf.write_to_png(f"{OUT}/banner_{name}.png")


# ---- the sample library ------------------------------------------------------------------

POSTERS = [
    ("r1", "mountains_teal", "远方来信", "LETTERS FROM AFAR"),
    ("r2", "forest", "风起时", "WHEN THE WIND RISES"),
    ("r3", "snow", "白夜", "WHITE NIGHT"),
    ("r4", "sea", "海边的夏天", "A SUMMER BY THE SEA"),
    ("r5", "city_blue", "无声的证人", "THE SILENT WITNESS"),
    ("r6", "space_red", "第十一个房间", "ROOM ELEVEN"),
    ("r7", "dunes", "归途", "THE WAY HOME"),
    ("r8", "lighthouse", "灯塔", "THE LIGHTHOUSE"),
    ("r9", "mountains_violet", "沙丘之上", "ABOVE THE DUNES"),
    ("l1", "bokeh", "厨房里的人", "PEOPLE IN THE KITCHEN"),
    ("l2", "city", "城市夜行", "CITY AFTER DARK"),
    ("l3", "space", "星际旅人", "STAR TRAVELER"),
    ("l4", "mountains_dawn", "山海之间", "BETWEEN PEAKS AND SEA"),
    ("l5", "train", "午夜列车", "MIDNIGHT TRAIN"),
    ("l6", "bokeh_blue", "蓝色时刻", "BLUE HOUR"),
    ("l7", "forest", "林中小屋", "THE CABIN"),
    ("l8", "sea", "潮汐", "TIDES"),
]
for i, (pid, scene, title, tag) in enumerate(POSTERS):
    poster(pid, scene, title, tag, seed=i * 7 + 3)

for pid, scene in [("e1", "mountains_dawn"), ("m1", "train"), ("e2", "space"), ("r3", "snow"), ("r6", "space_red")]:
    landscape("backdrop", pid, scene, 11, 1280, 720)

for pid, scene in [("e1", "mountains_dawn"), ("m1", "train"), ("e2", "space"), ("e3", "city"), ("e4", "bokeh")]:
    landscape("thumb", pid, scene, 5, 456, 256)

logo("e1", "山海之间", "BETWEEN PEAKS AND SEA")
logo("m1", "午夜列车", "MIDNIGHT TRAIN")
logo("r3", "白夜", "WHITE NIGHT")
logo("r6", "第十一个房间", "ROOM ELEVEN")

banner("media", "影音中心", ("#1e3c72", "#2a5298"), "play")
banner("video", "视频站", ("#ff5f6d", "#ffc371"), "tiles")
banner("music", "音乐", ("#11998e", "#38ef7d"), "note")
banner("send", "文件快传", ("#4776e6", "#8e54e9"), "swap")
banner("down", "下载器", ("#f7971e", "#ffd200"), "down")
banner("web", "浏览器", ("#232526", "#414345"), "globe")
print("art ok:", len(os.listdir(OUT)), "files")
