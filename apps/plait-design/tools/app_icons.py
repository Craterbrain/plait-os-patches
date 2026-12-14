#!/usr/bin/env python3
"""design/app-icons.txt -> PlaitOS app icons in the Spool style (chosen 2026-12-14, mock: plait-os/mocks/app-icons-v2):
a rounded ribbon shading from the accent into the ink, two spool ends behind it, and the app's glyph from the design
guide cut out of both, in the wallpaper's colours (Material You system palette), light and dark. Writes, per package,
app-icons/<package>/icon.xml (light), icon-night.xml (dark), and app-icons/preview.html to look at them all.

Vector drawables cannot cut one shape out of another, so the cut is done once per glyph with Inkscape (path
difference) and kept in tools/icon-cache/spool/<glyph>.txt; with those files in place Inkscape is not needed. The same
cut shapes make the one-colour layer that themed icons use. usage: tools/app_icons.py"""
import hashlib, os, re, subprocess, tempfile
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
out = os.path.join(root, "app-icons")
cache = os.path.join(root, "tools", "icon-cache", "spool")
names = {}  # local glyph name -> Material Symbols name, from icons.txt
for line in open(os.path.join(root, "design", "icons.txt")):
    line = line.split("#")[0].strip()
    if "=" in line:
        k, v = (x.strip() for x in line.split("=", 1))
        names[k] = v.split(",")[0].strip()

# Geometry, in the adaptive icon's 108-unit canvas (the launcher shows the middle 72), as in the approved mock
RIBBON = "M34 46Q34 37 45 36L65 33Q75 32 75 44V62Q75 71 64 72L44 75Q34 76 34 64Z"
ENDS = "M35 47V39Q35 28 48 26Q58 25 67 31L61 43ZM47 65L73 60V69Q73 80 60 82Q50 83 41 77Z"
ENDS_ALPHA = 0.59
GLYPH = 39                        # the glyph's size, centred
SHADE = (42, 66, 66, 42)          # the ribbon's gradient: accent at (42,66) to ink at (66,42)
# Tonal palette colours (system_accent<n>_<tone>): the field, the accent (ends, ribbon start), the ink (ribbon end)
LIGHT = dict(field="accent1_100", accent="accent3_600", ink="accent1_800")
DARK = dict(field="accent1_800", accent="accent3_200", ink="accent3_50")
# The same, as colours for the preview (the mock's Broker wallpaper; the phone uses its wallpaper's)
SAMPLE = {"accent1_100": "#ded1f4", "accent1_800": "#1c1f4a", "accent3_600": "#80500f", "accent3_200": "#f2b544",
          "accent3_50": "#fff3d6"}
SAMPLE_LIGHT_INK = "#30214d"


def glyph(name):
    svg = open(os.path.join(root, "tools", "icon-cache", names[name] + ".svg")).read()
    return " ".join(re.findall(r'\sd="([^"]+)"', svg))


def glyph_transform():
    return f"translate({54 - GLYPH / 2} {54 + GLYPH / 2}) scale({GLYPH / 960})"


def cut(name):
    """(ribbon minus glyph, ends minus glyph) as path data in the 108 canvas; cached per glyph and geometry."""
    d = glyph(name)
    key = hashlib.sha256("\n".join((RIBBON, ENDS, str(GLYPH), d)).encode()).hexdigest()[:16]
    path = os.path.join(cache, names[name] + ".txt")
    if os.path.exists(path):
        lines = open(path).read().splitlines()
        if len(lines) == 3 and lines[0] == key:
            return lines[1], lines[2]
    t = glyph_transform()
    with tempfile.TemporaryDirectory() as tmp:
        src, dst = os.path.join(tmp, "in.svg"), os.path.join(tmp, "out.svg")
        open(src, "w").write(
            '<svg xmlns="http://www.w3.org/2000/svg" width="108" height="108" viewBox="0 0 108 108">'
            f'<path id="ribbon" d="{RIBBON}"/><path id="ends" d="{ENDS}"/>'
            f'<path id="g1" d="{d}" transform="{t}"/><path id="g2" d="{d}" transform="{t}"/></svg>')
        subprocess.run(["inkscape", src, "--actions=select-by-id:ribbon,g1;path-difference;select-clear;"
                        f"select-by-id:ends,g2;path-difference;export-filename:{dst};export-plain-svg;export-do"],
                       check=True, capture_output=True)
        result = open(dst).read()
    def get(id_):
        m = re.search(r'<path[^>]*\bid="%s"[^>]*>' % id_, result)
        if not m or "transform=" in m.group(0):
            raise SystemExit(f"{name}: Inkscape did not give a plain path for {id_}")
        return " ".join(re.search(r'\sd="([^"]+)"', m.group(0)).group(1).split())
    ribbon, ends = get("ribbon"), get("ends")
    os.makedirs(cache, exist_ok=True)
    open(path, "w").write(f"{key}\n{ribbon}\n{ends}\n")
    return ribbon, ends


def color(tone):
    return f"@android:color/system_{tone}"


