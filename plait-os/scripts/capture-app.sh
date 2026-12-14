#!/usr/bin/env bash
# Capture the foreground app on an ADB-connected screenshot device.
set -euo pipefail
if [ "$#" -ne 3 ]; then
  echo "Usage: $0 ADB_SERIAL PACKAGE OUTPUT.png" >&2
  exit 2
fi

device=$1
package=$2
output=$3
[[ "$package" =~ ^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$ && "$output" == *.png ]] || exit 2
if [ -e "$output" ] || [ -L "$output" ]; then
  echo "Output already exists: $output" >&2
  exit 1
fi
adb_device=(adb -s "$device")
foreground_package() {
  "${adb_device[@]}" shell dumpsys activity activities |
    awk -v required_user="${PLAIT_CAPTURE_USER:-}" '/topResumedActivity=.*ActivityRecord/ && !found {
      for (i = 1; i <= NF; i++) {
        if ($i ~ /^u[0-9]+$/) {
          activity_user = substr($i, 2)
        }
        if ($i ~ /^[[:alnum:]_.]+\// &&
            (required_user == "" || activity_user == required_user)) {
          split($i, component, "/")
          print component[1]
          found = 1
          break
        }
      }
    }'
}

if [ "$(foreground_package)" != "$package" ]; then
  echo "Bring $package to the foreground before capturing." >&2
  exit 1
fi

# Save beside the destination so the final link publishes a complete file.
temporary=$(mktemp -- "$(dirname -- "$output")/.plait-capture.XXXXXX")
trap 'rm -f -- "$temporary"' EXIT
"${adb_device[@]}" exec-out screencap -p > "$temporary"
if [ "$(od -An -tx1 -N8 -- "$temporary" | tr -d ' \n')" != 89504e470d0a1a0a ]; then
  echo "ADB did not return a PNG." >&2
  exit 1
fi
if [ "$(foreground_package)" != "$package" ]; then
  echo "The foreground app changed during capture." >&2
  exit 1
fi
ln -T -- "$temporary" "$output"
printf '%s\n' "$output"
