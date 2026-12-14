#!/usr/bin/env bash
# Builds one of the PlaitOS apps from its own repo and installs it on the connected phone as an update of the system app,
# so an app-only change does not need a ROM build and an OTA. The ROM's copy is signed with the PlaitOS $KEYNAME key, so the
# APK is re-signed with that key (an update must carry the same certificate; the Broker's pin on the backup app stays valid).
#
#   scripts/push-app.sh plait-backup            build, sign, install over adb (also: broker, shield, scan)
#   scripts/push-app.sh plait-backup --no-build install the module release APK already built
#   scripts/push-app.sh plait-backup --apk PATH [--version-code N]  use an explicit prebuilt
#   ADB_SERIAL=...                              pick a phone when several are connected
#
# The version must be at least the installed one. Anything in the system partition (frameworks, services, SELinux, the
# Updater, SystemUI, Settings) is not an app update: those go as an OTA (build-rom.sh, then the Updater or recovery sideload).
set -euo pipefail
KEYS="${KEYS:-$HOME/plait-keys/husky}"
ANDROID_SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
APKSIGNER="$(ls "$ANDROID_SDK"/build-tools/*/apksigner | sort -V | tail -1)"
AAPT2="${APKSIGNER%/*}/aapt2"
die() { echo "error: $*" >&2; exit 1; }

case "${1:-}" in
  plait-backup) DIR="$HOME/Projects/plait-backup"; MODULE=app; PKG=app.plait.backup; GRADLE=(assembleRelease -PplaitRom=true) ;;
  broker) DIR="$HOME/Projects/plait-broker"; MODULE=broker; PKG=app.plait.broker; GRADLE=(:broker:assembleRelease) ;;
  shield) DIR="$HOME/Projects/plait-broker"; MODULE=shield; PKG=app.plait.shield; GRADLE=(:shield:assembleRelease) ;;
  scan) DIR="$HOME/Projects/plait-broker"; MODULE=scanner; PKG=app.plait.scan; GRADLE=(:scanner:assembleRelease) ;;
  dialer) DIR="$HOME/grapheneos-2026100600"; PKG=com.android.dialer; KEYNAME=shared; PREBUILT="$DIR/out/soong/.intermediates/packages/apps/Dialer/Dialer/android_common/Dialer.apk" ;; # built by: NO_SYNC=1 scripts/build.sh fast m Dialer
  contacts) DIR="$HOME/grapheneos-2026100600"; PKG=com.android.contacts; KEYNAME=shared; PREBUILT="$DIR/out/soong/.intermediates/packages/apps/Contacts/Contacts/android_common/Contacts.apk" ;; # NO_SYNC=1 scripts/build.sh fast m Contacts
  calculator) DIR="$HOME/grapheneos-2026100600"; PKG=com.android.calculator2; PREBUILT="$DIR/out/soong/.intermediates/packages/apps/ExactCalculator/ExactCalculator/android_common/ExactCalculator.apk" ;; # NO_SYNC=1 scripts/build.sh release m ExactCalculator
  gallery) DIR="$HOME/grapheneos-2026100600"; PKG=com.android.gallery3d; PREBUILT="$DIR/out/target/product/husky/product/app/Gallery2/Gallery2.apk" ;; # NO_SYNC=1 scripts/build.sh release m Gallery2
  launcher) DIR="$HOME/grapheneos-2026100600"; PKG=com.android.launcher3; PREBUILT="$DIR/out/target/product/husky/system_ext/priv-app/Launcher3QuickStep/Launcher3QuickStep.apk" ;; # NO_SYNC=1 scripts/build.sh release m Launcher3QuickStep (recovery: adb shell pm uninstall-system-updates com.android.launcher3)
  files) DIR="$HOME/grapheneos-2026100600"; PKG=com.android.documentsui; KEYNAME=platform; PREBUILT="$DIR/out/target/product/husky/system/priv-app/DocumentsUI/DocumentsUI.apk" ;; # NO_SYNC=1 scripts/build.sh release m DocumentsUI
  # Apps built in their own repos and staged here by stage-apps.sh: pushed as staged
  angel|loudness) die "$1 is a persistent system app: Android refuses updates to those, so it only changes with an OTA" ;;
  calendar) DIR="$PWD"; PKG=app.plait.calendar; PREBUILT="$(dirname "$0")/../rom-overlay/vendor/plait/calendar/PlaitCalendar.apk" ;;
  messaging) DIR="$PWD"; PKG=com.android.messaging; PREBUILT="$(dirname "$0")/../rom-overlay/vendor/plait/messaging/PlaitMessaging.apk" ;;
  shares) DIR="$PWD"; PKG=app.plait.shares; PREBUILT="$(dirname "$0")/../rom-overlay/vendor/plait/shares/PlaitShares.apk" ;;
  *) die "unknown app '${1:-}' (known: plait-backup, broker, shield, scan, calendar, messaging, shares, dialer, contacts, calculator, gallery, files, launcher)" ;;
esac
KEYNAME="${KEYNAME:-releasekey}"   # the key the ROM signs this app with (the Dialer: shared)
shift
BUILD=1 EXPECTED_VERSION=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --no-build) BUILD=0; shift ;;
    --apk) PREBUILT="$(realpath "${2:?--apk needs a file}")"; BUILD=0; shift 2 ;;
    --version-code) EXPECTED_VERSION="${2:?--version-code needs a number}"; shift 2 ;;
    *) die "unknown option $1" ;;
  esac
