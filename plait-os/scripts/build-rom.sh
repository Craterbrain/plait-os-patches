#!/usr/bin/env bash
# Builds the PlaitOS ROM for the Pixel 8 Pro (husky) and signs it with the PlaitOS release keys.
# Never flashes, relocks or wipes anything: the result is a signed OTA and factory images in work/rom-<build>/.
#
#   scripts/build-rom.sh --check          preflight only (tree, keys, memory, disk, no other build running)
#   scripts/build-rom.sh                  build and stage the apps, sync the overlay, build, sign (the whole thing;
#                                         NO_STAGE=1 keeps the apps already staged)
#   scripts/build-rom.sh --skip-build     sign what the last build left in out/ (e.g. after changing keys)
#   For a remote build, supply --from-target-files TF.zip --otatools OT.zip
#   and --target-files-sha256 HASH --otatools-sha256 HASH from trusted build provenance.
#   scripts/build-rom.sh --skip-sign      build and collect the unsigned target files only
#
# Run it long-lived, with notification (a full build is hours):
#   setsid nohup watchdog --notify rom-build -- scripts/build-rom.sh >/dev/null 2>&1 &
#   watchdog-status rom-build
#
# Environment: PROFILE=release|fast (default release: LTO + CFI, a hardened image; fast is for testing only and
#   is refused for signing unless FORCE_FAST=1), NINJA_HIGHMEM_NUM_JOBS (default 3; if the build is killed for
#   memory, run again with 1: ninja resumes, nothing is lost), SRC (the source tree), KEYS (the key directory).
#
# Keys: ~/plait-keys/husky (GrapheneOS layout + keys.pass, the one passphrase). The passphrase is read from keys.pass
# into the environment of the signing step only; it is never printed.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
KEYS="${KEYS:-$HOME/plait-keys/husky}"
PROFILE="${PROFILE:-release}"
DEVICE=husky
PRODUCT=plait_husky
LUNCH="${LUNCH:-$PRODUCT-cur-user}"

DO_BUILD=1 DO_SIGN=1 CHECK_ONLY=0 EXT_TF="" EXT_OT="" TF_SHA256="" OT_SHA256=""
while [ $# -gt 0 ]; do
  a="$1"; shift
  case "$a" in
    --from-target-files) EXT_TF="$(realpath "${1:?--from-target-files needs a file}")"; DO_BUILD=0; shift ;;
    --otatools) EXT_OT="$(realpath "${1:?--otatools needs a file}")"; shift ;;
    --target-files-sha256) TF_SHA256="${1:?--target-files-sha256 needs a digest}"; shift ;;
    --otatools-sha256) OT_SHA256="${1:?--otatools-sha256 needs a digest}"; shift ;;
    --check) CHECK_ONLY=1 ;;
    --skip-build) DO_BUILD=0 ;;
    --skip-sign) DO_SIGN=0 ;;
    -h|--help) sed -n '2,22p' "$0"; exit 0 ;;
    *) echo "unknown option $a (see --help)"; exit 2 ;;
  esac
done

say() { printf '\n== %s (%s) ==\n' "$1" "$(date +%H:%M:%S)"; }
die() { echo "ERROR: $*" >&2; exit 1; }

