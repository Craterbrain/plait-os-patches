#!/usr/bin/env python3
"""Renders every page of the gallery (:sample) on an emulator, in dark and light and on several wallpaper colours, and
measures contrast. Text: from the rendered pixels, at least 4.5:1. Icons, outlines and control parts: from the colours
the device resolved, at least 3:1. Labels starting "off:" are disabled, which WCAG exempts.

  ./gradlew :sample:assembleDebug && tools/contrast.py [--out DIR] [--palettes teal,blue] [--serial emulator-5554]
"""
import argparse, collections, io, json, pathlib, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
PKG = "app.plait.design.sample"
PAGES = re.findall(r'"([\w-]+)" to \{', (ROOT / "sample/src/main/java/app/plait/design/sample/Pages.kt").read_text().split("linkedMapOf(")[1].split("\n)")[0])
PALETTES = {"teal": "2F7F86", "blue": "4A6FA5", "green": "4C8A3A", "yellow": "C9A400", "red": "C0392B", "purple": "8E44AD", "graphite": "4A6FA5"}  # graphite: the library's fixed scheme, from the newer colour rules
p = argparse.ArgumentParser(); p.add_argument("--out", default=str(ROOT / "build/gallery")); p.add_argument("--serial", default="emulator-5554")
p.add_argument("--palettes", default=",".join(PALETTES)); a = p.parse_args()
if not a.serial.startswith("emulator-"): sys.exit("emulators only: this changes the theme colours and dark mode")
out = pathlib.Path(a.out); out.mkdir(parents=True, exist_ok=True)

def adb(*c, binary=False):
    r = subprocess.run(["adb", "-s", a.serial, *c], capture_output=True, timeout=90)
    return r.stdout if binary else r.stdout.decode(errors="replace")
def sh(c): return adb("shell", c)
def lum(c):
    f = [(v / 255 / 12.92 if v / 255 <= .03928 else ((v / 255 + .055) / 1.055) ** 2.4) for v in c[:3]]
    return .2126 * f[0] + .7152 * f[1] + .0722 * f[2]
def ratio(x, y):
    x, y = sorted((lum(x), lum(y))); return (y + .05) / (x + .05)
def hexc(c): return "#%02X%02X%02X" % tuple(c[:3])

def measure(img, box):
    """Background = the commonest colour in the middle of the box (past any rounded corner); text = what stands out most."""
    l, t, r, b = box; w, h = r - l, b - t
    crop = img.crop((l + min(int(w * .15), 20), t + int(h * .2), r - min(int(w * .15), 20), b - int(h * .2)))
    n = collections.Counter(crop.get_flattened_data())
    if not n: return None
    bg = n.most_common(1)[0][0]
    fg = max((c for c, k in n.items() if k >= 2), key=lambda c: ratio(c, bg), default=bg)
    return ratio(fg, bg), fg, bg

def over(top, under, alpha): return tuple(round(x * alpha + y * (1 - alpha)) for x, y in zip(top, under))

def parts(s):
    """Non-text parts: (name, colour, what it is on)."""
    P, card, hi, top, low = s["primary"], s["surfaceContainer"], s["surfaceContainerHigh"], s["surfaceContainerHighest"], s["surfaceContainerLow"]
    r = [("tonal tile icon", s["onPrimaryContainer"], s["primaryContainer"]), ("main tile icon", s["onPrimary"], P),
         ("switch on / card", P, card), ("switch on / sheet", P, hi), ("switch thumb on", s["onPrimary"], P),
         ("selected nav icon", P, over(P, low, .16)), ("nav icon", s["onSurfaceVariant"], low),
         ("badge / bar", P, low), ("search icon", s["onSurfaceVariant"], hi), ("chevron", s["onSurfaceVariant"], card),
         ("checkmark", s["onPrimary"], P), ("checkbox off / card", s["onSurfaceVariant"], card), ("progress / its track", P, top),
         ("slider / its track", P, s["outlineVariant"])]
    for n, on in (("surface", s["surface"]), ("card", card), ("sheet", hi)): r.append((f"outline (switch off, field) / {n}", s["outline"], on))
    r.append(("switch thumb off", s["outline"], top))
    return r

