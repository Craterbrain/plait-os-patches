#!/usr/bin/env python3
"""Compares one daily time window (default 13:00-16:00) across every day in every snapshot under logs/.

Sources, merged across all pulls (duplicates dropped):
  */history.txt  batterystats history: screen, audio, Wi-Fi, signal and the charge counter (mAh) with clock times
  */drain.csv    Battery Lab readings (charge counter in uAh) and the switch events, which give each day's settings

For each day: on-battery hours in the window, how much of it had the screen on / audio / Wi-Fi / weak signal,
the average drain, and the drain with the screen off and no audio (the cleanest number to compare settings).
A day is marked partial when less than 80% of the window was on battery.

Wednesdays, Sundays and postal holidays are left out (different days, not comparable); --all keeps them.
Postal holidays = the 11 federal holidays; one on a Sunday is observed on the Monday (a Saturday one is not moved:
post offices stay open that Friday).

  tools/window.py [--from 13] [--to 16] [--all] [--logs DIR]
"""
import argparse, datetime as dt, glob, os, re
from collections import defaultdict

ap = argparse.ArgumentParser()
ap.add_argument("--from", dest="h0", type=float, default=13)
ap.add_argument("--to", dest="h1", type=float, default=16)
ap.add_argument("--all", action="store_true", help="keep Wednesdays, Sundays and postal holidays")
ap.add_argument("--logs", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "logs"))
args = ap.parse_args()
W = (args.h1 - args.h0)

def in_window(t):
    h = t.hour + t.minute / 60 + t.second / 3600
    return args.h0 <= h < args.h1

# ---------------------------------------------------------------- history (merged)
line_re = re.compile(r"^\s+(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+) (\d+) (.*)$")
time_re = re.compile(r"TIME: (\d{4})-(\d\d)-(\d\d)-(\d\d)-(\d\d)-(\d\d)")
events = {}
for path in glob.glob(os.path.join(args.logs, "**", "history.txt"), recursive=True):
    year = None
    for line in open(path, errors="replace"):
        tm = time_re.search(line)
        if tm:
            year = int(tm.group(1))
        m = line_re.match(line)
        if not m or year is None:
            continue
        mo, d, h, mi, s, ms, lvl, rest = m.groups()
        try:
            t = dt.datetime(year, int(mo), int(d), int(h), int(mi), int(s), int(ms[:3].ljust(3, "0")) * 1000)
        except ValueError:
            continue
        events[(t, rest)] = None
hist = sorted(events)

st = dict(screen=False, audio=False, plug=True, wifi=False, weak=True)
# day -> totals in window
H = defaultdict(lambda: defaultdict(float))
pending = []  # (day, seconds, quiet_off) since the last charge reading
last_t = last_charge = None
for t, rest in hist:
    if last_t is not None and not st["plug"]:
        # split [last_t, t) at window edges by stepping per minute boundary is overkill: events are dense
        if in_window(last_t) and last_t.date() == t.date():
            secs = (t - last_t).total_seconds()
            if secs < 3600:  # a gap of an hour or more is a hole in the data, not a state
                day = last_t.date()
                H[day]["bat"] += secs
                if st["screen"]: H[day]["screen"] += secs
                if st["audio"]: H[day]["audio"] += secs
                if st["wifi"]: H[day]["wifi"] += secs
                if st["weak"] and not st["wifi"]: H[day]["weak"] += secs
                pending.append((day, secs, not st["screen"] and not st["audio"]))
    cm = re.search(r"\bcharge=(\d+)", rest)
    if cm:
        c = int(cm.group(1))
        if last_charge is not None and not st["plug"]:
            used = last_charge - c
            span = sum(p[1] for p in pending)
            if used > 0 and span > 0:
                for day, secs, quiet in pending:
                    H[day]["mah"] += used * secs / span
                    if quiet:
                        H[day]["quiet_mah"] += used * secs / span
            for day, secs, quiet in pending:
                if quiet:
                    H[day]["quiet"] += secs
        pending = []
        last_charge = c
    for tok in rest.split():
        if tok == "+screen": st["screen"] = True
        elif tok == "-screen": st["screen"] = False
        elif tok == "+audio": st["audio"] = True
        elif tok == "-audio": st["audio"] = False
        elif tok.startswith("plug="):
            st["plug"] = tok != "plug=none"
            pending = []
        elif tok.startswith("wifi_suppl="): st["wifi"] = tok == "wifi_suppl=completed"
        elif tok.startswith("phone_signal_strength="): st["weak"] = tok.split("=")[1] in ("none", "poor")
    last_t = t

# ---------------------------------------------------------------- drain.csv (merged): readings + settings
samples, evs = {}, {}
for path in glob.glob(os.path.join(args.logs, "**", "drain.csv"), recursive=True):
    for line in open(path, errors="replace"):
        f = line.rstrip("\n").split(",")
        try:
            if f[0] == "S" and len(f) >= 8:
                samples[int(f[1])] = (int(f[4]), f[6] == "1", f[7] == "1")
            elif f[0] == "E" and len(f) >= 4:
                evs[int(f[1])] = f[4] if len(f) > 4 else ""
        except ValueError:
            pass
