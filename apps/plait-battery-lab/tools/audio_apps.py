import sys, glob, os, re, datetime as dt
from collections import defaultdict
logs = sys.argv[1]; h0, h1 = float(sys.argv[2]), float(sys.argv[3])
line_re = re.compile(r"^\s+(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+) (\d+) (.*)$")
time_re = re.compile(r"TIME: (\d{4})-(\d\d)-(\d\d)-(\d\d)-(\d\d)-(\d\d)")
ev = {}
for p in glob.glob(os.path.join(logs, "**", "history.txt"), recursive=True):
    y = None
    for line in open(p, errors="replace"):
        tm = time_re.search(line)
        if tm: y = int(tm.group(1))
        m = line_re.match(line)
        if not m or y is None: continue
        mo, d, h, mi, s, ms, lvl, rest = m.groups()
        try: t = dt.datetime(y, int(mo), int(d), int(h), int(mi), int(s), int(ms[:3].ljust(3, "0")) * 1000)
        except ValueError: continue
        ev[(t, rest)] = None
hist = sorted(ev)
def inw(t):
    h = t.hour + t.minute/60
    return h0 <= h < h1
st = dict(screen=False, audio=False, plug=True, wifi=False, weak=True, owner="?")
OWN = {"u0a197": "YouTube", "u0a299": "Listen", "u0a296": "Music"}
B = defaultdict(lambda: defaultdict(lambda: [0.0, 0.0]))  # day -> bucket -> [secs, mah]
pend = []; lt = lc = None
def bucket():
    if st["screen"]: return "screen on"
    net = "wifi" if st["wifi"] else ("cell weak" if st["weak"] else "cell ok")
    return ("off+audio " + st["owner"] + " " if st["audio"] else "off quiet ") + net
for t, rest in hist:
    if lt is not None and not st["plug"] and inw(lt) and lt.date() == t.date():
        s = (t - lt).total_seconds()
        if s < 3600: pend.append((lt.date(), bucket(), s))
    cm = re.search(r"\bcharge=(\d+)", rest)
    if cm:
        c = int(cm.group(1))
        if lc is not None and not st["plug"]:
            used = lc - c; span = sum(x[2] for x in pend)
            if used >= 0 and span > 0:
                for d, b, s in pend:
                    B[d][b][0] += s; B[d][b][1] += used * s / span
        pend = []; lc = c
    for m2 in re.finditer(r'\+(?:wake_lock|longwake)=(u0a\d+):"(AudioMix|AudioOffload)"', rest):
        st["owner"] = OWN.get(m2.group(1), m2.group(1))
    for tok in rest.split():
        if tok == "+screen": st["screen"] = True
        elif tok == "-screen": st["screen"] = False
        elif tok == "+audio": st["audio"] = True
        elif tok == "-audio": st["audio"] = False
        elif tok.startswith("plug="): st["plug"] = tok != "plug=none"; pend = []
        elif tok.startswith("wifi_suppl="): st["wifi"] = tok == "wifi_suppl=completed"
        elif tok.startswith("phone_signal_strength="): st["weak"] = tok.split("=")[1] in ("none", "poor")
    lt = t
tot = defaultdict(lambda: [0.0, 0.0])
for d in sorted(B):
    for b, (sec, mah) in B[d].items():
        if not b.startswith("off+audio"): continue
        tot[(b)][0] += sec; tot[b][1] += mah
        if sec >= 900: print(d, d.strftime("%a"), f"{b:32} {mah/(sec/3600):5.0f} mA over {sec/3600:4.1f} h")
print("--- all days")
for b, (sec, mah) in sorted(tot.items()):
    if sec >= 900: print(f"{b:32} {mah/(sec/3600):5.0f} mA over {sec/3600:5.1f} h")