if "Success" not in adb("install", "-r", str(ROOT / "sample/build/outputs/apk/debug/sample-debug.apk")): sys.exit("install failed")
for k in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"): sh(f"settings put global {k} 0")
sh("svc power stayon true; wm dismiss-keyguard; input keyevent 82")
results, missing = [], []
for pal in a.palettes.split(","):
    js = json.dumps({"android.theme.customization.system_palette": PALETTES[pal], "android.theme.customization.accent_color": PALETTES[pal],
        "android.theme.customization.color_source": "preset", "android.theme.customization.theme_style": "TONAL_SPOT", "_applied_timestamp": int(time.time() * 1000)})
    sh(f"settings put secure theme_customization_overlay_packages '{js}'"); time.sleep(5)
    for mode in ("dark", "light"):
        sh(f"cmd uimode night {'yes' if mode == 'dark' else 'no'}"); time.sleep(3)
        for page in PAGES:
            if page == PAGES[0]: adb("logcat", "-c")
            sh(f"am force-stop {PKG}; am start -W -n {PKG}/.SampleActivity --es page {page} --es colors {pal}"); time.sleep(1.2)
            for attempt in range(4):
                sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml"); xml = sh("cat /sdcard/u.xml")
                if PKG in xml: break
                time.sleep(1)
            else: missing.append(f"{pal} {mode} {page}"); continue
            png = adb("exec-out", "screencap", "-p", binary=True); (out / f"{page}-{pal}-{mode}.png").write_bytes(png)
            img = Image.open(io.BytesIO(png)).convert("RGB"); seen = 0
            if page == PAGES[0]:
                scheme = {k: tuple(int(v[i:i + 2], 16) for i in (2, 4, 6)) for k, v in re.findall(r"PlaitScheme\S*\s*:\s*(\w+)=(\w{8})", adb("logcat", "-d", "-s", "PlaitScheme"))}
                print(pal, mode, "primary", hexc(scheme["primary"]), flush=True)
                for n, fg, bg in parts(scheme): results.append(dict(palette=pal, mode=mode, page="parts", text=n, ratio=round(ratio(fg, bg), 2), need=3, fg=hexc(fg), bg=hexc(bg)))
            for node in ET.fromstring(xml[xml.index("<?xml"):].rsplit(">", 1)[0] + ">").iter("node"):
                text = node.get("text")
                if not text or text.startswith("off:") or node.get("package") != PKG: continue
                box = tuple(map(int, re.findall(r"\d+", node.get("bounds"))))
                if box[2] - box[0] < 8 or box[3] - box[1] < 12 or box[3] > 2244: continue
                m = measure(img, box)
                if m: seen += 1; results.append(dict(palette=pal, mode=mode, page=page, text=text, ratio=round(m[0], 2), need=4.5, fg=hexc(m[1]), bg=hexc(m[2])))
            if not seen: missing.append(f"{pal} {mode} {page} (no text)")
(out / "contrast.json").write_text(json.dumps(results, indent=1))
bad = [r for r in results if r["ratio"] < r["need"]]
print(f"\n{len(results)} checks, {len(bad)} too low, {len(missing)} pages not measured: {missing}")
by = collections.defaultdict(list)
for r in bad: by[(r["page"], r["text"], r["mode"])].append(r)
for (page, text, mode), rs in sorted(by.items(), key=lambda kv: min(r["ratio"] for r in kv[1])):
    w = min(rs, key=lambda r: r["ratio"]); print(f'{w["ratio"]:5.2f} (need {w["need"]})  {mode:5} {page:12} {text!r}  {w["fg"]} on {w["bg"]}  in {",".join(r["palette"] for r in rs)}')
sys.exit(1 if bad or missing else 0)
