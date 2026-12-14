#!/usr/bin/env bash
# Regenerate signed OTAs for PlaitOS (husky) from builds that are ALREADY signed in the source tree's
# releases/ directory. It reuses the signed target_files -- no Soong rebuild -- so it finishes in minutes
# (a full OTA) to tens of minutes (an incremental, which block-diffs two 4.5 GB images). It never flashes.
#
#   scripts/make-ota.sh full [BUILD]            a full OTA for BUILD        (default BUILD: newest signed build)
#   scripts/make-ota.sh inc  [BASE] [BUILD]     an incremental OTA BASE->BUILD
#                                               (default BUILD: newest signed; default BASE: newest signed older than BUILD)
#   scripts/make-ota.sh list                    the signed builds it can use, newest first
#
# A full OTA is the whole image set, installable on any prior version. An incremental OTA is a diff from one
# specific build to another: far smaller to download, but only installable on a phone running exactly BASE.
#
# Output lands in work/rom-<BUILD>/ next to the release's other artifacts (override with DEST=/some/dir), and
# SHA256SUMS there is refreshed. Keys: ~/plait-keys/husky (keys.pass, mode 600); the passphrase is used only to
# decrypt the OTA signing key into /dev/shm for the one ota_from_target_files run, and is never printed.
#
# Public releases: scripts/sign-public.sh inc (runs this with the public tree, keys and work/public-<BUILD>/).
#
# Env: SRC (source tree), KEYS (key dir), WORK_DIR + WORK_PREFIX (output <dir>/<prefix>-<BUILD>/, default
#   work/rom-<BUILD>/; an empty prefix gives <dir>/<BUILD>/), OTA_TMP (scratch for the diff, default ~/.cache/plait-tmp; keep it on
#   disk, not RAM -- an incremental needs several GB). Run a long one under watchdog:  scripts/start-ota inc
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
KEYS="${KEYS:-$HOME/plait-keys/husky}"
DEVICE=husky

say() { printf '\n== %s (%s) ==\n' "$1" "$(date +%H:%M:%S)"; }
die() { echo "ERROR: $*" >&2; exit 1; }

reldir()    { echo "$SRC/releases/$1/release-$DEVICE-$1"; }
signed_tf() { echo "$(reldir "$1")/$DEVICE-target_files.zip"; }           # the SIGNED target_files, left by generate-release.sh