def gradient(start, end):
    x1, y1, x2, y2 = SHADE
    return ('                <aapt:attr name="android:fillColor">\n'
            f'                    <gradient android:type="linear" android:startX="{x1}" android:startY="{y1}" '
            f'android:endX="{x2}" android:endY="{y2}"\n'
            f'                        android:startColor="{start}" android:endColor="{end}" android:tileMode="clamp" />\n'
            '                </aapt:attr>\n')


def vector(ribbon, ends, accent, ribbon_fill):
    """One 108-unit vector: the spool ends, then the ribbon, both with the glyph cut out."""
    head = ('            <vector android:width="108dp" android:height="108dp" '
            'android:viewportWidth="108" android:viewportHeight="108">\n')
    ends_path = (f'                <path android:pathData="{ends}" android:fillColor="{accent}" '
                 f'android:fillAlpha="{ENDS_ALPHA}" />\n')
    if isinstance(ribbon_fill, tuple):
        ribbon_path = f'                <path android:pathData="{ribbon}">\n{gradient(*ribbon_fill)}                </path>\n'
    else:
        ribbon_path = f'                <path android:pathData="{ribbon}" android:fillColor="{ribbon_fill}" />\n'
    return head + ends_path + ribbon_path + '            </vector>'


def adaptive(ribbon, ends, tones):
    fg = vector(ribbon, ends, color(tones["accent"]), (color(tones["accent"]), color(tones["ink"])))
    mono = vector(ribbon, ends, "#FFFFFFFF", "#FFFFFFFF")
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated by plait-design tools/app_icons.py (Spool app icon). '
            'Do not edit. -->\n'
            '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    xmlns:aapt="http://schemas.android.com/aapt">\n'
            f'    <background android:drawable="{color(tones["field"])}" />\n'
            f'    <foreground>\n{fg}\n    </foreground>\n    <monochrome>\n{mono}\n    </monochrome>\n</adaptive-icon>\n')


def svg(ribbon, ends, tones, n, mono=False):
    if mono:
        field, accent, start, end = "#2f3441", "#c9d3e6", "#c9d3e6", "#c9d3e6"
    else:
        field, accent = SAMPLE[tones["field"]], SAMPLE[tones["accent"]]
        start = accent
        end = SAMPLE_LIGHT_INK if tones is LIGHT else SAMPLE[tones["ink"]]
    x1, y1, x2, y2 = SHADE
    return (f'<svg width="72" height="72" viewBox="18 18 72 72"><defs><clipPath id="m{n}"><circle cx="54" cy="54" r="36"/>'
            f'</clipPath><linearGradient id="g{n}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}">'
            f'<stop stop-color="{start}"/><stop offset="1" stop-color="{end}"/></linearGradient></defs>'
            f'<g clip-path="url(#m{n})"><rect width="108" height="108" fill="{field}"/>'
            f'<path d="{ends}" fill="{accent}" fill-opacity="{ENDS_ALPHA}"/><path d="{ribbon}" fill="url(#g{n})"/></g></svg>')


apps = []
for line in open(os.path.join(root, "design", "app-icons.txt")):
    line = line.split("#")[0].strip()
    if "=" not in line: continue
    pkg, name = (x.strip() for x in line.split("=", 1))
    if name not in names: raise SystemExit(f"{pkg}: no glyph '{name}' in icons.txt")
    apps.append((pkg, name))
shapes = {}
for pkg, name in apps:
    shapes[pkg] = cut(name)
    os.makedirs(os.path.join(out, pkg), exist_ok=True)
    open(os.path.join(out, pkg, "icon.xml"), "w").write(adaptive(*shapes[pkg], LIGHT))
    open(os.path.join(out, pkg, "icon-night.xml"), "w").write(adaptive(*shapes[pkg], DARK))
# Packages that left the list keep their own icons: drop their old generated folders
for old in os.listdir(out):
    if os.path.isdir(os.path.join(out, old)) and old not in shapes:
        for f in os.listdir(os.path.join(out, old)):
            os.remove(os.path.join(out, old, f))
        os.rmdir(os.path.join(out, old))
rows, n = [], 0
for label, tones, bg in (("Light", LIGHT, "#f3eaff"), ("Dark", DARK, "#12132e"), ("Themed (one colour)", DARK, "#111318")):
    cells = []
    for p, _ in apps:
        n += 1
        cells.append(f'<figure>{svg(*shapes[p], tones, n, mono=label.startswith("Themed"))}<figcaption>{p}</figcaption></figure>')
    rows.append(f'<h2>{label}</h2><div style="background:{bg}">{"".join(cells)}</div>')
open(os.path.join(out, "preview.html"), "w").write(
    '<!doctype html><meta charset="utf-8"><title>PlaitOS app icons</title><style>body{font-family:sans-serif;background:#1b1d22;color:#ddd;margin:20px}'
    'div{display:flex;flex-wrap:wrap;gap:12px;padding:14px;border-radius:16px}figure{margin:0;width:96px;text-align:center}'
    'figcaption{font-size:10px;color:#8a90a0;word-break:break-all}</style><h1>PlaitOS app icons (Spool, Broker wallpaper sample)</h1>'
    + "".join(rows))
print(f"{len(apps)} Spool icons, light and dark, into {out}")
