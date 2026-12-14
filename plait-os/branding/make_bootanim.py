#!/usr/bin/env python3
"""Generates the PlaitOS boot animation: strands weave themselves into a basketweave, which the hexagon then
gathers into the PlaitOS mark; while the system finishes booting a light sweeps across the weave.

    branding/make_bootanim.py [--size 1344] [--out work/bootanim]   -> OUT/bootanimation.zip and OUT/preview.mp4

Same geometry and colours as make_logo.py (4 silver weft strands, 4 amber warp strands, over-under by (r + c) parity).
Frames are SVG, rasterised with rsvg-convert. To keep the zip small (it is stored, not compressed, as bootanimation
requires) each frame is cropped to what changes, with a trim.txt per part giving each crop's place on the black canvas,
and reduced to a 256-colour palette.

  part0  (played once, to the end)  weaving: strands draw in one after another like a loom, then the hexagon closes
  part1  (loops until boot is done) a sheen passes over the finished mark
  part2  (played once boot is done)  the mark rises a little and the PLAITOS wordmark fades in beneath it
"""
import argparse
import math
import shutil
import subprocess
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from PIL import Image

HEX_FILL = "#0e1524"
N, PITCH, W, GAP, R = 4, 76, 46, 5, 240   # as make_logo.py
FPS = 60
INTRO_FRAMES = 168                       # 2.8 s
LOOP_FRAMES = 120                        # 2.0 s
OUTRO_FRAMES = 72                        # 1.2 s: 0.8 s move + fade, then a short hold
REACH = 340                              # strands run this far out while weaving, before the hexagon clips them


def clamp(x, lo=0.0, hi=1.0):
    return max(lo, min(hi, x))


def ease(x):  # smootherstep
    x = clamp(x)
    return x * x * x * (x * (x * 6 - 15) + 10)


def ease_out_back(x, s=1.4):
    x = clamp(x) - 1
    return 1 + x * x * ((s + 1) * x + s)


def hex_points(r):
    return [(r * math.cos(math.radians(a)), r * math.sin(math.radians(a))) for a in range(-90, 270, 60)]


def pts(points):
    return " ".join(f"{x:.2f},{y:.2f}" for x, y in points)


OFFS = [(i - (N - 1) / 2) * PITCH for i in range(N)]

# Loom order: silver row 0, amber column 0, silver row 1, ... each strand starts STAGGER after the previous one and
# takes DRAW to cross. Even strands come from one side, odd ones from the other.
STRANDS = []
for i in range(N):
    STRANDS.append(("h", i))
    STRANDS.append(("v", i))
STAGGER, DRAW = 0.065, 0.36              # in units of the intro (0..1)


def reveal(kind, i, t):
    """The (start, end) of strand i along its own axis that is drawn at intro time t, or None."""
    k = STRANDS.index((kind, i))
    f = ease((t - k * STAGGER) / DRAW)
    if f <= 0:
        return None
    length = 2 * REACH * f
    if i % 2 == 0:
        return (-REACH, -REACH + length)
    return (REACH - length, REACH)


def covers(span, p, half):
    return span is not None and span[0] <= p - half and span[1] >= p + half


