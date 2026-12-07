#!/usr/bin/env python3
"""Draws Kilowatch's icons (our own mark: a bolt in a rounded square) for the app and the HMG-API mod."""
import os, sys
from PIL import Image, ImageDraw
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

def mark(size, fg, bg, ring=True):
    s = size * 4
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if bg:
        d.rounded_rectangle((0, 0, s - 1, s - 1), radius=s * 0.24, fill=bg)
    if ring:
        m = s * 0.12
        d.rounded_rectangle((m, m, s - 1 - m, s - 1 - m), radius=s * 0.2, outline=fg, width=max(2, int(s * 0.045)))
    k = s / 24.0
    bolt = [(13, 3.5), (5.5, 13.5), (11, 13.5), (10, 20.5), (18.5, 10.5), (13, 10.5)]
    d.polygon([(x * k, y * k) for x, y in bolt], fill=fg)
    return im.resize((size, size), Image.LANCZOS)

CYAN, DARK, GREY = (61, 196, 230, 255), (14, 22, 30, 255), (110, 120, 130, 255)
for folder, px in (("drawable-mdpi", 48), ("drawable-hdpi", 72), ("drawable-xhdpi", 96)):
    os.makedirs(os.path.join(ROOT, "app/res", folder), exist_ok=True)
    mark(px, CYAN, DARK).save(os.path.join(ROOT, "app/res", folder, "ic_launcher.png"))
size = int(sys.argv[1]) if len(sys.argv) > 1 else 160
ic = os.path.join(ROOT, "kilowatch/icons")
os.makedirs(ic, exist_ok=True)
mark(size, CYAN, None).save(os.path.join(ic, "icon.png"))
mark(size, CYAN, None).save(os.path.join(ic, "icon_night.png"))
mark(size, GREY, None).save(os.path.join(ic, "icon_disabled.png"))
mark(size, GREY, None).save(os.path.join(ic, "icon_disabled_night.png"))
mark(512, CYAN, DARK).save(os.path.join(ROOT, "docs/icon.png"))
print("icons written")
