#!/usr/bin/env python3
"""توليد أيقونات التطبيق (شبكة قطع ملونة) — يحتاج Pillow. الأيقونات الجاهزة
موجودة في res/ أصلًا؛ هذا السكربت لإعادة توليدها أو تعديلها."""
from PIL import Image, ImageDraw
import os

BASE = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")
COLS = [(216,31,38),(245,197,24),(46,176,80),(41,128,220),(147,74,200),
        (240,130,30),(30,190,200),(235,90,160),(216,31,38)]

def icon(size, path):
    im = Image.new("RGBA", (size, size), (24, 42, 72, 255))
    d = ImageDraw.Draw(im)
    m = size * 0.12
    cell = (size - 2 * m) / 3
    for i, c in enumerate(COLS):
        x = m + (i % 3) * cell; y = m + (i // 3) * cell
        r = cell * 0.36; cx, cy = x + cell / 2, y + cell / 2
        d.rounded_rectangle([x+3, y+3, x+cell-3, y+cell-3],
                            radius=cell*0.18, fill=(245,240,225,255))
        d.ellipse([cx-r, cy-r, cx+r, cy+r], fill=c+(255,))
        d.ellipse([cx-r*0.45, cy-r*0.6, cx-r*0.05, cy-r*0.2],
                  fill=(255,255,255,180))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    im.save(path)

if __name__ == "__main__":
    for name, sz in [("mipmap-mdpi",48),("mipmap-hdpi",72),("mipmap-xhdpi",96),
                     ("mipmap-xxhdpi",144),("mipmap-xxxhdpi",192)]:
        icon(sz, os.path.join(BASE, name, "ic_launcher.png"))
        icon(sz, os.path.join(BASE, name, "ic_launcher_round.png"))
    icon(432, os.path.join(BASE, "drawable-nodpi", "ic_launcher_foreground.png"))
    print("icons ok")