done
[[ -z "$EXPECTED_VERSION" || "$EXPECTED_VERSION" =~ ^[0-9]{1,10}$ ]] || die "version code must be an integer"
[ -x "$AAPT2" ] || die "aapt2 not found next to apksigner"

apk_identity() {
  local badging line identity
  badging="$("$AAPT2" dump badging "$1")" || return 1
  line="$(sed -n '/^package: /p' <<<"$badging")"
  identity="$(sed -nE "s/^package: name='([^']+)' versionCode='([0-9]+)'.*/\1 \2/p" <<<"$line")"
  [ -n "$identity" ] || return 1
  printf '%s\n' "$identity"
}

[ -f "$KEYS/$KEYNAME.pk8" ] && [ -f "$KEYS/$KEYNAME.x509.pem" ] && [ -f "$KEYS/keys.pass" ] || die "$KEYNAME key not found in $KEYS"
ADB=(adb ${ADB_SERIAL:+-s "$ADB_SERIAL"})
"${ADB[@]}" get-state >/dev/null 2>&1 || die "no phone on adb"

# The phone's signer must be the $KEYNAME key, or the update would be refused
paths="$("${ADB[@]}" shell pm path "$PKG" | tr -d '\r')"
installed="$(sed -n '1s/^package://p' <<<"$paths")"
[ -n "$installed" ] || die "$PKG is not installed on the phone"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
"${ADB[@]}" pull "$installed" "$work/installed.apk" >/dev/null
phone_cert="$("$APKSIGNER" verify --print-certs "$work/installed.apk" | sed -nE 's/^(Signer #1 certificate|V[0-9.]+ Signer: certificate) SHA-256 digest: //p' | head -1)"  # old and new apksigner output
our_cert="$(openssl x509 -in "$KEYS/$KEYNAME.x509.pem" -noout -fingerprint -sha256 | cut -d= -f2 | tr -d ':' | tr 'A-F' 'a-f')"
[ "$phone_cert" = "$our_cert" ] || die "the phone's $PKG is signed with another key ($phone_cert), not the PlaitOS $KEYNAME key: it needs an OTA"

if [ "$BUILD" = 1 ] && [ -z "${PREBUILT:-}" ]; then
  (cd "$DIR" && ANDROID_HOME="$ANDROID_SDK" ./gradlew -q "${GRADLE[@]}") ||
    die "build failed for $PKG"
fi
if [ -n "${PREBUILT:-}" ]; then
  apk="$PREBUILT"
else
  apk="$DIR/$MODULE/build/outputs/apk/release/$MODULE-release.apk"
fi
[ -f "$apk" ] || die "APK not found: $apk"
cp -- "$apk" "$work/candidate.apk"
candidate="$(apk_identity "$work/candidate.apk")" || die "could not read candidate APK identity"
installed_info="$(apk_identity "$work/installed.apk")" || die "could not read installed APK identity"
read -r candidate_pkg candidate_version <<<"$candidate"
read -r installed_pkg installed_version <<<"$installed_info"
[ "$candidate_pkg" = "$PKG" ] && [ "$installed_pkg" = "$PKG" ] || die "APK package does not match $PKG"
(( 10#$candidate_version >= 10#$installed_version )) || die "candidate version $candidate_version is older than installed version $installed_version"
if [ -n "$EXPECTED_VERSION" ]; then
  (( 10#$candidate_version == 10#$EXPECTED_VERSION )) || die "expected version $EXPECTED_VERSION, found $candidate_version"
fi
echo "Signing $candidate_pkg version $candidate_version from $apk"
# The $KEYNAME key is scrypt-encrypted (apksigner cannot read that): decrypt it with openssl into a private directory in RAM,
# which is removed on exit. The passphrase is read from its file; it never appears on a command line or the screen.
secret="$(mktemp -d -p /dev/shm)"; chmod 700 "$secret"; trap 'rm -rf "$work" "$secret"' EXIT
openssl pkcs8 -topk8 -nocrypt -inform DER -outform DER -in "$KEYS/$KEYNAME.pk8" -passin "file:$KEYS/keys.pass" \
  -out "$secret/releasekey.pk8" 2>/dev/null || die "could not decrypt the $KEYNAME key"
"$APKSIGNER" sign --key "$secret/releasekey.pk8" --cert "$KEYS/$KEYNAME.x509.pem" --v4-signing-enabled true \
  --out "$work/signed.apk" "$work/candidate.apk"
rm -rf "$secret"
"$APKSIGNER" verify --print-certs "$work/signed.apk" | sed -nE 's/^(Signer #1 certificate|V[0-9.]+ Signer: certificate) SHA-256 digest: /signed as: /p' | head -1
# An update of a system app must have fs-verity on its APK (GrapheneOS's PackageVerityExt). The package manager sets that up
# when the install session carries the APK's v4 signature, which `adb install` does not send: so the session is made by hand.
size() { stat -c%s "$1"; }
sid="$("${ADB[@]}" shell pm install-create -r -S "$(size "$work/signed.apk")" | grep -o '[0-9]\+' | head -1)"
[ -n "$sid" ] || die "could not create an install session"
"${ADB[@]}" shell "pm install-write -S $(size "$work/signed.apk") $sid base.apk -" < "$work/signed.apk" >/dev/null
"${ADB[@]}" shell "pm install-write -S $(size "$work/signed.apk.idsig") $sid base.apk.idsig -" < "$work/signed.apk.idsig" >/dev/null
"${ADB[@]}" shell "pm install-commit $sid"
details="$("${ADB[@]}" shell dumpsys package "$PKG")"
sed -n '/versionName/{p;q;}' <<<"$details"
