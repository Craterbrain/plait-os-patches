#!/usr/bin/env bash
# Clean-flashes PlaitOS onto the Pixel 8 Pro (husky) from a signed build in work/rom-<build>/, then (as its own,
# separate step) locks the bootloader. ERASES THE PHONE: every app, file and setting on it.
#
#   scripts/flash-rom.sh check [ROM_DIR]   checks only: build, keys, fastboot, the phone (nothing is written)
#   scripts/flash-rom.sh flash [ROM_DIR]   clean flash: GrapheneOS's own flash-all.sh from the factory zip
#   scripts/flash-rom.sh lock              lock the bootloader (wipes the phone again; run after a good first boot)
#
# ROM_DIR defaults to the newest work/rom-*/ that is a release build. The phone must be in fastboot mode (or in
# Android with adb on: it is rebooted to the bootloader) with its bootloader unlocked.
#
# The factory zip's flash-all.sh is run unchanged: it flashes the bootloader on both slots, the radio, our AVB key
# (avb_custom_key) and the image with -w (userdata and metadata wiped). Before any of that, this script checks
# a factory archive digest from a trusted release record (PLAIT_FACTORY_SHA256), the embedded AVB key, and a husky with an
# unlocked bootloader, and asks for confirmation. It never locks: that is the "lock" step, after you have booted
# PlaitOS once and checked it.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
KEY_PKMD="${KEYS:-$HOME/plait-keys/husky}/avb_pkmd.bin"
WORK="${WORK_TMP:-$HOME/.cache/plait-flash}"

die() { echo "error: $*" >&2; exit 1; }
say() { echo "==> $*" >&2; }

confirm() {
  local word="$1" prompt="$2" reply
  echo
  echo "$prompt"
  read -r -p "Type $word to go on: " reply
  [ "$reply" = "$word" ] || die "stopped (nothing more was done)"
}

rom_dir() {
  if [ -n "${1:-}" ]; then
    [ -d "$1" ] || die "no such build folder: $1"
    (cd "$1" && pwd)
    return
  fi
  # Release builds only: the -fast ones are test builds
  local d
  d="$(ls -d "$HERE"/work/rom-* 2>/dev/null | grep -v -- '-fast$' | sort | tail -1 || true)"
  [ -n "$d" ] || die "no build in $HERE/work/rom-*: run scripts/build-rom.sh first"
  echo "$d"
}

factory_zip() {
  local files=("$1"/husky-factory-*.zip)
  [ "${#files[@]}" -eq 1 ] && [ -f "${files[0]}" ] || die "expected one husky-factory zip in $1"
  printf '%s\n' "${files[0]}"
}

verify_factory_digest() {
  local zip="$1" expected="${PLAIT_FACTORY_SHA256:-}"
  [[ "$expected" =~ ^[[:xdigit:]]{64}$ ]] ||
    die "set PLAIT_FACTORY_SHA256 to the digest from an authenticated release record"
  local actual
  actual="$(sha256sum < "$zip")" || die "could not hash the factory archive"
  [ "${actual%% *}" = "${expected,,}" ] || die "factory archive SHA-256 does not match the trusted digest"
}

check_build() {
  local dir="$1" zip="$2"
  say "Build: $dir"
  verify_factory_digest "$zip"
  [ -f "$KEY_PKMD" ] || die "no PlaitOS AVB key at $KEY_PKMD"
  local entry_list inner want have
  entry_list="$(unzip -Z1 "$zip")" || die "could not list the factory archive"
  inner="$(sed -n '\|/avb_pkmd\.bin$|p' <<<"$entry_list")"
  [ -n "$inner" ] && [[ "$inner" != *$'\n'* ]] || die "expected one avb_pkmd.bin in the factory archive"
  want="$(sha256sum < "$KEY_PKMD" | cut -d' ' -f1)"
  have="$(unzip -p "$zip" "$inner" | sha256sum | cut -d' ' -f1)"
  [ "$want" = "$have" ] || die "the factory zip's embedded AVB key is not the PlaitOS key"
  say "Factory archive digest and embedded AVB key verified ($want)"
}

check_fastboot() {
  command -v fastboot >/dev/null || die "fastboot not found"
  local v
  v="$(fastboot --version | sed -n 's/^fastboot version \([0-9.]*\).*/\1/p')"
  say "fastboot $v"
}

# Into the bootloader if the phone is in Android
to_bootloader() {
  if fastboot devices | grep -q .; then return; fi
  if command -v adb >/dev/null && adb get-state >/dev/null 2>&1 </dev/null; then
    say "Rebooting the phone to the bootloader"
    adb reboot bootloader </dev/null
    for _ in $(seq 1 60); do fastboot devices | grep -q . && return; sleep 1; done
  fi
  fastboot devices | grep -q . || die "no phone in fastboot mode (hold Volume Down while it starts, or turn on adb)"
}

var() { fastboot getvar "$1" 2>&1 | sed -n "s/^$1: *//p" | head -1; }

