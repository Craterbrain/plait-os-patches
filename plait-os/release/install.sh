#!/usr/bin/env bash
# PlaitOS command-line installer for the Pixel 8 Pro (husky).
#
# PlaitOS is built on GrapheneOS but is not affiliated with, endorsed by or supported by GrapheneOS: report PlaitOS
# problems at https://github.com/Craterbrain/plait-os-patches/issues, not to GrapheneOS.
#
# It follows the steps of the GrapheneOS command-line install guide (https://grapheneos.org/install/cli), in the
# same order, and stops on the first problem:
#
#   1. fastboot is 35.0.1 or newer; ssh-keygen and bsdtar are installed
#   2. the install zip's signature is checked against the PlaitOS release key (ssh-keygen -Y verify)
#   3. the phone in fastboot mode is a husky; its bootloader is unlocked (fastboot flashing unlock, if you agree)
#   4. the zip is extracted and its own flash-all.sh is run, unchanged
#   5. the bootloader is locked again (fastboot flashing lock, if you agree)
#   6. the boot key hash the phone must show is printed
#
# Unlocking and locking each ERASE THE PHONE. Back up first.
#
# Usage: put husky-install-<version>.zip, husky-install-<version>.zip.sig and allowed_signers in one folder, then
#   bash install.sh [husky-install-<version>.zip]
set -euo pipefail

DEVICE=husky
IDENTITY=plaitos-release
NAMESPACE="factory images"
# The PlaitOS release signing key. allowed_signers must hold exactly this key: if you got this script from a
# different place than the downloads, that is a second, independent check of the key.
RELEASE_KEY="ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIAjJ+owLdPVOWI2jXHdVPcSbAzBaVhm0NPq3/x2KW8Yt"

die() { echo; echo "error: $*" >&2; exit 1; }
step() { echo; echo "==> $*"; }

confirm() {
  local reply
  echo
  echo "$1"
  read -r -p "Type yes to go on: " reply
  [ "$reply" = yes ] || die "stopped (nothing more was done)"
}

# ------------------------------------------------------------------ 1. tools
echo "PlaitOS installer for the Pixel 8 Pro (husky)."
echo "PlaitOS is built on GrapheneOS but is not affiliated with, endorsed by or supported by GrapheneOS."
echo "Report PlaitOS problems at https://github.com/Craterbrain/plait-os-patches/issues"

step "Checking the tools"
command -v fastboot >/dev/null ||
  die "fastboot not found. Arch: sudo pacman -S android-tools. Others: https://developer.android.com/tools/releases/platform-tools"
FASTBOOT_VERSION="$(fastboot --version | sed -n 's/^fastboot version \([0-9]*\.[0-9]*\.[0-9]*\).*/\1/p' | head -1)"
IFS=. read -r fv_major fv_minor fv_patch <<<"${FASTBOOT_VERSION:-0.0.0}"
if (( fv_major * 10000 + fv_minor * 100 + fv_patch < 350001 )); then
  die "fastboot ${FASTBOOT_VERSION:-unknown} is older than the minimum supported version (35.0.1)"
fi
echo "fastboot $FASTBOOT_VERSION"
command -v ssh-keygen >/dev/null || die "ssh-keygen not found. Arch: sudo pacman -S openssh. Debian/Ubuntu: sudo apt install openssh-client"
command -v bsdtar >/dev/null || die "bsdtar not found. Arch: sudo pacman -S libarchive. Debian/Ubuntu: sudo apt install libarchive-tools"

# ------------------------------------------------------------------ 2. signature
if [ $# -ge 1 ]; then
  ZIP="$1"
else
  shopt -s nullglob
  zips=("$DEVICE"-install-*.zip)
  shopt -u nullglob
  [ "${#zips[@]}" -eq 1 ] || die "put exactly one $DEVICE-install-<version>.zip in this folder, or name it: bash install.sh FILE"
  ZIP="${zips[0]}"
fi
[ -f "$ZIP" ] || die "no such file: $ZIP"
case "$(basename "$ZIP")" in
  "$DEVICE"-install-*.zip) ;;
  *) die "$ZIP is not a $DEVICE install zip ($DEVICE-install-<version>.zip)" ;;
esac
[ -f "$ZIP.sig" ] || die "no signature: download $(basename "$ZIP").sig next to it"
SIGNERS="$(dirname "$ZIP")/allowed_signers"
[ -f "$SIGNERS" ] || SIGNERS=allowed_signers
[ -f "$SIGNERS" ] || die "no allowed_signers file: download it next to the install zip"

