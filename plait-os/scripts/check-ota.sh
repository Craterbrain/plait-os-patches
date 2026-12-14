#!/usr/bin/env bash
# Checks a PlaitOS OTA zip against what the PlaitOS Updater ("Install update from file") and update_engine
# will do with it on the phone, before you copy it over. make-ota.sh runs it on every OTA it makes.
#
#   scripts/check-ota.sh OTA.zip TARGET_BUILD [BASE_BUILD]
#     TARGET_BUILD  the build the OTA installs (its signed target_files must be in releases/)
#     BASE_BUILD    for an incremental: the build the phone must be running (its signed target_files too)
#
# 1. Signature: verified with the certificates in the installed build's own otacerts.zip, which is what
#    RecoverySystem.verifyPackage uses on the phone (the base build for an incremental).
# 2. Metadata, rule for rule as packages/apps/Updater Service.onDownloadFinished checks it:
#    post-timestamp not older than the installed build's ro.build.date.utc (equal is fine: every PlaitOS build
#    carries the same date), pre-device = husky, no serialno, ota-type = AB, and for an incremental
#    pre-build-incremental = the base's ro.build.version.incremental and pre-build = the fingerprint a phone on
#    the base build reports (derived from its properties the way init does). Also: payload.bin streaming offset
#    and payload_properties.txt present, and no downgrade flag (update_engine would wipe the phone for one).
# 3. Payload (incrementals; NO_APPLY=1 skips): brillo_update_payload verify applies the payload to the base
#    build's partition images with delta_generator and compares every result with the target's images, byte
#    for byte -- the same operations update_engine runs on the phone. Needs several GB of scratch (OTA_TMP).
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
DEVICE=husky
OTA="${1:?usage: check-ota.sh OTA.zip TARGET_BUILD [BASE_BUILD]}"
TARGET="${2:?usage: check-ota.sh OTA.zip TARGET_BUILD [BASE_BUILD]}"
BASE="${3:-}"

say() { printf '\n== %s (%s) ==\n' "$1" "$(date +%H:%M:%S)"; }
die() { echo "FAIL: $*" >&2; exit 1; }
ok()  { echo "  ok    $*"; }

reldir()    { echo "$SRC/releases/$1/release-$DEVICE-$1"; }
signed_tf() { echo "$(reldir "$1")/$DEVICE-target_files.zip"; }

[ -f "$OTA" ] || die "no OTA at $OTA"
TARGET_TF="$(signed_tf "$TARGET")"; [ -f "$TARGET_TF" ] || die "no signed target_files for $TARGET"
INSTALLED_TF="$TARGET_TF"                                  # for a full OTA: any earlier build; its keys are the same
if [ -n "$BASE" ]; then
  INSTALLED_TF="$(signed_tf "$BASE")"; [ -f "$INSTALLED_TF" ] || die "no signed target_files for base $BASE"
fi
RELOUT="$(reldir "$TARGET")"
export PATH="$SRC/prebuilts/build-tools/linux-x86/bin:$SRC/prebuilts/build-tools/path/linux-x86:$RELOUT/bin:$PATH"
export TMPDIR="${OTA_TMP:-$HOME/.cache/plait-tmp}"; mkdir -p "$TMPDIR"
WORK="$(mktemp -d "$TMPDIR/check-ota.XXXXXX")"
trap 'rm -rf -- "$WORK"' EXIT

# A property from one build.prop inside a target_files zip
prop() { unzip -p "$1" "$2" 2>/dev/null | sed -n "s/^$3=//p" | tail -1; }

# The fingerprint a phone running this build reports: init's derivation (ro.product.* from the first partition
# in the default source order, then the build fields), unless the build sets ro.build.fingerprint itself.
fingerprint() {
  local tf="$1" fp k v part file
  fp="$(prop "$tf" SYSTEM/build.prop ro.build.fingerprint)"
  if [ -n "$fp" ]; then echo "$fp"; return; fi
  declare -A pf=([product]=PRODUCT/etc/build.prop [odm]=VENDOR/odm/etc/build.prop [vendor]=VENDOR/build.prop
                 [system_ext]=SYSTEM_EXT/etc/build.prop [system]=SYSTEM/build.prop)
  declare -A got=()
  for k in brand name device; do
    v="$(prop "$tf" SYSTEM/build.prop "ro.product.$k")"
    if [ -z "$v" ]; then
      for part in product odm vendor system_ext system; do
        file="${pf[$part]}"; v="$(prop "$tf" "$file" "ro.product.$part.$k")"
        [ -n "$v" ] && break
      done
    fi
    got[$k]="$v"
  done
  local s=SYSTEM/build.prop
  echo "${got[brand]}/${got[name]}/${got[device]}:$(prop "$tf" $s ro.build.version.release_or_codename)/$(prop "$tf" $s ro.build.id)/$(prop "$tf" $s ro.build.version.incremental):$(prop "$tf" $s ro.build.type)/$(prop "$tf" $s ro.build.tags)"
}

say "Checking $(basename "$OTA")  ($([ -n "$BASE" ] && echo "incremental $BASE -> $TARGET" || echo "full -> $TARGET"))"

# ---------------------------------------------------------------- 1. signature
unzip -p "$INSTALLED_TF" SYSTEM/etc/security/otacerts.zip > "$WORK/otacerts.zip" 2>/dev/null \
  || die "the installed build has no SYSTEM/etc/security/otacerts.zip"
mkdir -p "$WORK/certs"; unzip -q -o "$WORK/otacerts.zip" -d "$WORK/certs"
signed=""; : > "$WORK/sig.log"
while IFS= read -r -d '' c; do                             # the certs sit in a keys/ folder inside the zip
  if check_ota_package_signature "$c" "$OTA" >>"$WORK/sig.log" 2>&1; then signed="$(basename "$c")"; break; fi
