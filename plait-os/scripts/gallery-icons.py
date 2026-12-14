#!/usr/bin/env python3
"""Copies the Gallery's icons from the Plait design guide into the Gallery: plait-design/design/src/main/res/drawable/
ps_<name>.xml -> Gallery2/res/drawable/ps_<name>.xml. Every icon the Gallery shows comes from the guide; a new one is
added to plait-design/design/icons.txt first (then tools/icons.py), never fetched here.
usage: scripts/gallery-icons.py [GALLERY_DIR]   (default: $SRC/packages/apps/Gallery2)"""
import os, shutil, sys

ICONS = """
image folder search settings back close check add expand_more more_vert info edit share delete star star_fill
album_add undo redo play pause replay looks export compare list tune crop crop_rotate ruler mirror markup frames
effects curves auto_color black_white edges posterize negative browser camera download
progress panorama slideshow lock
""".split()

SRC = os.environ.get("SRC", os.path.expanduser("~/grapheneos-2026100600"))
gallery = sys.argv[1] if len(sys.argv) > 1 else os.path.join(SRC, "packages/apps/Gallery2")
design = os.path.expanduser("~/Projects/plait-design/design/src/main/res/drawable")
missing = [n for n in ICONS if not os.path.exists(os.path.join(design, f"ps_{n}.xml"))]
if missing:
    sys.exit("not in the design guide (add them to plait-design/design/icons.txt): " + " ".join(missing))
for n in ICONS:
    shutil.copyfile(os.path.join(design, f"ps_{n}.xml"), os.path.join(gallery, "res", "drawable", f"ps_{n}.xml"))
print(f"{len(ICONS)} icons from the design guide in {gallery}/res/drawable")
