#!/usr/bin/env bash
# Signs a build you have been running with the PUBLIC key set, for release. The same unsigned target files your
# phone's build was signed from go through GrapheneOS's own generate-release.sh again, only with
# ~/plait-keys/husky-public: the code is identical, only the signatures differ.
#
#   scripts/sign-public.sh [BUILD]          sign BUILD (default: the newest build) -> $PUBLIC_OUT/<BUILD>/
#   scripts/sign-public.sh inc [BASE] [BUILD]
#                                           incremental public OTA BASE -> BUILD (both signed here first;
#                                           defaults: the two newest public builds)
#   scripts/sign-public.sh prune [--keep N] [--dry-run]   keep only the N newest public builds (default 2)
#
# Watchdog presets: public-ota (sign the newest build: public full OTA + install set), pinc-ota (inc with defaults).
#
# Public releases are signed in their own tree, PUBLIC_ROOT (default ~/plaitos-public), which links the GrapheneOS
# tree's script/ build/ prebuilts/ external/ and has its own releases/ and keys/husky -> the public keys. The public
# release files go to PUBLIC_OUT (default ~/plaitos-public/dist), outside the plait-os project. Your personal
# releases/ and work/rom-*/ are never touched, and the personal keys are refused here.
#
# $PUBLIC_OUT/<BUILD>/ is the public install set: husky-install-<BUILD>.zip + .sig (ssh-keygen -Y sign,
# "factory images", release signing key id_ed25519), allowed_signers, install.sh, the full OTA, SHA256SUMS.
# Only public files: nothing from the key folders is copied.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
PUBLIC_ROOT="${PUBLIC_ROOT:-$HOME/plaitos-public}"
PUBLIC_OUT="${PUBLIC_OUT:-$PUBLIC_ROOT/dist}"
PUBLIC_KEYS="${PUBLIC_KEYS:-$HOME/plait-keys/husky-public}"
PERSONAL_KEYS="${PERSONAL_KEYS:-$HOME/plait-keys/husky}"
DEVICE=husky
IDENTITY=plaitos-release
NAMESPACE="factory images"
SIGNERS="$HERE/release/allowed_signers"

die() { echo "ERROR: $*" >&2; exit 1; }
say() { printf '\n== %s (%s) ==\n' "$1" "$(date +%H:%M:%S)"; }
sums() { ( cd "$1" && find . -maxdepth 1 -type f ! -name SHA256SUMS -printf '%f\0' | sort -z | xargs -0 sha256sum > SHA256SUMS ); }

check_keys() {
  local f
  for f in releasekey.pk8 releasekey.x509.pem platform.pk8 shared.pk8 media.pk8 networkstack.pk8 bluetooth.pk8 \
           nfc.pk8 sdk_sandbox.pk8 gmscompat_lib.pk8 avb.pem avb_pkmd.bin keys.pass id_ed25519 id_ed25519.pub; do
    [ -f "$PUBLIC_KEYS/$f" ] || die "missing $PUBLIC_KEYS/$f (make the set with scripts/make-keys.sh)"
  done
  [ "$(stat -c %a "$PUBLIC_KEYS/keys.pass")" = 600 ] || die "$PUBLIC_KEYS/keys.pass must be mode 600"
  # Never the personal set: a different AVB key and a different release key
  if [ -f "$PERSONAL_KEYS/avb_pkmd.bin" ]; then
    ! cmp -s "$PUBLIC_KEYS/avb_pkmd.bin" "$PERSONAL_KEYS/avb_pkmd.bin" || die "$PUBLIC_KEYS has the PERSONAL AVB key"
    ! cmp -s "$PUBLIC_KEYS/releasekey.x509.pem" "$PERSONAL_KEYS/releasekey.x509.pem" ||
      die "$PUBLIC_KEYS has the PERSONAL release key"
  fi
  [ "$(cut -d' ' -f1-2 "$PUBLIC_KEYS/id_ed25519.pub")" = "$(cut -d' ' -f2-3 "$SIGNERS")" ] ||
    die "release/allowed_signers is not the public half of $PUBLIC_KEYS/id_ed25519"
}

# The separate signing tree (links only, plus its own releases/ and keys/)
setup_root() {
  mkdir -p "$PUBLIC_ROOT/releases" "$PUBLIC_ROOT/keys"
  local d
  for d in script build prebuilts external; do
    [ -e "$PUBLIC_ROOT/$d" ] || ln -s "$SRC/$d" "$PUBLIC_ROOT/$d"
    [ "$(readlink -f "$PUBLIC_ROOT/$d")" = "$(readlink -f "$SRC/$d")" ] || die "$PUBLIC_ROOT/$d does not point into $SRC"
  done
  ln -sfn "$PUBLIC_KEYS" "$PUBLIC_ROOT/keys/$DEVICE"
}