def frame_svg(size, t_intro, t_loop, t_outro=None):
    """One frame. t_intro in 0..1 (the weaving), t_loop None or 0..1 (the sheen, after the intro)."""
    # Hexagon: closes in from far out to the logo's clip (r - 14) between 0.62 and 0.86, rim draws on meanwhile
    close = ease((t_intro - 0.62) / 0.24)
    clip_r = (R - 14) + (900 - (R - 14)) * (1 - close)
    rim = ease((t_intro - 0.66) / 0.26)
    fill_a = ease((t_intro - 0.6) / 0.25)
    # Settle: the mark breathes in slightly as it resolves
    scale = (size * 0.30 / R) * (0.94 + 0.06 * ease_out_back((t_intro - 0.7) / 0.3))
    # Outro: the mark shrinks a little and rises to make room for the wordmark, which fades and lifts in
    o = ease((t_outro or 0) / 0.66)
    scale *= 1 - 0.18 * o
    cy = size / 2 - size * 0.075 * o
    word_a = ease(((t_outro or 0) - 0.15) / 0.55)
    word_y = size * 0.80 + size * 0.02 * (1 - word_a)
    word_size = size * 0.075

    silver, amber = "url(#silver)", "url(#amber)"
    h = lambda y, x0, x1, fill: f'<rect x="{x0:.2f}" y="{y - W / 2:.2f}" width="{max(0, x1 - x0):.2f}" height="{W}" fill="{fill}"/>'
    v = lambda x, y0, y1, fill: f'<rect x="{x - W / 2:.2f}" y="{y0:.2f}" width="{W}" height="{max(0, y1 - y0):.2f}" fill="{fill}"/>'

    hs = [reveal("h", i, t_intro) for i in range(N)]
    vs = [reveal("v", i, t_intro) for i in range(N)]
    el = []
    for r_, y in enumerate(OFFS):                # silver weft, as far as it has been drawn
        if hs[r_]:
            el += [h(y, *hs[r_], silver), h(y, *hs[r_], "url(#sheen)")]
    for r_, y in enumerate(OFFS):                # gaps in the weft beside an amber strand that passes over it
        for c, x in enumerate(OFFS):
            if (r_ + c) % 2 and covers(hs[r_], x, W / 2 + GAP) and covers(vs[c], y, W / 2):
                el += [h(y, x - W / 2 - GAP, x - W / 2, HEX_FILL), h(y, x + W / 2, x + W / 2 + GAP, HEX_FILL)]
    for c, x in enumerate(OFFS):                 # amber warp
        if vs[c]:
            el += [v(x, *vs[c], amber), v(x, *vs[c], "url(#sheen-v)")]
    for r_, y in enumerate(OFFS):                # where the weft goes over: gap in the warp, weft on top again
        for c, x in enumerate(OFFS):
            if (r_ + c) % 2 == 0 and covers(vs[c], y, W / 2 + GAP) and covers(hs[r_], x, W / 2):
                el += [v(x, y - W / 2 - GAP, y - W / 2, HEX_FILL), v(x, y + W / 2, y + W / 2 + GAP, HEX_FILL),
                       v(x, y - W / 2, y + W / 2, silver), v(x, y - W / 2, y + W / 2, "url(#sheen)")]

    sheen = ""
    if t_loop is not None:                       # a soft diagonal band crossing the weave, then a rest
        p = ease(t_loop / 0.7)
        cx = -420 + 840 * p
        sheen = f"""<rect x="{cx - 70:.2f}" y="-400" width="140" height="800" fill="url(#band)"
              transform="rotate(25)" opacity="{0.0 if t_loop > 0.7 else 1.0}"/>"""

    perim = 6 * R
    hexp = pts(hex_points(R))
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 {size} {size}">
  <defs>
    <linearGradient id="silver" gradientUnits="userSpaceOnUse" x1="{-R}" y1="{-R}" x2="{R}" y2="{R}">
      <stop offset="0" stop-color="#f4f7fb"/><stop offset="0.55" stop-color="#b9c3d2"/><stop offset="1" stop-color="#7d899c"/>
    </linearGradient>
    <linearGradient id="amber" gradientUnits="userSpaceOnUse" x1="0" y1="{-R}" x2="0" y2="{R}">
      <stop offset="0" stop-color="#ffc21a"/><stop offset="1" stop-color="#ff7a00"/>
    </linearGradient>
    <linearGradient id="rim" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="#e8edf5"/><stop offset="1" stop-color="#5f6b80"/>
    </linearGradient>
    <linearGradient id="sheen" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#ffffff" stop-opacity="0.35"/><stop offset="0.5" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="sheen-v" x1="0" y1="0" x2="1" y2="0">
      <stop offset="0" stop-color="#ffffff" stop-opacity="0.35"/><stop offset="0.5" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="band" x1="0" y1="0" x2="1" y2="0">
      <stop offset="0" stop-color="#ffffff" stop-opacity="0"/><stop offset="0.5" stop-color="#ffffff" stop-opacity="0.28"/>
      <stop offset="1" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <clipPath id="clip"><polygon points="{pts(hex_points(clip_r))}"/></clipPath>
    <clipPath id="hexclip"><polygon points="{pts(hex_points(R - 14))}"/></clipPath>
  </defs>
  <rect width="{size}" height="{size}" fill="#000000"/>
  <g transform="translate({size / 2} {cy:.2f}) scale({scale:.5f})">
    <polygon points="{hexp}" fill="{HEX_FILL}" opacity="{fill_a:.3f}"/>
    <g clip-path="url(#clip)">
      {"".join(el)}
    </g>
    <g clip-path="url(#hexclip)">{sheen}</g>
    <polygon points="{hexp}" fill="none" stroke="url(#rim)" stroke-width="7" stroke-linejoin="round"
             stroke-dasharray="{f"{perim * rim:.1f} {perim:.1f}" if rim < 0.999 else "none"}" opacity="{1.0 if rim > 0 else 0.0}"/>
  </g>
  <text x="{size / 2}" y="{word_y:.2f}" text-anchor="middle" font-family="Sora" font-weight="600"
        font-size="{word_size:.1f}" letter-spacing="{word_size * 0.06:.1f}" opacity="{word_a:.3f}"
        ><tspan fill="#f4f7fb">PLAIT</tspan><tspan fill="#ffb000">OS</tspan></text>