check_phone() {
  to_bootloader
  [ "$(fastboot devices | grep -c .)" = 1 ] || die "more than one phone in fastboot mode"
  local product unlocked
  product="$(var product)"
  unlocked="$(var unlocked)"
  [ "$product" = husky ] || die "this phone is '$product', not a Pixel 8 Pro (husky)"
  say "Phone: $product, serial $(var serialno), bootloader unlocked: $unlocked"
  echo "$unlocked"
}

# The ID the phone shows on its yellow "different operating system" boot screen: compare it with this
fingerprint() { sha256sum < "$KEY_PKMD" | cut -d' ' -f1 | tr 'a-f' 'A-F'; }

cmd_check() {
  local dir zip
  dir="$(rom_dir "${1:-}")"
  zip="$(factory_zip "$dir")"
  check_build "$dir" "$zip"
  check_fastboot
  # Never reboots the phone: only looks at one already in fastboot, or asks Android over adb
  if fastboot devices | grep -q .; then
    check_phone >/dev/null
  elif command -v adb >/dev/null && adb get-state >/dev/null 2>&1 </dev/null; then
    local device
    device="$(adb shell getprop ro.product.device </dev/null | tr -d '\r')"
    [ "$device" = husky ] || die "the phone on adb is '$device', not a Pixel 8 Pro (husky)"
    say "Phone on adb: husky (in Android; flash reboots it to the bootloader)"
  else
    say "No phone connected: the phone check is skipped"
  fi
  say "All checks passed. Nothing was written."
}

cmd_flash() {
  local dir zip unlocked private_work
  dir="$(rom_dir "${1:-}")"
  zip="$(factory_zip "$dir")"
  check_build "$dir" "$zip"
  check_fastboot
  echo
  echo "Before the phone is erased, make sure you have:"
  echo "  - run the last Plait Backup backups (apps and phone data) and copied /sdcard/PlaitBackup to the PC"
  echo "  - exported your authenticator accounts, and anything else that is only on the phone"
  echo "  - your Plait Backup passphrase (the backups cannot be restored without it)"
  confirm BACKEDUP "Is all of that done?"
  unlocked="$(check_phone | tail -1)"
  [ "$unlocked" = yes ] || die "the bootloader is locked: unlock it first (fastboot flashing unlock), which also wipes the phone"
  confirm WIPE "Flashing $(basename "$zip") ERASES EVERYTHING on the phone."

  mkdir -p "$WORK"
  private_work="$(mktemp -d "$WORK/verified.XXXXXXXX")"
  local cleanup
  printf -v cleanup 'rm -rf -- %q' "$private_work"
  trap "$cleanup" EXIT
  cp -- "$zip" "$private_work/factory.zip"
  verify_factory_digest "$private_work/factory.zip"
  say "Unpacking the factory images"
  unzip -q "$private_work/factory.zip" -d "$private_work"
  local fdirs=("$private_work"/husky-factory-*/)
  [ "${#fdirs[@]}" -eq 1 ] || die "expected one factory image directory"
  local fdir="${fdirs[0]}"
  [ -f "$fdir/flash-all.sh" ] || die "no flash-all.sh in the factory zip"
  say "Running GrapheneOS's flash-all.sh (keep the cable in; the phone reboots to the bootloader several times)"
  (cd "$fdir" && bash ./flash-all.sh)
  rm -rf -- "$private_work"
  trap - EXIT

  cat <<EOF

==> Flashed. The phone is in the bootloader.

Next:
  1. Choose "Start" on the phone. It boots PlaitOS (the first boot takes a few minutes). It shows an orange
     "unlocked bootloader" warning for now: that is expected until you lock.
  2. Check it boots and works. Do NOT restore anything yet: locking wipes the phone again.
  3. Turn the phone off, start it in the bootloader (Volume Down), and run:  scripts/flash-rom.sh lock
EOF
}

cmd_lock() {
  check_fastboot
  [ -f "$KEY_PKMD" ] || die "no PlaitOS AVB key at $KEY_PKMD"
  local unlocked
  unlocked="$(check_phone | tail -1)"
  [ "$unlocked" = yes ] || die "the bootloader is already locked"
  cat <<EOF

Locking the bootloader:
  - wipes the phone again (that is why nothing should be restored before this step)
  - from then on the phone only boots PlaitOS signed with your keys in ~/plait-keys: keep them safe; without them
    you can never update it, only unlock (another wipe) and flash something else
  - the phone asks you to confirm on its screen (Volume keys to choose, Power to select)
EOF
  confirm LOCK "Lock the bootloader now?"
  fastboot flashing lock
  cat <<EOF

==> Confirm "Lock the bootloader" on the phone, then start it.

On every boot it shows a yellow "Your device is loading a different operating system" screen with an ID.
That ID (the full SHA-256 of the verified boot key on a Pixel 8 Pro) must be the PlaitOS key hash:
  $(fingerprint)
Then finish setup, and in Settings > System > Developer options check "OEM unlocking" is OFF (so no one can unlock it).
Restore your apps and phone data with Plait Backup.
EOF
}

case "${1:-}" in
  check) shift; cmd_check "$@" ;;
  flash) shift; cmd_flash "$@" ;;
  lock) shift; cmd_lock ;;
  *) sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
