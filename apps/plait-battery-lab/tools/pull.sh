#!/usr/bin/env bash
# Pulls a snapshot of the phone's battery data into logs/<date>/ (logs/ is gitignored):
#   runs.csv, drain.csv  Battery Lab's own log (LogProvider answers only shell/root)
#   history.txt          dumpsys batterystats --history: every state change with times and the charge counter.
#                        The phone keeps only ~4 days of it, so pull at least every 3-4 days to keep no gaps.
#   batterystats.txt     dumpsys batterystats --charged (since the last full charge; read-only, unlike --checkin)
#   build.txt            the PlaitOS build it was taken on
#
#   tools/pull.sh [HOST:PORT]     (wireless adb; find the port with `adb mdns services`)
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -n "${1:-}" ]; then adb connect "$1" >/dev/null; S=(-s "$1"); else S=(); fi
a() { adb "${S[@]}" shell "$@" </dev/null; }
a true || { echo "no phone on adb" >&2; exit 1; }
out="logs/$(date +%F)"
[ ! -e "$out" ] || out="logs/$(date +%F-%H%M)"
mkdir -p "$out"
for f in runs.csv drain.csv; do a content read --uri "content://app.plait.batterylab.logs/$f" > "$out/$f"; done
a dumpsys batterystats --history > "$out/history.txt"
a dumpsys batterystats --charged > "$out/batterystats.txt"
a getprop ro.build.version.incremental | tr -d '\r' > "$out/build.txt"
wc -l "$out"/* | sed '$d'
echo "saved $out"
