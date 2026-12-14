#!/usr/bin/env python3
"""The PlaitOS default wallpaper: NASA's "Artemis II Total Solar Eclipse, Partial Frame" (art002e009298, taken from
Orion during the Artemis II lunar flyby, April 6, 2026; credit: NASA; https://www.nasa.gov/image-detail/amf-art002e009298/).
NASA imagery is not subject to copyright in the United States; it is used here without implying any NASA endorsement.

Cropped to the Pixel 8 Pro's screen (1344 x 2992) with the Moon's limb where the user placed it: the full image
height, the dark limb a little right of centre, the glow on the left.

    branding/make_wallpaper.py   -> rom-overlay/vendor/plait/overlay/frameworks/base/core/res/res/drawable-nodpi/default_wallpaper.jpg
"""
import io
import urllib.request
from pathlib import Path

from PIL import Image

URL = "https://images-assets.nasa.gov/image/art002e009298/art002e009298~orig.jpg"
SCREEN = (1344, 2992)
X0 = 2455   # left edge of the crop in the 5568 x 3712 original
OUT = (Path(__file__).resolve().parent.parent / "rom-overlay/vendor/plait/overlay/frameworks/base/core/res/res"
       / "drawable-nodpi/default_wallpaper.jpg")

im = Image.open(io.BytesIO(urllib.request.urlopen(URL, timeout=120).read()))
h = im.height
w = round(h * SCREEN[0] / SCREEN[1])
im.crop((X0, 0, X0 + w, h)).resize(SCREEN, Image.LANCZOS).convert("RGB").save(OUT, quality=92)
print("wrote", OUT)