ev_sorted = sorted(evs.items())

def settings_at(t):
    ms = t.timestamp() * 1000
    cur = "(none)"
    for w, active in ev_sorted:
        if w <= ms:
            cur = active or "(none)"
    return cur

# Battery Lab drain per day in the window: sum over consecutive unplugged reading pairs both inside the window
D = defaultdict(lambda: [0.0, 0.0])
prev = None
for w in sorted(samples):
    ch, scr, plug = samples[w]
    t = dt.datetime.fromtimestamp(w / 1000)
    if prev:
        pw, pch, pplug = prev
        pt = dt.datetime.fromtimestamp(pw / 1000)
        if not plug and not pplug and in_window(pt) and in_window(t) and pt.date() == t.date() and 0 < w - pw < 3_600_000:
            D[t.date()][0] += (w - pw) / 3.6e6
            D[t.date()][1] += (pch - ch) / 1000
    prev = (w, ch, plug)

# ---------------------------------------------------------------- days left out
OFF_WEEKDAYS = {2: "Wednesday", 6: "Sunday"}  # date.weekday(): Monday = 0

def nth_weekday(year, month, weekday, n):
    """The n-th given weekday of a month (n = -1: the last one)."""
    if n > 0:
        d = dt.date(year, month, 1)
        return d + dt.timedelta(days=(weekday - d.weekday()) % 7 + 7 * (n - 1))
    d = dt.date(year + (month == 12), month % 12 + 1, 1) - dt.timedelta(days=1)
    return d - dt.timedelta(days=(d.weekday() - weekday) % 7)

def postal_holidays(year):
    fixed = {"New Year's Day": (1, 1), "Juneteenth": (6, 19), "Independence Day": (7, 4),
             "Veterans Day": (11, 11), "Christmas Day": (12, 25)}
    out = {}
    for name, (m, d) in fixed.items():
        day = dt.date(year, m, d)
        if day.weekday() == 6:  # Sunday: observed Monday
            day += dt.timedelta(days=1)
        out[day] = name
    out[nth_weekday(year, 1, 0, 3)] = "Martin Luther King Jr. Day"
    out[nth_weekday(year, 2, 0, 3)] = "Washington's Birthday"
    out[nth_weekday(year, 5, 0, -1)] = "Memorial Day"
    out[nth_weekday(year, 9, 0, 1)] = "Labor Day"
    out[nth_weekday(year, 10, 0, 2)] = "Columbus Day"
    out[nth_weekday(year, 11, 3, 4)] = "Thanksgiving Day"
    return out

def skip_reason(day):
    if args.all:
        return None
    if day.weekday() in OFF_WEEKDAYS:
        return OFF_WEEKDAYS[day.weekday()]
    return postal_holidays(day.year).get(day)

# ---------------------------------------------------------------- report
all_days = sorted(set(H) | set(D))
skipped = [(d, skip_reason(d)) for d in all_days if skip_reason(d)]
days = [d for d in all_days if not skip_reason(d)]
lab = f"{int(args.h0):02d}:{int(args.h0 % 1 * 60):02d}-{int(args.h1):02d}:{int(args.h1 % 1 * 60):02d}"
print(f"Window {lab} each day\n")
print(f"{'day':14} {'bat h':>5} {'scr%':>4} {'aud%':>4} {'wifi%':>5} {'weak%':>5} {'avg mA':>6} {'quiet mA':>8} {'lab mA':>6}  settings")
for day in days:
    h = H.get(day, {})
    bat = h.get("bat", 0)
    pct = lambda k: f"{100 * h.get(k, 0) / bat:4.0f}" if bat else "   -"
    avg = f"{h['mah'] / (bat / 3600):6.0f}" if bat and h.get("mah") else "     -"
    quiet = f"{h['quiet_mah'] / (h['quiet'] / 3600):8.0f}" if h.get("quiet", 0) >= 1800 else "       -"
    dlab = f"{D[day][1] / D[day][0]:6.0f}" if day in D and D[day][0] >= 0.5 else "     -"
    flag = "" if bat >= 0.8 * W * 3600 else " (partial)"
    when = dt.datetime.combine(day, dt.time(int(args.h0), int(args.h0 % 1 * 60)))
    print(f"{day!s:10} {day:%a} {bat / 3600:5.2f} {pct('screen')} {pct('audio')} {pct('wifi'):>5} {pct('weak'):>5} {avg} {quiet} {dlab}  {settings_at(when)}{flag}")
if skipped:
    print("\nLeft out: " + ", ".join(f"{d} ({why})" for d, why in skipped) + "   (--all keeps them)")
print("""
bat h = hours on battery in the window; scr/aud/wifi% = share of that time with the screen on, audio playing, on Wi-Fi;
weak% = on mobile data with poor/no signal; avg mA = all drain (history charge counter); quiet mA = screen off and no
audio only (shown with 30+ min of it); lab mA = Battery Lab's own readings; settings = Battery Lab switches at the start.""")