# ---------------------------------------------------------------- preflight
preflight() {
  say "Preflight"
  [ -d "$SRC/build/soong" ] || die "no source tree at $SRC"
  for f in releasekey.pk8 releasekey.x509.pem platform.pk8 shared.pk8 media.pk8 networkstack.pk8 \
           bluetooth.pk8 nfc.pk8 sdk_sandbox.pk8 gmscompat_lib.pk8 avb.pem avb_pkmd.bin keys.pass; do
    [ -f "$KEYS/$f" ] || die "missing key file $KEYS/$f"
  done
  [ "$(stat -c %a "$KEYS/keys.pass")" = 600 ] || die "$KEYS/keys.pass must be mode 600"

  # The passphrase must open the keys with GrapheneOS's own tool (a throwaway copy in RAM)
  local t; t="$(mktemp -d /dev/shm/plait-rom-keycheck.XXXXXX)"
  cp "$KEYS"/* "$t"/
  if ! ( password="$(cat "$KEYS/keys.pass")" "$SRC/script/decrypt-keys" "$t" >/dev/null 2>&1 ); then
    rm -rf "${t:?}"; die "the keys do not decrypt with keys.pass"
  fi
  rm -rf "${t:?}"
  echo "keys: decrypt ok"

  # One build at a time: Soong/ninja already running means a second one would fight over out/ and memory
  if pgrep -f 'out/host/linux-x86/bin/(soong_ui|ninja|siso)|out/soong/.*soong_build' >/dev/null 2>&1; then
    die "another Soong/ninja build is running (watchdog-status ...); wait for it to finish"
  fi

  local avail_gb free_gb
  avail_gb=$(awk '/MemAvailable/ {print int($2/1048576)}' /proc/meminfo)
  free_gb=$(df -BG --output=avail "$SRC" | tail -1 | tr -dc 0-9)
  echo "memory available: ${avail_gb} GB, disk free: ${free_gb} GB"
  local swap_gb; swap_gb=$(awk '/SwapTotal/ {print int($2/1048576)}' /proc/meminfo)
  echo "swap total: ${swap_gb} GB (the build is held under 88% of memory by the PlaitOS soong_ui patch)"
  grep -q "PlaitOS memory budget" "$SRC/build/soong/ui/build/config.go" 2>/dev/null \
    || echo "WARNING: the soong_ui memory-budget patch is not in the tree (patches/build_soong): a full build may be killed for memory"
  [ "$avail_gb" -ge 14 ] || echo "WARNING: under 14 GB of RAM available; close things first or use NINJA_HIGHMEM_NUM_JOBS=1"
  # 120 GB is for a fresh out/. A tree that has been built before already holds most of that, and the build reuses it: count it.
  local out_gb=0; [ -d "$SRC/out" ] && out_gb=$(du -s --block-size=1G "$SRC/out" 2>/dev/null | cut -f1)
  [ $((free_gb + out_gb)) -ge 120 ] && [ "$free_gb" -ge 40 ] \
    || die "need 120 GB for out/ counting what is already in it, and at least 40 GB free (have ${free_gb} GB free, ${out_gb} GB in out/)"

  # The patch records must match the tree: uncommitted changes would be built but not recorded
  local dirty=""
  for r in build/soong frameworks/base frameworks/native frameworks/libs/systemui external/zstd packages/apps/Settings \
           packages/apps/Launcher3 packages/apps/ThemePicker branding \
           packages/apps/SetupWizard2 packages/apps/Dialer packages/apps/Updater; do
    [ -z "$(git -C "$SRC/$r" status --porcelain 2>/dev/null)" ] || dirty="$dirty $r"
  done
  [ -z "$dirty" ] || echo "WARNING: uncommitted changes in:$dirty (they will be built, but are in no patch record)"

  if [ "$PROFILE" != release ] && [ "$DO_SIGN" = 1 ] && [ "${FORCE_FAST:-0}" != 1 ]; then
    die "PROFILE=$PROFILE builds an unhardened image (no LTO/CFI); set FORCE_FAST=1 to sign it anyway for testing"
  fi
  echo "profile: $PROFILE, product: $LUNCH"
}

[ -z "$EXT_TF$EXT_OT" ] || { [ -f "$EXT_TF" ] && [ -f "$EXT_OT" ] || { echo "give both --from-target-files and --otatools (existing files)"; exit 2; }; }
if [ -n "$EXT_TF" ]; then
  [[ "$TF_SHA256" =~ ^[[:xdigit:]]{64}$ && "$OT_SHA256" =~ ^[[:xdigit:]]{64}$ ]] ||
    die "remote signing inputs require both SHA-256 digests from a trusted build record"
elif [ -n "$TF_SHA256$OT_SHA256" ]; then
  die "digest options require remote signing inputs"
fi
preflight
[ "$CHECK_ONLY" = 1 ] && { echo "preflight ok"; exit 0; }

# ---------------------------------------------------------------- memory
# PlaitOS's soong_ui patch (rom-overlay/patches/build_soong) plans the build from the memory that is free when it
# starts: -j, the memory-heavy jobs and soong_build's heap, so the machine stays under 88% (systemd-oomd kills a
# build at 90% swap use; it did, four times, on 2026-11-15). A restart after a kill (watchdog sets WATCHDOG_ATTEMPT)
# leaves more for everything else: 0, 4, then 8 GB extra; ninja resumes where it stopped, so a restart is cheap.
# Set JOBS or NINJA_HIGHMEM_NUM_JOBS yourself to override the plan, PLAIT_MEM_BUDGET=off for stock Soong.
ATTEMPT="${WATCHDOG_ATTEMPT:-1}"
case "$ATTEMPT" in
  1) RESERVE=0 ;;
  2) RESERVE=4 ;;
  *) RESERVE=8 ;;
esac
export PLAIT_MEM_RESERVE_GB="${PLAIT_MEM_RESERVE_GB:-$RESERVE}"
JOBFLAG=(); [ -z "${JOBS:-}" ] || JOBFLAG=("-j$JOBS")
echo "attempt $ATTEMPT: memory reserve +${PLAIT_MEM_RESERVE_GB} GB${JOBS:+, -j$JOBS forced}"

# ---------------------------------------------------------------- build number
# Give every fresh build a unique number so builds, releases/<n>/ and OTAs never collide. GrapheneOS caches
# the first build's number in out/soong/build_number.txt and reuses it for every rebuild in this out/, which
# otherwise overwrites the previous release and hides which OTA the phone is on. yyyymmddHHMM is a plain
# integer (the tooling sorts it numerically), is strictly increasing, and does NOT touch anti-rollback:
# that is the AVB rollback_index (security-patch-derived) and the update_engine timestamp (BUILD_DATETIME),
# both left unchanged. Only a fresh local build gets a new number -- --skip-build reuses what out/ was built
# with, and --from-target-files carries the remote build's own number.
if [ "$DO_BUILD" = 1 ] && [ -z "$EXT_TF" ] && [ -z "${BUILD_NUMBER:-}" ]; then
  # Append the security patch level (yyyymmdd) after a dot so the phone's Build number and the OTA fingerprint
  # say which patch the build carries, e.g. 202611241348.20261101. Both parts stay digits; the leading
  # yyyymmddHHMM keeps it sortable. The patch level does not affect anti-rollback here (that is the AVB
  # rollback_index and BUILD_DATETIME, both untouched) -- it is only part of the version string.
  spl="$(cd "$SRC" && bash -c "source build/envsetup.sh >/dev/null 2>&1; lunch '$LUNCH' >/dev/null 2>&1; get_build_var PLATFORM_SECURITY_PATCH" 2>/dev/null | tr -d -- '-')"
  export BUILD_NUMBER="$(date -u +%Y%m%d%H%M)${spl:+.$spl}"
  echo "build number: $BUILD_NUMBER (unique per build; anti-rollback unaffected)"
fi

# ---------------------------------------------------------------- build
# The overlay goes in first, before lunch: lunch reads the product (vendor/plait) to name the build
if [ "$DO_BUILD" = 1 ]; then
  # Every app is built from its repo first, so the ROM carries them as they are now (NO_STAGE=1: use what is staged)
  if [ "${NO_STAGE:-0}" != 1 ]; then
    say "Building and staging the PlaitOS apps (scripts/stage-apps.sh)"
    "$HERE/scripts/stage-apps.sh" || die "an app did not build (see above); NO_STAGE=1 builds the ROM with the APKs already staged"
  fi
  say "Syncing the PlaitOS overlay (vendor/plait)"
  "$HERE/scripts/sync-vendor.sh"
fi
BUILD_NUMBER="$(cd "$SRC" && bash -c "source build/envsetup.sh >/dev/null 2>&1; lunch '$LUNCH' >/dev/null 2>&1; echo \"\${BUILD_NUMBER:-}\"")"
[ -n "$BUILD_NUMBER" ] || die "could not read BUILD_NUMBER from lunch $LUNCH"
OUTDIR="$SRC/out/target/product/$DEVICE"
echo "build number: $BUILD_NUMBER"

if [ "$DO_BUILD" = 1 ]; then
  say "Building ($PROFILE): vendor boot images, target files, otatools"
  # A change to ENABLE_CFI/DISABLE_LTO rebuilds natives, so never switch profile on an existing out/ casually
  NO_SYNC=1 LUNCH="$LUNCH" "$HERE/scripts/build.sh" "$PROFILE" m "${JOBFLAG[@]}" target-files-package otatools-package
fi

# ---------------------------------------------------------------- collect
if [ -n "$EXT_TF" ]; then
  say "Checking remote build artifacts against pinned digests"
  IMPORT_DIR="$(mktemp -d)"
  trap 'rm -rf -- "$IMPORT_DIR"' EXIT
  cp -- "$EXT_TF" "$IMPORT_DIR/target-files.zip"
  cp -- "$EXT_OT" "$IMPORT_DIR/otatools.zip"
  (cd "$IMPORT_DIR" && printf '%s  %s\n' "${TF_SHA256,,}" target-files.zip "${OT_SHA256,,}" otatools.zip |
    sha256sum --check --strict --status) || die "remote artifact digest mismatch"
  unzip -tq "$IMPORT_DIR/target-files.zip" >/dev/null &&
    unzip -tq "$IMPORT_DIR/otatools.zip" >/dev/null || die "a given zip is damaged"
  build_prop="$(unzip -p "$IMPORT_DIR/target-files.zip" SYSTEM/build.prop)" || die "missing build properties"
  grep -qxF "ro.build.version.incremental=$BUILD_NUMBER" <<<"$build_prop" ||
    die "the target files are not build $BUILD_NUMBER"
  mkdir -p "$SRC/releases/$BUILD_NUMBER"
  mv -f -- "$IMPORT_DIR/target-files.zip" "$SRC/releases/$BUILD_NUMBER/$DEVICE-target_files.zip"
  mv -f -- "$IMPORT_DIR/otatools.zip" "$SRC/releases/$BUILD_NUMBER/$DEVICE-otatools.zip"
  rmdir -- "$IMPORT_DIR"
  trap - EXIT
fi
say "Collecting the build outputs"
cd "$SRC"
if [ -z "$EXT_TF" ]; then
  # Husky is Soong-only from 2026121000. Match GrapheneOS script/finalize.sh.
  intermediates=out/soong/.intermediates
  targets=("$intermediates/build/soong/fsgen/plait_husky_generated_device"/*/target_files.zip)
  [[ ${#targets[@]} -eq 1 && -f ${targets[0]} ]] || { echo "Expected one target_files.zip, got ${targets[*]}" >&2; exit 1; }
  TF="${targets[0]}"
  OT="$intermediates/build/make/tools/otatools_package/otatools-package/linux_glibc_x86_64/gen/otatools.zip"
fi
REL="releases/$BUILD_NUMBER"
mkdir -p "$REL"
# Inspect the binary resource, since upstream and Plait use the same package and APK name.
CHECK_TF="${EXT_TF:+$REL/$DEVICE-target_files.zip}"
CHECK_TF="${CHECK_TF:-$TF}"
AAPT2="${AAPT2:-$SRC/out/host/linux-x86/bin/aapt2}"
if [ ! -x "$AAPT2" ]; then
  sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
  AAPT2="$(find "$sdk/build-tools" -maxdepth 2 -type f -name aapt2 -print | sort -V | tail -1)" ||
    die "could not locate aapt2 for the Updater check"
fi
[ -x "$AAPT2" ] || die "aapt2 is required to check the Updater configuration"
"$HERE/scripts/check-rom-updater.sh" "$CHECK_TF" "$AAPT2"
if [ -z "$EXT_TF" ]; then
  [ -f "$TF" ] || die "no target files at $TF (build first)"
  [ -f "$OT" ] || die "no otatools at $OT (build first)"
  # GrapheneOS's release script looks for $DEVICE-*, our product is plait_husky: same files, the names it expects
  cp "$TF" "$REL/$DEVICE-target_files.zip"
  cp "$OT" "$REL/$DEVICE-otatools.zip"
fi
ls -la "$REL"

if [ "$DO_SIGN" != 1 ]; then
  say "Done (not signed): $SRC/$REL"
  exit 0
fi

# ---------------------------------------------------------------- sign
say "Signing with the PlaitOS release keys"
mkdir -p keys
[ ! -e "keys/$DEVICE" ] || [ -L "keys/$DEVICE" ] || die "keys/$DEVICE in the tree is a real directory; not touching it"
ln -sfn "$KEYS" "keys/$DEVICE"
trap 'rm -f "$SRC/keys/$DEVICE"' EXIT
# generate-release.sh copies the keys into /dev/shm and decrypts them with $password
# /tmp is RAM-backed (16 GB) and the signing step needs several GB of scratch: use the disk (it ran out on 2026-11-15)
SIGN_TMP="${SIGN_TMP:-$HOME/.cache/plait-tmp}"; mkdir -p "$SIGN_TMP"
( export TMPDIR="$SIGN_TMP"; password="$(cat "$KEYS/keys.pass")" script/generate-release.sh "$DEVICE" "$BUILD_NUMBER" )

# ---------------------------------------------------------------- results
say "Collecting the signed release"
RELDIR="$SRC/releases/$BUILD_NUMBER/release-$DEVICE-$BUILD_NUMBER"
OTA="$RELDIR/$DEVICE-ota_update-$BUILD_NUMBER.zip"
IMG="$RELDIR/$DEVICE-img-$BUILD_NUMBER.zip"
[ -f "$OTA" ] || die "no signed OTA at $OTA"
# A fast (unhardened) build must never overwrite or be mistaken for the real release: its own folder
SUFFIX=""; [ "$PROFILE" = release ] || SUFFIX="-$PROFILE"
DEST="$HERE/work/rom-$BUILD_NUMBER$SUFFIX"
mkdir -p "$DEST"
# Short names in work/: the build number's time part only (the security patch stays in the build number itself)
SHORT="${BUILD_NUMBER%%.*}"
cp "$OTA" "$DEST/$DEVICE-ota-$SHORT.zip"
[ -f "$IMG" ] && cp "$IMG" "$DEST/$DEVICE-img-$SHORT.zip"
[ -f "$RELDIR/$DEVICE-factory-$BUILD_NUMBER.zip" ] && cp "$RELDIR/$DEVICE-factory-$BUILD_NUMBER.zip" "$DEST/$DEVICE-factory-$SHORT.zip" || true
( cd "$DEST" && sha256sum ./*.zip > SHA256SUMS )
cat "$DEST/SHA256SUMS"

say "Done"
cat <<EOF
Signed with: $KEYS   (AVB public key: $KEYS/avb_pkmd.bin)
Profile:     $PROFILE$([ "$PROFILE" = release ] || echo "   <-- NOT hardened (no LTO/CFI): for testing only")
Output:      $DEST
Nothing was flashed. Before you flash: back up the phone (Plait Backup), keep the bootloader UNLOCKED for the
first boots, and keep the rollback image ready. Lock only after it has been stable.
EOF

# Retention: keep only the two newest builds (this one + the previous, the incremental-OTA base); delete older.
"$HERE/scripts/prune-builds.sh" || echo "WARNING: prune-builds.sh failed; old builds left in place"
