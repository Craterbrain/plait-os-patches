#!/usr/bin/env python3
"""Generates the PlaitOS logo: a hexagon holding a true over-under basketweave (silver weft, amber warp).

    branding/make_logo.py        -> branding/src/*.svg (text as text), then render.sh outlines text and exports PNGs

Weave: N silver strands across, N amber strands down. At crossing (row r, col c) the silver strand is on top
when (r + c) is even, otherwise the amber one is, which is what makes it read as plaited rather than a grid.
The under-strand gets a thin gap on both sides of the over-strand so the depth is visible at any size.
"""
import math
from pathlib import Path

OUT = Path(__file__).resolve().parent / "src"

BG = "#0a0d14"          # card
HEX_FILL = "#0e1524"    # inside the hexagon, also the colour of the over/under gaps
N = 4                   # strands each way
PITCH = 76              # centre-to-centre spacing
W = 46                  # strand width
GAP = 5                 # over/under gap


def hex_points(cx, cy, r):
    return [(cx + r * math.cos(math.radians(a)), cy + r * math.sin(math.radians(a))) for a in range(-90, 270, 60)]


def pts(points):
    return " ".join(f"{x:.1f},{y:.1f}" for x, y in points)


def mark(tx, ty, scale, ident="m"):
    """The hexagon and weave, drawn at circumradius 240 around (0, 0), then moved to (tx, ty) and scaled.
    Returns (defs, body) SVG fragments."""
    cx, cy, r = 0, 0, 240
    offs = [(i - (N - 1) / 2) * PITCH for i in range(N)]
    xs = [cx + o for o in offs]
    ys = [cy + o for o in offs]
    lo, hi = cx - r, cx + r  # strands run past the hexagon and are clipped to it

    defs = f"""
    <linearGradient id="{ident}-silver" gradientUnits="userSpaceOnUse" x1="{lo}" y1="{cy - r}" x2="{hi}" y2="{cy + r}">
      <stop offset="0" stop-color="#f4f7fb"/><stop offset="0.55" stop-color="#b9c3d2"/><stop offset="1" stop-color="#7d899c"/>
    </linearGradient>
    <linearGradient id="{ident}-amber" gradientUnits="userSpaceOnUse" x1="{cx}" y1="{cy - r}" x2="{cx}" y2="{cy + r}">
      <stop offset="0" stop-color="#ffc21a"/><stop offset="1" stop-color="#ff7a00"/>
    </linearGradient>
    <linearGradient id="{ident}-rim" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="#e8edf5"/><stop offset="1" stop-color="#5f6b80"/>
    </linearGradient>
    <linearGradient id="{ident}-sheen" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#ffffff" stop-opacity="0.35"/><stop offset="0.5" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="{ident}-sheen-v" x1="0" y1="0" x2="1" y2="0">
      <stop offset="0" stop-color="#ffffff" stop-opacity="0.35"/><stop offset="0.5" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <clipPath id="{ident}-clip"><polygon points="{pts(hex_points(cx, cy, r - 14))}"/></clipPath>"""

    silver, amber = f"url(#{ident}-silver)", f"url(#{ident}-amber)"
    h = lambda y, x0, x1, fill: f'<rect x="{x0:.1f}" y="{y - W / 2:.1f}" width="{x1 - x0:.1f}" height="{W}" fill="{fill}"/>'
    v = lambda x, y0, y1, fill: f'<rect x="{x - W / 2:.1f}" y="{y0:.1f}" width="{W}" height="{y1 - y0:.1f}" fill="{fill}"/>'

    weave = []
    for y in ys:  # silver weft, full length
        weave += [h(y, lo, hi, silver), h(y, lo, hi, f"url(#{ident}-sheen)")]
    for r_, y in enumerate(ys):  # gaps in the weft beside each amber strand that passes over it
        for c, x in enumerate(xs):
            if (r_ + c) % 2:
                weave += [h(y, x - W / 2 - GAP, x - W / 2, HEX_FILL), h(y, x + W / 2, x + W / 2 + GAP, HEX_FILL)]
    for x in xs:  # amber warp, full length
        weave += [v(x, cy - r, cy + r, amber), v(x, cy - r, cy + r, f"url(#{ident}-sheen-v)")]
    for r_, y in enumerate(ys):  # where the weft goes over: gap in the warp, then the weft on top again
        for c, x in enumerate(xs):
            if (r_ + c) % 2 == 0:
                weave += [v(x, y - W / 2 - GAP, y - W / 2, HEX_FILL), v(x, y + W / 2, y + W / 2 + GAP, HEX_FILL),
                          v(x, y - W / 2, y + W / 2, silver), v(x, y - W / 2, y + W / 2, f"url(#{ident}-sheen)")]

    body = f"""
  <g transform="translate({tx} {ty}) scale({scale})">
  <polygon points="{pts(hex_points(cx, cy, r))}" fill="{HEX_FILL}"/>
  <g clip-path="url(#{ident}-clip)">
    {chr(10).join('    ' + e for e in weave).strip()}
  </g>
  <polygon points="{pts(hex_points(cx, cy, r))}" fill="none" stroke="url(#{ident}-rim)" stroke-width="7" stroke-linejoin="round"/>
  </g>"""
    return defs, body


def wordmark(cx, y, size):
    return f"""
  <text x="{cx}" y="{y}" text-anchor="middle" font-family="Sora" font-weight="600" font-size="{size}" letter-spacing="{size * 0.06:.1f}"
        ><tspan fill="#f4f7fb">PLAIT</tspan><tspan fill="#ffb000">OS</tspan></text>"""


def write(name, w, h, defs, body):
    OUT.mkdir(exist_ok=True)
    (OUT / name).write_text(f"""<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">
  <defs>{defs}
  </defs>{body}
</svg>
""")


# Full card: mark, wordmark, tagline
d, b = mark(512, 410, 1)
write("plaitos-logo.svg", 1024, 1024, d, f"""
  <rect width="1024" height="1024" rx="120" fill="{BG}"/>{b}{wordmark(512, 790, 92)}
  <text x="512" y="852" text-anchor="middle" font-family="Sora" font-weight="400" font-size="22" letter-spacing="5.5" fill="#7f8aa0">CARBON BASKETWEAVE LATTICE</text>""")

# Mark alone, transparent: app icon, boot animation, favicon
d, b = mark(512, 512, 440 / 240)
write("plaitos-mark.svg", 1024, 1024, d, b)

# Horizontal lockup for READMEs and headers
d, b = mark(150, 150, 125 / 240)
write("plaitos-lockup.svg", 780, 300, d, b + wordmark(520, 182, 96))
print("wrote", ", ".join(p.name for p in sorted(OUT.glob("*.svg"))))
