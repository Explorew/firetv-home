import sys
from PIL import Image, ImageDraw, ImageFont, ImageFilter

out = sys.argv[1]
S = 4  # supersample

def bg(w, h):
    img = Image.new("RGB", (w, h))
    px = img.load()
    for y in range(h):
        for x in range(w):
            t = (x / w) * 0.6 + (y / h) * 0.4
            r = int(14 + (28 - 14) * t); g = int(18 + (40 - 18) * t); b = int(28 + (72 - 28) * t)
            px[x, y] = (r, g, b)
    return img

def mark(draw, cx, cy, s):
    # Rounded "house" outline with a play triangle inside.
    accent = (124, 196, 255)
    w = s; h = s * 0.86
    left, right = cx - w / 2, cx + w / 2
    top, bottom = cy - h / 2, cy + h / 2
    roof = top + h * 0.42
    lw = max(2, int(s * 0.09))
    pts = [(left, roof), (cx, top), (right, roof), (right, bottom), (left, bottom)]
    draw.polygon(pts, outline=accent, width=lw)
    tri = s * 0.30
    tx = cx - tri * 0.35; ty = roof + (bottom - roof) * 0.5
    draw.polygon([(tx, ty - tri / 2), (tx, ty + tri / 2), (tx + tri * 0.9, ty)], fill=(255, 255, 255))

def banner(path):
    W, H = 320 * S, 180 * S
    img = bg(W, H)
    d = ImageDraw.Draw(img)
    mark(d, 70 * S, 90 * S, 62 * S)
    font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 30 * S)
    small = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 15 * S)
    d.text((118 * S, 62 * S), "FireTV", font=font, fill=(255, 255, 255))
    d.text((118 * S, 98 * S), "HOME", font=small, fill=(124, 196, 255))
    img.resize((320, 180), Image.LANCZOS).save(path)

def icon(path, size):
    W = size * S
    img = bg(W, W)
    d = ImageDraw.Draw(img)
    mark(d, W / 2, W / 2, W * 0.56)
    mask = Image.new("L", (W, W), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, W - 1, W - 1], radius=W * 0.22, fill=255)
    rgba = img.convert("RGBA"); rgba.putalpha(mask)
    rgba.resize((size, size), Image.LANCZOS).save(path)

import os
os.makedirs(f"{out}/drawable-xhdpi", exist_ok=True)
banner(f"{out}/drawable-xhdpi/banner.png")
for d, s in [("mipmap-mdpi", 48), ("mipmap-hdpi", 72), ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144), ("mipmap-xxxhdpi", 192)]:
    os.makedirs(f"{out}/{d}", exist_ok=True)
    icon(f"{out}/{d}/ic_launcher.png", s)
print("ok")
