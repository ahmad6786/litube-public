#!/usr/bin/env python3
"""Generate LiTube Windows icons (PNG + ICO) with PIL.

Usage: python3 scripts/gen_icons.py [output_dir]
Default output dir: app/icons (relative to the repo root).
Red rounded square with a white play triangle.
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent / "app" / "icons"
OUT.mkdir(parents=True, exist_ok=True)

RED = (230, 33, 23, 255)
DARK = (15, 15, 15, 255)


def draw_icon(size):
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    # dark rounded background
    d.rounded_rectangle([0, 0, size - 1, size - 1], radius=size // 6, fill=DARK)
    # red play button
    pad = size // 5
    d.rounded_rectangle(
        [pad, size // 4, size - pad - 1, size - size // 4 - 1],
        radius=size // 10,
        fill=RED,
    )
    # white triangle
    cx, cy = size // 2, size // 2
    w, h = size // 5, size // 4
    d.polygon(
        [(cx - w // 2, cy - h), (cx - w // 2, cy + h), (cx + w, cy)],
        fill=(255, 255, 255, 255),
    )
    return img


for name, size in [("32x32.png", 32), ("128x128.png", 128), ("128x128@2x.png", 256)]:
    draw_icon(size).save(OUT / name, "PNG")
    print("wrote", OUT / name)

big = draw_icon(256)
big.save(
    OUT / "icon.ico",
    "ICO",
    sizes=[(16, 16), (32, 32), (48, 48), (128, 128), (256, 256)],
)
print("wrote", OUT / "icon.ico")