# Signed builds, newest first. Build numbers lead with yyyymmddHHMM (then an optional .<securitypatch>), a
# fixed-width digit prefix, so a lexical sort orders them by build time just as a numeric one would.
signed_builds() {
  local d b
  for d in "$SRC"/releases/*/; do
    [ -d "$d" ] || continue
    b="$(basename "$d")"
    [ -f "$(signed_tf "$b")" ] && echo "$b"
  done | sort -r
}
latest_signed() { signed_builds | head -1; }
prior_signed() {                                        # newest signed build that sorts before $1
  local t="$1" b
  while read -r b; do [[ "$b" < "$t" ]] && { echo "$b"; return; }; done < <(signed_builds)
}

MODE="${1:-}"; shift || true
case "$MODE" in
  list)
    say "Signed builds in $SRC/releases (newest first)"
    b="$(signed_builds)"; [ -n "$b" ] && echo "$b" | sed 's/^/  /' || echo "  (none yet -- build and sign one first)"
    exit 0 ;;
  full)
    BUILD="${1:-$(latest_signed)}"
    [ -n "$BUILD" ] || die "no signed builds in $SRC/releases (run a build + sign first)"
    BASE="" ;;
  inc)
    if [ $# -ge 2 ]; then BASE="$1"; BUILD="$2"
    elif [ $# -eq 1 ]; then BUILD="$1"; BASE="$(prior_signed "$BUILD")"
    else BUILD="$(latest_signed)"; BASE="$(prior_signed "$BUILD")"; fi
    [ -n "$BUILD" ] || die "no signed builds in $SRC/releases (run a build + sign first)"
    [ -n "$BASE" ]  || die "no earlier signed build to diff from -- an incremental OTA needs a second signed build. Have: $(signed_builds | tr '\n' ' ')"
    [ "$BASE" != "$BUILD" ] || die "base and target are the same build ($BUILD)"
    [[ "$BASE" < "$BUILD" ]] || die "base $BASE is not older than target $BUILD (an incremental must go forward)" ;;
  ""|-h|--help) sed -n '2,27p' "$0"; exit 0 ;;
  *) die "unknown mode '$MODE' (full | inc | list)" ;;
esac

# ---------------------------------------------------------------- checks
[ -d "$SRC/build/soong" ] || die "no source tree at $SRC"
for f in releasekey.pk8 releasekey.x509.pem avb.pem keys.pass; do
  [ -f "$KEYS/$f" ] || die "missing key file $KEYS/$f"
done
[ "$(stat -c %a "$KEYS/keys.pass")" = 600 ] || die "$KEYS/keys.pass must be mode 600"
TF="$(signed_tf "$BUILD")"
[ -f "$TF" ] || die "no signed target_files for $BUILD at $TF (that build was not signed)"
if [ -n "$BASE" ]; then
  BASE_TF="$(signed_tf "$BASE")"
  [ -f "$BASE_TF" ] || die "no signed target_files for base $BASE at $BASE_TF"
fi
# One heavy job at a time: a Soong/ninja build already running would fight this diff for memory.
if pgrep -f 'out/host/linux-x86/bin/(soong_ui|ninja|siso)|out/soong/.*soong_build' >/dev/null 2>&1; then
  die "a Soong/ninja build is running (watchdog-status ...); wait for it to finish"
fi

RELOUT="$(reldir "$BUILD")"
if [ ! -x "$RELOUT/bin/ota_from_target_files" ]; then          # unpack otatools if this release dir was cleaned
  OT="$SRC/releases/$BUILD/$DEVICE-otatools.zip"
  [ -f "$OT" ] || die "otatools are not unpacked in $RELOUT and $OT is missing"
  say "Unpacking otatools for $BUILD"
  unzip -q -o "$OT" -d "$RELOUT"
fi

# ---------------------------------------------------------------- keys (decrypted copy in RAM, for this run only)
KEY_DIR="$(mktemp -d /dev/shm/plait-ota-keys.XXXXXX)"
trap 'rm -rf "${KEY_DIR:?}"' EXIT
cp "$KEYS"/* "$KEY_DIR"/
( password="$(cat "$KEYS/keys.pass")" "$SRC/script/decrypt-keys" "$KEY_DIR" >/dev/null 2>&1 ) \
  || die "the keys do not decrypt with keys.pass"

# ---------------------------------------------------------------- generate
# Same environment generate-release.sh gives ota_from_target_files: the tree's build-tools and the release's own bin/.
export PATH="$SRC/prebuilts/build-tools/linux-x86/bin:$SRC/prebuilts/build-tools/path/linux-x86:$RELOUT/bin:$PATH"
export TMPDIR="${OTA_TMP:-$HOME/.cache/plait-tmp}"; mkdir -p "$TMPDIR"
cd "$RELOUT"

if [ -z "$BASE" ]; then
  OUT="$DEVICE-ota_update-$BUILD.zip"
  say "Full OTA for $BUILD"
  ota_from_target_files -k "$KEY_DIR/releasekey" "$DEVICE-target_files.zip" "$OUT"
  ( cd "$SRC" && script/generate-metadata "$RELOUT/$OUT" ) >/dev/null 2>&1 || echo "note: generate-metadata skipped (server channel files not written)"
else
  OUT="$DEVICE-incremental-$BASE-$BUILD.zip"
  say "Incremental OTA  $BASE -> $BUILD"
  # Same invocation as GrapheneOS's script/generate-delta.sh. No --override_timestamp: PlaitOS builds share one
  # cached BUILD_DATETIME, and equal timestamps are already accepted by releasetools (only older is a downgrade),
  # update_engine (refuses only old > new) and the Updater (refuses only older). That flag means --downgrade in
  # this releasetools: with equal timestamps it aborts ("no downgrade detected"), otherwise it marks a downgrade.
  ota_from_target_files -k "$KEY_DIR/releasekey" -i "$BASE_TF" "$DEVICE-target_files.zip" "$OUT"
fi
[ -f "$RELOUT/$OUT" ] || die "ota_from_target_files produced no $OUT"

# ---------------------------------------------------------------- check (the Updater's rules + an offline apply)
# Nothing reaches work/ unless the PlaitOS Updater would accept it on the right phone.
"$HERE/scripts/check-ota.sh" "$RELOUT/$OUT" "$BUILD" ${BASE:+"$BASE"} \
  || { rm -f -- "$RELOUT/$OUT"; die "$OUT failed the compatibility check (removed); see above"; }

# ---------------------------------------------------------------- collect
# The copy in work/ gets a short name: the build number's time part only (202611290501, not 202611290501.20261101),
# so an incremental doesn't spell out the security patch twice. The patch level stays in the build number on the
# phone and in the OTA's metadata. releases/ keeps GrapheneOS's own names.
short() { echo "${1%%.*}"; }
if [ -z "$BASE" ]; then NAME="$DEVICE-ota-$(short "$BUILD").zip"; else NAME="$DEVICE-inc-$(short "$BASE")-to-$(short "$BUILD").zip"; fi
# WORK_DIR / WORK_PREFIX: scripts/sign-public.sh sends public OTAs to ~/plaitos-public/dist/<BUILD>/ (empty prefix)
WP="${WORK_PREFIX-rom}"
DEST="${DEST:-${WORK_DIR:-$HERE/work}/${WP:+$WP-}$BUILD}"
mkdir -p "$DEST"
cp -f "$RELOUT/$OUT" "$DEST/$NAME"
( cd "$DEST" && find . -maxdepth 1 -type f ! -name SHA256SUMS -printf '%f\0' | sort -z | xargs -0 sha256sum > SHA256SUMS )
SIZE="$(du -h "$DEST/$NAME" | cut -f1)"

say "Done"
cat <<EOF
OTA:     $DEST/$NAME ($SIZE)
Type:    $([ -z "$BASE" ] && echo "full -- installable on any prior PlaitOS build" || echo "incremental -- installs ONLY on a phone running $BASE")
Signed:  $KEYS (OTA signing key: releasekey)
Sideload it with the PlaitOS Updater (install from file) or recovery; nothing was flashed.
EOF