cmd_sign() {
  local build="${1:-}"
  if [ -z "$build" ]; then
    build="$(for d in "$SRC"/releases/*/; do [ -f "$d/$DEVICE-target_files.zip" ] && basename "$d"; done | sort | tail -1)"
    [ -n "$build" ] || die "no builds in $SRC/releases"
  fi
  local in="$SRC/releases/$build"
  [ -f "$in/$DEVICE-target_files.zip" ] && [ -f "$in/$DEVICE-otatools.zip" ] || die "no unsigned target files for $build in $in"
  [ -f "$in/release-$DEVICE-$build/$DEVICE-ota_update-$build.zip" ] ||
    die "$build has no personal signed release: only sign builds you have built and run"
  check_keys
  setup_root

  say "Signing $build with the public keys ($PUBLIC_KEYS)"
  local out="$PUBLIC_ROOT/releases/$build"
  mkdir -p "$out"
  # Reflinks on btrfs: no extra space for the 4+ GB inputs
  cp --reflink=auto -f "$in/$DEVICE-target_files.zip" "$in/$DEVICE-otatools.zip" "$out/"
  local sign_tmp="${SIGN_TMP:-$HOME/.cache/plait-tmp}"; mkdir -p "$sign_tmp"
  ( cd "$PUBLIC_ROOT"
    export TMPDIR="$sign_tmp" KEYS="$PUBLIC_KEYS" SSH_ASKPASS="$HERE/scripts/keys-askpass.sh" SSH_ASKPASS_REQUIRE=force
    password="$(cat "$PUBLIC_KEYS/keys.pass")" script/generate-release.sh "$DEVICE" "$build" </dev/null )

  local rel="$out/release-$DEVICE-$build"
  local zip="$rel/$DEVICE-install-$build.zip" ota="$rel/$DEVICE-ota_update-$build.zip"
  [ -f "$zip" ] && [ -f "$zip.sig" ] && [ -f "$ota" ] || die "generate-release.sh did not make the signed install zip and OTA"

  say "Checking the public release"
  ssh-keygen -Y verify -f "$SIGNERS" -I "$IDENTITY" -n "$NAMESPACE" -s "$zip.sig" < "$zip"
  local inner; inner="$(unzip -Z1 "$zip" | grep '/avb_pkmd\.bin$')"
  unzip -p "$zip" "$inner" | cmp -s - "$PUBLIC_KEYS/avb_pkmd.bin" || die "the install zip does not carry the public AVB key"
  # vbmeta must be signed by the public AVB key
  local vb="$PUBLIC_ROOT/.vbmeta-check.img"
  unzip -p "$zip" "$(unzip -Z1 "$zip" | grep '/vbmeta\.img$')" > "$vb"
  local want have
  want="$(sha1sum < "$PUBLIC_KEYS/avb_pkmd.bin" | cut -d' ' -f1)"
  have="$(python3 "$SRC/external/avb/avbtool.py" info_image --image "$vb" | sed -n 's/^Public key (sha1): *//p')"
  rm -f "$vb"
  [ "$want" = "$have" ] || die "vbmeta.img is not signed with the public AVB key ($have)"
  # Same build, other keys: the install zip must hold the same files as the personal one
  local personal="$in/release-$DEVICE-$build/$DEVICE-install-$build.zip"
  if [ -f "$personal" ]; then
    diff <(unzip -Z1 "$personal" | sort) <(unzip -Z1 "$zip" | sort) >/dev/null ||
      die "the public install zip holds different files than the personal one"
  fi
  echo "signature, AVB key, vbmeta and file list ok"

  local dest="$PUBLIC_OUT/$build"
  mkdir -p "$dest"
  cp --reflink=auto -f "$zip" "$zip.sig" "$ota" "$dest/"
  cp -f "$SIGNERS" "$HERE/release/install.sh" "$dest/"
  sums "$dest"
  say "Public release $build"
  cat "$dest/SHA256SUMS"
  cat <<EOF

Public install set: $dest
Boot screen ID (AVB key hash): $(sha256sum < "$PUBLIC_KEYS/avb_pkmd.bin" | cut -d' ' -f1)
Incremental OTA from the previous public build: scripts/sign-public.sh inc
EOF
}

# Like start-ota: never alongside a Soong/ninja build (memory, and public-full switches the tree's branches)
if [ "${1:-}" != -h ] && [ "${1:-}" != --help ] && [ "${1:-}" != prune ] &&
   pgrep -f 'out/host/linux-x86/bin/(soong_ui|ninja|siso)|out/soong/.*soong_build' >/dev/null 2>&1; then
  die "a Soong/ninja build is running (rom-full or public-full?); wait for it to finish"
fi

case "${1:-}" in
  inc)
    shift
    check_keys; setup_root
    # make-ota.sh, pointed at the public tree and keys; the base must be a PUBLIC build (what public phones run)
    SRC="$PUBLIC_ROOT" KEYS="$PUBLIC_KEYS" WORK_DIR="$PUBLIC_OUT" WORK_PREFIX= exec "$HERE/scripts/make-ota.sh" inc "$@" ;;
  prune)
    shift
    SRC="$PUBLIC_ROOT" WORK_DIR="$PUBLIC_OUT" WORK_PREFIX= exec "$HERE/scripts/prune-builds.sh" "$@" ;;
  -h|--help) sed -n '2,19p' "$0" | sed 's/^# \{0,1\}//' ;;
  *) cmd_sign "$@" ;;
esac