step "Verifying $(basename "$ZIP")"
[ "$(cat "$SIGNERS")" = "$IDENTITY $RELEASE_KEY" ] ||
  die "allowed_signers is not the PlaitOS release key this script expects. Do not install."
ssh-keygen -Y verify -f "$SIGNERS" -I "$IDENTITY" -n "$NAMESPACE" -s "$ZIP.sig" < "$ZIP" ||
  die "the signature does not match. Do not install: download the files again."

# ------------------------------------------------------------------ 3. phone
step "Looking for the phone in fastboot mode"
echo "Turn the phone off, then hold Volume Down while it starts, until it shows \"Fastboot Mode\"."
echo "Connect it with a USB cable straight to the computer (no hub)."
for _ in $(seq 1 120); do fastboot devices | grep -q . && break; sleep 1; done
count="$(fastboot devices | grep -c . || true)"
[ "$count" -ge 1 ] || die "no phone in fastboot mode. On Linux, install the udev rules (Arch: android-udev) and reconnect."
[ "$count" -eq 1 ] || die "more than one phone in fastboot mode: connect only the one to install"

getvar() { fastboot getvar "$1" 2>&1 | sed -n "s/^$1: *//p" | head -1; }
product="$(getvar product)"
[ "$product" = "$DEVICE" ] ||
  die "these images are for $DEVICE and the connected phone is '$product'. Flashing them would likely brick it."
echo "Phone: $product, serial $(getvar serialno)"

if [ "$(getvar unlocked)" != yes ]; then
  step "Unlocking the bootloader"
  echo "In Android, Settings > System > Developer options > OEM unlocking must be on."
  echo "(Turn on Developer options by tapping Settings > About phone > Build number several times.)"
  confirm "Unlocking ERASES EVERYTHING on the phone. Confirm it on the phone afterwards with the volume and power keys."
  fastboot flashing unlock || true
  echo "Waiting for you to confirm on the phone..."
  for _ in $(seq 1 120); do [ "$(getvar unlocked)" = yes ] && break; sleep 2; done
  [ "$(getvar unlocked)" = yes ] || die "the bootloader is still locked"
fi

# ------------------------------------------------------------------ 4. flash
confirm "Installing PlaitOS ERASES EVERYTHING on the phone. Do not touch the phone until it finishes."
step "Extracting $(basename "$ZIP")"
DIR="$(basename "$ZIP" .zip)"
[ ! -e "$DIR" ] || die "$DIR already exists here: move it away first"
bsdtar xvf "$ZIP"
[ -f "$DIR/flash-all.sh" ] && [ -f "$DIR/avb_pkmd.bin" ] || die "$DIR does not look like a PlaitOS install folder"
BOOT_KEY_HASH="$(sha256sum < "$DIR/avb_pkmd.bin" | cut -d' ' -f1)"

step "Flashing (the phone reboots to the bootloader several times)"
mkdir -p "$DIR/tmp"
(cd "$DIR" && TMPDIR="$PWD/tmp" bash flash-all.sh)

# ------------------------------------------------------------------ 5. lock
step "Locking the bootloader"
echo "Locking keeps the phone booting only PlaitOS signed with the PlaitOS keys (verified boot)."
confirm "Locking ERASES the phone again (it is still empty). Confirm it on the phone afterwards."
fastboot flashing lock || true
echo "Waiting for you to confirm on the phone..."
for _ in $(seq 1 120); do [ "$(getvar unlocked)" = no ] && break; sleep 2; done
[ "$(getvar unlocked)" = no ] || die "the bootloader is still unlocked: run  fastboot flashing lock  again"

# ------------------------------------------------------------------ 6. after
cat <<EOF

==> PlaitOS is installed and the bootloader is locked.

1. On the phone, choose Start (the default) with the power button. The first boot takes a few minutes.
2. Every boot shows a yellow "Your device is loading a different operating system" notice with an ID.
   That ID must be this PlaitOS verified boot key hash:
     $BOOT_KEY_HASH
   If it is different, the phone is not running a PlaitOS release: stop using it and reinstall.
3. At the end of setup, leave "OEM unlocking" OFF. It can be changed later in Developer options.

You can delete the $DIR folder now.
Problems with PlaitOS: https://github.com/Craterbrain/plait-os-patches/issues (not GrapheneOS)
EOF
