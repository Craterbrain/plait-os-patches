#!/usr/bin/env bash
# Validate the Updater bundled in an unsigned PlaitOS target-files archive.
set -euo pipefail

archive="${1:?usage: check-rom-updater.sh TARGET_FILES.zip AAPT2}"
aapt2="${2:?usage: check-rom-updater.sh TARGET_FILES.zip AAPT2}"
die() { printf 'error: %s\n' "$*" >&2; exit 1; }

entries="$(unzip -Z1 "$archive")" || die "could not list target files"
mapfile -t updaters < <(grep -E '^(SYSTEM|SYSTEM_EXT|PRODUCT|VENDOR|ODM)/(.*/)?(priv-app|app)/Updater/Updater\.apk$' <<<"$entries")
[ "${#updaters[@]}" -eq 1 ] || die "expected exactly one Updater APK in the target files"

temp="$(mktemp -d)"
trap 'rm -rf -- "$temp"' EXIT
unzip -p "$archive" "${updaters[0]}" > "$temp/Updater.apk" || die "could not extract Updater"
badging="$("$aapt2" dump badging "$temp/Updater.apk")" || die "could not read Updater manifest"
grep -E "^package: name='app\.seamlessupdate\.client' " <<<"$badging" >/dev/null ||
  die "unexpected Updater package"
resources="$("$aapt2" dump resources "$temp/Updater.apk")" || die "could not read Updater resources"
awk '
    /^[[:space:]]*resource / {
        matched = ($3 == "bool/server_updates_enabled")
        if (matched) count++
        next
    }
    matched && /^[[:space:]]*\(/ {
        values++
        if ($1 == "()" && $NF == "false") defaultOff = 1
        if ($NF != "false") enabled = 1
    }
    END { exit !(count == 1 && values >= 1 && defaultOff && !enabled) }
' <<<"$resources" || die "Updater must declare server_updates_enabled=false in every configuration"

printf 'Verified Plait Updater with server updates disabled.\n'