</svg>
"""


def shrink(part_dir, ex):
    """Crops every frame of a part to the area that is not black (the canvas colour) and writes trim.txt, one
    "WxH+X+Y" line per frame, which bootanimation uses to put the crop back in place; then palettes the crops."""
    frames = sorted(part_dir.glob("*.png"))

    def one(f):
        im = Image.open(f).convert("RGB")
        box = im.getbbox() or (0, 0, 2, 2)        # a fully black frame keeps a 2x2 crop
        x0, y0, x1, y1 = box
        x0, y0 = x0 & ~1, y0 & ~1                  # even offsets
        crop = im.crop((x0, y0, x1, y1))
        crop.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.FLOYDSTEINBERG).save(
            f, optimize=True)
        return f"{x1 - x0}x{y1 - y0}+{x0}+{y0}"

    (part_dir / "trim.txt").write_text("\n".join(ex.map(one, frames)) + "\n")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--size", type=int, default=1344)
    ap.add_argument("--out", default=str(Path(__file__).resolve().parent.parent / "work" / "bootanim"))
    a = ap.parse_args()
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    stage = Path(tempfile.mkdtemp(prefix="bootanim-", dir=out))
    (stage / "part0").mkdir()
    (stage / "part1").mkdir()
    (stage / "part2").mkdir()

    jobs = [(stage / "part0" / f"{i:05d}", i / (INTRO_FRAMES - 1), None) for i in range(INTRO_FRAMES)]
    jobs += [(stage / "part1" / f"{i:05d}", 1.0, i / LOOP_FRAMES) for i in range(LOOP_FRAMES)]
    jobs += [(stage / "part2" / f"{i:05d}", 1.0, None, i / (OUTRO_FRAMES - 1)) for i in range(OUTRO_FRAMES)]

    def render(job):
        base, ti, tl, *rest = job
        svg = base.with_suffix(".svg")
        svg.write_text(frame_svg(a.size, ti, tl, *rest))
        subprocess.run(["rsvg-convert", "-o", str(base.with_suffix(".png")), str(svg)], check=True)
        svg.unlink()

    with ThreadPoolExecutor(8) as ex:
        list(ex.map(render, jobs))

    # Preview first, from the full frames: the intro, the loop twice, then the end (boot complete)
    lst = stage / "frames.txt"
    frames = (sorted((stage / "part0").glob("*.png")) + sorted((stage / "part1").glob("*.png")) * 2
              + sorted((stage / "part2").glob("*.png")))
    lst.write_text("".join(f"file '{f}'\nduration {1 / FPS:.6f}\n" for f in frames))
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "concat", "-safe", "0", "-i", str(lst),
                    "-vf", "scale=720:720", "-r", str(FPS), "-pix_fmt", "yuv420p", str(out / "preview.mp4")], check=True)
    shutil.copy(stage / "part2" / f"{OUTRO_FRAMES - 1:05d}.png", out / "last-frame.png")
    lst.unlink()

    with ThreadPoolExecutor(8) as ex:
        for part in ("part0", "part1", "part2"):
            shrink(stage / part, ex)

    (stage / "desc.txt").write_text(f"{a.size} {a.size} {FPS}\nc 1 0 part0 #000000\np 0 0 part1 #000000\nc 1 0 part2 #000000\n")
    zip_path = out / "bootanimation.zip"
    zip_path.unlink(missing_ok=True)
    subprocess.run(["zip", "-0qr", str(zip_path), "desc.txt", "part0", "part1", "part2"], cwd=stage, check=True)
    shutil.rmtree(stage)
    print(f"wrote {zip_path} ({zip_path.stat().st_size // 1024} KiB) and {out / 'preview.mp4'}")


if __name__ == "__main__":
    main()
