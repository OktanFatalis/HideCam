#!/usr/bin/env python3
"""Split the HideCam screenshot into transparent UI layers for the parallax / exploded 3D shots."""
import sys
from PIL import Image, ImageDraw, ImageFilter
import numpy as np
src, out = sys.argv[1], sys.argv[2]
im = Image.open(src).convert('RGB'); W, H = im.size
a = np.asarray(im).astype(int); lum = a.sum(2)
rows = (lum > 60).mean(1)
full = [i for i, v in enumerate(rows) if v > 0.9]
p1 = full[-1] + 1
p0 = p1 - round(W * 4 / 3)  # 4:3 preview; its top rows can be dark, so derive from the bottom edge
print('preview', p0, p1, W, H)

def keyed(box):
    """Crop and turn the near-black background into alpha (soft edge)."""
    c = im.crop(box); x = np.asarray(c).astype(float)
    l = x.max(2)
    alpha = np.clip((l - 8) * 4, 0, 255).astype('uint8')
    rgba = np.dstack([x.astype('uint8'), alpha])
    return Image.fromarray(rgba, 'RGBA')

def place(layer, box, name):
    canvas = Image.new('RGBA', (W, H), (0, 0, 0, 0)); canvas.paste(layer, box[:2], layer); canvas.save(f'{out}/{name}.png')

# 1 screen background (black rounded phone screen)
bg = Image.new('RGBA', (W, H), (0, 0, 0, 0)); d = ImageDraw.Draw(bg)
d.rounded_rectangle([0, 0, W - 1, H - 1], radius=110, fill=(10, 10, 12, 255))
bg.save(f'{out}/L0_screen.png')
# 2 camera preview
pv = im.crop((0, p0, W, p1)).convert('RGBA'); place(pv, (0, p0, W, p1), 'L1_preview')
# 3 top buttons (skip status bar)
top = (0, 120, W, p0); place(keyed(top), top, 'L2_top')
# 4 zoom chips, 5 mode switch, 6 shutter row: split the bottom area by content bands
bottom = rows[p1:]
bands = []; cur = None
for i, v in enumerate(bottom > 0.005):
    if v and cur is None: cur = i
    if not v and cur is not None: bands.append((p1 + cur, p1 + i)); cur = None
print('bands', bands)
names = ['L3_zoom', 'L4_mode', 'L5_shutter']
for (y0, y1), n in zip(bands[:3], names):
    box = (0, max(p1, y0 - 12), W, min(H, y1 + 12)); place(keyed(box), box, n)
# full composite for the "assembled" shot
im.crop((0, 120, W, H)).save(f'{out}/full.png')