done < <(find "$WORK/certs" -type f -name '*.pem' -print0)
[ -n "$signed" ] || { tail -15 "$WORK/sig.log" >&2; die "the signature does not verify with the installed build's otacerts.zip"; }
ok "signature verifies with the installed build's otacert ($signed), package and payload"

# ---------------------------------------------------------------- 2. metadata (the Updater's rules)
unzip -p "$OTA" META-INF/com/android/metadata > "$WORK/metadata" 2>/dev/null || die "missing META-INF/com/android/metadata"
# Read like the Updater: split on "=", the key is the first field and the value the second
meta() { awk -F= -v k="$1" '$1 == k { print $2 }' "$WORK/metadata" | tail -1; }
installed_date="$(prop "$INSTALLED_TF" SYSTEM/build.prop ro.build.date.utc)"
post_ts="$(meta post-timestamp)"
[[ "$post_ts" =~ ^[0-9]+$ ]] || die "post-timestamp missing or not a number ($post_ts)"
[ "$post_ts" -ge "$installed_date" ] || die "post-timestamp $post_ts is older than the installed build ($installed_date): \"update is older than the installed build\""
ok "post-timestamp $post_ts is not older than the installed build ($installed_date)"
[ "$(meta pre-device)" = "$DEVICE" ] || die "pre-device is '$(meta pre-device)', not $DEVICE: \"device mismatch\""
ok "pre-device $DEVICE"
grep -q '^serialno=' "$WORK/metadata" && die "serialno is set: \"serialno constraint not permitted\""
ok "no serialno constraint"
[ "$(meta ota-type)" = AB ] || die "ota-type is '$(meta ota-type)': \"package is not an A/B update\""
ok "ota-type AB"
[ "$(meta post-build-incremental)" = "$TARGET" ] || die "post-build-incremental is '$(meta post-build-incremental)', not $TARGET"
ok "post-build-incremental $TARGET"
if [ -n "$BASE" ]; then
  base_inc="$(prop "$INSTALLED_TF" SYSTEM/build.prop ro.build.version.incremental)"
  [ "$(meta pre-build-incremental)" = "$base_inc" ] || die "pre-build-incremental '$(meta pre-build-incremental)' is not the base's '$base_inc': \"source incremental mismatch\""
  ok "pre-build-incremental $base_inc (the phone must show this Build number)"
  base_fp="$(fingerprint "$INSTALLED_TF")"
  [ "$(meta pre-build)" = "$base_fp" ] || die "pre-build '$(meta pre-build)' is not the base's fingerprint '$base_fp': \"source fingerprint mismatch\""
  ok "pre-build = the base build's fingerprint"
else
  [ -z "$(meta pre-build-incremental)$(meta pre-build)" ] || die "a full OTA should carry no pre-build constraint, but this one does"
  ok "no source-build constraint (installs on any older or equal build)"
fi
case "$(meta ota-downgrade)" in yes|true) die "the downgrade flag is set: update_engine would wipe the phone" ;; esac
case "$(meta spl-downgrade)" in yes|true) die "the security patch level downgrade flag is set" ;; esac
ok "no downgrade flag"
meta ota-streaming-property-files | tr ',' '\n' | grep -q '^payload\.bin:[0-9]' || die "\"payload offset missing\" (no payload.bin in ota-streaming-property-files)"
unzip -l "$OTA" payload_properties.txt >/dev/null 2>&1 || die "missing payload_properties.txt"
ok "payload.bin offset and payload_properties.txt present"
unzip -l "$OTA" care_map.pb >/dev/null 2>&1 && ok "care_map.pb present" || echo "  warn  care_map.pb missing (the Updater logs it and carries on)"

# ---------------------------------------------------------------- 3. apply the payload offline
if [ -z "$BASE" ] || [ "${NO_APPLY:-0}" = 1 ]; then
  echo "  skip  payload application ($([ -z "$BASE" ] && echo "full OTA" || echo "NO_APPLY=1"))"
else
  say "Applying the payload to the base images (offline update_engine run)"
  # brillo_update_payload loads shflags from next to itself; the tree has it
  if [ ! -r "$RELOUT/lib/shflags/shflags" ]; then
    mkdir -p "$RELOUT/lib/shflags" && cp "$SRC/external/shflags/shflags" "$RELOUT/lib/shflags/shflags"
  fi
  unzip -p "$OTA" payload.bin > "$WORK/payload.bin"
  # On a mismatch the script pauses for a key press: stdin from /dev/null lets it fall through
  brillo_update_payload verify --payload "$WORK/payload.bin" \
    --source_image "$INSTALLED_TF" --target_image "$TARGET_TF" </dev/null >"$WORK/verify.log" 2>&1 || true
  good="$(grep -c 'is valid\.$' "$WORK/verify.log" || true)"
  bad="$(grep -E 'is invalid\.$' "$WORK/verify.log" || true)"
  if [ -n "$bad" ] || [ "$good" -eq 0 ]; then
    tail -30 "$WORK/verify.log" >&2
    die "the payload does not rebuild the target from the base: ${bad:-no partition was checked}"
  fi
  ok "the payload rebuilds all $good target partitions from the base, byte for byte"
fi

say "Compatible"
if [ -n "$BASE" ]; then
  echo "Installs with the Updater on a phone whose Build number is $BASE (Settings > About phone)."
else
  echo "Installs with the Updater on any PlaitOS build not newer than $TARGET."
fi
